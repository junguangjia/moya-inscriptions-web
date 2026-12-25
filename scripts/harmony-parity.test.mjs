import assert from "node:assert/strict";
import { test } from "node:test";
import {
  checkHarmonyParity,
  loadHarmonyParity,
  summarizeHarmonyParity,
} from "./harmony-parity.mjs";

const apiRow = {
  id: "getItem",
  kind: "api",
  source: "GET /v1/item",
  summary: "Read an item",
  status: "pending",
  increment: "H1",
};
const behaviorRow = {
  id: "behavior-item",
  kind: "behavior",
  source: "docs/example.md#item",
  summary: "Open an item",
  status: "pending",
  increment: "H1",
};
const doc = {
  paths: {
    "/v1/item": {
      get: { operationId: "getItem", summary: "Read an item" },
    },
  },
};
const readSource = (file) =>
  file === "docs/example.md" ? new Set(["item"]) : null;
const check = (rows, openApi = doc) =>
  checkHarmonyParity(rows, openApi, readSource);

test("the tracked HarmonyOS matrix covers all 157 published operations and cites valid headings", () => {
  const { rows, errors } = loadHarmonyParity();
  assert.deepEqual(errors, []);
  const summary = summarizeHarmonyParity(rows);
  assert.equal(summary.api, 157);
  assert.ok(summary.behavior >= 120);
});

test("reports missing operations, duplicates, and invalid HarmonyOS decisions or increments", () => {
  assert.deepEqual(check([apiRow, behaviorRow]), []);

  const withPost = {
    paths: {
      "/v1/item": {
        ...doc.paths["/v1/item"],
        post: { operationId: "createItem" },
      },
    },
  };
  const missing = check([apiRow], withPost)[0];
  assert.match(missing, /Missing OpenAPI operation POST \/v1\/item/u);

  const bad = check([
    apiRow,
    { ...behaviorRow, status: "embedded", decision: "HD99", increment: "H9" },
  ]).join("\n");
  assert.match(bad, /invalid increment/u);
  assert.match(bad, /reason is required/u);
  assert.match(bad, /Owner decision id \(HD1-HD12\)/u);
  assert.match(bad, /evidence reference is required/u);

  assert.deepEqual(
    check([
      apiRow,
      {
        ...behaviorRow,
        source: "#531",
        status: "embedded",
        decision: "HD7",
        reason: "Isolated Agent OAuth consent ArkWeb",
        evidence: "#531",
        increment: "H6",
      },
    ]),
    [],
  );
});
