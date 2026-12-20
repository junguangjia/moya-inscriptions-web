"use client";

import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Icon } from "@moya/ui";
import { filterGroups, filterLabel } from "./catalog-filter-labels";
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
  textAuthor: "撰者",
  originalRegion: "地区",
  search: "标题",
} as const;
type Dimension = keyof InscriptionFilters;
type Section = Dimension | "search";
const dimensions = Object.keys(emptyFilters) as Dimension[];
const displayValue = (value: string) =>
  value === "@unknown" ? "未知" : value === "@unsupplied" ? "未提供" : value;
export const hasFilters = (filters: InscriptionFilters, search: string) =>
  !!search || dimensions.some((key) => filters[key].length > 0);

// Order recognized labels for display only. Keep the server's original tokens
// and retain every unfamiliar value in its original order.
const eras =
  "先秦 商 西周 东周 春秋 战国 秦 汉 西汉 新 东汉 三国 魏 蜀 吴 晋 两晋 西晋 东晋 十六国 南北朝 北朝 北魏 东魏 西魏 北齐 北周 南朝 刘宋 南齐 梁 陈 隋 唐 五代 五代十国 辽 宋 北宋 南宋 西夏 金 元 明 清 民国 近现代 现代 当代".split(
    " ",
  );
const eraRank = new Map(eras.map((label, i) => [label, i]));

interface FilterProps {
  kind: CatalogKind;
  filters: InscriptionFilters;
  search: string;
  onApply: (filters: InscriptionFilters, search: string) => void;
}

// Preserve the row height while the pager measures an adjacent list.
// Unmounting its button also discards any unconfirmed sheet on tab change.
export function CatalogFilters({
  active,
  ...props
}: FilterProps & { active: boolean }) {
  return (
    <div className={styles.action}>
      {active && <CatalogFilterButton {...props} />}
    </div>
  );
}

function CatalogFilterButton(props: FilterProps) {
  const [open, setOpen] = useState(false);
  const trigger = useRef<HTMLButtonElement>(null);
  const returning = useRef(false);
  useEffect(() => {
    if (!open && returning.current) {
      returning.current = false;
      trigger.current?.focus({ preventScroll: true });
    }
  }, [open]);
  const title = props.kind === "inscription" ? "筛选碑刻" : "筛选书帖";
  const count = dimensions.reduce(
    (sum, key) => sum + filterGroups(key, props.filters[key]).length,
    props.search ? 1 : 0,
  );
  const button = (
    <button
      type="button"
      ref={trigger}
      data-catalog-filter={props.kind}
      data-filter-count={count}
      className={styles.trigger}
      aria-label={title}
      title={title}
      aria-description={count ? `已选 ${count} 项` : undefined}
      aria-haspopup="dialog"
      aria-expanded={open}
      onClick={() => setOpen(true)}
    >
      <span className={styles.pill}>
        <Icon name="filter" aria-hidden="true" />
        筛选
      </span>
    </button>
  );
  return (
    <>
      {button}
      {open &&
        createPortal(
          <FilterSheet
            {...props}
            title={title}
            onClose={() => {
              returning.current = true;
              setOpen(false);
            }}
          />,
          document.body,
        )}
    </>
  );
}

