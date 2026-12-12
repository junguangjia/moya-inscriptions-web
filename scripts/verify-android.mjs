#!/usr/bin/env node
import console from "node:console";
import { createHash } from "node:crypto";
import { existsSync, readFileSync, renameSync, writeFileSync } from "node:fs";
import { availableParallelism, homedir, totalmem } from "node:os";
import { join } from "node:path";
import { performance } from "node:perf_hooks";
import process from "node:process";
import { pathToFileURL } from "node:url";
import { FEEDBACK_LABEL, freshOutput } from "./verify-task.mjs";
import { runWithinBudget, STARTUP_MARGIN_MS } from "./verify.mjs";
import {
  effectiveCeiling,
  takeProfileOptions,
  VALIDATION_PROFILES,
} from "./validation-profiles.mjs";

const profiles = {
  full: VALIDATION_PROFILES.androidFull,
  feedback: VALIDATION_PROFILES.androidFeedback,
};
// Preparation has independent containment and provides no acceptance.
const preparation = { name: "android-preparation", totalMs: 600_000 };

export function androidOptions(argv) {
  const { profile, remainingMs, rest } = takeProfileOptions(argv, profiles);
  const prepare = rest.includes("--prepare");
  const outputArgs = rest.filter((arg) => arg !== "--prepare");
  if (
    outputArgs.length !== 2 ||
    outputArgs[0] !== "--output" ||
    outputArgs[1].startsWith("--") ||
    rest.length !== 2 + Number(prepare) ||
    (prepare && (profile || remainingMs !== null))
  )
    throw new Error("INVALID_ANDROID_ARGUMENTS");
  return {
    mode: prepare ? "prepare" : (profile ?? "full"),
    remainingMs,
    output: outputArgs[1],
  };
}

function property(file, name) {
  if (!existsSync(file)) return null;
  const line = readFileSync(file, "utf8")
    .split(/\r?\n/u)
    .find((item) => item.startsWith(name + "="));
  return line?.slice(name.length + 1).replace(/^"|"$/gu, "") ?? null;
}

function inspectAndroid(root, mode, env = process.env) {
  const project = join(root, "apps/android/ArtVenn");
  const wrapper = join(project, "gradlew");
  const wrapperConfig = join(
    project,
    "gradle/wrapper/gradle-wrapper.properties",
  );
  if (
    ![
      wrapper,
      wrapperConfig,
      join(project, "settings.gradle.kts"),
      join(project, "gradle/wrapper/gradle-wrapper.jar"),
    ].every(existsSync)
  )
    return { reason: "ANDROID_PROJECT_ABSENT_OR_INCOMPLETE" };
  const url = property(wrapperConfig, "distributionUrl")?.replace("\\:", ":");
  const distribution =
    /^https:\/\/services\.gradle\.org\/distributions\/gradle-([\d.]+)-bin\.zip$/u.exec(
      url,
    );
  const checksum = property(wrapperConfig, "distributionSha256Sum");
  if (!distribution || !/^[a-f0-9]{64}$/u.test(checksum))
    return { reason: "ANDROID_WRAPPER_NOT_PINNED" };
  const [, gradle] = distribution;
  const javaHome = env.JAVA_HOME || "";
  const java = javaHome
    ? property(join(javaHome, "release"), "JAVA_VERSION")
    : null;
  const sdk =
    env.ANDROID_HOME ||
    env.ANDROID_SDK_ROOT ||
    join(homedir(), "Library/Android/sdk");
  const sdkPlatform = join(sdk, "platforms/android-37.2");
  const buildTools = join(sdk, "build-tools/37.0.0");
  const platformTools = join(sdk, "platform-tools");
  const toolVersions = {
    node: process.version,
    gradle,
    java,
    sdk: property(
      join(sdkPlatform, "source.properties"),
      "AndroidVersion.ApiLevel",
    ),
    buildTools: property(join(buildTools, "source.properties"), "Pkg.Revision"),
    platformTools: property(
      join(platformTools, "source.properties"),
      "Pkg.Revision",
    ),
    commandLineTools: property(
      join(sdk, "cmdline-tools/latest/source.properties"),
      "Pkg.Revision",
    ),
  };
  const missing = [];
  if (
    !java ||
    Number(java.split(".")[0]) < 17 ||
    !existsSync(join(javaHome, "bin/javac"))
  )
    missing.push("JDK");
  if (!existsSync(join(sdkPlatform, "android.jar")))
    missing.push("SDK_PLATFORM");
  if (!existsSync(join(buildTools, "aapt2"))) missing.push("BUILD_TOOLS");
  if (!existsSync(join(platformTools, "adb"))) missing.push("PLATFORM_TOOLS");
  if (missing.length)
    return { reason: "ANDROID_TOOLCHAIN_INCOMPLETE", toolVersions, missing };

  // The Gradle wrapper uses a URL-derived directory for the checksum-verified
  // installation. Require its marker so a timed --offline run cannot download it.
  const archiveKey = BigInt(
    "0x" + createHash("md5").update(url).digest("hex"),
  ).toString(36);
  const gradleHome = env.GRADLE_USER_HOME || join(homedir(), ".gradle");
  const cached = join(
    gradleHome,
    "wrapper/dists",
    "gradle-" + gradle + "-bin",
    archiveKey,
  );
  if (
    mode !== "prepare" &&
    (!existsSync(join(cached, "gradle-" + gradle + "-bin.zip.ok")) ||
      !existsSync(join(cached, "gradle-" + gradle, "bin/gradle")))
  )
    return { reason: "ANDROID_PREPARATION_REQUIRED", toolVersions };

  return {
    project,
    wrapper,
    sdk,
    toolVersions,
    processors: availableParallelism(),
    memoryBytes: Math.min(totalmem(), process.constrainedMemory() || Infinity),
  };
}

