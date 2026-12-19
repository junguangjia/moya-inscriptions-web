"use client";

import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Icon } from "@moya/ui";
import { authorClient } from "./author-data";
import { AuthorDialog } from "./author-dialog";
import styles from "./catalog-filters.module.css";

import type {
  CatalogKind,
  InscriptionFilterOptions,
  InscriptionFilters,
} from "@moya/contracts";
import type { AuthorDialogNavigationHandle } from "./author-dialog";

export const emptyFilters: InscriptionFilters = {
  dynasty: [],
  script: [],
  calligrapher: [],
  textAuthor: [],
  originalRegion: [],
};
const labels = {
  dynasty: "朝代",
  script: "书体",
  calligrapher: "书者",
  textAuthor: "撰文者",
  originalRegion: "原刻地区",
} as const;
type Dimension = keyof InscriptionFilters;
const dimensions = Object.keys(labels) as Dimension[];
const displayValue = (value: string) =>
  value === "@unknown" ? "未知" : value === "@unsupplied" ? "未提供" : value;
export const hasFilters = (filters: InscriptionFilters, search: string) =>
  !!search || dimensions.some((key) => filters[key].length > 0);

interface FilterProps {
  kind: CatalogKind;
  filters: InscriptionFilters;
  search: string;
  onApply: (filters: InscriptionFilters, search: string) => void;
}

export function CatalogFilters({
  kind,
  filters,
  search,
  onApply,
}: FilterProps) {
  const [open, setOpen] = useState(false);
  const title = kind === "inscription" ? "筛选碑刻" : "筛选书帖";
  const groups = dimensions.filter(
    (key) => kind === "inscription" || key !== "originalRegion",
  );
  const summary = [
    search && `“${search}”`,
    ...groups
      .filter((key) => filters[key].length)
      .map(
        (key) =>
          `${labels[key]} · ${filters[key].map(displayValue).join("、")}`,
      ),
  ]
    .filter(Boolean)
    .join("　");
  return (
    <div className={styles.bar} data-catalog-filter={kind}>
      <button
        className={styles.trigger}
        type="button"
        aria-label={title}
        aria-haspopup="dialog"
        aria-expanded={open}
        onClick={() => setOpen(true)}
      >
        <Icon name="filter" aria-hidden="true" />
        筛选
      </button>
      <span
        className={styles.summary}
        role="status"
        title={summary || undefined}
      >
        {summary || groups.map((key) => labels[key]).join(" · ")}
      </span>
      {summary && (
        <button
          type="button"
          className={styles.clear}
          onClick={() => onApply(emptyFilters, "")}
        >
          清除筛选
        </button>
      )}
      {open &&
        createPortal(
          <FilterDialog
            kind={kind}
            filters={filters}
            search={search}
            title={title}
            groups={groups}
            onApply={onApply}
            onClose={() => setOpen(false)}
          />,
          document.body,
        )}
    </div>
  );
}

