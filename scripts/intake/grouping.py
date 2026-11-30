"""The Owner's corrections to a batch: reversible, and kept apart from the agent's manifest.

Every correction is an operation on the group view of the manifest's objects: move photos, split them into a new
group, merge groups, rename, set a photo's 拍摄范围 and 物件部位, add or remove a relation between two objects, mark a
group as checked, leave a note. The manifest and the photos are never changed here. One atomic state file plus
append-only change receipts make a batch of operations persistent and undoable.
"""
from __future__ import annotations

import copy
import fcntl
import hashlib
import json
import os
import re
import time
import uuid
from contextlib import contextmanager
from pathlib import Path

import manifest as manifest_format

UNASSIGNED = "user:unassigned"


class GroupingError(ValueError):
    pass


def _canonical(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def _digest(value):
    return hashlib.sha256(_canonical(value).encode()).hexdigest()


def _unique(values):
    result, seen = [], set()
    for value in values:
        key = _canonical(value)
        if key not in seen:
            result.append(value)
            seen.add(key)
    return result


def _without_fingerprint(group):
    return {k: copy.deepcopy(v) for k, v in group.items() if k != "fingerprint"}


def _base(groups, photo_ids):
    allowed = set(photo_ids)
    result = {}
    for group in groups:
        key = group.get("key")
        if not isinstance(key, str) or not key or key in result:
            raise GroupingError("GROUPING_BASE_INVALID")
        g = _without_fingerprint(group)
        if not isinstance(g.get("indices"), list) or any(type(i) is not int or i not in allowed for i in g["indices"]):
            raise GroupingError("GROUPING_PHOTO_UNKNOWN")
        g["indices"] = _unique(g["indices"])
        result[key] = g
    return result


def _location(state_root):
    return Path(state_root) / "grouping-v1"


def _empty():
    return {"version": 1, "revision": 0, "overrides": {}, "removed": [], "active": [], "history": [], "requests": {}}


def _state(state_root):
    path = _location(state_root) / "state.json"
    if not path.exists():
        return _empty()
    try:
        data = json.loads(path.read_text())
        if data.get("version") != 1 or type(data.get("revision")) is not int or not all(k in data for k in ["overrides", "removed", "active", "history", "requests"]):
            raise ValueError()
        return data
    except (OSError, ValueError, TypeError):
        raise GroupingError("GROUPING_STATE_UNREADABLE") from None


def _write(path, value):
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    temp = path.with_name(path.name + "." + uuid.uuid4().hex + ".tmp")
    fd = os.open(temp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    try:
        with os.fdopen(fd, "w") as stream:
            stream.write(_canonical(value))
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temp, path)
    finally:
        if temp.exists():
            temp.unlink()


@contextmanager
def _locked(state_root):
    directory = _location(state_root)
    directory.mkdir(parents=True, exist_ok=True, mode=0o700)
    fd = os.open(directory / "state.lock", os.O_RDWR | os.O_CREAT, 0o600)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX)
        yield
    finally:
        fcntl.flock(fd, fcntl.LOCK_UN)
        os.close(fd)


def _clean_relations(groups):
    """Typed relations stay consistent across the whole graph: none points at a group that is gone or at its own
    group, none is listed twice, and a symmetric one is kept from one side only."""
    pairs = set()
    for key, group in groups.items():
        kept, seen = [], set()
        for link in group.get("related", []):
            if isinstance(link, dict) and link.get("type"):
                other, kind = link.get("objectKey"), link["type"]
                if other not in groups or other == key or (other, kind) in seen:
                    continue
                symmetric = manifest_format.RELATIONS.get(kind, {}).get("symmetric")
                pair = (kind, tuple(sorted((key, other))))
                if symmetric and pair in pairs:
                    continue
                seen.add((other, kind))
                pairs.add(pair)
            kept.append(link)
        if kept != group.get("related", []):
            group["related"] = kept


