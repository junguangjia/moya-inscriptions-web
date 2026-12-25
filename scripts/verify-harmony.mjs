#!/usr/bin/env node
import { spawn } from "node:child_process";
import console from "node:console";
import { existsSync, readFileSync, renameSync, writeFileSync } from "node:fs";
import { dirname, join, delimiter } from "node:path";
import { performance } from "node:perf_hooks";
import process from "node:process";
import { setTimeout, clearTimeout } from "node:timers";
import { pathToFileURL } from "node:url";
import { FEEDBACK_LABEL, freshOutput } from "./verify-task.mjs";
import { GRACE_MS, STARTUP_MARGIN_MS } from "./verify.mjs";
import {
  effectiveCeiling,
  takeProfileOptions,
} from "./validation-profiles.mjs";

// Frozen local HarmonyOS validation profiles under HD12
// (docs/governance/amendments/2026-12-25-harmony-native-client.md).
export const HARMONY_PROFILES = Object.freeze({
  full: Object.freeze({ name: "harmony-full", totalMs: 600_000 }),
  feedback: Object.freeze({ name: "harmony-feedback", totalMs: 120_000 }),
});

// Dependency-free HarmonyOS generators under scripts/harmony-<name>.mjs with --check.
export const HARMONY_GENERATORS = Object.freeze(["tokens", "assets", "parity"]);

export function harmonyOptions(argv) {
  const { profile, remainingMs, rest } = takeProfileOptions(
    argv,
    HARMONY_PROFILES,
  );
  if (
    rest.length !== 2 ||
    rest[0] !== "--output" ||
    !rest[1] ||
    rest[1].startsWith("--")
  )
    throw new Error("INVALID_HARMONY_ARGUMENTS");
  return {
    mode: profile ?? "full",
    remainingMs,
    output: rest[1],
  };
}

function findOnPath(names, env = process.env) {
  const pathValue = env.PATH || env.Path || "";
  for (const dir of pathValue.split(delimiter)) {
    if (!dir) continue;
    for (const name of names) {
      const candidate = join(dir, name);
      if (existsSync(candidate)) return candidate;
    }
  }
  return null;
}

/** Parse module entries from build-profile.json5 (handles nested targets, comments, and trailing commas). */
export function readHarmonyModules(project) {
  const file = join(project, "build-profile.json5");
  if (!existsSync(file)) return [];
  const raw = readFileSync(file, "utf8");
  const withoutComments = raw
    .replace(/\/\*[\s\S]*?\*\//gu, "")
    .replace(/^\s*\/\/.*$/gmu, "");
  const normalized = withoutComments.replace(/,\s*([}\]])/gu, "$1");
  try {
    const parsed = JSON.parse(normalized);
    if (!Array.isArray(parsed?.modules)) return [];
    return parsed.modules
      .filter(
        (item) =>
          item &&
          typeof item.name === "string" &&
          typeof item.srcPath === "string",
      )
      .map((item) => ({ name: item.name, srcPath: item.srcPath }));
  } catch {
    return [];
  }
}

