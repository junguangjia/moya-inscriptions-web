"""`intake.py upload`: an Owner-accepted batch into the Catalog, through Admin MCP only.

Amendment 2026-12-02 (Catalog intake upload), section 2 item 5; Issue #454. One command, dry-run by default:

  1. Plan, on this machine only: read the reviewed export (what `intake.py export` prints, or a file it wrote), pin
     its SHA-256 in `<batch>/upload/plan.json`, make the upload copies, map every object to a private `object`
     draft and check every text against the server's limits. Any refusal stops the run before anything is written.
  2. With `--execute`, in this order, each step reading the server's state first so a repeat creates nothing new:
     images (media.ingest_start, the bytes straight to the signed staging address, then one previewed
     media.ingest_complete run), records (one previewed editorial.save-draft run that binds the new identities),
     relations (relation.create, plain calls of at most 100), and a read-back.

The server is the truth; `<batch>/upload/journal-<target>.jsonl` (one per Admin) only records what was done and which runs are open. No key,
password or address (the endpoint, a staging address or its signature) is ever printed or written to the journal.
"""
import hashlib
import json
import os
import pathlib
import socket
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

import copies as copies_module
import manifest as manifest_format

ID_VERSION = 'artvenn-intake/v1'
PLAN_FORMAT = 'artvenn-intake-upload-plan'
PLAN_VERSION = 1
ENV_KEY = 'ARTVENN_ADMIN_MCP_KEY'
ENV_ENDPOINT = 'ARTVENN_ADMIN_MCP_ENDPOINT'
# The local Development Admin (apps/admin `pnpm dev`). Never a production host: production needs --endpoint or the
# environment variable, `--environment production` and `--owner-approved-production`.
DEFAULT_ENDPOINT = 'http://127.0.0.1:3002/api/mcp'
SERVER_NAME = 'artvenn-admin'
PROTOCOL_VERSION = '2025-06-18'

# Server limits (packages/contracts/src/internal/editorial/catalog-model.ts and schemas.ts), in UTF-16 units.
EVIDENCE_MAX = 200
EVIDENCE_TEXT_MAX = 8_000
OWNER_NOTE_MAX = 2_000
TITLE_MAX = 500
ALT_MAX = 2_000
PART_MAX = 80
PARTS_MAX = 20
RELATION_NOTE_MAX = 4_000
PART_OF_DEPTH_MAX = 64
RELATIONS_PER_CALL = 100
# A completion failed for one of these: the staged bytes are gone or unusable, so the image is staged again.
UNSTAGED = {'INGEST_NOT_UPLOADED', 'INGEST_SIZE_MISMATCH', 'INGEST_STAGING_INVALID', 'INGEST_HASH_MISMATCH',
            'INGEST_CONTENT_INVALID'}
# Images staged before each media.ingest_complete run: under the Admin's 32 open uploads per account.
STAGE_BATCH = 24
# One admin_preview call carries at most this much JSON; a longer run goes on in appended chunks.
PREVIEW_CHUNK_BYTES = 512 * 1024
RECORD_BYTES_MAX = 900 * 1024
MAX_FOLLOW = 2_000

# JavaScript's String.prototype.trim: WhiteSpace and LineTerminator (ECMA-262), which Python's str.strip differs from.
JS_WHITESPACE = frozenset('\t\n\x0b\x0c\r       　﻿'
                          + ''.join(chr(code) for code in range(0x2000, 0x200B)))
RUN_TERMINAL = {'succeeded', 'partial', 'failed', 'cancelled', 'expired'}
BUSY = {'EXECUTE_BUSY', 'CONCURRENT_OPERATION_BUSY', 'INGEST_BUSY', 'AUDIT_UNAVAILABLE', 'READ_TIMED_OUT'}
LOOPBACK = {'localhost', '127.0.0.1', '::1'}


class Stop(Exception):
    """The run stops here. `status` is what the command prints; `details` say why, with no secret in them."""

    def __init__(self, status, message, **details):
        super().__init__(message)
        self.status = status
        self.message = message
        self.details = details


# ---------------------------------------------------------------- text, as the server counts and trims it

def js_trim(text):
    start, end = 0, len(text)
    while start < end and text[start] in JS_WHITESPACE:
        start += 1
    while end > start and text[end - 1] in JS_WHITESPACE:
        end -= 1
    return text[start:end]


def utf16_units(text):
    return sum(2 if ord(char) > 0xFFFF else 1 for char in text)


def text_problem(text):
    """Why PostgreSQL could not store this text, or None. JSON's own surrogate pairs are already one character."""
    if '\x00' in text:
        return 'contains NUL'
    if any(0xD800 <= ord(char) <= 0xDFFF for char in text):
        return 'contains a lone UTF-16 surrogate'
    return None


def text_hash(text):
    """The Admin's text hash (text-window.ts textHash): SHA-256 of the UTF-8 text."""
    return hashlib.sha256(text.encode('utf-8', 'surrogatepass')).hexdigest()


def canonical(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(',', ':'))


def _digest(*parts):
    return hashlib.sha256('\0'.join((ID_VERSION,) + tuple(parts)).encode('utf-8', 'surrogatepass')).hexdigest()


# ---------------------------------------------------------------- identities

def catalog_id(batch_id, key):
    return 'intake-' + _digest('catalog', batch_id, key)[:40]


def source_id(batch_id, key):
    return 'intake-src-' + _digest('source', batch_id, key)[:40]


def media_id(photo_sha256, variant):
    """From the photo's content and the copy recipe, never the batch: the same photo later is the same image."""
    return 'intake-img-' + _digest('media', photo_sha256, variant)[:40]


def transfer_id(media, copy_sha256):
    return _digest('transfer', media, copy_sha256)


def request_id(phase, *parts):
    return 'intake.%s.%s' % (phase, _digest('request', phase, *parts)[:48])


# ---------------------------------------------------------------- input

def unstorable(value, where='manifest'):
    """Every text in a JSON value PostgreSQL could not store (NUL, a lone surrogate), by its place."""
    if isinstance(value, str):
        problem = text_problem(value)
        return ['%s %s' % (where, problem)] if problem else []
    if isinstance(value, list):
        return [line for n, item in enumerate(value) for line in unstorable(item, '%s[%d]' % (where, n))]
    if isinstance(value, dict):
        return [line for key, item in value.items() for line in unstorable(item, '%s.%s' % (where, key))]
    return []


