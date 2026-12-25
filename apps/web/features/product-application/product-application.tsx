"use client";

import { FeedColophon } from "../authors/feed-colophon";

import { useCallback, useMemo, useRef, useState } from "react";

import { LiveCommentSection } from "../comments/live-comment-section";
import { AuthorProvider, useAuthors } from "../authors/author-context";
import {
  AuthorProfileOverlay,
  AuthorProfilePage,
} from "../authors/author-profile";
import { DiscoveryFeed, FilteredInscriptions } from "../authors/discovery-feed";
import { DiscussionSection } from "../authors/discussion-section";
import {
  DetailActions,
  loadWorkDetail,
  peekWorkDetail,
} from "../authors/work-detail";
import { LiveCatalogCards } from "../authors/live-catalog-cards";
import { LiveTimeline } from "../home/timeline/live-timeline";
import {
  ActiveHomeFeedProvider,
  createActiveHomeFeed,
} from "../home/active-home-feed";
import "../authors/author-styles.css";
import { T02pProductPreview } from "../product-preview/t02p-product-preview";
import { CreateWorkAction } from "../publishing/create-action";
import { PublishingEntryProvider } from "../publishing/publishing-entry";
import { PublishingProvider } from "../publishing/publishing-provider";
import { ArticleCreateEntry } from "../editorial-content/article-authoring/article-create-entry";
import { ArticleAvailability } from "../editorial-content/article-authoring/article-availability";
import { ArticleAuthoringHost } from "../editorial-content/article-authoring/article-host";
import { ThreadProposalProvider } from "../threads/thread-proposal-provider";
import { renderEditorOverlay } from "../publishing/ui/editor/editor-overlay";
import { EditorSessionProvider } from "../publishing/ui/editor/editor-session-provider";
import { NotificationProvider } from "../notifications/notification-context";
import { MessageTrigger } from "../authors/message-center";
import { DirectMessageEntryProvider } from "../messages";
import { useProductShell } from "../product-shell/product-shell";
import { CatalogSearchHeaderAction } from "../search/catalog-search";
import { resolveBrowseOnlySession } from "../shell/browse-only";
import { useAuthReturn, useAuthReturnView } from "../auth/auth-return";
import { ProductSettingsHost } from "../settings/product-settings-host";

import type { CommunityCommentSurface } from "./community-comment-surface";
import type { ContentIdentity } from "@moya/contracts";
import type {
  BrowseOnlyPolicy,
  WideScreenBrowseOnlyHint,
} from "../shell/browse-only";
import type { T02pProductPreviewProps } from "../product-preview/t02p-product-preview";

export interface ProductApplicationProps extends Pick<
  T02pProductPreviewProps,
  | "initialHomeFeed"
  | "initialPlatform"
  | "initialTopicId"
  | "developmentDiscussion"
  | "navigationAction"
  | "productUtility"
  | "states"
> {
  /**
   * The live comment section composed through the frozen seam (amendment
   * section 6); null keeps the accepted Detail without a comment section.
   */
  readonly comments: CommunityCommentSurface | null;
  /**
   * Formal business composition; the clean Catalog preview keeps its data.
   * With comments, it replaces `navigationAction` with the publishing plus and
   * puts Search in the headers, so it must render inside
   * `CatalogSearchProvider`.
   */
  readonly authorCommunity?: boolean;
  /** Presentation input until the notification service is connected; never synthesized. */
  readonly messageUnreadCount?: number;
  readonly liveNotifications?: boolean;
  readonly articleAuthoring?: boolean;
  /**
   * Legacy explicit presentation policy for compatibility callers. #260 retires
   * its activation at the Formal boundary; device size never hides entries.
   */
  readonly wideScreenBrowseOnly?: WideScreenBrowseOnlyHint;
}

/**
 * The accepted Product application — Home, Browse, Search, Detail and Viewer —
 * with Catalog comments over the real comment client. A Client Component so
 * the render-prop seam is created on the client, while the Server pages decide
 * with plain data whether comments are composed at all.
 */
