// @vitest-environment jsdom
import { act } from "react";
import type { ReactNode } from "react";
import { createRoot } from "react-dom/client";
import type { Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const { authors, badge } = vi.hoisted(() => ({
  authors: {
    viewer: { id: "viewer-example" } as { id: string } | null,
    checking: false,
    sessionError: false,
    revision: 0,
    listRevision: 0,
    avatarSrc: null as string | null,
  },
  badge: vi.fn(),
}));
vi.mock("./author-context", () => ({ useAuthors: () => authors }));
vi.mock("./author-data", () => ({ authorClient: { badge } }));

import {
  resetAuthorBadges,
  setBadgeFollowing,
  useAuthorBadge,
} from "./author-badges";
import { useAuthorAvatarSources } from "./author-avatar-sources";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const first = "author-first";
const second = "author-second";
const answer = (id: string) => ({
  id,
  displayName: id,
  avatar: { src: `/api/community/media/${id}` },
  following: false,
});
const renders = { [first]: 0, [second]: 0 };
const Header = ({ id }: { id: string }) => {
  renders[id as keyof typeof renders]++;
  const entry = useAuthorBadge(id);
  return <span data-header={id}>{entry?.avatarSrc ?? ""}</span>;
};
const Avatars = ({ ids }: { ids: string[] }) => {
  const source = useAuthorAvatarSources(ids);
  return <span data-avatars="">{ids.map((id) => source(id)).join(" ")}</span>;
};

let root: Root;
let node: HTMLDivElement;
const show = (element: ReactNode) =>
  act(async () => {
    root.render(element);
    await Promise.resolve();
  });
beforeEach(() => {
  resetAuthorBadges();
  badge.mockReset();
  badge.mockImplementation(async (id: string) => answer(id));
  Object.assign(authors, {
    viewer: { id: "viewer-example" },
    checking: false,
    sessionError: false,
    revision: 0,
    listRevision: 0,
  });
  renders[first] = 0;
  renders[second] = 0;
  node = document.createElement("div");
  document.body.append(node);
  root = createRoot(node);
});
afterEach(async () => {
  await act(async () => root.unmount());
  document.body.replaceChildren();
});

describe("shared author badges", () => {
  // WC-4: feed headers, the Detail author line and avatar lists share reads.
  it("reads each author once for headers and avatar lists, and again only for a new list revision", async () => {
    const page = () => (
      <>
        <Header id={first} />
        <Avatars ids={[first, second]} />
      </>
    );
    await show(page());
    expect(badge.mock.calls.map(([id]) => id).sort()).toEqual([first, second]);
    expect(node.querySelector("[data-avatars]")?.textContent).toBe(
      `/api/community/media/${first} /api/community/media/${second}`,
    );
    // A passive same-reader check: checking toggles, revision bumps.
    authors.checking = true;
    await show(page());
    expect(node.querySelector(`[data-header="${first}"]`)?.textContent).toBe(
      `/api/community/media/${first}`,
    );
    authors.checking = false;
    authors.revision++;
    await show(page());
    expect(badge).toHaveBeenCalledTimes(2);
    authors.listRevision++;
    await show(page());
    expect(badge).toHaveBeenCalledTimes(4);
  });

  it("hides badges on a session error and forgets them for another viewer", async () => {
    await show(<Header id={first} />);
    authors.sessionError = true;
    await show(<Header id={first} />);
    expect(node.textContent).toBe("");
    authors.sessionError = false;
    authors.viewer = { id: "viewer-other" };
    badge.mockReturnValue(new Promise(() => undefined));
    await show(<Header id={first} />);
    expect(node.textContent).toBe("");
    expect(badge).toHaveBeenCalledTimes(2);
  });

  // WC-5: an author's update re-renders only that author's headers.
  it("re-renders only the headers of the author that changed", async () => {
    await show(
      <>
        <Header id={first} />
        <Header id={second} />
      </>,
    );
    const before = { ...renders };
    await act(async () => setBadgeFollowing("viewer-example", second, true));
    expect(renders[first]).toBe(before[first]);
    expect(renders[second]).toBe(before[second] + 1);
  });

  it("keeps at most four badge reads in flight for a long avatar list", async () => {
    const ids = Array.from({ length: 7 }, (_, n) => `author-${n}`);
    const waits = new Map<string, (value: unknown) => void>();
    badge.mockImplementation(
      (id: string) => new Promise((resolve) => waits.set(id, resolve)),
    );
    await show(<Avatars ids={ids} />);
    expect(badge).toHaveBeenCalledTimes(4);
    await act(async () => {
      waits.get(badge.mock.calls[0]![0] as string)!(
        answer(badge.mock.calls[0]![0] as string),
      );
      await Promise.resolve();
    });
    expect(badge).toHaveBeenCalledTimes(5);
    expect(new Set(badge.mock.calls.map(([id]) => id)).size).toBe(5);
    // The list leaves: its queued authors are never read.
    await show(<span />);
    await act(async () => {
      for (const resolve of waits.values()) resolve(answer("author-x"));
      await new Promise((done) => setTimeout(done, 0));
    });
    expect(badge).toHaveBeenCalledTimes(5);
  });

  it("drops the oldest badges nobody watches beyond a few hundred authors", async () => {
    const ids = Array.from({ length: 302 }, (_, n) => `author-${n}`);
    const settle = () =>
      act(async () => {
        await new Promise((done) => setTimeout(done, 0));
      });
    await show(<Avatars ids={ids} />);
    await settle();
    expect(badge).toHaveBeenCalledTimes(302);
    // Watched authors are never dropped, however many there are.
    await show(<Header id={first} />);
    await settle();
    expect(badge).toHaveBeenCalledTimes(303);
    await show(<Header id={ids[3]!} />);
    await settle();
    // Still held: no read for an author among the newest 300.
    expect(badge).toHaveBeenCalledTimes(303);
    await show(<Header id={ids[0]!} />);
    await settle();
    expect(badge).toHaveBeenCalledTimes(304);
    expect(badge).toHaveBeenLastCalledWith(ids[0]);
  });
});