def _project(base, state, photo_ids):
    groups = {k: copy.deepcopy(g) for k, g in base.items() if k not in state["removed"]}
    groups.update(copy.deepcopy(state['overrides']))
    # A correction saved earlier may name an object the manifest no longer has.
    _clean_relations(groups)
    # A photo the manifest gained after an older correction must not disappear behind that correction.
    # The same holds for a photo that no object of the manifest names: it waits in the tray, never out of sight.
    missing = set(photo_ids) - {i for g in groups.values() for i in g["indices"]}
    if missing:
        tray = groups.setdefault(UNASSIGNED, _new_group(UNASSIGNED, "暂存 · 待归组", True))
        tray["indices"] = _unique(tray["indices"] + sorted(missing))
        tray["unknown"] = _unique(tray["unknown"] + ["整理记录更新后出现新照片，先保留在此，等待明确归属。"])
    _validate_graph(groups, set(photo_ids))
    return groups


def _validate_graph(groups, photo_ids):
    for key, group in groups.items():
        if group["key"] != key or not set(group["indices"]) <= photo_ids:
            raise GroupingError("GROUPING_PHOTO_UNKNOWN")
        parent = group.get("parent")
        seen = {key}
        while parent:
            if parent not in groups:
                raise GroupingError("GROUPING_PARENT_UNKNOWN")
            if parent in seen:
                raise GroupingError("GROUPING_PARENT_CYCLE")
            seen.add(parent)
            parent = groups[parent].get("parent")


def _response(base, state, photo_ids, **extra):
    groups = _project(base, state, photo_ids)
    fingerprint = _digest(base)
    return {"groups": list(groups.values()), "revision": state["revision"],
            "baseFingerprint": fingerprint, "history": copy.deepcopy(state["history"]),
            "canUndo": bool(state["active"]), "unassignedKey": UNASSIGNED,
            "baseChangedSinceSave": bool(state.get("baseFingerprint") and state["baseFingerprint"] != fingerprint),
            **extra}


def project(base_groups, photo_ids, state_root):
    """Read-only projection. Missing state does not create directories or files."""
    return _response(_base(base_groups, photo_ids), _state(state_root), photo_ids)


def _title(value):
    if not isinstance(value, str) or not value.strip() or len(value.strip()) > 120 or any(ord(c) < 32 for c in value):
        raise GroupingError("GROUPING_TITLE_INVALID")
    return value.strip()


def _selections(operation, groups):
    values = operation.get("selections")
    if not isinstance(values, list) or not values:
        raise GroupingError("GROUPING_SELECTION_REQUIRED")
    selected = {}
    for value in values:
        if not isinstance(value, dict) or not isinstance(value.get("groupKey"), str) or value["groupKey"] not in groups:
            raise GroupingError("GROUPING_SOURCE_UNKNOWN")
        key = value["groupKey"]
        ids = value.get("photoIndices")
        if not isinstance(ids, list) or not ids or any(type(i) is not int for i in ids) or not set(ids) <= set(groups[key]["indices"]):
            raise GroupingError("GROUPING_PHOTO_OUTSIDE_SOURCE")
        selected[key] = _unique(selected.get(key, []) + ids)
    return selected


def _new_group(key, title, is_unassigned=False):
    return {"key": key, "title": title, "indices": [], "photoRoles": {}, "catalogKind": None,
            "kind": "待归组照片" if is_unassigned else "用户整理组", "known": {}, "inferred": {},
            "unknown": ["归组暂未确定。"] if is_unassigned else ["这是你新建的组；名称、作者、年代等资料尚待补充。"],
            "evidence": [], "sources": [], "links": {}, "parent": None, "children": [],
            "related": [], "isContext": False, "isUnassigned": is_unassigned,
            "identityStatus": "unknown", "identityReason": "暂存尚待归组的照片。" if is_unassigned else "这是你新建的组，身份资料尚待补充。",
            "representatives": [], "ownerAdjusted": True, "reviewed": False, "notes": [],
            "priorGroupingEvidence": []}


