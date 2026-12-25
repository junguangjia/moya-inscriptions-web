"use client";

import { AndroidOpenInApp } from "../product-shell/android-open-in-app";
import { InlineCommentBody } from "../comments/inline-comment-body";

import { ReportDialog, ReportMenu } from "../reporting/report-actions";
import { useAuthEntry } from "../auth/auth-return";
import { trackAnalytics } from "../analytics/client";
import { StudioName } from "./user-identity";
import { useAuthReturn, useAuthReturnView } from "../auth/auth-return";
import { Icon } from "@moya/ui";
import { useEffect, useId, useLayoutEffect, useRef, useState } from "react";
import type { CSSProperties, ReactNode } from "react";
import type {
  AuthorProfile,
  DiscussionTarget,
  OwnComment,
} from "@moya/contracts";
import type { ProductShellProfileOverlayRenderProps } from "../product-shell/product-shell";
import { useProductShell } from "../product-shell/product-shell";
import { HorizontalPager } from "../shell/horizontal-pager";
import type { HorizontalPagerHandle } from "../shell/horizontal-pager";
import { authorClient, AuthorRequestError } from "./author-data";
import { useAuthors } from "./author-context";
import { CommentDeleteDialog } from "./comment-delete-dialog";
import { avatarImage, avatarThumbSrc, coverSrc } from "../media/profile-image";
import { useDirectMessageEntry } from "../messages/direct-message-entry";
import { AvatarEntry } from "./avatar-editor";
import { ProfileEditor } from "./profile-editor";
import { ProfileSettings } from "./profile-settings";
import { ProfileList } from "./profile-list";
import { DraftsCard } from "../publishing/ui/drafts/drafts-card";
import { PeopleList } from "./people-list";
import { ProfileBackgroundEditor } from "./profile-background-editor";
import { coverCard, coverColors, decoded } from "./profile-cover-colors";
import type { CoverBox, CoverCardLayout } from "./profile-cover-colors";
import { forgetAuthorWorkSnapshots } from "./work-snapshots";
import { requestIdentity } from "../shell/request-identity";
import media from "../publishing/ui/media/media.module.css";
import styles from "../user/user-presentation.module.css";
const tabs = ["works", "favorites", "likes", "history"] as const;
const publicTabs = tabs.slice(0, 3);
const labels = {
  works: "作品",
  favorites: "收藏",
  likes: "喜欢",
  history: "历史",
};
interface AuthorProfilePreview {
  readonly self?: boolean;
  readonly profile: AuthorProfile;
  readonly onFollowChange: (enabled: boolean) => void;
}
/**
 * In the collections stage the cover shrinks to a compact cover: the
 * identity rests this far below the top bar.
 */
const COVER_REST_GAP = 12;
/** Below the identity, the pinned tabs keep this much space. */
const COVER_PIN_GAP = 16;
/** A pinned identity must leave at least this much of the collections. */
const COVER_MIN_COLLECTIONS = 160;
/** The glass card reaches this far around the identity. */
const COVER_CARD_PAD = 10;

