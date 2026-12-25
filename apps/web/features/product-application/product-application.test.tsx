import { renderToStaticMarkup } from "react-dom/server";
import { beforeEach, describe, expect, it, vi } from "vitest";

import { ProductApplication } from "./product-application";
import { DiscoveryFeed, FilteredInscriptions } from "../authors/discovery-feed";
import { MessageTrigger } from "../authors/message-center";
import { DiscussionSection } from "../authors/discussion-section";
import { LiveTimeline } from "../home/timeline/live-timeline";
import { loadWorkDetail, peekWorkDetail } from "../authors/work-detail";
import { ArticleCreateEntry } from "../editorial-content/article-authoring/article-create-entry";
import { CreateWorkAction } from "../publishing/create-action";
import { ProductSettingsHost } from "../settings/product-settings-host";
import { renderEditorOverlay } from "../publishing/ui/editor/editor-overlay";
import {
  CatalogSearchHeaderAction,
  CatalogSearchNavigationAction,
} from "../search/catalog-search";

import type { ReactElement } from "react";

import type { T02pProductPreviewProps } from "../product-preview/t02p-product-preview";
import type { HomeFeed } from "../home/home-feed";

const { previewMock, providersMock, feedMock, proposalMock, homeFeedReport } =
  vi.hoisted(() => ({
    previewMock: vi.fn(),
    providersMock: vi.fn(),
    /** The Home feed a reader inside the preview sees (#390 r2 D2). */
    feedMock: vi.fn(),
    /** The Thread proposal a reader inside the preview sees (#390 r2 M-3). */
    proposalMock: vi.fn(),
    /** A feed the double reports through `onHomeFeedChange` before reading. */
    homeFeedReport: { current: null as HomeFeed | null },
  }));

vi.mock("../product-preview/t02p-product-preview", async () => {
  const { useUploadSession } =
    await import("../publishing/publishing-provider");
  const { useEditorSessionRegistry } =
    await import("../publishing/ui/editor/editor-session-provider");
  const { useActiveHomeFeed } = await import("../home/active-home-feed");
  const { useThreadProposalState } =
    await import("../threads/thread-proposal-provider");
  return {
    T02pProductPreview: (props: T02pProductPreviewProps) => {
      previewMock(props);
      // HomeScreen reports its feed on mount; a static render runs no effect,
      // so the double reports before it reads, as a reader inside would.
      if (homeFeedReport.current !== null) {
        props.onHomeFeedChange?.(homeFeedReport.current);
      }
      feedMock(useActiveHomeFeed());
      proposalMock(useThreadProposalState());
      // Whether the shell (and so the editor overlay) renders inside the
      // publishing runtime and the editor session registry.
      let inside = true;
      try {
        useUploadSession();
        useEditorSessionRegistry();
      } catch {
        inside = false;
      }
      providersMock(inside);
      return <div data-clean-product-preview="" />;
    },
  };
});

const states = {
  identity: "states",
} as unknown as T02pProductPreviewProps["states"];
const lastPreviewProps = () =>
  previewMock.mock.calls.at(-1)?.[0] as T02pProductPreviewProps;

beforeEach(() => {
  previewMock.mockReset();
  providersMock.mockReset();
  feedMock.mockReset();
  proposalMock.mockReset();
  homeFeedReport.current = null;
});

