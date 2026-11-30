"""The loopback server over a synthetic batch, with a stand-in for the image converter."""
import hashlib
import http.client
import io
import json
import pathlib
import sys
import tempfile
import threading
import unittest
from contextlib import redirect_stderr, redirect_stdout

HERE = pathlib.Path(__file__).resolve().parent
sys.path[:0] = [str(HERE.parent), str(HERE)]
sys.dont_write_bytecode = True

import fixture  # noqa: E402
import intake  # noqa: E402
import manifest as M  # noqa: E402
import workbench  # noqa: E402


class Client:
    def __init__(self, server):
        self.port = server.server_port
        self.cookie = None

    def call(self, method, path, body=None, headers=None, cookie=True):
        sent = {'Host': '127.0.0.1:%d' % self.port}
        if cookie and self.cookie:
            sent['Cookie'] = self.cookie
        data = None
        if body is not None:
            data = json.dumps(body).encode()
            sent.update({'Content-Type': 'application/json', 'Origin': 'http://127.0.0.1:%d' % self.port})
        sent.update(headers or {})
        connection = http.client.HTTPConnection('127.0.0.1', self.port, timeout=10)
        try:
            connection.request(method, path, body=data, headers=sent)
            response = connection.getresponse()
            raw = response.read()
            return response, raw
        finally:
            connection.close()

    def open(self):
        response, raw = self.call('GET', '/')
        self.cookie = response.getheader('Set-Cookie').split(';')[0]
        return response, raw

    def json(self, method, path, body=None, **kwargs):
        response, raw = self.call(method, path, body, **kwargs)
        return response.status, json.loads(raw)


class WorkbenchTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.batch = fixture.write(self.tmp.name)
        self.servers = []
        self.client = self.start()

    def tearDown(self):
        for server in self.servers:
            server.shutdown()
            server.server_close()
        self.tmp.cleanup()

    def start(self, read_only=False):
        server = workbench.serve(self.batch, port=0, read_only=read_only, render=fixture.fake_render)
        threading.Thread(target=server.serve_forever, kwargs={'poll_interval': 0.02}, daemon=True).start()
        self.servers.append(server)
        client = Client(server)
        client.open()
        return client

    def commit(self, operations, client=None, request_id='request_0001'):
        client = client or self.client
        _, data = client.json('GET', '/api/data')
        return client.json('POST', '/api/grouping/commit', {
            'expectedRevision': data['grouping']['revision'], 'baseFingerprint': data['grouping']['baseFingerprint'],
            'requestId': request_id, 'operations': operations})

    def manifest_digest(self):
        return hashlib.sha256((self.batch / 'manifest.json').read_bytes()).hexdigest()

    def test_page_sets_the_session_cookie_and_a_strict_policy(self):
        response, raw = self.client.open()
        self.assertEqual(response.status, 200)
        self.assertIn('HttpOnly', response.getheader('Set-Cookie'))
        self.assertIn('SameSite=Strict', response.getheader('Set-Cookie'))
        self.assertIn("default-src 'self'", response.getheader('Content-Security-Policy'))
        self.assertIn('核对工作台'.encode(), raw)

    def test_everything_but_the_page_needs_the_cookie(self):
        for path in ('/api/data', '/api/export', '/app.js', '/photo/1', '/thumb/1'):
            status, body = self.client.json('GET', path, cookie=False)
            self.assertEqual((status, body['error']), (403, 'LOCAL_SESSION_REQUIRED'), path)
        name = self.client.cookie.split('=')[0]
        self.assertEqual(name, 'artvenn_intake_%d' % self.client.port)
        status, body = self.client.json('GET', '/api/data', headers={'Cookie': name + '=wrong'}, cookie=False)
        self.assertEqual(status, 403)
        other = self.start()
        self.assertNotEqual(other.cookie.split('=')[0], name)
        both = self.client.cookie + '; ' + other.cookie
        self.assertEqual(self.client.json('GET', '/api/data', headers={'Cookie': both}, cookie=False)[0], 200)
        self.assertEqual(other.json('GET', '/api/data', headers={'Cookie': both}, cookie=False)[0], 200)

    def test_a_foreign_host_name_is_refused(self):
        for host in ('example.invalid', 'example.invalid:%d' % self.client.port, '127.0.0.1:1'):
            status, body = self.client.json('GET', '/', headers={'Host': host})
            self.assertEqual((status, body['error']), (403, 'LOCAL_HOST_REQUIRED'))

    def test_writes_need_the_page_origin_and_json(self):
        body = {'expectedRevision': 0, 'baseFingerprint': 'x', 'requestId': 'request_0001', 'operations': []}
        for headers in ({'Origin': 'https://example.invalid'}, {'Origin': 'null'}, {'Content-Type': 'text/plain'}):
            status, answer = self.client.json('POST', '/api/grouping/commit', body, headers=headers)
            self.assertEqual((status, answer['error']), (403, 'LOCAL_ORIGIN_REQUIRED'), headers)
        status, answer = self.client.json('POST', '/api/grouping/commit', body, cookie=False)
        self.assertEqual(status, 403)

    def test_there_is_no_upload_publish_or_delete_route(self):
        for path in ('/api/upload', '/api/publish', '/api/delete', '/api/data', '/photo/1', '/api/feedback'):
            status, answer = self.client.json('POST', path, {'any': 'thing'})
            self.assertEqual((status, answer['error']), (404, 'ACTION_NOT_AVAILABLE'), path)
        for method in ('PUT', 'DELETE', 'PATCH'):
            response, _ = self.client.call(method, '/api/data')
            self.assertEqual(response.status, 501, method)

    def test_data_carries_the_manifest_view_and_vocabulary(self):
        status, data = self.client.json('GET', '/api/data')
        self.assertEqual(status, 200)
        self.assertEqual(data['batch'], {'id': 'synthetic-batch', 'title': '虚构批次'})
        self.assertEqual(len(data['photos']), fixture.PHOTOS)
        self.assertEqual([g['key'] for g in data['groups']], ['SITE', 'STELE-A', 'RUBBING-A', 'STELE-B'])
        self.assertEqual(sorted(data['vocabulary']['scopes']), sorted(M.SCOPES))
        stele = data['groups'][1]
        self.assertEqual(stele['photoRoles'], {'2': {'scope': 'whole', 'parts': ['碑阳']}, '3': {'scope': 'detail'}})
        self.assertEqual(data['groups'][2]['related'], [{'objectKey': 'STELE-A', 'type': 'rubbing-of', 'note': '虚构说明'}])
        self.assertEqual(data['photos'][0]['groups'], ['SITE', 'STELE-B'])
        self.assertNotIn(str(self.batch), json.dumps(data))

    def test_images_come_from_the_cache_with_the_photo_rotation(self):
        response, raw = self.client.call('GET', '/photo/2')
        self.assertEqual((response.status, response.getheader('Content-Type')), (200, 'image/jpeg'))
        self.assertTrue(raw.startswith(b'JPEG edge=2400 rotation=90 '), raw[:40])
        response, raw = self.client.call('GET', '/thumb/1')
        self.assertTrue(raw.startswith(b'JPEG edge=480 rotation=0 '))
        response, raw = self.client.call('GET', '/full/1')
        self.assertTrue(raw.startswith(b'JPEG edge=None rotation=0 '))
        cached = sorted(p.name for p in (self.batch / 'cache').rglob('*.jpg'))
        self.assertEqual(len(cached), 3)
        self.assertTrue(all('.tmp.' not in name for name in cached))
        for path in ('/photo/99', '/candidate/1', '/photo/abc', '/photo/1/../2'):
            response, _ = self.client.call('GET', path)
            self.assertEqual(response.status, 404, path)

    def test_a_changed_source_file_is_not_served(self):
        (self.batch / 'source' / 'day-1' / 'IMG_0003.jpg').write_bytes(b'different')
        status, answer = self.client.json('GET', '/photo/3')
        self.assertEqual((status, answer['error']), (409, 'SOURCE_MISSING_OR_CHANGED'))

    def test_corrections_survive_a_restart_reach_export_and_leave_the_manifest_alone(self):
        before = self.manifest_digest()
        operations = [
            {'type': 'move', 'selections': [{'groupKey': 'RUBBING-A', 'photoIndices': [6]}], 'targetKey': 'STELE-A'},
            {'type': 'new', 'key': 'user:split-1', 'title': '虚构新组', 'selections': [{'groupKey': 'RUBBING-A', 'photoIndices': [5]}]},
            {'type': 'merge', 'groupKeys': ['STELE-B', 'SITE'], 'targetKey': 'SITE', 'title': '虚构碑林（合并）'},
            {'type': 'rename', 'groupKey': 'STELE-A', 'title': '虚构甲碑（更正）'},
            {'type': 'role', 'groupKey': 'STELE-A', 'photoIndices': [6], 'scope': 'detail', 'parts': ['碑阴']},
            {'type': 'relate', 'fromKey': 'user:split-1', 'toKey': 'STELE-A', 'relationType': 'same-text-different-carrier', 'note': ''},
            {'type': 'review', 'groupKey': 'STELE-A', 'reviewed': True},
            {'type': 'note', 'groupKey': 'RUBBING-A', 'noteId': 'note_0000001', 'photoIndex': 4, 'text': '名称待核'},
        ]
        status, saved = self.commit(operations)
        self.assertEqual(status, 200, saved)
        self.assertTrue(saved['saved'])

        again = self.start()
        status, exported = again.json('GET', '/api/export')
        self.assertEqual(status, 200)
        self.assertEqual(M.REVIEWED_FORMAT, exported['format'])
        objects = {obj['key']: obj for obj in exported['objects']}
        self.assertEqual(sorted(objects), ['RUBBING-A', 'SITE', 'STELE-A', 'user:split-1'])
        self.assertEqual(objects['STELE-A']['title'], '虚构甲碑（更正）')
        self.assertEqual(objects['STELE-A']['photos'], [{'index': 2, 'scope': 'whole', 'parts': ['碑阳']}, {'index': 3, 'scope': 'detail'},
                                                        {'index': 6, 'scope': 'detail', 'parts': ['碑阴']}])
        self.assertEqual(objects['STELE-A']['review']['reviewed'], True)
        self.assertEqual(objects['SITE']['title'], '虚构碑林（合并）')
        self.assertEqual([m['index'] for m in objects['SITE']['photos']], [1, 7])
        self.assertEqual(objects['SITE']['review']['mergedFrom'], ['STELE-B'])
        self.assertEqual(objects['STELE-A']['review']['mergedFrom'], [])
        self.assertEqual(objects['user:split-1']['photos'], [{'index': 5, 'scope': 'label'}])
        self.assertEqual(objects['RUBBING-A']['review']['notes'], [{'id': 'note_0000001', 'photoIndex': 4, 'text': '名称待核'}])
        self.assertIn({'from': 'user:split-1', 'type': 'same-text-different-carrier', 'to': 'STELE-A', 'note': ''}, exported['relations'])
        self.assertIn({'from': 'RUBBING-A', 'type': 'rubbing-of', 'to': 'STELE-A', 'note': '虚构说明'}, exported['relations'])
        self.assertEqual(exported['review']['reviewedObjects'], 1)
        self.assertEqual(exported['photos'], fixture.manifest()['photos'])
        self.assertEqual(self.manifest_digest(), before)

        # The command prints the same thing the route answers.
        out = io.StringIO()
        with redirect_stdout(out), redirect_stderr(io.StringIO()):
            self.assertEqual(intake.main(['export', str(self.batch)]), 0)
        self.assertEqual(json.loads(out.getvalue()), exported)

        _, data = again.json('GET', '/api/data')
        status, undone = again.json('POST', '/api/grouping/undo', {
            'expectedRevision': data['grouping']['revision'], 'baseFingerprint': data['grouping']['baseFingerprint'],
            'requestId': 'undo_request_001'})
        self.assertEqual(status, 200, undone)
        _, exported = again.json('GET', '/api/export')
        self.assertEqual([obj['key'] for obj in exported['objects']], ['SITE', 'STELE-A', 'RUBBING-A', 'STELE-B'])
        self.assertEqual(exported['relations'], fixture.manifest()['relations'])
        self.assertEqual(self.manifest_digest(), before)

    def test_only_state_and_cache_are_written(self):
        self.commit([{'type': 'review', 'groupKey': 'SITE', 'reviewed': True}])
        self.client.call('GET', '/thumb/4')
        top = sorted(p.name for p in self.batch.iterdir())
        self.assertEqual(top, ['cache', 'manifest.json', 'source', 'state'])
        source = sorted(p.name for p in (self.batch / 'source' / 'day-1').iterdir())
        self.assertEqual(len(source), fixture.PHOTOS)

    def test_a_stale_window_is_refused_and_nothing_is_half_saved(self):
        _, data = self.client.json('GET', '/api/data')
        self.commit([{'type': 'review', 'groupKey': 'SITE', 'reviewed': True}])
        status, answer = self.client.json('POST', '/api/grouping/commit', {
            'expectedRevision': data['grouping']['revision'], 'baseFingerprint': data['grouping']['baseFingerprint'],
            'requestId': 'request_0002', 'operations': [{'type': 'rename', 'groupKey': 'SITE', 'title': '旧窗口'}]})
        self.assertEqual((status, answer['error']), (409, 'GROUPING_REVISION_CHANGED'))
        status, answer = self.commit([{'type': 'review', 'groupKey': 'STELE-A', 'reviewed': True},
                                      {'type': 'rename', 'groupKey': 'absent', 'title': '不存在'}], request_id='request_0003')
        self.assertEqual((status, answer['error']), (409, 'GROUPING_TARGET_UNKNOWN'))
        _, data = self.client.json('GET', '/api/data')
        self.assertEqual(data['grouping']['revision'], 1)
        self.assertFalse(data['groups'][1]['reviewed'])

    def test_read_only_previews_but_saves_nothing(self):
        client = self.start(read_only=True)
        _, data = client.json('GET', '/api/data')
        self.assertTrue(data['readOnly'])
        body = {'expectedRevision': 0, 'baseFingerprint': data['grouping']['baseFingerprint'], 'requestId': 'request_0001',
                'operations': [{'type': 'rename', 'groupKey': 'SITE', 'title': '只读预览'}]}
        status, preview = client.json('POST', '/api/grouping/preview', body)
        self.assertEqual((status, preview['saved']), (200, False))
        for path in ('/api/grouping/commit', '/api/grouping/undo'):
            status, answer = client.json('POST', path, body)
            self.assertEqual((status, answer['error']), (409, 'REVIEW_READ_ONLY'))
        self.assertFalse((self.batch / 'state').exists())

    def test_the_manifest_is_read_again_when_the_agent_rewrites_it(self):
        self.commit([{'type': 'rename', 'groupKey': 'STELE-A', 'title': '我改的名称'}])
        value = fixture.manifest()
        value['objects'][2]['title'] = '虚构甲碑拓本（整理者更新）'
        (self.batch / 'manifest.json').write_text(json.dumps(value, ensure_ascii=False) + '\n')
        _, data = self.client.json('GET', '/api/data')
        titles = {g['key']: g['title'] for g in data['groups']}
        self.assertEqual(titles['RUBBING-A'], '虚构甲碑拓本（整理者更新）')
        self.assertEqual(titles['STELE-A'], '我改的名称')
        self.assertTrue(data['grouping']['baseChangedSinceSave'])
        value['relations'][0]['type'] = 'looks-like'
        (self.batch / 'manifest.json').write_text(json.dumps(value, ensure_ascii=False))
        status, answer = self.client.json('GET', '/api/data')
        self.assertEqual((status, answer['error']), (409, 'MANIFEST_INVALID'))

    def test_a_relation_to_an_object_the_manifest_dropped_is_not_exported(self):
        self.commit([{'type': 'relate', 'fromKey': 'STELE-A', 'toKey': 'STELE-B', 'relationType': 'same-site'}])
        value = fixture.manifest()
        value['objects'] = [obj for obj in value['objects'] if obj['key'] != 'STELE-B']
        (self.batch / 'manifest.json').write_text(json.dumps(value, ensure_ascii=False) + '  ')
        _, exported = self.client.json('GET', '/api/export')
        keys = {obj['key'] for obj in exported['objects']}
        self.assertNotIn('STELE-B', keys)
        self.assertTrue(all(r['from'] in keys and r['to'] in keys for r in exported['relations']), exported['relations'])
        self.assertTrue(exported['review']['manifestChangedSinceLastSave'])

    def test_an_oversized_or_broken_body_is_refused(self):
        response, raw = self.client.call('POST', '/api/grouping/commit', headers={
            'Content-Type': 'application/json', 'Origin': 'http://127.0.0.1:%d' % self.client.port,
            'Content-Length': str(workbench.BODY_LIMIT + 1)})
        self.assertEqual(response.status, 400)
        connection = http.client.HTTPConnection('127.0.0.1', self.client.port, timeout=10)
        connection.request('POST', '/api/grouping/commit', body=b'{not json', headers={
            'Host': '127.0.0.1:%d' % self.client.port, 'Cookie': self.client.cookie, 'Content-Type': 'application/json',
            'Origin': 'http://127.0.0.1:%d' % self.client.port})
        self.assertEqual(connection.getresponse().status, 400)
        connection.close()


class CommandTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.batch = fixture.write(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def run_command(self, *argv):
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = intake.main(list(argv))
        return code, out.getvalue(), err.getvalue()

    def test_validate_accepts_the_fixture(self):
        code, out, _ = self.run_command('validate', str(self.batch))
        self.assertEqual(code, 0)
        self.assertEqual(json.loads(out), {'status': 'OK', 'photos': fixture.PHOTOS, 'objects': 4, 'relations': 1,
                                           'hashesChecked': True})

    def test_validate_reports_a_changed_file_and_a_broken_manifest(self):
        target = self.batch / 'source' / 'day-1' / 'IMG_0001.jpg'
        target.write_bytes(target.read_bytes()[::-1])
        code, _, err = self.run_command('validate', str(self.batch))
        self.assertEqual(code, 1)
        self.assertIn('content differs', err)
        self.assertEqual(self.run_command('validate', str(self.batch), '--skip-hashes')[0], 0)
        value = fixture.manifest()
        value['objects'][0]['parent'] = 'STELE-A'
        (self.batch / 'manifest.json').write_text(json.dumps(value))
        code, _, err = self.run_command('validate', str(self.batch))
        self.assertEqual(code, 1)
        self.assertIn('cycle', err)
        self.assertEqual(self.run_command('review', str(self.batch), '--port', '0')[0], 1)
        self.assertEqual(self.run_command('export', str(self.batch))[0], 1)

    def test_a_directory_without_a_manifest_is_refused(self):
        code, _, err = self.run_command('validate', self.tmp.name)
        self.assertEqual(code, 1)
        self.assertIn('no manifest.json', err)

    def test_the_tool_holds_no_batch_or_machine_specific_path(self):
        for path in sorted(HERE.parent.rglob('*')):
            if path.is_file() and path.suffix in ('.py', '.js', '.html', '.css', '.json', '.md') and '__pycache__' not in path.parts:
                text = path.read_text(encoding='utf-8')
                # Joined so this file does not hold the strings it looks for.
                for needle in ('/' + 'Users/', '/' + 'Volumes/', 'Down' + 'loads/', 'artifacts/' + 'moya'):
                    self.assertFalse(needle in text, '%s names %s' % (path.name, needle))


if __name__ == '__main__':
    unittest.main()