/** 屏蔽 lives behind ⋯ (the composer's 更多操作 menu pattern). */
const ProfileMoreMenu = ({
  name,
  onBlock,
  targetId,
}: {
  targetId: string;
  name: string;
  onBlock: () => void;
}) => {
  const [open, setOpen] = useState(false);
  const [reporting, setReporting] = useState(false);
  const author = useAuthors();
  const enterAuth = useAuthEntry();
  const menuId = useId();
  const menu = useRef<HTMLDivElement>(null),
    opener = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    if (!open) return;
    menu.current?.querySelector<HTMLElement>('[role="menuitem"]')?.focus();
    const onKey = (event: KeyboardEvent) => {
      if (event.key !== "Escape") return;
      setOpen(false);
      // Only claim Escape for the menu itself; a dialog keeps its own.
      const active = document.activeElement;
      if (!menu.current?.contains(active) && active !== opener.current) return;
      event.preventDefault();
      opener.current?.focus();
    };
    const onPointer = (event: PointerEvent) => {
      if (
        event.target instanceof Node &&
        !menu.current?.contains(event.target) &&
        !opener.current?.contains(event.target)
      )
        setOpen(false);
    };
    document.addEventListener("keydown", onKey);
    document.addEventListener("pointerdown", onPointer);
    return () => {
      document.removeEventListener("keydown", onKey);
      document.removeEventListener("pointerdown", onPointer);
    };
  }, [open]);
  return (
    <>
      <div className={styles.moreActions}>
        <button
          type="button"
          ref={opener}
          className={styles.moreButton}
          aria-label="更多操作"
          aria-haspopup="menu"
          aria-expanded={open}
          aria-controls={open ? menuId : undefined}
          onClick={() => setOpen((value) => !value)}
        >
          <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
            <circle cx="5" cy="12" r="1.75" />
            <circle cx="12" cy="12" r="1.75" />
            <circle cx="19" cy="12" r="1.75" />
          </svg>
        </button>
        {open && (
          <div
            className={styles.moreMenu}
            id={menuId}
            ref={menu}
            role="menu"
            aria-label={`对 ${name} 的更多操作`}
            onBlur={(event) => {
              // Tabbing away closes it; a press elsewhere (no new focus target)
              // is left to the outside-press handler.
              const next = event.relatedTarget;
              if (
                next instanceof Node &&
                !menu.current?.contains(next) &&
                !opener.current?.contains(next)
              )
                setOpen(false);
            }}
          >
            <button
              type="button"
              role="menuitem"
              data-profile-block=""
              onClick={() => {
                setOpen(false);
                // Keep focus on ⋯ through the confirmation and after a cancel.
                opener.current?.focus();
                onBlock();
              }}
            >
              屏蔽
            </button>
            <button
              type="button"
              role="menuitem"
              disabled={author.checking}
              onClick={() => {
                setOpen(false);
                opener.current?.focus();
                if (author.sessionError)
                  author.notify("账户状态尚未确认，请稍后重试");
                else if (!author.viewer)
                  enterAuth(author.signInHref, opener.current);
                else setReporting(true);
              }}
            >
              举报用户
            </button>
          </div>
        )}
      </div>
      {reporting && (
        <ReportDialog
          key={author.viewer?.id ?? "guest"}
          target={{ type: "user", id: targetId }}
          onClose={() => {
            setReporting(false);
            opener.current?.focus();
          }}
        />
      )}
    </>
  );
};
interface AuthorProfilePresentationProps {
  /** Development-only local data; no runtime requests or account-cache writes. */
  readonly preview?: AuthorProfilePreview | undefined;
  /** Retain the overlay layout inside an already-owned modal surface. */
  readonly insideDialog?: boolean | undefined;
  /** Primary-page action; overlay profiles retain their Back button. */
  readonly headerStart?: ReactNode;
  /** The Formal product's complete settings host lives outside this page. */
  readonly onOpenSettings?: ((opener?: HTMLElement) => void) | undefined;
}
const ScopedAuthorProfile = ({
  state,
  backButtonRef,
  onClose,
  onViewChange,
  embedded = false,
  preview,
  insideDialog = false,
  headerStart,
  onOpenSettings,
}: ProductShellProfileOverlayRenderProps &
  AuthorProfilePresentationProps & { embedded?: boolean }) => {
  const directEntry = useDirectMessageEntry();
  const author = useAuthors(),
    shell = useProductShell(),
    compactProfile = shell.feedLayout === "single",
    isPreview = preview !== undefined,
    viewerId = isPreview ? null : author.viewer?.id,
    checking = isPreview ? false : author.checking,
    sessionError = isPreview ? false : author.sessionError,
    id = preview?.profile.id ?? state.authorId ?? viewerId ?? null,
    // 我 reads again with the provider's own read (one shared request), never
    // on a passive same-reader check; another author's page on every revision.
    authorRevision = isPreview
      ? 0
      : id === viewerId
        ? author.profileRevision
        : author.revision,
    owner = !isPreview && (id === viewerId || id === null),
    cacheKey = `profile:${id}`;
  const authReturn = useAuthReturn();
  const profileCapture = useRef({
    open: false,
    positions: {} as Record<string, number>,
  });
  const authReturnView = useAuthReturnView<{
    open: boolean;
    positions: Record<string, number>;
  }>(`profile-settings:${state.entryId}`, () => profileCapture.current);
  const [loadedProfile, setProfile] = useState<AuthorProfile | null>(() =>
      isPreview
        ? null
        : ((author.cache.get(cacheKey) as AuthorProfile | undefined) ?? null),
    ),
    [error, setError] = useState(""),
    [denied, setDenied] = useState(false),
    [modal, setModal] = useState<"edit" | "settings" | "background" | null>(
      authReturnView?.open ? "settings" : null,
    ),
    [people, setPeople] = useState<"following" | "followers" | null>(null),
    [tint, setTint] = useState<{
      src: string;
      color: string;
      shade: string;
    } | null>(null),
    [card, setCard] = useState<{
      src: string;
      tint: string;
      alpha: number;
    } | null>(null),
    [chin, setChin] = useState<"cover" | "content">("cover"),
    [revision, setRevision] = useState(0),
    [progress, setProgress] = useState(
      Math.max(0, tabs.indexOf(state.tab as (typeof tabs)[number])),
    );

  const profile = preview?.profile ?? loadedProfile;
  const lastSave = useRef(revision);
  // The read last answered; a session check alone never reads again.
  const answeredRead = useRef<string | null>(null);
  const root = useRef<HTMLElement>(null),
    topBar = useRef<HTMLElement>(null),
    authorSummary = useRef<HTMLButtonElement>(null),
    collectionReturn = useRef<{ tab: string; bodyOffset: number } | null>(null),
    profileHeader = useRef<HTMLElement>(null),
    identityPanel = useRef<HTMLDivElement>(null),
    identityHead = useRef<HTMLDivElement>(null),
    scrollHint = useRef<HTMLButtonElement>(null),
    stage = useRef<"cover" | "content">("cover"),
    chinTimer = useRef(0),
    chinTarget = useRef<"cover" | "content">("cover"),
    cardTimer = useRef(0),
    cardRun = useRef(0),
    cardSampled = useRef(""),
    pendingScrollTop = useRef<number | null>(null),
    collapseHeight = useRef(0),
    coverLayout = useRef({
      photo: false,
      free: false,
      rest: 0,
      passedAt: 0,
      collapse: 0,
    }),
    pager = useRef<HorizontalPagerHandle<(typeof tabs)[number]>>(null),
    tabId = useId(),
    currentTab = state.tab === "comments" ? "works" : state.tab;
  const visibleTabs = owner ? tabs : publicTabs,
    viewTab = visibleTabs.includes(currentTab as (typeof tabs)[number])
      ? currentTab
      : "works";
  const ownProfile =
    !isPreview && !!profile?.isOwner && profile.id === viewerId;
  useEffect(() => {
    if (
      !embedded ||
      !owner ||
      onOpenSettings !== undefined ||
      !shell.desktop ||
      shell.activeDestination !== "user"
    )
      return;
    return shell.registerSettingsIntent(() => setModal("settings"));
  }, [
    embedded,
    owner,
    onOpenSettings,
    shell.desktop,
    shell.activeDestination,
    shell.registerSettingsIntent,
  ]);
  useEffect(() => {
    if ((modal === "edit" || modal === "background") && !ownProfile)
      setModal(null);
  }, [modal, ownProfile]);
  useEffect(() => {
    if (isPreview) return;
    let current = true;
    setError("");
    if (!id) {
      setProfile(null);
      return;
    }
    // Keep the loaded profile (and its editor) while the session is rechecked.
    // Cleanup retires any earlier read before a failed check invalidates it.
    if (checking || sessionError) return;
    const readKey = `${viewerId}:${id}:${authorRevision}:${revision}`;
    if (answeredRead.current === readKey) return;
    // Coalesce the provider's concurrent read for this reader. A local save
    // requires its own fresh read even if an older one is still pending.
    const share = id === viewerId && lastSave.current === revision;
    lastSave.current = revision;
    void authorClient
      .profile(id, undefined, share ? authorRevision : undefined)
      .then((result) => {
        if (current) {
          answeredRead.current = readKey;
          setDenied(false);
          setProfile(result);
          author.cache.set(cacheKey, result);
        }
      })
      .catch((e) => {
        if (current) {
          if (
            e instanceof AuthorRequestError &&
            [401, 403, 404].includes(e.status)
          ) {
            setDenied(true);
            author.cache.delete(cacheKey);
            author.cache.delete(`own-works:${id}`);
            for (const key of author.cache.keys())
              if (
                key.startsWith("list:") &&
                tabs.some((tab) => key.endsWith(`:${id}:${tab}`))
              )
                author.cache.delete(key);
            forgetAuthorWorkSnapshots(id);
          }
          setProfile(null);
          setError(e.message);
        }
      });
    return () => {
      current = false;
    };
  }, [
    id,
    viewerId,
    checking,
    sessionError,
    authorRevision,
    revision,
    isPreview,
  ]);
  const save = () => setRevision((v) => v + 1);
  useEffect(
    () => () => {
      window.clearTimeout(chinTimer.current);
      window.clearTimeout(cardTimer.current);
    },
    [],
  );
  // A web font arriving can rewrap the identity's text without resizing it:
  // the card's tint is sampled again for the new lines.
  useEffect(() => {
    let current = true;
    void document.fonts?.ready.then(() => {
      if (current) sampleCard();
    });
    return () => {
      current = false;
    };
  }, []);
  const positions = useRef<Record<string, number>>(
    isPreview
      ? {}
      : (authReturnView?.positions ??
          (author.cache.get(`profile-scroll:${state.entryId}`) as
            Record<string, number> | undefined) ??
          {}),
  );
  profileCapture.current = {
    open: modal === "settings",
    positions: { ...positions.current },
  };
  const scrollTab = viewTab;
  const departingTab = useRef<string | null>(null);
  // The photo is its own sticky layer at the root (#237), not inside the
  // identity section, so the compositor keeps it at the top while scrolling.
  const hasPhoto = () =>
    !!root.current?.querySelector(`:scope > .${styles.profileCover} img`);
  // The second resting place: a compact cover (the photo, frosted, behind the
  // identity right under the top bar) with the collections below it (the
  // first is the whole photo, at 0).
  const restTop = () => {
    const bar = topBar.current,
      panel = identityPanel.current,
      head = identityHead.current;
    if (!bar || !panel || !head) return 0;
    return Math.max(
      0,
      panel.offsetTop + head.offsetTop - bar.offsetHeight - COVER_REST_GAP,
    );
  };
  // The identity's bottom padding keeps the photo stage clear of the dock
  // and the scroll hint; in the collections stage the tabs slide up over it.
  const pinShift = () => {
    const panel = identityPanel.current;
    const padding = panel
      ? Number.parseFloat(getComputedStyle(panel).paddingBottom)
      : 0;
    return Number.isFinite(padding) ? Math.max(0, padding - COVER_PIN_GAP) : 0;
  };
  // A photo cover pins (compact cover, identity, tabs) only when the
  // collections still get room below; a taller identity (a long bio, a
  // landscape phone) scrolls freely instead.
  const coverTooTall = () => {
    const cover = profileHeader.current?.getBoundingClientRect().height ?? 0,
      tabs =
        root.current?.querySelector<HTMLElement>('[role="tablist"]')
          ?.offsetHeight ?? 0,
      port = scrollElement()?.clientHeight ?? 0;
    return (
      port > 0 &&
      cover - restTop() - pinShift() + tabs + COVER_MIN_COLLECTIONS > port
    );
  };
  // Reading lets the complete identity leave the viewport; only the existing
  // top bar and classification tabs remain above the works. Its geometry never
  // changes on scroll, so native snapping and saved offsets stay stable.
  const coverFree = () => compactProfile || coverTooTall();
  const pinned = () => hasPhoto() && !coverFree();
  // The glass card at the collections stage, in the photo box (which then
  // spans the screen from the top down to the tabs): around the identity by
  // COVER_CARD_PAD, from under the top bar to just above the tabs.
  const cardBox = (
    rest = restTop(),
    shift = pinShift(),
  ): (CoverBox & { right: number }) | null => {
    const bar = topBar.current,
      panel = identityPanel.current,
      cover = profileHeader.current;
    if (!bar || !panel || !cover) return null;
    const style = getComputedStyle(panel);
    const inset = (value: string) => {
      const padding = Number.parseFloat(value);
      return Number.isFinite(padding)
        ? Math.max(0, padding - COVER_CARD_PAD)
        : 0;
    };
    const x = inset(style.paddingLeft),
      right = inset(style.paddingRight),
      y = bar.offsetHeight + COVER_REST_GAP - COVER_CARD_PAD,
      bottom =
        cover.getBoundingClientRect().height -
        rest -
        shift -
        (COVER_PIN_GAP - COVER_CARD_PAD);
    return {
      x,
      y,
      right,
      width: Math.max(0, cover.clientWidth - x - right),
      height: Math.max(0, bottom - y),
    };
  };
  // The card and the identity's text lines where they rest at the
  // collections stage, for sampling the card's tint.
  const cardLayout = (): CoverCardLayout | null => {
    const card = cardBox(),
      bar = topBar.current,
      cover = profileHeader.current,
      panel = identityPanel.current,
      head = identityHead.current;
    if (!card || !bar || !cover || !panel || !head) return null;
    const coverRect = cover.getBoundingClientRect(),
      // There the head rests COVER_REST_GAP under the bar.
      shift =
        bar.offsetHeight +
        COVER_REST_GAP -
        head.offsetTop -
        panel.getBoundingClientRect().top;
    // One box per line of text as laid out (a short name is a short box), or
    // the element's box where ranges cannot be measured.
    const texts: CoverBox[] = [];
    for (const element of panel.querySelectorAll<HTMLElement>(
      `h1, .${styles.coverMeta}, .${styles.coverBio}, .${styles.coverCount}`,
    )) {
      const lines: DOMRect[] = [];
      const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT);
      for (let node = walker.nextNode(); node; node = walker.nextNode()) {
        if (!node.textContent?.trim()) continue;
        const range = document.createRange();
        range.selectNodeContents(node);
        if (typeof range.getClientRects === "function")
          lines.push(...range.getClientRects());
      }
      const boxes = lines.filter((rect) => rect.width > 0 && rect.height > 0);
      for (const rect of boxes.length
        ? boxes
        : [element.getBoundingClientRect()])
        texts.push({
          x: rect.left - coverRect.left - 2,
          y: rect.top + shift - 2,
          width: rect.width + 4,
          height: rect.height + 4,
        });
    }
    return {
      width: cover.clientWidth,
      coverHeight: coverRect.height,
      card,
      texts,
    };
  };
  // Samples the card's tint from the decoded photo (an undecoded image can
  // draw nothing in WebKit); the stylesheet's default tint holds until then.
  // Only the latest request counts, and a layout already sampled is skipped.
  const sampleCard = () => {
    const image = root.current?.querySelector<HTMLImageElement>(
      `:scope > .${styles.profileCover} img`,
    );
    if (!image) return;
    const src = image.getAttribute("src") ?? "";
    const run = ++cardRun.current;
    void decoded(image).then(() => {
      if (run !== cardRun.current) return;
      const layout = cardLayout();
      const key = layout
        ? JSON.stringify([src, layout], (_, value: unknown) =>
            typeof value === "number" ? Math.round(value) : value,
          )
        : "";
      if (!layout || key === cardSampled.current) return;
      cardSampled.current = key;
      const next = coverCard(image, layout);
      setCard((previous) =>
        next
          ? previous?.src === src &&
            previous.tint === next.tint &&
            previous.alpha === next.alpha
            ? previous
            : { src, ...next }
          : previous?.src === src
            ? null
            : previous,
      );
    });
  };
  // The second resting place: the identity under the top bar with the tabs
  // pinned right below it.
  const restStage = () => restTop() + pinShift();
  // Where the collections pin. A pinned photo cover sticks at its second
  // resting place (compact cover, identity and tabs stay; only the
  // collections scroll). Otherwise the cover runs up under the top bar, so the
  // tabs pin once it has scrolled by its own height less the bar's.
  const coverCollapse = () =>
    pinned()
      ? restStage()
      : Math.max(
          0,
          (profileHeader.current?.getBoundingClientRect().height ?? 0) -
            (topBar.current?.offsetHeight ?? 0),
        );
  // Layout-dependent cover geometry, measured when the layout changes (load,
  // resize, a bio, a tab's height) and never on scroll (#237): while
  // scrolling, only the compositor moves the photo, the identity and the
  // tabs (all sticky), so nothing can lag behind the finger. A pinned photo
  // also turns on native snapping between the two resting places.
  const layoutCover = () => {
    const bar = topBar.current,
      panel = identityPanel.current,
      page = root.current;
    if (!bar || !panel || !page) return;
    const photo = hasPhoto(),
      free = photo && coverFree();
    page.toggleAttribute("data-cover-free", free);
    const rest = restTop(),
      shift = pinShift();
    const cover = profileHeader.current?.getBoundingClientRect().height ?? 0;
    // A reading cover must also let every biography line and action be read
    // before it leaves. The existing foot gap may extend past the viewport;
    // longer complete identities scroll freely instead of snapping over text.
    const port = scrollElement()?.clientHeight ?? 0;
    const footGap =
      Number.parseFloat(
        getComputedStyle(panel).getPropertyValue("--yoyi-space-9"),
      ) || 0;
    const readingCoverFits =
      !compactProfile || port <= 0 || cover <= port + footGap;
    page.toggleAttribute(
      "data-cover-snap",
      photo && !coverTooTall() && readingCoverFits,
    );
    page.style.setProperty("--cover-rest", `${rest}px`);
    page.style.setProperty(
      "--cover-pinned",
      `${compactProfile ? bar.offsetHeight : Math.max(0, cover - rest - shift)}px`,
    );
    // The photo layer keeps the full cover's size: the compact cover shows
    // its top part, and the tabs and collections cover the rest.
    page.style.setProperty("--cover-height", `${cover}px`);
    // The glass card waits where the identity rests; it does not move with
    // the scroll.
    const card = cardBox(rest, shift);
    if (card)
      for (const [name, value] of [
        ["top", card.y],
        ["left", card.x],
        ["right", card.right],
        ["height", card.height],
      ] as const)
        page.style.setProperty(`--cover-card-${name}`, `${value}px`);
    const collapse = coverCollapse();
    coverLayout.current = {
      photo,
      free,
      rest: compactProfile ? collapse : rest,
      passedAt: compactProfile
        ? collapse - 1
        : panel.offsetTop - bar.offsetHeight - 1,
      collapse,
    };
  };
  // Scroll-linked paint values only (no geometry writes; a pinned cover reads
  // no layout either):
  // --cover-progress (0 photo → 1 collections) frosts the photo and turns its
  // dark shade into the page colour behind the collections, and the stage
  // sets the themes. The top bar wears the dark theme over the photo; without
  // a pinned photo it turns solid, in the page theme, once the identity panel
  // reaches it.
  const markCover = (top: number, instant = true) => {
    const bar = topBar.current,
      panel = identityPanel.current,
      page = root.current;
    if (!bar || !panel || !page) return;
    // Only scrolling animates the theme change; loading, restoring and
    // resizing apply it at once.
    if (instant) {
      page.setAttribute("data-cover-instant", "");
      requestAnimationFrame(() =>
        requestAnimationFrame(() => page.removeAttribute("data-cover-instant")),
      );
    }
    const { photo, free, rest, passedAt } = coverLayout.current,
      // Over a pinned photo the bar stays clear: the photo is always behind it.
      passed = (!photo || free) && top >= passedAt;
    bar.toggleAttribute("data-cover-passed", passed);
    const progress = !photo
      ? 1
      : rest > 0
        ? Math.min(1, Math.max(0, top / rest))
        : top > 0
          ? 1
          : 0;
    page.style.setProperty("--cover-progress", progress.toFixed(3));
    const onPhoto = photo && progress < 0.5;
    stage.current = onPhoto ? "cover" : "content";
    page.setAttribute("data-profile-stage", stage.current);
    // Safari reads its bottom strip when a fixed element appears, not when a
    // colour changes mid-scroll: once scrolling rests, a fresh chin carries
    // the colour at the bottom edge, the identity's while it covers the edge.
    if (photo) {
      // Only a free cover reads the layout here.
      const port = free ? scrollElement() : null,
        edge =
          !port || port === document.documentElement
            ? window.innerHeight
            : port.getBoundingClientRect().bottom;
      chinTarget.current = !free
        ? stage.current
        : panel.getBoundingClientRect().bottom > edge - 1
          ? "cover"
          : "content";
      window.clearTimeout(chinTimer.current);
      chinTimer.current = window.setTimeout(
        () => setChin(chinTarget.current),
        160,
      );
    }
    const condensed =
      compactProfile &&
      profile !== null &&
      coverLayout.current.collapse > 0 &&
      top >= coverLayout.current.collapse - 1;
    const readingReturn =
      compactProfile && collectionReturn.current?.tab === viewTab && !condensed;
    page.toggleAttribute("data-profile-condensed", condensed);
    page.toggleAttribute("data-profile-reading-return", readingReturn);
    const summary = authorSummary.current,
      full = profileHeader.current,
      active = document.activeElement;
    summary?.toggleAttribute("inert", !condensed && !readingReturn);
    summary?.setAttribute("aria-hidden", String(!condensed && !readingReturn));
    if (summary)
      summary.setAttribute(
        "aria-label",
        readingReturn
          ? `返回${labels[viewTab]}展读`
          : `查看${summary.querySelector("strong")?.textContent ?? ""}的完整资料`,
      );
    // The full identity is offscreen in Works. Keep keyboard navigation in the
    // visible header; the explicit author button restores the complete cover.
    if (condensed && active && full?.contains(active))
      summary?.focus({ preventScroll: true });
    full?.toggleAttribute("inert", condensed);
    if (condensed) full?.setAttribute("aria-hidden", "true");
    else full?.removeAttribute("aria-hidden");
    if (!condensed && !readingReturn && active && summary?.contains(active))
      identityHead.current
        ?.querySelector<HTMLElement>("h1")
        ?.focus({ preventScroll: true });
    const hint = scrollHint.current;
    // A passed bar is solid in the reader's page colour, in their theme.
    for (const [element, dark] of [
      [bar, photo && !passed],
      [hint, onPhoto],
    ] as const)
      if (!element) continue;
      else if (dark) element.setAttribute("data-theme", "dark");
      else element.removeAttribute("data-theme");
    // A focused hint hands focus on to the collections before it goes inert.
    if (!onPhoto && hint?.contains(document.activeElement))
      page
        .querySelector<HTMLElement>('[role="tab"][aria-selected="true"]')
        ?.focus({ preventScroll: true });
    hint?.toggleAttribute("inert", !onPhoto);
    // A pinned cover scrolls the owner's pencil off the top: out of reach
    // there, so focus cannot land on it and leave the page mid-scroll.
    profileHeader.current
      ?.querySelector(`.${styles.backgroundEdit}`)
      ?.toggleAttribute("inert", photo && !free && !onPhoto);
  };
  const scrollElement = () =>
    embedded
      ? shell.platform === "pc"
        ? ((document.scrollingElement ??
            document.documentElement) as HTMLElement)
        : root.current?.closest<HTMLElement>(
            '[data-primary-destination="user"]',
          )
      : root.current;
  const changeTab = (tab: (typeof tabs)[number]) => {
    if (tab === viewTab) return;
    // The pager sizes the destination before committing. Reading scrollTop
    // here can observe browser clamping and lose the departing body offset.
    const top = positions.current[viewTab] ?? scrollElement()?.scrollTop ?? 0;
    const collapse = coverCollapse();
    // All collections share the cover expansion. Once pinned, each collection
    // keeps its own body offset without bringing the cover back on a switch.
    const next =
      top < collapse - 1
        ? top
        : Math.max(collapse, positions.current[tab] ?? 0);
    pendingScrollTop.current = next;
    onViewChange(tab, next);
  };
  useLayoutEffect(() => {
    if (embedded && shell.activeDestination !== "user") return;
    const node = scrollElement();
    if (!node) return;
    node.scrollTop =
      pendingScrollTop.current ??
      (embedded
        ? positions.current[scrollTab]
        : state.profileScrollTop || positions.current[scrollTab]) ??
      0;
    pendingScrollTop.current = null;
    departingTab.current = null;
    positions.current[scrollTab] = node.scrollTop;
    layoutCover();
    markCover(node.scrollTop);
    const target = embedded && shell.platform === "pc" ? window : node;
    const scroll = () => {
      // Resizing for the next collection may clamp the document before its
      // commit. Preserve the position captured before that height write.
      if (departingTab.current === scrollTab) return;
      positions.current[scrollTab] = node.scrollTop;
      markCover(node.scrollTop, false);
      if (!isPreview)
        author.cache.set(`profile-scroll:${state.entryId}`, positions.current);
      if (!embedded) onViewChange(scrollTab, node.scrollTop);
    };
    target.addEventListener("scroll", scroll, { passive: true });
    return () => target.removeEventListener("scroll", scroll);
  }, [
    embedded,
    isPreview,
    scrollTab,
    state.entryId,
    profile?.isOwner,
    compactProfile,
    shell.activeDestination,
    shell.platform,
  ]);
  // The cover and the collections are two resting places. The scroller snaps
  // between them natively (scroll-snap-type: y mandatory on the profile with
  // a pinned photo, user-presentation.module.css): a released gesture settles
  // on one of them in a single motion, a hard flick from the photo stops at
  // the collections, and inside the collections the page scrolls freely
  // (their snap area is taller than the screen). This replaced a JavaScript
  // glide that waited for momentum to end and could rest in between (#237).
  useLayoutEffect(() => {
    if (embedded && shell.activeDestination !== "user") return;
    const header = profileHeader.current;
    const node = scrollElement();
    if (!header || !node) return;
    const measure = () => {
      const height = coverCollapse();
      const previous = collapseHeight.current;
      collapseHeight.current = height;
      layoutCover();
      markCover(node.scrollTop);
      // The card's tint is sampled again once the layout settles.
      window.clearTimeout(cardTimer.current);
      cardTimer.current = window.setTimeout(sampleCard, 150);
      if (previous <= 0 || Math.abs(height - previous) < 0.5) return;
      const top = positions.current[scrollTab] ?? node.scrollTop;
      // Loading a bio or changing viewport size must not reopen a collapsed
      // cover. Offsets inside each collection remain relative to its content.
      for (const tab of Object.keys(positions.current)) {
        const saved = positions.current[tab]!;
        if (saved >= previous - 1)
          positions.current[tab] = Math.max(height, saved + height - previous);
      }
      if (top >= previous - 1) {
        // Never past the end: Safari snaps a write past it back to the
        // collections' start.
        node.scrollTop = Math.min(
          Math.max(height, top + height - previous),
          Math.max(height, node.scrollHeight - node.clientHeight),
        );
        positions.current[scrollTab] = node.scrollTop;
        markCover(node.scrollTop);
        if (!embedded) onViewChange(scrollTab, node.scrollTop);
      }
      if (!isPreview)
        author.cache.set(`profile-scroll:${state.entryId}`, positions.current);
    };
    measure();
    const observer =
      typeof ResizeObserver === "undefined"
        ? null
        : new ResizeObserver(measure);
    // The cover's height lives partly in its padding (svh), so watch the
    // border box; the identity can also move inside an unchanged cover.
    observer?.observe(header, { box: "border-box" });
    if (identityPanel.current) observer?.observe(identityPanel.current);
    // The snap positions follow the viewport too (svh/dvh, rotation).
    window.addEventListener("resize", measure);
    return () => {
      observer?.disconnect();
      window.removeEventListener("resize", measure);
    };
  }, [
    embedded,
    isPreview,
    scrollTab,
    state.entryId,
    compactProfile,
    shell.activeDestination,
    shell.platform,
  ]);
  const showCompleteProfile = () => {
    const node = scrollElement();
    if (!node) return;
    collectionReturn.current = {
      tab: viewTab,
      bodyOffset: Math.max(0, node.scrollTop - coverCollapse()),
    };
    node.scrollTop = 0;
    positions.current[viewTab] = 0;
    markCover(0);
    if (!isPreview)
      author.cache.set(`profile-scroll:${state.entryId}`, positions.current);
    if (!embedded) onViewChange(viewTab, 0);
    identityHead.current
      ?.querySelector<HTMLElement>("h1")
      ?.focus({ preventScroll: true });
  };
  const enterCollection = () => {
    const node = scrollElement(),
      remembered = collectionReturn.current;
    const top = compactProfile
      ? coverCollapse() +
        (remembered?.tab === viewTab ? remembered.bodyOffset : 0)
      : restStage();
    collectionReturn.current = null;
    if (!node || top <= 0) return;
    node.scrollTo?.({
      top,
      behavior: window.matchMedia?.("(prefers-reduced-motion: reduce)").matches
        ? "auto"
        : "smooth",
    });
    root.current
      ?.querySelector<HTMLElement>('[role="tab"][aria-selected="true"]')
      ?.focus({ preventScroll: true });
  };
  const panels = Object.fromEntries(
    tabs.map((tab) => [
      tab,
      <div className={styles.panelContent}>
        {!isPreview &&
          shell.feedLayout === "single" &&
          ownProfile &&
          profile &&
          tab === "works" && (
            <div className={styles.profileCollectionTools}>
              <DraftsCard
                accountId={profile.id}
                active={
                  viewTab === "works" &&
                  (!embedded || shell.activeDestination === "user")
                }
                presentation="tool"
              />
            </div>
          )}
        {isPreview ? (
          <div>
            <p>暂无可显示的内容</p>
          </div>
        ) : denied ? null : (
          <ProfileList
            key={`${viewerId ?? "guest"}:${id}:${tab}:${state.entryId}`}
            authorId={id}
            tab={tab}
            entryId={state.entryId}
            owner={owner}
            active={
              tab === viewTab &&
              (!embedded ||
                (shell.activeDestination === "user" &&
                  !shell.activeProfile &&
                  !shell.activeContent &&
                  !shell.activeEditor)) &&
              !modal &&
              !people
            }
          />
        )}
      </div>,
    ]),
  ) as Record<(typeof tabs)[number], ReactNode>;
  const name = profile?.displayName ?? (id ? "作者主页" : "访客");
  // One URL draws the photo, the compact cover and the frost, and its tint is
  // sampled from that same image.
  const cover = coverSrc(profile?.background);
  const coverTint = tint && tint.src === cover ? tint : null;
  const coverCardTint = card && card.src === cover ? card : null;
  const coverRatio =
    profile?.background?.width && profile.background.height
      ? profile.background.width / profile.background.height
      : null;
  // Over a photo the identity's text and the owner's pencil wear the dark
  // theme. The avatar does not: the avatar editor opens inside it, in the
  // reader's own theme.
  const coverTheme = profile?.background ? "dark" : undefined;
  // The frost and the glass card, drawn in whichever photo layer the identity
  // rests over: the compact cover when pinned, the photo when free.
  const coverGlassCard = profile?.background && (
    <>
      <span
        aria-hidden="true"
        className={styles.coverGlass}
        style={{
          backgroundImage: `url(${JSON.stringify(coverSrc(profile.background))})`,
        }}
      />
      <span aria-hidden="true" className={styles.coverCard} />
    </>
  );
  return (
    <section
      ref={root}
      role={embedded || insideDialog ? "region" : "dialog"}
      aria-modal={embedded || insideDialog ? undefined : true}
      aria-label={embedded ? "用户主页" : "作者主页"}
      className={`${embedded ? styles.page : styles.overlay} ${styles.coverRoot}`}
      style={
        {
          ...(coverTint && {
            "--cover-tint": coverTint.color,
            "--cover-shade-photo": coverTint.shade,
          }),
          ...(coverCardTint && {
            "--cover-card-tint": coverCardTint.tint,
            "--cover-card-alpha": coverCardTint.alpha,
          }),
          ...(coverRatio && { "--cover-ratio": coverRatio }),
        } as CSSProperties
      }
      data-author-profile={id ?? "guest"}
      data-compact-author={compactProfile ? "" : undefined}
      data-cover-photo={profile?.background ? "" : undefined}
    >
      {profile?.background && (
        // The first resting place for native snapping: the page's top (#237).
        <span aria-hidden="true" className={styles.coverSnapTop} />
      )}
      {/* The photo: a sticky layer behind the identity, the tabs and the
          collections, so the compositor holds it at the top (#237). */}
      <div className={styles.profileCover} aria-label="主页背景">
        {profile?.background && (
          <div className={styles.coverPhoto}>
            <img
              src={coverSrc(profile.background)}
              alt=""
              onLoad={(event) => {
                const image = event.currentTarget;
                const src = image.getAttribute("src") ?? "";
                void decoded(image).then(() => {
                  // A newer photo may have replaced this one meanwhile.
                  if (image.getAttribute("src") !== src) return;
                  const colors = coverColors(image);
                  setTint(
                    colors
                      ? { src, color: colors.tint, shade: colors.shade }
                      : null,
                  );
                  sampleCard();
                });
              }}
            />
            {coverGlassCard}
          </div>
        )}
      </div>
      {profile?.background && (
        // The compact cover: the photo's top part again, sticky over the
        // collections, so they pass under it rather than over the photo. A
        // pinned cover's frost and glass card are here.
        <div aria-hidden="true" className={styles.coverCompact}>
          <img
            src={coverSrc(profile.background)}
            alt=""
            loading="lazy"
            decoding="async"
          />
          {coverGlassCard}
        </div>
      )}
      <header ref={topBar} className={`${styles.header} ${styles.coverHeader}`}>
        {embedded && headerStart ? (
          headerStart
        ) : (
          <button
            type="button"
            ref={backButtonRef}
            aria-label="返回"
            className="yoyi-icon-button"
            onClick={onClose}
          >
            <Icon name="back" />
          </button>
        )}
        {compactProfile && profile ? (
          <button
            ref={authorSummary}
            type="button"
            className={styles.profileSummary}
            aria-label={`查看${name}的完整资料`}
            aria-hidden="true"
            inert
            onClick={() =>
              root.current?.hasAttribute("data-profile-condensed")
                ? showCompleteProfile()
                : enterCollection()
            }
            data-profile-summary=""
          >
            <span className={styles.summaryAvatar} aria-hidden="true">
              {profile.avatar ? (
                <img
                  src={avatarThumbSrc(profile.avatar)}
                  alt=""
                  width={32}
                  height={32}
                />
              ) : (
                name.slice(0, 1)
              )}
            </span>
            <span className={styles.summaryCopy}>
              <strong>{name}</strong>
              <span>{profile.studioName || `@${profile.handle}`}</span>
            </span>
            <span className={styles.summaryDisclosure} aria-hidden="true">
              资料
              <svg viewBox="0 0 24 24">
                <path d="m6 14 6-6 6 6" />
              </svg>
            </span>
            <span className={styles.summaryReturn}>
              返回{labels[viewTab]}展读
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <path d="m6 9.5 6 6 6-6" />
              </svg>
            </span>
          </button>
        ) : (
          <span />
        )}
        {owner && !(embedded && shell.desktop) ? (
          <nav className={styles.profileActions} aria-label="主页管理">
            <button
              type="button"
              aria-label="设置"
              className="yoyi-icon-button"
              onClick={(event) =>
                onOpenSettings
                  ? shell.requestSettings(event.currentTarget, onOpenSettings)
                  : setModal("settings")
              }
            >
              <Icon name="settings" />
            </button>
          </nav>
        ) : (
          <span />
        )}
      </header>
      <section
        ref={profileHeader}
        className={`${styles.profile} ${styles.coverProfile}`}
        aria-label="用户资料"
        data-profile-background-slot=""
      >
        {ownProfile && (
          <button
            type="button"
            data-theme={coverTheme}
            aria-label="编辑主页背景"
            className={styles.backgroundEdit}
            onClick={() => setModal("background")}
          >
            <Icon name="edit" />
          </button>
        )}
        <div
          ref={identityPanel}
          className={`${styles.profileIdentity} ${styles.coverIdentity}`}
        >
          <div ref={identityHead} className={styles.coverHead}>
            {ownProfile && profile ? (
              <AvatarEntry profile={profile} className={styles.avatar}>
                {profile.avatar ? (
                  <img
                    {...avatarImage(profile.avatar, 80)}
                    alt=""
                    width={80}
                    height={80}
                  />
                ) : (
                  <span>{name.slice(0, 1)}</span>
                )}
              </AvatarEntry>
            ) : (
              <div
                className={styles.avatar}
                role="img"
                aria-label={`${name}的头像`}
              >
                {profile?.avatar ? (
                  <img
                    {...avatarImage(profile.avatar, 80)}
                    alt=""
                    width={80}
                    height={80}
                  />
                ) : (
                  <span>{name.slice(0, 1)}</span>
                )}
              </div>
            )}
            <div
              className={`${styles.identity} ${styles.coverNames}`}
              data-theme={coverTheme}
            >
              <h1 tabIndex={-1}>{name}</h1>
              {profile && (
                <p className={styles.coverMeta}>
                  {profile.studioName && (
                    <StudioName value={profile.studioName} prominent />
                  )}
                  <span>@{profile.handle}</span>
                </p>
              )}
            </div>
          </div>
          {profile ? (
            <>
              {profile.bio && (
                <p className={styles.coverBio} data-theme={coverTheme}>
                  {profile.bio}
                </p>
              )}
              {!isPreview && (
                <p
                  className={styles.coverBio}
                  data-theme={coverTheme}
                  data-profile-ip-location=""
                >
                  IP 属地：{profile.ipLocation ?? "属地暂不可用"}
                </p>
              )}
              <div className={styles.coverBar} data-theme={coverTheme}>
                {!isPreview && !embedded ? (
                  <AndroidOpenInApp authorId={profile.id} />
                ) : null}
                {compactProfile && !profile.background && (
                  <button
                    type="button"
                    className={styles.collectionEntry}
                    onClick={enterCollection}
                  >
                    查看{labels[viewTab]}
                  </button>
                )}
                {!isPreview &&
                  (profile.totals.following !== null ||
                    profile.totals.followers !== null) && (
                    <div className={styles.coverCounts}>
                      {profile.totals.following !== null && (
                        <button
                          type="button"
                          className={styles.coverCount}
                          onClick={() => setPeople("following")}
                        >
                          关注{" "}
                          <strong className={styles.relationshipCount}>
                            {profile.totals.following}
                          </strong>
                        </button>
                      )}
                      {profile.totals.followers !== null && (
                        <button
                          type="button"
                          className={styles.coverCount}
                          onClick={() => setPeople("followers")}
                        >
                          粉丝{" "}
                          <strong className={styles.relationshipCount}>
                            {profile.totals.followers}
                          </strong>
                        </button>
                      )}
                    </div>
                  )}
                {preview ? (
                  preview.self ? null : (
                    <div className={styles.coverActions}>
                      <button
                        type="button"
                        aria-pressed={profile.following}
                        className={`${profile.following ? media.secondaryButton : `${media.primaryButton} ${styles.coverPrimary}`} ${styles.coverButton}`}
                        onClick={() =>
                          preview.onFollowChange(!profile.following)
                        }
                      >
                        {profile.following ? "取消关注" : "关注"}
                      </button>
                    </div>
                  )
                ) : !profile.isOwner && author.viewer ? (
                  <div className={styles.coverActions}>
                    <button
                      type="button"
                      aria-pressed={profile.following}
                      className={`${profile.following ? media.secondaryButton : `${media.primaryButton} ${styles.coverPrimary}`} ${styles.coverButton}`}
                      onClick={async () => {
                        try {
                          await authorClient.command("relationships/follow", {
                            requestId: requestIdentity(),
                            targetId: profile.id,
                            enabled: !profile.following,
                          });
                          if (!profile.following)
                            trackAnalytics({
                              name: "follow",
                              surface: "profile",
                              targetType: "profile",
                              targetId: profile.id,
                            });
                          save();
                          author.mutate();
                        } catch (e) {
                          author.notify(
                            e instanceof Error ? e.message : "关注未完成",
                          );
                        }
                      }}
                    >
                      {profile.following ? "取消关注" : "关注"}
                    </button>
                    {directEntry && (
                      <button
                        type="button"
                        className={`${media.secondaryButton} ${styles.coverButton}`}
                        data-profile-direct-message=""
                        aria-label={`给 ${profile.displayName} 发私信`}
                        onClick={() => {
                          // Opening never sends: the first submit in the
                          // message center creates the canonical pair.
                          directEntry.openWith(
                            profile.id,
                            profile.displayName,
                            profile.studioName,
                          );
                          onClose();
                        }}
                      >
                        私信
                      </button>
                    )}
                    <ProfileMoreMenu
                      name={profile.displayName}
                      targetId={profile.id}
                      onBlock={async () => {
                        if (
                          !window.confirm(
                            `屏蔽 ${profile.displayName}？双方的关注将移除。`,
                          )
                        )
                          return;
                        try {
                          await authorClient.command("relationships/block", {
                            requestId: requestIdentity(),
                            targetId: profile.id,
                            enabled: true,
                          });
                          // Their works no longer open from what this
                          // page holds, nor from reads still in progress.
                          forgetAuthorWorkSnapshots(profile.id);
                          author.mutate();
                          onClose();
                        } catch (e) {
                          author.notify(
                            e instanceof Error ? e.message : "屏蔽未完成",
                          );
                        }
                      }}
                    />
                  </div>
                ) : !profile.isOwner ? (
                  <div className={styles.coverActions}>
                    <a
                      href={author.signInHref}
                      className={`${media.primaryButton} ${styles.coverButton} ${styles.coverPrimary}`}
                    >
                      登录后关注
                    </a>
                    <ReportMenu target={{ type: "user", id: profile.id }} />
                  </div>
                ) : null}
              </div>
            </>
          ) : !id ? (
            <>
              <p className={styles.coverBio}>
                无需登录即可浏览与搜索。登录后可跨设备收藏、喜欢、关注。
              </p>
              <div className={styles.coverBar}>
                <div className={styles.coverActions}>
                  <a
                    href={author.signInHref}
                    className={`${media.primaryButton} ${styles.coverButton} ${styles.coverPrimary}`}
                  >
                    登录
                  </a>
                </div>
              </div>
            </>
          ) : null}
          {error && (
            <p role="alert" data-theme={coverTheme}>
              {error}
            </p>
          )}
        </div>
        {profile?.background && (
          <span
            key={chin === "cover" ? `cover:${coverTint?.shade ?? ""}` : chin}
            aria-hidden="true"
            className={styles.coverChin}
            data-chin={chin}
          />
        )}
        {profile?.background && (
          <button
            ref={scrollHint}
            type="button"
            className={styles.scrollHint}
            aria-label={`向下查看${labels[viewTab as (typeof tabs)[number]] ?? "内容"}`}
            onClick={enterCollection}
          >
            <svg viewBox="0 0 24 24" aria-hidden="true" focusable="false">
              <path d="M6 9.5l6 6 6-6" />
            </svg>
          </button>
        )}
      </section>
      <section className={styles.userContent} aria-label="用户内容">
        <div className={styles.tabs} role="tablist" aria-label="用户内容分类">
          {visibleTabs.map((tab) => (
            <button
              type="button"
              key={tab}
              role="tab"
              id={`${tabId}-${tab}`}
              aria-controls={`${tabId}-panel-${tab}`}
              aria-selected={viewTab === tab}
              tabIndex={viewTab === tab ? 0 : -1}
              onClick={() => pager.current?.scrollToKey(tab)}
              onKeyDown={(event) => {
                const index = visibleTabs.indexOf(tab);
                const next =
                  event.key === "ArrowRight"
                    ? visibleTabs[Math.min(index + 1, visibleTabs.length - 1)]
                    : event.key === "ArrowLeft"
                      ? visibleTabs[Math.max(0, index - 1)]
                      : undefined;
                if (next) {
                  event.preventDefault();
                  pager.current?.scrollToKey(next);
                  root.current
                    ?.querySelector<HTMLElement>(`[id="${tabId}-${next}"]`)
                    ?.focus({ preventScroll: true });
                }
              }}
            >
              {labels[tab]}
            </button>
          ))}
          <span
            aria-hidden
            className={styles.tabIndicator}
            style={{
              width: `${100 / visibleTabs.length}%`,
              transform: `translateX(${progress * 100}%)`,
            }}
          />
        </div>
        <HorizontalPager
          ref={pager}
          frameAttributes={{ "data-profile-tab-pager": "" }}
          keys={visibleTabs}
          activeKey={viewTab as (typeof tabs)[number]}
          onCommit={changeTab}
          onBeforeCommit={() => {
            positions.current[viewTab] =
              scrollElement()?.scrollTop ?? positions.current[viewTab] ?? 0;
            departingTab.current = viewTab;
          }}
          onProgress={setProgress}
          panels={panels}
          platform={shell.platform}
          scrollOwner="document"
          visible={
            (!embedded || shell.activeDestination === "user") &&
            modal === null &&
            people === null
          }
          frameClassName={styles.pager}
          panelClassName={styles.panel}
          panelAttributes={(tab) => ({ "data-author-panel": tab })}
          panelId={(tab) => `${tabId}-panel-${tab}`}
          panelLabelledBy={(tab) => `${tabId}-${tab}`}
        />
      </section>
      {ownProfile && profile && modal === "edit" && (
        <ProfileEditor
          profile={profile}
          onClose={() => setModal("settings")}
          onSaved={save}
        />
      )}
      {ownProfile && profile && modal === "background" && (
        <ProfileBackgroundEditor
          profile={profile}
          header={profileHeader}
          onClose={() => setModal(null)}
          onSaved={save}
        />
      )}
      {!isPreview &&
        people &&
        profile &&
        (ownProfile || profile.privacy[people] === "public") && (
          <PeopleList
            key={`${author.viewer?.id ?? "guest"}:${profile.id}:${people}`}
            id={profile.id}
            list={people}
            owner={ownProfile}
            revision={author.revision}
            onClose={() => setPeople(null)}
          />
        )}
      {owner && modal === "settings" && (
        <ProfileSettings
          key={profile?.id ?? "guest"}
          profile={profile}
          onDeparture={() =>
            authReturn?.consumeView(
              `profile-settings:${state.entryId}`,
              authReturnView,
            )
          }
          onClose={() => {
            authReturn?.consumeView(
              `profile-settings:${state.entryId}`,
              authReturnView,
            );
            setModal(null);
          }}
          onSaved={save}
          onEdit={
            ownProfile
              ? () => {
                  authReturn?.consumeView(
                    `profile-settings:${state.entryId}`,
                    authReturnView,
                  );
                  setModal("edit");
                }
              : undefined
          }
        />
      )}
    </section>
  );
};
export const MyComments = ({
  entryId,
  onOpenContent,
}: {
  entryId: string;
  /**
   * A host that owns a modal (the message center) opens the target after it
   * has finished closing. Every target, Articles included, goes through it.
   */
  onOpenContent?:
    ((target: DiscussionTarget, opener: HTMLElement) => void) | undefined;
}) => {
  const author = useAuthors(),
    shell = useProductShell();
  const cacheKey = `own-comments:${author.viewer?.id}:${entryId}`;
  type Snapshot = { items: OwnComment[]; page: number; total: number };
  const [snapshot, setSnapshot] = useState<Snapshot>(
    () =>
      (author.cache.get(cacheKey) as Snapshot) ?? {
        items: [],
        page: 0,
        total: 0,
      },
  );
  const { items, page, total } = snapshot;
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [pendingDelete, setPendingDelete] = useState<{
    readonly id: string;
    readonly opener: HTMLElement | null;
  } | null>(null);
  const snapshotRef = useRef(snapshot);
  snapshotRef.current = snapshot;
  const lock = useRef(false),
    epoch = useRef(0),
    failed = useRef<number | null>(null),
    deletionLock = useRef(false);
  const saveSnapshot = (next: Snapshot) => {
    snapshotRef.current = next;
    setSnapshot(next);
    author.cache.set(cacheKey, next);
  };
  const load = async (n = 0) => {
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    setError("");
    const run = epoch.current;
    try {
      const last = n || Math.max(1, snapshotRef.current.page);
      const collected: OwnComment[] = [];
      let count = 0;
      for (let current = n || 1; current <= last; current++) {
        const result = await authorClient.comments(current);
        if (run !== epoch.current) return;
        collected.push(...result.items);
        count = result.total;
      }
      const merged =
        n > 1 ? [...snapshotRef.current.items, ...collected] : collected;
      saveSnapshot({
        items: [...new Map(merged.map((item) => [item.id, item])).values()],
        page: last,
        total: count,
      });
      failed.current = null;
    } catch (e) {
      if (run === epoch.current) {
        failed.current = n;
        setError(e instanceof Error ? e.message : "评论记录不可用");
      }
    } finally {
      if (run === epoch.current) {
        lock.current = false;
        setBusy(false);
      }
    }
  };
  useEffect(() => {
    setPendingDelete(null);
  }, [author.viewer?.id]);
  const deleteCommentBody = async (id: string) => {
    if (deletionLock.current) return;
    deletionLock.current = true;
    const run = epoch.current;
    try {
      await authorClient.command(
        `discussion/items/${id}/branch`,
        { requestId: requestIdentity() },
        "DELETE",
      );
      if (run !== epoch.current) return;
      const nextItems = snapshotRef.current.items.filter(
        (current) => current.id !== id && current.rootId !== id,
      );
      const removed = snapshotRef.current.items.length - nextItems.length;
      saveSnapshot({
        ...snapshotRef.current,
        items: nextItems,
        total: Math.max(0, snapshotRef.current.total - removed),
      });
      await load();
      author.mutate();
    } catch (e) {
      if (run === epoch.current)
        setError(e instanceof Error ? e.message : "删除失败");
    } finally {
      deletionLock.current = false;
    }
  };
  useEffect(() => {
    void load();
    return () => {
      epoch.current++;
      lock.current = false;
    };
  }, [author.viewer?.id, author.revision]);
  return (
    <section>
      <h2>我的评论</h2>
      <p className="phase4-muted">
        仅自己可见。不可用的第三方内容不显示上下文。
      </p>
      <ul className="phase4-comment-list">
        {items.map((item) => (
          <li key={item.id}>
            <p>
              <InlineCommentBody
                text={item.text}
                images={item.deleted ? undefined : item.images}
              />
            </p>
            <small>{new Date(item.createdAt).toLocaleString()}</small>
            <div className="phase4-actions">
              {item.target ? (
                <button
                  type="button"
                  onClick={(event) => {
                    author.cache.set("discussion-location", {
                      target: item.target,
                      id: item.id,
                    });
                    const target = item.target!;
                    const opener = event.currentTarget;
                    if (onOpenContent) onOpenContent(target, opener);
                    else if (target.type === "article") {
                      // content-community-completion-v1: an Article discussion
                      // opens through the editorial reader, a topic overlay of
                      // the discussion destination (openTopic refuses from
                      // any other destination).
                      shell.navigatePrimary("discussion");
                      requestAnimationFrame(() =>
                        shell.openTopic(target.id, opener, 0),
                      );
                    } else shell.openContent(target, opener);
                  }}
                >
                  前往评论位置
                </button>
              ) : (
                <span>目标内容或讨论已不可用</span>
              )}
              {!item.deleted && (
                <button
                  type="button"
                  onClick={(event) => {
                    if (deletionLock.current) return;
                    setPendingDelete({
                      id: item.id,
                      opener: event.currentTarget,
                    });
                  }}
                >
                  删除
                </button>
              )}
            </div>
          </li>
        ))}
      </ul>
      {items.length < total && (
        <button
          className="phase4-button"
          disabled={busy}
          onClick={() => void load(page + 1)}
        >
          加载更多
        </button>
      )}
      {busy && <p role="status">读取中…</p>}
      {error && (
        <p role="alert">
          {error}
          <button
            type="button"
            disabled={busy}
            onClick={() => void load(failed.current ?? 0)}
          >
            重试读取
          </button>
        </p>
      )}
      {pendingDelete === null ? null : (
        <CommentDeleteDialog
          onCancel={() => setPendingDelete(null)}
          onConfirm={() => {
            const id = pendingDelete.id;
            setPendingDelete(null);
            void deleteCommentBody(id);
          }}
          opener={pendingDelete.opener}
        />
      )}
    </section>
  );
};

