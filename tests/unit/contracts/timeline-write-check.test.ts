import { describe, expect, it } from "vitest";
import {
  checkTimelineEntryWrite,
  timelineEntrySchema,
  timelineImportEntrySchema,
  timelineSchema,
} from "@moya/contracts/schemas";
import {
  createTimelineEntryCommandSchema,
  timelineRefusalCodeSchema,
  updateTimelineEntryCommandSchema,
} from "@moya/contracts/internal/community-operator";

import type { StoredTimelineEntry } from "@moya/contracts/schemas";

/*
 * home-timeline-v1 (Issue #384 r3, review r1): the check every operator write
 * runs refuses only what the write makes worse, and the timeline's text refuses
 * what PostgreSQL cannot store. Rows are synthetic.
 */

const row = (
  id: string,
  overrides: Partial<StoredTimelineEntry> = {},
): StoredTimelineEntry => ({
  id,
  title: `合成${id}`,
  fullTitle: `合成朝合成${id}`,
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
  position: 0,
  ...overrides,
});
/** Fails the import row: 300 UTF-16 units, past the 200 a title holds. */
const broken = (id: string) => row(id, { title: "\u{20000}".repeat(150) });
const update = (
  before: StoredTimelineEntry,
  after: StoredTimelineEntry,
  hidden = false,
) => [{ before, after, hidden }];
/** The public row: no position, and its media. */
const publicOf = (value: object) => ({
  ...Object.fromEntries(
    Object.entries(value).filter(([key]) => key !== "position"),
  ),
  media: null,
});

describe("the operator write check", () => {
  it("passes a row that parses, new or changed, and a row that fails once it is fixed", () => {
    for (const changes of [
      [{ before: null, after: row("tang-b"), hidden: false }],
      update(row("song"), row("song", { dateLabel: "合成纪年" })),
      update(broken("broken-a"), row("broken-a")),
    ])
      expect(checkTimelineEntryWrite(changes)).toEqual({ ok: true });
  });

  it("lets a write only hide a row that fails, and refuses to show it or change it while it fails", () => {
    const stored = broken("broken");
    expect(checkTimelineEntryWrite(update(stored, stored, true))).toEqual({
      ok: true,
    });
    for (const [after, hidden] of [
      [stored, false],
      [{ ...stored, dateLabel: "合成纪年" }, true],
      [{ ...stored, position: 1024 }, true],
    ] as const)
      expect(checkTimelineEntryWrite(update(stored, after, hidden))).toEqual({
        ok: false,
        issue: { code: "ENTRY_INVALID", index: 0 },
      });
    expect(
      checkTimelineEntryWrite(
        update(row("tang-a"), row("tang-a", { endYear: 600 }), true),
      ),
    ).toEqual({ ok: false, issue: { code: "ENTRY_INVALID", index: 0 } });
  });

  it("names the first row that breaks a rule across its fields", () => {
    for (const created of [
      row("ends-early", { startYear: 700, endYear: 650 }),
      row("half-group", { groupId: "group-a" }),
    ])
      expect(
        checkTimelineEntryWrite([
          ...update(row("tang-a"), row("tang-a", { position: 1024 })),
          { before: null, after: created, hidden: false },
        ]),
      ).toEqual({ ok: false, issue: { code: "ENTRY_INVALID", index: 1 } });
  });

  // Amendment 2026-12-24-timeline-without-ceilings.
  it("knows no refusal for the number of rows or the size of the list", () => {
    expect(timelineRefusalCodeSchema.options).toEqual([
      "ENTRY_EXISTS",
      "CATALOG_ALREADY_LINKED",
      "ENTRY_INVALID",
      "SET_CHANGED",
    ]);
    const entries = Array.from({ length: 6_000 }, (_, index) =>
      publicOf(row(`row-${index}`)),
    );
    expect(timelineSchema.safeParse({ entries }).success).toBe(true);
  });
});

describe("timeline text", () => {
  const valid = row("text-check");

  it("refuses an unpaired surrogate or a NUL in every text field, and keeps a whole astral character", () => {
    const astral = { ...valid, title: "合成\u{20000}" };
    expect(timelineImportEntrySchema.safeParse(astral).success).toBe(true);
    expect(timelineEntrySchema.safeParse(publicOf(astral)).success).toBe(true);
    for (const field of [
      "title",
      "fullTitle",
      "dateLabel",
      "polity",
      "groupTitle",
      "province",
      "holder",
      "catalogId",
    ] as const)
      for (const text of ["合成\ud800", "\udc00合成", "合\u0000成"]) {
        const value =
          field === "groupTitle"
            ? { ...valid, groupId: "group-a", groupTitle: text }
            : { ...valid, [field]: text };
        expect(
          timelineImportEntrySchema.safeParse(value).success,
          `${field} ${JSON.stringify(text)}`,
        ).toBe(false);
        expect(timelineEntrySchema.safeParse(publicOf(value)).success).toBe(
          false,
        );
      }
  });

  it("refuses it in the operator commands, so the Backend answers it as a malformed command", () => {
    const create = {
      requestId: "00000000-0000-4000-8000-000000000000",
      ...valid,
    };
    expect(createTimelineEntryCommandSchema.safeParse(create).success).toBe(
      true,
    );
    expect(
      createTimelineEntryCommandSchema.safeParse({
        ...create,
        title: "合成\ud800",
      }).success,
    ).toBe(false);
    expect(
      updateTimelineEntryCommandSchema.safeParse({
        requestId: create.requestId,
        expectedVersion: 1,
        dateLabel: "合成\udfff",
      }).success,
    ).toBe(false);
  });
});
