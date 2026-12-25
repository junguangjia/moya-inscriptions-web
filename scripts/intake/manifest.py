"""The intake manifest: one versioned local file per batch, produced by the agent and never written by the workbench.

A batch directory holds:

  manifest.json   the agent's work for this round (this module reads and checks it)
  state/          the Owner's corrections, written only by the workbench
  cache/          previews the workbench makes from the source photos; safe to delete

`validate` returns every problem it finds as a short sentence; an empty list means the workbench and `export` accept
the manifest.
"""
import hashlib
import json
import pathlib
import re

FORMAT = 'artvenn-intake-manifest'
# `export` writes the same shape plus a `review` entry per object, under its own format name.
REVIEWED_FORMAT = 'artvenn-intake-reviewed'
VERSION = 1
MAX_BYTES = 256 * 1024 * 1024

# 拍摄范围: fixed options, optional per photo of an object (None = 未指定).
SCOPES = {
    'environment': '环境',
    'whole': '整体',
    'detail': '局部',
    'label': '展签或说明牌',
    'other': '其他',
}
# The four local certainty tiers. They guide the Owner's review and are not uploaded.
CERTAINTY = {
    'confirmed': '身份已确定',
    'probable': '大概确定 · 有候选',
    'partial': '部分信息已定 · 尚有缺项',
    'unknown': '具体身份未定',
}
# Typed relations between two objects. `symmetric` relations read the same from either side.
RELATIONS = {
    'same-text-different-carrier': {'label': '同文异载体', 'reverse': '同文异载体', 'symmetric': True},
    'rubbing-of': {'label': '是…的拓本', 'reverse': '有拓本', 'symmetric': False},
    'copy-of': {'label': '是…的摹刻或翻刻', 'reverse': '有摹刻或翻刻', 'symmetric': False},
    'part-of-same-work': {'label': '同一件的不同部分', 'reverse': '同一件的不同部分', 'symmetric': True},
    'same-site': {'label': '同处', 'reverse': '同处', 'symmetric': True},
    'related': {'label': '相关', 'reverse': '相关', 'symmetric': True},
}
# The server relation an object's `parent` becomes: the object is a part of its parent. It is never listed in
# `relations`: `parent` stays the only way to name it, so a manifest names each object's whole once.
PARENT_RELATION = {
    'part-of': {'label': '是…的一部分', 'reverse': '有部分', 'symmetric': False},
}
CATALOG_KINDS = {'inscription', 'calligraphy'}
ROTATIONS = {0, 90, 180, 270}
UPLOAD = {'keep', 'skip'}
STILL_SUFFIXES = {'.jpg', '.jpeg', '.heic', '.png', '.tif', '.tiff'}

_KEY = re.compile(r'[^\s/\\]{1,120}')
_SHA = re.compile(r'[0-9a-f]{64}')
_PHOTO_KEYS = {'index', 'sha256', 'path', 'bytes', 'width', 'height', 'capturedAt', 'camera', 'lens', 'rotation',
               'duplicateOf', 'livePairOf', 'candidate', 'upload', 'uploadNote', 'observation', 'visibleText',
               'basis', 'open'}
_OBJECT_KEYS = {'key', 'title', 'kind', 'catalogKind', 'certainty', 'certaintyReason', 'isContext', 'parent',
                'photos', 'representatives', 'known', 'candidates', 'open', 'evidence', 'sources', 'links'}
_MEMBER_KEYS = {'index', 'scope', 'parts'}
_RELATION_KEYS = {'from', 'type', 'to', 'note'}
_CANDIDATE_KEYS = {'path', 'bytes', 'width', 'height'}


class ManifestError(ValueError):
    """The manifest cannot be used; `problems` lists why."""

    def __init__(self, problems):
        super().__init__('; '.join(problems[:5]))
        self.problems = problems


def _text(value, limit):
    return isinstance(value, str) and len(value) <= limit and not any(ord(c) < 32 and c not in '\n\t' for c in value)


def _texts(value, limit=4000):
    return isinstance(value, list) and all(_text(item, limit) for item in value)


def _whole(value, low=0):
    return type(value) is int and value >= low


def _facts(value):
    return isinstance(value, dict) and all(_text(k, 120) and k and _text(v, 4000) for k, v in value.items())


def _relative(value):
    if not _text(value, 1024) or not value or value.startswith(('/', '~')) or '\\' in value:
        return False
    return all(part not in ('', '.', '..') for part in value.split('/'))


def clean_parts(value):
    """物件部位 tags: short free text, no duplicates, order kept. Returns None when the value is not acceptable."""
    if not isinstance(value, list) or len(value) > 12:
        return None
    result = []
    for item in value:
        if not _text(item, 40) or not item.strip() or '\n' in item:
            return None
        if item.strip() not in result:
            result.append(item.strip())
    return result