export const ProductApplication = ({
  comments,
  authorCommunity = false,
  messageUnreadCount = 0,
  liveNotifications = false,
  articleAuthoring = false,
  wideScreenBrowseOnly,
  ...preview
}: ProductApplicationProps) =>
  comments === null || !authorCommunity ? (
    <T02pProductPreview
      {...preview}
      {...(comments === null
        ? {}
        : {
            renderCommentSection: (catalogId: string) => (
              <LiveCommentSection
                catalogId={catalogId}
                key={catalogId}
                signInHref={comments.signInHref}
              />
            ),
            renderColophon: (target: ContentIdentity, title: string) => (
              <AuthorProvider signInHref={comments.signInHref}>
                <FeedColophon
                  target={target}
                  title={title}
                  presentation="detail"
                />
              </AuthorProvider>
            ),
          })}
    />
  ) : (
    <AuthorProvider signInHref={comments.signInHref}>
      <NotificationProvider enabled={liveNotifications}>
        <DirectMessageEntryProvider>
          <AuthorProduct
            preview={preview}
            unreadCount={messageUnreadCount}
            liveNotifications={liveNotifications}
            articleAuthoring={articleAuthoring}
            wideScreenBrowseOnly={wideScreenBrowseOnly}
          />
        </DirectMessageEntryProvider>
      </NotificationProvider>
    </AuthorProvider>
  );

