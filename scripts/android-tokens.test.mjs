import assert from "node:assert/strict";
import {
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";
import {
  argb,
  color,
  easing,
  generateTokens,
  loadTokenModules,
  milliseconds,
  pixels,
  runTokens,
  shadow,
} from "./android-tokens.mjs";

const source = new URL("../packages/design-tokens/src/", import.meta.url);
const generated =
  "apps/android/ArtVenn/design-system/src/main/kotlin/com/artvenn/designsystem/GeneratedAndroidTokens.kt";
const css = readFileSync(new URL("theme.css", source), "utf8");

test("the checked-in tokens match the TypeScript and CSS sources", async () => {
  await runTokens(["--check"]);
});

test("converts CSS units, colors, shadows and motion without losing precision", () => {
  assert.equal(pixels("0"), 0);
  assert.equal(pixels("2.50PX"), 2.5);
  assert.throws(() => pixels("2em"));
  assert.equal(milliseconds("140ms"), 140);
  assert.equal(milliseconds("0.14s"), 140);
  assert.equal(argb(color("#F3AaAA")), "0xFFF3AAAA");
  assert.equal(argb(color("#FAC8")), "0x88FFAACC");
  assert.equal(argb(color("RGBA(24, 25, 26, .5)")), "0x8018191A");
  assert.equal(argb(color("transparent")), "0x00000000");
  assert.deepEqual(easing("cubic-bezier(.20, 0, 0.00, 1)"), [0.2, 0, 0, 1]);
  assert.deepEqual(shadow("0   2px 12px  rgba(53, 45, 34, .08)"), [
    0,
    2,
    12,
    [53, 45, 34, 0.08],
  ]);
});

test("reports conflicts and skips unsupported values while using CSS precedence", async () => {
  const baseline = await loadTokenModules();
  const sources = {
    ...baseline,
    layout: {
      ...baseline.layout,
      spacing: { ...baseline.layout.spacing, 1: "2px", 2: "4px", 3: "8px" },
      breakpoint: { ...baseline.layout.breakpoint, navigation: "896px" },
    },
  };
  const modified = css
    .replace(/--yoyi-space-1:[^;]+;/u, "--yoyi-space-1: var(--yoyi-space-3);")
    .replace(/--yoyi-space-2:[^;]+;/u, "--yoyi-space-2: calc(1px + 3px);")
    .replace(/--yoyi-space-3:[^;]+;/u, "--yoyi-space-3: 8.00PX;")
    .replace(/min-width:\s*[^)]+/u, "min-width: 901px");
  assert.notEqual(modified, css);
  const { output, diagnostics } = generateTokens(modified, sources);
  assert.deepEqual(
    diagnostics.filter((line) => /--yoyi-space-[123]:/u.test(line)),
    [
      "Disagreement in base --yoyi-space-1: using theme.css",
      "Skipped base --yoyi-space-2: unsupported CSS value",
    ],
  );
  assert.match(output, /\n\s+1 to 8f\.dp,/u);
  assert.doesNotMatch(output, /\n\s+2 to/u);
  assert.match(output, /\n\s+3 to 8f\.dp,/u);
  assert.ok(
    diagnostics.includes(
      "Disagreement in desktop media navigation: using theme.css",
    ),
  );
  assert.match(output, /"navigation" to 901f\.dp/u);
});

test("check rejects missing or stale output without rewriting it", async (t) => {
  const directory = mkdtempSync(join(tmpdir(), "android-tokens-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const tokenPackage = join(directory, "packages/design-tokens");
  mkdirSync(tokenPackage, { recursive: true });
  symlinkSync(fileURLToPath(source), join(tokenPackage, "src"));
  const destination = join(directory, generated);
  await assert.rejects(runTokens(["--check"], directory), /tokens are stale/u);
  await runTokens([], directory);
  await runTokens(["--check"], directory);
  writeFileSync(destination, "// outdated\n");
  await assert.rejects(runTokens(["--check"], directory), /tokens are stale/u);
  assert.equal(readFileSync(destination, "utf8"), "// outdated\n");
});
