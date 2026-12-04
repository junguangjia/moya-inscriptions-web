"use client";
import { MyReportingCases } from "../reporting/reporting-cases";
import { UserIdentity } from "../authors/user-identity";
import { useAuthReturn } from "../auth/auth-return";
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import type { ReactNode } from "react";
import { Icon } from "@moya/ui";
import type { DiscussionTarget, NotificationItem } from "@moya/contracts";
import { authorClient } from "../authors/author-data";
import { useAuthorAvatarSources } from "../authors/author-avatar-sources";
import { AuthorDialog } from "../authors/author-dialog";
import { MyComments } from "../authors/author-profile";
import { useAuthors } from "../authors/author-context";
import { CategoryIcon } from "../authors/message-category-icon";
import { MessageAvatar } from "../authors/message-avatar";
import { avatarThumbSrc } from "../media/profile-image";
import { useProductShell } from "../product-shell/product-shell";
import type { PrimaryDestination } from "../shell/primary-shell";
import { useNotifications } from "./notification-context";
import { NotificationRefresher } from "./notification-refresher";
import styles from "../authors/message-preview.module.css";
import triggerStyles from "../authors/message-center.module.css";
import local from "./notifications.module.css";

/** C supplies a stable adapter at the client composition boundary; no preview sender is imported here. */
export interface DirectMessagePanelAdapter {
  render: (props: {
    active: boolean;
    desktop?: boolean;
    onOpenProfile: (id: string) => void;
    onDepthChange: (depth: number) => void;
    backRequested: number;
    /**
     * parallel-community-integration-qa: the open conversation's participant
     * for this host's dialog header, as in the accepted chat (avatar beside
     * the nickname, no extra profile row). A stable setter; null clears it.
     */
    onTitleChange: (title: DirectMessageHeader | null) => void;
  }) => ReactNode;
  useUnreadConversationCount: () => number;
  /**
   * parallel-community-integration-qa: a pending entry request (for example a
   * profile's 私信 action) that should open this host on its direct-message
   * view. Returns an opaque token that changes per request, or null. The
   * adapter consumes the request itself once its panel is mounted.
   */
  useOpenRequest?: () => number | null;
}
export interface DirectMessageHeader {
  readonly label: string;
  readonly content: ReactNode;
}
const noOpenRequest = () => null;
const unavailableDM: DirectMessagePanelAdapter = {
  render: () => <p className={styles.empty}>私信尚未在此环境接入。</p>,
  useUnreadConversationCount: () => 0,
};
type View = "home" | "followers" | "reactions" | "comments" | "reports";
const labels = {
  home: "消息",
  followers: "粉丝",
  reactions: "赞和收藏",
  comments: "评论",
  reports: "举报与系统通知",
};