describe("ProductApplication", () => {
  it("shares one complete settings host with the primary profile entry", () => {
    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/login" }}
        authorCommunity
        initialPlatform="pc"
        states={states}
        productUtility={<span data-existing-utility="" />}
      />,
    );
    const props = lastPreviewProps();
    const host = props.settingsHost as ReactElement<{
      onOpen: () => void;
      open: boolean;
    }>;
    expect(host.type).toBe(ProductSettingsHost);
    const user = props.userPage as ReactElement<{ onOpenSettings: () => void }>;
    expect(user.props.onOpenSettings).toBe(host.props.onOpen);
    expect(host.props.open).toBe(false);
    expect((props.productUtility as ReactElement).type).toBe("span");
  });
  it("keeps the accepted Detail without a comment section when comments are not composed", () => {
    const markup = renderToStaticMarkup(
      <ProductApplication
        comments={null}
        initialHomeFeed="timeline"
        initialPlatform="phone"
        initialTopicId="topic-one"
        states={states}
      />,
    );
    expect(markup).toContain("data-clean-product-preview");
    expect(lastPreviewProps()).toEqual({
      initialHomeFeed: "timeline",
      initialPlatform: "phone",
      initialTopicId: "topic-one",
      states,
    });
    expect(lastPreviewProps()).not.toHaveProperty("renderCommentSection");
  });

  it("composes typed Phase 4 discussion and author surfaces only when Development is enabled", () => {
    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/dev/community" }}
        authorCommunity
        initialPlatform="pc"
        states={states}
      />,
    );
    const { renderDiscussion, renderProfileOverlay, workDetailLoader } =
      lastPreviewProps();
    expect(renderDiscussion).toBeTypeOf("function");
    const section = renderDiscussion?.({
      type: "catalog",
      id: "catalog-one",
    }) as {
      key: string | null;
      props: Record<string, unknown>;
      type: unknown;
    };
    expect(renderProfileOverlay).toBeTypeOf("function");
    expect(workDetailLoader).toBeTypeOf("function");
    expect(section.type).toBe(DiscussionSection);
    expect(section.key).toBe("catalog:catalog-one");
    expect(section.props).toEqual({
      target: { type: "catalog", id: "catalog-one" },
    });
  });

  it("gives the work Detail its loader and the peek of known works", () => {
    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/dev/community" }}
        authorCommunity
        initialPlatform="phone"
        states={states}
      />,
    );
    const { workDetailLoader, workDetailPeek } = lastPreviewProps();
    expect(workDetailLoader).toBe(loadWorkDetail);
    expect(workDetailPeek).toBe(peekWorkDetail);
  });

  it("gives the author composition the plus dock action, header Search, and the editor seam", () => {
    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/dev/community" }}
        authorCommunity
        messageUnreadCount={105}
        initialPlatform="phone"
        navigationAction={<CatalogSearchNavigationAction />}
        states={
          {
            ...states,
            home: { identity: "home" },
          } as unknown as T02pProductPreviewProps["states"]
        }
      />,
    );
    const props = lastPreviewProps();
    const element = (node: unknown) =>
      node as ReactElement<{
        headerStart?: unknown;
      }>;
    expect(element(props.navigationAction).type).toBe(CreateWorkAction);
    const controls = {
      backButtonRef: { current: null },
      close: vi.fn(),
      completeWith: vi.fn(),
      replaceTarget: vi.fn(),
      registerLeaveGuard: vi.fn(() => () => undefined),
    };
    const workTarget = { type: "new" } as const;
    expect(props.renderEditorOverlay?.(workTarget, controls)).toEqual(
      renderEditorOverlay(workTarget, controls),
    );
    expect(
      props.renderEditorOverlay?.({ type: "article-list" }, controls),
    ).toBeNull();
    // Live Threads read the providers this composition mounts.
    expect(props.liveThreads).toBe(true);
    // Uploads and editor sessions live above the shell, not inside the overlay.
    expect(providersMock).toHaveBeenLastCalledWith(true);
    expect(element(props.headerStart).type).toBe(CatalogSearchHeaderAction);
    expect(element(props.headerEnd).type).toBe(MessageTrigger);
    expect(
      (props.headerEnd as ReactElement<{ unreadCount: number }>).props
        .unreadCount,
    ).toBe(105);
    expect(props.userPage).toBeDefined();
    for (const active of [true, false]) {
      const discover = props.renderDiscover?.(active) as ReactElement<{
        active: boolean;
        kind: string;
      }>;
      const inscriptions = props.renderInscriptions?.(active) as ReactElement<{
        active: boolean;
      }>;
      expect(discover.type).toBe(DiscoveryFeed);
      expect(discover.props).toEqual({ kind: "all", active });
      expect(inscriptions.type).toBe(FilteredInscriptions);
      expect(inscriptions.props).toEqual({ active });
      const all = <div />;
      const books = props.renderCalligraphy?.(active, all) as ReactElement;
      expect(books.type).toBe(DiscoveryFeed);
      expect(books.props).toEqual({
        kind: "calligraphy",
        active,
        children: all,
      });
    }
  });

  it("hands the timeline what the page brought of it", () => {
    const timelineStart = { manifest: { version: "", parts: [] }, entries: [] };
    for (const home of [{ timelineStart }, {}]) {
      renderToStaticMarkup(
        <ProductApplication
          comments={{ signInHref: "/dev/community" }}
          authorCommunity
          initialPlatform="phone"
          states={{ home } as unknown as T02pProductPreviewProps["states"]}
        />,
      );
      const timeline = lastPreviewProps().renderTimeline?.(
        true,
      ) as ReactElement;
      expect(timeline.type).toBe(LiveTimeline);
      expect(timeline.props).toEqual({
        active: true,
        start: home.timelineStart,
      });
    }
  });

  it("keeps the Search dock action and no editor outside the author composition", () => {
    const navigationAction = <CatalogSearchNavigationAction />;
    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/dev/community" }}
        initialPlatform="phone"
        navigationAction={navigationAction}
        states={states}
      />,
    );
    expect(lastPreviewProps().navigationAction).toBe(navigationAction);
    expect(lastPreviewProps()).not.toHaveProperty("renderEditorOverlay");
    expect(lastPreviewProps()).not.toHaveProperty("headerStart");
    expect(lastPreviewProps()).not.toHaveProperty("liveThreads");
    expect(providersMock).toHaveBeenLastCalledWith(false);
  });
});