def load_export(batch_dir, reviewed=None):
    """(export, sha256 of its canonical JSON). The export is what `intake.py export` produces from the batch."""
    import workbench  # the loopback server module; only its Batch reader is used here

    if reviewed:
        try:
            export = json.loads(pathlib.Path(reviewed).read_text(encoding='utf-8'))
        except (OSError, ValueError):
            raise Stop('REFUSED', 'The reviewed export is not readable JSON.') from None
    else:
        try:
            # The workbench hashes its state as UTF-8, which a lone surrogate cannot be: look first.
            problems = unstorable(manifest_format.load(batch_dir))
            if problems:
                raise Stop('REFUSED', 'The manifest holds text the server cannot store.', refusals=problems[:50])
            export = workbench.Batch(batch_dir, read_only=True).exported()
        except manifest_format.ManifestError as error:
            raise Stop('REFUSED', 'The manifest is not usable.', refusals=error.problems[:50]) from None
    problems = unstorable(export, 'export')
    if problems:
        raise Stop('REFUSED', 'The export holds text the server cannot store.', refusals=problems[:50])
    if not isinstance(export, dict) or export.get('format') != manifest_format.REVIEWED_FORMAT \
            or export.get('version') != manifest_format.VERSION:
        raise Stop('REFUSED', 'Not a reviewed export (format %s, version %d).'
                   % (manifest_format.REVIEWED_FORMAT, manifest_format.VERSION))
    shaped = {key: value for key, value in export.items() if key != 'review'}
    shaped['format'] = manifest_format.FORMAT
    shaped['objects'] = [{key: value for key, value in obj.items() if key != 'review'}
                         if isinstance(obj, dict) else obj for obj in export.get('objects', [])]
    problems = manifest_format.validate(shaped)
    if problems:
        raise Stop('REFUSED', 'The reviewed export is not well formed.', refusals=problems[:50])
    return export, hashlib.sha256(canonical(export).encode('utf-8', 'surrogatepass')).hexdigest()


def _unassigned(obj):
    return bool(obj.get('review', {}).get('unassigned'))


def select(export, objects=None, sample=None):
    """(object keys in manifest order, ancestors added). A sub-object always brings the wholes it is part of."""
    order = [obj['key'] for obj in export['objects'] if not _unassigned(obj)]
    by_key = {obj['key']: obj for obj in export['objects']}
    if objects:
        unknown = [key for key in objects if key not in order]
        if unknown:
            raise Stop('REFUSED', 'Unknown or unassigned object keys.', keys=unknown[:20])
        chosen = set(objects)
    elif sample:
        batch = export['batch']['id']
        chosen = set(sorted(order, key=lambda key: _digest('sample', batch, key))[:sample])
    else:
        chosen = set(order)
    added = []
    for key in sorted(chosen):
        parent = by_key[key].get('parent')
        while parent and parent not in chosen and not _unassigned(by_key.get(parent, {})):
            chosen.add(parent)
            added.append(parent)
            parent = by_key[parent].get('parent')
    return [key for key in order if key in chosen], sorted(added)


# ---------------------------------------------------------------- the plan

class Planner:
    def __init__(self, export, keys, copier, progress=None):
        self.export = export
        self.keys = keys
        self.copier = copier
        self.progress = progress or (lambda done, total: None)
        self.batch = export['batch']['id']
        self.objects = {obj['key']: obj for obj in export['objects']}
        self.photos = {photo['index']: photo for photo in export['photos']}
        self.refusals = []
        self.notes = []

    def refuse(self, where, why):
        self.refusals.append('%s: %s' % (where, why))

    def text(self, where, value, limit, required=False):
        """The value trimmed as JavaScript trims; None (and a refusal) when the server would refuse it."""
        value = js_trim(value if isinstance(value, str) else '')
        problem = text_problem(value)
        if problem:
            self.refuse(where, problem)
            return None
        if required and not value:
            self.refuse(where, 'is empty after trimming')
            return None
        if utf16_units(value) > limit:
            self.refuse(where, 'is %d UTF-16 units, more than %d' % (utf16_units(value), limit))
            return None
        return value

    def resolve(self, index):
        """The photo whose image stands for `index`: duplicates map to their original; skipped photos to None."""
        seen = set()
        while self.photos[index].get('duplicateOf') is not None:
            if index in seen:
                self.refuse('photo %s' % index, 'duplicateOf forms a cycle')
                return None
            seen.add(index)
            index = self.photos[index]['duplicateOf']
        return None if self.photos[index].get('upload', 'keep') == 'skip' else index

    def depth_checks(self):
        for key, obj in self.objects.items():
            if _unassigned(obj):
                continue
            depth, walked, parent = 0, {key}, obj.get('parent')
            while parent is not None:
                if parent in walked:
                    self.refuse('object %s' % key, 'parent chain forms a cycle')
                    break
                walked.add(parent)
                depth += 1
                parent = self.objects.get(parent, {}).get('parent')
            if depth > PART_OF_DEPTH_MAX:
                self.refuse('object %s' % key, 'part-of chain of %d is deeper than %d' % (depth, PART_OF_DEPTH_MAX))

    def build(self):
        self.depth_checks()
        selected = set(self.keys)
        # Images: one per resolved photo, its home the first object in manifest order that lists it.
        homes, members_of = {}, {}
        skipped = mapped = 0
        for key in self.keys:
            resolved = []
            for member in self.objects[key]['photos']:
                index = self.resolve(member['index'])
                if index is None:
                    skipped += 1
                    continue
                if index != member['index']:
                    mapped += 1
                if index in [i for i, _ in resolved]:
                    continue
                resolved.append((index, member))
                homes.setdefault(index, key)
            members_of[key] = resolved
        images, image_of = [], {}
        total = len(homes)
        for done, index in enumerate(homes):
            self.progress(done, total)
            photo = self.photos[index]
            try:
                copy = self.copier.make(photo)
            except copies_module.CopyError as error:
                self.refuse('photo %s (%s)' % (index, photo['path']), 'cannot be converted for upload: %s' % error.code)
                continue
            image = {'index': index, 'mediaId': media_id(photo['sha256'], copy['variant']), 'home': homes[index],
                     'copy': copy, 'heic': pathlib.PurePosixPath(photo['path']).suffix.lower() == '.heic',
                     'rotated': bool(photo.get('rotation', 0))}
            images.append(image)
            image_of[index] = image
        self.progress(total, total)

        records, listed = [], {}
        overflow_lines = evidence_lines = 0
        for key in self.keys:
            obj = self.objects[key]
            where = 'object %s' % key
            title = self.text(where + ' title', obj['title'], TITLE_MAX, required=True)
            representatives = {self.resolve(i) for i in obj.get('representatives', [])} - {None}
            media, visible = [], []
            for position, (index, member) in enumerate(members_of[key]):
                image = image_of.get(index)
                if image is None:
                    continue
                listed.setdefault(index, []).append(key)
                parts = []
                for part in member.get('parts', []):
                    part = self.text('%s photo %s part' % (where, index), part, PART_MAX, required=True)
                    if part is None:
                        continue
                    if '\n' in part or '\r' in part:
                        self.refuse('%s photo %s part' % (where, index), 'is more than one line')
                    elif part not in parts:
                        parts.append(part)
                if len(parts) > PARTS_MAX:
                    self.refuse('%s photo %s' % (where, index), 'has more than %d parts' % PARTS_MAX)
                scope = member.get('scope')
                label = [title or '', manifest_format.SCOPES[scope] if scope else '', '、'.join(parts)]
                alt = self.text('%s photo %s alt' % (where, index), '·'.join(item for item in label if item),
                                ALT_MAX, required=True)
                entry = {'mediaId': image['mediaId'], 'position': len(media),
                         'isRepresentative': index in representatives, 'alt': alt}
                if scope:
                    entry['scope'] = scope
                if parts:
                    entry['parts'] = parts
                media.append(entry)
                if index == image['index'] and image['home'] == key:
                    image['alt'] = alt
                text = self.photos[index].get('visibleText') or ''
                if js_trim(text):
                    visible.append('可见文字（第%d张）：%s' % (len(media), js_trim(text)))
            lines = list(obj.get('evidence', []))
            if js_trim(obj.get('kind') or ''):
                lines.append('类型：' + js_trim(obj['kind']))
            lines += ['%s：%s' % (js_trim(k), js_trim(v)) for k, v in obj.get('known', {}).items() if js_trim(v)]
            lines += ['关联：%s %s' % (js_trim(k), js_trim(str(v))) for k, v in (obj.get('links') or {}).items()
                      if js_trim(str(v))]
            for source in obj.get('sources', []):
                lines.append('来源：' + ' '.join(js_trim(source.get(name, '')) for name in ('title', 'url')
                                               if js_trim(source.get(name, ''))))
            lines += visible
            note_lines = ['候选 %s：%s' % (js_trim(k), js_trim(v)) for k, v in obj.get('candidates', {}).items()
                          if js_trim(v)]
            note_lines += ['待查：' + js_trim(item) for item in obj.get('open', []) if js_trim(item)]
            evidence = []
            for n, line in enumerate(lines):
                line = self.text('%s evidence line %d' % (where, n + 1), line, EVIDENCE_TEXT_MAX)
                if line:
                    evidence.append(line)
            kept, moved = [], []
            for n, line in enumerate(note_lines):
                line = self.text('%s note line %d' % (where, n + 1), line, EVIDENCE_TEXT_MAX)
                if not line:
                    continue
                if not moved and utf16_units('\n'.join(kept + [line])) <= OWNER_NOTE_MAX:
                    kept.append(line)
                else:
                    moved.append(line)
            evidence += moved
            overflow_lines += len(moved)
            evidence_lines += len(evidence)
            if len(evidence) > EVIDENCE_MAX:
                self.refuse(where, 'has %d evidence lines, more than %d' % (len(evidence), EVIDENCE_MAX))
            record = {'key': key, 'catalogId': catalog_id(self.batch, key), 'sourceId': source_id(self.batch, key),
                      'title': title, 'media': media, 'evidence': evidence}
            if kept:
                record['ownerNote'] = '\n'.join(kept)
            if obj.get('parent'):
                record['parent'] = obj['parent']
            size = len(canonical(record).encode('utf-8', 'surrogatepass'))
            if size > RECORD_BYTES_MAX:
                self.refuse(where, 'is %d bytes of JSON, more than one call carries' % size)
            records.append(record)

        relations, deferred = [], []
        for key in self.keys:
            parent = self.objects[key].get('parent')
            if parent and parent in selected:
                relations.append({'type': 'part-of', 'source': key, 'target': parent})
        for n, relation in enumerate(self.export.get('relations', [])):
            item = {'type': relation['type'], 'source': relation['from'], 'target': relation['to']}
            note = self.text('relation %d note' % (n + 1), relation.get('note', ''), RELATION_NOTE_MAX)
            if note:
                item['note'] = note
            if relation['from'] in selected and relation['to'] in selected:
                relations.append(item)
            elif relation['from'] in selected or relation['to'] in selected:
                deferred.append(item)
        if self.keys and skipped:
            self.notes.append('%d photo listing(s) left out: marked upload: skip' % skipped)
        if mapped:
            self.notes.append('%d duplicate listing(s) mapped to their original photo' % mapped)
        if deferred:
            self.notes.append('%d typed relation(s) deferred: the other object is not in this run' % len(deferred))
        ignored = sum(1 for key in self.keys if self.objects[key].get('catalogKind'))
        if ignored:
            self.notes.append('%d object(s) name a Catalog kind; manifest v1 uploads every object as a private '
                              '`object` draft' % ignored)
        counts = {
            'records': len(records),
            'images': len(images),
            'sharedImages': sum(1 for keys in listed.values() if len(keys) > 1),
            'heicImages': sum(1 for image in images if image['heic']),
            'rotatedImages': sum(1 for image in images if image['rotated']),
            'partOfRelations': sum(1 for item in relations if item['type'] == 'part-of'),
            'typedRelations': sum(1 for item in relations if item['type'] != 'part-of'),
            'deferredRelations': len(deferred),
            'evidenceLines': evidence_lines,
            'ownerNoteOverflowLines': overflow_lines,
            'copyBytes': sum(image['copy']['bytes'] for image in images),
        }
        return {'records': records, 'images': images, 'relations': relations, 'counts': counts,
                'refusals': self.refusals, 'notes': self.notes}


