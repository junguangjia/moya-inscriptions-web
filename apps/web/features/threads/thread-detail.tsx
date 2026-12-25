"use client";
import { ReportMenu } from "../reporting/report-actions";
import { UserIdentity } from "../authors/user-identity";
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import type { ReactNode, RefObject } from "react";
import { Icon } from "@moya/ui";
import type { UserWork, WorkMedia } from "@moya/contracts";
import { useAuthors } from "../authors/author-context";
import { MEDIA_SIZES, responsiveImage } from "../media/responsive-media";
import { recordOwnWorkAudience } from "../authors/own-work-audience";
import { usePublishingEntry } from "../publishing/publishing-entry";
import { useSubmission } from "../publishing/publishing-provider";
import { Heat } from "../discussion-preview/discussion-icons";
import { PostReader } from "../discussion-preview/article-reader";
import { usePreviewNavigationHistory } from "../shell/use-preview-navigation-history";
import styles from "../discussion-preview/discussion-preview.module.css";
import detailStyles from "./thread-detail.module.css";
import homeStyles from "../home/home-screen.module.css";
import { formatEditorialTime } from "../editorial-content/format-time";
import { authorClient } from "./thread-data";
import { useThread, useThreadPosts } from "./use-threads";
import { AndroidOpenInApp } from "../product-shell/android-open-in-app";

/**
 * A post image: inline candidates up to the display anchor and its size
 * reserved. Both post layouts letterbox (contain), so no placeholder colour.
 */
const PostImage = ({
  media,
  alt,
  sizes,
}: {
  media: WorkMedia;
  alt: string;
  sizes: (media: WorkMedia) => string;
}) => {
  const image = responsiveImage(media, sizes(media));
  return (
    <img
      src={image.src}
      srcSet={image.srcSet}
      sizes={image.sizes}
      alt={alt}
      loading="lazy"
      decoding="async"
      width={media.width}
      height={media.height}
    />
  );
};

const PostCard = ({
  work,
  onOpen,
}: {
  work: UserWork;
  onOpen: (opener: HTMLElement) => void;
}) => (
  <div className={styles.postCard} data-thread-post={work.id}>
    <span className={styles.postAuthor}>
      <span className={styles.avatar} aria-hidden="true">
        {work.authorName.slice(0, 1)}
      </span>
      <strong>
        <UserIdentity
          name={work.authorName}
          studioName={work.authorStudioName}
        />
      </strong>
      {work.firstPublishedAt && (
        <time dateTime={work.firstPublishedAt}>
          {formatEditorialTime(work.firstPublishedAt)}
        </time>
      )}
    </span>
    <button
      type="button"
      className={styles.postRead}
      onClick={(event) => onOpen(event.currentTarget)}
      aria-label={`阅读${work.authorName}的帖子`}
    >
      <span className={styles.postExcerpt}>
        {work.title && <strong>{work.title}</strong>}
        {work.text}
      </span>
      {work.media.length > 0 && (
        <span className={styles.postThumbnails}>
          {work.media.slice(0, 3).map((media) => (
            <PostImage
              key={media.id}
              media={media}
              alt=""
              sizes={MEDIA_SIZES.threadThumbnail}
            />
          ))}
          {work.media.length > 3 && <span>+{work.media.length - 3}</span>}
        </span>
      )}
      <span className={styles.postMeta}>
        <span>展开阅读 →</span>
      </span>
    </button>
  </div>
);

/**
 * One post read inside its Thread, with the Work's live discussion below
 * (none in browse-only).
 */
const ThreadPost = ({
  work,
  threadTitle,
  comments,
  commentsHidden = false,
}: {
  work: UserWork;
  threadTitle: string;
  comments?: ReactNode;
  commentsHidden?: boolean;
}) => (
  <PostReader
    id={work.id}
    {...(commentsHidden ? { commentsHidden } : { comments })}
    onOpenProfile={() => {}}
  >
    <article className={styles.article} data-thread-post-detail={work.id}>
      <p className={styles.eyebrow}>参与话题</p>
      <h2 className={styles.postTopicTitle}>{threadTitle}</h2>
      <p className={styles.byline}>
        <UserIdentity
          name={work.authorName}
          studioName={work.authorStudioName}
        />
        {work.firstPublishedAt &&
          ` · ${formatEditorialTime(work.firstPublishedAt)}`}
      </p>
      {work.title && (
        <p className={styles.postText}>
          <strong>{work.title}</strong>
        </p>
      )}
      {work.text && <div className={styles.postText}>{work.text}</div>}
      {work.media.length > 0 && (
        <div className={styles.postGallery}>
          {work.media.map((media) => (
            <PostImage
              key={media.id}
              media={media}
              alt={`${work.authorName}分享的图片`}
              sizes={MEDIA_SIZES.threadGallery}
            />
          ))}
        </div>
      )}
    </article>
  </PostReader>
);