describe("ProductApplication active Home feed (#390 r2 D2)", () => {
  it("gives the author composition a feed store that HomeScreen's report changes", () => {
    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/dev/community" }}
        authorCommunity
        articleAuthoring
        initialHomeFeed="timeline"
        initialPlatform="phone"
        states={states}
      />,
    );
    expect(lastPreviewProps().onHomeFeedChange).toBeTypeOf("function");
    expect(lastPreviewProps().initialHomeFeed).toBe("timeline");
    expect(feedMock).toHaveBeenLastCalledWith("timeline");

    // The store the provider exposes is the one `onHomeFeedChange` writes.
    homeFeedReport.current = "inscriptions";
    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/dev/community" }}
        authorCommunity
        articleAuthoring
        initialHomeFeed="timeline"
        initialPlatform="phone"
        states={states}
      />,
    );
    expect(feedMock).toHaveBeenLastCalledWith("inscriptions");
  });

  it("starts the store on the preview's default feed and keeps it with articles off", () => {
    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/dev/community" }}
        authorCommunity
        initialPlatform="pc"
        states={states}
      />,
    );
    expect(lastPreviewProps()).not.toHaveProperty("initialHomeFeed");
    expect(lastPreviewProps().onHomeFeedChange).toBeTypeOf("function");
    expect(feedMock).toHaveBeenLastCalledWith("discover");

    homeFeedReport.current = "timeline";
    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/dev/community" }}
        authorCommunity
        initialPlatform="pc"
        states={states}
      />,
    );
    expect(feedMock).toHaveBeenLastCalledWith("timeline");
  });

  it("gives the clean preview and the comments-only composition no store", () => {
    homeFeedReport.current = "timeline";
    renderToStaticMarkup(
      <ProductApplication
        comments={null}
        initialHomeFeed="timeline"
        initialPlatform="phone"
        states={states}
      />,
    );
    expect(lastPreviewProps()).not.toHaveProperty("onHomeFeedChange");
    expect(feedMock).toHaveBeenLastCalledWith(null);

    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/login" }}
        initialHomeFeed="timeline"
        initialPlatform="phone"
        states={states}
      />,
    );
    expect(lastPreviewProps()).not.toHaveProperty("onHomeFeedChange");
    expect(feedMock).toHaveBeenLastCalledWith(null);
  });
});

