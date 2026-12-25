import { describe, expect, it } from "vitest";
import type { ContentCard, ContentIdentity } from "@moya/contracts";
import { AuthorRequestError } from "./author-data";
import { resolveLocalContent } from "./local-content-list";
// One page: the only caller resolves the slice the reader is reading.
const targets: ContentIdentity[] = Array.from({ length: 12 }, (_, n) => ({
  type: "catalog",
  id: `catalog-${n}`,
}));
const card = (target: ContentIdentity): ContentCard => ({
  target,
  title: "合成正文",
  aliases: [],
  kind: target.type === "work" ? null : "inscription",
  authorId: null,
  media: null,
  firstPublishedAt: null,
});
describe("device-local list resolution", () => {
  it("resolves every item of the page in order", async () => {
    let total = 0;
    const items = await resolveLocalContent(targets, async (target) => {
      total++;
      await Promise.resolve();
      return card(target);
    });
    expect(items.map((item) => item.target.id)).toEqual(
      targets.map((target) => target.id),
    );
    expect(total).toBe(12);
  });
  it("skips an item the server no longer has and keeps works", async () => {
    const input: ContentIdentity[] = [
      { type: "work", id: "work-example" },
      ...targets,
    ];
    const all = await resolveLocalContent(input, async (target) => {
      if (target.id === "catalog-0")
        throw new AuthorRequestError(404, "unavailable");
      return card(target);
    });
    expect(all).toHaveLength(12);
    expect(all[0]?.target.type).toBe("work");
    expect(input).toHaveLength(13);
  });
  it("does not turn transient metadata failure into a partial collection or consume local identities", async () => {
    const original = structuredClone(targets);
    await expect(
      resolveLocalContent(targets, async (target) => {
        if (target.id === "catalog-11")
          throw new AuthorRequestError(503, "retry");
        return card(target);
      }),
    ).rejects.toMatchObject({ status: 503 });
    expect(targets).toEqual(original);
  });
});
