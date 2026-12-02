"""A stand-in Admin for the upload tests: Admin MCP's native path (stateless JSON-RPC on /api/mcp) and a staging
store that takes signed PUTs, both on one loopback port. Synthetic data only.

It holds the ops the upload command calls, with the envelope, runs, previews, Owner confirmations, replays and the
refusals the real ops answer (packages/contracts/src/internal/admin-mcp, apps/admin/src/admin-mcp). It is not a
copy of the server: it checks what the command must get right and records every call.
"""
import base64
import hashlib
import json
import secrets
import threading
import urllib.parse
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

JS_WHITESPACE = frozenset('\t\n\x0b\x0c\r       　﻿'
                          + ''.join(chr(code) for code in range(0x2000, 0x200B)))
SYMMETRIC = {'same-text-different-carrier', 'part-of-same-work', 'same-site', 'related'}
INTENT_KEYS = {'transferId', 'catalogId', 'mediaId', 'sha256', 'bytes', 'mimeType', 'md5Base64', 'alt'}
TOOLS = ['admin_whoami', 'admin_find', 'admin_get', 'admin_read', 'admin_actions', 'admin_view_media', 'admin_job',
         'admin_preview', 'admin_execute', 'admin_execute_irreversible']


def trimmed(text):
    return text and text[0] not in JS_WHITESPACE and text[-1] not in JS_WHITESPACE


def text_hash(text):
    return hashlib.sha256(text.encode('utf-8')).hexdigest()


def units(text):
    return sum(2 if ord(char) > 0xFFFF else 1 for char in text)


def envelope(ok, code, **fields):
    answer = {'ok': ok, 'code': code, 'untrusted': [], 'meta': {}}
    answer.update({key: value for key, value in fields.items() if value is not None})
    return answer


def ok(data=None, **fields):
    return envelope(True, 'OK', data=data, **fields)


def fail(code, **fields):
    return envelope(False, code, **fields)


