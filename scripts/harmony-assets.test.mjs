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
  OUTPUTS,
  generateHarmonyAssets,
  runHarmonyAssets,
} from "./harmony-assets.mjs";
import { ICONS, SOURCES } from "./android-assets.mjs";

test("generated HarmonyOS assets include opaque 384x512 paper tiles, brand mark, and shared icons", async () => {
  const { texts, tiles } = await generateHarmonyAssets();
  const manifest = JSON.parse(texts[OUTPUTS.manifest]);
  const iconsSource = texts[OUTPUTS.icons];

  assert.equal(manifest.generatedBy, "scripts/harmony-assets.mjs");
  assert.equal(tiles[OUTPUTS.paperLightTile].width, 384);
  assert.equal(tiles[OUTPUTS.paperLightTile].height, 512);
  assert.equal(tiles[OUTPUTS.paperDarkTile].width, 384);
  assert.equal(tiles[OUTPUTS.paperDarkTile].height, 512);
  assert.match(iconsSource, /GENERATED_BRAND_MARK/u);
  assert.match(iconsSource, /GENERATED_ARTVENN_ICONS/u);
  assert.match(iconsSource, /ISC License/u);
  for (const name of ICONS) {
    const camel = name.replace(/-([a-z])/gu, (_, ch) => ch.toUpperCase());
    assert.ok(iconsSource.includes(`${camel}:`), `missing icon ${name}`);
  }
});

test("tracked HarmonyOS generated assets pass --check and detect pixel drift", async (t) => {
  await assert.doesNotReject(() => runHarmonyAssets(["--check"]));

  const temp = mkdtempSync(join(tmpdir(), "artvenn-harmony-assets-"));
  t.after(() => rmSync(temp, { recursive: true, force: true }));
  const filesToCopy = [
    SOURCES.paperLight,
    SOURCES.paperDark,
    SOURCES.brand,
    SOURCES.colors,
    "packages/design-tokens/src/layout.ts",
    "packages/design-tokens/src/typography.ts",
    "packages/design-tokens/src/motion.ts",
    "packages/design-tokens/src/materials.ts",
    ...ICONS.map((name) => `${SOURCES.icons}/${name}.svg`),
    SOURCES.settingsIcons,
    SOURCES.postActions,
    SOURCES.postActionStyles,
    SOURCES.quickActionIcon,
    SOURCES.profileMenu,
    SOURCES.profileMenuStyles,
  ];
  for (const file of filesToCopy) {
    const dest = join(temp, file);
    mkdirSync(dirname(dest), { recursive: true });
    writeFileSync(dest, readFileSync(file));
  }
  await runHarmonyAssets([], temp);
  await assert.doesNotReject(() => runHarmonyAssets(["--check"], temp));

  writeFileSync(join(temp, OUTPUTS.paperLightTile), Buffer.from("corrupted"));
  await assert.rejects(() => runHarmonyAssets(["--check"], temp), /stale/u);
});
