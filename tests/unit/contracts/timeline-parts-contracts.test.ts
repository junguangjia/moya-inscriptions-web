import {
  timelineManifestSchema,
  timelinePartSchema,
} from "@moya/contracts/schemas";
import { describe, expect, it } from "vitest";

// timeline-fast-load-v1: the list as a manifest and its parts. Rows are fictional.
const id = (digit: string) => digit.repeat(32);
const part = (digit: string, fromYear: number, entries = 1) => ({
  id: id(digit),
  fromYear,
  entries,
});
const manifest = (parts: readonly unknown[], version: unknown = id("f")) =>
  timelineManifestSchema.safeParse({ version, parts }).success;

describe("the timeline manifest", () => {
  it("lists any number of parts in the order of their years, or none", () => {
    expect(manifest([])).toBe(true);
    expect(manifest([part("a", -4096), part("b", 0), part("c", 512)])).toBe(
      true,
    );
    expect(
      manifest(Array.from({ length: 6_000 }, (_, at) => part("a", at))),
    ).toBe(true);
    expect(manifest([part("a", 0), part("b", -4096)])).toBe(false);
    expect(manifest([part("a", 0), part("b", 0)])).toBe(false);
  });

  it("names parts and itself by 32 hex digits, and never lists an empty part", () => {
    expect(manifest([], "v1")).toBe(false);
    expect(manifest([{ ...part("a", 0), id: "A".repeat(32) }])).toBe(false);
    expect(manifest([part("a", 0, 0)])).toBe(false);
    expect(manifest([{ ...part("a", 0), rows: [] }])).toBe(false);
  });
});

describe("a timeline part", () => {
  it("holds the timeline's own rows, at least one", () => {
    const entry = {
      id: "row-1",
      title: "虚构碑",
      fullTitle: "虚构朝虚构碑",
      startYear: 618,
      endYear: 618,
      precision: "year",
      dateLabel: null,
      onAxis: true,
      chapter: "唐",
      polity: null,
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: null,
      holder: null,
      catalogId: null,
      media: null,
    };
    expect(timelinePartSchema.parse({ entries: [entry] })).toEqual({
      entries: [entry],
    });
    expect(timelinePartSchema.safeParse({ entries: [] }).success).toBe(false);
    expect(
      timelinePartSchema.safeParse({ entries: [{ ...entry, startYear: 0 }] })
        .success,
    ).toBe(false);
  });
});
