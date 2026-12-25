import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { URL } from "node:url";
import { assertTaskGate } from "./ci-task-gate.mjs";
import { classifyTask } from "./ci-task-scope.mjs";
import { planFeedbackCommands, taskChecks } from "./verify-task.mjs";
import {
  ANDROID_GENERATORS,
  ANDROID_JVM_MODULES,
  ANDROID_MODULES,
  androidOptions,
  phaseCommands,
  verifyAndroid,
} from "./verify-android.mjs";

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

test("published contract changes select hosted Android CI but not local Android checks", () => {
  const openApi = "services/public-api/openapi/openapi.json";
  const contract = classifyTask([openApi]);
  assert.deepEqual(
    [contract.android, contract.androidHosted, contract.contracts],
    [false, true, true],
  );
  assert.ok(
    !taskChecks(contract, output).some(({ name }) => name === "android"),
  );
  assert.deepEqual(
    [native, docs, parity, "packages/contracts/src/catalog.ts"].map((file) => {
      const plan = classifyTask([file]);
      return [plan.android, plan.androidHosted];
    }),
    [
      [true, true],
      [false, false],
      [false, false],
      [false, false],
    ],
  );

  const needs = (plan, android) => ({
    classify_e2e: { result: "success" },
    lightweight: { result: "success" },
    browser_gate: { result: "success" },
    ...Object.fromEntries(
      ["lint", "typecheck", "test", "build", "cms", "apple"].map((job) => [
        job,
        {
          result: plan[
            job === "lint" ||
            job === "typecheck" ||
            job === "test" ||
            job === "build"
              ? "web"
              : job
          ]
            ? "success"
            : "skipped",
        },
      ]),
    ),
    contracts: { result: plan.contracts ? "success" : "skipped" },
    android: { result: android },
  });
  assert.match(
    assertTaskGate(contract, needs(contract, "success")),
    /android: executed successfully/u,
  );
  assert.throws(
    () => assertTaskGate(contract, needs(contract, "skipped")),
    /android: expected success/u,
  );
  const lightweight = classifyTask([docs]);
  assert.match(
    assertTaskGate(lightweight, needs(lightweight, "skipped")),
    /android: N\/A/u,
  );

  const workflow = readFileSync(
    new URL("../.github/workflows/ci.yml", import.meta.url),
    "utf8",
  );
  assert.match(
    workflow,
    /android_hosted: \$\{\{ steps\.classify\.outputs\.android_hosted \}\}/u,
  );
  assert.match(
    workflow,
    /\n {2}android:\n {4}needs: classify_e2e\n(?: {4}#.*\n)* {4}if: needs\.classify_e2e\.outputs\.android_hosted == 'true'\n/u,
  );
});

test("validation covers every Gradle module and generator in the project", () => {
  const read = (path) =>
    readFileSync(new URL("../" + path, import.meta.url), "utf8");
  const included = [
    ...read("apps/android/ArtVenn/settings.gradle.kts").matchAll(
      /"(:[a-z-]+)"/gu,
    ),
  ].map(([, name]) => name.slice(1));
  assert.deepEqual(
    included.filter((name) => name.startsWith("core-")).sort(),
    [...ANDROID_JVM_MODULES].sort(),
  );
  const generators = ANDROID_GENERATORS.map(
    (name) => `scripts/android-${name}.mjs`,
  );
  for (const script of generators) assert.match(read(script), /--check/u);
  const phases = phaseCommands("full", "/repo", {
    project: "/repo/apps/android/ArtVenn",
    wrapper: "/repo/apps/android/ArtVenn/gradlew",
    sdk: "/sdk",
  });
  const tasks = phases.flatMap(([, command]) => command);
  for (const name of ANDROID_JVM_MODULES) {
    assert.ok(tasks.includes(`:${name}:test`));
    assert.ok(tasks.includes(`:${name}:verifyJvmRuntime`));
  }
  const benchmarks = ["macrobenchmark", "baselineprofile"];
  assert.deepEqual(
    included
      .filter((name) => !name.startsWith("core-") && !benchmarks.includes(name))
      .sort(),
    [...ANDROID_MODULES].sort(),
  );
  for (const name of ANDROID_MODULES) {
    assert.ok(tasks.includes(`:${name}:testDebugUnitTest`));
    assert.ok(tasks.includes(`:${name}:lintDebug`));
  }
  assert.deepEqual(
    phases
      .slice(0, ANDROID_GENERATORS.length)
      .map(([name, command]) => [name, command.at(-1)]),
    ANDROID_GENERATORS.map((name) => [name, "--check"]),
  );
});

test("preparation warms build prerequisites and full runs all checks in one Gradle invocation", () => {
  const tools = {
    project: "/repo/apps/android/ArtVenn",
    wrapper: "/repo/apps/android/ArtVenn/gradlew",
    sdk: "/sdk",
  };
  const preparation = phaseCommands("prepare", "/repo", tools);
  assert.equal(preparation.length, 1);
  assert.deepEqual(preparation[0][1].slice(-5), [
    ":prepareAndroidValidationDependencies",
    ":app:processDebugResources",
    ":app:minifyReleaseWithR8",
    ":app:compileDebugKotlin",
    ":app:compileBenchmarkReleaseKotlin",
  ]);
  assert.ok(!preparation[0][1].includes("--offline"));
  assert.ok(
    preparation[0][1].includes(
      "-Dorg.gradle.internal.repository.initial.backoff=5000",
    ),
  );

  const gradle = phaseCommands("full", "/repo", tools).filter(([, command]) =>
    command.includes(tools.wrapper),
  );
  assert.equal(gradle.length, 1);
  assert.ok(gradle[0][1].includes("--offline"));
  assert.ok(!gradle[0][1].includes("--rerun-tasks"));
  assert.ok(gradle[0][1].includes("--max-workers=2"));
  assert.ok(
    gradle[0][1].indexOf(":app:testDebugUnitTest") <
      gradle[0][1].indexOf(":app:assembleDebug"),
  );
  for (const task of [
    ...ANDROID_MODULES.flatMap((name) => [
      `:${name}:testDebugUnitTest`,
      `:${name}:lintDebug`,
    ]),
    ...ANDROID_JVM_MODULES.flatMap((name) => [
      `:${name}:test`,
      `:${name}:verifyJvmRuntime`,
    ]),
  ])
    assert.equal(gradle[0][1][gradle[0][1].indexOf(task) + 1], "--rerun");
  for (const task of [
    ":app:assembleDebug",
    ":app:assembleBenchmarkRelease",
    ":macrobenchmark:assembleBenchmarkRelease",
    ":baselineprofile:assembleNonMinifiedRelease",
  ])
    assert.ok(gradle[0][1].includes(task));
});

test("Android full overlaps independent work only with enough CPU and memory", () => {
  const tools = { project: "/project", wrapper: "/wrapper", sdk: "/sdk" };
  const gib = 1024 ** 3;
  const command = (mode, processors, memoryBytes) =>
    phaseCommands(mode, "/repo", { ...tools, processors, memoryBytes }).at(
      -1,
    )[1];
  const small = command("full", 4, 12 * gib - 1);
  assert.deepEqual(command("full", 3, 16 * gib), small);
  assert.ok(small.includes("--max-workers=2"));
  assert.ok(!small.includes("--parallel"));
  assert.ok(
    small.includes(
      "-Dorg.gradle.jvmargs=-Xmx4g -XX:ReservedCodeCacheSize=768m -Dfile.encoding=UTF-8",
    ),
  );

  const full = command("full", 4, 12 * gib);
  const prep = command("prepare", 4, 12 * gib);
  assert.ok(full.includes("--parallel") && full.includes("--max-workers=3"));
  assert.ok(prep.includes("--max-workers=2") && !prep.includes("--parallel"));
  for (const args of [prep, full]) {
    assert.ok(args.includes("--no-daemon"));
    assert.ok(
      args.includes(
        "-Dorg.gradle.jvmargs=-Xmx6g -XX:+UseParallelGC -XX:ReservedCodeCacheSize=768m -Dfile.encoding=UTF-8",
      ),
    );
  }
  assert.ok(full.includes("--offline"));
  assert.ok(!full.some((arg) => arg.includes("repository.initial.backoff")));
  const requested = (args) =>
    args.filter((arg) => arg.startsWith(":") || arg === "--rerun");
  assert.deepEqual(requested(full), requested(small));
  assert.deepEqual(requested(prep), requested(command("prepare", 2, 8 * gib)));
  assert.deepEqual(
    command("feedback", 4, 16 * gib),
    command("feedback", 2, 8 * gib),
  );
});
