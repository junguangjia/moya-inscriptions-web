import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { stripTypeScriptTypes } from "node:module";
import { dirname, join } from "node:path";
import process from "node:process";
import { fileURLToPath, pathToFileURL } from "node:url";

const source = "packages/design-tokens/src";
const modules = ["colors", "layout", "typography", "motion", "materials"];
const generated =
  "apps/android/ArtVenn/design-system/src/main/kotlin/com/artvenn/designsystem/GeneratedAndroidTokens.kt";
const root = fileURLToPath(new URL("../", import.meta.url));

export async function loadTokenModules(directory = root) {
  const pairs = await Promise.all(
    modules.map(async (name) => {
      const file = join(directory, source, name + ".ts");
      const url = pathToFileURL(file);
      try {
        return [name, await import(url.href)];
      } catch (error) {
        if (
          ![
            "ERR_UNKNOWN_FILE_EXTENSION",
            "ERR_UNSUPPORTED_TYPESCRIPT_SYNTAX",
          ].includes(error.code)
        )
          throw error;
        // The canonical token modules are standalone. The pinned repository
        // Node runtime can also transform their TypeScript before importing.
        const javascript = stripTypeScriptTypes(readFileSync(file, "utf8"), {
          mode: "transform",
        });
        const dataUrl =
          "data:text/javascript," + encodeURIComponent(javascript);
        return [name, await import(dataUrl)];
      }
    }),
  );
  return Object.fromEntries(pairs);
}

function tokens(css) {
  return Object.fromEntries(
    Array.from(css.matchAll(/(--yoyi-[\w-]+)\s*:\s*([^;{}]+);/gu), (entry) => [
      entry[1],
      entry[2].trim(),
    ]),
  );
}

