import { describe, expect, it, vi } from "vitest";
import type { APIRequestContext } from "@playwright/test";

vi.mock("@playwright/test", async () => ({
  expect: (await import("vitest")).expect,
  test: {
    info: () => ({ project: { use: { baseURL: "http://127.0.0.1:37430" } } }),
  },
}));

const { prepareFormalRoutes } =
  await import("../e2e/support/prepare-formal-routes");
const { readPagingWebPort } = await import("../e2e/support/e2e-ports");

/** A compiled route's answer: the part asked for exists nowhere. */
const compiledStatus = (url: string) =>
  url.endsWith("/timeline/parts/none") ? 404 : 200;

describe("owned Formal route preparation", () => {
  it("reuses only successful compilation and checks the anonymous identity on every call", async () => {
    const get = vi.fn(async (url: string, options: { timeout: number }) => {
      expect(options).toEqual({ timeout: 0 });
      return {
        status: () => (url.endsWith("/me") ? 401 : compiledStatus(url)),
      };
    });
    const request = { get } as unknown as APIRequestContext;
    await prepareFormalRoutes(request, "http://127.0.0.1:39801");
    expect(get).toHaveBeenCalledTimes(10);
    // Both routes of the timeline's reads, whichever the page then needs.
    expect(get.mock.calls.map(([url]) => url)).toEqual(
      expect.arrayContaining([
        "http://127.0.0.1:39801/api/community/timeline/manifest",
        "http://127.0.0.1:39801/api/community/timeline/parts/none",
      ]),
    );
    await prepareFormalRoutes(request, "http://127.0.0.1:39801");
    expect(get).toHaveBeenCalledTimes(11);
    expect(get.mock.calls.at(-1)![0]).toBe(
      "http://127.0.0.1:39801/api/community/me",
    );
    await prepareFormalRoutes(request, "http://127.0.0.1:39802");
    expect(get).toHaveBeenCalledTimes(21);
  });

  it("does not retain a failed preparation or conceal a later non-guest response", async () => {
    let compiled = false;
    let guest = true;
    const get = vi.fn(async (url: string) => ({
      status: () =>
        url.endsWith("/me")
          ? guest
            ? 401
            : 200
          : compiled
            ? compiledStatus(url)
            : 503,
    }));
    const request = { get } as unknown as APIRequestContext;
    await expect(
      prepareFormalRoutes(request, "http://127.0.0.1:39803"),
    ).rejects.toThrow();
    compiled = true;
    await prepareFormalRoutes(request, "http://127.0.0.1:39803");
    expect(get).toHaveBeenCalledTimes(19);
    guest = false;
    await expect(
      prepareFormalRoutes(request, "http://127.0.0.1:39803"),
    ).rejects.toThrow();
  });

  it("refuses expired preparation and colliding paging service ports", async () => {
    const get = vi.fn();
    await expect(
      prepareFormalRoutes(
        { get } as unknown as APIRequestContext,
        "http://127.0.0.1:39804",
        Date.now() - 1,
      ),
    ).rejects.toThrow("deadline expired");
    expect(get).not.toHaveBeenCalled();
    expect(readPagingWebPort({})).toBe(3210);
    expect(() =>
      readPagingWebPort({ MOYA_E2E_PAGING_WEB_PORT: "3100" }),
    ).toThrow("separate");
    expect(() =>
      readPagingWebPort({ MOYA_E2E_PAGING_WEB_PORT: "3101" }),
    ).toThrow("separate");
    expect(() =>
      readPagingWebPort({ MOYA_E2E_PAGING_WEB_PORT: "invalid" }),
    ).toThrow("integer");
  });
});
