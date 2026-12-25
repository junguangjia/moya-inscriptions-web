import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath, URL } from "node:url";
import test from "node:test";
import { classifyTask } from "./ci-task-scope.mjs";

const root = fileURLToPath(new URL("./intake/", import.meta.url));

test("the intake workbench's own tests pass on the synthetic batch", () => {
  const result = spawnSync(
    "python3",
    ["-I", "-B", path.join(root, "tests", "run_all.py")],
    { encoding: "utf8", timeout: 100_000, maxBuffer: 16 * 1024 * 1024 },
  );
  assert.equal(result.error, undefined);
  assert.equal(result.status, 0, result.stdout + result.stderr);
  assert.match(result.stderr, /Ran \d+ tests/);
});

test("the intake workbench routes through the script tests without product jobs", () => {
  const files = readdirSync(root, { recursive: true })
    .map((name) => `scripts/intake/${name.split(path.sep).join("/")}`)
    .filter((name) => /\.[a-z]+$/u.test(name) && !name.includes("__pycache__"));
  assert.ok(files.includes("scripts/intake/intake.py"));
  const result = classifyTask(
    [...files, "scripts/intake-workbench.test.mjs"],
    "local",
  );
  assert.equal(result.lightweight, true);
  assert.equal(result.web, false);
  assert.equal(result.cms, false);
  for (const file of [
    "scripts/intake/upload.sh",
    "scripts/intake/vendor/lib.py",
    "scripts/intake/ui/photo.jpg",
    "scripts/intake/batches/manifest.json",
  ])
    assert.throws(
      () => classifyTask([file], "local"),
      /Unmapped changed paths/,
    );
});

test("the workbench is one tool: only the upload command calls out, and no second page", () => {
  const python = readdirSync(root).filter((name) => name.endsWith(".py"));
  // The workbench's only network code is the loopback server. The upload command
  // (amendment 2026-12-02, section 2 item 5) is the one module that calls out.
  const outbound =
    /^\s*(?:import|from)\s+(?:urllib\.request|requests|http\.client|socket|ftplib|smtplib|ssl)\b/mu;
  const callers = python.filter((name) =>
    outbound.test(readFileSync(path.join(root, name), "utf8")),
  );
  assert.deepEqual(callers, ["upload.py"]);
  const server = readFileSync(path.join(root, "workbench.py"), "utf8");
  assert.match(server, /LoopbackServer\(\('127\.0\.0\.1', port\)/u);
  assert.deepEqual(readdirSync(path.join(root, "ui")).sort(), [
    "app.js",
    "grouping.css",
    "grouping.js",
    "index.html",
    "style.css",
  ]);
});
