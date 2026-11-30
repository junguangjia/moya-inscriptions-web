import { describe, expect, it } from "vitest";
import * as schemas from "@moya/contracts/schemas";
import {
  THREAD_DESCRIPTION_MAXIMUM,
  THREAD_TITLE_MAXIMUM,
  checkProposedThreadText,
  proposeThreadCommandSchema,
  proposedThreadDescriptionRule,
  proposedThreadTitleRule,
  threadProposalFailureCodeSchema,
  threadSummarySchema,
} from "@moya/contracts/schemas";
import { authorCommunityJsonSchemas } from "@moya/contracts/json-schema";
import {
  operatorThreadSchema,
  operatorThreadsQuerySchema,
  threadProposerSchema,
} from "@moya/contracts/internal/community-operator";

// contextual-publish-entry-v1 (Issue #390 r2, addendum r2): the contracts of a
// member's Thread proposal and the operator view of its proposer. Content is
// fictional.

const requestId = "8f6f2b0e-3c1d-4f7a-9b2e-5d4c3b2a1f00";
const proposerId = "user-0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0a";
const textInvalid = "thread_text_invalid";

const parse = (value: unknown) => proposeThreadCommandSchema.safeParse(value);
const accepts = (value: unknown) => expect(parse(value).success).toBe(true);
/** Refused, and every issue is a text failure carrying the text code. */
const refusesText = (value: unknown) => {
  const result = parse(value);
  expect(result.success).toBe(false);
  expect(result.error?.issues.length).toBeGreaterThan(0);
  for (const issue of result.error?.issues ?? []) {
    expect(issue.message).toBe(textInvalid);
    expect(["title", "description"]).toContain(issue.path[0]);
  }
};
const title = (value: unknown) => ({ requestId, title: value });
const description = (value: unknown) => ({
  requestId,
  title: "虚构话题",
  description: value,
});

/** One astral character: two UTF-16 code units, one code point. */
const astral = "\u{1F58C}";
/** Every format character the contract refuses (addendum r2, m-6). */
const refusedFormatCharacters = [
  "\u200B",
  "\u200E",
  "\u200F",
  "\u202A",
  "\u202B",
  "\u202C",
  "\u202D",
  "\u202E",
  "\u2066",
  "\u2067",
  "\u2068",
  "\u2069",
  "\u2028",
  "\u2029",
];