// Plain Kotlin/JVM core modules: each runs its JVM tests and the runtime
// boundary guard. Android modules list their JVM unit-test task explicitly.
export const ANDROID_JVM_MODULES = [
  "core-model",
  "core-network",
  "core-reading",
];
// Android modules (application and libraries): JVM unit tests and lint, debug variant.
export const ANDROID_MODULES = ["app", "design-system"];
// Dependency-free generators under scripts/android-<name>.mjs with --check.
export const ANDROID_GENERATORS = ["tokens", "parity", "assets", "qa-fixtures"];

export function phaseCommands(
  mode,
  root,
  { project, wrapper, sdk, processors, memoryBytes },
) {
  const gradle = [
    "env",
    `ANDROID_HOME=${sdk}`,
    `ANDROID_SDK_ROOT=${sdk}`,
    wrapper,
    "--project-dir",
    project,
    "--no-daemon",
    "--no-scan",
    "--console=plain",
    "-Pandroid.builder.sdkDownload=false",
    ...(mode === "prepare" ? [] : ["--offline"]),
  ];
  // Kotlin and R8 share the Gradle heap. Keep preparation at two workers
  // and reserve at least half the larger runner for test JVMs and native tools.
  const roomy = processors >= 4 && memoryBytes >= 12 * 1024 ** 3;
  const parallelFull = roomy && mode === "full";
  // The in-process compiler, D8 and lint can fill both method heaps in the
  // default 240 MiB code cache and stop JIT compilation midway through DEX.
  const jvmArgs = [
    ...(roomy ? ["-Xmx6g", "-XX:+UseParallelGC"] : ["-Xmx4g"]),
    "-XX:ReservedCodeCacheSize=768m",
    "-Dfile.encoding=UTF-8",
  ];
  const workerLimits = [
    ...(parallelFull ? ["--parallel", "--max-workers=3"] : ["--max-workers=2"]),
    `-Dorg.gradle.jvmargs=${jvmArgs.join(" ")}`,
  ];
  const checks = [];
  if (mode !== "prepare") {
    for (const name of ANDROID_GENERATORS) {
      const script = join(root, `scripts/android-${name}.mjs`);
      checks.push([name, [process.execPath, script, "--check"]]);
    }
  }
  const assemble = ":app:assembleDebug";
  const unit = [
    ...ANDROID_MODULES.map((name) => `:${name}:testDebugUnitTest`),
    ...ANDROID_JVM_MODULES.map((name) => `:${name}:test`),
  ];
  const lint = ANDROID_MODULES.map((name) => `:${name}:lintDebug`);
  const guard = ANDROID_JVM_MODULES.map((name) => `:${name}:verifyJvmRuntime`);
  const performanceTasks = [
    ":app:assembleBenchmarkRelease",
    ":macrobenchmark:assembleBenchmarkRelease",
    ":baselineprofile:assembleNonMinifiedRelease",
  ];
  if (mode === "prepare")
    checks.push([
      "gradle-preparation",
      [
        ...gradle,
        ...workerLimits,
        // Gradle 9.9.3 retries HTTP 429. Space out those attempts without
        // increasing their count or renewing the preparation deadline.
        "-Dorg.gradle.internal.repository.initial.backoff=5000",
        ":prepareAndroidValidationDependencies",
        // AGP resolves the AAPT2 binary through the Android resource task.
        ":app:processDebugResources",
        // App JVM tests inspect the optimized release APK. Warm its R8
        // prerequisite without running the tests or lint in preparation.
        ":app:minifyReleaseWithR8",
        // Compile inputs for the debug and performance APKs in the same checkout.
        // Full still assembles the APKs and runs its validation tasks.
        ":app:compileDebugKotlin",
        ":app:compileBenchmarkReleaseKotlin",
      ],
    ]);
  else if (mode === "feedback")
    checks.push(["debug-assemble", [...gradle, "--rerun-tasks", assemble]]);
  else
    checks.push([
      "gradle-validation",
      [
        ...gradle,
        ...workerLimits,
        // Start the long app test suite before the independent debug DEX
        // work so the two can overlap during the same offline invocation.
        ...unit.flatMap((task) => [task, "--rerun"]),
        assemble,
        ...[...lint, ...guard].flatMap((task) => [task, "--rerun"]),
        ...performanceTasks,
      ],
    ]);
  return checks;
}

