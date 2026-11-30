"use client";

import { useReadOnly } from "../workspace/read-only";
import { workspacePageLabel } from "../workspace/routes";

import { useCallback, useEffect, useRef, useState } from "react";
import { SetStepNav } from "@payloadcms/ui";

import {
  call,
  describeFailure,
  formatPreciseTime,
  userStatusLabels,
} from "./api";
import styles from "./community.module.css";

import type {
  OperatorThread,
  OperatorThreadPage,
  OperatorThreadProposer,
} from "@moya/contracts/internal/community-operator";

const newRequestId = () => crypto.randomUUID();

/** The Backend's page cap for operator Threads. */
const PAGE_SIZE = 50;

type Origin = "all" | "user" | "operator";

const originLabels: Record<Origin, string> = {
  all: "全部",
  user: "用户发起",
  operator: "运营创建",
};

/** How the page names a proposer: display name and handle, as on other lists. */
const proposerName = (proposer: OperatorThreadProposer) =>
  `${proposer.displayName}（@${proposer.handle}）`;

/**
 * A proposed Thread's proposer, for the Owner, and read-only for a reviewer
 * (Issue #441). The name narrows the list to that account's Threads; a
 * suspended or deleted account says so.
 */
const ProposerLine = ({
  proposer,
  disabled,
  onFilter,
}: {
  readonly proposer: OperatorThreadProposer;
  readonly disabled: boolean;
  readonly onFilter: (proposer: OperatorThreadProposer) => void;
}) => (
  <p className={styles.mono} data-thread-proposer={proposer.id}>
    发起人{" "}
    <button
      type="button"
      className={styles.rowLink}
      title="只看此账号发起的话题"
      disabled={disabled}
      onClick={() => onFilter(proposer)}
    >
      {proposerName(proposer)}
    </button>
    {proposer.status === "active"
      ? ""
      : ` · ${userStatusLabels[proposer.status]}`}
  </p>
);

interface ThreadsQuery {
  readonly page: number;
  readonly origin: Origin;
  /** The proposer this list is narrowed to, with the name shown on its chip. */
  readonly proposer: { readonly id: string; readonly name: string } | null;
}

/** A fresh page lists every Thread from the first page. */
const initialQuery: ThreadsQuery = { page: 1, origin: "all", proposer: null };

const isNarrowed = (query: ThreadsQuery) =>
  query.origin !== "all" || query.proposer !== null;

const splitTags = (value: string): string[] =>
  [
    ...new Set(
      value
        .split(/[,，\s]+/u)
        .map((tag) => tag.trim())
        .filter(Boolean),
    ),
  ].slice(0, 6);

/**
 * content-community-completion-v1: the Owner creates and manages Threads.
 * Every command carries a fresh request identity and the expected version;
 * a stale version is a 409 the row reports in place. Hiding a Thread removes
 * its grouping only; its Works keep their own visibility and moderation.
 *
 * contextual-publish-entry-v1 (Issue #390 r2): members propose Threads too.
 * A proposed row names its proposer for the Owner, and read-only for a
 * reviewer (Issue #441); the list filters by origin and by one proposer, and
 * pages through every Thread. Hiding a proposed Thread withdraws it.
 */