def _evidence_copy(group):
    return {k: copy.deepcopy(group[k]) for k in ["key", "title", "indices", "known", "inferred", "unknown", "sources", "evidence", "links", "identityStatus", "identityReason"] if k in group}


def _changed(group):
    group["ownerAdjusted"] = True
    group["reviewFactsNeedRecheck"] = True
    group["reviewed"] = False
    group["photoRoles"] = {k: v for k, v in group.get("photoRoles", {}).items() if int(k) in group["indices"]}
    group["representatives"] = [i for i in group.get("representatives", []) if i in group["indices"]]
    if not group["representatives"] and group["indices"]:
        group["representatives"] = group["indices"][:1]


def _repair_references(groups, aliases=None, removed=()):
    aliases = aliases or {}
    removed = set(removed)
    previous_parents = {key: group.get("parent") for key, group in groups.items()}
    for key, group in groups.items():
        parent = aliases.get(group.get("parent"), group.get("parent"))
        group["parent"] = parent if parent in groups and parent != key else None
    for key, group in groups.items():
        related = []
        original_related = group.get("related", [])
        for ref in original_related:
            if isinstance(ref, str):
                target = aliases.get(ref, ref)
                if target not in removed and not (target == key and target != ref):
                    related.append(target)
            elif isinstance(ref, dict):
                item = copy.deepcopy(ref)
                ref_key = "objectKey" if "objectKey" in item else "key" if "key" in item else None
                if ref_key:
                    target = aliases.get(item[ref_key], item[ref_key])
                    if target in removed or (target == key and target != item[ref_key]):
                        continue
                    item[ref_key] = target
                related.append(item)
        deduplicated, seen_links = [], set()
        for item in related:
            mark = (item.get("objectKey"), item.get("type")) if isinstance(item, dict) and item.get("type") else None
            if mark and mark in seen_links:
                continue
            seen_links.add(mark)
            deduplicated.append(item)
        group["related"] = original_related if deduplicated == original_related else _unique(deduplicated)
        children = [aliases.get(child, child) for child in group.get("children", [])
                    if aliases.get(child, child) in groups and aliases.get(child, child) != key]
        group["children"] = _unique(children) if children != group.get("children", []) else children
    for key, group in groups.items():
        old_parent, parent = previous_parents[key], group["parent"]
        if old_parent != parent and old_parent in groups:
            groups[old_parent]["children"] = [child for child in groups[old_parent]["children"] if child != key]
        if old_parent != parent and parent:
            children = groups[group["parent"]]["children"]
            if key not in children:
                children.append(key)
    _clean_relations(groups)


def _group(operation, groups, name="groupKey"):
    key = operation.get(name)
    if not isinstance(key, str) or key not in groups:
        raise GroupingError("GROUPING_TARGET_UNKNOWN")
    return groups[key]


def _note_text(value, limit):
    if not isinstance(value, str) or len(value) > limit or any(ord(c) < 32 and c not in "\n\t" for c in value):
        raise GroupingError("GROUPING_NOTE_INVALID")
    return value.strip()


def _role(operation, groups):
    """拍摄范围 and 物件部位 of chosen photos within one group. A field left out of the operation keeps its value."""
    group = _group(operation, groups)
    ids = operation.get("photoIndices")
    if not isinstance(ids, list) or not ids or any(type(i) is not int for i in ids) or not set(ids) <= set(group["indices"]):
        raise GroupingError("GROUPING_PHOTO_OUTSIDE_SOURCE")
    if "scope" not in operation and "parts" not in operation:
        raise GroupingError("GROUPING_ROLE_INVALID")
    scope = operation.get("scope")
    if "scope" in operation and scope is not None and scope not in manifest_format.SCOPES:
        raise GroupingError("GROUPING_ROLE_INVALID")
    parts = manifest_format.clean_parts(operation["parts"]) if "parts" in operation else None
    if "parts" in operation and parts is None:
        raise GroupingError("GROUPING_ROLE_INVALID")
    roles = group.setdefault("photoRoles", {})
    for index in _unique(ids):
        role = dict(roles.get(str(index), {}))
        if "scope" in operation:
            role.pop("scope", None)
            if scope:
                role["scope"] = scope
        if "parts" in operation:
            role.pop("parts", None)
            if parts:
                role["parts"] = list(parts)
        if role:
            roles[str(index)] = role
        else:
            roles.pop(str(index), None)
    group["ownerAdjusted"] = True
    return {"type": "role", "targetKey": group["key"], "targetTitle": group["title"], "photoCount": len(_unique(ids))}