def plan_digest(plan):
    """What `--execute` must find unchanged since the dry-run: every value sent, no local path."""
    images = [{k: image[k] for k in ('index', 'mediaId', 'home', 'alt') if k in image}
              | {'copySha256': image['copy']['sha256']} for image in plan['images']]
    return hashlib.sha256(canonical({'records': plan['records'], 'images': images,
                                     'relations': plan['relations']}).encode('utf-8', 'surrogatepass')).hexdigest()


# ---------------------------------------------------------------- journal

def journal_path(upload_dir, environment, endpoint):
    """One journal per Admin: a run id from one Admin is never resumed against another."""
    target = hashlib.sha256(('%s\0%s' % (environment, endpoint)).encode()).hexdigest()[:16]
    return pathlib.Path(upload_dir) / ('journal-%s.jsonl' % target)


class Journal:
    """Append-only JSON lines, each flushed and synced. Holds ids, states and codes; never a key or an address."""

    def __init__(self, path):
        self.path = pathlib.Path(path)
        self.events = []
        if self.path.is_file():
            for line in self.path.read_text(encoding='utf-8').splitlines():
                try:
                    self.events.append(json.loads(line))
                except ValueError:
                    continue

    def write(self, event, **fields):
        record = {'at': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()), 'event': event, **fields}
        self.path.parent.mkdir(parents=True, exist_ok=True)
        with open(self.path, 'a', encoding='utf-8') as stream:
            stream.write(canonical(record) + '\n')
            stream.flush()
            os.fsync(stream.fileno())
        self.events.append(record)

    def open_run(self, phase):
        """The last run of this phase not yet seen to end: (runId, op, keys), or None."""
        latest = {}
        for event in self.events:
            if event.get('phase') != phase or 'runId' not in event:
                continue
            if event['event'] == 'run.previewed':
                latest[event['runId']] = [event.get('op'), event.get('keys') or [], None]
            elif event['event'] == 'run.state' and event['runId'] in latest:
                latest[event['runId']][2] = event.get('state')
        for run, (op, keys, state) in reversed(list(latest.items())):
            if state not in RUN_TERMINAL:
                return run, op, keys
        return None

    def attempt(self, phase):
        """Runs of this phase that ended without succeeding. A rerun of the same targets must plan a new run:
        the Admin answers the same requestId with the run it already ended."""
        ended = {event.get('runId') for event in self.events
                 if event.get('phase') == phase and event['event'] == 'run.state'
                 and event.get('state') in RUN_TERMINAL and event.get('state') != 'succeeded'}
        return len(ended)

    def staged(self, media, transfer):
        """Whether this run's journal says the bytes of `transfer` are staged and not used or lost since."""
        state = False
        for event in self.events:
            if event.get('mediaId') != media:
                continue
            if event['event'] == 'image.staged':
                state = event.get('transferId') == transfer
            elif event['event'] in ('image.unstaged', 'image.abandoned', 'image.present'):
                state = False
        return state


