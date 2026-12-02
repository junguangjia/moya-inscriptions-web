import assert from "node:assert/strict";
import { test } from "node:test";
import { classifyTask } from "./ci-task-scope.mjs";
import { planFeedbackCommands, taskChecks } from "./verify-task.mjs";
import { androidOptions, verifyAndroid } from "./verify-android.mjs";

const output = "/private/output";
const native = "apps/android/ArtVenn/app/build.gradle.kts";
const docs = "apps/android/README.md";
const parity = "apps/android/parity/parity.json";

test("Android routing isolates platform paths and keeps lightweight and mixed cases", () => {
  const task = classifyTask([native]);
  assert.deepEqual(
    [
      task.android,
      task.apple,
      task.harmony,
      task.web,
      task.cms,
      task.contracts,
    ],
    [true, false, false, false, false, false],
  );
  assert.equal(classifyTask([docs, parity]).android, false);
  assert.equal(classifyTask([native, "apps/apple/App.swift"]).apple, true);
  assert.throws(
    () => classifyTask([native, "unknown/file"]),
    /Unmapped changed paths/u,
  );
  assert.deepEqual(
    taskChecks(task, output).map(({ name, totalMs }) => [name, totalMs]),
    [
      ["script-tests", 120_000],
      ["android", 600_000],
    ],
  );
  const feedback = planFeedbackCommands({ feedbackPaths: [native] }, output);
  assert.deepEqual(feedback.commands[0].slice(1, 4), [
    "scripts/verify-android.mjs",
    "--profile",
    "feedback",
  ]);
  assert.ok(planFeedbackCommands({ feedbackPaths: [docs] }, output).unresolved);
  const matrix = planFeedbackCommands({ feedbackPaths: [parity] }, output, {
    exists: () => true,
  });
  assert.deepEqual(matrix.commands[0].slice(1), ["scripts/android-parity.mjs"]);
});

test("bootstrap and toolchain failures are never a green no-op", async () => {
  const evidence = new Map();
  const options = androidOptions(["--output", output]);
  for (const reason of [
    "ANDROID_PROJECT_ABSENT_OR_INCOMPLETE",
    "ANDROID_TOOLCHAIN_INCOMPLETE",
  ]) {
    const result = await verifyAndroid(options, {
      inspect: () => ({ reason }),
      run: () => assert.fail("must not spawn"),
      publish: (dir, name, data) => evidence.set(name, data),
    });
    assert.equal(result.result, "FAIL");
    assert.equal(evidence.get("diagnostic").reason, reason);
  }
});

test("one parent deadline applies to all phases and preparation is separate", async () => {
  const fakePhases = () => [
    ["one", ["first"]],
    ["two", ["second"]],
  ];
  const allocations = [];
  let clock = 0;
  const fakes = {
    inspect: () => ({}),
    phases: fakePhases,
    now: () => clock,
    publish: () => {},
    run: async (commands, { budgetMs }) => {
      allocations.push(budgetMs);
      clock += 2_000;
      return { code: 0, durationMs: 2_000 };
    },
  };
  const options = androidOptions([
    "--profile",
    "feedback",
    "--remaining-ms",
    "30000",
    "--output",
    output,
  ]);
  const tested = await verifyAndroid(options, fakes);
  assert.equal(tested.result, "PASS");
  assert.match(tested.label, /FEEDBACK ONLY/u);
  assert.deepEqual(allocations, [29_000, 27_000]);
  const prepared = await verifyAndroid(
    androidOptions(["--prepare", "--output", output]),
    fakes,
  );
  assert.equal(prepared.result, "PREPARED");
  assert.throws(
    () =>
      androidOptions(["--prepare", "--remaining-ms", "30", "--output", output]),
    /INVALID_ANDROID_ARGUMENTS/u,
  );
});
