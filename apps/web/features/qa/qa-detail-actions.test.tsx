// @vitest-environment jsdom
import { act, useState } from "react";
import { createRoot } from "react-dom/client";
import { describe, expect, it, vi } from "vitest";

import { DetailInteractionsContext } from "../detail/detail-interactions";
import { quickActionContentKey } from "../quick-actions/quick-action-types";
import { QaDetailActions } from "./qa-detail-actions";

import type { CatalogDetailPresentation } from "../detail/catalog-detail-presentation";
import type { ContentQuickActionEnvironment } from "../quick-actions/quick-action-types";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const detail: CatalogDetailPresentation = {
  id: "qa-visual-inscription-01",
  kind: "inscription",
  title: "甲刻（视觉 QA 合成）",
  aliases: [],
  facts: [],
  sections: [],
  source: "qa",
  sourceCitations: [],
  media: [],
};

const Harness = ({
  withInteractions,
  onComment = vi.fn(),
  onRegisterLike,
}: {
  readonly withInteractions: boolean;
  readonly onComment?: () => void;
  readonly onRegisterLike?: (run: () => void) => void;
}) => {
  const [likedIds, setLikedIds] = useState<readonly string[]>([]);
  const [favoriteIds, setFavoriteIds] = useState<readonly string[]>([]);
  const quickActions: ContentQuickActionEnvironment = {
    likedIds,
    favoriteIds,
    onAction: (action, content) => {
      const id = quickActionContentKey(content);
      const toggle = (ids: readonly string[]) =>
        ids.includes(id) ? ids.filter((item) => item !== id) : [...ids, id];
      if (action === "like") setLikedIds(toggle);
      if (action === "favorite") setFavoriteIds(toggle);
    },
  };
  const body = (
    <QaDetailActions
      commentCount={3}
      detail={detail}
      quickActions={quickActions}
    />
  );
  if (!withInteractions) return body;
  return (
    <DetailInteractionsContext.Provider
      value={{
        onComment,
        registerLike: (run) => {
          onRegisterLike?.(run);
          return () => undefined;
        },
      }}
    >
      {body}
    </DetailInteractionsContext.Provider>
  );
};

describe("QaDetailActions", () => {
  it("renders the Calligraphy action row (like, comment, share, favorite, more) with local toggling", () => {
    const onComment = vi.fn();
    let doubleTapLike: (() => void) | undefined;
    const host = document.createElement("div");
    document.body.append(host);
    const root = createRoot(host);
    act(() =>
      root.render(
        <Harness
          onComment={onComment}
          onRegisterLike={(run) => {
            doubleTapLike = run;
          }}
          withInteractions
        />,
      ),
    );

    expect(host.querySelector("[data-feed-post-actions]")).not.toBeNull();
    expect(host.firstElementChild?.hasAttribute("data-feed-post-actions")).toBe(
      true,
    );
    expect(host.querySelector('[aria-label="喜欢"]')).not.toBeNull();
    expect(host.querySelector('[aria-label="评论"]')).not.toBeNull();
    expect(host.querySelector('[aria-label="分享"]')).not.toBeNull();
    expect(host.querySelector('[aria-label="收藏"]')).not.toBeNull();
    expect(host.querySelector("[data-qa-detail-more]")).not.toBeNull();
    expect(
      host.querySelector('[data-feed-post-count="comment"]')?.textContent,
    ).toBe("3");

    const likeButton =
      host.querySelector<HTMLButtonElement>('[aria-label="喜欢"]')!;
    const favoriteButton =
      host.querySelector<HTMLButtonElement>('[aria-label="收藏"]')!;
    const commentButton =
      host.querySelector<HTMLButtonElement>('[aria-label="评论"]')!;

    expect(likeButton.getAttribute("aria-pressed")).toBe("false");
    act(() => likeButton.click());
    expect(likeButton.getAttribute("aria-pressed")).toBe("true");
    act(() => likeButton.click());
    expect(likeButton.getAttribute("aria-pressed")).toBe("false");

    // Double-tap handler likes without unliking.
    act(() => doubleTapLike?.());
    expect(likeButton.getAttribute("aria-pressed")).toBe("true");
    act(() => doubleTapLike?.());
    expect(likeButton.getAttribute("aria-pressed")).toBe("true");

    act(() => favoriteButton.click());
    expect(favoriteButton.getAttribute("aria-pressed")).toBe("true");

    act(() => commentButton.click());
    expect(onComment).toHaveBeenCalledOnce();

    act(() => root.unmount());
    host.remove();
  });

  it("renders the normal Detail action row when outside Calligraphy interactions", () => {
    const host = document.createElement("div");
    document.body.append(host);
    const root = createRoot(host);
    act(() => root.render(<Harness withInteractions={false} />));

    expect(host.querySelector("[data-detail-content-actions]")).not.toBeNull();
    expect(host.querySelector("[data-qa-detail-actions]")).not.toBeNull();
    expect(host.querySelector("[data-qa-detail-more]")).not.toBeNull();

    const likeButton =
      host.querySelector<HTMLButtonElement>('[aria-label="喜欢"]')!;
    expect(likeButton.getAttribute("aria-pressed")).toBe("false");
    act(() => likeButton.click());
    expect(likeButton.getAttribute("aria-pressed")).toBe("true");

    act(() => root.unmount());
    host.remove();
  });
});
