"""The upload command over a synthetic batch, against a stand-in Admin (fake_admin.py) on a loopback port."""
import argparse
import io
import json
import os
import pathlib
import struct
import sys
import tempfile
import threading
import unittest
from contextlib import redirect_stderr, redirect_stdout
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest import mock

HERE = pathlib.Path(__file__).resolve().parent
sys.path[:0] = [str(HERE.parent), str(HERE)]
sys.dont_write_bytecode = True

import copies  # noqa: E402
import fake_admin  # noqa: E402
import fixture  # noqa: E402
import intake  # noqa: E402
import upload  # noqa: E402

KEY = 'synthetic-mcp-key-' + 'k' * 40


class FakeConverter:
    """Stands in for sips: the copy records the turn and edge asked for."""

    orientations = {}

    def __init__(self):
        self.renders = []

    def available(self):
        return True

    def probe(self, source):
        return {'width': 6000, 'height': 4000, 'orientation': self.orientations.get(pathlib.Path(source).name, 1)}

    def render(self, source, destination, turn, edge, quality):
        self.renders.append((pathlib.Path(source).name, turn, edge, quality))
        pathlib.Path(destination).write_bytes(b'\xff\xd8 synthetic jpeg turn=%d edge=%s q=%d ' % (
            turn, str(edge).encode(), quality) + pathlib.Path(source).read_bytes())


def jpeg_with_orientation(value, order='>'):
    tiff = (b'MM' if order == '>' else b'II') + struct.pack(order + 'H', 42) + struct.pack(order + 'I', 8) \
        + struct.pack(order + 'H', 1) + struct.pack(order + 'HHIHH', 0x0112, 3, 1, value, 0) + struct.pack(order + 'I', 0)
    payload = b'Exif\x00\x00' + tiff
    return b'\xff\xd8\xff\xe1' + struct.pack('>H', len(payload) + 2) + payload + b'\xff\xda\x00\x02rest'


def batch_manifest():
    """The shared fixture, plus a HEIC photo and a symmetric relation: every case the upload maps."""
    value = fixture.manifest()
    value['photos'][6]['path'] = 'day-1/IMG_0007.heic'
    value['photos'][0]['visibleText'] = '﻿  碑林　'
    value['relations'].append({'from': 'STELE-A', 'type': 'same-site', 'to': 'STELE-B', 'note': ''})
    return value


