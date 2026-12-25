"use client";
import { useEffect, useId, useState, useSyncExternalStore } from "react";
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
import { SettingsIcon } from "./settings-icons";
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
    loading: active && load?.viewer !== viewer,
    failed: load?.viewer === viewer && load.failed,
    retry: () => {
      setLoad(null);
      setAttempt((n) => n + 1);
    },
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
  const groupPrefix = useId();
  const selectedCount = count(draft);
  const toggle = (option: Option) => {
    const current = draft[option.dimension] ?? [],
      selected = current.includes(option.value);
    if (!selected && selectedCount >= 12) return;
    setDraft({
      ...draft,
      [option.dimension]: selected
        ? current.filter((v) => v !== option.value)
        : [...current, option.value],
    });
  };
  return (
    <div className="discover-choices">
      <div className="discover-choice-groups">
        {(["category", "script", "era"] as const).map((d) => {
          const values = options.filter((o) => o.dimension === d);
          const labelId = `${groupPrefix}-${d}`;
          return (
            values.length > 0 && (
              <div
                key={d}
                role="group"
                aria-labelledby={labelId}
                className="discover-choice-group"
              >
                <span id={labelId} className="discover-choice-label">
                  {dimensionName[d]}
                </span>
                <div
                  className="discover-choice-pills"
                  data-local-horizontal=""
                  data-settings-no-swipe=""
                >
                  {values.map((o) => {
                    const pressed = draft[d]?.includes(o.value) ?? false;
                    return (
                      <button
                        type="button"
                        key={o.value}
                        className="discover-choice-pill"
                        aria-pressed={pressed}
                        disabled={!pressed && selectedCount >= 12}
                        onClick={() => toggle(o)}
                      >
                        {o.label}
                      </button>
                    );
                  })}
                </div>
              </div>
            )
          );
        })}
      </div>
      <div className="discover-choice-footer">
        <div className="discover-choice-meta">
          {card && (
            <>
              <a className="discover-interest-privacy" href="/policies/privacy">
                隐私政策
              </a>
              <span aria-hidden="true">·</span>
            </>
          )}
          <span>
            {selectedCount > 0
              ? `已选 ${selectedCount} 项`
              : card
                ? "最多可选 12 项"
                : "未限定方向"}
          </span>
        </div>
        <div className="discover-choice-actions">
          {!card && (
            <button
              className="discover-choice-secondary"
              type="button"
              onClick={() => {
                setDraft({});
                setDiscoverPreferences({ interests: {}, dismissed: true });
              }}
            >
              清空
            </button>
          )}
          <button
            className="discover-choice-submit"
            type="button"
            disabled={card && selectedCount === 0}
            onClick={() => {
              setDiscoverPreferences({ interests: draft, dismissed: true });
              onDone?.();
            }}
          >
            完成
          </button>
        </div>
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
  const { options, loading, failed, retry } = useInterestOptions(viewer, edit);
  const switchLabelId = useId();
  const switchHintId = useId();
  const savedCount = count(prefs.interests);
  const summary = savedCount > 0 ? `已选 ${savedCount} 项` : "全部内容";
  const toggleEnabled = () =>
    setDiscoverPreferences({ enabled: !prefs.enabled });
  return (
    <section className={styles.group}>
      <h3>推荐</h3>
      <div className={styles.rows}>
        <div className={styles.row}>
          <span
            className={`${styles.rowIcon} ${styles.switchRowText}`}
            onClick={toggleEnabled}
          >
            <SettingsIcon name="compass" />
          </span>
          <span
            className={`${styles.rowText} ${styles.switchRowText}`}
            onClick={toggleEnabled}
          >
            <span id={switchLabelId}>个性化推荐</span>
            <small id={switchHintId}>
              {prefs.enabled
                ? "按所选兴趣优先排列发现页内容"
                : "已关闭，不再发送兴趣偏好"}
            </small>
          </span>
          <button
            type="button"
            role="switch"
            aria-checked={prefs.enabled}
            aria-labelledby={switchLabelId}
            aria-describedby={switchHintId}
            className={styles.switch}
            onClick={toggleEnabled}
          >
            <span aria-hidden="true" className={styles.switchThumb} />
          </button>
        </div>
        <button
          className={styles.row}
          type="button"
          aria-expanded={edit}
          aria-description={summary}
          onClick={() => setEdit(!edit)}
        >
          <span className={styles.rowIcon}>
            <SettingsIcon name="bookmark" />
          </span>
          <span className={styles.rowText}>兴趣方向</span>
          <span
            aria-hidden="true"
            className={styles.rowMeta}
            data-summary={summary}
          />
          <SettingsIcon className={styles.chevron} name="chevron-right" />
        </button>
        {edit && (
          <div className={styles.recommendationPanel}>
            {failed ? (
              <div className={styles.recommendationState}>
                <span>读取兴趣方向失败</span>
                <button
                  type="button"
                  className={styles.recommendationRetry}
                  onClick={retry}
                >
                  重试
                </button>
              </div>
            ) : loading ? (
              <p className={styles.status} role="status">
                正在读取兴趣方向…
              </p>
            ) : (
              <InterestChoices
                options={options}
                initial={prefs.interests}
                onDone={() => setEdit(false)}
              />
            )}
          </div>
        )}
      </div>
    </section>
  );
}