function writeEvidence(output, name, evidence) {
  const path = join(output, name + ".json");
  writeFileSync(path + ".tmp", JSON.stringify(evidence, null, 2) + "\n", {
    mode: 0o600,
  });
  renameSync(path + ".tmp", path);
}

export async function verifyAndroid(
  options,
  {
    root = process.cwd(),
    inspect = inspectAndroid,
    phases = phaseCommands,
    run = runWithinBudget,
    now = () => performance.now(),
    publish = writeEvidence,
  } = {},
) {
  const { mode, output, remainingMs } = options;
  const started = now();
  const budget = effectiveCeiling(
    mode === "prepare" ? preparation : profiles[mode],
    remainingMs,
  );
  const deadline = started + budget.ceilingMs - STARTUP_MARGIN_MS;
  const summary = {
    platform: "android",
    mode,
    ...(/^[a-f0-9]{40}$/u.test(process.env.ANDROID_SOURCE_SHA ?? "")
      ? { sourceSha: process.env.ANDROID_SOURCE_SHA }
      : {}),
    budget,
    result: "RUNNING",
    code: 1,
    startedAt: new Date().toISOString(),
    ...(mode === "feedback" ? { label: FEEDBACK_LABEL } : {}),
    phases: [],
    device: { instrumented: "NOT_TESTED", benchmarks: "NOT_TESTED" },
  };
  const checkpoint = () => publish(output, "phase-checkpoint", summary);
  let activePhase = "toolchain";
  try {
    checkpoint();
    const toolchain = inspect(root, mode);
    summary.toolVersions = toolchain.toolVersions;
    summary.missing = toolchain.missing;
    summary.reason = toolchain.reason;
    if (!summary.reason) {
      const commands = phases(mode, root, toolchain);
      if (!commands.length) throw new Error("NO_ANDROID_PHASES");
      for (const [name, command] of commands) {
        activePhase = name;
        const phase = { name, result: "RUNNING" };
        summary.phases.push(phase);
        checkpoint();
        const execution = await run([command], {
          budgetMs: Math.floor(deadline - now()),
        });
        phase.durationMs = Math.round(execution.durationMs);
        phase.result = execution.code === 0 ? "PASS" : "FAIL";
        if (execution.code !== 0) {
          summary.code = execution.code;
          summary.reason =
            execution.code === 124
              ? "ANDROID_TIME_BUDGET_EXCEEDED"
              : "ANDROID_PHASE_FAILED";
          break;
        }
      }
    }
  } catch {
    summary.reason = "ANDROID_VALIDATION_ERROR";
  }
  summary.elapsedMs = Math.round(now() - started);
  if (summary.elapsedMs >= budget.ceilingMs) {
    summary.code = 124;
    summary.reason = "ANDROID_TIME_BUDGET_EXCEEDED";
  }
  if (summary.reason) {
    summary.result = summary.code === 124 ? "TIME_BUDGET_EXCEEDED" : "FAIL";
    publish(output, "diagnostic", {
      reason: summary.reason,
      phase: activePhase,
      missing: summary.missing,
    });
  } else {
    summary.code = 0;
    summary.reason = mode === "prepare" ? "DEPENDENCIES_PREPARED" : "VALIDATED";
    summary.result = mode === "prepare" ? "PREPARED" : "PASS";
  }
  checkpoint();
  publish(output, "summary", summary);
  return summary;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  try {
    const options = androidOptions(process.argv.slice(2));
    options.output = freshOutput(options.output);
    const summary = await verifyAndroid(options);
    console.log(`${summary.result} ${summary.reason}`);
    process.exitCode = summary.code;
  } catch (error) {
    console.error(`Android verification failed: ${error.message}`);
    process.exitCode = 1;
  }
}