export const AuthorProfileOverlay = (
  props: ProductShellProfileOverlayRenderProps & AuthorProfilePresentationProps,
) => {
  const author = useAuthors();
  const preview = props.preview;
  return (
    <ScopedAuthorProfile
      key={`${preview ? "preview" : (author.viewer?.id ?? "guest")}:${props.state.entryId}`}
      {...props}
      preview={preview}
    />
  );
};

/** An in-flow primary destination; the shell owns its vertical scroll and Back. */
export const AuthorProfilePage = ({
  onBack,
  headerStart,
  onOpenSettings,
  entryId = "primary-user",
}: {
  onBack: () => void;
  headerStart?: ReactNode;
  onOpenSettings?: ((opener?: HTMLElement) => void) | undefined;
  entryId?: string;
}) => {
  const author = useAuthors();
  return (
    <ScopedAuthorProfilePage
      key={`${author.viewer?.id ?? "guest"}:${entryId}`}
      onBack={onBack}
      headerStart={headerStart}
      onOpenSettings={onOpenSettings}
      entryId={entryId}
    />
  );
};
const ScopedAuthorProfilePage = ({
  onBack,
  headerStart,
  onOpenSettings,
  entryId,
}: {
  onBack: () => void;
  headerStart?: ReactNode;
  onOpenSettings?: ((opener?: HTMLElement) => void) | undefined;
  entryId: string;
}) => {
  const author = useAuthors();
  const cacheKey = `primary-profile-tab:${author.viewer?.id ?? "guest"}:${entryId}`;
  const selectedTab = useRef<(typeof tabs)[number]>("works");
  const authReturnView = useAuthReturnView(
    `primary-profile:${entryId}`,
    () => ({ tab: selectedTab.current }),
  );
  const [tab, setTab] = useState<(typeof tabs)[number]>(() => {
    const saved = authReturnView?.tab ?? author.cache.get(cacheKey);
    return tabs.includes(saved as (typeof tabs)[number])
      ? (saved as (typeof tabs)[number])
      : "works";
  });
  selectedTab.current = tab;
  const backButtonRef = useRef<HTMLButtonElement>(null);
  return (
    <ScopedAuthorProfile
      embedded
      headerStart={headerStart}
      onOpenSettings={onOpenSettings}
      state={{
        kind: "profile",
        version: 2,
        authorId: author.viewer?.id ?? null,
        entryId,
        tab,
        profileScrollTop: 0,
        sourceDestination: "home",
        sourceScrollTop: 0,
      }}
      backButtonRef={backButtonRef}
      onClose={onBack}
      onViewChange={(next) => {
        const selected = next === "comments" ? "works" : next;
        author.cache.set(cacheKey, selected);
        setTab(selected);
      }}
    />
  );
};
