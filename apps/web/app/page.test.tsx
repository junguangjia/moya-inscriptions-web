import { Fragment } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const {
  loadProductionProductStatesMock,
  readFormalRequestContextMock,
  readVisitorAccessMock,
  productApplicationMock,
} = vi.hoisted(() => ({
  loadProductionProductStatesMock: vi.fn(),
  readFormalRequestContextMock: vi.fn(),
  readVisitorAccessMock: vi.fn(),
  productApplicationMock: vi.fn(),
}));

vi.mock("./product-access", () => ({
  readVisitorAccess: readVisitorAccessMock,
}));

vi.mock(
  "../features/product-application/load-production-product-states",
  () => ({ loadProductionProductStates: loadProductionProductStatesMock }),
);
vi.mock("./formal-request-context", () => ({
  readFormalRequestContext: readFormalRequestContextMock,
}));
vi.mock("../features/product-application/product-application", () => ({
  ProductApplication: (props: unknown) => {
    productApplicationMock(props);
    return <div data-formal-product-application="" />;
  },
}));

import FormalPage from "./page";
import { AndroidOpenInAppProvider } from "../features/product-shell/android-open-in-app";
import { ProductAnalytics } from "../features/analytics/product-analytics";
import {
  CatalogSearch,
  CatalogSearchNavigationAction,
} from "../features/search/catalog-search";

const states = { identity: "production-states", home: {} };
const productUtility = expect.objectContaining({
  type: Fragment,
  props: expect.objectContaining({
    children: [
      expect.objectContaining({ type: CatalogSearch }),
      expect.objectContaining({
        type: ProductAnalytics,
        props: { enabled: false },
      }),
    ],
  }),
});

beforeEach(() => {
  loadProductionProductStatesMock.mockReset();
  readFormalRequestContextMock.mockReset();
  productApplicationMock.mockReset();
  readVisitorAccessMock.mockReset();
  // Public mode: the Backend grants every visitor, with or without a session.
  readVisitorAccessMock.mockResolvedValue({
    state: "granted",
    closedBeta: false,
    token: undefined,
  });
  loadProductionProductStatesMock.mockResolvedValue(states);
  readFormalRequestContextMock.mockResolvedValue({
    initialPlatform: "tablet",
  });
});

afterEach(() => vi.unstubAllEnvs());