function FilterSheet({
  kind,
  filters,
  search,
  title,
  onApply,
  onClose,
}: FilterProps & {
  title: string;
  onClose: () => void;
}) {
  const groups: Section[] = [
    ...dimensions.filter(
      (key) => kind === "inscription" || key !== "originalRegion",
    ),
    "search",
  ];
  const [draft, setDraft] = useState(filters);
  const [text, setText] = useState(search);
  const [original, setOriginal] = useState(false);
  const [lookups, setLookups] = useState<Partial<Record<Dimension, string>>>(
    {},
  );
  const [section, setSection] = useState<Section>(
    () =>
      dimensions.find((key) => filters[key].length) ??
      (search ? "search" : "dynasty"),
  );
  const [options, setOptions] = useState<InscriptionFilterOptions | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const navigation = useRef<AuthorDialogNavigationHandle>(null);
  const pending = useRef(false);
  const panel = useRef<HTMLDivElement>(null);
  const start = useRef<number | null>(null);
  const selection = dimensions.flatMap((key) =>
    filterGroups(key, draft[key]).map((group) => ({ key, ...group })),
  );
  const query = text.trim();
  const isDirty =
    query !== search ||
    dimensions.some(
      (key) =>
        draft[key].length !== filters[key].length ||
        draft[key].some((value) => !filters[key].includes(value)),
    );
  const update = (key: Dimension, values: string[]) =>
    setDraft((old) => ({ ...old, [key]: values }));
  const remove = (key: Dimension, values: string[]) =>
    update(
      key,
      draft[key].filter((v) => !values.includes(v)),
    );
  const clear = () =>
    section === "search" ? setText("") : update(section, []);
  const count = (key: Section) =>
    key === "search"
      ? Number(!!query)
      : selection.filter((s) => s.key === key).length;
  const hasNotes =
    section !== "search" &&
    [...(options?.[section].values ?? []), ...draft[section]].some(
      (v) =>
        filterLabel(section, v) !== displayValue(v) ||
        [...displayValue(v)].length > 6,
    );
  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    void authorClient.filters(kind, signal).then(
      (data) => {
        if (!signal.aborted) setOptions(data);
      },
      () => {
        if (!signal.aborted) setFailed(true);
      },
    );
    return () => controller.abort();
  }, [kind, attempt]);
  const finishDrag = (delta: number) => {
    if (start.current === null) return;
    start.current = null;
    panel.current?.removeAttribute("data-dragging");
    panel.current?.style.removeProperty("transform");
    if (delta >= 72) navigation.current?.back();
  };
  return (
    <AuthorDialog
      title={title}
      className={styles.dialog}
      headerHidden
      navigationRef={navigation}
      onClose={() => {
        onClose();
        if (pending.current && isDirty) onApply(draft, query);
      }}
    >
      <div
        className={styles.panel}
        ref={panel}
        data-local-horizontal=""
        onWheel={(e) => e.stopPropagation()}
      >
        <div
          className={styles.heading}
          onPointerDown={(e) => {
            if (
              !e.isPrimary ||
              e.button !== 0 ||
              (e.target as Element).closest("button")
            )
              return;
            e.currentTarget.setPointerCapture?.(e.pointerId);
            start.current = e.clientY;
            panel.current?.setAttribute("data-dragging", "");
          }}
          onPointerMove={(e) => {
            if (start.current !== null && e.isPrimary && panel.current)
              panel.current.style.transform = `translateY(${Math.max(0, e.clientY - start.current)}px)`;
          }}
          onPointerUp={(e) => {
            if (e.isPrimary && start.current !== null)
              finishDrag(e.clientY - start.current);
          }}
          onPointerCancel={() => finishDrag(0)}
        >
          <h2>{title}</h2>
          <button
            type="button"
            aria-label="关闭"
            className={styles.close}
            onClick={() => navigation.current?.back()}
          >
            <Icon name="close" />
          </button>
        </div>
        <div className={styles.main}>
          <div role="group" aria-label="筛选条件" className={styles.rail}>
            {groups.map((key) => (
              <button
                type="button"
                key={key}
                aria-pressed={section === key}
                aria-label={labels[key]}
                onClick={() => {
                  setSection(key);
                  setOriginal(false);
                }}
              >
                {labels[key]}
                {count(key) > 0 && <span>{count(key)}</span>}
              </button>
            ))}
          </div>
          <div
            className={styles.body}
            key={section}
            role="group"
            aria-label={labels[section] + "选项"}
          >
            <div className={styles.sectionTitle}>
              <strong>
                {section === "originalRegion" ? "原刻地区" : labels[section]}
              </strong>
              {hasNotes && (
                <button
                  type="button"
                  className={styles.original}
                  aria-pressed={original}
                  onClick={() => setOriginal(!original)}
                >
                  {original ? "简写" : "原文"}
                </button>
              )}
              {count(section) > 0 ? (
                <button type="button" onClick={clear}>
                  清空
                </button>
              ) : (
                section !== "search" && !hasNotes && <span>多选</span>
              )}
            </div>
            {section === "search" ? (
              <SearchField value={text} label="标题或别名" onChange={setText} />
            ) : (
              <>
                {failed && (
                  <div className={styles.error} role="alert">
                    筛选项加载失败
                    <button
                      type="button"
                      onClick={() => {
                        setFailed(false);
                        setAttempt((i) => i + 1);
                      }}
                    >
                      重试
                    </button>
                  </div>
                )}
                {!failed && !options && (
                  <p className={styles.message} role="status">
                    正在加载…
                  </p>
                )}
                <FilterGroup
                  dimension={section}
                  original={original && hasNotes}
                  options={options?.[section]}
                  selected={draft[section]}
                  keyword={lookups[section] ?? ""}
                  setKeyword={(value) =>
                    setLookups((old) => ({ ...old, [section]: value }))
                  }
                  onChange={(items) => update(section, items)}
                />
              </>
            )}
          </div>
        </div>
        {(selection.length > 0 || query) && (
          <div
            className={styles.selection}
            aria-label="已选条件"
            role="group"
            data-local-horizontal=""
          >
            {selection.map(({ key, id, label, tokens }) => (
              <button
                key={key + ":" + id}
                type="button"
                onClick={() => remove(key, tokens)}
                aria-label={`移除${labels[key]}${label}`}
                title={tokens.map(displayValue).join("、")}
              >
                <span>
                  {id.startsWith("@") ? labels[key] + "·" : ""}
                  {label}
                </span>
                <Icon name="close" />
              </button>
            ))}
            {query && (
              <button
                type="button"
                aria-label="移除标题"
                onClick={() => setText("")}
              >
                <span>“{query}”</span>
                <Icon name="close" />
              </button>
            )}
          </div>
        )}
        <div className={styles.actions}>
          <button
            type="button"
            disabled={
              !selection.length &&
              !text &&
              !Object.values(lookups).some(Boolean)
            }
            onClick={() => {
              setDraft(emptyFilters);
              setLookups({});
              setText("");
            }}
          >
            重置
          </button>
          <button
            type="button"
            onClick={() => {
              pending.current = true;
              navigation.current?.back();
            }}
          >
            确定
          </button>
        </div>
      </div>
      <button
        type="button"
        className={styles.scrim}
        data-local-horizontal=""
        onWheel={(e) => e.stopPropagation()}
        aria-label="取消筛选"
        tabIndex={-1}
        onClick={() => navigation.current?.back()}
      />
    </AuthorDialog>
  );
}