class FakeAdmin:
    def __init__(self, key, threshold=100, slice_size=4, ingest_on=True, dev_store=False, hash_off=False):
        self.key = key
        self.threshold = threshold
        self.slice = slice_size
        self.ingest_on = ingest_on
        self.dev_store = dev_store
        # CMS_CATALOG_INGEST_SERVER_SHA256=off: verify reads no bytes and answers INGEST_SERVER_HASH_DISABLED.
        self.hash_off = hash_off
        # The next N run executions find their run expired, as an unconfirmed run past its time does.
        self.expire_next = 0
        # admin_get's text cap: a field past it is cut whole, as toolResult cuts it.
        self.get_cap = 9000
        self.lock = threading.RLock()
        self.media = {}
        self.media_ids = 0
        self.staging = {}
        self.signatures = {}
        self.handed_out = []
        self.catalogs = {}
        self.bound = set()
        self.relations = []
        self.runs = {}
        self.previews = {}
        self.ledger = {}
        self.calls = []
        self.puts = 0
        self.conflicts = []
        self.server = ThreadingHTTPServer(('127.0.0.1', 0), self.handler())
        self.server.daemon_threads = True
        self.origin = 'http://127.0.0.1:%d' % self.server.server_port
        self.endpoint = self.origin + '/api/mcp'
        threading.Thread(target=self.server.serve_forever, kwargs={'poll_interval': 0.02}, daemon=True).start()

    def close(self):
        self.server.shutdown()
        self.server.server_close()

    # ------------------------------------------------ test hooks

    def confirm(self, run_id):
        self.runs[run_id]['confirmed'] = True

    def writes(self):
        return [call for call in self.calls if call[0] in ('admin_execute', 'admin_preview', 'admin_execute_irreversible')]

    # ------------------------------------------------ HTTP

    def handler(self):
        admin = self

        class Handler(BaseHTTPRequestHandler):
            protocol_version = 'HTTP/1.1'

            def log_message(self, *args):
                pass

            def _send(self, status, body=b'', kind='application/json'):
                self.send_response(status)
                self.send_header('Content-Type', kind)
                self.send_header('Content-Length', str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def do_POST(self):
                body = self.rfile.read(int(self.headers.get('Content-Length', 0)))
                if self.path != '/api/mcp':
                    return self._send(404)
                if self.headers.get('Authorization') != 'Bearer ' + admin.key:
                    return self._send(401, b'{"error":"unauthorized"}')
                if 'text/event-stream' not in self.headers.get('Accept', ''):
                    return self._send(406)
                message = json.loads(body)
                if message.get('method') == 'initialize':
                    result = {'protocolVersion': '2025-06-18', 'capabilities': {'tools': {}},
                              'serverInfo': {'name': 'artvenn-admin', 'version': '2026-12-02.2'}}
                elif message.get('method') == 'tools/call':
                    params = message['params']
                    with admin.lock:
                        answer = admin.call(params['name'], params.get('arguments') or {})
                    result = {'content': [{'type': 'text', 'text': json.dumps(answer, ensure_ascii=False)}],
                              'structuredContent': answer, 'isError': not answer['ok']}
                else:
                    return self._send(200, json.dumps({'jsonrpc': '2.0', 'id': message.get('id'),
                                                       'error': {'code': -32601, 'message': 'no'}}).encode())
                self._send(200, json.dumps({'jsonrpc': '2.0', 'id': message['id'], 'result': result},
                                           ensure_ascii=False).encode())

            def do_PUT(self):
                body = self.rfile.read(int(self.headers.get('Content-Length', 0)))
                url = urllib.parse.urlsplit(self.path)
                query = urllib.parse.parse_qs(url.query)
                signature = query.get('token' if admin.dev_store else 'X-Amz-Signature', [''])[0]
                with admin.lock:
                    admin.puts += 1
                    signed = admin.signatures.get(signature)
                    if signed is None or signed['path'] != url.path:
                        return self._send(403)
                    headers = signed['headers']
                    md5 = base64.b64encode(hashlib.md5(body).digest()).decode()
                    sent = {name: self.headers.get(name) for name in headers}
                    if sent != headers or md5 != headers['content-md5'] or str(len(body)) != headers['content-length']:
                        return self._send(400)
                    if signed['key'] in admin.staging:
                        return self._send(409)
                    admin.staging[signed['key']] = body
                self._send(200)

        return Handler

    # ------------------------------------------------ dispatch

    def call(self, tool, args):
        op = args.get('op')
        self.calls.append((tool, op))
        if tool == 'admin_whoami':
            return ok({'path': 'native', 'user': {'id': 9, 'role': 'ai_operator'},
                       'key': {'id': 3, 'expiresAt': '2027-01-01T00:00:00.000Z', 'toolProfile': 'full'},
                       'paused': False, 'tools': TOOLS, 'playbook': [],
                       'byteChannel': {'available': self.ingest_on, 'directions': ['upload'],
                                       'unavailable': ['download']},
                       'contract': {'version': '2026-12-02.2', 'catalog': '0' * 16, 'tools': '0' * 16}})
        if tool == 'admin_read':
            return self.read(op, args.get('input') or {})
        if tool == 'admin_get':
            return self.get(args)
        if tool == 'admin_execute':
            return self.execute(args)
        if tool == 'admin_preview':
            return self.preview(args)
        if tool == 'admin_execute_irreversible':
            return self.run(args)
        return fail('UNKNOWN_OP')

    def replayed(self, tool, args):
        """The same requestId with the same payload replays; with another payload it is refused."""
        key = (tool, args['requestId'])
        payload = json.dumps({k: v for k, v in args.items() if k != 'requestId'}, sort_keys=True)
        if key in self.ledger and self.ledger[key][0] != payload:
            self.conflicts.append(key)
            return fail('IDEMPOTENCY_CONFLICT')
        if key in self.ledger:
            return self.ledger[key][1]
        return None

    # ------------------------------------------------ reads

    def read(self, op, data):
        if op == 'media.ingest_verify':
            if not self.ingest_on:
                return fail('NOT_AVAILABLE', data={'unavailable': 'ingest_off'})
            if self.hash_off:
                return fail('OPERATION_REFUSED', data={'code': 'INGEST_SERVER_HASH_DISABLED'})
            media = self.media.get(data.get('mediaId'))
            if media is None:
                return fail('NOT_FOUND')
            return ok({'media': media, 'intact': True, 'validatedBytes': media['filesize'],
                       'validatedSha256': media['sha256']})
        if op == 'editorial.read-draft':
            record = self.catalogs.get(data.get('id'))
            if record is None:
                return fail('NOT_FOUND')
            content = record['content']
            return ok({'type': 'catalog', 'id': record['id'], 'state': 'draft', 'revision': 1,
                       'fields': [{'name': 'catalogId', 'state': 'VALUE', 'value': content['catalogId']},
                                  {'name': 'kind', 'state': 'VALUE', 'value': content['kind']},
                                  {'name': 'title', 'state': 'VALUE', 'length': len(content['title']),
                                   'hash': text_hash(content['title'])},
                                  {'name': 'media', 'state': 'VALUE' if content['media'] else 'ABSENT',
                                   'count': len(content['media'])},
                                  {'name': 'evidence', 'state': 'VALUE' if content.get('evidence') else 'ABSENT',
                                   'count': len(content.get('evidence', []))},
                                  {'name': 'ownerNote', 'state': 'VALUE', 'hash': text_hash(content['ownerNote'])}
                                  if content.get('ownerNote') else {'name': 'ownerNote', 'state': 'ABSENT'}]})
        if op == 'list.relations':
            catalog = data.get('catalogId')
            if catalog not in self.catalogs:
                return fail('NOT_FOUND')
            rows = []
            for relation in self.relations:
                if catalog not in (relation['source'], relation['target']):
                    continue
                other = relation['target'] if relation['source'] == catalog else relation['source']
                direction = 'symmetric' if relation['type'] in SYMMETRIC else (
                    'outgoing' if relation['source'] == catalog else 'incoming')
                row = {'id': relation['id'], 'type': relation['type'], 'direction': direction, 'label': '-',
                       'other': {'id': self.catalogs[other]['id'], 'catalogId': other}}
                if relation.get('note'):
                    row['note'] = relation['note']
                rows.append(row)
            size, page = data.get('pageSize', 50), data.get('page', 1)
            pages = max(1, -(-len(rows) // size))
            return ok({'record': {'id': self.catalogs[catalog]['id'], 'catalogId': catalog},
                       'relations': rows[(page - 1) * size:page * size], 'totalDocs': len(rows), 'page': page,
                       'totalPages': pages})
        return fail('UNKNOWN_OP')

    def get(self, args):
        """admin_get on a Catalog: view=full of array fields, as records.ts fullFieldOf gives them (no objectKey, a
        string past 200 characters by length and hash), and view=field windows, which carry the field's hash."""
        record = self.catalogs.get(args.get('id'))
        if args.get('type') != 'catalog' or record is None:
            return fail('NOT_FOUND')
        content = record['content']
        if args.get('view') == 'field':
            name, index, leaf = (args['field'].split('.') + [None, None])[:3]
            try:
                text = content[name][int(index)][leaf]
            except (KeyError, IndexError, TypeError, ValueError):
                return fail('INPUT_INVALID')
            if not isinstance(text, str):
                return fail('INPUT_INVALID')
            return ok({'field': args['field'], 'fieldState': 'VALUE', 'fieldHash': text_hash(text),
                       'totalLength': len(text), 'offset': 0, 'text': text[:args.get('maxChars', 2000)]})

        def bounded(value):
            return {'length': len(value), 'hash': text_hash(value)} if isinstance(value, str) and len(value) > 200 \
                else value

        fields = []
        for name in args.get('fields') or []:
            items = [{key: bounded(value) for key, value in item.items() if key != 'objectKey'}
                     for item in content.get(name, [])]
            field = {'name': name, 'state': 'VALUE' if items else 'ABSENT', 'count': len(items)}
            if items:
                field['value'] = items
            fields.append(field)
        if len(json.dumps(fields, ensure_ascii=False).encode()) > self.get_cap:
            answer = ok({'type': 'catalog', 'id': record['id'], 'view': 'full', 'fields': []})
            answer['meta'] = {'truncated': True}
            return answer
        return ok({'type': 'catalog', 'id': record['id'], 'view': 'full', 'fields': fields})

    # ------------------------------------------------ writes

    def grouped(self, outcomes):
        data = {}
        for outcome in outcomes:
            data.setdefault(outcome['state'], []).append(
                outcome.get('ref', '#%d' % outcome['index']) if outcome['state'] in ('applied', 'already_applied')
                else {'index': outcome['index'], 'code': outcome['code']})
        results = [dict(outcome['result'], index=outcome['index']) for outcome in outcomes if 'result' in outcome]
        if results:
            data['results'] = results
        return data

    def summary(self, outcomes, **fields):
        bad = [outcome for outcome in outcomes if outcome['state'] not in ('applied', 'already_applied')]
        data = self.grouped(outcomes)
        if not bad:
            replay = all(outcome['state'] == 'already_applied' for outcome in outcomes)
            answer = ok(data, done=len(outcomes), **fields)
            if replay:
                answer['meta'] = {'replayed': True}
            return answer
        return fail(bad[0]['code'] if len(bad) == 1 else 'PARTIAL', data=data, done=len(outcomes), **fields)

    def execute(self, args):
        if args.get('op') == 'media.ingest_complete':
            return fail('USE_EXECUTE_IRREVERSIBLE')
        if args['op'].startswith('media.ingest') and not self.ingest_on:
            return fail('NOT_AVAILABLE', data={'unavailable': 'ingest_off'})
        if len(args.get('targets', [])) > 100:
            return fail('USE_PREVIEW')
        replay = self.replayed('admin_execute', args)
        if replay is not None and args['op'] not in ('media.ingest_start',):
            return replay
        if replay is not None and replay['code'] == 'IDEMPOTENCY_CONFLICT':
            return replay
        outcomes = [self.apply(args['op'], target, n) for n, target in enumerate(args.get('targets') or [args['input']])]
        answer = self.summary(outcomes)
        self.ledger[('admin_execute', args['requestId'])] = (
            json.dumps({k: v for k, v in args.items() if k != 'requestId'}, sort_keys=True), answer)
        return answer

    def apply(self, op, target, index):
        try:
            if op == 'media.ingest_start':
                return self.start(target, index)
            if op == 'media.ingest_abandon':
                key = self.staging_key(target)
                state = 'abandoned' if self.staging.pop(key, None) is not None else 'absent'
                return {'index': index, 'state': 'applied', 'result': {'ingestId': key[-64:], 'state': state}}
            if op == 'relation.create':
                return self.relate(target, index)
            if op == 'editorial.save-draft':
                if target['content']['catalogId'] not in self.bound:
                    return {'index': index, 'state': 'failed', 'code': 'PREVIEW_REQUIRED'}
                return {'index': index, 'state': 'failed', 'code': 'IDENTITY_ALREADY_BOUND'}
            if op == 'media.ingest_complete':
                return self.complete(target, index)
            if op == 'editorial.save-draft:create':
                return self.create(target, index)
        except KeyError:
            return {'index': index, 'state': 'failed', 'code': 'INPUT_INVALID'}
        return {'index': index, 'state': 'failed', 'code': 'UNKNOWN_OP'}

    def staging_key(self, intent):
        digest = hashlib.sha256(json.dumps(intent, sort_keys=True).encode()).hexdigest()
        return 'catalog-ingest/v1/%s/%s' % (digest[:2], digest)

    def start(self, intent, index):
        if set(intent) != INTENT_KEYS or intent['mimeType'] != 'image/jpeg' or not trimmed(intent['alt']):
            return {'index': index, 'state': 'failed', 'code': 'INGEST_INPUT_INVALID'}
        media = self.media.get(intent['mediaId'])
        if media is not None:
            same = (media['catalogId'], media['sha256'], media['filesize'], media['alt']) == (
                intent['catalogId'], intent['sha256'], intent['bytes'], intent['alt'])
            if not same:
                return {'index': index, 'state': 'failed', 'code': 'MEDIA_IDENTITY_CONFLICT'}
            return {'index': index, 'state': 'already_applied', 'ref': media['id'],
                    'result': {'state': 'registered', 'media': media}}
        key = self.staging_key(intent)
        signature = secrets.token_hex(32)
        headers = {'content-length': str(intent['bytes']), 'content-type': intent['mimeType'],
                   'x-cos-forbid-overwrite': 'true', 'content-md5': intent['md5Base64']}
        if self.dev_store:
            # The Admin's Development store: a PUT to its own route, named by the ingest id.
            path = '/api/editorial/media-ingest/dev-put/' + key[-64:]
            query = urllib.parse.urlencode({'expires': 1764670200, 'length': intent['bytes'], 'token': signature})
            url = '%s%s?%s' % (self.origin, path, query)
        else:
            path = '/synthetic-bucket/' + key
            url = '%s%s?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Expires=600&X-Amz-Signature=%s' % (
                self.origin, path, signature)
        self.signatures[signature] = {'key': key, 'path': path, 'headers': headers}
        self.handed_out += [url, signature]
        return {'index': index, 'state': 'applied',
                'result': {'state': 'upload', 'ingestId': key[-64:],
                           'upload': {'method': 'PUT', 'url': url, 'headers': headers,
                                      'expiresAt': '2026-12-02T10:10:00.000Z'}}}

    def complete(self, intent, index):
        media = self.media.get(intent['mediaId'])
        if media is not None:
            return {'index': index, 'state': 'already_applied', 'ref': media['id'],
                    'result': {'media': media, 'reused': True}}
        key = self.staging_key(intent)
        body = self.staging.get(key)
        if body is None:
            return {'index': index, 'state': 'failed', 'code': 'INGEST_NOT_UPLOADED'}
        if hashlib.sha256(body).hexdigest() != intent['sha256'] or len(body) != intent['bytes']:
            return {'index': index, 'state': 'failed', 'code': 'INGEST_HASH_MISMATCH'}
        del self.staging[key]
        self.media_ids += 1
        media = {'id': self.media_ids, 'mediaId': intent['mediaId'], 'catalogId': intent['catalogId'],
                 'objectKey': 'editorial/%s/%s-%s.jpg' % (intent['catalogId'], intent['mediaId'], intent['sha256']),
                 'sha256': intent['sha256'], 'mimeType': 'image/jpeg', 'filesize': intent['bytes'],
                 'filename': intent['mediaId'] + '.jpg', 'width': 800 + self.media_ids, 'height': 600,
                 'alt': intent['alt']}
        self.media[intent['mediaId']] = media
        return {'index': index, 'state': 'applied', 'ref': media['id'], 'result': {'media': media, 'reused': False}}

    def create(self, command, index):
        content = command['content']
        if content['catalogId'] in self.bound or content['sourceId'] in self.bound:
            return {'index': index, 'state': 'failed', 'code': 'IDENTITY_ALREADY_BOUND'}
        if content['kind'] != 'object' or not trimmed(content['title']):
            return {'index': index, 'state': 'failed', 'code': 'CONTENT_INVALID'}
        for item in content['media']:
            media = self.media.get(item['mediaId'])
            if media is None or (media['objectKey'], media['width'], media['height']) != (
                    item['objectKey'], item['width'], item['height']) or not trimmed(item['alt']):
                return {'index': index, 'state': 'failed', 'code': 'MEDIA_REFERENCE_INVALID'}
        evidence = content.get('evidence', [])
        if len(evidence) > 200 or any(not trimmed(e['text']) or units(e['text']) > 8000 for e in evidence):
            return {'index': index, 'state': 'failed', 'code': 'CONTENT_INVALID'}
        note = content.get('ownerNote')
        if note is not None and (not trimmed(note) or units(note) > 2000):
            return {'index': index, 'state': 'failed', 'code': 'CONTENT_INVALID'}
        self.bound |= {content['catalogId'], content['sourceId']}
        record = {'id': len(self.catalogs) + 1, 'content': content}
        self.catalogs[content['catalogId']] = record
        return {'index': index, 'state': 'applied', 'ref': record['id'],
                'result': {'id': record['id'], 'catalogId': content['catalogId'], 'revision': 1,
                           'fingerprint': '0' * 64, 'noRereadNeeded': True}}

    def relate(self, target, index):
        source, kind, other = target['source'], target['type'], target['target']
        if source not in self.catalogs or other not in self.catalogs:
            return {'index': index, 'state': 'failed', 'code': 'RECORD_UNAVAILABLE'}
        if source == other:
            return {'index': index, 'state': 'failed', 'code': 'RELATION_SELF'}
        if kind in SYMMETRIC and self.catalogs[other]['id'] < self.catalogs[source]['id']:
            source, other = other, source
        for relation in self.relations:
            if (relation['source'], relation['type'], relation['target']) == (source, kind, other):
                if relation.get('note') != target.get('note'):
                    return {'index': index, 'state': 'failed', 'code': 'RELATION_EXISTS'}
                return {'index': index, 'state': 'already_applied', 'ref': relation['id']}
        if kind == 'part-of':
            if any(r['type'] == 'part-of' and r['source'] == source for r in self.relations):
                return {'index': index, 'state': 'failed', 'code': 'RELATION_WHOLE_EXISTS'}
            walk = other
            while walk is not None:
                if walk == source:
                    return {'index': index, 'state': 'failed', 'code': 'RELATION_CYCLE'}
                walk = next((r['target'] for r in self.relations if r['type'] == 'part-of' and r['source'] == walk),
                            None)
        relation = {'id': len(self.relations) + 1, 'source': source, 'type': kind, 'target': other}
        if target.get('note'):
            relation['note'] = target['note']
        self.relations.append(relation)
        return {'index': index, 'state': 'applied', 'ref': relation['id']}

    # ------------------------------------------------ runs

    def preview_answer(self, run):
        data = {'previewId': run['runId'], 'op': run['op'], 'class': run['klass'], 'count': len(run['targets']),
                'sample': [], 'conflicts': {'count': len(run['conflicts']), 'rows': run['conflicts'][:20]},
                'consequences': ['identity_bound_permanently'], 'userNotifications': 0,
                'needsOwnerConfirmation': run['klass'] == 'irreversible' and len(run['targets']) > self.threshold,
                'threshold': self.threshold, 'expiresAt': '2026-12-02T10:15:00.000Z',
                'sealed': run['state'] != 'planning'}
        if run['state'] == 'planning':
            return fail('IN_PROGRESS', data=data, runId=run['runId'], state='planning', done=len(run['targets']))
        return ok(data, runId=run['runId'], state=run['state'])

    def preview(self, args):
        if 'previewId' not in args:
            replay = self.replayed('admin_preview', args)
            if replay is not None:
                if replay['code'] == 'IDEMPOTENCY_CONFLICT':
                    return replay
                return self.preview_answer(self.runs[replay['runId']])
        else:
            run = self.runs.get(args['previewId'])
            if run is None or run['requestId'] != args['requestId'] or args['chunkSeq'] != run['chunks'] + 1:
                return fail('INPUT_INVALID')
            run['chunks'] += 1
            run['targets'] += args['appendTargets']
            if len(run['targets']) >= run['expected']:
                run['state'] = 'previewed'
            answer = self.preview_answer(run)
            self.ledger[('admin_preview', args['requestId'] + ':%d' % args['chunkSeq'])] = ('', answer)
            return answer
        op = args['op']
        if op == 'media.ingest_complete' and not self.ingest_on:
            return fail('NOT_AVAILABLE', data={'unavailable': 'ingest_off'})
        targets = list(args['targets'])
        if op == 'media.ingest_complete':
            klass = 'irreversible'
            conflicts = []
        elif op == 'editorial.save-draft':
            klass = 'irreversible'
            conflicts = [{'index': n, 'code': 'IDENTITY_ALREADY_BOUND'} for n, target in enumerate(targets)
                         if target['content']['catalogId'] in self.bound]
        else:
            return fail('UNKNOWN_OP')
        run = {'runId': str(uuid.uuid4()), 'op': op, 'klass': klass, 'targets': targets, 'conflicts': conflicts,
               'state': 'planning' if args.get('expectedCount', 0) > len(targets) else 'previewed',
               'expected': args.get('expectedCount', len(targets)), 'chunks': 0, 'cursor': 0,
               'requestId': args['requestId'], 'confirmed': False, 'outcomes': []}
        self.runs[run['runId']] = run
        answer = self.preview_answer(run)
        self.ledger[('admin_preview', args['requestId'])] = (
            json.dumps({k: v for k, v in args.items() if k != 'requestId'}, sort_keys=True), answer)
        return answer

    def run(self, args):
        run = self.runs.get(args.get('previewId') or args.get('runId'))
        if run is None:
            return fail('NOT_FOUND')
        if run['state'] in ('previewed', 'awaiting_owner') and self.expire_next > 0:
            self.expire_next -= 1
            run['state'] = 'expired'
        if run['state'] == 'expired':
            return fail('PREVIEW_EXPIRED', runId=run['runId'])
        if run['state'] in ('succeeded', 'partial', 'failed'):
            return self.summary(run['outcomes'], runId=run['runId'], state=run['state'], total=len(run['targets']))
        if len(run['targets']) > self.threshold and not run['confirmed']:
            run['state'] = 'awaiting_owner'
            return fail('AWAITING_OWNER', runId=run['runId'], state='awaiting_owner', total=len(run['targets']),
                        data={'awaiting': {'path': '/admin/mcp-control', 'expiresAt': '2026-12-03T10:00:00.000Z'}})
        run['state'] = 'running'
        size = self.slice if run['op'] == 'media.ingest_complete' else 100
        op = 'editorial.save-draft:create' if run['op'] == 'editorial.save-draft' else run['op']
        batch = []
        while run['cursor'] < len(run['targets']) and len(batch) < size:
            outcome = self.apply(op, run['targets'][run['cursor']], run['cursor'])
            batch.append(outcome)
            run['outcomes'].append(outcome)
            run['cursor'] += 1
        if run['cursor'] < len(run['targets']):
            # A target that failed does not stop the run: the next call goes on with the rest.
            answer = self.summary(batch)
            return fail('IN_PROGRESS', data=answer.get('data'), runId=run['runId'], state='running',
                        done=run['cursor'], total=len(run['targets']), remaining=len(run['targets']) - run['cursor'],
                        next={'tool': 'admin_execute_irreversible',
                              'args': {'requestId': args['requestId'], 'runId': run['runId']}})
        bad = [o for o in run['outcomes'] if o['state'] not in ('applied', 'already_applied')]
        run['state'] = 'succeeded' if not bad else ('failed' if len(bad) == len(run['outcomes']) else 'partial')
        return self.summary(batch, runId=run['runId'], state=run['state'], total=len(run['targets']))