describe("FormalPage", () => {
  it("renders the accepted Product application with Production state only", async () => {
    const markup = renderToStaticMarkup(await FormalPage({}));

    expect(markup).toContain("data-formal-product-application");
    expect(productApplicationMock.mock.calls[0]?.[0]).not.toHaveProperty(
      "quickActions",
    );
    expect(readFormalRequestContextMock).toHaveBeenCalledExactlyOnceWith({
      androidAppLinks: true,
    });
    expect(loadProductionProductStatesMock).toHaveBeenCalledOnce();
    expect(loadProductionProductStatesMock).toHaveBeenCalledWith(undefined);
    expect(markup).not.toContain("data-product-access");
    // Outside the Development runtime no comment section is composed.
    expect(productApplicationMock.mock.calls[0]?.[0]).toEqual({
      comments: null,
      authorCommunity: false,
      initialHomeFeed: "discover",
      initialPlatform: "tablet",
      initialTopicId: null,
      navigationAction: expect.objectContaining({
        type: CatalogSearchNavigationAction,
      }),
      productUtility,
      states,
    });
    expect(productApplicationMock.mock.calls[0]?.[0]).not.toHaveProperty(
      "inscriptionUtility",
    );
  });

  it("passes the admitted host to the Android link provider", async () => {
    readFormalRequestContextMock.mockResolvedValue({
      initialPlatform: "phone",
      androidAppLinkHost: "archive.example",
    });
    const page = await FormalPage({});
    expect(page.type).toBe(AndroidOpenInAppProvider);
    expect(page.props).toMatchObject({ host: "archive.example" });
  });

  it("composes real business features in Production while retaining Development-only fixtures", async () => {
    vi.stubEnv("NODE_ENV", "development");
    vi.stubEnv("NEXT_PUBLIC_MOYA_DISCUSSION_PREVIEW", "true");
    renderToStaticMarkup(await FormalPage({}));
    expect(productApplicationMock.mock.calls[0]?.[0]).toMatchObject({
      comments: { signInHref: "/login" },
      authorCommunity: true,
      developmentDiscussion: true,
      liveNotifications: true,
    });

    productApplicationMock.mockReset();
    vi.stubEnv("NODE_ENV", "production");
    renderToStaticMarkup(await FormalPage({}));
    expect(productApplicationMock.mock.calls[0]?.[0]).toMatchObject({
      comments: { signInHref: "/login" },
      authorCommunity: true,
      liveNotifications: true,
      articleAuthoring: true,
    });
    expect(productApplicationMock.mock.calls[0]?.[0]).not.toHaveProperty(
      "developmentDiscussion",
    );
  });

  it.each(["discover", "timeline", "inscriptions", "calligraphy"] as const)(
    "accepts the Home %s feed query",
    async (feed) => {
      renderToStaticMarkup(
        await FormalPage({ searchParams: Promise.resolve({ feed }) }),
      );

      expect(productApplicationMock.mock.calls[0]?.[0]).toMatchObject({
        initialHomeFeed: feed,
        initialTopicId: null,
      });
    },
  );

  it("opens the timeline from a link shared before it replaced 附近", async () => {
    renderToStaticMarkup(
      await FormalPage({ searchParams: Promise.resolve({ feed: "nearby" }) }),
    );

    expect(productApplicationMock.mock.calls[0]?.[0]).toMatchObject({
      initialHomeFeed: "timeline",
      initialTopicId: null,
    });
  });

  it.each(["topics", ["topics"]])(
    "falls back retired or invalid feed input %j to Discover",
    async (feed) => {
      renderToStaticMarkup(
        await FormalPage({
          searchParams: Promise.resolve({ feed }),
        }),
      );

      expect(productApplicationMock.mock.calls[0]?.[0]).toMatchObject({
        initialHomeFeed: "discover",
        initialTopicId: null,
      });
    },
  );

  it.each([
    [{ feed: "timeline" }, true],
    [{ feed: "timeline", year: "720" }, true],
    [{ feed: "nearby" }, true],
    [{ feed: "discover" }, false],
    [{}, false],
  ])(
    "has the browser ask early for the timeline's parts when it opens on them: %j %s",
    async (query, early) => {
      const ids = ["a", "b"].map((digit) => digit.repeat(32));
      const parts = ids.map((id) => ({ id, fromYear: 0, entries: 1 }));
      loadProductionProductStatesMock.mockResolvedValue({
        home: { timelineStart: { manifest: { parts }, entries: [] } },
      });
      const markup = renderToStaticMarkup(
        await FormalPage({ searchParams: Promise.resolve(query) }),
      );
      expect(markup.match(/<link[^>]*rel="preload"[^>]*>/gu) ?? []).toEqual(
        early
          ? ids.map(
              (id) =>
                `<link as="fetch" crossorigin="anonymous" fetchPriority="low" href="/api/community/timeline/parts/${id}" rel="preload"/>`,
            )
          : [],
      );
    },
  );

  it("hands a bounded topic to Discussion without changing the remembered Home feed", async () => {
    renderToStaticMarkup(
      await FormalPage({
        searchParams: Promise.resolve({ feed: "timeline", topic: "topic-one" }),
      }),
    );

    expect(productApplicationMock.mock.calls[0]?.[0]).toMatchObject({
      initialHomeFeed: "timeline",
      initialTopicId: "topic-one",
    });
  });

  it("ignores invalid topic and page-unowned Product History inputs", async () => {
    renderToStaticMarkup(
      await FormalPage({
        searchParams: Promise.resolve({
          catalogId: "catalog-one",
          feed: "timeline",
          image: "media-one",
          topic: "x".repeat(161),
        }),
      }),
    );

    expect(productApplicationMock.mock.calls[0]?.[0]).toEqual({
      comments: null,
      authorCommunity: false,
      initialHomeFeed: "timeline",
      initialPlatform: "tablet",
      initialTopicId: null,
      navigationAction: expect.objectContaining({
        type: CatalogSearchNavigationAction,
      }),
      productUtility,
      states,
    });
  });

  it.each([
    [{ state: "sign_in_required" }, "网站施工中", "登录"],
    [
      {
        state: "restricted",
        account: { displayName: "访碑者", handle: "member-04" },
      },
      "网站施工中",
      "退出登录",
    ],
    [{ state: "unavailable" }, "暂时无法访问", "重试"],
  ] as const)(
    "renders only the notice for $0.state and loads no product data",
    async (access, title, action) => {
      readVisitorAccessMock.mockResolvedValue(access);

      const markup = renderToStaticMarkup(
        await FormalPage({
          searchParams: Promise.resolve({ catalogId: "catalog-one" }),
        }),
      );

      expect(markup).toContain(`data-product-access="${access.state}"`);
      expect(markup).toContain(title);
      expect(markup).toContain(action);
      expect(markup).toContain('content="noindex"');
      expect(markup).not.toContain("data-formal-product-application");
      expect(loadProductionProductStatesMock).not.toHaveBeenCalled();
      expect(readFormalRequestContextMock).not.toHaveBeenCalled();
      expect(productApplicationMock).not.toHaveBeenCalled();
    },
  );

  it("names the refused account to its owner and nothing else", async () => {
    readVisitorAccessMock.mockResolvedValue({
      state: "restricted",
      account: { displayName: "访碑者", handle: "member-04" },
    });
    const named = renderToStaticMarkup(await FormalPage({}));
    expect(named).toContain("访碑者");
    expect(named).toContain("member-04");

    readVisitorAccessMock.mockResolvedValue({
      state: "restricted",
      account: null,
    });
    expect(renderToStaticMarkup(await FormalPage({}))).not.toContain(
      "当前账号：",
    );
  });

  it("offers sign-in through the existing login page with a return destination", async () => {
    readVisitorAccessMock.mockResolvedValue({ state: "sign_in_required" });
    const markup = renderToStaticMarkup(await FormalPage({}));
    expect(markup).toContain('action="/login"');
    expect(markup).toContain('name="return"');
  });

  it("loads the product with the approved visitor's session in a closed beta", async () => {
    // A synthetic stand-in with the opaque session shape; not a credential.
    const visitorSession = "s".repeat(43);
    readVisitorAccessMock.mockResolvedValue({
      state: "granted",
      closedBeta: true,
      token: visitorSession,
    });

    const markup = renderToStaticMarkup(await FormalPage({}));

    expect(markup).toContain("data-formal-product-application");
    expect(loadProductionProductStatesMock).toHaveBeenCalledWith(
      visitorSession,
    );
  });
});

