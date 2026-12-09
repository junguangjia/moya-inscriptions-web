"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Icon } from "@moya/ui";
import { AuthorProvider, useAuthors } from "../../authors/author-context";
import { useEditorLayoutAtPlatform } from "../../publishing/ui/editor/editor-layout";
import { useVisualViewportFrame } from "../../publishing/ui/editor/editor-overlay";
import { ArticleAvailability } from "./article-availability";
import { ArticleAgentConnections } from "./article-delegation";
import { ArticleEditorSurface } from "./article-host";
import { useArticleDraftCreation } from "./use-article-draft-creation";
import {
  articleDraftList,
  embeddedArticleBackEvent,
  exitToApp,
  readEmbeddedArticleTarget,
  replaceEmbeddedArticleTarget,
} from "./article-embedded-location";

import type { ReactNode, RefObject } from "react";
import type {
  ArticleEditorTarget,
  ProductEditorTarget,
} from "../../product-shell/product-history";
import type { ProductShellEditorLeaveGuard } from "../../product-shell/product-shell";
import type { PresentationPlatform } from "../../shell/device-platform";
import type { EmbeddedArticleMode } from "./article-embedded-location";
import detailStyles from "../../detail/catalog-detail.module.css";
import hostStyles from "../../publishing/publishing-entry.module.css";
import styles from "./article-host.module.css";

type BackRef = RefObject<HTMLButtonElement | null>;

const useAndroidBack = (back: BackRef) => {
  useEffect(() => {
    const handleBack = (event: Event) => {
      event.preventDefault();
      const focusedDialog = document.activeElement?.closest("dialog[open]");
      const modal =
        focusedDialog ??
        Array.from(document.querySelectorAll("dialog[open]")).at(-1);
      if (modal !== undefined) {
        modal.dispatchEvent(new Event("cancel", { cancelable: true }));
        return;
      }
      back.current?.click();
    };
    window.addEventListener(embeddedArticleBackEvent, handleBack);
    return () =>
      window.removeEventListener(embeddedArticleBackEvent, handleBack);
  }, [back]);
};

const PageFrame = ({
  back,
  children,
  onBack,
  title,
  busy = false,
}: {
  readonly back: BackRef;
  readonly children: ReactNode;
  readonly onBack: () => void;
  readonly title: string;
  readonly busy?: boolean;
}) => {
  const viewport = useRef<HTMLElement>(null);
  useVisualViewportFrame(viewport);
  return (
    <main
      ref={viewport}
      className={`${detailStyles.experience} ${hostStyles.host} ${styles.host}`}
      data-article-authoring-host=""
      aria-label={title}
      aria-busy={busy}
    >
      <header className={`${detailStyles.detailHeader} ${hostStyles.bar}`}>
        <button type="button" ref={back} onClick={onBack} aria-label="返回">
          <Icon name="back" />
        </button>
        <strong>{title}</strong>
      </header>
      <div className={styles.list}>{children}</div>
    </main>
  );
};

export const EmbeddedArticleUnavailable = ({
  message,
}: {
  readonly message: string;
}) => {
  const back = useRef<HTMLButtonElement>(null);
  useAndroidBack(back);
  return (
    <PageFrame back={back} onBack={exitToApp} title="专题文章与草稿">
      <p role="status">{message}</p>
    </PageFrame>
  );
};

const EmbeddedConnections = () => {
  const author = useAuthors();
  const back = useRef<HTMLButtonElement>(null);
  useAndroidBack(back);
  return (
    <PageFrame
      back={back}
      onBack={exitToApp}
      title="文章助手连接"
      busy={author.checking}
    >
      {author.checking ? (
        <p role="status">正在确认账号…</p>
      ) : author.viewer === null ? (
        <p role="status">请返回 App 确认当前登录账号后重试。</p>
      ) : (
        <ArticleAgentConnections key={author.viewer.id} />
      )}
    </PageFrame>
  );
};

const EmbeddedEditor = ({
  initialMode,
  platform,
}: {
  readonly initialMode: "drafts" | "new";
  readonly platform: PresentationPlatform;
}) => {
  const author = useAuthors();
  const creation = useArticleDraftCreation();
  const layout = useEditorLayoutAtPlatform(platform);
  const back = useRef<HTMLButtonElement>(null);
  const leaveGuard = useRef<ProductShellEditorLeaveGuard | null>(null);
  const exitAfterDraft = useRef(initialMode === "new");
  const createOnOpen = useRef(initialMode === "new");
  const [showCreation, setShowCreation] = useState(initialMode === "new");
  const [target, setTarget] = useState<ArticleEditorTarget | null>(null);
  useAndroidBack(back);

  useEffect(() => {
    setTarget(
      initialMode === "new"
        ? articleDraftList
        : readEmbeddedArticleTarget(window.history.state),
    );
  }, [initialMode]);

  const replaceTarget = useCallback((next: ProductEditorTarget) => {
    if (next.type !== "article-list" && next.type !== "article-draft") return;
    replaceEmbeddedArticleTarget(next);
    setTarget(next);
  }, []);
  const start = useCallback(async () => {
    const id = await creation.create();
    if (id === null) return;
    replaceTarget({ type: "article-draft", id });
    setShowCreation(false);
  }, [creation.create, replaceTarget]);
  useEffect(() => {
    if (
      !createOnOpen.current ||
      author.checking ||
      author.sessionError ||
      author.viewer === null
    )
      return;
    createOnOpen.current = false;
    // Consume this one-shot launch intent before sending the write. A reload reopens the list.
    replaceEmbeddedArticleTarget(articleDraftList);
    void start();
  }, [author.checking, author.sessionError, author.viewer, start]);

  const registerLeaveGuard = useCallback(
    (guard: ProductShellEditorLeaveGuard) => {
      leaveGuard.current = guard;
      return () => {
        if (leaveGuard.current === guard) leaveGuard.current = null;
      };
    },
    [],
  );
  const close = () => {
    if (leaveGuard.current?.("close") === "blocked") return;
    if (target?.type === "article-draft" && !exitAfterDraft.current)
      replaceTarget(articleDraftList);
    else exitToApp();
  };
  if (showCreation || target === null) {
    const retry = creation.notice !== null;
    return (
      <PageFrame
        back={back}
        onBack={exitToApp}
        title="写专题"
        busy={creation.creating || author.checking}
      >
        <p role="status">
          {creation.notice ??
            (author.sessionError || (!author.checking && author.viewer === null)
              ? "暂时无法确认账号，请返回 App 后重试。"
              : "正在准备专题编辑器…")}
        </p>
        {retry && (
          <button
            type="button"
            disabled={creation.creating}
            onClick={() => void start()}
          >
            {creation.retrying ? "重试确认创建" : "重新创建草稿"}
          </button>
        )}
      </PageFrame>
    );
  }
  return (
    <ArticleEditorSurface
      target={target}
      layout={layout}
      embedded
      openRelated={(path) => window.location.assign(path)}
      controls={{
        backButtonRef: back,
        close,
        registerLeaveGuard,
        replaceTarget,
      }}
    />
  );
};

export const EmbeddedArticle = ({
  mode,
  platform,
}: {
  readonly mode: EmbeddedArticleMode;
  readonly platform: PresentationPlatform;
}) => (
  <AuthorProvider signInHref="/">
    <ArticleAvailability enabled>
      {mode === "connections" ? (
        <EmbeddedConnections />
      ) : (
        <EmbeddedEditor initialMode={mode} platform={platform} />
      )}
    </ArticleAvailability>
  </AuthorProvider>
);