function SearchField({
  label,
  value,
  onChange,
}: {
  label: string;
  value: string;
  onChange: (value: string) => void;
}) {
  return (
    <label className={styles.search}>
      <Icon name="search" />
      <input
        type="search"
        value={value}
        aria-label={label}
        placeholder={label}
        maxLength={200}
        onChange={(e) => onChange(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === "Enter" && !e.nativeEvent.isComposing)
            e.currentTarget.blur();
        }}
      />
    </label>
  );
}

function FilterGroup({
  dimension,
  original,
  options,
  selected,
  keyword,
  setKeyword,
  onChange,
}: {
  dimension: Dimension;
  original: boolean;
  options: InscriptionFilterOptions[Dimension] | undefined;
  selected: string[];
  keyword: string;
  setKeyword: (value: string) => void;
  onChange: (values: string[]) => void;
}) {
  const values = Array.from(
    new Set([
      ...(options?.values ?? []),
      ...selected,
      ...(options?.unknown ? ["@unknown"] : []),
      ...(options?.unsupplied ? ["@unsupplied"] : []),
    ]),
  );
  if (!options && !values.length) return null;
  const choices = filterGroups(dimension, values, original);
  if (dimension === "dynasty")
    choices.sort(
      (a, b) =>
        (eraRank.get(filterLabel(dimension, a.tokens[0]!)) ?? eras.length) -
        (eraRank.get(filterLabel(dimension, b.tokens[0]!)) ?? eras.length),
    );
  const searchable =
    dimension === "calligrapher" ||
    dimension === "textAuthor" ||
    values.length > 18;
  const query = keyword.trim().toLowerCase();
  const matches = choices.filter(
    ({ label, tokens }) =>
      label.toLowerCase().includes(query) ||
      tokens.some((token) => token.toLowerCase().includes(query)),
  );
  return (
    <>
      {searchable && (
        <SearchField
          label={"查找" + labels[dimension]}
          value={keyword}
          onChange={setKeyword}
        />
      )}
      {selected.length >= 25 && (
        <p className={styles.message} role="status">
          最多选择 25 项
        </p>
      )}
      <div
        className={styles.choices}
        key={String(original) + keyword}
        data-original={original || undefined}
        data-names={
          dimension === "calligrapher" ||
          dimension === "textAuthor" ||
          undefined
        }
      >
        {matches.map(({ id, label, tokens }) => {
          const remaining = tokens.filter((t) => !selected.includes(t));
          const active = remaining.length !== tokens.length;
          const fits = selected.length + remaining.length <= 25;
          return (
            <button
              type="button"
              key={id}
              title={tokens.map(displayValue).join("、")}
              data-long={
                [...label].length >
                  (dimension === "calligrapher" || dimension === "textAuthor"
                    ? 5
                    : 3) || undefined
              }
              aria-pressed={active && remaining.length ? "mixed" : active}
              disabled={!active && !fits}
              onClick={() =>
                onChange(
                  !remaining.length || !fits
                    ? selected.filter((v) => !tokens.includes(v))
                    : [...selected, ...remaining],
                )
              }
            >
              <span>{label}</span>
            </button>
          );
        })}
        {!matches.length && (
          <p className={styles.message} role="status">
            {values.length ? "未找到匹配项" : "暂无可选项"}
          </p>
        )}
      </div>
    </>
  );
}