describe("FormalPage complete product on every device (#260)", () => {
  // A synthetic stand-in with the opaque session shape; not a credential.
  const visitorSession = "s".repeat(43);
  const lastProps = () =>
    productApplicationMock.mock.calls.at(-1)?.[0] as Record<string, unknown>;
  const render = async () => renderToStaticMarkup(await FormalPage({}));

  beforeEach(() => {
    vi.stubEnv("NODE_ENV", "production");
    vi.stubEnv("MOYA_WIDE_SCREEN_BROWSE_ONLY", undefined);
  });

  it("does not apply a device-only feature restriction by default", async () => {
    await render();
    expect(lastProps()).toMatchObject({
      authorCommunity: true,
      liveNotifications: true,
      articleAuthoring: true,
    });
    expect(lastProps()).not.toHaveProperty("wideScreenBrowseOnly");
  });

  it("keeps the session on the server without a presentation restriction", async () => {
    readVisitorAccessMock.mockResolvedValue({
      state: "granted",
      closedBeta: false,
      token: visitorSession,
    });
    await render();
    expect(lastProps()).not.toHaveProperty("wideScreenBrowseOnly");
    expect(JSON.stringify(lastProps())).not.toContain(visitorSession);
    expect(loadProductionProductStatesMock).toHaveBeenCalledWith(
      visitorSession,
    );
  });

  it("keeps the closed beta's sign-in reachable", async () => {
    for (const token of [undefined, visitorSession]) {
      readVisitorAccessMock.mockResolvedValue({
        state: "granted",
        closedBeta: true,
        token,
      });
      await render();
      expect(lastProps()).toMatchObject({ authorCommunity: true });
      expect(lastProps()).not.toHaveProperty("wideScreenBrowseOnly");
    }
  });

  it.each(["off", "false", "0"])(
    "is absent when switched %s, read on every request",
    async (value) => {
      vi.stubEnv("MOYA_WIDE_SCREEN_BROWSE_ONLY", value);
      await render();
      expect(lastProps()).toMatchObject({ authorCommunity: true });
      expect(lastProps()).not.toHaveProperty("wideScreenBrowseOnly");

      vi.stubEnv("MOYA_WIDE_SCREEN_BROWSE_ONLY", "on");
      await render();
      expect(lastProps()).not.toHaveProperty("wideScreenBrowseOnly");

      vi.stubEnv("MOYA_WIDE_SCREEN_BROWSE_ONLY", value);
      await render();
      expect(lastProps()).not.toHaveProperty("wideScreenBrowseOnly");
    },
  );

  it("keeps Development features available too", async () => {
    vi.stubEnv("NODE_ENV", "development");
    await render();
    expect(lastProps()).not.toHaveProperty("wideScreenBrowseOnly");
  });

  it("never reaches the composition without the community surface", async () => {
    vi.stubEnv("NODE_ENV", "test");
    for (const token of [undefined, visitorSession]) {
      readVisitorAccessMock.mockResolvedValue({
        state: "granted",
        closedBeta: false,
        token,
      });
      await render();
      expect(lastProps()).toMatchObject({
        authorCommunity: false,
        comments: null,
      });
      expect(lastProps()).not.toHaveProperty("wideScreenBrowseOnly");
      expect(lastProps()).not.toHaveProperty("liveNotifications");
    }
  });
});
