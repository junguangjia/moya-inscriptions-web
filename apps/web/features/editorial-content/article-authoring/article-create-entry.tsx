"use client";

import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { useAuthors } from "../../authors/author-context";
import { useHomeTimelineActive } from "../../home/active-home-feed";
import { TimelineEntryPickerSheet } from "../../home/timeline/timeline-detail";
import { useProductShell } from "../../product-shell/product-shell";
import { CreateWorkAction } from "../../publishing/create-action";
import { CreateActionMenu } from "../../publishing/create-action-menu";
import { usePublishingEntry } from "../../publishing/publishing-entry";
import { EditorDialog } from "../../publishing/ui/editor/editor-dialog";
import { useEditorLayout } from "../../publishing/ui/editor/editor-layout";
import { ThreadProposalComposer } from "../../threads/thread-proposal-composer";
import { useThreadProposalState } from "../../threads/thread-proposal-provider";
import {
  THREAD_PROPOSAL_ORPHAN_NOTICE,
  useThreadProposal,
} from "../../threads/use-thread-proposal";
import { useArticleAvailability } from "./article-availability";
import styles from "./article-authoring.module.css";
import {
  ARTICLE_DRAFT_ORPHAN_NOTICE,
  useArticleDraftCreation,
} from "./use-article-draft-creation";

import type { CreateActionMenuItem } from "../../publishing/create-action-menu";
import type { ThreadProposal } from "../../threads/use-thread-proposal";

/** The dock action's name on 讨论, and its menu's and dialog's. */
export const DISCUSSION_CREATE_LABEL = "发起讨论";
/** The dock action's name on Home and 用户, and the desktop dialog's. */
export const CONTENT_CREATE_LABEL = "发布内容";
export const THREAD_PROPOSAL_CHOICE = "提出话题";
export const ARTICLE_WRITE_CHOICE = "写专题";
/** A draft was confirmed but the shell refused its editor. */
export const ARTICLE_DRAFT_EDITOR_REFUSED_NOTICE =
  "专题草稿已创建，请从草稿箱继续编辑。";

/** One animation frame, or a macrotask where frames are unavailable. */
const nextFrame = (callback: () => void) => {
  if (typeof window.requestAnimationFrame === "function")
    window.requestAnimationFrame(callback);
  else setTimeout(callback, 0);
};

/** The opener can take the focus back: still on the page and not hidden. */
const canTakeFocus = (element: HTMLElement | null): element is HTMLElement =>
  element !== null &&
  element.isConnected &&
  element.closest('[inert], [hidden], [aria-hidden="true"]') === null;

/**
 * The dock's one create action and what it opens, by destination and layout
 * (#244 r4, #390 r2 D2–D4).
 *
 * - A kept editor session or background publication resumes first on every
 *   destination (CreateWorkAction), drawn over the current glyph.
 * - Home and 用户: ＋ named 发布内容. On the phone layout it opens the editor
 *   straight on its start screen, which offers 专题 (or 时间轴) and 草稿箱
 *   itself. On the desktop layout it opens the 发布内容 dialog: 作品 ·
 *   专题文章 · 草稿箱, where 专题文章 opens the own profile under the article
 *   editor. While Home shows its 时间轴 feed, 时间轴 takes 专题文章's place: it
 *   opens the entry picker in the timeline's sheet, and a chosen entry opens
 *   a new work with 关联词条 set; 取消 or 不关联词条 opens nothing.
 * - 讨论: the glyph becomes a speech bubble, named 发起讨论. On the phone
 *   layout a floating menu offers 提出话题 · 写专题; on the desktop layout the
 *   发起讨论 dialog offers the same. 写专题 creates an empty 专题文章 draft and
 *   opens its editor over 讨论 with no profile step, so Back returns to 讨论.
 *   提出话题 opens the composer, and a published Thread opens on 讨论. If the
 *   shell left 讨论 while the draft was created (a system or browser Back),
 *   no editor opens and a notice says the draft is in the draft box.
 *
 * The Thread proposal is passed to the composer, so a proposal whose outcome
 * is unknown outlives the composer, and reopening it shows the locked text and
 * 重试确认发布 (#390 r2 M-3). It comes from `ThreadProposalProvider` when the
 * application has one, so it also outlives this entry, which the navigation
 * remounts when a desktop window crosses the wide-layout width; elsewhere the
 * entry owns it, as it owns the article draft creation. With articles off it
 * is the plain 发布作品 ＋.
 */
export const ArticleCreateEntry = () => {
  const shared = useThreadProposalState();
  return shared === null ? (
    <LocalProposalEntry />
  ) : (
    <DockCreateEntry proposal={shared} />
  );
};

