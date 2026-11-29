import { describe, expect, it } from "vitest";

// @ts-expect-error -- Vite serves the stylesheet's own text for a ?raw import.
import createActionCss from "./create-action.module.css?raw";

/*
 * #390 r2 D3 (R12): the 讨论 glyph morph is the Owner-directed D3 motion
 * exception (the ＋'s scale and the bubble's stroke-dashoffset draw). It may
 * only run with the motion tokens, only after the component armed it
 * (`data-create-work-morph="ready"`, two frames after the boot is ready) and
 * never under reduced motion. The 讨论 menu floats above the dock entries.
 */

interface Rule {
  readonly selector: string;
  readonly body: string;
  /** The at-rule preludes around the rule, outermost first. */
  readonly parents: readonly string[];
}

const rules = (css: string): Rule[] => {
  const text = css.replace(/\/\*[\s\S]*?\*\//gu, "");
  const found: Rule[] = [];
  const open: string[] = [];
  let buffer = "";
  for (const character of text) {
    if (character === "{") {
      open.push(buffer.replace(/\s+/gu, " ").trim());
      buffer = "";
    } else if (character === "}") {
      const prelude = open.pop() ?? "";
      if (!prelude.startsWith("@"))
        found.push({
          selector: prelude,
          body: buffer.replace(/\s+/gu, " ").trim(),
          parents: [...open],
        });
      buffer = "";
    } else buffer += character;
  }
  return found;
};

const declaration = (rule: Rule, property: string): string | null => {
  for (const part of rule.body.split(";")) {
    const at = part.indexOf(":");
    if (at > 0 && part.slice(0, at).trim() === property)
      return part.slice(at + 1).trim();
  }
  return null;
};

const css = String(createActionCss);
const all = rules(css);
const glyphPart = /\.(?:plusStroke|bubble|innerPlus)\b/u;
const noPreference = "@media (prefers-reduced-motion: no-preference)";
const reduce = "@media (prefers-reduced-motion: reduce)";
const zIndex = (selector: string): number => {
  const rule = all.find(
    (candidate) =>
      candidate.selector === selector &&
      declaration(candidate, "z-index") !== null,
  );
  if (rule === undefined) throw new Error(`Missing z-index for ${selector}`);
  return Number(declaration(rule, "z-index"));
};

describe("create action glyph CSS", () => {
  const glyphTransitions = all.filter(
    (rule) =>
      glyphPart.test(rule.selector) && declaration(rule, "transition") !== null,
  );

  it("declares every glyph transition only under no-preference and once armed", () => {
    // Each of the three parts, into 讨论 and back to ＋.
    expect(glyphTransitions).toHaveLength(6);
    for (const rule of glyphTransitions) {
      expect(rule.parents).toContain(noPreference);
      expect(rule.selector).toContain('[data-create-work-morph="ready"]');
    }
    for (const rule of all.filter((candidate) =>
      candidate.parents.includes(noPreference),
    ))
      expect(rule.selector).toContain('[data-create-work-morph="ready"]');
    // No animation runs on the glyph parts at all.
    for (const rule of all.filter((candidate) =>
      glyphPart.test(candidate.selector),
    )) {
      expect(declaration(rule, "animation")).toBeNull();
      expect(declaration(rule, "transition-duration")).toBeNull();
    }
  });

  it("times the glyph with the motion tokens only", () => {
    for (const rule of glyphTransitions) {
      const value = declaration(rule, "transition")!;
      expect(value).not.toMatch(/\d\s*m?s\b|linear|cubic-bezier|steps\(/u);
      const timings = value.match(/var\([^)]*\)/gu) ?? [];
      expect(timings.length).toBeGreaterThan(0);
      for (const timing of timings)
        expect(timing).toMatch(
          /^var\(--yoyi-(?:duration-(?:instant|fast|normal|slow)|easing-(?:standard|emphasized|exit))\)$/u,
        );
      const rest = value
        .replace(/var\([^)]*\)/gu, "")
        .split(",")
        .map((part) => part.trim());
      for (const property of rest)
        expect(["transform", "opacity", "stroke-dashoffset"]).toContain(
          property,
        );
    }
  });

  it("draws the bubble and shrinks the + into it on 讨论", () => {
    const end = (part: string) =>
      all.find(
        (rule) =>
          rule.parents.length === 0 &&
          rule.selector ===
            `button.action[data-create-work-glyph="discussion"] .${part}`,
      )!;
    expect(declaration(end("plusStroke"), "transform")).toBe(
      "translateY(-1.5px) scale(0.3571)",
    );
    expect(declaration(end("plusStroke"), "opacity")).toBe("0");
    expect(declaration(end("bubble"), "stroke-dashoffset")).toBe("0");
    expect(declaration(end("innerPlus"), "opacity")).toBe("1");
    const bubble = all.find((rule) => rule.selector === ".bubble")!;
    expect(declaration(bubble, "stroke-dasharray")).toBe("1");
    expect(declaration(bubble, "stroke-dashoffset")).toBe("1");
    const plus = all.find((rule) => rule.selector === ".plusStroke")!;
    expect(declaration(plus, "transform-box")).toBe("view-box");
    expect(declaration(plus, "transform-origin")).toBe("12px 12px");
  });

  it("swaps at once under reduced motion, never transforming the hidden +", () => {
    const reduced = all.filter((rule) => rule.parents.includes(reduce));
    const plus = reduced.find(
      (rule) =>
        rule.selector ===
        'button.action[data-create-work-glyph="discussion"] .plusStroke',
    );
    expect(plus === undefined ? null : declaration(plus, "transform")).toBe(
      "none",
    );
    const menu = reduced.find((rule) => rule.selector.includes(".menuPopover"));
    expect(menu?.selector).toContain(".menuCatcher");
    expect(menu === undefined ? null : declaration(menu, "animation")).toBe(
      "none",
    );
  });

  it("floats the menu and the open action above the veil, and the veil above the dock entries", () => {
    const catcher = zIndex(".menuCatcher");
    expect(catcher).toBeGreaterThan(2);
    expect(zIndex(".menuPopover")).toBeGreaterThan(catcher);
    expect(zIndex('button.action[aria-expanded="true"]')).toBeGreaterThan(
      catcher,
    );
    const popover = all.find((rule) => rule.selector === ".menuPopover")!;
    expect(declaration(popover, "position")).toBe("absolute");
    expect(declaration(popover, "right")).toBe("0");
    expect(declaration(popover, "bottom")).toBe(
      "calc(100% + var(--yoyi-space-3))",
    );
    expect(
      declaration(
        all.find((rule) => rule.selector === ".menuCatcher")!,
        "position",
      ),
    ).toBe("fixed");
  });

  it("lifts the menu in by a token step and keeps material out", () => {
    const from = all.find(
      (rule) =>
        rule.selector === "from" && rule.parents.includes("@keyframes menuIn"),
    );
    expect(from === undefined ? null : declaration(from, "transform")).toBe(
      "translateY(var(--yoyi-space-2))",
    );
    expect(css).not.toMatch(/backdrop-filter\s*:/iu);
    // The new rules name colours through tokens only.
    for (const rule of all.filter((candidate) =>
      /\.menu(?:Catcher|Popover|List|Item|Notice)\b|\.(?:plusStroke|bubble|innerPlus)\b/u.test(
        candidate.selector,
      ),
    ))
      expect(rule.body).not.toMatch(/#[0-9a-f]{3,8}\b|rgba?\(|hsla?\(/iu);
  });

  it("is checked by a walker that sees nested rules", () => {
    expect(
      rules(
        "@media (x) { .a { b: c } } .d { e: f } @keyframes k { from { g: h } }",
      ),
    ).toEqual([
      { selector: ".a", body: "b: c", parents: ["@media (x)"] },
      { selector: ".d", body: "e: f", parents: [] },
      { selector: "from", body: "g: h", parents: ["@keyframes k"] },
    ]);
  });
});