function FilterDialog({
  kind,
  filters,
  search,
  title,
  groups,
  onApply,
  onClose,
}: FilterProps & {
  title: string;
  groups: Dimension[];
  onClose: () => void;
}) {
  const [draft, setDraft] = useState(filters);
  const [text, setText] = useState(search);
  const [options, setOptions] = useState<InscriptionFilterOptions | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const navigation = useRef<AuthorDialogNavigationHandle>(null);
  // Finish the modal history transition before resetting the underlying list.
  const pending = useRef<(() => void) | null>(null);
  const finish = (next: InscriptionFilters, query: string) => {
    pending.current = () => onApply(next, query);
    navigation.current?.back();
  };
  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    void authorClient.filters(kind, signal).then(
      (result) => {
        if (!signal.aborted) setOptions(result);
      },
      () => {
        if (!signal.aborted) setFailed(true);
      },
    );
    return () => controller.abort();
  }, [kind, attempt]);

  return (
    <AuthorDialog
      title={title}
      className={styles.dialog}
      navigationRef={navigation}
      onClose={() => {
        onClose();
        pending.current?.();
      }}
    >
      <form
        className={styles.form}
        onSubmit={(event) => {
          event.preventDefault();
          finish(draft, text.trim());
        }}
      >
        <div className={styles.body}>
          <label className={styles.search}>
            <Icon name="search" aria-hidden="true" />
            <input
              type="search"
              aria-label="标题或别名"
              placeholder="标题或别名"
              maxLength={200}
              value={text}
              onChange={(e) => setText(e.target.value)}
            />
          </label>
          <p className={styles.note}>
            同一栏可多选，跨栏筛选需同时满足所选条件。
          </p>
          {failed ? (
            <p role="alert">
              筛选项加载失败
              <button
                type="button"
                className={styles.clear}
                onClick={() => {
                  setFailed(false);
                  setAttempt((value) => value + 1);
                }}
              >
                重试
              </button>
            </p>
          ) : !options ? (
            <p role="status">正在加载筛选项…</p>
          ) : null}
          {options &&
            groups.every((key) => {
              const group = options[key];
              return (
                !group.values.length && !group.unknown && !group.unsupplied
              );
            }) && <p role="status">暂无筛选项，可按标题或别名查找。</p>}
          {groups.map((key) => (
            <FilterGroup
              key={key}
              label={labels[key]}
              options={options?.[key]}
              selected={draft[key]}
              onChange={(selected) =>
                setDraft((current) => ({ ...current, [key]: selected }))
              }
            />
          ))}
        </div>
        <footer className={styles.actions}>
          <button
            type="button"
            disabled={!hasFilters(draft, text) && !hasFilters(filters, search)}
            onClick={() => finish(emptyFilters, "")}
          >
            清除筛选
          </button>
          <button type="submit">应用筛选</button>
        </footer>
      </form>
    </AuthorDialog>
  );
}

function FilterGroup({
  label,
  options,
  selected,
  onChange,
}: {
  label: string;
  options: InscriptionFilterOptions[Dimension] | undefined;
  selected: string[];
  onChange: (values: string[]) => void;
}) {
  const [expanded, setExpanded] = useState(false);
  const [keyword, setKeyword] = useState("");
  // A previously selected value must remain removable if it leaves the catalog.
  const values = Array.from(
    new Set([
      ...(options?.values ?? []),
      ...(options?.unknown ? ["@unknown"] : []),
      ...(options?.unsupplied ? ["@unsupplied"] : []),
      ...selected,
    ]),
  );
  if (!values.length) return null;
  const long = values.length > 10;
  const matches = expanded
    ? values.filter((value) => displayValue(value).includes(keyword.trim()))
    : values.filter((value, i) => i < 10 || selected.includes(value));
  return (
    <fieldset className={styles.group}>
      <legend>
        {label}
        {selected.length > 0 && <span>已选 {selected.length}</span>}
      </legend>
      {expanded && (
        <input
          type="search"
          className={styles.find}
          aria-label={`查找${label}`}
          placeholder={`查找${label}`}
          value={keyword}
          onChange={(event) => setKeyword(event.target.value)}
          onKeyDown={(event) => {
            if (event.key === "Enter") event.preventDefault();
          }}
        />
      )}
      <div className={styles.choices}>
        {matches.map((value) => {
          const checked = selected.includes(value);
          return (
            <button
              key={value}
              type="button"
              aria-pressed={checked}
              disabled={!checked && selected.length >= 25}
              onClick={() =>
                onChange(
                  checked
                    ? selected.filter((v) => v !== value)
                    : [...selected, value],
                )
              }
            >
              {displayValue(value)}
            </button>
          );
        })}
        {!matches.length && <span role="status">未找到匹配项</span>}
        {long && (
          <button
            type="button"
            aria-expanded={expanded}
            onClick={() => {
              setExpanded(!expanded);
              setKeyword("");
            }}
          >
            {expanded ? "收起" : `查看全部 ${values.length} 项`}
          </button>
        )}
      </div>
      {selected.length >= 25 && <p role="status">每栏最多选择 25 项</p>}
    </fieldset>
  );
}