describe("ProductApplication Thread proposal (#390 r2 M-3)", () => {
  it("holds one proposal above the dock entry in the author composition", () => {
    for (const articleAuthoring of [true, false]) {
      renderToStaticMarkup(
        <ProductApplication
          comments={{ signInHref: "/dev/community" }}
          authorCommunity
          articleAuthoring={articleAuthoring}
          initialPlatform="pc"
          states={states}
        />,
      );
      // The navigation remounts the entry across the wide layout; the
      // proposal lives above it, around the whole preview.
      expect((lastPreviewProps().navigationAction as ReactElement).type).toBe(
        articleAuthoring ? ArticleCreateEntry : CreateWorkAction,
      );
      expect(proposalMock).toHaveBeenLastCalledWith(
        expect.objectContaining({
          retrying: false,
          submitting: false,
          dirty: false,
          notice: null,
        }),
      );
    }
  });

  it("gives the clean preview and the comments-only composition none", () => {
    renderToStaticMarkup(
      <ProductApplication
        comments={null}
        initialPlatform="phone"
        states={states}
      />,
    );
    expect(proposalMock).toHaveBeenLastCalledWith(null);
    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/login" }}
        initialPlatform="phone"
        states={states}
      />,
    );
    expect(proposalMock).toHaveBeenLastCalledWith(null);
  });
});

describe("ProductApplication wide-screen browse-only (pc-browse-only-v1)", () => {
  it("never forwards the hint outside the author composition", () => {
    renderToStaticMarkup(
      <ProductApplication
        comments={null}
        initialHomeFeed="timeline"
        initialPlatform="pc"
        initialTopicId={null}
        states={states}
        wideScreenBrowseOnly={{ sessionHint: false }}
      />,
    );
    expect(lastPreviewProps()).toEqual({
      initialHomeFeed: "timeline",
      initialPlatform: "pc",
      initialTopicId: null,
      states,
    });

    // Comments without the author community: still no policy.
    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/login" }}
        initialPlatform="pc"
        states={states}
        wideScreenBrowseOnly={{ sessionHint: false }}
      />,
    );
    expect(lastPreviewProps()).toEqual({
      initialPlatform: "pc",
      renderCommentSection: expect.any(Function),
      renderColophon: expect.any(Function),
      states,
    });
  });

  it.each([
    // No session cookie: no account from the first render.
    [false, false],
    // A session cookie: undecided until /me answers.
    [true, null],
  ] as const)(
    "gives the shell a cookie hint %s as the session %s",
    (sessionHint, session) => {
      renderToStaticMarkup(
        <ProductApplication
          comments={{ signInHref: "/login" }}
          authorCommunity
          initialPlatform="pc"
          states={states}
          wideScreenBrowseOnly={{ sessionHint }}
        />,
      );
      expect(lastPreviewProps().browseOnlyPolicy).toEqual({ session });
      expect(lastPreviewProps()).not.toHaveProperty("wideScreenBrowseOnly");
    },
  );

  it("gives the shell no policy without the hint", () => {
    renderToStaticMarkup(
      <ProductApplication
        comments={{ signInHref: "/login" }}
        authorCommunity
        initialPlatform="pc"
        states={states}
      />,
    );
    expect(lastPreviewProps()).not.toHaveProperty("browseOnlyPolicy");
    expect(lastPreviewProps()).not.toHaveProperty("wideScreenBrowseOnly");
  });
});