def _same_relation(link, kind, other):
    return isinstance(link, dict) and link.get("type") == kind and link.get("objectKey") == other


def _relate(operation, groups):
    source, target = _group(operation, groups, "fromKey"), _group(operation, groups, "toKey")
    kind = operation.get("relationType")
    if kind not in manifest_format.RELATIONS or source["key"] == target["key"] or UNASSIGNED in (source["key"], target["key"]):
        raise GroupingError("GROUPING_RELATION_INVALID")
    note = _note_text(operation.get("note", ""), 2000)
    # The same type never holds in both directions: a symmetric one is one fact, a directed one cannot be both.
    exists = any(_same_relation(link, kind, target["key"]) for link in source.get("related", [])) \
        or any(_same_relation(link, kind, source["key"]) for link in target.get("related", []))
    if exists:
        raise GroupingError("GROUPING_RELATION_EXISTS")
    source["related"] = list(source.get("related", [])) + [{"objectKey": target["key"], "type": kind, "note": note}]
    source["ownerAdjusted"] = True
    return {"type": "relate", "targetKey": source["key"], "targetTitle": source["title"], "photoCount": 0,
            "otherKey": target["key"], "otherTitle": target["title"], "relationType": kind}


def _unrelate(operation, groups):
    source, target = _group(operation, groups, "fromKey"), _group(operation, groups, "toKey")
    kind = operation.get("relationType")
    kept = [link for link in source.get("related", []) if not _same_relation(link, kind, target["key"])]
    if len(kept) == len(source.get("related", [])):
        raise GroupingError("GROUPING_RELATION_UNKNOWN")
    source["related"] = kept
    source["ownerAdjusted"] = True
    return {"type": "unrelate", "targetKey": source["key"], "targetTitle": source["title"], "photoCount": 0,
            "otherKey": target["key"], "otherTitle": target["title"], "relationType": kind}


def _review(operation, groups):
    group = _group(operation, groups)
    if type(operation.get("reviewed")) is not bool or group["key"] == UNASSIGNED:
        raise GroupingError("GROUPING_OPERATION_INVALID")
    group["reviewed"] = operation["reviewed"]
    return {"type": "review", "targetKey": group["key"], "targetTitle": group["title"], "photoCount": len(group["indices"]),
            "reviewed": operation["reviewed"]}


def _note(operation, groups):
    group = _group(operation, groups)
    text = _note_text(operation.get("text"), 2000)
    note_id = operation.get("noteId")
    index = operation.get("photoIndex")
    if not text or not isinstance(note_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,100}", note_id) \
            or any(n.get("id") == note_id for g in groups.values() for n in g.get("notes", [])) \
            or (index is not None and (type(index) is not int or index not in group["indices"])):
        raise GroupingError("GROUPING_NOTE_INVALID")
    group["notes"] = list(group.get("notes", [])) + [{"id": note_id, "photoIndex": index, "text": text}]
    return {"type": "note", "targetKey": group["key"], "targetTitle": group["title"], "photoCount": 1 if index else 0}


def _unnote(operation, groups):
    group = _group(operation, groups)
    kept = [n for n in group.get("notes", []) if n.get("id") != operation.get("noteId")]
    if len(kept) == len(group.get("notes", [])):
        raise GroupingError("GROUPING_NOTE_INVALID")
    group["notes"] = kept
    return {"type": "unnote", "targetKey": group["key"], "targetTitle": group["title"], "photoCount": 0}


_ANNOTATIONS = {"role": _role, "relate": _relate, "unrelate": _unrelate, "review": _review, "note": _note,
                "unnote": _unnote}