export function inspectHarmony(root, env = process.env) {
  const project = join(root, "apps/harmony/ArtVenn");
  const buildProfile = join(project, "build-profile.json5");
  const ohPackage = join(project, "oh-package.json5");
  if (![buildProfile, ohPackage].every(existsSync))
    return { reason: "HARMONY_PROJECT_ABSENT_OR_INCOMPLETE" };

  const modules = readHarmonyModules(project);
  if (!modules.some((m) => m.name === "entry"))
    return { reason: "HARMONY_ENTRY_MODULE_MISSING" };

  const sdkHome = env.DEVECO_SDK_HOME || "";
  const ohpmHome = env.OHPM_HOME || "";
  const javaHome = env.JAVA_HOME || "";

  const hvigorBin = findOnPath(
    process.platform === "win32" ? ["hvigorw.bat", "hvigorw"] : ["hvigorw"],
    env,
  );
  const hvigorJs = hvigorBin ? join(dirname(hvigorBin), "hvigorw.js") : null;
  const hvigorCommand =
    hvigorJs && existsSync(hvigorJs)
      ? [process.execPath, hvigorJs]
      : hvigorBin && process.platform !== "win32"
        ? [hvigorBin]
        : null;

  const ohpmBin =
    (ohpmHome &&
      existsSync(
        join(
          ohpmHome,
          "bin",
          process.platform === "win32" ? "ohpm.bat" : "ohpm",
        ),
      ) &&
      join(
        ohpmHome,
        "bin",
        process.platform === "win32" ? "ohpm.bat" : "ohpm",
      )) ||
    findOnPath(
      process.platform === "win32" ? ["ohpm.bat", "ohpm"] : ["ohpm"],
      env,
    );
  const ohpmJs = ohpmBin ? join(dirname(ohpmBin), "pm-cli.js") : null;
  const ohpmCommand =
    ohpmJs && existsSync(ohpmJs)
      ? [process.execPath, ohpmJs]
      : ohpmBin && process.platform !== "win32"
        ? [ohpmBin]
        : null;

  const missing = [];
  if (!sdkHome || !existsSync(sdkHome)) missing.push("DEVECO_SDK_HOME");
  if (!hvigorCommand) missing.push("HVIGORW");
  if (!ohpmCommand) missing.push("OHPM");

  const javaExe = javaHome
    ? join(javaHome, "bin", process.platform === "win32" ? "java.exe" : "java")
    : null;
  if (!javaExe || !existsSync(javaExe)) missing.push("JDK_21");

  const toolVersions = {
    node: process.version,
    platform: process.platform,
    sdkConfigured: Boolean(sdkHome && existsSync(sdkHome)),
    hvigorConfigured: Boolean(hvigorCommand),
    ohpmConfigured: Boolean(ohpmCommand),
    javaConfigured: Boolean(javaExe && existsSync(javaExe)),
    modules: modules.map((m) => m.name),
  };

  if (missing.length)
    return { reason: "HARMONY_TOOLCHAIN_INCOMPLETE", toolVersions, missing };

  // Find every module that has a local Hypium test suite (src/test/List.test.ets).
  const testableModules = modules
    .filter((m) =>
      existsSync(join(project, m.srcPath, "src/test/List.test.ets")),
    )
    .map((m) => m.name);

  return {
    project,
    hvigorCommand,
    ohpmCommand,
    modules: modules.map((m) => m.name),
    testableModules,
    toolVersions,
  };
}

export function harmonyPhaseCommands(mode, root, toolchain) {
  const { project, testableModules } = toolchain;
  const hvigorCmd = toolchain.hvigorCommand ?? [
    process.execPath,
    toolchain.hvigorScript,
  ];
  const ohpmCmd = toolchain.ohpmCommand ?? [
    process.execPath,
    toolchain.ohpmScript,
  ];
  const phases = [];

  for (const name of HARMONY_GENERATORS) {
    phases.push({
      name: `harmony-${name}`,
      cwd: root,
      command: [
        process.execPath,
        join(root, `scripts/harmony-${name}.mjs`),
        "--check",
      ],
    });
  }

  phases.push({
    name: "ohpm-install",
    cwd: project,
    command: [...ohpmCmd, "install", "--all"],
  });

  phases.push({
    name: "assemble-debug-hap",
    cwd: project,
    command: [
      ...hvigorCmd,
      "assembleHap",
      "--mode",
      "module",
      "-p",
      "product=default",
      "-p",
      "buildMode=debug",
      "--no-daemon",
    ],
  });

  if (mode === "full") {
    const targets = testableModules.length ? testableModules : ["entry"];
    for (const moduleName of targets) {
      phases.push({
        name: `hypium-test-${moduleName}`,
        cwd: project,
        command: [
          ...hvigorCmd,
          "test",
          "--mode",
          "module",
          "-p",
          `module=${moduleName}@default`,
          "-p",
          "product=default",
          "--no-daemon",
        ],
      });
    }
  }

  return phases;
}