# ---------------------------------------------------------------- the MCP client

def endpoint_problem(endpoint, environment):
    try:
        url = urllib.parse.urlsplit(endpoint)
    except ValueError:
        return 'the endpoint is not a URL'
    if url.scheme not in ('http', 'https') or not url.hostname or url.username or url.password or url.query \
            or url.fragment:
        return 'the endpoint must be an http(s) URL with no credentials, query or fragment'
    host = url.hostname.lower()
    local = host in LOOPBACK or host.endswith('.localhost') or host.endswith('.test') or host == 'localhost'
    if environment == 'development' and not local:
        return 'a Development run only talks to a local Admin (loopback, *.localhost or *.test)'
    if environment == 'production' and url.scheme != 'https':
        return 'a Production endpoint must be https'
    if url.scheme == 'http' and not local:
        return 'plain http only to a local Admin'
    return None


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    """A redirect is an answer, never followed: urllib would resend the Authorization header to the new host."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def direct_opener():
    """No environment proxy (HTTP_PROXY and friends) and no redirect: the request goes where it was addressed."""
    return urllib.request.build_opener(urllib.request.ProxyHandler({}), _NoRedirect())


class McpClient:
    """JSON-RPC over HTTP to the Admin's stateless `/api/mcp`, one POST per call."""

    def __init__(self, endpoint, key, timeout=150, sleep=time.sleep, opener=None):
        self.endpoint = endpoint
        self._key = key
        self.timeout = timeout
        self.sleep = sleep
        self.opener = opener or direct_opener()
        self.sequence = 0

    def _post(self, method, params):
        self.sequence += 1
        body = json.dumps({'jsonrpc': '2.0', 'id': self.sequence, 'method': method, 'params': params},
                          ensure_ascii=False).encode('utf-8', 'surrogatepass')
        request = urllib.request.Request(self.endpoint, data=body, method='POST', headers={
            'Content-Type': 'application/json', 'Accept': 'application/json, text/event-stream',
            'Authorization': 'Bearer ' + self._key, 'MCP-Protocol-Version': PROTOCOL_VERSION,
            'User-Agent': 'artvenn-intake-upload/1'})
        for attempt in range(4):
            try:
                with self.opener.open(request, timeout=self.timeout) as response:
                    kind = response.headers.get('Content-Type', '')
                    raw = response.read()
                break
            except urllib.error.HTTPError as error:
                error.read()
                if error.code in (401, 403):
                    raise Stop('FAILED', 'The Admin refused the credential (HTTP %d).' % error.code) from None
                if 300 <= error.code < 400:
                    raise Stop('FAILED', 'The endpoint answered a redirect (HTTP %d); it is not followed. Name the '
                               'Admin MCP endpoint itself.' % error.code) from None
                if error.code in (502, 503, 504) and attempt < 3:
                    self.sleep(2 ** attempt)
                    continue
                raise Stop('FAILED', 'The Admin answered HTTP %d.' % error.code) from None
            except (urllib.error.URLError, socket.timeout, ConnectionError, TimeoutError):
                if attempt < 3:
                    self.sleep(2 ** attempt)
                    continue
                raise Stop('FAILED', 'The Admin could not be reached.') from None
        text = raw.decode('utf-8', 'replace')
        if 'text/event-stream' in kind:
            text = '\n'.join(line[5:].strip() for line in text.splitlines() if line.startswith('data:'))
        try:
            message = json.loads(text)
        except ValueError:
            raise Stop('FAILED', 'The Admin answered something that is not JSON-RPC.') from None
        if 'error' in message:
            raise Stop('FAILED', 'The Admin refused the call (JSON-RPC %s).' % message['error'].get('code'))
        return message.get('result', {})

    def initialize(self):
        result = self._post('initialize', {'protocolVersion': PROTOCOL_VERSION, 'capabilities': {},
                                           'clientInfo': {'name': 'artvenn-intake-upload', 'version': '1'}})
        if result.get('serverInfo', {}).get('name') != SERVER_NAME:
            raise Stop('FAILED', 'The endpoint is not the ArtVenn Admin MCP.')
        return result

    def call(self, tool, args):
        """The tool's envelope. A busy answer is waited out a few times; anything else is the caller's to read."""
        for attempt in range(6):
            result = self._post('tools/call', {'name': tool, 'arguments': args})
            envelope = result.get('structuredContent')
            if not isinstance(envelope, dict):
                try:
                    envelope = json.loads(result['content'][0]['text'])
                except (KeyError, IndexError, TypeError, ValueError):
                    raise Stop('FAILED', 'The Admin answered a tool call with no envelope.') from None
            if envelope.get('code') in BUSY and attempt < 5:
                after = (envelope.get('next') or {}).get('afterMs') or 1000 * 2 ** attempt
                self.sleep(min(after, 30_000) / 1000)
                continue
            return envelope
        return envelope


def http_put(ticket, path, timeout=600):
    """PUT the copy to the signed staging address with exactly its headers. Returns the HTTP status."""
    upload = ticket['upload']
    data = pathlib.Path(path).read_bytes()
    if str(len(data)) != str(upload['headers'].get('content-length')):
        return -1
    request = urllib.request.Request(upload['url'], data=data, method='PUT', headers=dict(upload['headers']))
    try:
        with direct_opener().open(request, timeout=timeout) as response:
            response.read()
            return response.status
    except urllib.error.HTTPError as error:
        error.read()
        return error.code
    except (urllib.error.URLError, socket.timeout, ConnectionError, TimeoutError):
        return 0


def ticket_problem(ticket, environment):
    upload = ticket.get('upload') if isinstance(ticket, dict) else None
    if not isinstance(upload, dict) or upload.get('method') != 'PUT' or not isinstance(upload.get('headers'), dict):
        return 'no staging PUT in the answer'
    try:
        url = urllib.parse.urlsplit(upload.get('url', ''))
    except ValueError:
        return 'the staging address is not a URL'
    host = (url.hostname or '').lower()
    local = host in LOOPBACK or host.endswith('.localhost') or host.endswith('.test')
    if url.scheme != 'https' and not (url.scheme == 'http' and local and environment == 'development'):
        return 'the staging address is not https'
    if '/catalog-ingest/v1/' in url.path:
        return None
    # The Admin's Development store signs a PUT to its own route, named by the ingest id.
    ingest = ticket.get('ingestId')
    if environment == 'development' and local and isinstance(ingest, str) \
            and url.path == '/api/editorial/media-ingest/dev-put/' + ingest:
        return None
    return 'the staging address is not a Catalog ingest key'


# ---------------------------------------------------------------- the run