describe("the Thread proposal command", () => {
  it("accepts a request identity and a title, with or without a description, and leaves normalization to the Backend", () => {
    expect(
      proposeThreadCommandSchema.parse({ requestId, title: "  访碑  " }),
    ).toEqual({ requestId, title: "  访碑  " });
    expect(
      proposeThreadCommandSchema.parse({
        requestId,
        title: "访碑",
        description: "第一行\r\n第二行",
      }),
    ).toEqual({ requestId, title: "访碑", description: "第一行\r\n第二行" });
    accepts(description(""));
    accepts(description("   "));
  });

  it("refuses operator fields and a missing or malformed request identity without the text code", () => {
    for (const extra of [
      { tags: ["碑刻"] },
      { position: 0 },
      { status: "open" },
      { hidden: false },
      { proposerId },
      { createdBy: "user" },
    ]) {
      const result = parse({ requestId, title: "访碑", ...extra });
      expect(result.success).toBe(false);
      for (const issue of result.error?.issues ?? [])
        expect(issue.message).not.toBe(textInvalid);
    }
    for (const value of [
      { title: "访碑" },
      { requestId: "not-a-uuid", title: "访碑" },
      { requestId: 7, title: "访碑" },
    ]) {
      const result = parse(value);
      expect(result.success).toBe(false);
      for (const issue of result.error?.issues ?? []) {
        expect(issue.path).toEqual(["requestId"]);
        expect(issue.message).not.toBe(textInvalid);
      }
    }
    expect(parse(null).success).toBe(false);
    expect(parse([]).success).toBe(false);
  });

  it("bounds the title at 120 UTF-16 code units after trimming, as the public Thread summary reads it", () => {
    expect(THREAD_TITLE_MAXIMUM).toBe(120);
    accepts(title("碑".repeat(120)));
    accepts(title(`  \t${"碑".repeat(120)} \n `));
    refusesText(title("碑".repeat(121)));
    // 60 astral characters are 120 code units; 61 are 122, although only 61
    // code points.
    accepts(title(astral.repeat(60)));
    refusesText(title(astral.repeat(61)));
    expect(
      threadSummarySchema.shape.title.safeParse(astral.repeat(60)).success,
    ).toBe(true);
    expect(
      threadSummarySchema.shape.title.safeParse(astral.repeat(61)).success,
    ).toBe(false);
  });

  it("refuses a missing, blank or non-text title", () => {
    for (const value of [
      undefined,
      null,
      7,
      [],
      "",
      " ",
      " \t\r\n ",
      "\u3000",
      "\uFEFF",
    ])
      refusesText(title(value));
  });

  it("keeps the title to one line, with no NUL, lone surrogate or control character", () => {
    for (const value of [
      "访\n碑",
      "访\r\n碑",
      "访\r碑",
      "访\u0000碑",
      "\u0000",
      "访\uD800碑",
      "访\uDC00碑",
      "访\t碑",
      "访\u0007碑",
      "访\u001B碑",
      "访\u007F碑",
      "访\u0085碑",
      "访\u009F碑",
    ])
      refusesText(title(value));
  });

  it("refuses the invisible format characters in the title and the description", () => {
    for (const character of refusedFormatCharacters) {
      refusesText(title(`访${character}碑`));
      refusesText(title(character));
      refusesText(description(`说明${character}正文`));
    }
  });

  it("keeps the zero width joiner and non-joiner, but not as a whole title", () => {
    const technologist = "\u{1F469}\u200D\u{1F4BB}";
    accepts(title(`访碑 ${technologist}`));
    accepts(title("访\u200C碑"));
    accepts(description(`说明 ${technologist}`));
    accepts(description("\u200D"));
    for (const value of ["\u200D", "\u200C", " \u200C\u200D ", "\u200B"])
      refusesText(title(value));
  });

  it("lets the description carry internal line breaks, counting CRLF as one LF", () => {
    expect(THREAD_DESCRIPTION_MAXIMUM).toBe(2000);
    accepts(description("第一行\n\n第二行\r\n第三行\r第四行"));
    // 2,001 raw code units normalize to 2,000.
    accepts(description(`${"字".repeat(999)}\r\n${"字".repeat(1000)}`));
    accepts(description(` \n${"字".repeat(2000)}\n `));
    refusesText(description("字".repeat(2001)));
    refusesText(description(astral.repeat(1001)));
  });

  it("refuses a tab, other controls, NUL, a lone surrogate or a non-text description", () => {
    for (const value of [
      "说明\t正文",
      "说明\u000B正文",
      "说明\u000C正文",
      "说明\u0001正文",
      "说明\u0085正文",
      "说明\u0000正文",
      "说明\uDBFF正文",
      null,
      7,
      ["说明"],
    ])
      refusesText(description(value));
  });

  it("refuses raw input beyond four times the bound before normalization", () => {
    accepts(title(`${" ".repeat(480 - 2)}访碑`));
    refusesText(title(`${" ".repeat(480 - 1)}访碑`));
    accepts(description(`${"\n".repeat(8000 - 2)}说明`));
    refusesText(description(`${"\n".repeat(8000 - 1)}说明`));
  });

  it("names exactly two refusal codes, and r2 has no frequency limit", () => {
    expect(threadProposalFailureCodeSchema.options).toEqual([
      "thread_text_invalid",
      "thread_proposal_restricted",
    ]);
    expect(
      threadProposalFailureCodeSchema.safeParse("thread_daily_limit"),
    ).toMatchObject({ success: false });
    expect(Object.keys(schemas)).not.toContain("THREAD_PROPOSAL_DAILY_MAXIMUM");
  });

  it("is a strict public JSON schema component", () => {
    expect(authorCommunityJsonSchemas.ProposeThreadCommand).toMatchObject({
      type: "object",
      additionalProperties: false,
      required: ["requestId", "title"],
    });
    expect(
      Object.keys(
        (
          authorCommunityJsonSchemas.ProposeThreadCommand as {
            properties: object;
          }
        ).properties,
      ),
    ).toEqual(["requestId", "title", "description"]);
  });
});