const AuthorProduct = ({
  preview,
  unreadCount,
  liveNotifications,
  articleAuthoring,
  wideScreenBrowseOnly,
}: {
  preview: Omit<
    ProductApplicationProps,
    | "comments"
    | "authorCommunity"
    | "messageUnreadCount"
    | "liveNotifications"
    | "articleAuthoring"
    | "wideScreenBrowseOnly"
  >;
  unreadCount: number;
  liveNotifications: boolean;
  articleAuthoring: boolean;
  wideScreenBrowseOnly: WideScreenBrowseOnlyHint | undefined;
}) => {
  const author = useAuthors();
  const authReturn = useAuthReturn();
  const settingsCapture = useRef({ open: false });
  const restoredSettings = useAuthReturnView<{ open: boolean }>(
    "product-settings-open",
    () => settingsCapture.current,
  );
  const [settingsOpen, setSettingsOpen] = useState(
    restoredSettings?.open === true,
  );
  settingsCapture.current = { open: settingsOpen };
  const [settingsOpener, setSettingsOpener] = useState<HTMLElement | null>(
    null,
  );
  const openSettings = useCallback((opener?: HTMLElement) => {
    setSettingsOpener(opener ?? null);
    setSettingsOpen(true);
  }, []);
  const departSettings = useCallback(() => {
    authReturn?.consumeView("product-settings-open", restoredSettings);
  }, [authReturn, restoredSettings]);
  const closeSettings = useCallback(() => {
    departSettings();
    setSettingsOpen(false);
  }, [departSettings]);
  const session =
    wideScreenBrowseOnly === undefined
      ? undefined
      : resolveBrowseOnlySession({
          viewer: author.viewer !== null,
          checking: author.checking,
          sessionError: author.sessionError,
          sessionHint: wideScreenBrowseOnly.sessionHint,
        });
  // One object per session state, so the shell's effects see a stable policy.
  const browseOnlyPolicy = useMemo<BrowseOnlyPolicy | undefined>(
    () => (session === undefined ? undefined : { session }),
    [session],
  );
  // #390 r2 D2: the Home feed the dock action and the editor read. HomeScreen
  // reports each commit into it, so a feed switch re-renders only those
  // readers. Same default as the preview's.
  const [homeFeed] = useState(() =>
    createActiveHomeFeed(preview.initialHomeFeed ?? "discover"),
  );
  return (
    // Uploads and the editor session live above every page and overlay (U01).
    <ArticleAvailability enabled={articleAuthoring}>
      <PublishingProvider>
        <EditorSessionProvider>
          <LiveCatalogCards>
            {" "}
            <PublishingEntryProvider>
              <ActiveHomeFeedProvider value={homeFeed}>
                {/* #390 r2 M-3: the 提出话题 proposal outlives the dock entry,
                    which the navigation remounts across the wide layout. */}
                <ThreadProposalProvider>
                  <T02pProductPreview
                    {...preview}
                    onHomeFeedChange={homeFeed.set}
                    {...(browseOnlyPolicy === undefined
                      ? {}
                      : { browseOnlyPolicy })}
                    detailScopeKey={author.viewer?.id ?? "guest"}
                    liveThreads
                    // Publishing takes the one dock action; Search moves to the headers.
                    navigationAction={
                      articleAuthoring ? (
                        <ArticleCreateEntry />
                      ) : (
                        <CreateWorkAction />
                      )
                    }
                    articleEditorEnabled={articleAuthoring}
                    renderEditorOverlay={(target, controls) =>
                      target.type === "article-list" ||
                      target.type === "article-draft" ? (
                        articleAuthoring ? (
                          <ArticleAuthoringHost
                            target={target}
                            controls={controls}
                          />
                        ) : null
                      ) : (
                        renderEditorOverlay(target, controls)
                      )
                    }
                    renderProfileOverlay={(properties) => (
                      <AuthorProfileOverlay
                        {...properties}
                        onOpenSettings={openSettings}
                      />
                    )}
                    workDetailLoader={loadWorkDetail}
                    workDetailPeek={peekWorkDetail}
                    renderDiscussion={(target) => (
                      <DiscussionSection
                        target={target}
                        key={`${target.type}:${target.id}`}
                      />
                    )}
                    renderColophon={(target, title) => (
                      <FeedColophon
                        target={target}
                        title={title}
                        presentation="detail"
                        consumeLocation
                        authReturnSlot={`detail-colophon:${target.type}:${target.id}`}
                      />
                    )}
                    renderDetailActions={(detail) => (
                      <DetailActions detail={detail} />
                    )}
                    renderDiscover={(active) => (
                      <DiscoveryFeed kind="all" active={active} />
                    )}
                    renderInscriptions={(active) => (
                      <FilteredInscriptions active={active} />
                    )}
                    renderCalligraphy={(active, all) => (
                      <DiscoveryFeed kind="calligraphy" active={active}>
                        {all}
                      </DiscoveryFeed>
                    )}
                    renderTimeline={(active) => (
                      <LiveTimeline
                        active={active}
                        start={preview.states.home.timelineStart}
                      />
                    )}
                    settingsHost={
                      <ProductSettingsHost
                        open={settingsOpen}
                        onOpen={openSettings}
                        onClose={closeSettings}
                        initialOpener={settingsOpener}
                        onDeparture={departSettings}
                      />
                    }
                    userPage={<UserPage onOpenSettings={openSettings} />}
                    headerStart={<CatalogSearchHeaderAction />}
                    headerEnd={
                      <MessageTrigger
                        liveNotifications={liveNotifications}
                        developmentPreview={
                          preview.developmentDiscussion ?? false
                        }
                        unreadCount={unreadCount}
                      />
                    }
                  />
                </ThreadProposalProvider>
              </ActiveHomeFeedProvider>
            </PublishingEntryProvider>
          </LiveCatalogCards>
        </EditorSessionProvider>
      </PublishingProvider>
    </ArticleAvailability>
  );
};

const UserPage = ({
  onOpenSettings,
}: {
  onOpenSettings: (opener?: HTMLElement) => void;
}) => {
  const shell = useProductShell();
  return (
    <AuthorProfilePage
      onBack={() => shell.navigatePrimary("home")}
      headerStart={<CatalogSearchHeaderAction />}
      onOpenSettings={onOpenSettings}
    />
  );
};
