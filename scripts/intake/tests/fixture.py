"""A synthetic batch for the tests: made-up file contents and made-up objects, written under a temporary directory."""
import hashlib
import json
import pathlib

PHOTOS = 7


def content(index):
    return ('synthetic photo %d\n' % index).encode() * (index + 3)


def manifest():
    photos = []
    for index in range(1, PHOTOS + 1):
        data = content(index)
        photos.append({'index': index, 'sha256': hashlib.sha256(data).hexdigest(), 'path': 'day-1/IMG_%04d.jpg' % index,
                       'bytes': len(data), 'width': 6000, 'height': 4000, 'capturedAt': '2026-01-0%dT10:00:00' % index,
                       'camera': 'Synthetic Camera', 'rotation': 90 if index == 2 else 0,
                       'observation': '虚构观察 %d' % index, 'visibleText': '虚构文字', 'basis': ['虚构依据'], 'open': []})
    photos[5]['duplicateOf'] = 5
    photos[5]['upload'] = 'skip'
    photos[5]['uploadNote'] = '完全重复副本'
    return {
        'format': 'artvenn-intake-manifest', 'version': 1,
        'batch': {'id': 'synthetic-batch', 'title': '虚构批次', 'sourceRoot': 'source'},
        'photos': photos,
        'objects': [
            {'key': 'SITE', 'title': '虚构碑林', 'kind': '场所', 'certainty': 'confirmed', 'isContext': True,
             'photos': [{'index': 1, 'scope': 'environment'}], 'representatives': [1]},
            {'key': 'STELE-A', 'title': '虚构甲碑', 'kind': '碑刻', 'catalogKind': 'inscription', 'certainty': 'confirmed',
             'certaintyReason': '碑额题名可读', 'parent': 'SITE',
             'photos': [{'index': 2, 'scope': 'whole', 'parts': ['碑阳']}, {'index': 3, 'scope': 'detail'}],
             'representatives': [2], 'known': {'名称': '虚构甲碑', '书者': '虚构书者'}, 'candidates': {'年代': '虚构年号'},
             'open': ['年代待核'], 'evidence': ['同一碑身的整体与局部'],
             'sources': [{'title': '虚构来源', 'url': 'https://example.invalid/a'}], 'links': {'timelineId': 'tl-a'}},
            {'key': 'RUBBING-A', 'title': '虚构甲碑拓本', 'kind': '拓本', 'certainty': 'probable',
             'photos': [{'index': 4}, {'index': 5, 'scope': 'label'}, {'index': 6}]},
            {'key': 'STELE-B', 'title': '虚构乙碑', 'kind': '碑刻', 'certainty': 'unknown', 'parent': 'SITE',
             'photos': [{'index': 7}, {'index': 1, 'scope': 'environment'}]},
        ],
        'relations': [{'from': 'RUBBING-A', 'type': 'rubbing-of', 'to': 'STELE-A', 'note': '虚构说明'}],
    }


def write(root, value=None):
    """Write the batch under `root`; returns the batch directory."""
    root = pathlib.Path(root)
    batch = root / 'batch'
    (batch / 'source' / 'day-1').mkdir(parents=True)
    value = manifest() if value is None else value
    for photo in value['photos']:
        (batch / 'source' / photo['path']).write_bytes(content(photo['index']))
    (batch / 'manifest.json').write_text(json.dumps(value, ensure_ascii=False), encoding='utf-8')
    return batch


def fake_render(source, destination, edge, quality, rotation):
    """Stands in for `sips`: the copy records what was asked."""
    pathlib.Path(destination).write_bytes(b'JPEG edge=%s rotation=%d ' % (str(edge).encode(), rotation)
                                          + pathlib.Path(source).read_bytes())