class Uploader:
    def __init__(self, plan, client, journal, environment, put=http_put, say=None, sleep=time.sleep):
        self.plan = plan
        self.client = client
        self.journal = journal
        self.environment = environment
        self.put = put
        self.say = say or (lambda text: None)
        self.sleep = sleep
        self.records = {record['key']: record for record in plan['records']}
        self.facts = {}
        self.created = {'images': 0, 'records': 0, 'relations': 0}
        self.present = set()
        self.unchecked = []

    # ------------------------------------------------ calls

    def read(self, op, input_):
        return self.client.call('admin_read', {'op': op, 'input': input_})

    def execute(self, op, targets, rid):
        return self.client.call('admin_execute', {'requestId': rid, 'op': op, 'targets': targets})

    @staticmethod
    def rows(envelope):
        data = envelope.get('data') or {}
        return [row for name in ('failed', 'conflict', 'unknown') for row in data.get(name, [])]

    def whoami(self):
        self.client.initialize()
        answer = self.client.call('admin_whoami', {})
        if not answer.get('ok'):
            raise Stop('FAILED', 'admin_whoami answered %s.' % answer.get('code'))
        data = answer.get('data') or {}
        missing = {'admin_read', 'admin_get', 'admin_execute', 'admin_preview', 'admin_execute_irreversible'} - set(
            data.get('tools', []))
        if data.get('paused'):
            raise Stop('FAILED', 'The Owner has paused Admin MCP.')
        if missing:
            raise Stop('FAILED', 'This credential lacks tools: %s.' % ', '.join(sorted(missing)))
        channel = data.get('byteChannel') or {}
        if not channel.get('available') or 'upload' not in channel.get('directions', []):
            raise Stop('FAILED', 'The upload byte channel is off on this Admin (CMS_CATALOG_INGEST).')
        self.journal.write('whoami', role=data.get('user', {}).get('role'),
                           contract=(data.get('contract') or {}).get('version'))

    # ------------------------------------------------ runs

    def drive(self, phase, op, run_id, keys):
        """Execute a sealed irreversible run to its end. Returns how many targets this invocation applied, or None
        when the run expired or was cancelled and must be planned again."""
        args = {'requestId': request_id('exec', run_id), 'runId': run_id}
        tool, last_done, still, applied, rows = 'admin_execute_irreversible', None, 0, 0, {}
        for _ in range(MAX_FOLLOW):
            answer = self.client.call(tool, args)
            code = answer.get('code')
            applied += len((answer.get('data') or {}).get('applied') or [])
            # Each call reports the targets it reached; a failure in an early slice is not repeated at the end.
            for row in self.rows(answer):
                rows[row.get('index')] = row
            if answer.get('ok'):
                self.journal.write('run.state', phase=phase, runId=run_id, op=op, state='succeeded',
                                   done=answer.get('done'))
                return applied
            if code == 'AWAITING_OWNER':
                awaiting = (answer.get('data') or {}).get('awaiting') or {}
                self.journal.write('run.state', phase=phase, runId=run_id, op=op, state='awaiting_owner',
                                   total=answer.get('total'))
                raise Stop('AWAITING_OWNER', 'The Owner must confirm this run in the Admin, then run the same '
                           'command again.', phase=phase, op=op, runId=run_id, targets=answer.get('total'),
                           adminPage=awaiting.get('path'), expiresAt=awaiting.get('expiresAt'))
            if code in ('PREVIEW_EXPIRED', 'PREVIEW_STALE', 'RUN_CANCELLED'):
                self.journal.write('run.state', phase=phase, runId=run_id, op=op,
                                   state='cancelled' if code == 'RUN_CANCELLED' else 'expired', code=code)
                return None
            follow = answer.get('next')
            if code in ('IN_PROGRESS', 'OUTCOME_UNKNOWN', 'QUEUED') and isinstance(follow, dict) \
                    and follow.get('tool') in ('admin_execute_irreversible', 'admin_execute'):
                done = (answer.get('remaining'), answer.get('done'))
                still = still + 1 if done == last_done else 0
                if still > 50:
                    raise Stop('FAILED', 'The run makes no progress.', phase=phase, runId=run_id)
                last_done = done
                self.sleep(min(follow.get('afterMs') or 0, 30_000) / 1000)
                tool, args = follow['tool'], follow['args']
                continue
            failed = [{'index': row.get('index'), 'key': keys[row['index']] if isinstance(row.get('index'), int)
                       and row['index'] < len(keys) else None, 'code': row.get('code')} for row in rows.values()]
            if phase == 'images':
                # The staged bytes of these are gone or unusable: the next run stages them again.
                for row in failed:
                    if row['key'] and row['code'] in UNSTAGED:
                        self.journal.write('image.unstaged', phase=phase, mediaId=row['key'], code=row['code'])
            self.journal.write('run.state', phase=phase, runId=run_id, op=op, state=answer.get('state') or 'failed',
                               code=code, failed=failed[:50])
            raise Stop('FAILED', 'The %s run did not complete (%s).' % (op, code), phase=phase, runId=run_id,
                       failed=failed[:50])
        raise Stop('FAILED', 'The run did not finish within the follow limit.', phase=phase, runId=run_id)

    def resume_open(self, phase):
        """Finish the run an earlier invocation left open. Returns the targets it applied now."""
        found = self.journal.open_run(phase)
        if found is None:
            return 0
        run_id, op, keys = found
        self.say('resuming the open %s run %s' % (phase, run_id))
        return self.drive(phase, op, run_id, keys) or 0

    def preview_and_run(self, phase, op, targets, keys):
        """One previewed irreversible run of `targets`, executed; returns the targets it applied. A run that ended
        without succeeding (expired, cancelled, failed or partial) is never reused: the attempt number in the
        requestId counts them, so the same targets plan a new run."""
        for _ in range(3):
            attempt = str(self.journal.attempt(phase))
            rid = request_id(phase, op, canonical(targets), attempt)
            chunks, chunk, size = [], [], 0
            for target in targets:
                length = len(canonical(target).encode('utf-8', 'surrogatepass'))
                if chunk and size + length > PREVIEW_CHUNK_BYTES:
                    chunks.append(chunk)
                    chunk, size = [], 0
                chunk.append(target)
                size += length
            chunks.append(chunk)
            call = {'requestId': rid, 'op': op, 'targets': chunks[0]}
            if len(chunks) > 1:
                call['expectedCount'] = len(targets)
            answer = self.client.call('admin_preview', call)
            for seq, more in enumerate(chunks[1:], start=1):
                if answer.get('code') not in ('IN_PROGRESS', 'OK') or not answer.get('runId'):
                    break
                answer = self.client.call('admin_preview', {'requestId': rid, 'previewId': answer['runId'],
                                                            'chunkSeq': seq, 'appendTargets': more})
            code = answer.get('code')
            if code in ('PREVIEW_EXPIRED', 'PREVIEW_STALE', 'RUN_CANCELLED'):
                self.journal.write('run.state', phase=phase, runId=answer.get('runId') or rid, op=op,
                                   state='expired', code=code)
                continue
            if answer.get('state') in RUN_TERMINAL and answer.get('state') != 'succeeded':
                # A replay of a run that ended badly before its end reached the journal.
                self.journal.write('run.state', phase=phase, runId=answer.get('runId') or rid, op=op,
                                   state=answer['state'], code=code)
                continue
            data = answer.get('data') or {}
            if not answer.get('ok') or not data.get('sealed'):
                raise Stop('FAILED', 'admin_preview of %s answered %s.' % (op, code), phase=phase,
                           issues=answer.get('issues', [])[:20])
            conflicts = (data.get('conflicts') or {}).get('rows', [])
            if (data.get('conflicts') or {}).get('count'):
                raise Stop('FAILED', 'The %s preview found conflicts; nothing ran.' % op, phase=phase,
                           runId=data['previewId'],
                           conflicts=[{'key': keys[row['index']] if isinstance(row.get('index'), int)
                                       and 0 <= row['index'] < len(keys) else None,
                                       'code': row.get('code')} for row in conflicts])
            self.journal.write('run.previewed', phase=phase, runId=data['previewId'], op=op, requestId=rid,
                               count=data.get('count'), needsOwnerConfirmation=data.get('needsOwnerConfirmation'),
                               keys=keys)
            if data.get('needsOwnerConfirmation'):
                self.say('%s: %d targets, past the Owner\'s threshold of %s: the run waits for the Owner'
                         % (op, data.get('count'), data.get('threshold')))
            applied = self.drive(phase, op, data['previewId'], keys)
            if applied is not None:
                return applied
        raise Stop('FAILED', 'The %s run kept expiring.' % op, phase=phase)

    # ------------------------------------------------ images

    def intent(self, image):
        copy = image['copy']
        return {'transferId': transfer_id(image['mediaId'], copy['sha256']),
                'catalogId': self.records[image['home']]['catalogId'], 'mediaId': image['mediaId'],
                'sha256': copy['sha256'], 'bytes': copy['bytes'], 'mimeType': 'image/jpeg',
                'md5Base64': copy['md5Base64'], 'alt': image['alt']}

    def registered(self, image):
        """The registered media of an image, or None when the server has none under its media id."""
        answer = self.read('media.ingest_verify', {'mediaId': image['mediaId']})
        if answer.get('ok'):
            data = answer['data']
            if not data.get('intact'):
                raise Stop('FAILED', 'A registered image is not intact in storage.', mediaId=image['mediaId'])
            return data['media']
        code = answer.get('code')
        if code == 'NOT_FOUND':
            return None
        if code == 'NOT_AVAILABLE':
            raise Stop('FAILED', 'The upload ops are off on this Admin (CMS_CATALOG_INGEST).')
        if code == 'OPERATION_REFUSED' and (answer.get('data') or {}).get('code') == 'INGEST_SERVER_HASH_DISABLED':
            # Without server reads the command cannot learn what is registered. media.ingest_start is no
            # substitute: it holds one of the account's open uploads and charges the hourly budget per call, and
            # it refuses a photo registered under another record (MEDIA_IDENTITY_CONFLICT).
            raise Stop('FAILED', 'This Admin does not hash stored images (CMS_CATALOG_INGEST_SERVER_SHA256 is off), '
                       'so the upload cannot read what is already registered. Nothing was written; run it '
                       'against an Admin with server hashing on.')
        raise Stop('FAILED', 'media.ingest_verify answered %s.' % code, mediaId=image['mediaId'])

    def stage(self, image):
        """Start and PUT one image. Returns its intent when staged, None when it turned out registered."""
        intent = self.intent(image)
        if self.journal.staged(image['mediaId'], intent['transferId']):
            # Staged by an earlier invocation and not lost since: no new signature, budget or PUT. If the bytes
            # are gone after all, the completion says INGEST_NOT_UPLOADED and the next run stages them again.
            return intent
        for attempt in range(3):
            answer = self.execute('media.ingest_start', [intent],
                                  request_id('start', image['mediaId'], canonical(intent), str(attempt)))
            row = ((answer.get('data') or {}).get('results') or [{}])[0]
            if not answer.get('ok'):
                raise Stop('FAILED', 'media.ingest_start answered %s.' % answer.get('code'),
                           mediaId=image['mediaId'], failed=self.rows(answer)[:5])
            if row.get('state') == 'registered':
                self.facts[image['mediaId']] = row['media']
                return None
            problem = ticket_problem(row, self.environment)
            if problem:
                raise Stop('FAILED', 'media.ingest_start gave an unusable ticket: %s.' % problem,
                           mediaId=image['mediaId'])
            status = self.put(row, image['copy']['path'])
            if 200 <= status < 300 or status == 409:
                # 409: forbid-overwrite met the bytes an earlier attempt staged under the same key.
                self.journal.write('image.staged', phase='images', mediaId=image['mediaId'],
                                   transferId=intent['transferId'], status=status)
                return intent
            if status == 403 and attempt < 2:
                continue  # the signature expired: start signs the same key again
            self.execute('media.ingest_abandon', [intent], request_id('abandon', image['mediaId'], str(attempt)))
            self.journal.write('image.abandoned', phase='images', mediaId=image['mediaId'], status=status)
            raise Stop('FAILED', 'The staging PUT failed (HTTP %s).' % (status or 'no answer'),
                       mediaId=image['mediaId'])
        raise Stop('FAILED', 'The staging PUT kept being refused.', mediaId=image['mediaId'])

    def images(self):
        if self.plan['images']:
            # Before anything else: an Admin that cannot hash stored images is refused here, with nothing written.
            probe = self.registered(self.plan['images'][0])
            if probe is not None:
                self.facts[self.plan['images'][0]['mediaId']] = probe
        self.created['images'] += self.resume_open('images')
        pending = []
        for image in self.plan['images']:
            if image['mediaId'] in self.facts:
                self.journal.write('image.present', phase='images', mediaId=image['mediaId'])
                continue
            media = self.registered(image)
            if media is None:
                pending.append(image)
            else:
                self.facts[image['mediaId']] = media
                self.journal.write('image.present', phase='images', mediaId=image['mediaId'])
        self.say('images: %d registered already, %d to upload' % (len(self.plan['images']) - len(pending),
                                                                    len(pending)))
        # The Admin holds at most 32 open uploads per account, so the images go in runs of STAGE_BATCH.
        for start in range(0, len(pending), STAGE_BATCH):
            staged, keys = [], []
            for image in pending[start:start + STAGE_BATCH]:
                intent = self.stage(image)
                if intent is not None:
                    staged.append(intent)
                    keys.append(image['mediaId'])
            if staged:
                self.created['images'] += self.preview_and_run('images', 'media.ingest_complete', staged, keys)
        for image in self.plan['images']:
            if image['mediaId'] not in self.facts:
                media = self.registered(image)
                if media is None:
                    raise Stop('FAILED', 'An image is still not registered after its run.', mediaId=image['mediaId'])
                self.facts[image['mediaId']] = media

    # ------------------------------------------------ records

    def content(self, record):
        media = []
        for entry in record['media']:
            facts = self.facts[entry['mediaId']]
            media.append({**entry, 'objectKey': facts['objectKey'], 'width': facts['width'],
                          'height': facts['height']})
        content = {'catalogId': record['catalogId'], 'sourceId': record['sourceId'], 'kind': 'object',
                   'title': record['title'], 'media': media}
        if record['evidence']:
            content['evidence'] = [{'text': line} for line in record['evidence']]
        if record.get('ownerNote'):
            content['ownerNote'] = record['ownerNote']
        return content

    def draft(self, record):
        answer = self.read('editorial.read-draft', {'id': record['catalogId']})
        if answer.get('ok'):
            return answer.get('data') or {}
        if answer.get('code') == 'NOT_FOUND':
            return None
        raise Stop('FAILED', 'editorial.read-draft answered %s.' % answer.get('code'), key=record['key'])

    def write_records(self):
        self.created['records'] += self.resume_open('records')
        missing = []
        for record in self.plan['records']:
            if self.draft(record) is None:
                missing.append(record)
            else:
                self.present.add(record['key'])
                self.journal.write('record.present', phase='records', key=record['key'],
                                   catalogId=record['catalogId'])
        self.say('records: %d present already, %d to create' % (len(self.plan['records']) - len(missing),
                                                                 len(missing)))
        if missing:
            self.created['records'] += self.preview_and_run(
                'records', 'editorial.save-draft', [{'content': self.content(record)} for record in missing],
                [record['key'] for record in missing])

    # ------------------------------------------------ relations

    def stored_relations(self, catalog):
        rows, page = [], 1
        while True:
            answer = self.read('list.relations', {'catalogId': catalog, 'page': page, 'pageSize': RELATIONS_PER_CALL})
            if not answer.get('ok'):
                raise Stop('FAILED', 'list.relations answered %s.' % answer.get('code'))
            data = answer.get('data') or {}
            rows += data.get('relations', [])
            if page >= (data.get('totalPages') or 1):
                return rows
            page += 1

    def relation_present(self, relation, stored):
        target = self.records[relation['target']]['catalogId']
        symmetric = manifest_format.RELATIONS.get(relation['type'], {}).get('symmetric', False)
        for row in stored:
            if row.get('type') == relation['type'] and (row.get('other') or {}).get('catalogId') == target \
                    and row.get('direction') == ('symmetric' if symmetric else 'outgoing'):
                if (row.get('note') or None) != relation.get('note'):
                    raise Stop('FAILED', 'A stored relation has another note; this command never edits one.',
                               source=relation['source'], target=relation['target'], type=relation['type'])
                return True
        return False

    def relations(self):
        cache, missing = {}, []
        for relation in self.plan['relations']:
            source = self.records[relation['source']]['catalogId']
            if source not in cache:
                cache[source] = self.stored_relations(source)
            if self.relation_present(relation, cache[source]):
                self.journal.write('relation.present', phase='relations', type=relation['type'],
                                   source=relation['source'], target=relation['target'])
            else:
                missing.append(relation)
        self.say('relations: %d present already, %d to create' % (len(self.plan['relations']) - len(missing),
                                                                   len(missing)))
        for start in range(0, len(missing), RELATIONS_PER_CALL):
            chunk = missing[start:start + RELATIONS_PER_CALL]
            targets = []
            for relation in chunk:
                target = {'source': self.records[relation['source']]['catalogId'], 'type': relation['type'],
                          'target': self.records[relation['target']]['catalogId']}
                if relation.get('note'):
                    target['note'] = relation['note']
                targets.append(target)
            answer = self.execute('relation.create', targets, request_id('relations', canonical(targets)))
            if not answer.get('ok'):
                failed = [{'source': chunk[row['index']]['source'], 'target': chunk[row['index']]['target'],
                           'type': chunk[row['index']]['type'], 'code': row.get('code')}
                          for row in self.rows(answer)
                          if isinstance(row.get('index'), int) and row['index'] < len(chunk)]
                self.journal.write('relations.failed', phase='relations', code=answer.get('code'), failed=failed[:50])
                raise Stop('FAILED', 'relation.create answered %s.' % answer.get('code'), failed=failed[:50])
            for relation in chunk:
                self.journal.write('relation.created', phase='relations', type=relation['type'],
                                   source=relation['source'], target=relation['target'])
            self.created['relations'] += len(chunk)

    # ------------------------------------------------ read-back

    def stored_items(self, record, name):
        """The stored rows of one array field (media or evidence) as admin_get view=full gives them, or None when
        the field does not fit one answer."""
        answer = self.client.call('admin_get', {'type': 'catalog', 'id': record['catalogId'], 'view': 'full',
                                                'fields': [name]})
        if not answer.get('ok'):
            raise Stop('FAILED', 'admin_get answered %s.' % answer.get('code'), key=record['key'])
        for field in (answer.get('data') or {}).get('fields', []):
            if field.get('name') == name:
                return (field.get('value') or []) if field.get('count') else []
        return None

    def window_hash(self, record, path):
        """The SHA-256 of one stored string, by admin_get's field window; None when there is no such string."""
        answer = self.client.call('admin_get', {'type': 'catalog', 'id': record['catalogId'], 'view': 'field',
                                                'field': path, 'maxChars': 1})
        return (answer.get('data') or {}).get('fieldHash') if answer.get('ok') else None

    @staticmethod
    def same_text(stored, expected):
        """A stored string as admin_get shows it: inline, or past 200 characters by its length and hash."""
        if isinstance(stored, dict):
            return stored.get('hash') == text_hash(expected)
        return stored == expected

    def content_differences(self, record, fields):
        """Which of the record's fields hold something other than this plan sends. Never edits anything."""
        differs = []
        title = fields.get('title') or {}
        if title.get('hash') != text_hash(record['title']):
            differs.append('title')
        note = fields.get('ownerNote') or {}
        if record.get('ownerNote'):
            if note.get('hash') != text_hash(record['ownerNote']):
                differs.append('ownerNote')
        elif note.get('state') == 'VALUE':
            differs.append('ownerNote')
        kind = (fields.get('kind') or {}).get('value')
        if kind is not None and kind != 'object':
            differs.append('kind')
        for name, count in (('media', len(record['media'])), ('evidence', len(record['evidence']))):
            if (fields.get(name) or {}).get('count', 0) != count:
                differs.append(name)
        if 'media' not in differs and record['media']:
            stored = self.stored_items(record, 'media')
            if stored is None:
                self.unchecked.append({'key': record['key'], 'field': 'media',
                                       'compared': 'mediaId and alt only: the list does not fit one answer'})
                for n, entry in enumerate(record['media']):
                    if self.window_hash(record, 'media.%d.mediaId' % n) != text_hash(entry['mediaId']) \
                            or self.window_hash(record, 'media.%d.alt' % n) != text_hash(entry['alt']):
                        differs.append('media')
                        break
            else:
                for entry, item in zip(record['media'], stored):
                    facts = self.facts.get(entry['mediaId']) or {}
                    if (item.get('mediaId'), item.get('position'), item.get('isRepresentative'), item.get('scope'),
                            list(item.get('parts') or []), item.get('width'), item.get('height')) != (
                            entry['mediaId'], entry['position'], entry['isRepresentative'], entry.get('scope'),
                            entry.get('parts', []), facts.get('width', item.get('width')),
                            facts.get('height', item.get('height'))) \
                            or not self.same_text(item.get('alt'), entry['alt']):
                        differs.append('media')
                        break
        if 'evidence' not in differs and record['evidence']:
            stored = self.stored_items(record, 'evidence')
            if stored is None:
                same = all(self.window_hash(record, 'evidence.%d.text' % n) == text_hash(line)
                           for n, line in enumerate(record['evidence']))
            else:
                same = all(self.same_text(item.get('text'), line) for item, line in zip(stored, record['evidence']))
            if not same:
                differs.append('evidence')
        return differs

    def readback(self):
        problems = []
        for record in self.plan['records']:
            data = self.draft(record)
            if data is None:
                problems.append({'key': record['key'], 'problem': 'record missing'})
                continue
            fields = {field.get('name'): field for field in data.get('fields', [])}
            differs = self.content_differences(record, fields)
            if differs:
                problems.append({'key': record['key'], 'problem': '%s with different content: %s' % (
                    'present before this run' if record['key'] in self.present else 'stored',
                    ', '.join(differs))})
            if data.get('state') not in (None, 'draft'):
                problems.append({'key': record['key'], 'problem': 'state is %s' % data.get('state')})
        verified = 0
        for image in self.plan['images']:
            answer = self.read('media.ingest_verify', {'mediaId': image['mediaId']})
            if answer.get('ok') and (answer.get('data') or {}).get('intact'):
                verified += 1
            else:
                problems.append({'mediaId': image['mediaId'], 'problem': 'not verified (%s)' % answer.get('code')})
        cache, present = {}, 0
        for relation in self.plan['relations']:
            source = self.records[relation['source']]['catalogId']
            if source not in cache:
                cache[source] = self.stored_relations(source)
            if self.relation_present(relation, cache[source]):
                present += 1
            else:
                problems.append({'relation': [relation['source'], relation['type'], relation['target']],
                                 'problem': 'missing'})
        summary = {'records': len(self.plan['records']), 'imagesVerified': verified, 'relationsPresent': present,
                   'problems': problems[:100], 'ok': not problems}
        if self.unchecked:
            summary['partlyCompared'] = self.unchecked[:100]
        self.journal.write('readback', ok=not problems, problems=len(problems))
        return summary

    def run(self):
        self.whoami()
        self.images()
        self.write_records()
        self.relations()
        return self.readback()


