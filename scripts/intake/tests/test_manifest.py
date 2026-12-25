import copy
import json
import pathlib
import sys
import tempfile
import unittest

HERE = pathlib.Path(__file__).resolve().parent
sys.path[:0] = [str(HERE.parent), str(HERE)]
sys.dont_write_bytecode = True

import fixture  # noqa: E402
import manifest as M  # noqa: E402


class ValidateTests(unittest.TestCase):
    def setUp(self):
        self.value = fixture.manifest()

    def problems(self):
        return M.validate(self.value)

    def refused(self, fragment):
        found = self.problems()
        self.assertTrue(any(fragment in line for line in found), found)

    def test_the_fixture_is_valid(self):
        self.assertEqual(self.problems(), [])

    def test_format_and_version_are_checked(self):
        self.value['version'] = 2
        self.refused('version must be 1')
        self.value['format'] = 'something-else'
        self.refused('format must be')

    def test_unknown_photo_reference(self):
        self.value['objects'][1]['photos'].append({'index': 99})
        self.refused('names an unknown photo')

    def test_duplicate_photo_index(self):
        self.value['photos'][1]['index'] = 1
        self.refused('duplicate photo index')

    def test_duplicate_object_key(self):
        self.value['objects'][3]['key'] = 'STELE-A'
        self.refused('duplicate object key')

    def test_parent_cycle_and_missing_parent(self):
        self.value['objects'][0]['parent'] = 'STELE-A'
        self.refused('cycle')
        self.value['objects'][0]['parent'] = 'NOWHERE'
        self.refused('does not exist')

    def test_unknown_relation_type_and_endpoints(self):
        self.value['relations'][0]['type'] = 'looks-like'
        self.refused('unknown relation type')
        self.value['relations'][0].update(type='rubbing-of', to='NOWHERE')
        self.refused('two different existing objects')

    def test_the_parent_relation_is_named_only_by_parent(self):
        self.assertEqual(list(M.PARENT_RELATION), ['part-of'])
        self.assertFalse(set(M.PARENT_RELATION) & set(M.RELATIONS))
        self.value['relations'][0]['type'] = 'part-of'
        self.refused('unknown relation type')

    def test_a_symmetric_relation_cannot_be_listed_from_both_sides(self):
        self.value['relations'] += [{'from': 'STELE-A', 'type': 'same-site', 'to': 'STELE-B'},
                                    {'from': 'STELE-B', 'type': 'same-site', 'to': 'STELE-A'}]
        self.refused('listed twice')

    def test_unknown_scope_and_bad_parts(self):
        self.value['objects'][1]['photos'][0]['scope'] = 'front'
        self.refused('拍摄范围')
        self.value['objects'][1]['photos'][0].update(scope='whole', parts=['碑阳', '碑阳'])
        self.refused('物件部位')

    def test_scope_and_parts_are_optional(self):
        for obj in self.value['objects']:
            obj['photos'] = [{'index': member['index']} for member in obj['photos']]
        self.assertEqual(self.problems(), [])

    def test_paths_cannot_leave_the_source_root(self):
        for path in ('/etc/passwd', '../outside.jpg', 'a/../../b.jpg', '~/x.jpg'):
            self.value['photos'][0]['path'] = path
            self.refused('path must be relative')

    def test_unknown_fields_and_reserved_keys_are_refused(self):
        self.value['photos'][0]['gps'] = '0,0'
        self.refused('unknown fields: gps')
        self.value['objects'][0]['key'] = 'user:mine'
        self.refused('not start with "user:"')

    def test_a_candidate_must_be_an_image_inside_the_batch(self):
        for path in ('manifest.json', '../candidates/a.jpg', '/tmp/a.jpg'):
            self.value['photos'][0]['candidate'] = {'path': path, 'bytes': 10}
            self.refused('candidate needs a relative image path')
        self.value['photos'][0]['candidate'] = {'path': 'candidates/a.jpg', 'bytes': 10}
        self.assertEqual(self.problems(), [])

    def test_certainty_and_rotation_values(self):
        self.value['objects'][0]['certainty'] = 'sure'
        self.refused('certainty must be one of')
        self.value['photos'][0]['rotation'] = 45
        self.refused('rotation must be')


class FileTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.batch = fixture.write(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def test_matching_files_pass(self):
        self.assertEqual(M.check_files(self.batch, M.load(self.batch)), [])

    def test_changed_content_with_the_same_size_is_found_by_hash(self):
        target = self.batch / 'source' / 'day-1' / 'IMG_0003.jpg'
        data = bytearray(target.read_bytes())
        data[0] ^= 1
        target.write_bytes(bytes(data))
        loaded = M.load(self.batch)
        self.assertEqual(M.check_files(self.batch, loaded, hashes=False), [])
        found = M.check_files(self.batch, loaded)
        self.assertEqual(len(found), 1)
        self.assertIn('content differs', found[0])

    def test_missing_file_and_missing_root(self):
        (self.batch / 'source' / 'day-1' / 'IMG_0004.jpg').unlink()
        self.assertIn('missing', M.check_files(self.batch, M.load(self.batch))[0])
        value = fixture.manifest()
        value['batch']['sourceRoot'] = 'nowhere'
        self.assertIn('source root', M.check_files(self.batch, value)[0])

    def test_load_reports_every_problem(self):
        value = fixture.manifest()
        value['photos'][1]['index'] = 1
        value['relations'][0]['type'] = 'looks-like'
        (self.batch / 'manifest.json').write_text(json.dumps(value))
        with self.assertRaises(M.ManifestError) as caught:
            M.load(self.batch)
        self.assertGreaterEqual(len(caught.exception.problems), 2)


class GroupViewTests(unittest.TestCase):
    def test_round_trip_keeps_objects_roles_and_relations(self):
        value = fixture.manifest()
        back = M.from_groups(value, M.to_groups(value))
        self.assertEqual(back['format'], M.REVIEWED_FORMAT)
        self.assertEqual(back['photos'], value['photos'])
        self.assertEqual(back['relations'], value['relations'])
        for before, after in zip(value['objects'], back['objects']):
            for name in ('key', 'title', 'certainty', 'photos'):
                self.assertEqual(before[name], after[name])
            self.assertEqual(before.get('parent'), after['parent'])
            self.assertEqual(before.get('known', {}), after['known'])
            self.assertEqual(after['review'], {'reviewed': False, 'adjusted': False, 'unassigned': False, 'notes': [],
                                               'mergedFrom': []})

    def test_the_schema_file_lists_the_same_vocabulary(self):
        schema = json.loads((HERE.parent / 'schema' / 'manifest-v1.schema.json').read_text())
        defs = schema['$defs']
        self.assertEqual(sorted(defs['scope']['enum']), sorted(M.SCOPES))
        self.assertEqual(sorted(defs['certainty']['enum']), sorted(M.CERTAINTY))
        self.assertEqual(sorted(defs['relationType']['enum']), sorted(M.RELATIONS))
        self.assertEqual(schema['properties']['version']['const'], M.VERSION)
        self.assertEqual(schema['properties']['format']['const'], M.FORMAT)
        self.assertEqual(sorted(defs['photo']['properties']), sorted(M._PHOTO_KEYS))
        self.assertEqual(sorted(defs['object']['properties']), sorted(M._OBJECT_KEYS))


if __name__ == '__main__':
    unittest.main()
