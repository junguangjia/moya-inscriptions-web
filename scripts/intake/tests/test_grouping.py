"""The correction engine. Every write goes to a temporary directory."""
import copy
import sys
import tempfile
import unittest
from pathlib import Path

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(HERE))
import grouping  # noqa: E402


def group(key, ids, parent=None, related=()):
    return {"key": key, "title": "物件" + key, "indices": ids, "parent": parent,
            "children": [], "related": list(related), "known": {"作者": key + "所署作者"},
            "inferred": {}, "unknown": [], "evidence": ["逐图核对"], "sources": [],
            "identityStatus": "confirmed", "identityReason": "原图题名", "isContext": False,
            "representatives": ids[:1], "photoRoles": {}, "notes": [], "reviewed": False,
            "fingerprint": "transient-fingerprint"}


class GroupingTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name) / "state"
        self.base = [group("A", [1, 2]), group("B", [2, 3]), group("C", [4])]
        self.photo_ids = [1, 2, 3, 4]

    def tearDown(self):
        self.tmp.cleanup()

    def payload(self, operations, request_id="request_0001"):
        current = grouping.project(self.base, self.photo_ids, self.root)
        return {"expectedRevision": current["revision"], "baseFingerprint": current["baseFingerprint"],
                "requestId": request_id, "operations": operations}

    def view(self):
        return grouping.project(self.base, self.photo_ids, self.root)

    def mapped(self, result):
        return {g["key"]: g for g in result["groups"]}

    def commit(self, payload):
        return grouping.commit(payload, self.base, self.photo_ids, self.root)

    def test_read_and_preview_leave_base_and_runtime_untouched(self):
        original = copy.deepcopy(self.base)
        p = self.payload([{"type": "move", "selections": [{"groupKey": "A", "photoIndices": [1]}], "targetKey": "B"}])
        preview = grouping.preview(p, self.base, self.photo_ids, self.root)
        self.assertFalse(preview["saved"])
        self.assertEqual(self.base, original)
        self.assertFalse(self.root.exists())
        saved = self.commit({**p, "previewFingerprint": preview["previewFingerprint"]})
        self.assertEqual(preview["groups"], saved["groups"])
        self.assertEqual(preview["changes"], saved["changes"])

    def test_move_only_explicit_source_occurrences_and_deduplicate_target(self):
        result = self.commit(self.payload([{"type": "move", "selections": [{"groupKey": "A", "photoIndices": [1, 2]}], "targetKey": "B"}]))
        groups = self.mapped(result)
        self.assertNotIn("A", groups)
        self.assertEqual(groups["B"]["indices"], [2, 3, 1])
        self.assertEqual(groups["C"]["indices"], [4])
        self.assertEqual({i for g in groups.values() for i in g["indices"]}, set(self.photo_ids))

    def test_extract_multiple_groups_into_new_group(self):
        result = self.commit(self.payload([{"type": "new", "key": "user:test_group", "title": "新整理组",
                                            "selections": [{"groupKey": "A", "photoIndices": [1]}, {"groupKey": "B", "photoIndices": [3]}]}]))
        groups = self.mapped(result)
        self.assertEqual(groups["A"]["indices"], [2])
        self.assertEqual(groups["B"]["indices"], [2])
        self.assertEqual(groups["user:test_group"]["indices"], [1, 3])
        self.assertEqual(len(groups["user:test_group"]["priorGroupingEvidence"]), 2)
        self.assertEqual(groups["user:test_group"]["known"], {})

    def test_unassign_preserves_other_membership_and_can_move_back(self):
        first = self.commit(self.payload([{"type": "unassign", "selections": [{"groupKey": "A", "photoIndices": [2]}]}]))
        groups = self.mapped(first)
        self.assertEqual(groups["A"]["indices"], [1])
        self.assertEqual(groups["B"]["indices"], [2, 3])
        self.assertEqual(groups[grouping.UNASSIGNED]["indices"], [2])
        self.assertTrue(groups[grouping.UNASSIGNED]["isUnassigned"])
        second = self.commit(self.payload([{"type": "move", "selections": [{"groupKey": grouping.UNASSIGNED, "photoIndices": [2]}], "targetKey": "A"}], "request_0002"))
        self.assertNotIn(grouping.UNASSIGNED, self.mapped(second))

    def test_merge_rewires_parent_and_related_but_preserves_source_facts(self):
        self.base[2]["parent"] = "B"
        self.base[1]["children"] = ["C"]
        self.base[2]["related"] = [{"objectKey": "B", "type": "rubbing-of", "note": "原石关系"}, "external-unknown-reference"]
        result = self.commit(self.payload([{"type": "merge", "groupKeys": ["A", "B"], "targetKey": "A", "title": "合并后物件"}]))
        groups = self.mapped(result)
        self.assertEqual(groups["A"]["indices"], [1, 2, 3])
        self.assertEqual(groups["C"]["parent"], "A")
        self.assertEqual(groups["A"]["children"], ["C"])
        self.assertEqual(groups["C"]["related"][0]["objectKey"], "A")
        self.assertIn("external-unknown-reference", groups["C"]["related"])
        facts = {x["key"]: x["known"] for x in groups["A"]["priorGroupingEvidence"]}
        self.assertEqual(facts["A"]["作者"], "A所署作者")
        self.assertEqual(facts["B"]["作者"], "B所署作者")
        self.assertTrue(groups["A"]["reviewFactsNeedRecheck"])

    def test_ancestor_descendant_merge_has_no_cycle(self):
        self.base = [group("A", [1]), group("B", [2], "A"), group("C", [3, 4], "B")]
        self.base[0]["children"] = ["B"]
        self.base[1]["children"] = ["C"]
        result = self.commit(self.payload([{"type": "merge", "groupKeys": ["A", "C"], "targetKey": "C"}]))
        groups = self.mapped(result)
        self.assertIsNone(groups["C"]["parent"])
        self.assertEqual(groups["B"]["parent"], "C")

    def test_commit_is_idempotent_and_conflicting_request_id_refused(self):
        p = self.payload([{"type": "rename", "groupKey": "A", "title": "新标题"}])
        first = self.commit(p)
        second = self.commit(p)
        self.assertTrue(second["alreadyApplied"])
        self.assertEqual(first["changeId"], second["changeId"])
        self.assertEqual(first["revision"], second["revision"])
        p["operations"][0]["title"] = "同请求号不应再改"
        with self.assertRaisesRegex(grouping.GroupingError, "GROUPING_REQUEST_ID_REUSED"):
            self.commit(p)

    def test_two_windows_revision_guard_and_preview_guard(self):
        old = self.payload([{"type": "rename", "groupKey": "A", "title": "旧窗口"}])
        self.commit(self.payload([{"type": "rename", "groupKey": "B", "title": "新窗口"}], "request_other"))
        with self.assertRaisesRegex(grouping.GroupingError, "GROUPING_REVISION_CHANGED"):
            self.commit(old)
        fresh = self.payload([{"type": "rename", "groupKey": "A", "title": "新窗口二"}], "request_newer")
        with self.assertRaisesRegex(grouping.GroupingError, "GROUPING_PREVIEW_CHANGED"):
            self.commit({**fresh, "previewFingerprint": "incorrect-preview"})
        self.assertEqual(self.view()["revision"], 1)

    def test_invalid_batch_does_not_partially_save(self):
        p = self.payload([{"type": "move", "selections": [{"groupKey": "A", "photoIndices": [1]}], "targetKey": "B"},
                          {"type": "rename", "groupKey": "absent", "title": "不存在"}])
        with self.assertRaisesRegex(grouping.GroupingError, "GROUPING_TARGET_UNKNOWN"):
            self.commit(p)
        self.assertEqual(self.view()["revision"], 0)
        self.assertFalse((self.root / "grouping-v1/state.json").exists())

    def test_undo_restores_batch_and_old_feedback_is_untouched(self):
        (self.root / "events").mkdir(parents=True)
        feedback = self.root / "events/previous-owner.json"
        feedback.write_text('{"note":"旧反馈必须保留"}')
        original = self.view()["groups"]
        first = self.commit(self.payload([{"type": "new", "key": "user:split", "title": "拆出组", "selections": [{"groupKey": "A", "photoIndices": [1]}]}]))
        p = {"expectedRevision": first["revision"], "baseFingerprint": first["baseFingerprint"], "requestId": "undo_request_001", "changeId": first["changeId"]}
        restored = grouping.undo(p, self.base, self.photo_ids, self.root)
        self.assertEqual(original, restored["groups"])
        self.assertFalse(restored["canUndo"])
        self.assertTrue(restored["history"][0].get("undoneAt"))
        self.assertEqual(feedback.read_text(), '{"note":"旧反馈必须保留"}')
        repeated = grouping.undo(p, self.base, self.photo_ids, self.root)
        self.assertTrue(repeated["alreadyApplied"])
        self.assertEqual(restored["revision"], repeated["revision"])

    def test_new_source_photo_does_not_disappear_behind_manual_override(self):
        self.commit(self.payload([{"type": "move", "selections": [{"groupKey": "A", "photoIndices": [1]}], "targetKey": "B"}]))
        self.base[0]["indices"].append(5)
        self.photo_ids.append(5)
        current = self.view()
        self.assertTrue(current["baseChangedSinceSave"])
        self.assertIn(5, self.mapped(current)[grouping.UNASSIGNED]["indices"])
        self.assertIn(1, self.mapped(current)["B"]["indices"])

    def test_a_photo_no_object_names_waits_in_the_tray(self):
        self.photo_ids.append(9)
        tray = self.mapped(self.view())[grouping.UNASSIGNED]
        self.assertEqual(tray["indices"], [9])
        moved = self.commit(self.payload([{"type": "move", "selections": [{"groupKey": grouping.UNASSIGNED, "photoIndices": [9]}], "targetKey": "C"}]))
        self.assertNotIn(grouping.UNASSIGNED, self.mapped(moved))
        self.assertEqual(self.mapped(moved)["C"]["indices"], [4, 9])

    def test_role_sets_scope_and_parts_and_keeps_what_is_left_out(self):
        first = self.commit(self.payload([{"type": "role", "groupKey": "A", "photoIndices": [1, 2], "scope": "whole", "parts": ["碑阳", " 碑阳 ", "碑额"]}]))
        self.assertEqual(self.mapped(first)["A"]["photoRoles"], {"1": {"scope": "whole", "parts": ["碑阳", "碑额"]}, "2": {"scope": "whole", "parts": ["碑阳", "碑额"]}})
        self.assertEqual(self.mapped(first)["B"]["photoRoles"], {})
        second = self.commit(self.payload([{"type": "role", "groupKey": "A", "photoIndices": [1], "scope": None}], "request_0002"))
        self.assertEqual(self.mapped(second)["A"]["photoRoles"]["1"], {"parts": ["碑阳", "碑额"]})
        third = self.commit(self.payload([{"type": "role", "groupKey": "A", "photoIndices": [1], "parts": []}], "request_0003"))
        self.assertNotIn("1", self.mapped(third)["A"]["photoRoles"])
        self.assertEqual(self.mapped(third)["A"]["indices"], [1, 2])

    def test_role_refuses_unknown_scope_foreign_photo_and_bad_tags(self):
        for operation in ({"type": "role", "groupKey": "A", "photoIndices": [1], "scope": "front"},
                          {"type": "role", "groupKey": "A", "photoIndices": [4], "scope": "whole"},
                          {"type": "role", "groupKey": "A", "photoIndices": [1], "parts": ["x" * 41]},
                          {"type": "role", "groupKey": "A", "photoIndices": [1]}):
            with self.assertRaises(grouping.GroupingError):
                self.commit(self.payload([operation]))
        self.assertEqual(self.view()["revision"], 0)

    def test_a_moved_photo_carries_its_role(self):
        self.commit(self.payload([{"type": "role", "groupKey": "A", "photoIndices": [1], "scope": "detail", "parts": ["碑阴"]}]))
        moved = self.commit(self.payload([{"type": "move", "selections": [{"groupKey": "A", "photoIndices": [1]}], "targetKey": "C"}], "request_0002"))
        groups = self.mapped(moved)
        self.assertEqual(groups["C"]["photoRoles"], {"1": {"scope": "detail", "parts": ["碑阴"]}})
        self.assertEqual(groups["A"]["photoRoles"], {})

    def test_relate_and_unrelate(self):
        first = self.commit(self.payload([{"type": "relate", "fromKey": "A", "toKey": "C", "relationType": "rubbing-of", "note": "拓自此石"}]))
        self.assertEqual(self.mapped(first)["A"]["related"], [{"objectKey": "C", "type": "rubbing-of", "note": "拓自此石"}])
        with self.assertRaisesRegex(grouping.GroupingError, "GROUPING_RELATION_EXISTS"):
            self.commit(self.payload([{"type": "relate", "fromKey": "A", "toKey": "C", "relationType": "rubbing-of"}], "request_0002"))
        # The same type never holds in both directions, directed or symmetric.
        with self.assertRaisesRegex(grouping.GroupingError, "GROUPING_RELATION_EXISTS"):
            self.commit(self.payload([{"type": "relate", "fromKey": "C", "toKey": "A", "relationType": "rubbing-of"}], "request_0003"))
        self.commit(self.payload([{"type": "relate", "fromKey": "A", "toKey": "B", "relationType": "same-site"}], "request_0004"))
        with self.assertRaisesRegex(grouping.GroupingError, "GROUPING_RELATION_EXISTS"):
            self.commit(self.payload([{"type": "relate", "fromKey": "B", "toKey": "A", "relationType": "same-site"}], "request_0005"))
        for operation in ({"type": "relate", "fromKey": "A", "toKey": "A", "relationType": "related"},
                          {"type": "relate", "fromKey": "A", "toKey": "B", "relationType": "looks-like"},
                          {"type": "unrelate", "fromKey": "B", "toKey": "C", "relationType": "related"}):
            with self.assertRaises(grouping.GroupingError):
                self.commit(self.payload([operation], "request_0006"))
        removed = self.commit(self.payload([{"type": "unrelate", "fromKey": "A", "toKey": "C", "relationType": "rubbing-of"}], "request_0007"))
        self.assertEqual(self.mapped(removed)["A"]["related"], [{"objectKey": "B", "type": "same-site", "note": ""}])

    def test_merge_follows_relations_and_drops_the_ones_that_become_self_or_duplicate(self):
        self.commit(self.payload([{"type": "relate", "fromKey": "A", "toKey": "C", "relationType": "related"},
                                  {"type": "relate", "fromKey": "B", "toKey": "C", "relationType": "related", "note": "另一条"},
                                  {"type": "relate", "fromKey": "C", "toKey": "B", "relationType": "rubbing-of"},
                                  {"type": "relate", "fromKey": "A", "toKey": "B", "relationType": "same-site"}]))
        merged = self.mapped(self.commit(self.payload([{"type": "merge", "groupKeys": ["A", "B"], "targetKey": "A"}], "request_0002")))
        self.assertEqual(merged["A"]["related"], [{"objectKey": "C", "type": "related", "note": ""}])
        self.assertEqual(merged["C"]["related"], [{"objectKey": "A", "type": "rubbing-of", "note": ""}])

    def test_merge_keeps_a_symmetric_relation_from_one_side_only(self):
        self.base.append(group("D", [4]))
        self.commit(self.payload([{"type": "relate", "fromKey": "A", "toKey": "C", "relationType": "same-site"},
                                  {"type": "relate", "fromKey": "C", "toKey": "D", "relationType": "same-site"}]))
        merged = self.mapped(self.commit(self.payload([{"type": "merge", "groupKeys": ["A", "D"], "targetKey": "A"}], "request_0002")))
        links = [(key, link["objectKey"]) for key, g in merged.items() for link in g["related"] if link["type"] == "same-site"]
        self.assertEqual(len(links), 1)
        self.assertEqual(set(links[0]), {"A", "C"})

    def test_merge_lets_the_kept_group_speak_for_a_shared_photo(self):
        self.commit(self.payload([{"type": "role", "groupKey": "A", "photoIndices": [2], "scope": "environment"},
                                  {"type": "role", "groupKey": "B", "photoIndices": [2], "scope": "detail", "parts": ["碑阴"]}]))
        merged = self.mapped(self.commit(self.payload([{"type": "merge", "groupKeys": ["A", "B"], "targetKey": "B"}], "request_0002")))
        self.assertEqual(merged["B"]["photoRoles"]["2"], {"scope": "detail", "parts": ["碑阴"]})
        self.assertEqual(merged["B"]["mergedFrom"], ["A"])

    def test_the_tray_cannot_be_merged(self):
        self.commit(self.payload([{"type": "unassign", "selections": [{"groupKey": "A", "photoIndices": [1]}]}]))
        for target in ("C", grouping.UNASSIGNED):
            with self.assertRaisesRegex(grouping.GroupingError, "GROUPING_MERGE_SCOPE_INVALID"):
                self.commit(self.payload([{"type": "merge", "groupKeys": ["C", grouping.UNASSIGNED], "targetKey": target}], "request_0002"))

    def test_review_mark_is_cleared_when_the_photos_change(self):
        marked = self.commit(self.payload([{"type": "review", "groupKey": "C", "reviewed": True}]))
        self.assertTrue(self.mapped(marked)["C"]["reviewed"])
        self.assertEqual(self.mapped(marked)["C"]["indices"], [4])
        moved = self.commit(self.payload([{"type": "move", "selections": [{"groupKey": "A", "photoIndices": [1]}], "targetKey": "C"}], "request_0002"))
        self.assertFalse(self.mapped(moved)["C"]["reviewed"])
        with self.assertRaises(grouping.GroupingError):
            self.commit(self.payload([{"type": "review", "groupKey": "C", "reviewed": "yes"}], "request_0003"))

    def test_notes_are_added_removed_and_undone(self):
        noted = self.commit(self.payload([{"type": "note", "groupKey": "A", "noteId": "note_0000001", "photoIndex": 2, "text": " 这张是碑阴 "}]))
        self.assertEqual(self.mapped(noted)["A"]["notes"], [{"id": "note_0000001", "photoIndex": 2, "text": "这张是碑阴"}])
        for operation in ({"type": "note", "groupKey": "A", "noteId": "note_0000001", "text": "同一编号"},
                          {"type": "note", "groupKey": "A", "noteId": "note_0000002", "photoIndex": 4, "text": "不在本组的照片"},
                          {"type": "note", "groupKey": "A", "noteId": "note_0000003", "text": "   "},
                          {"type": "note", "groupKey": "A", "noteId": "note_0000004", "photoIndex": True, "text": "编号不是数字"},
                          {"type": "unnote", "groupKey": "A", "noteId": "note_absent"}):
            with self.assertRaises(grouping.GroupingError):
                self.commit(self.payload([operation], "request_0002"))
        undone = grouping.undo({"expectedRevision": noted["revision"], "baseFingerprint": noted["baseFingerprint"], "requestId": "undo_request_001"},
                               self.base, self.photo_ids, self.root)
        self.assertEqual(self.mapped(undone)["A"]["notes"], [])


if __name__ == "__main__":
    unittest.main()