describe("the shared Thread text check", () => {
  it("answers the stored form, its UTF-16 length and the first issue", () => {
    expect(
      checkProposedThreadText("  访碑\r\n  ", proposedThreadTitleRule),
    ).toEqual({ value: "访碑", length: 2, issue: null });
    expect(
      checkProposedThreadText(astral.repeat(3), proposedThreadTitleRule),
    ).toEqual({ value: astral.repeat(3), length: 6, issue: null });
    expect(
      checkProposedThreadText("a\r\nb", proposedThreadDescriptionRule),
    ).toEqual({ value: "a\nb", length: 3, issue: null });
    expect(checkProposedThreadText("   ", proposedThreadTitleRule).issue).toBe(
      "empty",
    );
    expect(
      checkProposedThreadText("   ", proposedThreadDescriptionRule).issue,
    ).toBeNull();
    expect(
      checkProposedThreadText("访\n碑", proposedThreadTitleRule).issue,
    ).toBe("line_break");
    expect(
      checkProposedThreadText("碑".repeat(121), proposedThreadTitleRule).issue,
    ).toBe("too_long");
    expect(
      checkProposedThreadText("访\u202E碑", proposedThreadTitleRule).issue,
    ).toBe("invalid_characters");
    expect(
      checkProposedThreadText("访\t碑", proposedThreadDescriptionRule).issue,
    ).toBe("invalid_characters");
  });
});

describe("the operator view of a proposed Thread", () => {
  const thread = {
    id: "thread-0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0b",
    title: "虚构话题",
    description: "",
    tags: [],
    status: "open",
    hidden: false,
    position: 0,
    version: 1,
    postCount: 0,
    createdBy: "owner",
    createdAt: "2026-11-29T00:00:00.000Z",
    updatedAt: "2026-11-29T00:00:00.000Z",
  };
  const proposer = {
    id: proposerId,
    handle: "fictional-member",
    displayName: "虚构会员",
    status: "active",
  };

  it("reads a row with or without its proposer", () => {
    expect(operatorThreadSchema.parse(thread)).toEqual(thread);
    const proposed = { ...thread, createdBy: "user", proposer };
    expect(operatorThreadSchema.parse(proposed)).toEqual(proposed);
    for (const status of ["active", "suspended", "deleted"])
      expect(
        threadProposerSchema.safeParse({ ...proposer, status }).success,
      ).toBe(true);
  });

  it("refuses unknown proposer keys, an unknown status or a malformed id", () => {
    for (const value of [
      { ...proposer, email: "member@example.test" },
      { ...proposer, status: "restricted" },
      { ...proposer, id: "user-1" },
      { id: proposerId, handle: "fictional-member", displayName: "虚构会员" },
    ]) {
      expect(threadProposerSchema.safeParse(value).success).toBe(false);
      expect(
        operatorThreadSchema.safeParse({ ...thread, proposer: value }).success,
      ).toBe(false);
    }
    expect(
      operatorThreadSchema.safeParse({ ...thread, proposer: null }).success,
    ).toBe(false);
  });

  it("filters the operator list by origin and by proposer", () => {
    expect(operatorThreadsQuerySchema.parse({})).toEqual({
      page: 1,
      pageSize: 20,
      includeHidden: true,
    });
    for (const origin of ["user", "operator"])
      expect(operatorThreadsQuerySchema.parse({ origin })).toMatchObject({
        origin,
      });
    for (const origin of ["owner", "ai-admin", "all", "", "USER"])
      expect(operatorThreadsQuerySchema.safeParse({ origin }).success).toBe(
        false,
      );
    expect(
      operatorThreadsQuerySchema.parse({ origin: "user", proposerId }),
    ).toMatchObject({ origin: "user", proposerId });
    for (const value of ["user-1", "thread-0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0b"])
      expect(
        operatorThreadsQuerySchema.safeParse({ proposerId: value }).success,
      ).toBe(false);
  });
});