export function LiveMessageTrigger({
  directMessages = unavailableDM,
}: {
  directMessages?: DirectMessagePanelAdapter;
}) {
  const author = useAuthors();
  return (
    <AccountMessages
      key={author.viewer?.id ?? "guest"}
      directMessages={directMessages}
    />
  );
}
function AccountMessages({
  directMessages,
}: {
  directMessages: DirectMessagePanelAdapter;
}) {
  const author = useAuthors(),
    shell = useProductShell(),
    inbox = useNotifications();
  const dmUnread = directMessages.useUnreadConversationCount();
  const [open, setOpen] = useState(false),
    [keepDirectPanel, setKeepDirectPanel] = useState(false),
    [closeRequested, setCloseRequested] = useState(false),
    [view, setView] = useState<View>("home"),
    [followersPage, setFollowersPage] = useState(1),
    [commentTab, setCommentTab] = useState<"received" | "sent" | "mentions">(
      "received",
    ),
    [notice, setNotice] = useState(""),
    [dmDepth, setDmDepth] = useState(0),
    [dmBack, setDmBack] = useState(0),
    [dmTitle, setDmTitle] = useState<DirectMessageHeader | null>(null);
  const opener = useRef<HTMLButtonElement>(null),
    content = useRef<HTMLDivElement>(null),
    scroll = useRef(new Map<string, number>()),
    pending = useRef<DiscussionTarget | string | null>(null),
    returning = useRef<{
      kind: "content" | "profile" | "topic";
      opened: boolean;
      /** The destination this host lives in, when the target left it. */
      source?: PrimaryDestination;
    } | null>(null),
    frame = useRef<number | null>(null);
  const authReturn = useAuthReturn();
  const restoredAuthView = useRef(false);
  const authSnapshot = useRef({
    owner: author.viewer?.id ?? null,
    open,
    view,
    commentTab,
    positions: new Map<string, number>(),
  });
  authSnapshot.current = {
    owner: author.viewer?.id ?? null,
    open,
    view,
    commentTab,
    positions: new Map(scroll.current),
  };
  useEffect(() => {
    const destination =
      opener.current?.closest<HTMLElement>("[data-primary-destination]")
        ?.dataset.primaryDestination ?? "home";
    return authReturn?.register(
      `messages-live:${destination}`,
      () => authSnapshot.current,
    );
  }, [authReturn]);
  useEffect(() => {
    if (restoredAuthView.current || author.checking || author.sessionError)
      return;
    const destination =
      opener.current?.closest<HTMLElement>("[data-primary-destination]")
        ?.dataset.primaryDestination ?? "home";
    const saved = authReturn?.read(`messages-live:${destination}`) as
      typeof authSnapshot.current | undefined;
    restoredAuthView.current = true;
    if (!saved || saved.owner !== (author.viewer?.id ?? null)) return;
    scroll.current = new Map(saved.positions);
    setView(saved.view);
    setCommentTab(saved.commentTab);
    setOpen(saved.open);
    inbox.setFilter(
      saved.view === "reactions"
        ? "likes"
        : saved.view === "comments"
          ? saved.commentTab === "mentions"
            ? "mentions"
            : "comments"
          : "all",
    );
  }, [
    authReturn,
    author.checking,
    author.sessionError,
    author.viewer?.id,
    inbox.setFilter,
  ]);
  const confirmed = !author.checking && !author.sessionError && !!author.viewer;
  const incoming =
    view === "reactions" || (view === "comments" && commentTab !== "sent");
  const avatarSource = useAuthorAvatarSources(
    open && incoming && confirmed && inbox.page
      ? inbox.page.items.flatMap((item) => {
          const actor = item.actors[0];
          return item.available && actor ? [actor.id] : [];
        })
      : [],
  );
  // parallel-community-integration-qa: C's profile 私信 action stores an entry
  // request. The live host must open itself for it, as the scoped host did;
  // otherwise the request waits until the user opens 消息 by hand. Only the
  // visible host inside the active destination reacts (same guard as below).
  const useOpenRequest = directMessages.useOpenRequest ?? noOpenRequest;
  const openRequest = useOpenRequest();
  const handledOpenRequest = useRef<number | null>(null);
  const closingEntry = useRef<string | null>(null);
  const requestSource = useRef<{
    token: number;
    profileEntryId: string | null;
  } | null>(null);
  useEffect(() => {
    if (openRequest === null || handledOpenRequest.current === openRequest)
      return;
    if (requestSource.current?.token !== openRequest)
      requestSource.current = {
        token: openRequest,
        profileEntryId: shell.activeProfile?.entryId ?? null,
      };
    if (!confirmed) return;
    let frame = 0;
    let navigationAttempts = 0;
    const tryOpen = () => {
      frame = 0;
      if (handledOpenRequest.current === openRequest) return;
      const trigger = opener.current;
      if (!trigger) return;
      const host = trigger.closest<HTMLElement>("[data-primary-destination]");
      const activeHasHost = document.querySelector(
        '[data-primary-destination][data-active="true"] [data-live-message-trigger]',
      );
      const hostless =
        host?.dataset.primaryDestination === "home" && !activeHasHost;
      if (host && host.dataset.active !== "true" && !hostless) return;
      // The profile already requested Back. Wait for that transition before
      // closing the Detail/Topic it restores; only this destination's host
      // owns the request, so retained headers cannot advance history twice.
      if (
        shell.activeProfile &&
        shell.activeProfile.entryId === requestSource.current?.profileEntryId
      )
        return;
      const overlay = shell.activeProfile
        ? `profile:${shell.activeProfile.entryId}`
        : shell.activeContent
          ? `${shell.activeContent.type}:${shell.activeContent.id}`
          : shell.activeTopicId
            ? `topic:${shell.activeTopicId}`
            : null;
      if (overlay) {
        // A Thread post owns a local child entry under the same shell topic.
        // Its Back can change only that entry, with no shell render to wake us.
        const inTopic = overlay.startsWith("topic:");
        const history = window.history.state;
        if (
          inTopic &&
          (history?.kind !== "topic" || history.topicId !== shell.activeTopicId)
        )
          return;
        const topicDepth = inTopic
          ? (history.yoyiPreviewNavigation?.depth ?? 0)
          : 0;
        const entry = `${openRequest}:${overlay}:${topicDepth}`;
        if (closingEntry.current !== entry) {
          closingEntry.current = entry;
          window.history.back();
        }
        if (inTopic && ++navigationAttempts < 120)
          frame = requestAnimationFrame(tryOpen);
        return;
      }
      if (hostless) {
        shell.navigatePrimary("home");
        if (++navigationAttempts < 120) frame = requestAnimationFrame(tryOpen);
        return;
      }
      if (trigger.closest('[inert], [hidden], [aria-hidden="true"]')) {
        return;
      }
      handledOpenRequest.current = openRequest;
      observer.disconnect();
      returning.current = null;
      setView("home");
      setNotice("");
      setCloseRequested(false);
      setKeepDirectPanel(false);
      setOpen(true);
    };
    // Observe actual isolation changes instead of giving up after a fixed
    // number of frames while a history transition is still pending.
    const observer = new MutationObserver(() => {
      if (!frame) frame = requestAnimationFrame(tryOpen);
    });
    for (
      let ancestor: HTMLElement | null = opener.current;
      ancestor;
      ancestor = ancestor.parentElement
    ) {
      observer.observe(ancestor, {
        attributes: true,
        attributeFilter: ["inert", "hidden", "aria-hidden", "data-active"],
      });
    }
    tryOpen();
    return () => {
      observer.disconnect();
      if (frame) cancelAnimationFrame(frame);
    };
  }, [
    openRequest,
    confirmed,
    shell.activeProfile,
    shell.activeContent?.type,
    shell.activeContent?.id,
    shell.activeTopicId,
    shell.activeDestination,
    shell.navigatePrimary,
  ]);
  const entryOpened = useRef(false);
  useEffect(() => {
    if (entryOpened.current || author.checking) return;
    if (
      !opener.current ||
      opener.current.closest('[inert], [hidden], [aria-hidden="true"]')
    )
      return;
    entryOpened.current = true;
    const location = new URL(window.location.href);
    const requested = location.searchParams.get("notifications");
    if (
      requested !== "comments" &&
      requested !== "likes" &&
      requested !== "mentions"
    )
      return;
    // The shell retains hidden page headers. Only the active host consumes this entry.
    location.searchParams.delete("notifications");
    window.history.replaceState(window.history.state, "", location);
    setView(requested === "likes" ? "reactions" : "comments");
    setCommentTab(requested === "mentions" ? "mentions" : "received");
    inbox.setFilter(requested);
    setOpen(true);
  }, [author.checking, inbox.setFilter]);
  const confirmedRef = useRef(confirmed);
  confirmedRef.current = confirmed;
  useEffect(() => {
    confirmedRef.current = confirmed;
    return () => {
      confirmedRef.current = false;
    };
  }, []);
  const incomingCategory =
    view === "reactions"
      ? "likes"
      : commentTab === "mentions"
        ? "mentions"
        : "comments";
  const recipient = author.viewer?.id;
  useEffect(() => {
    // Session checks and reconnects of this account are not another entry.
    // The provider validates the confirmed account before starting a write.
    if (open && incoming && recipient) return inbox.visit(incomingCategory);
  }, [open, incoming, recipient, incomingCategory, inbox.visit]);
  const activity = confirmed ? (inbox.page?.unread.total ?? 0) : 0;
  const conversations =
    confirmed && Number.isFinite(dmUnread)
      ? Math.max(0, Math.floor(dmUnread))
      : 0;
  // parallel-community-integration-qa: an open conversation or start view
  // replaces the home content, as in the accepted chat. The categories and the
  // heading step aside while the panel stays mounted, and the panel fills the
  // body so its stream scrolls inside and its composer stays at the bottom.
  // The list keeps its own scroll position for Back.
  const directOpen = view === "home" && dmDepth > 0;
  const total = activity + conversations,
    location = `${view}:${commentTab}${directOpen ? ":direct" : ""}`;
  useEffect(
    () => () => {
      if (frame.current !== null) cancelAnimationFrame(frame.current);
    },
    [],
  );
  useLayoutEffect(() => {
    if (open && content.current)
      content.current.scrollTop = scroll.current.get(location) ?? 0;
  }, [open, location]);
  useEffect(() => {
    const target = returning.current;
    if (!target) return;
    const active =
      target.kind === "content"
        ? shell.activeContent
        : target.kind === "topic"
          ? shell.activeTopicId
          : shell.activeProfile;
    if (active) {
      target.opened = true;
      return;
    }
    // Opening a work from a profile hides the profile until the reader goes
    // Back. Wait for the shell to return to a primary page before reopening.
    if (
      !target.opened ||
      shell.activeContent ||
      shell.activeProfile ||
      shell.activeTopicId ||
      shell.activeEditor ||
      shell.activeFeedViewer ||
      shell.settingsOpen
    )
      return;
    returning.current = null;
    // Articles open in Discussion. Restore the destination that owns this
    // message dialog before opening it again.
    if (target.source && shell.activeDestination !== target.source)
      shell.navigatePrimary(target.source);
    setCloseRequested(false);
    setKeepDirectPanel(false);
    setOpen(true);
  }, [
    shell.activeContent,
    shell.activeDestination,
    shell.activeEditor,
    shell.activeFeedViewer,
    shell.activeProfile,
    shell.activeTopicId,
    shell.navigatePrimary,
    shell.settingsOpen,
  ]);
  const navigate = (target: DiscussionTarget | string) => {
    if (!confirmedRef.current) return;
    pending.current = target;
    setCloseRequested(true);
  };
  const select = (next: View) => {
    if (next === "followers") setFollowersPage(1);
    setView(next);
    setNotice("");
    inbox.setFilter(
      next === "reactions"
        ? "likes"
        : next === "comments"
          ? commentTab === "mentions"
            ? "mentions"
            : "comments"
          : "all",
    );
  };
  const openItem = async (item: NotificationItem) => {
    if (!item.available || !item.target || !confirmed) return;
    try {
      const target = item.target;
      if (item.commentId) await authorClient.locate(target, item.commentId, []);
      else if (target.type === "article")
        // An Article notification is always comment activity, so it always
        // carries a commentId. Without one there is nothing to resolve, and the
        // safe unavailable notice below is the truthful answer.
        throw new Error("Article notification without a comment");
      else await authorClient.card(target);
      if (!confirmedRef.current) return;
      await inbox.read(item.observation);
      if (!confirmedRef.current) return;
      if (item.commentId)
        author.cache.set("discussion-location", {
          target: item.target,
          id: item.commentId,
        });
      navigate(item.target);
    } catch {
      if (!confirmedRef.current) return;
      setNotice("原内容或评论已不可用");
      inbox.revalidate();
    }
  };
  return (
    <>
      <button
        ref={opener}
        type="button"
        className={triggerStyles.trigger}
        data-live-message-trigger=""
        aria-label={
          total
            ? `打开消息，${activity} 条未读动态，${conversations} 个未读私信会话`
            : "打开消息"
        }
        onClick={() => {
          returning.current = null;
          setView("home");
          inbox.setFilter("all");
          setCloseRequested(false);
          setKeepDirectPanel(false);
          setOpen(true);
          inbox.revalidate();
        }}
      >
        <Icon name="message" aria-hidden="true" />
        {total > 0 && (
          <span
            className={triggerStyles.badge}
            data-message-unread-badge=""
            aria-hidden="true"
          >
            {total > 99 ? "99+" : total}
          </span>
        )}
      </button>
      {(open || keepDirectPanel) && (
        <AuthorDialog
          active={open}
          title={directOpen && dmTitle ? dmTitle.label : labels[view]}
          titleContent={directOpen ? dmTitle?.content : undefined}
          className={styles.page}
          navigationDepth={view === "home" ? dmDepth : 1}
          onBack={() => {
            if (view === "home" && dmDepth > 0) setDmBack((value) => value + 1);
            else select("home");
          }}
          closeRequested={closeRequested}
          onClose={() => {
            setOpen(false);
            setCloseRequested(false);
            const target = pending.current;
            pending.current = null;
            // Visiting a participant's profile is an excursion from Messages.
            // Keep the selected conversation, loaded history and composer draft.
            setKeepDirectPanel(
              view === "home" &&
                typeof target === "string" &&
                confirmedRef.current,
            );
            if (target && confirmedRef.current)
              frame.current = requestAnimationFrame(() => {
                frame.current = null;
                if (!opener.current || !confirmedRef.current) {
                  setKeepDirectPanel(false);
                  return;
                }
                const element = opener.current;
                returning.current = {
                  kind:
                    typeof target === "string"
                      ? "profile"
                      : target.type === "article"
                        ? "topic"
                        : "content",
                  opened: false,
                  source: shell.activeDestination,
                };
                if (typeof target === "string")
                  shell.openProfile(target, element);
                else if (target.type === "article") {
                  // C renders a published Article as a topic overlay on the
                  // discussion destination, not as a Catalog/Work card. Switch
                  // first: openTopic refuses from any other destination.
                  const articleId = target.id;
                  shell.navigatePrimary("discussion");
                  frame.current = requestAnimationFrame(() => {
                    frame.current = null;
                    if (!confirmedRef.current) return;
                    shell.openTopic(articleId, element, 0);
                  });
                } else shell.openContent(target, element);
              });
          }}
        >
          <div
            ref={content}
            className={`${styles.content}${shell.desktop ? ` ${local.desktopHome}` : ""}${incoming && confirmed ? ` ${local.pullScroll}` : ""}${directOpen ? ` ${local.directOpen}` : ""}`}
            data-message-live=""
            data-message-view={view}
            onScroll={(event) =>
              scroll.current.set(location, event.currentTarget.scrollTop)
            }
          >
            {incoming && confirmed && (
              <NotificationRefresher
                key={location}
                scrollRef={content}
                loading={inbox.loading}
                onRefresh={inbox.refresh}
              />
            )}
            {/* parallel-community-integration-qa: revalidating the confirmed
                account (window focus, reconnect) is not an account switch, so
                the content — an open conversation and its draft — stays
                mounted; a different account remounts this host by its key and
                a revoked Session clears the viewer. */}
            {!author.viewer && author.checking ? (
              <p className={local.status} role="status">
                正在确认账户…
              </p>
            ) : !author.viewer && author.sessionError ? (
              <p className={local.status} role="alert">
                账户暂时不可用。
                <button onClick={() => void author.refresh()}>重试</button>
              </p>
            ) : !author.viewer ? (
              <p className={local.status}>
                <a href={author.signInHref}>登录后查看消息</a>
              </p>
            ) : (
              <>
                {author.sessionError && (
                  <p className={local.status} role="alert">
                    账户暂时不可用。
                    <button onClick={() => void author.refresh()}>重试</button>
                  </p>
                )}
                {notice && (
                  <p className={local.status} role="status">
                    {notice}
                  </p>
                )}
                {view === "home" && (
                  <>
                    {!directOpen && (
                      <nav className={styles.categories} aria-label="消息分类">
                        {(
                          [
                            "followers",
                            "reactions",
                            "comments",
                            "reports",
                          ] as const
                        ).map((kind) => {
                          const count =
                            kind === "reactions"
                              ? (inbox.page?.unread.likes ?? 0)
                              : kind === "comments"
                                ? (inbox.page?.unread.comments ?? 0) +
                                  (inbox.page?.unread.mentions ?? 0)
                                : 0;
                          return (
                            <button
                              type="button"
                              key={kind}
                              aria-label={`${labels[kind]}${count ? `，${count} 条未读动态` : ""}`}
                              onClick={() => select(kind)}
                            >
                              <span
                                className={styles.categoryIcon}
                                data-kind={kind}
                              >
                                <CategoryIcon kind={kind} />
                                {count > 0 && (
                                  <span
                                    className={styles.categoryBadge}
                                    aria-hidden="true"
                                  >
                                    {count > 99 ? "99+" : count}
                                  </span>
                                )}
                              </span>
                            </button>
                          );
                        })}
                      </nav>
                    )}
                    {!directOpen && (
                      <div className={styles.listHeading}>
                        <h3>私信</h3>
                      </div>
                    )}
                    <div className={local.directRegion}>
                      {directMessages.render({
                        active: open,
                        desktop: shell.desktop,
                        onOpenProfile: navigate,
                        onDepthChange: setDmDepth,
                        backRequested: dmBack,
                        onTitleChange: setDmTitle,
                      })}
                    </div>
                    {!directOpen && inbox.error && (
                      <p className={local.status} role="alert">
                        {inbox.error}{" "}
                        <button onClick={inbox.refresh}>重试</button>
                      </p>
                    )}
                  </>
                )}
                {view === "reports" && (
                  <MyReportingCases initialTab="notices" />
                )}
                {view === "followers" && (
                  <Followers
                    id={author.viewer.id}
                    page={followersPage}
                    onPageChange={setFollowersPage}
                    onOpen={navigate}
                  />
                )}
                {view === "comments" && (
                  <div
                    className={styles.commentTabs}
                    role="tablist"
                    aria-label="评论消息"
                  >
                    {(["received", "sent", "mentions"] as const).map((tab) => (
                      <button
                        type="button"
                        key={tab}
                        role="tab"
                        aria-selected={tab === commentTab}
                        onClick={() => {
                          setCommentTab(tab);
                          inbox.setFilter(
                            tab === "mentions" ? "mentions" : "comments",
                          );
                        }}
                      >
                        {tab === "received"
                          ? "收到的评论"
                          : tab === "sent"
                            ? "发出的评论"
                            : "提到我"}
                      </button>
                    ))}
                  </div>
                )}
                {view === "comments" && commentTab === "sent" ? (
                  <MyComments
                    entryId={`notifications-${author.viewer.id}`}
                    onOpenContent={navigate}
                  />
                ) : (
                  (view === "reactions" || view === "comments") && (
                    <>
                      {view === "reactions" && (
                        <p className={local.status}>
                          这里显示收到的赞；收藏不会产生通知。
                        </p>
                      )}
                      {inbox.loading && !inbox.page && (
                        <p className={local.status} role="status">
                          正在加载消息…
                        </p>
                      )}
                      {inbox.error && (
                        <p className={local.status} role="alert">
                          {inbox.error}{" "}
                          <button onClick={inbox.refresh}>重试</button>
                        </p>
                      )}
                      {inbox.page && (
                        <>
                          {inbox.page.items.length === 0 && (
                            <p className={styles.empty}>暂无消息</p>
                          )}
                          <ul className={styles.comments}>
                            {inbox.page.items.map((item) => (
                              <li key={item.id} data-notification-id={item.id}>
                                {item.available ? (
                                  <>
                                    <button
                                      className={styles.commentAvatar}
                                      type="button"
                                      aria-label={`打开${item.actors[0]?.displayName ?? "用户"}的主页`}
                                      onClick={() => {
                                        if (item.actors[0])
                                          navigate(item.actors[0].id);
                                      }}
                                    >
                                      <MessageAvatar
                                        name={item.actors[0]?.displayName}
                                        small
                                        src={
                                          item.actors[0]
                                            ? avatarSource(item.actors[0].id)
                                            : null
                                        }
                                      />
                                    </button>
                                    <div className={styles.commentBody}>
                                      <button
                                        type="button"
                                        className={styles.commentTarget}
                                        onClick={() => void openItem(item)}
                                      >
                                        <span className={local.itemHeading}>
                                          <span className={local.identity}>
                                            <strong>
                                              {item.actors.map(
                                                (actor, index) => (
                                                  <span key={actor.id}>
                                                    {index > 0 && "、"}
                                                    <UserIdentity
                                                      name={actor.displayName}
                                                      studioName={
                                                        actor.studioName
                                                      }
                                                    />
                                                  </span>
                                                ),
                                              )}
                                              {item.actorCount >
                                              item.actors.length
                                                ? ` 等 ${item.actorCount} 人`
                                                : ""}
                                            </strong>
                                            <span className={styles.secondary}>
                                              {item.reason === "like"
                                                ? "赞了你的内容"
                                                : item.reason === "reply"
                                                  ? "回复了你"
                                                  : item.reason === "mention"
                                                    ? "提到了你"
                                                    : "评论了你的作品"}
                                            </span>
                                          </span>
                                          <time
                                            className={local.timestamp}
                                            dateTime={item.createdAt}
                                          >
                                            <span>
                                              {new Date(
                                                item.createdAt,
                                              ).toLocaleDateString("zh-CN")}
                                            </span>
                                            <span>
                                              {new Date(
                                                item.createdAt,
                                              ).toLocaleTimeString("zh-CN", {
                                                hour12: false,
                                              })}
                                            </span>
                                          </time>
                                        </span>
                                        <span className={local.itemPreview}>
                                          <span className={styles.commentText}>
                                            {item.text}
                                          </span>
                                          {item.unread && (
                                            <span
                                              className={local.unreadDot}
                                              role="img"
                                              aria-label="未读"
                                              data-notification-unread=""
                                            />
                                          )}
                                        </span>
                                        <span className={styles.workReference}>
                                          <Icon
                                            name="message"
                                            aria-hidden="true"
                                          />
                                          查看原内容
                                          {item.commentId ? "与评论" : ""}
                                        </span>
                                      </button>
                                    </div>
                                  </>
                                ) : (
                                  <p className={styles.unavailableComment}>
                                    原内容或评论已不可用
                                  </p>
                                )}
                              </li>
                            ))}
                          </ul>
                          {inbox.page.nextCursor &&
                            inbox.page.items.length < 200 && (
                              <div className={local.tools}>
                                <button
                                  type="button"
                                  disabled={inbox.loading}
                                  onClick={inbox.more}
                                >
                                  加载更多
                                </button>
                              </div>
                            )}
                          {inbox.page.items.length >= 200 && (
                            <p className={local.status}>
                              已显示本次浏览的 200 条消息。刷新可查看最新消息。
                            </p>
                          )}
                        </>
                      )}
                    </>
                  )
                )}
              </>
            )}
          </div>
        </AuthorDialog>
      )}
    </>
  );
}
function Followers({
  id,
  page,
  onPageChange,
  onOpen,
}: {
  id: string;
  page: number;
  onPageChange: (page: number) => void;
  onOpen: (id: string) => void;
}) {
  const [result, setResult] = useState<Awaited<
      ReturnType<typeof authorClient.people>
    > | null>(null),
    [error, setError] = useState(false),
    [retry, setRetry] = useState(0);
  useEffect(() => {
    let active = true;
    setError(false);
    setResult(null);
    void authorClient
      .people(id, "followers", page)
      .then((value) => {
        if (active) setResult(value);
      })
      .catch(() => {
        if (active) setError(true);
      });
    return () => {
      active = false;
    };
  }, [id, page, retry]);
  if (error)
    return (
      <p className={local.status} role="alert">
        粉丝列表暂时不可用。
        <button onClick={() => setRetry((n) => n + 1)}>重试</button>
      </p>
    );
  if (!result)
    return (
      <p className={local.status} role="status">
        正在加载…
      </p>
    );
  return (
    <>
      <ul className={styles.peopleList}>
        {result.items.map((person) => (
          <li key={person.id}>
            <button
              className={styles.personLink}
              onClick={() => onOpen(person.id)}
            >
              <MessageAvatar
                name={person.displayName}
                src={avatarThumbSrc(person.avatar)}
              />
              <span>
                <strong>
                  <UserIdentity
                    name={person.displayName}
                    studioName={person.studioName}
                  />
                </strong>
                <span className={styles.secondary}>@{person.handle}</span>
              </span>
            </button>
          </li>
        ))}
      </ul>
      {!result.items.length && <p className={styles.empty}>暂无粉丝</p>}
      <div className={local.tools}>
        {page > 1 && (
          <button onClick={() => onPageChange(page - 1)}>上一页</button>
        )}
        {page * result.pageSize < result.total && (
          <button onClick={() => onPageChange(page + 1)}>下一页</button>
        )}
      </div>
    </>
  );
}