/** The collapsed description shows this many lines (the shared clamp). */
const DESCRIPTION_LINES = 3;
/** Past this length a description offers 展开 (the existing threshold). */
const DESCRIPTION_CHARACTERS = 95;

/**
 * The text-only guess, used only while the paragraph has no layout box (a
 * test DOM, or not displayed), when the clamp clips nothing: by length, or
 * because a member's 说明 has more lines than the clamp shows.
 */
const descriptionMayOverflow = (description: string): boolean =>
  description.length > DESCRIPTION_CHARACTERS ||
  description.split("\n").length > DESCRIPTION_LINES;

/**
 * Whether the collapsed paragraph hides text, counting typed line breaks and
 * wrapped lines alike; null while it has no layout box.
 */
const clampHidesText = (node: HTMLElement): boolean | null =>
  node.clientHeight === 0 ? null : node.scrollHeight > node.clientHeight + 1;

/**
 * Measures the collapsed 说明 itself: before it paints, again when its size
 * changes (a narrower column wraps more) and when its text changes. While it
 * is expanded the clamp is off, so the last answer stands.
 */
const useDescriptionOverflow = (
  node: HTMLElement | null,
  text: string,
  expanded: boolean,
): boolean | null => {
  const [overflow, setOverflow] = useState<boolean | null>(null);
  useLayoutEffect(() => {
    if (node === null || expanded) return;
    const measure = () => setOverflow(clampHidesText(node));
    measure();
    if (typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(measure);
    observer.observe(node);
    return () => observer.disconnect();
  }, [node, text, expanded]);
  return overflow;
};

/**
 * One Thread: its description, ranking facts and its posts (Works), plus the
 * 参与话题 entry that opens the existing publishing editor in thread mode.
 * Opening records the server-observed read marker for a signed-in reader.
 *
 * As in the accepted discussion preview, a post opens inside the Thread as a
 * 帖子 page with its comments; header Back or browser Back (a swipe) returns
 * to the Thread at its scroll position (Owner acceptance 2026-09-26).
 *
 * Browse-only (pc-browse-only-v1) reads posts without comments and without
 * the 参与话题 entry.
 */
export function ThreadDetail({
  id,
  backButtonRef,
  covered = false,
  commentsHidden = false,
  onClose,
  onOpened,
  onUnavailable,
  renderComments,
}: {
  id: string;
  backButtonRef: RefObject<HTMLButtonElement | null>;
  /** The shell is showing a profile or a work above this Thread. */
  covered?: boolean;
  /** Browse-only: no comments, no 参与话题 entry. */
  commentsHidden?: boolean;
  onClose: () => void;
  onOpened?: (id: string) => void;
  /** Reports a canonical missing source; the composing shell owns recovery. */
  onUnavailable?: () => void;
  /** The live discussion of a post's Work. */
  renderComments?: (workId: string) => ReactNode;
}) {
  const author = useAuthors();
  const viewer = author.viewer?.id ?? null;
  // The open post keeps its Thread title, so a Thread reload never replaces
  // the post page (or its comment draft) with the Thread's loading state.
  const [openedPost, setPost] = useState<
    | { viewer: string | null; work: UserWork; threadTitle: string }
    | "unavailable"
    | null
  >(null);
  const post =
    openedPost && openedPost !== "unavailable" && openedPost.viewer === viewer
      ? openedPost
      : null;
  // Keep the child history entry, but discard the previous viewer's Work
  // snapshot. Calling Back still reveals the Thread list for the new viewer.
  if (openedPost && openedPost !== "unavailable" && !post)
    setPost("unavailable");
  const readingPost = openedPost !== null;
  const detailScroll = useRef<HTMLDivElement>(null);
  const parentScroll = useRef(0);
  const navigation = usePreviewNavigationHistory({
    depth: readingPost ? 1 : 0,
    letShellRestoreParent: covered,
    onBack: () => setPost(null),
  });
  useLayoutEffect(() => {
    if (!readingPost && detailScroll.current)
      detailScroll.current.scrollTop = parentScroll.current;
    backButtonRef.current?.focus({ preventScroll: true });
  }, [readingPost, backButtonRef]);
  const { openEditor, checking } = usePublishingEntry();
  const submission = useSubmission();
  const [revision, setRevision] = useState(0);
  const thread = useThread(id);
  // Kept here, with the measurement, so a post opened and closed returns to
  // the same layout (and scroll position). The paragraph is held in state:
  // it mounts again on that return and when the Thread reloads.
  const [expanded, setExpanded] = useState(false);
  const [everExpanded, setEverExpanded] = useState(false);
  const [descriptionNode, setDescriptionNode] =
    useState<HTMLParagraphElement | null>(null);
  const description =
    thread.state.state === "populated" ? thread.state.thread.description : "";
  const descriptionOverflow = useDescriptionOverflow(
    descriptionNode,
    description,
    expanded,
  );
  // Once expanded the button stays, so 收起 (and focus) never vanishes.
  const offersExpand =
    description !== "" &&
    (everExpanded ||
      (descriptionOverflow ?? descriptionMayOverflow(description)));
  useEffect(() => {
    if (thread.state.state === "missing") onUnavailable?.();
  }, [thread.state.state, onUnavailable]);
  const posts = useThreadPosts(id, revision);
  const marked = useRef<string | null>(null);
  useEffect(() => {
    backButtonRef.current?.focus({ preventScroll: true });
  }, [backButtonRef]);
  useEffect(() => {
    onOpened?.(id);
  }, [id, onOpened]);
  // Server read marker for the signed-in reader (never a client instant).
  useEffect(() => {
    if (
      covered ||
      thread.state.state !== "populated" ||
      viewer === null ||
      author.checking ||
      author.sessionError ||
      authorClient.account() !== viewer
    )
      return;
    const key = `${viewer}:${id}:${thread.state.thread.latestActivityAt ?? ""}`;
    if (marked.current === key) return;
    marked.current = key;
    void authorClient.threads.markRead(id).catch(() => undefined);
  }, [author.checking, author.sessionError, covered, id, thread.state, viewer]);
  // A confirmed submission from this Thread's composer refreshes its posts.
  const lastConfirmed = useRef<string | null>(null);
  const submissionState = submission.state;
  const retryThread = thread.retry;
  useEffect(() => {
    if (submissionState.status !== "confirmed") return;
    const key = submissionState.receipt.requestId;
    if (lastConfirmed.current === key) return;
    lastConfirmed.current = key;
    setRevision((value) => value + 1);
    retryThread();
  }, [submissionState, retryThread]);
  const title = readingPost ? "帖子" : "话题";
  const threadTitle =
    thread.state.state === "populated" ? thread.state.thread.title : "";
  return (
    <section
      className={styles.overlay}
      role="dialog"
      aria-modal="true"
      aria-label={title}
      data-thread-detail={id}
    >
      <header className={styles.detailHeader}>
        <button
          type="button"
          ref={backButtonRef}
          onClick={() => {
            if (!navigation.requestBack()) onClose();
          }}
          aria-label={readingPost ? "返回话题" : "返回讨论"}
        >
          <Icon name="back" aria-hidden="true" />
        </button>
        <h1>{title}</h1>
        {commentsHidden || (readingPost && !post) ? (
          <span />
        ) : (
          <ReportMenu
            target={
              post ? { type: "work", id: post.work.id } : { type: "thread", id }
            }
          />
        )}
      </header>
      {post ? (
        <ThreadPost
          key={post.work.id}
          work={post.work}
          threadTitle={post.threadTitle}
          {...(commentsHidden
            ? { commentsHidden }
            : {
                comments: renderComments?.(post.work.id) ?? (
                  <p role="status" className={styles.notice}>
                    评论功能尚未接入此帖子。
                  </p>
                ),
              })}
        />
      ) : readingPost ? (
        <p role="status" className={styles.notice}>
          账号已变更，请返回话题后重新打开帖子。
        </p>
      ) : (
        <div
          className={styles.detailScroll}
          ref={detailScroll}
          data-topic-scroll=""
        >
          {thread.state.state !== "populated" ? (
            <section
              className={homeStyles.stateMessage}
              role={thread.state.state === "unavailable" ? "alert" : "status"}
              data-thread-state={thread.state.state}
            >
              <h2>
                {thread.state.state === "loading"
                  ? "正在加载"
                  : thread.state.state === "missing"
                    ? "话题不可见"
                    : "话题暂时不可用"}
              </h2>
              {thread.state.state === "unavailable" && (
                <button type="button" onClick={thread.retry}>
                  重试
                </button>
              )}
            </section>
          ) : (
            <div className={styles.topicPage}>
              <section className={styles.topicIntro}>
                <h2>{thread.state.thread.title}</h2>
                <AndroidOpenInApp topicId={thread.state.thread.id} />
                {description && (
                  <p
                    ref={setDescriptionNode}
                    className={`${styles.topicDescription} ${detailStyles.description}`}
                    data-expanded={expanded}
                    data-thread-description=""
                  >
                    {description}
                  </p>
                )}
                {offersExpand && (
                  <button
                    type="button"
                    className={styles.expandDescription}
                    aria-expanded={expanded}
                    onClick={() => {
                      setEverExpanded(true);
                      setExpanded((value) => !value);
                    }}
                  >
                    {expanded ? "收起" : "展开"}
                  </button>
                )}
                {thread.state.thread.tags.length > 0 && (
                  <div className={styles.tags}>
                    {thread.state.thread.tags.map((tag) => (
                      <span key={tag}>{tag}</span>
                    ))}
                  </div>
                )}
                <div className={styles.meta}>
                  <Heat value={Math.round(thread.state.thread.heat * 100)} />
                  <span>{thread.state.thread.postCount} 篇帖子</span>
                  {thread.state.thread.status === "closed" && (
                    <span>已关闭</span>
                  )}
                </div>
              </section>
              <div className={styles.postListHeading}>
                <h3>交流</h3>
                <span>最新在前</span>
              </div>
              {posts.state.state === "populated" ? (
                <div className={styles.posts}>
                  {posts.state.items.map((work) => (
                    <PostCard
                      key={work.id}
                      work={work}
                      onOpen={() => {
                        // The author's own view says whether others can see
                        // the post, so its discussion shows the closed note
                        // (not a composer that cannot send), as Work Detail.
                        recordOwnWorkAudience(work);
                        parentScroll.current =
                          detailScroll.current?.scrollTop ?? 0;
                        setPost({ viewer, work, threadTitle });
                      }}
                    />
                  ))}
                  {posts.state.hasMore && (
                    <div className={styles.topicAction}>
                      <button
                        type="button"
                        disabled={posts.busy}
                        onClick={posts.loadMore}
                      >
                        {posts.busy ? "正在加载…" : "继续加载"}
                      </button>
                    </div>
                  )}
                </div>
              ) : (
                <p
                  role={
                    posts.state.state === "unavailable" ? "alert" : "status"
                  }
                >
                  {posts.state.state === "loading"
                    ? "正在加载帖子…"
                    : posts.state.state === "empty"
                      ? commentsHidden
                        ? "还没有帖子。"
                        : "还没有帖子，来分享你的观察。"
                      : "帖子暂时不可用。"}
                </p>
              )}
              {!commentsHidden && thread.state.thread.status === "open" && (
                <div className={styles.topicAction}>
                  <button
                    type="button"
                    disabled={checking}
                    data-thread-compose=""
                    onClick={(event) =>
                      openEditor(
                        { type: "new", threadId: id },
                        event.currentTarget,
                      )
                    }
                  >
                    <Icon name="edit" aria-hidden="true" />
                    参与话题
                  </button>
                  <p className={styles.notice}>
                    文字加最多 3 张静态图片；发布后同时出现在你的作品中。
                  </p>
                </div>
              )}
            </div>
          )}
        </div>
      )}
    </section>
  );
}
