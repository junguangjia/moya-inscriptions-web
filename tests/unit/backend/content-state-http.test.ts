import {
  createBackendApplication,
  createBackendServer,
  startServer,
  stopServer,
} from "@moya/backend-runtime";
import {
  contentStateSchema,
  developmentSessionSchema,
} from "@moya/contracts/schemas";
import { afterEach, describe, expect, it, vi } from "vitest";

import {
  fixtureUsers,
  InMemoryCommunityIdentityPort,
} from "./community-identity-fixture.js";

import type { AuthorCommunityPort, CommunityDiscoveryPort } from "@moya/api";
import type { Server } from "node:http";

const servers = new Set<Server>();

const fixture = async (authors: Partial<AuthorCommunityPort> = {}) => {
  const isPublished = vi.fn(async () => true);
  const state = vi.fn(async () => ({
    favorite: false,
    liked: false,
    favoriteCount: 4,
    likeCount: 7,
    commentCount: 3,
  }));
  const server = createBackendServer(
    createBackendApplication({
      nodeEnv: "development",
      communityIdentityPort: new InMemoryCommunityIdentityPort(),
      authorCommunityPort: authors as AuthorCommunityPort,
      catalogPublicationPort: {
        isPublished,
        readTitle: async () => "Test catalog",
      },
      discoveryPort: { state } as unknown as CommunityDiscoveryPort,
    }),
  );
  servers.add(server);
  const address = await startServer(server, { host: "127.0.0.1", port: 0 });
  const baseUrl = `http://${address.address}:${address.port}`;
  return {
    baseUrl,
    stateUrl: `${baseUrl}/v1/community/content/catalog/catalog-test/state`,
    isPublished,
    state,
  };
};

afterEach(async () => {
  await Promise.all(
    [...servers].map(async (server) => {
      await stopServer(server);
      servers.delete(server);
    }),
  );
});

describe("Profile read projections", () => {
  it("keeps full reads by default and validates the opt-in view before querying", async () => {
    const id = "user-" + "a".repeat(32);
    const badge = {
      id,
      displayName: "公开作者",
      handle: "test-author",
      avatar: null,
      following: false,
    };
    const page = { items: [], page: 1, pageSize: 12, total: 0 };
    const readAuthorBadge = vi.fn(async () => badge);
    const listWorkCards = vi.fn(async () => page);
    const listWorks = vi.fn(async () => page);
    const f = await fixture({ readAuthorBadge, listWorkCards, listWorks });
    const path = f.baseUrl + "/v1/community/authors/" + id;
    const request = await fetch(path + "?view=badge");
    expect(request.status).toBe(200);
    expect(request.headers.get("cache-control")).toBe("private, no-store");
    expect(await request.json()).toEqual(badge);
    expect(readAuthorBadge).toHaveBeenCalledWith(id, null);
    const cards = await fetch(path + "/works?page=1&pageSize=12&view=cards");
    expect(await cards.json()).toEqual(page);
    expect(listWorkCards).toHaveBeenCalledWith(
      id,
      null,
      expect.objectContaining({ page: 1, pageSize: 12 }),
    );
    expect(listWorks).not.toHaveBeenCalled();
    expect((await fetch(path + "/works?page=1&pageSize=12")).status).toBe(200);
    for (const suffix of [
      "?view=cards",
      "?view=badge&page=1",
      "?view=badge&view=badge",
      "/works?view=badge",
      "/works?view=cards&view=cards",
      "/works?view=cards&search=abc",
      "/works?view=cards&page=1&page=2",
      "/works?view=cards&pageSize=55",
      "/followers?view=cards",
    ]) {
      expect((await fetch(path + suffix)).status, suffix).toBe(422);
    }
    expect(readAuthorBadge).toHaveBeenCalledTimes(1);
    expect(listWorkCards).toHaveBeenCalledTimes(1);
    expect(listWorks).toHaveBeenCalledTimes(1);
  });

  it("checks only work access before counting an interaction, without assembling a work", async () => {
    const id = "work-" + "a".repeat(32);
    const readWorkAccess = vi.fn(async () => ({
      available: true,
      canEdit: false,
    }));
    const readWork = vi.fn(async (): Promise<never> => {
      throw new Error("Unexpected full read");
    });
    const f = await fixture({ readWork, readWorkAccess });
    const path = f.baseUrl + "/v1/community/content/work/" + id + "/state";
    expect((await fetch(path)).status).toBe(200);
    expect(readWorkAccess).toHaveBeenCalledWith(id, null);
    readWorkAccess.mockResolvedValueOnce({ available: false, canEdit: true });
    expect((await fetch(path)).status).toBe(404);
    expect(f.state).toHaveBeenCalledTimes(1);
    expect(readWork).not.toHaveBeenCalled();
  });
});

