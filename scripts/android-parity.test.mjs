import assert from "node:assert/strict";
import { test } from "node:test";
import { checkParity, loadParity, summarizeParity } from "./android-parity.mjs";

const apiRow = {
  id: "getItem",
  kind: "api",
  source: "GET /v1/item",
  summary: "Read an item",
  status: "pending",
  increment: "A1",
};
const behaviorRow = {
  id: "behavior-item",
  kind: "behavior",
  source: "docs/example.md#item",
  summary: "Open an item",
  status: "pending",
  increment: "A1",
};
const document = {
  paths: {
    "/v1/item": {
      parameters: [],
      get: { operationId: "getItem", summary: "Read an item" },
    },
  },
};
const source = (file) =>
  file === "docs/example.md" ? new Set(["item"]) : null;
const check = (rows, openApi = document) => checkParity(rows, openApi, source);

test("the tracked Android matrix covers every published operation and cites real headings", () => {
  const { rows, errors } = loadParity();
  assert.deepEqual(errors, []);
  assert.ok(rows.some((row) => row.kind === "behavior"));
});

test("exact method coverage ignores Path Item metadata and reports a pending row for new operations", () => {
  assert.deepEqual(check([apiRow, behaviorRow]), []);
  const withPost = {
    paths: {
      "/v1/item": {
        ...document.paths["/v1/item"],
        post: { operationId: "createItem" },
      },
    },
  };
  const missing = check([apiRow], withPost)[0];
  assert.match(missing, /Missing OpenAPI operation POST \/v1\/item/u);
  assert.match(missing, /in scope and needs no separate authorization/u);
  const row = JSON.parse(missing.slice(missing.indexOf("\n") + 1));
  assert.equal(row.id, "createItem");
  assert.equal(row.status, "pending");
  assert.equal(row.increment, "unassigned");
  assert.deepEqual(check([apiRow, row], withPost), []);
  assert.equal(summarizeParity([row]).byIncrement.unassigned.pending, 1);
  assert.match(
    check([apiRow, { ...row, status: "native", evidence: "#1" }], withPost)[0],
    /invalid increment/u,
  );
  assert.match(
    check([{ ...apiRow, source: "HEAD /v1/item" }])[0],
    /unknown OpenAPI operation.*same PR/u,
  );
});

test("duplicate ids, duplicate operations, and withdrawn documentation headings fail", () => {
  const errors = check([
    apiRow,
    { ...apiRow, id: "another-id" },
    { ...behaviorRow, id: apiRow.id, source: "docs/example.md#withdrawn" },
  ]).join("\n");
  assert.match(errors, /duplicate id/u);
  assert.match(errors, /duplicate OpenAPI operation/u);
  assert.match(errors, /existing documentation heading.*same PR/u);
});

test("dispositions require the fields needed to support their claim", () => {
  const rejected = check([
    apiRow,
    { ...behaviorRow, status: "embedded", decision: "D99" },
    {
      ...behaviorRow,
      id: "behavior-other",
      status: "started",
      increment: "A9",
    },
  ]).join("\n");
  assert.match(rejected, /reason is required/u);
  assert.match(rejected, /Owner decision id is required/u);
  assert.match(rejected, /evidence reference is required/u);
  assert.match(rejected, /invalid status/u);
  assert.match(rejected, /invalid increment/u);
  for (const decision of ["D0", "D27"])
    assert.match(
      check([apiRow, { ...behaviorRow, decision }]).join("\n"),
      /Owner decision id is required/u,
    );

  assert.deepEqual(
    check([
      apiRow,
      {
        ...behaviorRow,
        source: "#1",
        status: "embedded",
        reason: "Editor handoff",
        decision: "D7",
        evidence: "#2",
      },
      {
        ...behaviorRow,
        id: "behavior-other",
        status: "not-applicable",
        reason: "Backend probe",
        decision: "D24",
      },
      {
        ...behaviorRow,
        id: "behavior-same-origin-media",
        decision: "D25",
      },
      {
        ...behaviorRow,
        id: "behavior-policy-documents",
        status: "not-applicable",
        reason: "Policy pages remain Web documents",
        decision: "D26",
      },
    ]),
    [],
  );
});

test("summary reports counts by status and increment", () => {
  assert.deepEqual(
    summarizeParity([apiRow, { ...behaviorRow, increment: "A2" }]),
    {
      total: 2,
      api: 1,
      behavior: 1,
      byStatus: { pending: 2, native: 0, embedded: 0, "not-applicable": 0 },
      byIncrement: {
        A1: { pending: 1, native: 0, embedded: 0, "not-applicable": 0 },
        A2: { pending: 1, native: 0, embedded: 0, "not-applicable": 0 },
      },
    },
  );
});
