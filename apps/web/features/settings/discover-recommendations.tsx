"use client";
import { useEffect, useState, useSyncExternalStore } from "react";
import type {
  DiscoverInterests,
  DiscoverInterestOptions,
} from "@moya/contracts";
import { authorClient } from "../authors/author-data";
import {
  readDiscoverPreferences,
  serverDiscoverPreferences,
  setDiscoverPreferences,
  subscribeDiscoverPreferences,
} from "../product-shell/preferences";
import styles from "./settings-view.module.css";

export const useDiscoverPreferences = () =>
  useSyncExternalStore(
    subscribeDiscoverPreferences,
    readDiscoverPreferences,
    serverDiscoverPreferences,
  );
type Option = DiscoverInterestOptions["options"][number];
export function useInterestOptions(viewer: string | null, active: boolean) {
  const [load, setLoad] = useState<{
    viewer: string | null;
    items: Option[];
    failed: boolean;
  } | null>(null);
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    if (!active) return;
    const controller = new AbortController();
    void authorClient
      .discoverInterests(controller.signal)
      .then((result) => {
        if (!controller.signal.aborted)
          setLoad({ viewer, items: result.options, failed: false });
      })
      .catch(() => {
        if (!controller.signal.aborted)
          setLoad({ viewer, items: [], failed: true });
      });
    return () => controller.abort();
  }, [viewer, active, attempt]);
  return {
    options: load?.viewer === viewer ? load.items : [],
    failed: load?.viewer === viewer && load.failed,
    retry: () => setAttempt((n) => n + 1),
  };
}
const dimensionName = { category: "类别", script: "书体", era: "时代" };
const count = (set: DiscoverInterests) =>
  Object.values(set).reduce((n, items) => n + (items?.length ?? 0), 0);
export function InterestChoices({
  options,
  initial,
  card = false,
  onDone,
}: {
  options: Option[];
  initial: DiscoverInterests;
  card?: boolean;
  onDone?: () => void;
}) {
  const [draft, setDraft] = useState(initial);
  const toggle = (option: Option) => {
    const current = draft[option.dimension] ?? [],
      selected = current.includes(option.value);
    if (!selected && count(draft) >= 12) return;
    setDraft({
      ...draft,
      [option.dimension]: selected
        ? current.filter((v) => v !== option.value)
        : [...current, option.value],
    });
  };
  return (
    <div className="discover-choices">
      {(["category", "script", "era"] as const).map((d) => {
        const values = options.filter((o) => o.dimension === d);
        return (
          values.length > 0 && (
            <fieldset key={d}>
              <legend>{dimensionName[d]}</legend>
              {values.map((o) => (
                <button
                  type="button"
                  key={o.value}
                  className="phase4-button"
                  aria-pressed={draft[d]?.includes(o.value) ?? false}
                  disabled={!draft[d]?.includes(o.value) && count(draft) >= 12}
                  onClick={() => toggle(o)}
                >
                  {o.label}
                </button>
              ))}
            </fieldset>
          )
        );
      })}
      <div className="discover-choice-actions">
        <button
          className="phase4-button"
          type="button"
          disabled={card && count(draft) === 0}
          onClick={() => {
            setDiscoverPreferences({ interests: draft, dismissed: true });
            onDone?.();
          }}
        >
          完成
        </button>
        {card ? (
          <button
            className="phase4-button"
            type="button"
            onClick={() => setDiscoverPreferences({ dismissed: true })}
          >
            跳过
          </button>
        ) : (
          <button
            className="phase4-button"
            type="button"
            onClick={() => {
              setDraft({});
              setDiscoverPreferences({ interests: {}, dismissed: true });
            }}
          >
            清空
          </button>
        )}
      </div>
    </div>
  );
}
export function DiscoverRecommendationSettings({
  viewer,
}: {
  viewer: string | null;
}) {
  const prefs = useDiscoverPreferences();
  const [edit, setEdit] = useState(false);
  const { options, failed, retry } = useInterestOptions(viewer, edit);
  return (
    <section className={styles.group}>
      <h3>推荐</h3>
      <div className={styles.rows}>
        <label className={styles.row}>
          <span className={styles.rowText}>个性化推荐</span>
          <input
            type="checkbox"
            role="switch"
            checked={prefs.enabled}
            onChange={(e) =>
              setDiscoverPreferences({ enabled: e.target.checked })
            }
          />
        </label>
        <button
          className={styles.row}
          type="button"
          aria-expanded={edit}
          onClick={() => setEdit(!edit)}
        >
          兴趣方向
        </button>
        {edit &&
          (failed ? (
            <button type="button" onClick={retry}>
              重试
            </button>
          ) : (
            <InterestChoices
              options={options}
              initial={prefs.interests}
              onDone={() => setEdit(false)}
            />
          ))}
      </div>
    </section>
  );
}
