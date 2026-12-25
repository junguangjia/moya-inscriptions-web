import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import test from "node:test";
import { download, project } from "./prepare-timeline.mjs";

const properties = "artvenn.releaseBackendOrigin=https://example.invalid\n";
const entry = {
  id: "a",
  title: "甲",
  fullTitle: "甲一",
  startYear: -12,
  endYear: 3,
  chapter: "西汉",
  precision: "period",
  dateLabel: null,
  disputed: false,
  onAxis: true,
  groupId: null,
  groupTitle: null,
  holder: null,
  polity: null,
  province: null,
  catalogId: "catalog-a",
  media: null,
};
const json = (value) => Response.json(value);

test("anonymous GET keeps order, labels and orientation only", async () => {
  const media = {
    kind: "image",
    width: 10,
    height: 15,
    src: "https://example.invalid/image",
  };
  const { bytes, metadata } = await download(
    properties,
    async (url, options) => {
      assert.equal(url.href, "https://example.invalid/v1/community/timeline");
      assert.equal(options.credentials, "omit");
      assert.equal(options.redirect, "error");
      assert.deepEqual(options.headers, { Accept: "application/json" });
      return json({
        counts: { a: 1 },
        entries: [
          { ...entry, media, extra: "exclude" },
          { ...entry, id: "b", onAxis: false },
        ],
      });
    },
  );
  assert.equal(
    metadata.sha256,
    createHash("sha256").update(bytes).digest("hex"),
  );
  assert.equal(metadata.rows, 2);
  assert.equal(metadata.bytes, bytes.length);
  const data = JSON.parse(bytes);
  assert.ok(data.savedAt > 0);
  assert.deepEqual(data, {
    savedAt: data.savedAt,
    timeline: {
      entries: [
        { ...entry, catalogId: null },
        { ...entry, id: "b", catalogId: null, onAxis: false },
      ],
    },
    portraits: { a: true },
  });
});

test("invalid or ambiguous configuration cannot reach the network", async () => {
  let calls = 0;
  for (const invalid of [
    "",
    properties.repeat(2),
    properties.replace("https:", "http:"),
    properties.replace("invalid", "invalid/path"),
  ]) {
    await assert.rejects(
      download(invalid, () => {
        calls++;
      }),
    );
  }
  assert.equal(calls, 0);
});

test("incomplete and invalid inputs produce no asset", async () => {
  for (const response of [
    new Response(null, { status: 403 }),
    new Response("html"),
    json({ entries: [] }),
    json({ padding: "x".repeat(4_000_001) }),
  ]) {
    await assert.rejects(download(properties, async () => response));
  }
  for (const invalid of [
    { title: "https://example.invalid" },
    { startYear: 0 },
    { endYear: -20 },
    { groupId: "a" },
    { id: "../seed" },
    { holder: undefined },
    { media: { kind: "image", width: 0, height: 20 } },
  ])
    assert.throws(() => project([{ ...entry, ...invalid }], 1));
  assert.throws(() => project([entry, entry], 1));
});

test("large directories remain available offline", () => {
  assert.ok(
    project(
      Array.from({ length: 5001 }, (_, i) => ({ ...entry, id: String(i) })),
      1,
    ).length > 1024 * 1024,
  );
});