export async function runBoundedPhase(
  phase,
  { budgetMs, graceMs = GRACE_MS, env = process.env } = {},
) {
  const started = performance.now();
  const safeBudgetMs = Math.max(0, Math.floor(budgetMs));
  if (safeBudgetMs <= graceMs)
    return { code: 124, durationMs: 0, timedOut: true };

  const [command, ...args] = phase.command;
  const childEnv = { ...env };
  if (childEnv.JAVA_HOME) {
    const javaBin = join(childEnv.JAVA_HOME, "bin");
    const pathKey =
      process.platform === "win32" &&
      !Object.hasOwn(childEnv, "PATH") &&
      Object.hasOwn(childEnv, "Path")
        ? "Path"
        : "PATH";
    const currentPath = childEnv[pathKey] || "";
    if (!currentPath.split(delimiter).includes(javaBin))
      childEnv[pathKey] = currentPath
        ? `${javaBin}${delimiter}${currentPath}`
        : javaBin;
  }
  return await new Promise((resolve) => {
    let settled = false;
    let timedOut = false;
    const child = spawn(command, args, {
      cwd: phase.cwd,
      env: childEnv,
      stdio: "inherit",
    });

    const finish = (code) => {
      if (settled) return;
      settled = true;
      clearTimeout(softTimer);
      clearTimeout(hardTimer);
      resolve({
        code,
        durationMs: Math.round(performance.now() - started),
        timedOut,
      });
    };

    const softTimer = setTimeout(
      () => {
        timedOut = true;
        try {
          child.kill("SIGINT");
        } catch {
          /* child may already have exited */
        }
      },
      Math.max(1, safeBudgetMs - graceMs),
    );

    const hardTimer = setTimeout(() => {
      timedOut = true;
      try {
        child.kill("SIGKILL");
      } catch {
        /* child may already have exited */
      }
      finish(124);
    }, safeBudgetMs);

    child.once("error", () => finish(1));
    child.once("close", (code) => finish(timedOut ? 124 : (code ?? 1)));
  });
}

function writeEvidence(output, name, evidence) {
  const filePath = join(output, name + ".json");
  writeFileSync(filePath + ".tmp", JSON.stringify(evidence, null, 2) + "\n", {
    mode: 0o600,
  });
  renameSync(filePath + ".tmp", filePath);
}

export async function verifyHarmony(
  options,
  {
    root = process.cwd(),
    inspect = inspectHarmony,
    phases = harmonyPhaseCommands,
    run = runBoundedPhase,
    now = () => performance.now(),
    publish = writeEvidence,
  } = {},
) {
  const { mode, output, remainingMs } = options;
  const started = now();
  const budget = effectiveCeiling(HARMONY_PROFILES[mode], remainingMs);
  const deadline = started + budget.ceilingMs - STARTUP_MARGIN_MS;
  const summary = {
    platform: "harmony",
    hostedNativeValidation: "HARMONY_NATIVE_VALIDATION_NOT_YET_CONFIGURED",
    mode,
    budget,
    result: "RUNNING",
    code: 1,
    startedAt: new Date().toISOString(),
    ...(mode === "feedback" ? { label: FEEDBACK_LABEL } : {}),
    phases: [],
    device: { emulator: "NOT_TESTED", benchmarks: "NOT_TESTED" },
  };
  const checkpoint = () => publish(output, "phase-checkpoint", summary);
  let activePhase = "toolchain";
  try {
    checkpoint();
    const toolchain = inspect(root);
    summary.toolVersions = toolchain.toolVersions;
    summary.missing = toolchain.missing;
    summary.reason = toolchain.reason;
    if (!summary.reason) {
      const planned = phases(mode, root, toolchain);
      if (!planned.length) throw new Error("NO_HARMONY_PHASES");
      for (const item of planned) {
        activePhase = item.name;
        const phase = { name: item.name, result: "RUNNING" };
        summary.phases.push(phase);
        checkpoint();
        const execution = await run(item, {
          budgetMs: Math.floor(deadline - now()),
        });
        phase.durationMs = Math.round(execution.durationMs);
        phase.result = execution.code === 0 ? "PASS" : "FAIL";
        if (execution.code !== 0) {
          summary.code = execution.code;
          summary.reason =
            execution.code === 124
              ? "HARMONY_TIME_BUDGET_EXCEEDED"
              : "HARMONY_PHASE_FAILED";
          break;
        }
      }
    }
  } catch {
    summary.reason = "HARMONY_VALIDATION_ERROR";
  }
  summary.elapsedMs = Math.round(now() - started);
  if (summary.elapsedMs >= budget.ceilingMs) {
    summary.code = 124;
    summary.reason = "HARMONY_TIME_BUDGET_EXCEEDED";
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
    summary.reason = "VALIDATED";
    summary.result = "PASS";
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
    const options = harmonyOptions(process.argv.slice(2));
    options.output = freshOutput(options.output);
    const summary = await verifyHarmony(options);
    console.log(`${summary.result} ${summary.reason}`);
    process.exitCode = summary.code;
  } catch (error) {
    console.error(`HarmonyOS verification failed: ${error.message}`);
    process.exitCode = 1;
  }
}