# ---------------------------------------------------------------- the command

def _key(args):
    if args.key_file:
        path = pathlib.Path(args.key_file)
        try:
            if path.stat().st_mode & 0o077:
                raise Stop('REFUSED', 'The key file must be readable by its owner only (chmod 600).')
            key = path.read_text(encoding='utf-8').strip()
        except OSError:
            raise Stop('REFUSED', 'The key file is not readable.') from None
    else:
        key = os.environ.get(ENV_KEY, '').strip()
    if not key or any(char.isspace() for char in key):
        raise Stop('REFUSED', 'No MCP key: set %s or pass --key-file.' % ENV_KEY)
    return key


def _plan_file(batch, export_sha, keys, settings, digest, counts, environment):
    return {'format': PLAN_FORMAT, 'version': PLAN_VERSION, 'batch': batch, 'exportSha256': export_sha,
            'idVersion': ID_VERSION, 'copy': settings, 'objects': keys, 'planSha256': digest,
            'environment': environment, 'counts': counts}


def run(args, say, converter=None, client_factory=None, put=None, sleep=time.sleep):
    """The upload command. Returns (exit code, result dict for stdout)."""
    batch_dir = pathlib.Path(args.batch).resolve()
    upload_dir = batch_dir / 'upload'
    try:
        if args.environment == 'production' and not args.owner_approved_production:
            raise Stop('REFUSED', 'A Production upload needs --owner-approved-production (the Owner\'s word for it).')
        endpoint = args.endpoint or os.environ.get(ENV_ENDPOINT) or (
            DEFAULT_ENDPOINT if args.environment == 'development' else None)
        if not endpoint:
            raise Stop('REFUSED', 'A Production upload names its endpoint (--endpoint or %s).' % ENV_ENDPOINT)
        problem = endpoint_problem(endpoint, args.environment)
        if problem:
            raise Stop('REFUSED', problem[0].upper() + problem[1:] + '.')
        objects = [key for key in (args.objects or '').split(',') if key] or None
        if objects and args.sample:
            raise Stop('REFUSED', 'Use --objects or --sample, not both.')
        if args.sample is not None and args.sample < 1:
            raise Stop('REFUSED', '--sample takes a positive number.')
        export, export_sha = load_export(batch_dir, args.reviewed)
        keys, added = select(export, objects, args.sample)
        if not keys:
            raise Stop('REFUSED', 'Nothing selected.')
        root = manifest_format.source_root(batch_dir, export)
        copier = copies_module.Copies(batch_dir, root, converter=converter)
        if converter is None and not copier.converter.available():
            raise Stop('REFUSED', 'macOS sips is needed to make the upload copies.')
        progress = (lambda done, total: say('copies %d / %d' % (done, total))
                    if total and (done % 25 == 0 or done == total) else None)
        plan = Planner(export, keys, copier, progress).build()
        counts = plan['counts']
        review = export.get('review') or {}
        warnings = []
        if review.get('manifestChangedSinceLastSave'):
            warnings.append('the manifest changed since the Owner last saved a correction')
        if added:
            plan['notes'].append('ancestors added so every part-of whole is in the run: %s' % ', '.join(added))
        result = {'batch': export['batch']['id'], 'exportSha256': export_sha, 'environment': args.environment,
                  'objects': len(keys), 'counts': counts, 'notes': plan['notes'], 'warnings': warnings,
                  'refusals': plan['refusals']}
        if plan['refusals']:
            return 1, {'status': 'REFUSED', 'message': '%d refusal(s): nothing was written.' % len(plan['refusals']),
                       **result}
        digest = plan_digest(plan)
        pinned = _plan_file(export['batch']['id'], export_sha, keys, copier.settings(), digest, counts,
                            args.environment)
        plan_path = upload_dir / 'plan.json'
        if not args.execute:
            upload_dir.mkdir(parents=True, exist_ok=True)
            plan_path.write_text(json.dumps(pinned, ensure_ascii=False, indent=1) + '\n', encoding='utf-8')
            return 0, {'status': 'DRY_RUN', **result, 'plan': str(plan_path.relative_to(batch_dir))}
        try:
            before = json.loads(plan_path.read_text(encoding='utf-8'))
        except (OSError, ValueError):
            raise Stop('REFUSED', 'Run the same command without --execute first: it pins the plan.') from None
        if before.get('planSha256') != digest or before.get('exportSha256') != export_sha \
                or before.get('environment') != args.environment:
            raise Stop('REFUSED', 'The plan changed since the dry-run (export, selection, copies or environment). '
                       'Run the dry-run again, check it, then execute.')
        key = _key(args)
        client = (client_factory or McpClient)(endpoint, key)
        journal = Journal(journal_path(upload_dir, args.environment, endpoint))
        journal.write('run.start', exportSha256=export_sha, planSha256=digest, environment=args.environment,
                      objects=len(keys))
        uploader = Uploader(plan, client, journal, args.environment, put=put or http_put, say=say, sleep=sleep)
        try:
            readback = uploader.run()
        except Stop as stop:
            journal.write('run.stop', status=stop.status)
            raise
        journal.write('run.end', created=uploader.created)
        return (0 if readback['ok'] else 1), {'status': 'DONE' if readback['ok'] else 'DONE_WITH_PROBLEMS',
                                              **result, 'created': uploader.created, 'readback': readback}
    except Stop as stop:
        return (3 if stop.status == 'AWAITING_OWNER' else 1), {'status': stop.status, 'message': stop.message,
                                                               **stop.details}
