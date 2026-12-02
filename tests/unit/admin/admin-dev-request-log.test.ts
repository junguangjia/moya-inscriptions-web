import { readFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";

import { describe, expect, it } from "vitest";

const repositoryRoot = fileURLToPath(new URL("../../../", import.meta.url));

/*
 * catalog-intake-upload-v1 (#454): the Development ingest store signs a PUT to
 * the Admin's own dev-put route with its token in the query, and Next's dev
 * request logger would write that address whole. Read from the source, as
 * current-truth-config.test.ts reads this file, so no Payload config loads.
 */
describe("the Admin's Development request log", () => {
  it("leaves out the signed dev-put address and keeps every other route", async () => {
    const config = await readFile(
      path.join(repositoryRoot, "apps/admin/next.config.ts"),
      "utf8",
    );
    const found =
      /logging:\s*\{\s*incomingRequests:\s*\{\s*ignore:\s*\[\/(.+?)\/u\]/su.exec(
        config,
      );
    expect(found).not.toBeNull();
    const pattern = new RegExp(found![1]!, "u");
    const ignored = (url: string) => pattern.test(url);
    expect(
      ignored(
        `/api/editorial/media-ingest/dev-put/${"a".repeat(64)}?expires=1&length=2&token=synthetic`,
      ),
    ).toBe(true);
    expect(ignored("/api/editorial/media-ingest/start")).toBe(false);
    expect(ignored("/api/mcp")).toBe(false);
    expect(ignored("/admin/collections/catalogs")).toBe(false);
  });
});