describe("Content state reads", () => {
  it("lets a guest read aggregate totals only after content access is verified", async () => {
    const f = await fixture();
    const response = await fetch(f.stateUrl);
    expect(response.status).toBe(200);
    expect(f.isPublished).toHaveBeenCalledWith("catalog-test");
    expect(f.state).toHaveBeenCalledWith(
      { type: "catalog", id: "catalog-test" },
      null,
    );
    expect(f.isPublished.mock.invocationCallOrder[0]).toBeLessThan(
      f.state.mock.invocationCallOrder[0]!,
    );
    expect(response.headers.get("cache-control")).toBe("private, no-store");
    expect(response.headers.get("vary")).toBe("Authorization");
    expect(contentStateSchema.parse(await response.json())).toEqual({
      favorite: false,
      liked: false,
      favoriteCount: 4,
      likeCount: 7,
      commentCount: 3,
    });
  });

  it("personalizes a supplied valid session", async () => {
    const f = await fixture();
    const signedIn = await fetch(`${f.baseUrl}/v1/development/sign-in`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ handle: fixtureUsers.active.handle }),
    });
    expect(signedIn.status).toBe(201);
    const session = developmentSessionSchema.parse(await signedIn.json());
    f.state.mockResolvedValueOnce({
      favorite: true,
      liked: true,
      favoriteCount: 4,
      likeCount: 7,
      commentCount: 3,
    });
    const response = await fetch(f.stateUrl, {
      headers: { authorization: `Bearer ${session.token}` },
    });
    expect(response.status).toBe(200);
    expect(f.state).toHaveBeenCalledWith(
      { type: "catalog", id: "catalog-test" },
      fixtureUsers.active.id,
    );
    expect(contentStateSchema.parse(await response.json())).toEqual({
      favorite: true,
      liked: true,
      favoriteCount: 4,
      likeCount: 7,
      commentCount: 3,
    });
  });

  it("does not query totals for unavailable content", async () => {
    const f = await fixture();
    f.isPublished.mockResolvedValueOnce(false);
    const response = await fetch(f.stateUrl);
    expect(response.status).toBe(404);
    expect(f.isPublished).toHaveBeenCalledWith("catalog-test");
    expect(f.state).not.toHaveBeenCalled();
  });

  it("continues to reject malformed supplied credentials and malformed counts", async () => {
    const f = await fixture();
    const response = await fetch(f.stateUrl, {
      headers: { authorization: "SYNTHETIC_INVALID_AUTHORIZATION" },
    });
    expect(response.status).toBe(401);
    expect(f.isPublished).not.toHaveBeenCalled();
    expect(f.state).not.toHaveBeenCalled();
    expect(
      contentStateSchema.safeParse({
        favorite: false,
        liked: false,
        favoriteCount: -1,
        likeCount: 0,
      }).success,
    ).toBe(false);
    expect(
      contentStateSchema.safeParse({ favorite: false, liked: false }).success,
    ).toBe(false);
  });
});