function stylesheet(css) {
  const scopes = {
    light: {},
    global: {},
    dark: {},
    systemDark: {},
    desktop: {},
  };
  let desktopWidth;
  const walk = (section, media = "") => {
    let offset = 0;
    while (offset < section.length) {
      const start = section.indexOf("{", offset);
      if (start < 0) break;
      const selector = section
        .slice(offset, start)
        .trim()
        .replace(/\s+/gu, " ")
        .replaceAll("'", '"');
      let depth = 1;
      let end = start + 1;
      for (; end < section.length && depth; end += 1) {
        if (section[end] === "{") depth += 1;
        if (section[end] === "}") depth -= 1;
      }
      if (depth) throw new Error("Unbalanced rules in theme.css");
      const body = section.slice(start + 1, end - 1);
      offset = end;
      if (selector.startsWith("@media")) {
        walk(body, selector);
        continue;
      }
      const hasRoot = /(^|,\s*):root(?=\W|$)/u.test(selector);
      if (!hasRoot) continue;
      if (/prefers-color-scheme\s*:\s*dark/u.test(media))
        Object.assign(scopes.systemDark, tokens(body));
      else if (/min-width\s*:/u.test(media) && selector === ":root") {
        const declarations = tokens(body);
        if (
          Object.keys(declarations).some((key) =>
            /^--yoyi-type-.+-size$/u.test(key),
          )
        ) {
          desktopWidth = /min-width\s*:\s*([^)]*)/u.exec(media)?.[1].trim();
          Object.assign(scopes.desktop, declarations);
        }
      } else if (!media && selector.includes('[data-theme="light"]'))
        Object.assign(scopes.light, tokens(body));
      else if (!media && selector.includes('[data-theme="dark"]'))
        Object.assign(scopes.dark, tokens(body));
      else if (!media && selector === ":root")
        Object.assign(scopes.global, tokens(body));
    }
  };
  walk(css.replace(/\/\*[\s\S]*?\*\//gu, ""));
  const light = { ...scopes.global, ...scopes.light };
  return {
    light,
    dark: { ...light, ...scopes.dark },
    systemDark: { ...light, ...scopes.systemDark },
    desktop: { ...light, ...scopes.desktop },
    desktopWidth,
  };
}

function list(value) {
  const items = [];
  let depth = 0;
  let start = 0;
  let quote;
  for (let index = 0; index < value.length; index += 1) {
    const character = value[index];
    if (character === quote) quote = undefined;
    else if (quote) continue;
    else if (character === '"' || character === "'") quote = character;
    else if (character === "(") depth += 1;
    else if (character === ")") depth -= 1;
    else if (character === "," && depth === 0) {
      items.push(value.slice(start, index).trim());
      start = index + 1;
    }
  }
  items.push(value.slice(start).trim());
  return items;
}

function resolve(value, variables, seen = new Set()) {
  if (value === undefined) return undefined;
  const start = value.search(/\bvar\(/iu);
  if (start < 0) return value;
  let depth = 1;
  let end = start + 4;
  for (; end < value.length && depth; end += 1) {
    if (value[end] === "(") depth += 1;
    if (value[end] === ")") depth -= 1;
  }
  if (depth) throw new Error("Unbalanced CSS variable");
  const [key, ...fallback] = list(value.slice(start + 4, end - 1));
  let replacement;
  if (!seen.has(key))
    replacement = resolve(variables[key], variables, new Set([...seen, key]));
  if (replacement === undefined && fallback.length)
    replacement = resolve(fallback.join(","), variables, seen);
  if (replacement === undefined) throw new Error("Unresolved CSS variable");
  return resolve(
    value.slice(0, start) + replacement + value.slice(end),
    variables,
    seen,
  );
}

const decimal = "[+-]?(?:\\d*\\.\\d+|\\d+\\.?\\d*)";

function numeric(value, unit = "", unitlessZero = false) {
  const match = new RegExp(`^(${decimal})(${unit})$`, "iu").exec(value);
  if (match && Number.isFinite(Number(match[1]))) return Number(match[1]);
  if (
    unitlessZero &&
    new RegExp(`^${decimal}$`, "u").test(value) &&
    Number(value) === 0
  )
    return 0;
  throw new Error("Unsupported token number");
}

export const pixels = (value) => numeric(value, "px", true);
export const milliseconds = (value) =>
  /(?<!m)s$/iu.test(value)
    ? numeric(value, "s") * 1_000
    : numeric(value, "ms", true);

const breakpointPixels = (value) =>
  // The Web's default initial CSS font size is the 16px basis of its rem breakpoints.
  /rem$/iu.test(value) ? numeric(value, "rem") * 16 : pixels(value);
const unitInterval = (value) => {
  const result = numeric(value);
  if (result < 0 || result > 1) throw new Error("Expected 0–1");
  return result;
};
const unsignedIntensity = (value) => {
  const result = numeric(value);
  if (!Number.isInteger(result) || result < 0 || result > 255)
    throw new Error("Expected 8-bit color channel");
  return result;
};

export function color(value) {
  if (/^transparent$/iu.test(value)) return [0, 0, 0, 0];
  if (/^#(?:[\da-f]{3,4}|[\da-f]{6}|[\da-f]{8})$/iu.test(value)) {
    let hex = value.slice(1);
    if (hex.length < 5) hex = [...hex].map((digit) => digit.repeat(2)).join("");
    const [red, green, blue, alpha = 255] = hex
      .match(/../gu)
      .map((pair) => Number.parseInt(pair, 16));
    return [red, green, blue, alpha / 255];
  }
  const func = /^rgba?\(([^()]+)\)$/iu.exec(value);
  if (func) {
    const values = list(func[1]);
    if (values.length === 3 || values.length === 4) {
      const [red, green, blue, alpha = "1"] = values;
      return [
        unsignedIntensity(red),
        unsignedIntensity(green),
        unsignedIntensity(blue),
        unitInterval(alpha),
      ];
    }
  }
  throw new Error("Unsupported token color");
}

export function argb([red, green, blue, alpha]) {
  return (
    "0x" +
    [Math.round(alpha * 255), red, green, blue]
      .map((channel) => channel.toString(16).padStart(2, "0"))
      .join("")
      .toUpperCase()
  );
}

export function easing(value) {
  const match = /^cubic-bezier\(([^()]+)\)$/iu.exec(value);
  if (!match) throw new Error("Unsupported easing");
  const parts = list(match[1]).map((entry) => numeric(entry));
  if (
    parts.length !== 4 ||
    parts[0] < 0 ||
    parts[0] > 1 ||
    parts[2] < 0 ||
    parts[2] > 1
  )
    throw new Error("Invalid cubic-bezier");
  return parts;
}

export function shadow(value) {
  const match = /^(\S+)\s+(\S+)\s+(\S+)\s+(.+)$/su.exec(value);
  if (!match) throw new Error("Unsupported shadow");
  const [, x, y, blur, paint] = match;
  return [pixels(x), pixels(y), pixels(blur), color(paint)];
}

function gradient(value) {
  const match = /^linear-gradient\((.*)\)$/isu.exec(value);
  if (!match) throw new Error("Unsupported gradient");
  const [direction, ...parts] = list(match[1]);
  const angle = numeric(direction, "deg");
  const stops = parts.map((part, index) => {
    const located = /^(.*?)\s+(\S+%)$/su.exec(part);
    if (located) return [numeric(located[2], "%") / 100, color(located[1])];
    if (index === 0) return [0, color(part)];
    if (index === parts.length - 1) return [1, color(part)];
    throw new Error("Gradient stop needs an explicit position");
  });
  if (
    stops.length < 2 ||
    stops.some(
      ([position], index) =>
        position < 0 ||
        position > 1 ||
        (index > 0 && position < stops[index - 1][0]),
    )
  )
    throw new Error("Invalid gradient stops");
  return { angle, stops };
}

const float = (value) => `${value}f`;
const dp = (value) => `${float(value)}.dp`;
const sp = (value) => `${float(value)}.sp`;
const paint = (value) => `Color(${argb(value)})`;
const castShadow = ([x, y, blur, ink]) =>
  `AndroidShadowToken(${dp(x)}, ${dp(y)}, ${dp(blur)}, ${paint(ink)})`;
const castHighlight = ({ angle, stops }) =>
  `AndroidHighlightToken(${float(angle)}, listOf(${stops
    .map(([at, ink]) => `${float(at)} to ${paint(ink)}`)
    .join(", ")}))`;
const cssName = (name) =>
  name.replace(/[A-Z]/gu, (character) => "-" + character.toLowerCase());

function blockMap(entries, render, indent, key = JSON.stringify) {
  const padding = " ".repeat(indent);
  if (!Object.values(entries).some((value) => value !== undefined))
    return "emptyMap()";
  return [
    "mapOf(",
    ...Object.entries(entries)
      .filter(([, value]) => value !== undefined)
      .map(
        ([name, value]) => `${padding}    ${key(name)} to ${render(value)},`,
      ),
    `${padding})`,
  ].join("\n");
}

export function generateTokens(css, sources) {
  const rules = stylesheet(css);
  const diagnostics = [];
  const mapped = new Set();
  function read(label, variables, key, parse, typescript) {
    mapped.add(key);
    const original = variables[key];
    if (original === undefined && typescript === undefined) {
      diagnostics.push(`Skipped ${label} ${key}: no CSS declaration`);
      return undefined;
    }
    if (original === undefined) {
      try {
        return parse(typescript);
      } catch {
        diagnostics.push(
          `Skipped ${label} ${key}: unsupported TypeScript value`,
        );
        return undefined;
      }
    }
    let parsed;
    try {
      parsed = parse(resolve(original, variables));
    } catch {
      diagnostics.push(`Skipped ${label} ${key}: unsupported CSS value`);
      return undefined;
    }
    if (typescript !== undefined) {
      try {
        if (JSON.stringify(parsed) !== JSON.stringify(parse(typescript)))
          diagnostics.push(`Disagreement in ${label} ${key}: using theme.css`);
      } catch {
        diagnostics.push(
          `Could not compare ${label} ${key}: unsupported TypeScript value, using theme.css`,
        );
      }
    }
    return parsed;
  }

  const { colors, layout, typography, motion, materials } = sources;
  const keyed = (group, callback) =>
    Object.fromEntries(
      Object.entries(group).map(([name, value]) => [
        name,
        callback(name, value),
      ]),
    );
  const global = (group, prefix, parse) =>
    keyed(group, (name, value) =>
      read(
        "base",
        rules.light,
        `--yoyi-${prefix}-${cssName(name)}`,
        parse,
        value,
      ),
    );
  const palettes = [
    ["light", colors.lightTheme],
    ["dark", colors.darkTheme],
    ["systemDark", colors.darkTheme],
  ].map(([mode, typescript]) => {
    const vars = rules[mode];
    const from = (key, parse, ts) =>
      read(mode, vars, `--yoyi-${key}`, parse, ts);
    const colors = keyed(
      Object.fromEntries(
        Object.entries(typescript).filter(
          ([name]) => !name.startsWith("shadow-"),
        ),
      ),
      (name, value) => from(`color-${name}`, color, value),
    );
    const shadows = keyed(
      Object.fromEntries(
        Object.entries(typescript).filter(([name]) =>
          name.startsWith("shadow-"),
        ),
      ),
      (name, value) => from(name, shadow, value),
    );
    const surfaces = keyed(materials.surface, (name, value) => {
      const alias = /^var\((--yoyi-[\w-]+)\)$/u.exec(value);
      if (alias) return read(mode, vars, alias[1], color);
      diagnostics.push(
        `Skipped ${mode} surface ${name}: unsupported reference`,
      );
      return undefined;
    });
    const glass = Object.fromEntries(
      [
        ...Object.keys(materials.material.glass).map(
          (name) => name + "-background",
        ),
        "fallback-background",
        "border",
        "border-strong",
      ].map((name) => [name, from(`material-glass-${name}`, color)]),
    );
    const glassShadow = from("material-glass-shadow", shadow);
    const highlight = from("material-glass-highlight", gradient);
    return [
      `    val ${mode} = AndroidPaletteTokens(`,
      `        colors = ${blockMap(colors, paint, 8)},`,
      `        shadows = ${blockMap(shadows, castShadow, 8)},`,
      `        surfaces = ${blockMap(surfaces, paint, 8)},`,
      "        glass = AndroidGlassTokens(",
      `            colors = ${blockMap(glass, paint, 12)},`,
      `            shadow = ${glassShadow ? castShadow(glassShadow) : "null"},`,
      `            highlight = ${highlight ? castHighlight(highlight) : "null"},`,
      "        ),",
      "    )",
    ].join("\n");
  });

  const typeTokens = keyed(typography.typography, (name, token) => {
    const key = `--yoyi-type-${name}-size`;
    const mobile = read("mobile", rules.light, key, pixels, token.mobileSize);
    const desktop = read(
      "desktop",
      rules.desktop,
      key,
      pixels,
      token.desktopSize,
    );
    if (mobile === undefined || desktop === undefined) return undefined;
    return [
      sp(mobile),
      sp(desktop),
      `FontWeight(${token.weight})`,
      float(token.lineHeight),
      `${float(numeric(token.letterSpacing, "em", true))}.em`,
    ];
  });
  const nativeFonts = { editorial: "Serif", interface: "SansSerif" };
  const fonts = global(typography.fontFamily, "font", (value) =>
    list(value).map((family) =>
      family
        .replace(/^["']|["']$/gu, "")
        .replace(/\s+/gu, " ")
        .toLowerCase(),
    ),
  );
  const spacing = global(layout.spacing, "space", pixels);
  const radii = global(layout.radius, "radius", pixels);
  const breakpoints = keyed(layout.breakpoint, (name, value) =>
    name === "navigation"
      ? read(
          "desktop media",
          { navigation: rules.desktopWidth },
          name,
          breakpointPixels,
          value,
        )
      : pixels(value),
  );
  const containers = global(layout.container, "container", pixels);
  const durations = global(motion.motion.duration, "duration", milliseconds);
  const easings = global(motion.motion.easing, "easing", easing);
  const blur = global(materials.blur, "blur", pixels);
  const opacity = global(materials.opacity, "opacity", unitInterval);
  const zIndex = global(materials.zIndex, "z-index", numeric);
  const lineHeights = global(
    typography.articleLineHeight,
    "type-article-line-height",
    numeric,
  );
  const saturation = read(
    "base",
    rules.light,
    "--yoyi-material-glass-saturation",
    numeric,
  );
  const map = (entries, render, key) => blockMap(entries, render, 4, key);
  const declarations = new Set(
    [rules.light, rules.dark, rules.systemDark, rules.desktop].flatMap(
      (scope) => Object.keys(scope),
    ),
  );
  for (const key of [...declarations].sort()) {
    if (!mapped.has(key))
      diagnostics.push(`Skipped ${key}: no Android mapping`);
  }

  const output = `// Generated by scripts/android-tokens.mjs from packages/design-tokens/src.
// Regenerate with node scripts/android-tokens.mjs.
package com.artvenn.designsystem

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

internal data class AndroidTypeToken(
    val mobileSize: TextUnit,
    val desktopSize: TextUnit,
    val weight: FontWeight,
    val lineHeight: Float,
    val letterSpacing: TextUnit,
)

internal data class AndroidShadowToken(val x: Dp, val y: Dp, val blur: Dp, val color: Color)

internal data class AndroidHighlightToken(val angle: Float, val stops: List<Pair<Float, Color>>)

internal data class AndroidGlassTokens(
    val colors: Map<String, Color>,
    val shadow: AndroidShadowToken?,
    val highlight: AndroidHighlightToken?,
)

internal data class AndroidPaletteTokens(
    val colors: Map<String, Color>,
    val shadows: Map<String, AndroidShadowToken>,
    val surfaces: Map<String, Color>,
    val glass: AndroidGlassTokens,
)

internal object GeneratedAndroidTokens {
${palettes.join("\n\n")}

    val spacing: Map<Int, Dp> = ${map(spacing, dp, String)}
    val radii: Map<String, Dp> = ${map(radii, dp)}
    val breakpoints: Map<String, Dp> = ${map(breakpoints, dp)}
    val containers: Map<String, Dp> = ${map(containers, dp)}
    val typography: Map<String, AndroidTypeToken> = ${map(typeTokens, (type) => `AndroidTypeToken(${type.join(", ")})`)}
    val fonts: Map<String, FontFamily> = ${map(
      keyed(fonts, (role, value) =>
        value === undefined ? undefined : nativeFonts[role],
      ),
      (native) => `FontFamily.${native}`,
    )}
    val articleLineHeight: Map<String, Float> = ${map(lineHeights, float)}
    val durations: Map<String, Int> = ${map(durations, (value) => String(Math.round(value)))}
    val easings: Map<String, CubicBezierEasing> = ${map(easings, (points) => `CubicBezierEasing(${points.map(float).join(", ")})`)}
    val blur: Map<String, Dp> = ${map(blur, dp)}
    val opacity: Map<String, Float> = ${map(opacity, float)}
    val zIndex: Map<String, Int> = ${map(zIndex, String)}
    val glassTiers = listOf(${Object.values(materials.material.glass)
      .map((value) => JSON.stringify(value))
      .join(", ")})
    val glassSaturation: Float? = ${saturation === undefined ? "null" : float(saturation)}
}
`;
  return { output, diagnostics };
}

export async function runTokens(argv, directory = root) {
  if (argv.length > 1 || (argv.length === 1 && argv[0] !== "--check"))
    throw new Error("Usage: node scripts/android-tokens.mjs [--check]");
  const check = argv[0] === "--check";
  const { output, diagnostics } = generateTokens(
    readFileSync(join(directory, source, "theme.css"), "utf8"),
    await loadTokenModules(directory),
  );
  for (const diagnostic of diagnostics) console.warn(diagnostic);
  const destination = join(directory, generated);
  if (check) {
    let current;
    try {
      current = readFileSync(destination, "utf8");
    } catch (error) {
      if (error.code !== "ENOENT") throw error;
    }
    if (current !== output)
      throw new Error(
        "Android tokens are stale. Run node scripts/android-tokens.mjs.",
      );
    return;
  }
  mkdirSync(dirname(destination), { recursive: true });
  writeFileSync(destination, output);
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  try {
    await runTokens(process.argv.slice(2));
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