def validate(manifest):
    """Every structural problem, as sentences. Does not touch the disk."""
    problems = []
    add = problems.append
    if not isinstance(manifest, dict):
        return ['the manifest is not a JSON object']
    if manifest.get('format') != FORMAT:
        add('format must be "%s"' % FORMAT)
    if manifest.get('version') != VERSION:
        add('version must be %d' % VERSION)
    batch = manifest.get('batch')
    if not isinstance(batch, dict) or not _KEY.fullmatch(str(batch.get('id', ''))) or not _text(batch.get('title'), 200) \
            or not batch.get('title') or not _text(batch.get('sourceRoot'), 1024) or not batch.get('sourceRoot'):
        add('batch needs id, title and sourceRoot')
    photos, objects, relations = manifest.get('photos'), manifest.get('objects'), manifest.get('relations', [])
    if not isinstance(photos, list) or not isinstance(objects, list) or not isinstance(relations, list):
        return problems + ['photos, objects and relations must be lists']

    indices = set()
    for n, photo in enumerate(photos):
        where = 'photo %s' % (photo.get('index') if isinstance(photo, dict) else n)
        if not isinstance(photo, dict):
            add('%s is not an object' % where)
            continue
        if set(photo) - _PHOTO_KEYS:
            add('%s has unknown fields: %s' % (where, ', '.join(sorted(set(photo) - _PHOTO_KEYS))))
        index = photo.get('index')
        if not _whole(index, 1):
            add('%s: index must be a positive whole number' % where)
        elif index in indices:
            add('%s: duplicate photo index' % where)
        else:
            indices.add(index)
        if not _SHA.fullmatch(str(photo.get('sha256', ''))):
            add('%s: sha256 must be 64 lowercase hex characters' % where)
        if not _relative(photo.get('path')):
            add('%s: path must be relative to the source root' % where)
        elif pathlib.PurePosixPath(photo['path']).suffix.lower() not in STILL_SUFFIXES:
            add('%s: path is not a still image' % where)
        if not _whole(photo.get('bytes'), 1):
            add('%s: bytes must be a positive whole number' % where)
        for name in ('width', 'height'):
            if photo.get(name) is not None and not _whole(photo[name], 1):
                add('%s: %s must be a positive whole number' % (where, name))
        if photo.get('rotation', 0) not in ROTATIONS:
            add('%s: rotation must be 0, 90, 180 or 270' % where)
        if photo.get('upload', 'keep') not in UPLOAD:
            add('%s: upload must be keep or skip' % where)
        for name, limit in (('capturedAt', 40), ('camera', 200), ('lens', 200), ('uploadNote', 500),
                            ('observation', 8000), ('visibleText', 20000)):
            if photo.get(name) is not None and not _text(photo[name], limit):
                add('%s: %s must be text' % (where, name))
        for name in ('basis', 'open'):
            if name in photo and not _texts(photo[name]):
                add('%s: %s must be a list of text' % (where, name))
        candidate = photo.get('candidate')
        if candidate is not None and (
                not isinstance(candidate, dict) or set(candidate) - _CANDIDATE_KEYS or not _relative(candidate.get('path'))
                or pathlib.PurePosixPath(candidate['path']).suffix.lower() not in STILL_SUFFIXES
                or not _whole(candidate.get('bytes'), 1)):
            add('%s: candidate needs a relative image path and bytes' % where)
    for photo in photos:
        if not isinstance(photo, dict):
            continue
        where = 'photo %s' % photo.get('index')
        duplicate = photo.get('duplicateOf')
        if duplicate is not None and (duplicate not in indices or duplicate == photo.get('index')):
            add('%s: duplicateOf names an unknown photo' % where)
        pair = photo.get('livePairOf', [])
        if not isinstance(pair, list) or any(i not in indices for i in pair):
            add('%s: livePairOf names an unknown photo' % where)

    keys = {}
    for n, obj in enumerate(objects):
        where = 'object %s' % (obj.get('key') if isinstance(obj, dict) else n)
        if not isinstance(obj, dict):
            add('%s is not an object' % where)
            continue
        if set(obj) - _OBJECT_KEYS:
            add('%s has unknown fields: %s' % (where, ', '.join(sorted(set(obj) - _OBJECT_KEYS))))
        key = obj.get('key')
        if not isinstance(key, str) or not _KEY.fullmatch(key) or key.startswith('user:'):
            add('%s: key must be short text without spaces or slashes, and not start with "user:"' % where)
        elif key in keys:
            add('%s: duplicate object key' % where)
        else:
            keys[key] = obj
        if not _text(obj.get('title'), 120) or not obj.get('title', '').strip():
            add('%s: title is required (120 characters at most)' % where)
        if obj.get('certainty') not in CERTAINTY:
            add('%s: certainty must be one of %s' % (where, ', '.join(CERTAINTY)))
        if obj.get('catalogKind') is not None and obj['catalogKind'] not in CATALOG_KINDS:
            add('%s: catalogKind must be inscription, calligraphy or absent' % where)
        if not isinstance(obj.get('isContext', False), bool):
            add('%s: isContext must be true or false' % where)
        for name, limit in (('kind', 200), ('certaintyReason', 4000)):
            if obj.get(name) is not None and not _text(obj[name], limit):
                add('%s: %s must be text' % (where, name))
        for name in ('known', 'candidates', 'links'):
            if name in obj and not _facts(obj[name]):
                add('%s: %s must map short labels to text' % (where, name))
        for name in ('open', 'evidence'):
            if name in obj and not _texts(obj[name]):
                add('%s: %s must be a list of text' % (where, name))
        sources = obj.get('sources', [])
        if not isinstance(sources, list) or any(
                not isinstance(s, dict) or set(s) - {'title', 'url'} or not _text(s.get('title', ''), 500)
                or not _text(s.get('url', ''), 2000) or not (s.get('title') or s.get('url')) for s in sources):
            add('%s: sources must be {title, url} entries' % where)
        members = obj.get('photos')
        seen = set()
        if not isinstance(members, list) or not members:
            add('%s: needs at least one photo' % where)
            members = []
        for member in members:
            if not isinstance(member, dict) or set(member) - _MEMBER_KEYS or member.get('index') not in indices:
                add('%s: names an unknown photo' % where)
                continue
            if member['index'] in seen:
                add('%s: photo %s is listed twice' % (where, member['index']))
            seen.add(member['index'])
            if member.get('scope') is not None and member['scope'] not in SCOPES:
                add('%s: photo %s has an unknown 拍摄范围 "%s"' % (where, member['index'], member['scope']))
            if 'parts' in member and clean_parts(member['parts']) != member['parts']:
                add('%s: photo %s has unusable 物件部位 tags' % (where, member['index']))
        representatives = obj.get('representatives', [])
        if not isinstance(representatives, list) or any(i not in seen for i in representatives):
            add('%s: representatives must be photos of this object' % where)
    for key, obj in keys.items():
        parent, walked = obj.get('parent'), {key}
        while parent is not None:
            if parent not in keys:
                add('object %s: parent "%s" does not exist' % (key, parent))
                break
            if parent in walked:
                add('object %s: parent chain forms a cycle' % key)
                break
            walked.add(parent)
            parent = keys[parent].get('parent')

    pairs = set()
    for n, relation in enumerate(relations):
        where = 'relation %d' % (n + 1)
        if not isinstance(relation, dict) or set(relation) - _RELATION_KEYS:
            add('%s is not a {from, type, to, note} entry' % where)
            continue
        if relation.get('type') not in RELATIONS:
            add('%s: unknown relation type "%s"' % (where, relation.get('type')))
            continue
        a, b = relation.get('from'), relation.get('to')
        if a not in keys or b not in keys or a == b:
            add('%s: from and to must be two different existing objects' % where)
            continue
        if not _text(relation.get('note', ''), 2000):
            add('%s: note must be text' % where)
        pair = (relation['type'],) + (tuple(sorted((a, b))) if RELATIONS[relation['type']]['symmetric'] else (a, b))
        if pair in pairs:
            add('%s: the same relation is listed twice' % where)
        pairs.add(pair)
    return problems