def _operations(before, operations, photo_ids):
    if not isinstance(operations, list) or not operations or len(operations) > 2000:
        raise GroupingError("GROUPING_OPERATIONS_REQUIRED")
    groups = copy.deepcopy(before)
    original_coverage = {i for g in before.values() for i in g["indices"]}
    summary = []
    for operation in operations:
        if not isinstance(operation, dict):
            raise GroupingError("GROUPING_OPERATION_INVALID")
        action = operation.get("type", operation.get("action"))
        if action in {"move", "new", "unassign"}:
            selections = _selections(operation, groups)
            if action == "new":
                key = operation.get("key")
                if not isinstance(key, str) or not re.fullmatch(r"user:[A-Za-z0-9_-]{1,80}", key) or key in groups or key == UNASSIGNED:
                    raise GroupingError("GROUPING_NEW_KEY_INVALID")
                groups[key] = _new_group(key, _title(operation.get("title")))
            elif action == "unassign":
                key = UNASSIGNED
                if not isinstance(key, str) or key not in groups:
                    groups[key] = _new_group(key, "暂存 · 待归组", True)
            else:
                key = operation.get("targetKey")
                if key not in groups:
                    raise GroupingError("GROUPING_TARGET_UNKNOWN")
            if key in selections:
                raise GroupingError("GROUPING_SAME_SOURCE_TARGET")
            selected_ids = _unique([i for ids in selections.values() for i in ids])
            sources = [_evidence_copy(groups[source]) for source in selections]
            target = groups[key]
            target["indices"] = _unique(target["indices"] + selected_ids)
            target["priorGroupingEvidence"] = _unique(target.get("priorGroupingEvidence", []) + sources)
            for source in selections:
                for index in selections[source]:
                    role = groups[source].get("photoRoles", {}).get(str(index))
                    if role:
                        target.setdefault("photoRoles", {}).setdefault(str(index), copy.deepcopy(role))
            _changed(target)
            removed = []
            for source, ids in selections.items():
                groups[source]["indices"] = [i for i in groups[source]["indices"] if i not in ids]
                _changed(groups[source])
                if not groups[source]["indices"]:
                    del groups[source]
                    removed.append(source)
            _repair_references(groups, removed=removed)
            summary.append({"type": action, "photoCount": len(selected_ids), "sourceGroupKeys": list(selections), "targetKey": key, "targetTitle": target["title"]})
        elif action == "merge":
            keys, target_key = operation.get("groupKeys"), operation.get("targetKey")
            if not isinstance(keys, list) or any(not isinstance(k, str) for k in keys) or len(set(keys)) < 2 or any(k not in groups for k in keys) or not isinstance(target_key, str) or target_key not in keys:
                raise GroupingError("GROUPING_MERGE_SCOPE_INVALID")
            if UNASSIGNED in keys:
                raise GroupingError("GROUPING_MERGE_SCOPE_INVALID")
            keys = _unique(keys)
            target = groups[target_key]
            source_records = [_evidence_copy(groups[k]) for k in keys]
            target["indices"] = _unique(target["indices"] + [i for k in keys for i in groups[k]["indices"]])
            target["priorGroupingEvidence"] = _unique(target.get("priorGroupingEvidence", []) + source_records)
            target["related"] = _unique([ref for k in keys for ref in groups[k].get("related", [])])
            # The group that is kept speaks first for a photo both groups hold.
            roles = {}
            for k in [target_key] + [k for k in keys if k != target_key]:
                for index, role in groups[k].get("photoRoles", {}).items():
                    roles.setdefault(index, copy.deepcopy(role))
            target["photoRoles"] = roles
            target["notes"] = _unique([note for k in keys for note in groups[k].get("notes", [])])
            target["mergedFrom"] = _unique(target.get("mergedFrom", []) + [m for k in keys if k != target_key
                                                                           for m in [k] + groups[k].get("mergedFrom", [])])
            if operation.get("title") is not None:
                target["title"] = _title(operation["title"])
            target["unknown"] = _unique(target.get("unknown", []) + ["本组合并前的各组资料仍保留；名称、作者、年代等字段应按照片重新核对，未自动合并为共同事实。"])
            _changed(target)
            aliases = {k: target_key for k in keys if k != target_key}
            for key in aliases:
                del groups[key]
            _repair_references(groups, aliases)
            # A merge between an ancestor and descendant must not create a cycle.
            node, seen = target_key, set()
            while node:
                if node in seen:
                    target["parent"] = None
                    _repair_references(groups)
                    break
                seen.add(node)
                node = groups[node].get("parent")
            summary.append({"type": "merge", "sourceGroupKeys": keys, "targetKey": target_key, "targetTitle": target["title"], "photoCount": len(target["indices"])})
        elif action == "rename":
            key = operation.get("groupKey")
            if not isinstance(key, str) or key not in groups or key == UNASSIGNED:
                raise GroupingError("GROUPING_TARGET_UNKNOWN")
            groups[key]["title"] = _title(operation.get("title"))
            _changed(groups[key])
            summary.append({"type": "rename", "targetKey": key, "targetTitle": groups[key]["title"], "photoCount": len(groups[key]["indices"])})
        elif action in _ANNOTATIONS:
            summary.append(_ANNOTATIONS[action](operation, groups))
        else:
            raise GroupingError("GROUPING_OPERATION_INVALID")
    _validate_graph(groups, set(photo_ids))
    if {i for g in groups.values() for i in g["indices"]} != original_coverage:
        raise GroupingError("GROUPING_PHOTO_COVERAGE_CHANGED")
    changes = []
    for key in sorted(set(before) | set(groups)):
        old, new = before.get(key), groups.get(key)
        if old != new:
            changes.append({"key": key, "title": (new or old)["title"], "beforeTitle": old["title"] if old else None,
                            "beforeIndices": old["indices"] if old else [], "afterIndices": new["indices"] if new else [],
                            "created": old is None, "removed": new is None,
                            "membershipChanged": (old or {}).get("indices", []) != (new or {}).get("indices", [])})
    if not changes:
        raise GroupingError("GROUPING_NO_CHANGE")
    return groups, changes, summary


