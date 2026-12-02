import {
  ADMIN_OP_NAMES,
  ADMIN_RUN_LEASE_MS,
} from "@moya/contracts/internal/admin-mcp";
import { CATALOG_INGEST_DEADLINE_MS } from "@moya/contracts/internal/editorial";
import {
  EXECUTE_BUDGET_MS,
  EXECUTE_SLICES,
  adminOpMeta,
  sliceAllowsAnother,
} from "admin/admin-mcp";
import { describe, expect, it } from "vitest";

// catalog-intake-upload-v1 S3 (#454): a Catalog ingest completion can wait up to its
// storage deadline, most of a run lease, so one execute call slices such a run. Each
// target renews the lease before it starts; the slice keeps every target this call
// starts ending within one lease length of the call's start.

const INGEST = "media.ingest_complete";

describe("an execute slice", () => {
  it("holds only for ops whose one target can take most of a lease", () => {
    expect(Object.keys(EXECUTE_SLICES)).toEqual([INGEST]);
    for (const op of Object.keys(EXECUTE_SLICES)) {
      expect(ADMIN_OP_NAMES, op).toContain(op);
      expect(adminOpMeta[op as typeof INGEST].klass, op).not.toBe("read");
    }
  });

  it("fits one ingest completion's worst case inside one lease, with room", () => {
    const slice = EXECUTE_SLICES[INGEST]!;
    expect(slice.targetMs).toBeGreaterThan(CATALOG_INGEST_DEADLINE_MS);
    expect(slice.targetMs).toBeLessThanOrEqual(ADMIN_RUN_LEASE_MS);
  });

  it("always starts the first target of a call", () => {
    expect(sliceAllowsAnother(INGEST, 0, 0)).toBe(true);
    expect(sliceAllowsAnother(INGEST, 0, ADMIN_RUN_LEASE_MS)).toBe(true);
  });

  it("starts at most four completions a call, however fast each is", () => {
    for (const started of [1, 2, 3])
      expect(sliceAllowsAnother(INGEST, started, 0), String(started)).toBe(
        true,
      );
    expect(sliceAllowsAnother(INGEST, 4, 0)).toBe(false);
    expect(sliceAllowsAnother(INGEST, 5, 0)).toBe(false);
  });

  it("never starts a completion whose worst case would end past one lease length", () => {
    const { targetMs } = EXECUTE_SLICES[INGEST]!;
    const last = ADMIN_RUN_LEASE_MS - targetMs;
    expect(sliceAllowsAnother(INGEST, 1, last)).toBe(true);
    expect(sliceAllowsAnother(INGEST, 1, last + 1)).toBe(false);
    // Every start it allows, at any time a call has reached, ends inside the lease
    // taken when the call began, before any renewal.
    for (let elapsed = 0; elapsed <= 2 * ADMIN_RUN_LEASE_MS; elapsed += 250)
      for (let started = 0; started <= 6; started += 1)
        if (started > 0 && sliceAllowsAnother(INGEST, started, elapsed))
          expect(
            elapsed + targetMs,
            `${started}@${elapsed}`,
          ).toBeLessThanOrEqual(ADMIN_RUN_LEASE_MS);
  });

  it("lets the call budget alone decide for every other op", () => {
    for (const op of ADMIN_OP_NAMES)
      if (op !== INGEST)
        expect(sliceAllowsAnother(op, 19, EXECUTE_BUDGET_MS * 10), op).toBe(
          true,
        );
  });
});
