import assert from "node:assert/strict";
import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import {
  HARMONY_PROFILES,
  harmonyOptions,
  harmonyPhaseCommands,
  inspectHarmony,
  readHarmonyModules,
  verifyHarmony,
} from "./verify-harmony.mjs";

test("parses HarmonyOS profiles and rejects invalid arguments", () => {
  assert.equal(HARMONY_PROFILES.full.totalMs, 600_000);
  assert.equal(HARMONY_PROFILES.feedback.totalMs, 120_000);
  assert.deepEqual(harmonyOptions(["--output", "/private/out"]), {
    mode: "full",
    remainingMs: null,
    output: "/private/out",
  });
  assert.deepEqual(
    harmonyOptions([
      "--profile",
      "feedback",
      "--remaining-ms",
      "90000",
      "--output",
      "/private/out",
    ]),
    {
      mode: "feedback",
      remainingMs: 90_000,
      output: "/private/out",
    },
  );
  for (const argv of [
    [],
    ["--profile", "unknown", "--output", "/private/out"],
    ["--output"],
    ["--output", "/private/out", "--extra"],
  ])
    assert.throws(() => harmonyOptions(argv));
});

test("reads modules from build-profile.json5 and reports incomplete toolchains truthfully", (t) => {
  const temp = mkdtempSync(join(tmpdir(), "artvenn-harmony-verify-"));
  t.after(() => rmSync(temp, { recursive: true, force: true }));
  const project = join(temp, "apps/harmony/ArtVenn");
  mkdirSync(project, { recursive: true });
  writeFileSync(
    join(project, "build-profile.json5"),
    `{
      "modules": [
        { "name": "entry", "srcPath": "./entry", "targets": [{ "name": "default", },], },
        { "name": "core_model", "srcPath": "./common/core-model" }
      ]
    }`,
  );
  writeFileSync(join(project, "oh-package.json5"), "{}");
  assert.deepEqual(readHarmonyModules(project), [
    { name: "entry", srcPath: "./entry" },
    { name: "core_model", srcPath: "./common/core-model" },
  ]);

  const missing = inspectHarmony(temp, { PATH: "" });
  assert.equal(missing.reason, "HARMONY_TOOLCHAIN_INCOMPLETE");
  assert.ok(missing.missing.includes("DEVECO_SDK_HOME"));
  assert.ok(missing.missing.includes("HVIGORW"));
  assert.ok(missing.missing.includes("OHPM"));
  assert.ok(missing.missing.includes("JDK_21"));
});

test("plans generators, ohpm, debug assembleHap, and Hypium tests (omitting tests in feedback)", () => {
  const fakeToolchain = {
    project: "/repo/apps/harmony/ArtVenn",
    hvigorScript: "/sdk/hvigorw.js",
    ohpmScript: "/sdk/pm-cli.js",
    modules: ["entry", "design_system", "core_model"],
    testableModules: ["entry", "core_model"],
  };
  const full = harmonyPhaseCommands("full", "/repo", fakeToolchain);
  assert.deepEqual(
    full.map((p) => p.name),
    [
      "harmony-tokens",
      "harmony-assets",
      "harmony-parity",
      "ohpm-install",
      "assemble-debug-hap",
      "hypium-test-entry",
      "hypium-test-core_model",
    ],
  );
  const feedback = harmonyPhaseCommands("feedback", "/repo", fakeToolchain);
  assert.deepEqual(
    feedback.map((p) => p.name),
    [
      "harmony-tokens",
      "harmony-assets",
      "harmony-parity",
      "ohpm-install",
      "assemble-debug-hap",
    ],
  );
});

test("verifyHarmony records honest hosted status, phases, and feedback banner", async (t) => {
  const output = mkdtempSync(join(tmpdir(), "artvenn-harmony-out-"));
  t.after(() => rmSync(output, { recursive: true, force: true }));
  const published = {};
  const summary = await verifyHarmony(
    { mode: "feedback", output, remainingMs: 80_000 },
    {
      inspect: () => ({
        project: "/repo/apps/harmony/ArtVenn",
        hvigorScript: "/sdk/hvigorw.js",
        ohpmScript: "/sdk/pm-cli.js",
        modules: ["entry"],
        testableModules: ["entry"],
        toolVersions: { node: process.version },
      }),
      run: async () => ({ code: 0, durationMs: 12, timedOut: false }),
      publish: (_out, name, data) => {
        published[name] = data;
      },
    },
  );
  assert.equal(summary.result, "PASS");
  assert.equal(summary.code, 0);
  assert.equal(
    summary.hostedNativeValidation,
    "HARMONY_NATIVE_VALIDATION_NOT_YET_CONFIGURED",
  );
  assert.equal(summary.label, "FEEDBACK ONLY — NOT FULL ACCEPTANCE");
  assert.equal(summary.budget.ceilingMs, 80_000);
  assert.equal(summary.budget.ceilingSource, "parent-remaining");
  assert.equal(published.summary.result, "PASS");
});
