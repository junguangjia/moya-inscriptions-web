import assert from "node:assert/strict";
import { Buffer } from "node:buffer";
import { test } from "node:test";
import {
  checkHarmonyParity,
  generatePublicApiContractSource,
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
  info: { version: "1.0.0" },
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

test("the tracked HarmonyOS matrix covers all 164 published operations, valid headings, and fresh PublicApiContract.ets", () => {
  const { rows, errors, expectedContract } = loadHarmonyParity();
  assert.deepEqual(errors, []);
  const summary = summarizeHarmonyParity(rows);
  assert.equal(summary.api, 164);
  assert.ok(summary.behavior >= 120);
  assert.match(expectedContract, /OPENAPI_OPERATION_COUNT: number = 164/u);
  assert.match(expectedContract, /PUBLIC_API_OPERATIONS:/u);
  const answers = rows.filter((row) =>
    row.source.includes("/threads/{threadId}/answers"),
  );
  assert.deepEqual(answers.map(({ id }) => id).sort(), [
    "locateThreadAnswer",
    "readThreadAnswerReplies",
    "readThreadAnswers",
    "submitThreadAnswer",
    "submitThreadAnswerReply",
  ]);
  for (const row of answers) {
    assert.equal(row.status, "pending");
    assert.equal(row.increment, "unassigned");
  }
});

test("generatePublicApiContractSource pins exact SHA-256 and every operation descriptor", () => {
  const raw = Buffer.from(JSON.stringify(doc));
  const generated = generatePublicApiContractSource(doc, raw);
  assert.match(generated, /id: "getItem", method: 'GET', path: "\/v1\/item"/u);
  assert.match(generated, /OPENAPI_OPERATION_COUNT: number = 1/u);
  assert.match(generated, /OPENAPI_CONTRACT_SHA256: string = "[a-f0-9]{64}"/u);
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