/** No provider above (other compositions, tests): the entry owns it. */
const LocalProposalEntry = () => {
  const proposal = useThreadProposal();
  return <DockCreateEntry proposal={proposal} />;
};

const DockCreateEntry = ({
  proposal,
}: {
  readonly proposal: ThreadProposal;
}) => {
  const author = useAuthors();
  const shell = useProductShell();
  const work = usePublishingEntry();
  const articleEnabled = useArticleAvailability();
  const layout = useEditorLayout();
  const article = useArticleDraftCreation();
  const homeTimeline = useHomeTimelineActive();
  const opener = useRef<HTMLElement | null>(null);
  // The live destination, for an answer that outlives the render that asked.
  const destination = useRef(shell.activeDestination);
  destination.current = shell.activeDestination;
  const [choice, setChoice] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const [composerOpen, setComposerOpen] = useState(false);
  const [entryPicking, setEntryPicking] = useState(false);

  const discussion = shell.activeDestination === "discussion";
  const menuMode =
    discussion &&
    layout === "phone" &&
    author.viewer !== null &&
    !author.checking;
  // Loose checks: a shell double without these fields reads as closed.
  const overlayOpen =
    shell.activeEditor != null ||
    shell.activeTopicId != null ||
    shell.activeContent != null ||
    shell.activeProfile != null ||
    shell.activeFeedViewer != null ||
    shell.activeViewerMediaId != null ||
    shell.settingsOpen === true;

  // Everything open belongs to the previous account.
  useEffect(() => {
    setChoice(false);
    setMenuOpen(false);
    setComposerOpen(false);
    setEntryPicking(false);
  }, [author.viewer?.id]);

  // The menu and the dialog offer the destination's choices.
  useEffect(() => {
    setMenuOpen(false);
    setChoice(false);
  }, [shell.activeDestination]);

  useEffect(() => {
    if (overlayOpen || !menuMode) setMenuOpen(false);
  }, [overlayOpen, menuMode]);

  const closeMenu = () => {
    setMenuOpen(false);
    opener.current?.focus({ preventScroll: true });
  };

  /** Home and 用户 on the desktop layout: the editor over the own profile. */
  const createArticle = async () => {
    const ownerId = author.viewer?.id;
    const id = await article.create();
    if (id === null || ownerId === undefined) return;
    const button = opener.current;
    if (button === null || !button.isConnected) {
      setChoice(false);
      author.notify(ARTICLE_DRAFT_ORPHAN_NOTICE);
      return;
    }
    author.cache.set(`drafts-box-return:${ownerId}`, "article");
    // Give the editor the existing own Works profile as its real predecessor.
    shell.openProfile(null, button);
    setChoice(false);
    if (!shell.openEditor({ type: "article-draft", id }, button))
      author.notify(ARTICLE_DRAFT_EDITOR_REFUSED_NOTICE);
  };

  /** 讨论's 写专题 on both layouts: the editor over 讨论, no profile step. */
  const writeArticleHere = async () => {
    const id = await article.create();
    if (id === null) return;
    setMenuOpen(false);
    setChoice(false);
    const button = opener.current;
    // The editor opens only over 讨论: a Back that moved the shell while the
    // draft was created leaves it in the draft box, as a dock that left does.
    if (
      button === null ||
      !button.isConnected ||
      destination.current !== "discussion"
    ) {
      author.notify(ARTICLE_DRAFT_ORPHAN_NOTICE);
      return;
    }
    if (!shell.openEditor({ type: "article-draft", id }, button)) {
      author.notify(ARTICLE_DRAFT_EDITOR_REFUSED_NOTICE);
      // The item that held the focus left with the menu: back to the action.
      nextFrame(() => {
        if (canTakeFocus(button)) button.focus({ preventScroll: true });
      });
    }
  };

  const openComposer = () => {
    setMenuOpen(false);
    setChoice(false);
    setComposerOpen(true);
  };

  const articleLabel = (idle: string) =>
    article.creating ? "正在创建…" : article.retrying ? "重试确认创建" : idle;
  const articleUnavailable =
    article.creating || author.checking || author.sessionError;

  if (!articleEnabled) return <CreateWorkAction />;

  const menuItems: readonly CreateActionMenuItem[] = [
    {
      key: "thread",
      label: THREAD_PROPOSAL_CHOICE,
      disabled: article.creating,
      onChoose: openComposer,
    },
    {
      key: "article",
      label: articleLabel(ARTICLE_WRITE_CHOICE),
      busy: article.creating,
      disabled: articleUnavailable,
      onChoose: () => void writeArticleHere(),
    },
  ];

  return (
    <>
      <CreateWorkAction
        newLabel={discussion ? DISCUSSION_CREATE_LABEL : CONTENT_CREATE_LABEL}
        glyph={discussion ? "discussion" : "plus"}
        popup={menuMode ? "menu" : "dialog"}
        expanded={menuMode ? menuOpen : undefined}
        onNew={(button) => {
          if (author.checking) return;
          if (author.viewer === null) {
            shell.openProfile(null, button);
            return;
          }
          opener.current = button;
          if (discussion) {
            if (layout === "phone") {
              if (!menuOpen) {
                article.clearNotice();
                setMenuOpen(true);
              } else if (!article.creating) closeMenu();
              return;
            }
            article.clearNotice();
            setChoice(true);
            return;
          }
          if (layout === "phone") {
            work.openEditor({ type: "new" }, button);
            return;
          }
          article.clearNotice();
          setChoice(true);
        }}
      />
      {menuOpen && menuMode ? (
        <CreateActionMenu
          label={DISCUSSION_CREATE_LABEL}
          items={menuItems}
          notice={article.notice}
          dismissible={!article.creating}
          onDismiss={closeMenu}
        />
      ) : null}
      {choice ? (
        <EditorDialog
          title={discussion ? DISCUSSION_CREATE_LABEL : CONTENT_CREATE_LABEL}
          cancellable={!article.creating}
          {...(discussion ? { dataName: "discussion-create" } : {})}
          onCancel={() => setChoice(false)}
        >
          <div className={styles.actions}>
            {discussion ? (
              <>
                <button
                  type="button"
                  disabled={article.creating}
                  onClick={openComposer}
                >
                  {THREAD_PROPOSAL_CHOICE}
                </button>
                <button
                  type="button"
                  aria-busy={article.creating || undefined}
                  disabled={articleUnavailable}
                  onClick={() => void writeArticleHere()}
                >
                  {articleLabel(ARTICLE_WRITE_CHOICE)}
                </button>
              </>
            ) : (
              <>
                <button
                  type="button"
                  disabled={article.creating}
                  onClick={() => {
                    setChoice(false);
                    if (opener.current !== null)
                      work.openEditor({ type: "new" }, opener.current);
                  }}
                >
                  作品
                </button>
                {homeTimeline ? (
                  <button
                    type="button"
                    aria-haspopup="dialog"
                    disabled={article.creating}
                    onClick={() => {
                      setChoice(false);
                      setEntryPicking(true);
                    }}
                  >
                    时间轴
                  </button>
                ) : (
                  <button
                    type="button"
                    disabled={articleUnavailable}
                    onClick={() => void createArticle()}
                  >
                    {articleLabel("专题文章")}
                  </button>
                )}
                <button
                  type="button"
                  disabled={article.creating}
                  onClick={() => {
                    const button = opener.current;
                    const ownerId = author.viewer?.id;
                    if (
                      button === null ||
                      ownerId === undefined ||
                      author.checking
                    )
                      return;
                    author.cache.set(`drafts-box-return:${ownerId}`, "article");
                    setChoice(false);
                    shell.openProfile(null, button);
                  }}
                >
                  草稿箱
                </button>
              </>
            )}
          </div>
          {article.notice === null ? null : (
            <p role="alert">{article.notice}</p>
          )}
        </EditorDialog>
      ) : null}
      {entryPicking
        ? // In the body, not the dock: the rail styles the buttons inside it
          // (a hover fill), which would paint the sheet's full-screen scrim
          // over Home. The picker stays in this tree for its context.
          createPortal(
            <TimelineEntryPickerSheet
              selectedId={null}
              onClose={() => setEntryPicking(false)}
              onChoose={(entry) => {
                // The sheet calls this after its own close; 不关联词条 opens nothing.
                const button = opener.current;
                if (entry === null || button === null || !button.isConnected)
                  return;
                work.openEditor(
                  { type: "new", timelineEntryId: entry.id },
                  button,
                );
              }}
            />,
            document.body,
          )
        : null}
      {composerOpen ? (
        <ThreadProposalComposer
          proposal={proposal}
          onClose={() => {
            setComposerOpen(false);
            nextFrame(() => {
              const button = opener.current;
              if (canTakeFocus(button)) button.focus({ preventScroll: true });
            });
          }}
          onCreated={(thread) => {
            setComposerOpen(false);
            const button = opener.current;
            if (
              button === null ||
              !button.isConnected ||
              shell.activeDestination !== "discussion"
            ) {
              author.notify(THREAD_PROPOSAL_ORPHAN_NOTICE);
              return;
            }
            // The composer's own history step is gone; open the new Thread.
            nextFrame(() =>
              shell.openTopic(thread.id, button, shell.readActiveScrollTop()),
            );
          }}
        />
      ) : null}
    </>
  );
};
