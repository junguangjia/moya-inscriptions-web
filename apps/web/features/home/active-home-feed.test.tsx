// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const { shell } = vi.hoisted(() => ({
  shell: { activeDestination: "home" as string | undefined },
}));
vi.mock("../product-shell/product-shell", () => ({
  useProductShell: () => shell,
}));

import {
  ActiveHomeFeedProvider,
  createActiveHomeFeed,
  useActiveHomeFeed,
  useHomeTimelineActive,
} from "./active-home-feed";

import type { ReactNode } from "react";
import type { Root } from "react-dom/client";
import type { ActiveHomeFeed } from "./active-home-feed";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const renders = { reader: 0, sibling: 0, parent: 0 };
const roots: Root[] = [];

const Reader = () => {
  renders.reader += 1;
  const feed = useActiveHomeFeed();
  const timeline = useHomeTimelineActive();
  return (
    <span
      data-probe=""
      data-feed={feed ?? "none"}
      data-home-timeline={String(timeline)}
    />
  );
};

const Sibling = () => {
  renders.sibling += 1;
  return <span data-sibling="" />;
};

const Parent = ({ children }: { readonly children: ReactNode }) => {
  renders.parent += 1;
  return <div>{children}</div>;
};

const mount = (node: ReactNode) => {
  const container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  roots.push(root);
  act(() => root.render(node));
  return { container, root };
};

const probe = (container: ParentNode) => {
  const element = container.querySelector<HTMLElement>("[data-probe]")!;
  return {
    feed: element.dataset.feed,
    timeline: element.dataset.homeTimeline,
  };
};

const tree = (store: ActiveHomeFeed | null) =>
  store === null ? (
    <Parent>
      <Reader />
      <Sibling />
    </Parent>
  ) : (
    <ActiveHomeFeedProvider value={store}>
      <Parent>
        <Reader />
        <Sibling />
      </Parent>
    </ActiveHomeFeedProvider>
  );

describe("active Home feed (#390 r2 D2)", () => {
  beforeEach(() => {
    shell.activeDestination = "home";
    renders.reader = 0;
    renders.sibling = 0;
    renders.parent = 0;
  });

  afterEach(() => {
    for (const root of roots.splice(0)) act(() => root.unmount());
    document.body.replaceChildren();
  });

  it("reads null outside the provider, so the 时间轴 context is false", () => {
    const { container } = mount(tree(null));
    expect(probe(container)).toEqual({ feed: "none", timeline: "false" });
  });

  it("follows every set and passes `set` unbound", () => {
    const store = createActiveHomeFeed("discover");
    const { container } = mount(tree(store));
    expect(probe(container)).toEqual({ feed: "discover", timeline: "false" });

    // The composition hands `set` to HomeScreen as a bare callback.
    const { set } = store;
    act(() => set("timeline"));
    expect(store.get()).toBe("timeline");
    expect(probe(container)).toEqual({ feed: "timeline", timeline: "true" });

    act(() => set("inscriptions"));
    expect(probe(container)).toEqual({
      feed: "inscriptions",
      timeline: "false",
    });
    act(() => set("calligraphy"));
    expect(probe(container)).toEqual({
      feed: "calligraphy",
      timeline: "false",
    });
  });

  it("re-renders only its readers; a sibling and the parent stay", () => {
    const store = createActiveHomeFeed("discover");
    mount(tree(store));
    expect(renders).toEqual({ reader: 1, sibling: 1, parent: 1 });

    act(() => store.set("timeline"));
    act(() => store.set("discover"));
    expect(renders).toEqual({ reader: 3, sibling: 1, parent: 1 });
  });

  it.each([
    ["home", "true"],
    ["discussion", "false"],
    ["user", "false"],
    // A shell double without the field keeps today's behaviour.
    [undefined, "false"],
  ] as const)(
    "is true only on the Home destination (%s with the 时间轴 feed → %s)",
    (destination, expected) => {
      shell.activeDestination = destination;
      const { container } = mount(tree(createActiveHomeFeed("timeline")));
      expect(probe(container)).toEqual({
        feed: "timeline",
        timeline: expected,
      });
    },
  );

  it("follows the destination while the feed stays 时间轴", () => {
    const store = createActiveHomeFeed("timeline");
    const { container, root } = mount(tree(store));
    expect(probe(container).timeline).toBe("true");
    shell.activeDestination = "discussion";
    act(() => root.render(tree(store)));
    expect(probe(container)).toEqual({ feed: "timeline", timeline: "false" });
    shell.activeDestination = "home";
    act(() => root.render(tree(store)));
    expect(probe(container).timeline).toBe("true");
  });

  it("server-renders the initial feed", () => {
    expect(
      renderToStaticMarkup(tree(createActiveHomeFeed("timeline"))),
    ).toContain('data-feed="timeline" data-home-timeline="true"');
    expect(
      renderToStaticMarkup(tree(createActiveHomeFeed("discover"))),
    ).toContain('data-feed="discover" data-home-timeline="false"');
    expect(renderToStaticMarkup(tree(null))).toContain(
      'data-feed="none" data-home-timeline="false"',
    );
  });

  it("calls no listener when the same feed is set, and none after unsubscribing", () => {
    const store = createActiveHomeFeed("discover");
    const listener = vi.fn();
    const unsubscribe = store.subscribe(listener);

    store.set("discover");
    expect(listener).not.toHaveBeenCalled();

    store.set("timeline");
    expect(listener).toHaveBeenCalledTimes(1);
    store.set("timeline");
    expect(listener).toHaveBeenCalledTimes(1);

    unsubscribe();
    store.set("discover");
    expect(listener).toHaveBeenCalledTimes(1);
    expect(store.get()).toBe("discover");
  });

  it("notifies every listener even when one unsubscribes while notified", () => {
    const store = createActiveHomeFeed("discover");
    const second = vi.fn();
    const unsubscribeFirst = store.subscribe(() => unsubscribeFirst());
    store.subscribe(second);
    store.set("timeline");
    expect(second).toHaveBeenCalledTimes(1);
  });

  it("stops updating an unmounted reader", () => {
    const store = createActiveHomeFeed("discover");
    const { root } = mount(tree(store));
    act(() => root.unmount());
    roots.splice(roots.indexOf(root), 1);
    act(() => store.set("timeline"));
    expect(renders.reader).toBe(1);
  });
});
