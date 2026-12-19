import { discoveryQuerySchema } from "@moya/contracts/schemas";
import { describe, expect, it } from "vitest";

describe("catalog filters", () => {
  it.each(["inscription", "calligraphy"] as const)(
    "accepts up to 25 distinct choices per dimension and a 200-unit search for %s",
    (kind) => {
      const choices = Array.from({ length: 25 }, (_, index) => String(index));
      const accepts = (script: string[], search = "字".repeat(200)) =>
        discoveryQuerySchema.safeParse({
          kind,
          filters: { dynasty: choices, script },
          search,
        }).success;
      expect(accepts(choices)).toBe(true);
      expect(accepts([...choices, "@unknown"])).toBe(false);
      expect(accepts(["楷书", "楷书"])).toBe(false);
      expect(accepts(["@unknown", "@unsupplied"])).toBe(true);
      expect(accepts([], "字".repeat(201))).toBe(false);
    },
  );
  it("keeps the mixed feed unfiltered and reserves regions for inscriptions", () => {
    const accepts = (kind: string, filters: unknown) =>
      discoveryQuerySchema.safeParse({ kind, filters }).success;
    expect(accepts("all", {})).toBe(true);
    expect(accepts("all", { script: ["楷书"] })).toBe(false);
    expect(accepts("calligraphy", { originalRegion: [] })).toBe(true);
    expect(accepts("calligraphy", { originalRegion: ["@unsupplied"] })).toBe(
      false,
    );
    expect(accepts("inscription", { originalRegion: ["陕西"] })).toBe(true);
  });
});