class Base(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.batch = fixture.write(self.tmp.name, batch_manifest())
        self.admin = fake_admin.FakeAdmin(KEY)
        self.converter = FakeConverter()
        self.crash = None
        self.puts = []
        os.environ.pop(upload.ENV_KEY, None)

    def tearDown(self):
        self.admin.close()
        self.tmp.cleanup()

    def args(self, **changes):
        values = {'batch': str(self.batch), 'reviewed': None, 'objects': None, 'sample': None, 'execute': False,
                  'endpoint': self.admin.endpoint, 'environment': 'development',
                  'owner_approved_production': False, 'key_file': None}
        values.update(changes)
        return argparse.Namespace(**values)

    def client(self, endpoint, key):
        test = self

        class Client(upload.McpClient):
            def call(self, tool, args):
                answer = super().call(tool, args)
                if test.crash and test.crash(tool, args, answer):
                    test.crash = None
                    raise KeyboardInterrupt('synthetic crash')
                return answer

        return Client(endpoint, key, sleep=lambda seconds: None)

    def put(self, ticket, path):
        status = upload.http_put(ticket, path)
        self.puts.append(status)
        if self.crash and self.crash('put', None, status):
            self.crash = None
            raise KeyboardInterrupt('synthetic crash')
        return status

    def run_upload(self, **changes):
        os.environ[upload.ENV_KEY] = KEY
        try:
            return upload.run(self.args(**changes), lambda text: None, converter=self.converter,
                              client_factory=self.client, put=self.put, sleep=lambda seconds: None)
        finally:
            os.environ.pop(upload.ENV_KEY, None)

    def dry_then_execute(self, **changes):
        code, result = self.run_upload(**changes)
        self.assertEqual((code, result['status']), (0, 'DRY_RUN'), result)
        return self.run_upload(execute=True, **changes)

    def journal_file(self):
        return upload.journal_path(self.batch / 'upload', 'development', self.admin.endpoint)

    def journal(self):
        path = self.journal_file()
        return [json.loads(line) for line in path.read_text(encoding='utf-8').splitlines()] if path.is_file() else []

    def assert_complete(self):
        self.assertEqual(len(self.admin.catalogs), 4)
        self.assertEqual(len(self.admin.media), 6)
        self.assertEqual(sorted(r['type'] for r in self.admin.relations),
                         ['part-of', 'part-of', 'rubbing-of', 'same-site'])
        self.assertEqual(self.admin.conflicts, [])
        self.assertEqual(self.admin.staging, {})


class TextTests(unittest.TestCase):
    def test_trim_follows_javascript(self):
        self.assertEqual(upload.js_trim('﻿ 　 文 字      \n'), '文 字')
        # U+200B is not white space to JavaScript, and U+0085 and U+001C are not either; Python strips the last two.
        self.assertEqual(upload.js_trim('​字​'), '​字​')
        self.assertEqual(upload.js_trim('\x85字\x1c'), '\x85字\x1c')
        self.assertEqual(upload.js_trim(' \t\x0b\x0c\r\n'), '')

    def test_counts_utf16_and_refuses_lone_surrogates(self):
        self.assertEqual(upload.utf16_units('碑𠀀'), 3)
        self.assertIsNone(upload.text_problem('碑𠀀'))
        self.assertIn('surrogate', upload.text_problem(json.loads('"\\ud840"')))
        self.assertIsNone(upload.text_problem(json.loads('"\\ud840\\udc00"')))
        self.assertIn('NUL', upload.text_problem('a\x00'))


class IdentityTests(unittest.TestCase):
    def test_ids_are_deterministic_domain_separated_and_server_shaped(self):
        a = upload.catalog_id('batch-1', 'STELE-A')
        self.assertEqual(a, upload.catalog_id('batch-1', 'STELE-A'))
        self.assertNotEqual(a, upload.catalog_id('batch-2', 'STELE-A'))
        self.assertNotEqual(a, upload.catalog_id('batch-1', 'STELE-B'))
        self.assertNotEqual(a[7:], upload.source_id('batch-1', 'STELE-A')[11:])
        ids = [a, upload.source_id('batch-1', 'STELE-A'), upload.media_id('0' * 64, 'r0-e4096-q82-v1')]
        for value in ids:
            # platformIdentitySchema / sourceIdSchema: 1 to 128 characters, no white space.
            self.assertRegex(value, r'^\S{1,128}$')
        self.assertEqual(len(set(ids)), 3)
        # An image is named by the photo and the recipe, not the batch, so a later batch shares it.
        self.assertEqual(upload.media_id('a' * 64, 'r90-e4096-q82-v1'), upload.media_id('a' * 64, 'r90-e4096-q82-v1'))
        self.assertNotEqual(upload.media_id('a' * 64, 'r0-e4096-q82-v1'), upload.media_id('a' * 64, 'r90-e4096-q82-v1'))
        self.assertRegex(upload.request_id('records', 'x'), r'^[A-Za-z0-9._:-]{1,128}$')


class CopyTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.batch = fixture.write(self.tmp.name, batch_manifest())
        self.photos = {photo['index']: photo for photo in batch_manifest()['photos']}

    def tearDown(self):
        self.tmp.cleanup()

    def test_exif_orientation_is_read_and_reset_in_place(self):
        for order in ('>', '<'):
            path = pathlib.Path(self.tmp.name) / ('o%s.jpg' % ('m' if order == '>' else 'i'))
            path.write_bytes(jpeg_with_orientation(6, order))
            self.assertEqual(copies.exif_orientation(path.read_bytes()), 6)
            size = path.stat().st_size
            copies.reset_orientation(path)
            self.assertEqual(copies.exif_orientation(path.read_bytes()), 1)
            self.assertEqual(path.stat().st_size, size)
        self.assertIsNone(copies.exif_orientation(b'\xff\xd8\xff\xda'))

    def test_turn_combines_exif_and_manual_rotation_and_copies_are_cached(self):
        converter = FakeConverter()
        converter.orientations = {'IMG_0002.jpg': 6}
        made = copies.Copies(self.batch, self.batch / 'source', converter=converter)
        first = made.make(self.photos[2])
        self.assertEqual(converter.renders, [('IMG_0002.jpg', 180, 4096, 82)])
        self.assertTrue(first['made'])
        self.assertEqual(first['variant'], 'r90-e4096-q82-v1')
        again = made.make(self.photos[2])
        self.assertFalse(again['made'])
        self.assertEqual(len(converter.renders), 1)
        self.assertEqual(again['sha256'], first['sha256'])

    def test_mirrored_orientation_and_changed_sources_are_refused(self):
        converter = FakeConverter()
        converter.orientations = {'IMG_0003.jpg': 5}
        made = copies.Copies(self.batch, self.batch / 'source', converter=converter)
        with self.assertRaises(copies.CopyError) as caught:
            made.make(self.photos[3])
        self.assertEqual(caught.exception.code, 'MIRRORED_ORIENTATION')
        (self.batch / 'source' / self.photos[4]['path']).write_bytes(b'x' * self.photos[4]['bytes'])
        with self.assertRaises(copies.CopyError) as caught:
            made.make(self.photos[4])
        self.assertEqual(caught.exception.code, 'SOURCE_MISSING_OR_CHANGED')

    def test_an_upright_jpeg_candidate_is_used_as_it_is(self):
        data = b'\xff\xd8 candidate'
        (self.batch / 'candidates').mkdir()
        (self.batch / 'candidates' / 'c1.jpg').write_bytes(data)
        photo = dict(self.photos[1], candidate={'path': 'candidates/c1.jpg', 'bytes': len(data)})
        converter = FakeConverter()
        result = copies.Copies(self.batch, self.batch / 'source', converter=converter).make(photo)
        self.assertEqual(converter.renders, [])
        self.assertTrue(result['variant'].startswith('candidate-'))
        # A rotated photo's candidate is not trusted to be turned: the copy is made from the source.
        rotated = dict(photo, rotation=90)
        result = copies.Copies(self.batch, self.batch / 'source', converter=converter).make(rotated)
        self.assertEqual(result['variant'], 'r90-e4096-q82-v1')


class PlanTests(Base):
    def plan(self, keys=None):
        export, _ = upload.load_export(self.batch)
        chosen, _ = upload.select(export, keys)
        copier = copies.Copies(self.batch, self.batch / 'source', converter=self.converter)
        return upload.Planner(export, chosen, copier).build()

    def test_mapping(self):
        plan = self.plan()
        self.assertEqual(plan['refusals'], [])
        records = {record['key']: record for record in plan['records']}
        stele = records['STELE-A']
        self.assertEqual([(m['position'], m['isRepresentative'], m['alt'], m.get('scope'), m.get('parts'))
                          for m in stele['media']],
                         [(0, True, '虚构甲碑·整体·碑阳', 'whole', ['碑阳']), (1, False, '虚构甲碑·局部', 'detail', None)])
        self.assertEqual(stele['evidence'], ['同一碑身的整体与局部', '类型：碑刻', '名称：虚构甲碑', '书者：虚构书者',
                                             '关联：timelineId tl-a', '来源：虚构来源 https://example.invalid/a', '可见文字（第1张）：虚构文字',
                                             '可见文字（第2张）：虚构文字'])
        self.assertEqual(stele['ownerNote'], '候选 年代：虚构年号\n待查：年代待核')
        self.assertEqual(stele['catalogId'], upload.catalog_id('synthetic-batch', 'STELE-A'))
        # Photo 6 is a skipped duplicate of photo 5: it maps to 5, which the rubbing already lists.
        self.assertEqual(len(records['RUBBING-A']['media']), 2)
        self.assertEqual(records['SITE']['evidence'], ['类型：场所', '可见文字（第1张）：碑林'])
        site_image = records['SITE']['media'][0]['mediaId']
        self.assertEqual(records['STELE-B']['media'][1]['mediaId'], site_image)
        image = next(i for i in plan['images'] if i['mediaId'] == site_image)
        self.assertEqual((image['home'], image['alt']), ('SITE', '虚构碑林·环境'))
        self.assertEqual(plan['counts'], {
            'records': 4, 'images': 6, 'sharedImages': 1, 'heicImages': 1, 'rotatedImages': 1, 'partOfRelations': 2,
            'typedRelations': 2, 'deferredRelations': 0, 'evidenceLines': 16, 'ownerNoteOverflowLines': 0,
            'copyBytes': sum(i['copy']['bytes'] for i in plan['images'])})
        self.assertIn({'type': 'part-of', 'source': 'STELE-A', 'target': 'SITE'}, plan['relations'])
        self.assertIn({'type': 'rubbing-of', 'source': 'RUBBING-A', 'target': 'STELE-A', 'note': '虚构说明'},
                      plan['relations'])
        sent = upload.canonical({k: plan[k] for k in ('records', 'relations')})
        for local in ('碑额题名可读', '虚构观察', 'confirmed', 'probable', '虚构依据'):
            self.assertNotIn(local, sent)

    def test_a_subset_brings_its_wholes_and_defers_relations_to_objects_left_out(self):
        export, _ = upload.load_export(self.batch)
        keys, added = upload.select(export, ['STELE-B'])
        self.assertEqual((keys, added), (['SITE', 'STELE-B'], ['SITE']))
        plan = self.plan(['STELE-B'])
        self.assertEqual(plan['counts']['deferredRelations'], 1)
        self.assertEqual(plan['counts']['sharedImages'], 1)
        sampled = upload.select(export, None, 2)[0]
        self.assertEqual(sampled, upload.select(export, None, 2)[0])

    def test_owner_note_overflow_moves_whole_lines_into_evidence(self):
        value = batch_manifest()
        value['objects'][1]['candidates'] = {'甲': '𠀀' * 600, '乙': '字' * 700, '丙': '短' * 100}
        self.batch = fixture.write(pathlib.Path(self.tmp.name) / 'two', value)
        stele = next(r for r in self.plan()['records'] if r['key'] == 'STELE-A')
        # 1,205 + 1 + 705 units fit; the third line would pass 2,000, so it and every line after it move.
        self.assertEqual(stele['ownerNote'], '候选 甲：' + '𠀀' * 600 + '\n候选 乙：' + '字' * 700)
        self.assertEqual(upload.utf16_units(stele['ownerNote']), 1911)
        self.assertEqual(stele['evidence'][-2:], ['候选 丙：' + '短' * 100, '待查：年代待核'])


class RefusalTests(Base):
    def refused(self, value, phrase):
        self.batch = fixture.write(pathlib.Path(self.tmp.name) / 'refused')
        # Escaped, so a lone surrogate survives the file as JSON keeps it.
        (self.batch / 'manifest.json').write_text(json.dumps(value), encoding='utf-8')
        for execute in (False, True):
            code, result = self.run_upload(execute=execute)
            self.assertEqual((code, result['status']), (1, 'REFUSED'), result)
            self.assertTrue(any(phrase in line for line in result['refusals']), result['refusals'])
        self.assertEqual(self.admin.calls, [])
        self.assertFalse((self.batch / 'upload' / 'plan.json').exists())
        self.assertEqual(list((self.batch / 'upload').glob('journal*.jsonl')), [])

    def test_too_many_evidence_lines(self):
        value = batch_manifest()
        value['objects'][1]['evidence'] = ['依据 %d' % n for n in range(196)] + [' ', '﻿']
        self.refused(value, 'evidence lines, more than 200')

    def test_a_line_past_8000_units_counting_astral_characters_twice(self):
        value = batch_manifest()
        # 3,996 astral characters: within the manifest's 20,000 code points, past the server's 8,000 units.
        value['photos'][3]['visibleText'] = '𠀀' * 3996
        self.refused(value, 'is 8002 UTF-16 units, more than 8000')

    def test_a_lone_surrogate(self):
        value = batch_manifest()
        value['objects'][0]['known'] = {'名称': '\ud840碑'}
        self.refused(value, 'lone UTF-16 surrogate')

    def test_a_part_of_chain_deeper_than_64(self):
        value = batch_manifest()
        for n in range(66):
            value['objects'].append({'key': 'LINK-%d' % n, 'title': '链 %d' % n, 'certainty': 'unknown',
                                     'photos': [{'index': 7}], 'parent': 'LINK-%d' % (n + 1) if n < 65 else 'SITE'})
        self.refused(value, 'deeper than 64')

    def test_a_photo_that_cannot_be_converted(self):
        def broken(source, destination, turn, edge, quality):
            raise copies.CopyError('CONVERSION_FAILED')
        self.converter.render = broken
        self.refused(batch_manifest(), 'cannot be converted for upload: CONVERSION_FAILED')


class RunTests(Base):
    def test_dry_run_writes_nothing_remote(self):
        code, result = self.run_upload()
        self.assertEqual((code, result['status']), (0, 'DRY_RUN'))
        self.assertEqual(result['counts']['records'], 4)
        self.assertEqual(self.admin.calls, [])
        self.assertEqual(self.admin.puts, 0)
        self.assertTrue((self.batch / 'upload' / 'plan.json').is_file())
        self.assertEqual(list((self.batch / 'upload').glob('journal*.jsonl')), [])
        plan = json.loads((self.batch / 'upload' / 'plan.json').read_text(encoding='utf-8'))
        self.assertEqual(plan['exportSha256'], result['exportSha256'])

    def test_execute_needs_the_pinned_dry_run(self):
        code, result = self.run_upload(execute=True)
        self.assertEqual((code, result['status']), (1, 'REFUSED'))
        self.run_upload()
        code, result = self.run_upload(execute=True, objects='SITE')
        self.assertEqual((code, result['status']), (1, 'REFUSED'))
        self.assertIn('changed since the dry-run', result['message'])
        self.assertEqual(self.admin.calls, [])

    def test_the_admin_development_store_ticket_is_accepted(self):
        # A local Admin with CMS_STORAGE_MODE=local signs a PUT to its own dev-put route.
        self.admin.close()
        self.admin = fake_admin.FakeAdmin(KEY, dev_store=True)
        code, result = self.dry_then_execute()
        self.assertEqual((code, result['status']), (0, 'DONE'), result)
        self.assert_complete()
        self.assertEqual(self.admin.puts, 6)

    def test_a_dev_put_ticket_is_refused_outside_a_loopback_development_run(self):
        ticket = {'ingestId': 'a' * 64, 'upload': {'method': 'PUT', 'headers': {},
                  'url': 'https://admin.example.invalid/api/editorial/media-ingest/dev-put/' + 'a' * 64}}
        self.assertIsNotNone(upload.ticket_problem(ticket, 'production'))
        local = dict(ticket, upload=dict(ticket['upload'],
                     url='http://127.0.0.1:3002/api/editorial/media-ingest/dev-put/' + 'b' * 64))
        self.assertIsNotNone(upload.ticket_problem(local, 'development'))  # another ingest id
        local['upload']['url'] = 'http://127.0.0.1:3002/api/editorial/media-ingest/dev-put/' + 'a' * 64
        self.assertIsNone(upload.ticket_problem(local, 'development'))

    def test_each_admin_keeps_its_own_journal(self):
        one = upload.journal_path(self.batch / 'upload', 'development', 'http://127.0.0.1:3002/api/mcp')
        two = upload.journal_path(self.batch / 'upload', 'development', 'http://127.0.0.1:3003/api/mcp')
        self.assertNotEqual(one, two)
        code, result = self.dry_then_execute()
        self.assertEqual((code, result['status']), (0, 'DONE'), result)
        self.assertEqual([p.name for p in (self.batch / 'upload').glob('journal*.jsonl')], [self.journal_file().name])

    def test_end_to_end_then_a_replay_creates_nothing(self):
        code, result = self.dry_then_execute()
        self.assertEqual((code, result['status']), (0, 'DONE'), result)
        self.assert_complete()
        self.assertEqual(result['created'], {'images': 6, 'records': 4, 'relations': 4})
        self.assertTrue(result['readback']['ok'])
        self.assertEqual(self.admin.puts, 6)
        site = self.admin.catalogs[upload.catalog_id('synthetic-batch', 'SITE')]['content']
        other = self.admin.catalogs[upload.catalog_id('synthetic-batch', 'STELE-B')]['content']
        shared = site['media'][0]['mediaId']
        self.assertEqual(other['media'][1]['mediaId'], shared)
        self.assertEqual(self.admin.media[shared]['catalogId'], site['catalogId'])
        self.assertEqual({c['content']['kind'] for c in self.admin.catalogs.values()}, {'object'})
        part = [r for r in self.admin.relations if r['type'] == 'part-of']
        self.assertEqual({r['target'] for r in part}, {site['catalogId']})
        runs = len(self.admin.runs)
        code, again = self.run_upload(execute=True)
        self.assertEqual((code, again['status']), (0, 'DONE'), again)
        self.assertEqual(again['created'], {'images': 0, 'records': 0, 'relations': 0})
        self.assert_complete()
        self.assertEqual((self.admin.puts, len(self.admin.runs)), (6, runs))

    def test_the_owner_confirmation_wait_stops_and_resumes(self):
        self.admin.threshold = 2
        code, result = self.dry_then_execute()
        self.assertEqual((code, result['status'], result['op']), (3, 'AWAITING_OWNER', 'media.ingest_complete'))
        self.assertEqual(result['adminPage'], '/admin/mcp-control')
        first = result['runId']
        code, result = self.run_upload(execute=True)
        self.assertEqual((code, result['status'], result['runId']), (3, 'AWAITING_OWNER', first))
        self.assertEqual(len(self.admin.runs), 1)
        self.assertEqual(self.admin.media, {})
        self.admin.confirm(first)
        code, result = self.run_upload(execute=True)
        self.assertEqual((code, result['status'], result['op']), (3, 'AWAITING_OWNER', 'editorial.save-draft'))
        self.assertEqual(len(self.admin.media), 6)
        self.admin.confirm(result['runId'])
        code, result = self.run_upload(execute=True)
        self.assertEqual((code, result['status']), (0, 'DONE'), result)
        self.assert_complete()
        self.assertEqual(self.admin.puts, 6)
        states = [e.get('state') for e in self.journal() if e['event'] == 'run.state']
        self.assertEqual(states, ['awaiting_owner', 'awaiting_owner', 'succeeded', 'awaiting_owner', 'succeeded'])

    def test_resume_after_a_crash_in_each_phase(self):
        points = {
            'after a staging PUT': lambda tool, args, answer: tool == 'put',
            'after the image preview': lambda tool, args, answer: tool == 'admin_preview'
            and args.get('op') == 'media.ingest_complete',
            'inside the image run': lambda tool, args, answer: tool == 'admin_execute_irreversible'
            and answer.get('code') == 'IN_PROGRESS',
            'after the image run': lambda tool, args, answer: tool == 'admin_execute_irreversible'
            and answer.get('ok') and not self.admin.catalogs,
            'after the record preview': lambda tool, args, answer: tool == 'admin_preview'
            and args.get('op') == 'editorial.save-draft',
            'after the record run, its answer lost': lambda tool, args, answer: tool == 'admin_execute_irreversible'
            and answer.get('ok') and self.admin.catalogs,
            'after relation.create': lambda tool, args, answer: tool == 'admin_execute'
            and args.get('op') == 'relation.create',
        }
        for name, point in points.items():
            with self.subTest(name):
                self.tearDown()
                self.setUp()
                self.assertEqual(self.run_upload()[0], 0)
                self.crash = point
                with self.assertRaises(KeyboardInterrupt):
                    self.run_upload(execute=True)
                self.assertIsNone(self.crash, 'the crash point was never reached')
                code, result = self.run_upload(execute=True)
                self.assertEqual((code, result['status']), (0, 'DONE'), result)
                self.assert_complete()
                code, result = self.run_upload(execute=True)
                self.assertEqual(result['created'], {'images': 0, 'records': 0, 'relations': 0})
                self.assert_complete()

    def test_a_long_run_is_previewed_in_chunks(self):
        with mock.patch.object(upload, 'PREVIEW_CHUNK_BYTES', 300):
            code, result = self.dry_then_execute()
        self.assertEqual((code, result['status']), (0, 'DONE'), result)
        self.assert_complete()

    def test_images_go_in_runs_under_the_open_upload_limit(self):
        with mock.patch.object(upload, 'STAGE_BATCH', 4):
            code, result = self.dry_then_execute()
        self.assertEqual((code, result['status']), (0, 'DONE'), result)
        self.assert_complete()
        self.assertEqual([len(run['targets']) for run in self.admin.runs.values()], [4, 2, 4])

    def test_the_upload_channel_off_stops_before_any_write(self):
        self.admin.ingest_on = False
        code, result = self.dry_then_execute()
        self.assertEqual((code, result['status']), (1, 'FAILED'))
        self.assertIn('CMS_CATALOG_INGEST', result['message'])
        self.assertEqual(self.admin.writes(), [])

    def test_production_and_endpoint_guards(self):
        cases = [
            dict(environment='production'),
            dict(environment='production', owner_approved_production=True, endpoint='http://admin.example.invalid/api/mcp'),
            dict(environment='production', owner_approved_production=True, endpoint=None),
            dict(endpoint='https://admin.example.invalid/api/mcp'),
            # A user-info endpoint, built at run time so no credential-shaped literal is stored.
            dict(endpoint='http://' + '@'.join(['user:not-a-secret', '127.0.0.1:1']) + '/api/mcp'),
        ]
        for case in cases:
            with self.subTest(case):
                code, result = self.run_upload(execute=True, **case)
                self.assertEqual((code, result['status']), (1, 'REFUSED'), result)
        self.assertEqual(self.admin.calls, [])
        self.assertIsNone(upload.endpoint_problem(upload.DEFAULT_ENDPOINT, 'development'))

    def test_the_key_comes_from_the_environment_or_a_private_file(self):
        self.run_upload()
        code, result = upload.run(self.args(execute=True), lambda text: None, converter=self.converter)
        self.assertEqual((code, result['status']), (1, 'REFUSED'))
        self.assertIn(upload.ENV_KEY, result['message'])
        key_file = pathlib.Path(self.tmp.name) / 'key'
        key_file.write_text(KEY + '\n')
        key_file.chmod(0o644)
        code, result = upload.run(self.args(execute=True, key_file=str(key_file)), lambda text: None,
                                  converter=self.converter)
        self.assertIn('chmod 600', result['message'])
        key_file.chmod(0o600)
        code, result = upload.run(self.args(execute=True, key_file=str(key_file)), lambda text: None,
                                  converter=self.converter, client_factory=self.client, put=self.put)
        self.assertEqual((code, result['status']), (0, 'DONE'), result)

    def test_no_key_and_no_address_reaches_stdout_stderr_the_journal_or_the_plan(self):
        out, err = io.StringIO(), io.StringIO()
        os.environ[upload.ENV_KEY] = KEY
        self.admin.threshold = 4
        try:
            with mock.patch.object(copies, 'SipsConverter', FakeConverter), redirect_stdout(out), redirect_stderr(err):
                common = [str(self.batch), '--endpoint', self.admin.endpoint]
                self.assertEqual(intake.main(['upload'] + common), 0)
                self.assertEqual(intake.main(['upload'] + common + ['--execute']), 3)
                run = next(e['runId'] for e in self.journal() if e['event'] == 'run.previewed')
                self.admin.confirm(run)
                self.assertEqual(intake.main(['upload'] + common + ['--execute']), 0)
                self.assertEqual(intake.main(['upload'] + common + ['--objects', 'NOPE']), 1)
        finally:
            os.environ.pop(upload.ENV_KEY, None)
        self.assert_complete()
        self.assertGreater(len(self.admin.handed_out), 6)
        texts = {'stdout': out.getvalue(), 'stderr': err.getvalue(),
                 'journal': self.journal_file().read_text(encoding='utf-8'),
                 'plan': (self.batch / 'upload' / 'plan.json').read_text(encoding='utf-8')}
        self.assertIn('AWAITING_OWNER', texts['stdout'])
        for name, text in texts.items():
            for needle in [KEY, self.admin.origin, '127.0.0.1', 'X-Amz', 'synthetic-bucket', 'catalog-ingest/v1',
                           'http://', 'https://example.invalid'] + self.admin.handed_out:
                self.assertNotIn(needle, text, '%s holds %s' % (name, needle[:30]))



class RecoveryTests(Base):
    """Review r1 of PR #458: runs that end badly, records that differ, servers that cannot hash, redirects."""

    def write_manifest(self, value):
        (self.batch / 'manifest.json').write_text(json.dumps(value, ensure_ascii=False), encoding='utf-8')

    def test_an_image_run_whose_every_target_failed_is_planned_anew(self):
        self.assertEqual(self.run_upload()[0], 0)
        real = self.admin.complete
        self.admin.complete = lambda intent, index: {'index': index, 'state': 'failed', 'code': 'INGEST_NOT_UPLOADED'}
        code, result = self.run_upload(execute=True)
        self.assertEqual((code, result['status']), (1, 'FAILED'))
        self.admin.complete = real
        self.admin.staging.clear()  # the staging lifecycle swept the bytes
        code, result = self.run_upload(execute=True)
        self.assertEqual((code, result['status']), (0, 'DONE'), result)
        self.assert_complete()
        self.assertEqual(len([r for r in self.admin.runs.values() if r['op'] == 'media.ingest_complete']), 2)
        # Every image was staged again, because the failed run said its bytes were gone.
        self.assertEqual(self.admin.puts, 12)

    def test_staged_images_are_not_uploaded_again_after_a_transient_failure(self):
        self.assertEqual(self.run_upload()[0], 0)
        real = self.admin.complete
        self.admin.complete = lambda intent, index: {'index': index, 'state': 'failed',
                                                     'code': 'INGEST_STORAGE_UNAVAILABLE'}
        self.assertEqual(self.run_upload(execute=True)[1]['status'], 'FAILED')
        self.admin.complete = real
        starts = sum(1 for call in self.admin.calls if call == ('admin_execute', 'media.ingest_start'))
        code, result = self.run_upload(execute=True)
        self.assertEqual((code, result['status']), (0, 'DONE'), result)
        self.assert_complete()
        self.assertEqual(self.admin.puts, 6)
        self.assertEqual(sum(1 for call in self.admin.calls if call == ('admin_execute', 'media.ingest_start')),
                         starts)
        self.assertEqual(result['created']['images'], 6)

    def test_a_record_run_whose_every_target_failed_is_planned_anew(self):
        self.assertEqual(self.run_upload()[0], 0)
        real = self.admin.create
        self.admin.create = lambda command, index: {'index': index, 'state': 'failed', 'code': 'EDITORIAL_UNAVAILABLE'}
        code, result = self.run_upload(execute=True)
        self.assertEqual((code, result['status']), (1, 'FAILED'))
        self.assertEqual({row['code'] for row in result['failed']}, {'EDITORIAL_UNAVAILABLE'})
        self.admin.create = real
        code, result = self.run_upload(execute=True)
        self.assertEqual((code, result['status']), (0, 'DONE'), result)
        self.assertEqual(result['created'], {'images': 0, 'records': 4, 'relations': 4})
        self.assert_complete()

    def test_a_record_present_with_different_content_is_reported_never_edited(self):
        self.assertEqual(self.dry_then_execute()[0], 0)
        value = batch_manifest()
        value['objects'][1]['title'] = '更正后的标题'
        value['objects'][1]['evidence'] = ['改过的依据']
        value['objects'][2]['photos'][1]['scope'] = 'detail'
        self.write_manifest(value)
        code, result = self.dry_then_execute()
        self.assertEqual((code, result['status']), (1, 'DONE_WITH_PROBLEMS'), result)
        problems = {row['key']: row['problem'] for row in result['readback']['problems']}
        # The new title is in every alt text of the record, so its images differ too.
        self.assertEqual(problems, {'STELE-A': 'present before this run with different content: title, media, '
                                               'evidence',
                                    'RUBBING-A': 'present before this run with different content: media'})
        stele = self.admin.catalogs[upload.catalog_id('synthetic-batch', 'STELE-A')]['content']
        self.assertEqual(stele['title'], '虚构甲碑')
        self.assertEqual(result['created'], {'images': 0, 'records': 0, 'relations': 0})

    def test_lists_too_large_for_one_answer_are_compared_by_their_hashes(self):
        value = batch_manifest()
        value['objects'][1]['evidence'] = ['依据 %d：' % n + '长' * 300 for n in range(5)]
        self.write_manifest(value)
        self.admin.get_cap = 200
        code, result = self.dry_then_execute()
        self.assertEqual((code, result['status']), (0, 'DONE'), result)
        self.assertTrue(any(row['field'] == 'media' for row in result['readback']['partlyCompared']))
        value['objects'][1]['evidence'][3] += '改'
        self.write_manifest(value)
        code, result = self.dry_then_execute()
        self.assertEqual((code, result['status']), (1, 'DONE_WITH_PROBLEMS'), result)
        self.assertIn('evidence', result['readback']['problems'][0]['problem'])

    def test_an_admin_that_cannot_hash_stored_images_is_refused_before_any_write(self):
        self.admin.hash_off = True
        code, result = self.dry_then_execute()
        self.assertEqual((code, result['status']), (1, 'FAILED'))
        self.assertIn('CMS_CATALOG_INGEST_SERVER_SHA256', result['message'])
        self.assertEqual(self.admin.writes(), [])

    def test_an_expired_preview_is_planned_again(self):
        self.admin.expire_next = 1
        code, result = self.dry_then_execute()
        self.assertEqual((code, result['status']), (0, 'DONE'), result)
        self.assert_complete()
        self.assertEqual(len(self.admin.runs), 3)
        self.assertIn('expired', [e.get('state') for e in self.journal() if e['event'] == 'run.state'])

    def test_a_stored_relation_with_another_note_stops_the_run(self):
        self.assertEqual(self.dry_then_execute()[0], 0)
        value = batch_manifest()
        value['relations'][0]['note'] = '改过的说明'
        self.write_manifest(value)
        before = len(self.admin.calls)
        code, result = self.dry_then_execute()
        self.assertEqual((code, result['status']), (1, 'FAILED'))
        self.assertIn('another note', result['message'])
        self.assertNotIn(('admin_execute', 'relation.create'), self.admin.calls[before:])

    def test_a_second_whole_and_a_cycle_are_refused_by_the_server(self):
        self.assertEqual(self.run_upload()[0], 0)
        self.crash = lambda tool, args, answer: tool == 'admin_execute_irreversible' and answer.get('ok') \
            and self.admin.catalogs
        with self.assertRaises(KeyboardInterrupt):
            self.run_upload(execute=True)
        ids = {key: upload.catalog_id('synthetic-batch', key) for key in ('SITE', 'STELE-A', 'STELE-B', 'RUBBING-A')}
        # Someone gave STELE-A another whole and made SITE a part of STELE-B in the meantime.
        self.admin.relations += [{'id': 90, 'source': ids['STELE-A'], 'type': 'part-of', 'target': ids['RUBBING-A']},
                                 {'id': 91, 'source': ids['SITE'], 'type': 'part-of', 'target': ids['STELE-B']}]
        code, result = self.run_upload(execute=True)
        self.assertEqual((code, result['status']), (1, 'FAILED'))
        self.assertEqual(sorted((row['source'], row['code']) for row in result['failed']),
                         [('STELE-A', 'RELATION_WHOLE_EXISTS'), ('STELE-B', 'RELATION_CYCLE')])

    def test_a_resumed_run_counts_what_it_registered_in_this_invocation(self):
        self.assertEqual(self.run_upload()[0], 0)
        self.crash = lambda tool, args, answer: tool == 'admin_execute_irreversible' \
            and answer.get('code') == 'IN_PROGRESS'
        with self.assertRaises(KeyboardInterrupt):
            self.run_upload(execute=True)
        code, result = self.run_upload(execute=True)
        self.assertEqual((code, result['status']), (0, 'DONE'), result)
        # The first invocation's call registered 4 before it stopped; the resumed run registered the other 2.
        self.assertEqual(result['created']['images'], 2)

    def test_a_redirect_is_never_followed_and_proxies_are_ignored(self):
        seen = []

        class Recorder(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_POST(self):
                seen.append((self.server.server_port, self.headers.get('Authorization')))
                self.rfile.read(int(self.headers.get('Content-Length', 0)))
                if self.server.server_port == redirector.server_port:
                    self.send_response(307)
                    self.send_header('Location', 'http://127.0.0.1:%d/api/mcp' % elsewhere.server_port)
                else:
                    self.send_response(200)
                self.send_header('Content-Length', '0')
                self.end_headers()

            do_GET = do_POST

        redirector, elsewhere = (ThreadingHTTPServer(('127.0.0.1', 0), Recorder) for _ in range(2))
        for server in (redirector, elsewhere):
            threading.Thread(target=server.serve_forever, kwargs={'poll_interval': 0.02}, daemon=True).start()
        try:
            for code in (301, 302, 303, 307, 308):
                with self.subTest(code):
                    client = upload.McpClient('http://127.0.0.1:%d/api/mcp' % redirector.server_port, KEY,
                                              sleep=lambda seconds: None)
                    with mock.patch.object(Recorder, 'do_POST', Recorder.do_POST):
                        with self.assertRaises(upload.Stop) as caught:
                            client.initialize()
                    self.assertIn('redirect', caught.exception.message)
            self.assertNotIn(elsewhere.server_port, [port for port, _ in seen])
            # An environment proxy is never used: the call goes to the Admin itself.
            proxy = 'http://127.0.0.1:%d' % elsewhere.server_port
            with mock.patch.dict(os.environ, {'HTTP_PROXY': proxy, 'http_proxy': proxy, 'NO_PROXY': '', 'no_proxy': ''}):
                client = upload.McpClient(self.admin.endpoint, KEY, sleep=lambda seconds: None)
                self.assertEqual(client.initialize()['serverInfo']['name'], 'artvenn-admin')
            self.assertEqual([port for port, _ in seen if port == elsewhere.server_port], [])
        finally:
            for server in (redirector, elsewhere):
                server.shutdown()
                server.server_close()


if __name__ == '__main__':
    unittest.main()
