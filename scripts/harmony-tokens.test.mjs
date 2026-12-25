import assert from "node:assert/strict";
import {
  mkdtempSync,
  mkdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { test } from "node:test";
import {
  HARMONY_AESTHETIC_EXTENSIONS,
  OUTPUTS,
  generateHarmonyTokens,
  runHarmonyTokens,
  toHarmonyHex,
} from "./harmony-tokens.mjs";
import { loadTokenModules } from "./android-tokens.mjs";

test("toHarmonyHex formats opaque and translucent colors in HarmonyOS hex format", () => {
  assert.equal(toHarmonyHex([244, 240, 230, 1]), "#F4F0E6");
  assert.equal(toHarmonyHex([31, 29, 25, 0.46]), "#751F1D19");
  assert.equal(toHarmonyHex([0, 0, 0, 0]), "#00000000");
});

test("generated HarmonyOS tokens match canonical design-tokens and HD2/HD3 extensions", async () => {
  const outputs = generateHarmonyTokens(await loadTokenModules());
  const arkts = outputs[OUTPUTS.arkts];
  const light = JSON.parse(outputs[OUTPUTS.lightColors]);
  const dark = JSON.parse(outputs[OUTPUTS.darkColors]);

  assert.match(arkts, /paper: '#F4F0E6'/u);
  assert.match(arkts, /mat: '#EFEADF'/u);
  assert.match(arkts, /seal: '#B34A32'/u);
  assert.match(arkts, /sealSmallText: '#DD866B'/u);
  assert.match(arkts, /hairlineBoldStrokeEm: 0\.003/u);
  assert.match(arkts, /artworkVp: 0/u);
  assert.equal(HARMONY_AESTHETIC_EXTENSIONS.sealRedSlots.length, 9);

  const byName = (doc) =>
    Object.fromEntries(doc.color.map((item) => [item.name, item.value]));
  assert.equal(byName(light).paper_bg, "#F4F0E6");
  assert.equal(byName(light).mat_bg, "#EFEADF");
  assert.equal(byName(light).accent_seal, "#B34A32");
  assert.equal(byName(light).accent_on_seal, "#FFFFFF");
  assert.equal(byName(dark).paper_bg, "#24231F");
  assert.equal(byName(dark).mat_bg, "#1B1A17");
  assert.equal(byName(dark).accent_seal, "#CE6F54");
  assert.equal(byName(dark).accent_seal_small_text, "#DD866B");
});

test("tracked HarmonyOS generated tokens pass --check and fail on drift", async (t) => {
  await assert.doesNotReject(() => runHarmonyTokens(["--check"]));

  const temp = mkdtempSync(join(tmpdir(), "artvenn-harmony-tokens-"));
  t.after(() => rmSync(temp, { recursive: true, force: true }));
  for (const name of [
    "colors",
    "layout",
    "typography",
    "motion",
    "materials",
  ]) {
    const src = join("packages/design-tokens/src", `${name}.ts`);
    const dest = join(temp, src);
    mkdirSync(dirname(dest), { recursive: true });
    writeFileSync(dest, readFileSync(src));
  }
  await runHarmonyTokens([], temp);
  await assert.doesNotReject(() => runHarmonyTokens(["--check"], temp));

  const target = join(temp, OUTPUTS.lightColors);
  writeFileSync(
    target,
    readFileSync(target, "utf8").replace("#F4F0E6", "#000000"),
  );
  await assert.rejects(() => runHarmonyTokens(["--check"], temp), /stale/u);
});