export const ThreadsClient = () => {
  // A reviewer (Issue #441) reads the list but is offered no create, edit,
  // open/close or hide control.
  const readOnly = useReadOnly();
  // The answer on screen and the query it answers. The heading, the empty
  // text and the pager describe it, never a read in flight or one that failed.
  const [shown, setShown] = useState<{
    readonly query: ThreadsQuery;
    readonly page: OperatorThreadPage;
  } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [draft, setDraft] = useState({ title: "", description: "", tags: "" });
  const [editing, setEditing] = useState<OperatorThread | null>(null);
  const [edit, setEdit] = useState({ title: "", description: "", tags: "" });
  // The filters and page the operator chose, as the controls show them. A
  // read that fails puts them back on the list on screen.
  const [query, setQuery] = useState<ThreadsQuery>(initialQuery);
  // The same query for reads. The reload after a write reads it here, so it
  // repeats the query chosen last, never the one of the render it began in.
  const latest = useRef<ThreadsQuery>(initialQuery);
  // The query of the answer on screen, for reads; null before the first one.
  const shownQuery = useRef<ThreadsQuery | null>(null);
  // Only the latest read may answer, so a slow earlier page never replaces it.
  const sequence = useRef(0);
  // Where focus goes when the control that held it leaves with its filter.
  const originSelect = useRef<HTMLSelectElement>(null);

  const load = useCallback(async () => {
    const asked = latest.current;
    const current = (sequence.current += 1);
    setLoading(true);
    try {
      const result = await call<OperatorThreadPage>("read-threads", {
        page: asked.page,
        pageSize: PAGE_SIZE,
        includeHidden: true,
        ...(asked.origin === "all" ? {} : { origin: asked.origin }),
        ...(asked.proposer === null ? {} : { proposerId: asked.proposer.id }),
      });
      if (current !== sequence.current) return;
      shownQuery.current = asked;
      setShown({ query: asked, page: result });
      setError(null);
    } catch (failure) {
      if (current !== sequence.current) return;
      const { text } = describeFailure(failure);
      const onScreen = shownQuery.current ?? initialQuery;
      if (asked === onScreen) {
        setError(text);
        return;
      }
      // The chosen filters or page never loaded. Every control goes back on
      // the list still on screen, so no chip or select claims a narrowing
      // the rows lack, and the next page step keeps what the controls show.
      // Nothing re-reads here: the alert stays until the Owner chooses again.
      latest.current = onScreen;
      setQuery(onScreen);
      setError(
        shownQuery.current === null
          ? text
          : `未能读取所选的话题列表，下方仍是之前的结果。${text}`,
      );
    } finally {
      if (current === sequence.current) setLoading(false);
    }
  }, []);
  // The first read; every later one starts from choose() or a write.
  useEffect(() => {
    void load();
  }, [load]);

  /** Every filter and page change goes through here, and reads it. */
  const choose = (next: ThreadsQuery) => {
    latest.current = next;
    setQuery(next);
    void load();
  };
  const page = shown?.page ?? null;
  const listed = shown?.query ?? query;

  const run = async (label: string, action: () => Promise<unknown>) => {
    if (busy) return;
    setBusy(true);
    setNotice(null);
    try {
      await action();
      setNotice(`${label}已完成。`);
      await load();
    } catch (failure) {
      setNotice(`${label}未执行：${describeFailure(failure).text}`);
    } finally {
      setBusy(false);
    }
  };

  const update = (
    thread: OperatorThread,
    label: string,
    command: Record<string, unknown>,
  ) =>
    run(label, () =>
      call<OperatorThread>("update-thread", {
        id: thread.id,
        requestId: newRequestId(),
        expectedVersion: thread.version,
        ...command,
      }),
    );

  return (
    <div className={styles.workspace} data-community-threads="">
      <SetStepNav
        nav={[
          { label: "内容", url: "/admin/collections/catalogs" },
          { label: workspacePageLabel("/admin/community-moderation/threads") },
        ]}
      />
      <header className={styles.header}>
        <h1 className={styles.title}>
          {workspacePageLabel("/admin/community-moderation/threads")}
        </h1>
        <p className={styles.lead}>
          话题由运营创建或用户发起；用户以作品的形式参与。隐藏话题只移除该分组，不改变其中作品的可见性；隐藏用户发起的话题即撤下它。因举报处理而隐藏的话题，只能在对应举报中恢复。
        </p>
      </header>
      {notice && (
        <p role="status" className={styles.notice} data-threads-notice="">
          {notice}
        </p>
      )}
      {readOnly ? null : (
        <section
          className={`${styles.panel} ${styles.agentPanel}`}
          aria-labelledby="threads-create-heading"
        >
          <h2 id="threads-create-heading" className={styles.sectionTitle}>
            新建话题
          </h2>
          <form
            className={styles.settingsForm}
            data-threads-create-form=""
            onSubmit={(event) => {
              event.preventDefault();
              const title = draft.title.trim();
              if (!title) return;
              void run("创建话题", async () => {
                await call<OperatorThread>("create-thread", {
                  requestId: newRequestId(),
                  title,
                  description: draft.description.trim(),
                  tags: splitTags(draft.tags),
                  position: 0,
                });
                setDraft({ title: "", description: "", tags: "" });
              });
            }}
          >
            <label>
              标题
              <input
                value={draft.title}
                maxLength={120}
                required
                onChange={(event) =>
                  setDraft({ ...draft, title: event.target.value })
                }
              />
            </label>
            <label>
              说明
              <textarea
                value={draft.description}
                maxLength={2000}
                rows={4}
                onChange={(event) =>
                  setDraft({ ...draft, description: event.target.value })
                }
              />
            </label>
            <label>
              标签（逗号分隔，最多 6 个）
              <input
                value={draft.tags}
                onChange={(event) =>
                  setDraft({ ...draft, tags: event.target.value })
                }
              />
            </label>
            <div className={styles.actions}>
              <button
                type="submit"
                className={styles.actionButton}
                disabled={busy || !draft.title.trim()}
              >
                创建
              </button>
            </div>
          </form>
        </section>
      )}
      <section
        className={`${styles.panel} ${styles.agentPanel}`}
        aria-labelledby="threads-list-heading"
      >
        <h2 id="threads-list-heading" className={styles.sectionTitle}>
          {isNarrowed(listed) ? "筛选结果" : "全部话题"}
          {page ? `（${page.total}）` : ""}
        </h2>
        <div className={styles.filters} data-threads-filters="">
          <label>
            来源
            <select
              ref={originSelect}
              value={query.origin}
              data-threads-origin=""
              disabled={busy}
              onChange={(event) =>
                choose({
                  ...query,
                  origin: event.currentTarget.value as Origin,
                  page: 1,
                })
              }
            >
              {(Object.keys(originLabels) as Origin[]).map((origin) => (
                <option key={origin} value={origin}>
                  {originLabels[origin]}
                </option>
              ))}
            </select>
          </label>
          {query.proposer === null ? null : (
            <span
              className={styles.summaryLine}
              data-threads-proposer-filter={query.proposer.id}
            >
              仅显示发起人{" "}
              <span className={styles.mono}>{query.proposer.name}</span>{" "}
              <button
                className={styles.rowLink}
                disabled={busy}
                onClick={() => {
                  choose({ ...query, proposer: null, page: 1 });
                  // This button leaves with the chip; keep focus in the filters.
                  originSelect.current?.focus();
                }}
                type="button"
              >
                清除
              </button>
            </span>
          )}
        </div>
        {error && (
          <p role="alert" className={styles.notice}>
            {error}
          </p>
        )}
        {page && page.items.length === 0 && (
          <p>{isNarrowed(listed) ? "没有符合条件的话题。" : "尚无话题。"}</p>
        )}
        <ul className={styles.links} data-threads-list="" aria-busy={loading}>
          {page?.items.map((thread) => (
            <li
              key={thread.id}
              className={styles.card}
              data-thread-row={thread.id}
            >
              {!readOnly && editing?.id === thread.id ? (
                <form
                  className={styles.settingsForm}
                  onSubmit={(event) => {
                    event.preventDefault();
                    void update(thread, "保存话题", {
                      title: edit.title.trim(),
                      description: edit.description.trim(),
                      tags: splitTags(edit.tags),
                    }).then(() => setEditing(null));
                  }}
                >
                  <label>
                    标题
                    <input
                      value={edit.title}
                      maxLength={120}
                      required
                      onChange={(event) =>
                        setEdit({ ...edit, title: event.target.value })
                      }
                    />
                  </label>
                  <label>
                    说明
                    <textarea
                      value={edit.description}
                      maxLength={2000}
                      rows={3}
                      onChange={(event) =>
                        setEdit({ ...edit, description: event.target.value })
                      }
                    />
                  </label>
                  <label>
                    标签
                    <input
                      value={edit.tags}
                      onChange={(event) =>
                        setEdit({ ...edit, tags: event.target.value })
                      }
                    />
                  </label>
                  <div className={styles.actions}>
                    <button
                      type="submit"
                      className={styles.actionButton}
                      disabled={busy}
                    >
                      保存
                    </button>
                    <button
                      type="button"
                      className={styles.secondary}
                      onClick={() => setEditing(null)}
                    >
                      取消
                    </button>
                  </div>
                </form>
              ) : (
                <>
                  <div className={styles.summary}>
                    <strong>{thread.title}</strong>
                    <span
                      className={styles.state}
                      data-thread-state={thread.status}
                    >
                      {thread.status === "open" ? "开放" : "已关闭"}
                      {thread.hidden ? " · 已隐藏" : ""}
                    </span>
                  </div>
                  {thread.description && (
                    <p className={styles.excerpt}>{thread.description}</p>
                  )}
                  {thread.proposer && (
                    <ProposerLine
                      proposer={thread.proposer}
                      disabled={busy}
                      onFilter={(proposer) =>
                        choose({
                          ...query,
                          proposer: {
                            id: proposer.id,
                            name: proposerName(proposer),
                          },
                          page: 1,
                        })
                      }
                    />
                  )}
                  <p className={styles.mono}>
                    {thread.id} · 版本 {thread.version} · {thread.postCount}{" "}
                    篇作品 · 更新于 {formatPreciseTime(thread.updatedAt)}
                  </p>
                  {thread.tags.length > 0 && (
                    <p>
                      {thread.tags.map((tag) => (
                        <span key={tag} className={styles.chip}>
                          {tag}
                        </span>
                      ))}
                    </p>
                  )}
                  {readOnly ? null : (
                    <div className={styles.actions}>
                      <button
                        type="button"
                        className={styles.secondary}
                        disabled={busy}
                        onClick={() => {
                          setEditing(thread);
                          setEdit({
                            title: thread.title,
                            description: thread.description,
                            tags: thread.tags.join(", "),
                          });
                        }}
                      >
                        编辑
                      </button>
                      <button
                        type="button"
                        className={styles.secondary}
                        disabled={busy}
                        onClick={() =>
                          void update(
                            thread,
                            thread.status === "open"
                              ? "关闭话题"
                              : "重新开放话题",
                            {
                              status:
                                thread.status === "open" ? "closed" : "open",
                            },
                          )
                        }
                      >
                        {thread.status === "open" ? "关闭" : "重新开放"}
                      </button>
                      <button
                        type="button"
                        className={styles.secondary}
                        disabled={busy}
                        onClick={() =>
                          void update(
                            thread,
                            thread.hidden ? "取消隐藏" : "隐藏话题",
                            {
                              hidden: !thread.hidden,
                            },
                          )
                        }
                      >
                        {thread.hidden ? "取消隐藏" : "隐藏"}
                      </button>
                    </div>
                  )}
                </>
              )}
            </li>
          ))}
        </ul>
        {shown === null ? null : (
          <div className={styles.pager} data-threads-pager="">
            {/* Announces the whole count after a filter or page change: one
                text node, read as a unit, never just the number that moved. */}
            <span aria-live="polite" aria-atomic="true">
              {`共 ${shown.page.total} 项 · 第 ${
                shown.page.total === 0 ? 0 : shown.page.page
              } / ${Math.ceil(shown.page.total / shown.page.pageSize)} 页`}
            </span>
            {/* Both steps start from the list on screen, its filters and
                page. A failed read has put the controls back on it, so the
                next tap neither skips a page nor drops a filter they show. */}
            <div className={styles.actions}>
              <button
                type="button"
                className={styles.actionButton}
                disabled={busy || loading || shown.page.page <= 1}
                onClick={() =>
                  choose({ ...shown.query, page: shown.page.page - 1 })
                }
              >
                上一页
              </button>
              <button
                type="button"
                className={styles.actionButton}
                disabled={
                  busy ||
                  loading ||
                  shown.page.page * shown.page.pageSize >= shown.page.total
                }
                onClick={() =>
                  choose({ ...shown.query, page: shown.page.page + 1 })
                }
              >
                下一页
              </button>
            </div>
          </div>
        )}
      </section>
    </div>
  );
};
