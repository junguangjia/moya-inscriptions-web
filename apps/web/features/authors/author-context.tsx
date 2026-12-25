"use client";

import { contentShareUrl } from "./content-share-url";

import { useAuthReturn } from "../auth/auth-return";
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useRef,
  useState,
} from "react";
import type { ReactNode } from "react";
import type { ContentIdentity } from "@moya/contracts";
import { avatarThumbSrc } from "../media/profile-image";
import { authorClient, AuthorRequestError } from "./author-data";
import {
  acknowledgeGuestBatch,
  contentKey,
  pendingGuestBatch,
  hasOtherGuestBatch,
  readGuestFavorites,
  setGuestFavorite,
} from "./local-library";
import { requestIdentity } from "../shell/request-identity";
import { useAvatarSave } from "./avatar-save";
import type { AvatarSaveState } from "./avatar-save";
import { takeSessionNotice } from "./session-change";
import { confirmReaction } from "./content-state-bus";

type Viewer = Awaited<ReturnType<typeof authorClient.me>>;
interface Context {
  cache: Map<string, unknown>;
  /** The viewer's own avatar for slots of 48 CSS px or less. */
  avatarSrc: string | null;
  avatarSave: AvatarSaveState | null;
  saveAvatar: (png: string) => void;
  viewer: Viewer | null;
  checking: boolean;
  sessionError: boolean;
  revision: number;
  /** Unlike revision, a same-account focus check does not invalidate every page. */
  listRevision: number;
  /**
   * When the viewer's own profile (its totals) must be read again: every
   * listRevision, and a follow (refreshOwnProfile). The provider and 我
   * read it with this as the shared key, so both make one request.
   */
  profileRevision: number;
  collectionRevisions: { favorites: number; likes: number };
  notice: string;
  signInHref: string;
  refresh: () => Promise<void>;
  /**
   * account-deletion-v1: while an account deletion's outcome is pending or
   * shown, a Session recheck (focus, another tab, a retry timer) would sign
   * the page out mid-flow and, through /me, clear the Session cookie that the
   * same-key retry must still present. Rechecks (including one already under
   * way) wait until every hold is released, then run once. So do `revision`
   * changes, which make readers (the open profile, whose failed read re-keys
   * its settings to a guest, and this provider's own profile read) request
   * again with that Session, and a pending avatar save's next request.
   */
  holdSession: () => () => void;
  notify: (text: string) => void;
  mutate: () => void;
  /** A follow changes only the viewer's own totals, not any list. */
  refreshOwnProfile: () => void;
  favorite: (target: ContentIdentity, enabled: boolean) => Promise<boolean>;
  like: (target: ContentIdentity, enabled: boolean) => Promise<boolean>;
  guestFavorites: readonly ContentIdentity[];
}
const AuthorContext = createContext<Context | null>(null);
/** Public/QA presentation can read identity readiness without owning a provider. */
export const useOptionalAuthors = () => useContext(AuthorContext);
export const useAuthors = () => {
  const value = useOptionalAuthors();
  if (!value) throw Error("Author provider missing");
  return value;
};
export const AuthorProvider = ({
  children,
  signInHref,
}: {
  children: ReactNode;
  signInHref: string;
}) => {
  const authReturn = useAuthReturn();
  const [viewer, setViewer] = useState<Viewer | null>(null),
    [avatarSrc, setAvatarSrc] = useState<string | null>(null),
    [checking, setChecking] = useState(true),
    [sessionError, setSessionError] = useState(false),
    [revision, setRevision] = useState(0),
    [listRevision, setListRevision] = useState(0),
    [profileRevision, setProfileRevision] = useState(0),
    [collectionRevisions, setCollectionRevisions] = useState({
      favorites: 0,
      likes: 0,
    }),
    [notice, setNotice] = useState(""),
    [guestFavorites, setGuestFavorites] = useState<ContentIdentity[]>([]);
  const cache = useRef(new Map<string, unknown>());
  const accountRef = useRef<string | null>(null),
    profileRead = useRef<string | null>(null),
    epoch = useRef(0),
    pendingReactions = useRef<Set<() => void> | null>(null),
    mergeWorker = useRef<Promise<void>>(Promise.resolve()),
    confirmed = useRef(false),
    // account-switching-v1: a message the page before this reload left (a
    // partial 退出所有账号), shown once this tab knows who it is.
    carriedNotice = useRef<string | null>(null);
  const holds = useRef(0),
    deferred = useRef(false),
    revisionDeferred = useRef(false),
    checkingRun = useRef<number | null>(null);
  const [held, setHeld] = useState(false);
  /** Readers refetch on a new revision; a held Session defers it (holdSession). */
  const bumpRevision = useCallback((keepLists = false) => {
    if (holds.current > 0) revisionDeferred.current = true;
    else {
      setRevision((v) => v + 1);
      if (keepLists) return;
      setListRevision((v) => v + 1);
      setProfileRevision((v) => v + 1);
    }
  }, []);
  const [undo, setUndo] = useState<{
    target: ContentIdentity;
    account: string | null;
    expires: number;
  } | null>(null);
  const notify = useCallback((text: string) => setNotice(text), []);
  const refreshGuest = () =>
    readGuestFavorites()
      .then(setGuestFavorites)
      .catch(() => setNotice("本机存储不可用"));
  const refresh = useCallback(
    async (passive = false) => {
      if (holds.current > 0) {
        deferred.current = true;
        return;
      }
      const run = ++epoch.current;
      checkingRun.current = run;
      pendingReactions.current ??= new Set();
      confirmed.current = false;
      // Revalidation is not an account switch. Keep the confirmed identity so
      // focus returning from a device picker cannot invalidate in-flight writes.
      // A different /me identity or a failed check still invalidates the client.
      setChecking(true);
      try {
        const next = await authorClient.me();
        if (run !== epoch.current) return;
        const sameReader = accountRef.current === next.id;
        if (!sameReader) {
          // account-switching-v1: a confirmed account replaced by another one
          // means a switch in another tab (this tab reloads after its own).
          const switched = accountRef.current !== null;
          cache.current.clear();
          setAvatarSrc(null);
          setUndo(null);
          setNotice(
            switched ? `当前账户已在其他页面切换为「${next.displayName}」` : "",
          );
        }
        authReturn?.identify(next.id);
        accountRef.current = next.id;
        authorClient.setAccount(next.id);
        confirmed.current = true;
        setViewer((old) =>
          old?.id === next.id &&
          old.displayName === next.displayName &&
          old.studioName === next.studioName &&
          old.handle === next.handle
            ? old
            : next,
        );
        setSessionError(false);
        bumpRevision(passive && sameReader);
        const merge = async () => {
          if (run !== epoch.current || !confirmed.current) return;
          try {
            for (let i = 0; i < 5; i++) {
              if (
                run !== epoch.current ||
                accountRef.current !== next.id ||
                !confirmed.current
              )
                break;
              const batch = await pendingGuestBatch(next.id);
              if (run !== epoch.current) break;
              if (!batch) {
                const waiting = await hasOtherGuestBatch(next.id);
                if (waiting && run === epoch.current)
                  setNotice(
                    "另一个账户有待确认的本机收藏，请登录原账户继续合并",
                  );
                break;
              }
              const result = await authorClient.merge({
                requestId: batch.requestId,
                expectedAccountId: next.id,
                items: batch.entries.map((e) => e.target),
              });
              await acknowledgeGuestBatch(batch, result.acknowledged);
              if (run === epoch.current) {
                await refreshGuest();
                bumpRevision();
                setNotice(
                  result.acknowledged.length
                    ? "本机收藏已合并到账户"
                    : "部分本机收藏尚未导入，可重试",
                );
              }
              if (result.acknowledged.length === 0) break;
            }
          } catch {
            if (run === epoch.current) setNotice("本机收藏仍保留，可重试合并");
          }
        };
        mergeWorker.current = mergeWorker.current.then(merge, merge);
      } catch (error) {
        if (run !== epoch.current) return;
        authorClient.setAccount(null);
        if (error instanceof AuthorRequestError && error.status === 401) {
          if (accountRef.current !== null) cache.current.clear();
          accountRef.current = null;
          confirmed.current = true;
          setViewer(null);
          setAvatarSrc(null);
          setSessionError(false);
        } else setSessionError(true);
      } finally {
        if (checkingRun.current === run) checkingRun.current = null;
        if (run === epoch.current) {
          setChecking(false);
          if (carriedNotice.current !== null) {
            setNotice(carriedNotice.current);
            carriedNotice.current = null;
          }
        }
      }
    },
    [authReturn, bumpRevision],
  );
  const holdSession = useCallback(() => {
    holds.current += 1;
    setHeld(true);
    // A recheck already under way could still sign the page out: its answer
    // is dropped and the recheck runs again once released.
    if (checkingRun.current !== null && checkingRun.current === epoch.current) {
      epoch.current += 1;
      checkingRun.current = null;
      deferred.current = true;
    }
    let active = true;
    return () => {
      if (!active) return;
      active = false;
      holds.current -= 1;
      if (holds.current > 0) return;
      setHeld(false);
      if (revisionDeferred.current) {
        revisionDeferred.current = false;
        bumpRevision();
      }
      if (!deferred.current) return;
      deferred.current = false;
      void refresh();
    };
  }, [refresh, bumpRevision]);
  const avatarSave = useAvatarSave({
    accountId: viewer?.id ?? null,
    checking,
    sessionError,
    held,
    refresh,
    onSaved: (profile, selectedAvatarIsCurrent) => {
      cache.current.set(`profile:${profile.id}`, profile);
      setAvatarSrc(avatarThumbSrc(profile.avatar));
      bumpRevision();
      setNotice(
        selectedAvatarIsCurrent
          ? "头像已更换"
          : "保存已确认，当前头像已在其他页面更新。",
      );
    },
  });
  // A check temporarily unsubscribes rows. Publish successful reactions only
  // once the confirmed reader's rows have subscribed again after commit.
  const resumeReactions = useCallback(() => {
    const pending = pendingReactions.current;
    pendingReactions.current = null;
    pending?.forEach((resume) => resume());
  }, []);
  useEffect(() => {
    if (!checking && checkingRun.current === null) resumeReactions();
  });
  useEffect(() => {
    carriedNotice.current ??= takeSessionNotice();
    void refresh();
    void refreshGuest();
    const update = () => {
      void refresh(true);
      void refreshGuest();
    };
    window.addEventListener("focus", update);
    window.addEventListener("storage", update);
    return () => {
      epoch.current++;
      authorClient.setAccount(null);
      resumeReactions();
      window.removeEventListener("focus", update);
      window.removeEventListener("storage", update);
    };
  }, [refresh, resumeReactions]);
  useEffect(() => {
    if (!viewer || checking || sessionError) return;
    // A passive same-reader check keeps profileRevision and the last read; a
    // follow, avatar save, merge or real check bumps it and reads again. 我
    // passes the same key, so the two share one request.
    const key = `${viewer.id}:${profileRevision}`;
    if (profileRead.current === key) return;
    let active = true;
    void authorClient
      .profile(viewer.id, undefined, profileRevision)
      .then((profile) => {
        if (!active) return;
        profileRead.current = key;
        // 我 mounts on first open (profile-media-startup-relief-v1); seeding it
        // here lets that first open render at once from this same read.
        cache.current.set(`profile:${profile.id}`, profile);
        setAvatarSrc(avatarThumbSrc(profile.avatar));
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, [viewer?.id, checking, sessionError, profileRevision]);
  useEffect(() => {
    if (!notice) return;
    const timer = window.setTimeout(() => setNotice(""), 6000);
    return () => window.clearTimeout(timer);
  }, [notice]);
  useEffect(() => {
    if (!undo) return;
    const timer = window.setTimeout(
      () => setUndo(null),
      Math.max(0, undo.expires - Date.now()),
    );
    return () => window.clearTimeout(timer);
  }, [undo]);
  const mutate = useCallback(() => bumpRevision(), [bumpRevision]);
  const refreshOwnProfile = useCallback(() => {
    if (holds.current > 0) revisionDeferred.current = true;
    else setProfileRevision((v) => v + 1);
  }, []);
  const saveReaction = async (
    action: "like" | "favorite",
    target: ContentIdentity,
    enabled: boolean,
  ) => {
    const session = authorClient.accountEpoch();
    await authorClient.command(`content/${action}`, {
      requestId: requestIdentity(),
      target,
      enabled,
    });
    while (pendingReactions.current && authorClient.accountEpoch() === session)
      await new Promise<void>((resume) =>
        pendingReactions.current?.add(resume),
      );
    return confirmed.current && authorClient.accountEpoch() === session;
  };
  const favorite = async (target: ContentIdentity, enabled: boolean) => {
    if (!confirmed.current || checking || sessionError) {
      notify("正在确认账户，请稍后重试");
      return false;
    }
    const account = accountRef.current;
    try {
      if (viewer) {
        if (!(await saveReaction("favorite", target, enabled))) return false;
      } else {
        const run = epoch.current;
        setGuestFavorites(await setGuestFavorite(target, enabled));
        notify(enabled ? "已收藏在本机；登录后可合并到账户" : "已取消本机收藏");
        if (run !== epoch.current) return false;
      }
      if (!enabled) setUndo({ target, account, expires: Date.now() + 6000 });
      setCollectionRevisions((old) => ({
        ...old,
        favorites: old.favorites + 1,
      }));
      return true;
    } catch (error) {
      notify(error instanceof Error ? error.message : "收藏未完成");
      return false;
    }
  };
  const like = async (target: ContentIdentity, enabled: boolean) => {
    if (!viewer || checking || sessionError) {
      notify("登录后可以喜欢内容");
      return false;
    }
    try {
      if (!(await saveReaction("like", target, enabled))) return false;
      setCollectionRevisions((old) => ({ ...old, likes: old.likes + 1 }));
      return true;
    } catch (error) {
      notify(error instanceof Error ? error.message : "喜欢未完成");
      return false;
    }
  };
  return (
    <AuthorContext.Provider
      value={{
        cache: cache.current,
        avatarSrc,
        avatarSave: avatarSave.state,
        saveAvatar: avatarSave.save,
        viewer,
        checking,
        sessionError,
        revision,
        listRevision,
        profileRevision,
        collectionRevisions,
        notice,
        signInHref,
        refresh,
        holdSession,
        notify,
        mutate,
        refreshOwnProfile,
        favorite,
        like,
        guestFavorites,
      }}
    >
      {children}
      <div className="phase4-feedback" role="status" aria-live="polite">
        {avatarSave.state?.message ?? notice}
        {avatarSave.state?.failed && (
          <button
            type="button"
            style={{ pointerEvents: "auto" }}
            disabled={checking || sessionError}
            onClick={avatarSave.retry}
          >
            重试保存
          </button>
        )}
        {undo && (
          <button
            type="button"
            style={{ pointerEvents: "auto" }}
            onClick={() => {
              if (undo.account !== accountRef.current) return;
              void favorite(undo.target, true).then((ok) => {
                if (ok) {
                  if (undo.account !== null)
                    void confirmReaction(
                      undo.account,
                      undo.target,
                      "favorite",
                      true,
                    );
                  setUndo(null);
                  notify("已恢复收藏");
                }
              });
            }}
          >
            撤销取消收藏
          </button>
        )}
        {!avatarSave.state && notice.includes("重试") && (
          <button
            type="button"
            style={{ pointerEvents: "auto" }}
            onClick={() => void refresh()}
          >
            重试合并
          </button>
        )}
      </div>
    </AuthorContext.Provider>
  );
};
export const safeContentUrl = (target: ContentIdentity) =>
  contentShareUrl(target, window.location.origin).href;
export const shareContent = async (
  target: ContentIdentity,
  title: string,
): Promise<"shared" | "copied" | "cancelled"> => {
  const url = safeContentUrl(target);
  if (navigator.share) {
    try {
      await navigator.share({ title, url });
      return "shared";
    } catch (error) {
      if (error instanceof DOMException && error.name === "AbortError")
        return "cancelled";
    }
  }
  if (navigator.clipboard?.writeText) {
    await navigator.clipboard.writeText(url);
    return "copied";
  }
  const input = document.createElement("textarea");
  input.value = url;
  input.style.position = "fixed";
  input.style.top = "0";
  input.style.opacity = "0";
  document.body.append(input);
  input.select();
  const copied = document.execCommand("copy");
  input.remove();
  if (!copied) throw Error("无法复制，请使用浏览器分享菜单");
  return "copied";
};
export { contentKey };