def source_root(batch_dir, manifest):
    root = pathlib.Path(manifest['batch']['sourceRoot']).expanduser()
    return root if root.is_absolute() else (pathlib.Path(batch_dir) / root).resolve()


def file_sha256(path):
    digest = hashlib.sha256()
    with open(path, 'rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def check_files(batch_dir, manifest, hashes=True, progress=None):
    """Problems with the files the manifest names: missing, wrong size, or (with `hashes`) different bytes."""
    problems = []
    root = source_root(batch_dir, manifest)
    if not root.is_dir():
        return ['the source root does not exist: %s' % manifest['batch']['sourceRoot']]
    total = len(manifest['photos'])
    for n, photo in enumerate(manifest['photos']):
        if progress and n % 200 == 0:
            progress(n, total)
        path = root / photo['path']
        where = 'photo %s (%s)' % (photo['index'], photo['path'])
        if not path.is_file() or path.is_symlink():
            problems.append('%s: the source file is missing' % where)
            continue
        if path.stat().st_size != photo['bytes']:
            problems.append('%s: the source file size differs from the manifest' % where)
        elif hashes and file_sha256(path) != photo['sha256']:
            problems.append('%s: the source file content differs from the manifest' % where)
        candidate = photo.get('candidate')
        if candidate:
            item = pathlib.Path(batch_dir) / candidate['path']
            if not item.is_file() or item.is_symlink() or item.stat().st_size != candidate['bytes']:
                problems.append('%s: the compressed candidate is missing or has a different size' % where)
    return problems


def load(batch_dir):
    """The checked manifest of a batch directory. Raises ManifestError with every problem found."""
    path = pathlib.Path(batch_dir) / 'manifest.json'
    if not path.is_file():
        raise ManifestError(['no manifest.json in %s' % batch_dir])
    if path.stat().st_size > MAX_BYTES:
        raise ManifestError(['manifest.json is larger than %d MiB' % (MAX_BYTES // (1024 * 1024))])
    try:
        manifest = json.loads(path.read_text(encoding='utf-8'))
    except (OSError, ValueError) as error:
        raise ManifestError(['manifest.json is not readable JSON: %s' % error]) from None
    problems = validate(manifest)
    if problems:
        raise ManifestError(problems)
    return manifest


# The workbench edits a "group" view of each object. These two functions are the only place that maps the
# manifest's vocabulary to it and back.

def to_groups(manifest):
    outgoing = {}
    for relation in manifest.get('relations', []):
        outgoing.setdefault(relation['from'], []).append(
            {'objectKey': relation['to'], 'type': relation['type'], 'note': relation.get('note', '')})
    children = {}
    for obj in manifest['objects']:
        if obj.get('parent'):
            children.setdefault(obj['parent'], []).append(obj['key'])
    groups = []
    for obj in manifest['objects']:
        roles = {}
        for member in obj['photos']:
            role = {}
            if member.get('scope'):
                role['scope'] = member['scope']
            if member.get('parts'):
                role['parts'] = list(member['parts'])
            if role:
                roles[str(member['index'])] = role
        groups.append({
            'key': obj['key'], 'title': obj['title'], 'kind': obj.get('kind') or '',
            'catalogKind': obj.get('catalogKind'),
            'identityStatus': obj['certainty'], 'identityReason': obj.get('certaintyReason') or '',
            'isContext': bool(obj.get('isContext', False)), 'isUnassigned': False,
            'parent': obj.get('parent'), 'children': children.get(obj['key'], []),
            'indices': [member['index'] for member in obj['photos']], 'photoRoles': roles,
            'representatives': list(obj.get('representatives', [])),
            'known': dict(obj.get('known', {})), 'inferred': dict(obj.get('candidates', {})),
            'unknown': list(obj.get('open', [])), 'evidence': list(obj.get('evidence', [])),
            'sources': [dict(s) for s in obj.get('sources', [])], 'links': dict(obj.get('links', {})),
            'related': outgoing.get(obj['key'], []),
            'ownerAdjusted': False, 'reviewed': False, 'notes': [], 'priorGroupingEvidence': [],
        })
    return groups


def from_groups(manifest, groups):
    """The manifest with the Owner's corrections applied: what `export` writes and the later upload step reads."""
    objects, relations = [], []
    for group in groups:
        if group.get('isUnassigned') and not group['indices']:
            continue
        roles = group.get('photoRoles', {})
        members = []
        for index in group['indices']:
            member = {'index': index}
            role = roles.get(str(index), {})
            if role.get('scope'):
                member['scope'] = role['scope']
            if role.get('parts'):
                member['parts'] = list(role['parts'])
            members.append(member)
        status = group.get('identityStatus')
        obj = {
            'key': group['key'], 'title': group['title'], 'kind': group.get('kind') or '',
            'certainty': status if status in CERTAINTY else 'unknown',
            'certaintyReason': group.get('identityReason') or '',
            'isContext': bool(group.get('isContext')), 'parent': group.get('parent'),
            'photos': members, 'representatives': [i for i in group.get('representatives', []) if i in group['indices']],
            'known': group.get('known', {}), 'candidates': group.get('inferred', {}),
            'open': group.get('unknown', []), 'evidence': group.get('evidence', []),
            'sources': group.get('sources', []), 'links': group.get('links', {}),
            'review': {
                'reviewed': bool(group.get('reviewed')), 'adjusted': bool(group.get('ownerAdjusted')),
                'unassigned': bool(group.get('isUnassigned')), 'notes': group.get('notes', []),
                'mergedFrom': list(group.get('mergedFrom', [])),
            },
        }
        if group.get('catalogKind'):
            obj['catalogKind'] = group['catalogKind']
        objects.append(obj)
        for link in group.get('related', []):
            if isinstance(link, dict) and link.get('type') in RELATIONS:
                relations.append({'from': group['key'], 'type': link['type'], 'to': link['objectKey'],
                                  'note': link.get('note', '')})
    return {'format': REVIEWED_FORMAT, 'version': VERSION, 'batch': manifest['batch'], 'photos': manifest['photos'],
            'objects': objects, 'relations': relations}
