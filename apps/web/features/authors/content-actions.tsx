"use client";
import { ReportMenu } from "../reporting/report-actions";
import { useAuthEntry } from "../auth/auth-return";
import { useEffect, useRef, useState } from "react";
import type { ContentIdentity } from "@moya/contracts";
import type { ContentQuickActionEnvironment } from "../quick-actions/quick-action-types";
import { quickActionContentKey } from "../quick-actions/quick-action-types";
import { useAuthors, shareContent, contentKey } from "./author-context";
import { authorClient } from "./author-data";
import {
  commentCountRevision,
  confirmReaction,
  rejectReactionAccess,
  subscribeReactions,
  publishCommentCount,
  usePublishedCommentCount,
} from "./content-state-bus";
import { QuickActionIcon } from "../quick-actions/quick-action-card-action";
import { FeedPostActions } from "../quick-actions/feed-post-actions";
import { useDetailInteractions } from "../detail/detail-interactions";
import type { QuickActionName } from "../quick-actions/quick-action-types";
import styles from "./content-actions.module.css";
import { trackContentAction } from "../analytics/client";
import { AndroidOpenInApp } from "../product-shell/android-open-in-app";

const unknownState = (key: string) => ({
  key,
  favorite: false,
  liked: false,
  known: false,
  favoriteCount: null as number | null,
  likeCount: null as number | null,
  commentCount: null as number | null,
});
export const useContentActions = (
  target: ContentIdentity,
  title: string,
  surface: "row" | "detail" | "menu" = "row",
) => {
  const includeGuestCounts = surface === "detail";
  const onDemand = surface === "menu";
  const author = useAuthors(),
    key = `${author.viewer?.id ?? "guest"}:${contentKey(target)}`;
  const [snapshot, setSnapshot] = useState(() => unknownState(key)),
    [busy, setBusy] = useState(false),
    [pendingAction, setPendingAction] = useState<QuickActionName | null>(null),
    scope = useRef(key),
    inFlight = useRef(false),
    awaitingIntent = useRef(false),
    readEpoch = useRef(0),
    confirmationAt = useRef<number | null>(null),
    // The state last read; a session check alone never reads again.
    answered = useRef<string | null>(null),
    // A confirmation this copy waited for was dropped by a session check.
    missed = useRef(false),
    [retry, setRetry] = useState(0);
  scope.current = key;
  // A feed row reads again only for a list change (an account, a merge, a
  // mutation); a passive focus check would fan out one read per loaded post.
  const stateRevision =
    surface === "row" ? author.listRevision : author.revision;
  const answerKey = `${key}:${stateRevision}`;
  const viewerId = author.viewer?.id ?? null;
  // The newest comment total this reader received, from a state read or a
  // discussion read of the same content.
  const publishedComments = usePublishedCommentCount(viewerId, target);
  const known = snapshot.key === key ? snapshot : unknownState(key);
  const state = {
    ...known,
    commentCount: publishedComments ?? known.commentCount,
  };
  const suspended = author.checking || author.sessionError;
  const guestFavorite =
    !author.viewer &&
    author.guestFavorites.some((x) => contentKey(x) === contentKey(target));
  useEffect(() => {
    if (suspended || viewerId !== null) return;
    setSnapshot((old) => ({
      ...(old.key === key ? old : unknownState(key)),
      favorite: guestFavorite,
      liked: false,
      known: true,
    }));
  }, [key, suspended, viewerId, guestFavorite]);
  const readState = (): false | void => {
    if (suspended || inFlight.current) return false;
    if (!author.viewer && !includeGuestCounts) return;
    const read = ++readEpoch.current;
    if (onDemand) {
      // A release can precede React committing the disabled menu.
      awaitingIntent.current = true;
      setSnapshot(unknownState(key));
    }
    const countRevision = commentCountRevision(viewerId, target);
    const answer = answerKey;
    void authorClient
      .state(target)
      .then((value) => {
        if (scope.current !== key || read !== readEpoch.current) return;
        if (!onDemand) answered.current = answer;
        awaitingIntent.current = false;
        setSnapshot((old) => ({
          key,
          ...value,
          favorite:
            viewerId !== null
              ? value.favorite
              : old.key === key && old.favorite,
          liked: viewerId !== null && value.liked,
          known: true,
        }));
        publishCommentCount(
          viewerId,
          target,
          value.commentCount,
          countRevision,
        );
      })
      .catch((error) => {
        if (scope.current !== key || read !== readEpoch.current) return;
        if (viewerId !== null) rejectReactionAccess(viewerId, target, error);
        // A menu must never toggle on the basis of a previous opening.
        if (onDemand) author.notify("暂时无法确认内容状态，请重新打开快捷操作");
      });
  };
  useEffect(() => {
    awaitingIntent.current = false;
    if (!onDemand) {
      // A previous reader's write may still block this reader's initial read.
      if (answered.current !== answerKey)
        missed.current = readState() === false && inFlight.current;
    } else if (viewerId !== null)
      setSnapshot((old) =>
        old.key === key && !old.known ? old : unknownState(key),
      );
    const unsubscribe =
      viewerId === null || suspended
        ? undefined
        : subscribeReactions(viewerId, target, (event) => {
            if (event.kind === "denied") {
              answered.current = null;
              readEpoch.current++;
              confirmationAt.current = null;
              setSnapshot(unknownState(key));
            } else if (event.kind === "confirmed") {
              // Another menu opening or later read belongs to a newer epoch.
              if (confirmationAt.current !== readEpoch.current) return;
              confirmationAt.current = null;
              awaitingIntent.current = false;
              setSnapshot({ key, ...event.state, known: true });
            } else {
              confirmationAt.current = ++readEpoch.current;
              setSnapshot((old) =>
                old.key === key
                  ? {
                      ...old,
                      [event.action === "like" ? "liked" : "favorite"]:
                        event.enabled,
                      [event.action === "like" ? "likeCount" : "favoriteCount"]:
                        null,
                    }
                  : old,
              );
            }
          });
    return () => {
      unsubscribe?.();
      readEpoch.current++;
      // The pending confirmation can no longer reach this copy: read once
      // more when a later run can (a row never reads for a passive check).
      if (!onDemand && confirmationAt.current !== null) {
        confirmationAt.current = null;
        answered.current = null;
        missed.current = true;
      }
    };
  }, [answerKey, suspended, includeGuestCounts, onDemand, retry]);
  // `explicit` sets a value instead of toggling (a double tap only likes).
  const apply = async (
    action: QuickActionName,
    explicit?: boolean,
  ): Promise<boolean> => {
    if (inFlight.current) return false;
    if (
      (onDemand || action !== "share") &&
      (!state.known || suspended || awaitingIntent.current)
    ) {
      author.notify("内容状态尚未确认，请稍后重试");
      return false;
    }
    inFlight.current = true;
    if (action !== "share") readEpoch.current++;
    setBusy(true);
    setPendingAction(action);
    const run = key;
    try {
      if (action === "share") {
        const result = await shareContent(target, title);
        if (result !== "cancelled")
          author.notify(result === "shared" ? "已分享" : "链接已复制");
        return result !== "cancelled";
      }
      const field = action === "favorite" ? "favorite" : "liked",
        value = explicit ?? !state[field];
      const saved = await (action === "favorite"
        ? author.favorite(target, value)
        : author.like(target, value));
      if (saved && value && scope.current === run)
        trackContentAction(action, target);
      if (saved && scope.current === run) {
        if (viewerId !== null)
          await confirmReaction(viewerId, target, action, value);
        else
          setSnapshot((old) =>
            old.key === run ? { ...old, [field]: value } : old,
          );
      }
      return saved && scope.current === run;
    } catch (error) {
      if (scope.current === run)
        author.notify(error instanceof Error ? error.message : "操作未完成");
      return false;
    } finally {
      inFlight.current = false;
      setBusy(false);
      setPendingAction(null);
      // A read the dropped confirmation needs waited for this action.
      if (missed.current) setRetry((n) => n + 1);
    }
  };
  const execute: ContentQuickActionEnvironment["onAction"] = (action) =>
    apply(action);
  /** Likes the content unless it already is; never un-likes. */
  const ensureLiked = (): Promise<boolean> =>
    state.liked ? Promise.resolve(true) : apply("like", true);
  const actionKey = quickActionContentKey({
    kind: target.type,
    id: target.id,
    title,
  });
  return {
    state,
    busy,
    pendingAction,
    execute,
    ensureLiked,
    /** A signed-in reader whose state is confirmed and no toggle is running. */
    canLike: author.viewer !== null && state.known && !busy && !suspended,
    environment: {
      onAction: execute,
      ...(onDemand
        ? { onIntent: readState, scope: `${key}:${suspended}` }
        : {}),
      likedIds: state.liked ? [actionKey] : [],
      favoriteIds: state.favorite ? [actionKey] : [],
      likeCount: state.likeCount,
      favoriteCount: state.favoriteCount,
      commentCount: state.commentCount,
      ready: state.known && !busy && !suspended,
    } satisfies ContentQuickActionEnvironment,
  };
};
export const ContentActionsView = ({
  target,
  title,
  actions,
}: {
  target: ContentIdentity;
  title: string;
  actions: ReturnType<typeof useContentActions>;
}) => {
  const { viewer, signInHref, checking } = useAuthors();
  const enterAuth = useAuthEntry();
  return (
    <div
      className={`phase4-detail-actions ${styles.actions}`}
      role="group"
      aria-label="内容操作"
      data-detail-content-actions=""
    >
      {(["favorite", "like", "share"] as const).map((action) => {
        const active =
          action === "favorite"
            ? actions.state.favorite
            : action === "like"
              ? actions.state.liked
              : actions.pendingAction === "share";
        const count =
          action === "favorite"
            ? actions.state.favoriteCount
            : action === "like"
              ? actions.state.likeCount
              : null;
        return (
          <button
            key={action}
            className={styles.action}
            type="button"
            aria-label={
              action === "favorite"
                ? "收藏"
                : action === "like"
                  ? "喜欢"
                  : "分享"
            }
            aria-pressed={action === "share" ? undefined : active}
            aria-busy={actions.pendingAction === action || undefined}
            data-active={active}
            disabled={
              checking ||
              actions.busy ||
              (action !== "share" && !actions.state.known)
            }
            onClick={() => {
              if (action === "like" && !viewer) {
                enterAuth(signInHref);
                return;
              }
              void actions.execute(action, {
                kind: target.type,
                id: target.id,
                title,
              });
            }}
          >
            <QuickActionIcon
              action={action}
              filled={action !== "share" && active}
            />
            {count !== null && count > 0 ? (
              <span
                className={styles.count}
                data-detail-reaction-count={action}
              >
                {count}
              </span>
            ) : null}
          </button>
        );
      })}
      <AndroidOpenInApp target={target} />
      <ReportMenu target={target} />
    </div>
  );
};

export const ContentActions = ({
  target,
  title,
}: {
  target: ContentIdentity;
  title: string;
}) => {
  const actions = useContentActions(target, title, "detail");
  const { viewer, signInHref } = useAuthors();
  const enterAuth = useAuthEntry();
  const interactions = useDetailInteractions();
  const actionsRef = useRef(actions);
  actionsRef.current = actions;
  const registerLike = interactions?.registerLike;
  useEffect(
    () =>
      registerLike?.(() => {
        if (!viewer) enterAuth(signInHref);
        else void actionsRef.current.ensureLiked();
      }, actions.canLike),
    [registerLike, actions.canLike, viewer, signInHref, enterAuth],
  );
  if (interactions !== null)
    return (
      <FeedPostActions
        content={{ kind: target.type, id: target.id, title }}
        environment={{
          ...actions.environment,
          onAction: (action, content) => {
            if (action === "like" && !viewer) {
              enterAuth(signInHref);
              return;
            }
            return actions.environment.onAction(action, content);
          },
        }}
        report={<ReportMenu target={target} />}
        onComment={interactions.onComment}
      />
    );
  return <ContentActionsView target={target} title={title} actions={actions} />;
};