def _checked(payload, base, state):
    if not isinstance(payload, dict):
        raise GroupingError("GROUPING_REQUEST_INVALID")
    if type(payload.get("expectedRevision")) is not int or payload["expectedRevision"] != state["revision"]:
        raise GroupingError("GROUPING_REVISION_CHANGED")
    if payload.get("baseFingerprint") != _digest(base):
        raise GroupingError("GROUPING_SOURCE_EVIDENCE_CHANGED")


def preview(payload, base_groups, photo_ids, state_root):
    base, state = _base(base_groups, photo_ids), _state(state_root)
    _checked(payload, base, state)
    before = _project(base, state, photo_ids)
    after, changes, summary = _operations(before, payload.get("operations"), photo_ids)
    fingerprint = _digest({"revision": state["revision"], "baseFingerprint": _digest(base), "operations": payload["operations"], "changes": changes})
    return {**_response(base, state, photo_ids), "groups": list(after.values()), "changes": changes,
            "changedGroupKeys": [c["key"] for c in changes], "summary": summary,
            "previewFingerprint": fingerprint, "saved": False}


def _request(payload, state, kind):
    if not isinstance(payload, dict):
        raise GroupingError("GROUPING_REQUEST_INVALID")
    request_id = payload.get("requestId")
    if not isinstance(request_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{8,100}", request_id):
        raise GroupingError("GROUPING_REQUEST_ID_INVALID")
    fingerprint = _digest({"kind": kind, "payload": payload})
    previous = state["requests"].get(request_id)
    if previous and previous["fingerprint"] != fingerprint:
        raise GroupingError("GROUPING_REQUEST_ID_REUSED")
    return request_id, fingerprint, previous


def commit(payload, base_groups, photo_ids, state_root):
    base = _base(base_groups, photo_ids)
    with _locked(state_root):
        state = _state(state_root)
        request_id, request_fingerprint, previous = _request(payload, state, "commit")
        if previous:
            return _response(base, state, photo_ids, saved=True, alreadyApplied=True, changeId=previous["changeId"], committedRevision=previous["revision"])
        result = preview(payload, base_groups, photo_ids, state_root)
        if payload.get("previewFingerprint") and payload["previewFingerprint"] != result["previewFingerprint"]:
            raise GroupingError("GROUPING_PREVIEW_CHANGED")
        before_overlay = {"overrides": copy.deepcopy(state["overrides"]), "removed": list(state["removed"])}
        after = {g["key"]: g for g in result["groups"]}
        state["overrides"] = {key: group for key, group in after.items() if key not in base or group != base[key]}
        state["removed"] = sorted(set(base) - set(after))
        state["revision"] += 1
        state["baseFingerprint"] = _digest(base)
        change_id, now = uuid.uuid4().hex, time.time()
        receipt = {"version": 1, "id": change_id, "requestId": request_id, "at": now, "revision": state["revision"],
                   "operations": payload["operations"], "changes": result["changes"], "summary": result["summary"],
                   "beforeOverlay": before_overlay, "afterOverlay": {"overrides": state["overrides"], "removed": state["removed"]},
                   "baseFingerprint": state["baseFingerprint"]}
        history = {k: copy.deepcopy(receipt[k]) for k in ["id", "at", "revision", "summary"]}
        history["changedGroupKeys"] = result["changedGroupKeys"]
        state["history"].append(history)
        state["active"].append(change_id)
        state["requests"][request_id] = {"fingerprint": request_fingerprint, "changeId": change_id, "revision": state["revision"]}
        _write(_location(state_root) / "events" / (change_id + ".json"), receipt)
        _write(_location(state_root) / "state.json", state)
        return _response(base, state, photo_ids, saved=True, changeId=change_id, committedRevision=state["revision"],
                         changes=result["changes"], changedGroupKeys=result["changedGroupKeys"], summary=result["summary"])


def undo(payload, base_groups, photo_ids, state_root):
    base = _base(base_groups, photo_ids)
    with _locked(state_root):
        state = _state(state_root)
        request_id, request_fingerprint, previous = _request(payload, state, "undo")
        if previous:
            return _response(base, state, photo_ids, saved=True, alreadyApplied=True, changeId=previous["changeId"], committedRevision=previous["revision"])
        _checked(payload, base, state)
        if not state["active"]:
            raise GroupingError("GROUPING_NOTHING_TO_UNDO")
        change_id = state["active"][-1]
        if payload.get("changeId") and payload["changeId"] != change_id:
            raise GroupingError("GROUPING_UNDO_NOT_LATEST")
        receipt = json.loads((_location(state_root) / "events" / (change_id + ".json")).read_text())
        before = _project(base, state, photo_ids)
        state.update(copy.deepcopy(receipt["beforeOverlay"]))
        after = _project(base, state, photo_ids)
        if {i for g in before.values() for i in g["indices"]} != {i for g in after.values() for i in g["indices"]}:
            raise GroupingError("GROUPING_SOURCE_EVIDENCE_CHANGED")
        state["active"].pop()
        state["revision"] += 1
        state["baseFingerprint"] = _digest(base)
        now = time.time()
        for item in state["history"]:
            if item["id"] == change_id:
                item["undoneAt"] = now
                item["undoneRevision"] = state["revision"]
        undo_id = uuid.uuid4().hex
        state["requests"][request_id] = {"fingerprint": request_fingerprint, "changeId": undo_id, "revision": state["revision"]}
        _write(_location(state_root) / "events" / (undo_id + ".json"), {"version": 1, "id": undo_id, "at": now, "type": "undo", "undoes": change_id, "revision": state["revision"]})
        _write(_location(state_root) / "state.json", state)
        return _response(base, state, photo_ids, saved=True, changeId=undo_id, undoneChangeId=change_id)
