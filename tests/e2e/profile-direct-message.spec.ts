import { fixtureWorkCard } from "./support/author-views";
import { fixtureQueuePage } from "./support/discover-queue";
import { expect, test } from "@playwright/test";
import type { Page } from "@playwright/test";

import { addSessionCookie } from "./support/session-cookie";

const viewer = {
  id: `user-${"1".repeat(32)}`,
  handle: "synthetic-viewer",
  displayName: "私信测试读者",
};
const participant = {
  id: `user-${"2".repeat(32)}`,
  handle: "synthetic-participant",
  displayName: "私信测试作者",
};
const conversationDialog = async (page: Page) =>
  page.getByRole("dialog", {
    name:
      (await page
        .locator("[data-product-shell]")
        .getAttribute("data-desktop")) === "true"
        ? "消息"
        : participant.displayName,
    exact: true,
  });
const avatarId = `user-media-${"d".repeat(32)}`;
const actorAvatar = {
  id: avatarId,
  src: `/api/community/media/${avatarId}`,
  width: 1,
  height: 1,
};
const avatarPng = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII=",
  "base64",
);
const workId = `work-${"3".repeat(32)}`;
const work = {
  id: workId,
  authorId: participant.id,
  authorName: participant.displayName,
  title: "私信导航测试作品",
  text: "从作品详情打开作者主页，再发起私信。",
  media: [],
  firstPublishedAt: "2026-10-10T00:00:00.000Z",
  version: 1,
  canEdit: false,
  available: true,
};
const conversation = {
  id: `dm-${"4".repeat(32)}`,
  participant: {
    id: participant.id,
    displayName: participant.displayName,
    available: true,
  },
  state: "active",
  canSend: true,
  sendRefusal: null,
  lastMessage: null,
  unreadCount: 0,
  muted: false,
  hidden: false,
  readSequence: 0,
  createdAt: "2026-10-10T00:00:00.000Z",
};

async function fixture(
  page: Page,
  existing = false,
  delay?: {
    pair: Promise<void>;
    history: Promise<void>;
    reads: string[];
  },
  avatar: typeof actorAvatar | null = null,
) {
  // A signed-in browser carries its session cookie: a wide screen keeps the
  // deep link and waits for /me instead of browse-only (pc-browse-only-v1).
  const baseURL = test.info().project.use.baseURL;
  if (typeof baseURL !== "string") throw new Error("Missing E2E base URL");
  await addSessionCookie(page.context(), baseURL);
  const sends: string[] = [];
  await page.route("**/api/community/**", async (route) => {
    const url = new URL(route.request().url());
    const path = url.pathname.replace("/api/community/", "");
    if (
      route.request().method() !== "GET" &&
      !(route.request().method() === "POST" && path === "discover/queue")
    ) {
      sends.push(path);
      return route.fulfill({ status: 400, json: { error: {} } });
    }
    delay?.reads.push(path);
    if (path === "me") return route.fulfill({ json: viewer });
    if (path === `media/${avatarId}`)
      return route.fulfill({ contentType: "image/png", body: avatarPng });
    if (
      path === `authors/${participant.id}` &&
      url.searchParams.get("view") === "badge"
    )
      return route.fulfill({
        json: { ...participant, avatar, following: false },
      });
    if (path === `authors/${participant.id}`)
      return route.fulfill({
        json: {
          ...participant,
          bio: "合成私信导航回归资料。",
          avatar,
          isOwner: false,
          following: false,
          privacy: {
            following: "public",
            followers: "public",
            favorites: "public",
            likes: "public",
          },
          totals: {
            works: 1,
            following: 0,
            followers: 0,
            favorites: 0,
            likes: 0,
          },
          nextAvatarChangeAt: null,
        },
      });
    if (path === `works/${workId}`) return route.fulfill({ json: work });
    if (path === `authors/${participant.id}/works`)
      return route.fulfill({
        json: {
          items: [
            url.searchParams.get("view") === "cards"
              ? fixtureWorkCard(work)
              : work,
          ],
          total: 1,
          page: 1,
          pageSize: 12,
        },
      });
    if (path === "discover" || path === "discover/queue") {
      const items = [
        {
          target: { type: "work", id: workId },
          title: "私信导航测试作品",
          excerpt: "从作品详情打开作者主页，再发起私信。",
          aliases: [],
          kind: null,
          authorId: participant.id,
          firstPublishedAt: "2026-10-10T00:00:00.000Z",
          media: null,
        },
      ];
      if (path === "discover/queue")
        return route.fulfill({
          json: fixtureQueuePage(items, route.request().postDataJSON()),
        });
      return route.fulfill({
        json: {
          items,
          sequence: "11111111-1111-4111-8111-111111111111",
          nextAfter: 1,
          hasMore: false,
        },
      });
    }
    if (path === "messages/unread")
      return route.fulfill({ json: { unreadConversations: 0 } });
    if (path === `messages/with/${participant.id}`) {
      await delay?.pair;
      return route.fulfill({
        json: { conversation: existing ? conversation : null },
      });
    }
    if (path === "messages")
      return route.fulfill({
        json: { items: existing ? [conversation] : [], nextCursor: null },
      });
    if (path === `messages/${conversation.id}`) {
      await delay?.history;
      return route.fulfill({
        json: { conversation, items: [], nextBefore: null },
      });
    }
    if (path.endsWith("/comments"))
      return route.fulfill({
        json: {
          visibleTotal: 0,
          hot: [],
          items: [],
          total: 0,
          page: 1,
          pageSize: 20,
          totalPages: 0,
        },
      });
    return route.fulfill({
      json: { items: [], total: 0, page: 1, pageSize: 12 },
    });
  });
  return sends;
}

for (const source of [
  "home",
  "detail",
  "nested-profile",
  "messages",
] as const) {
  for (const existing of source === "messages" ? [true] : [false, true]) {
    test(`profile private message opens a ${existing ? "canonical" : "new"} conversation from ${source}`, async ({
      page,
    }) => {
      const sends = await fixture(page, existing);
      await page.goto(
        source === "home" || source === "nested-profile"
          ? `/?authorId=${participant.id}#profile`
          : "/",
      );
      await expect(page.locator("[data-product-boot]")).toHaveCount(0);
      // /me has answered: no screen width keeps the signed-in viewer browsing only.
      await expect(page.locator("[data-product-shell]")).toHaveAttribute(
        "data-browse-only",
        "false",
      );
      if (source === "messages") {
        await page
          .getByRole("button", { name: "打开消息", exact: true })
          .click();
        await page
          .getByRole("button", {
            name: `打开与${participant.displayName}的私信`,
            exact: true,
          })
          .click();
        const desktop =
          (await page
            .locator("[data-product-shell]")
            .getAttribute("data-desktop")) === "true";
        const conversation = desktop ? page.locator("[data-dm-view]") : page;
        await conversation
          .getByRole("button", { name: `查看${participant.displayName}的主页` })
          .click();
      }
      if (source === "detail" || source === "nested-profile") {
        await page
          .locator(`[data-content-id="${workId}"]`)
          .getByRole("button", { name: /打开/u })
          .click();
        await expect(page.locator("[data-detail-state=loaded]")).toBeVisible();
        await page
          .getByRole("button", { name: participant.displayName })
          .click();
      }
      await page
        .getByRole("button", { name: `给 ${participant.displayName} 发私信` })
        .click();
      const dialog = await conversationDialog(page);
      await expect(dialog).toBeVisible();
      await expect(
        dialog.getByRole("textbox", { name: "私信内容" }),
      ).toBeEditable();
      await expect(
        dialog.locator(
          existing
            ? `[data-dm-conversation="${conversation.id}"]`
            : `[data-dm-start="${participant.id}"]`,
        ),
      ).toBeVisible();
      await expect(page.locator("dialog[open]")).toHaveCount(1);
      await expect(
        page.locator(`[data-author-profile="${participant.id}"]`),
      ).toHaveCount(0);
      expect(sends).toEqual([]);
      await dialog.getByRole("button", { name: "返回", exact: true }).click();
      await expect(
        page.getByRole("dialog", { name: "消息", exact: true }),
      ).toBeVisible();
      await expect(
        page.locator('[data-dm-view="conversation"], [data-dm-view="start"]'),
      ).toHaveCount(0);
    });
  }
}

for (const existing of [false, true]) {
  test(`slow ${existing ? "existing" : "new"} entry preserves its frame, draft and safe-area composer`, async ({
    page,
  }, testInfo) => {
    let resolvePair!: () => void;
    let resolveHistory!: () => void;
    const reads: string[] = [];
    const sends = await fixture(page, existing, {
      reads,
      pair: new Promise<void>((resolve) => {
        resolvePair = resolve;
      }),
      history: new Promise<void>((resolve) => {
        resolveHistory = resolve;
      }),
    });
    await page.goto(`/?authorId=${participant.id}#profile`);
    await expect(page.locator("[data-product-boot]")).toHaveCount(0);
    await expect(page.locator("[data-product-shell]")).toHaveAttribute(
      "data-browse-only",
      "false",
    );
    await page.evaluate(() => {
      const observations: boolean[] = [];
      Object.assign(window, { dmListFrames: observations });
      const frame = () => {
        const list = document.querySelector("dialog[open] [data-dm-list]");
        observations.push(Boolean(list?.getClientRects().length));
        requestAnimationFrame(frame);
      };
      requestAnimationFrame(frame);
    });
    try {
      await page
        .getByRole("button", { name: `给 ${participant.displayName} 发私信` })
        .click();
      const dialog = await conversationDialog(page);
      const input = dialog.getByRole("textbox", { name: "私信内容" });
      await expect(dialog.locator('[data-dm-view="pending"]')).toBeVisible();
      await expect(input).toBeEditable();
      await input.fill("加载期间的草稿");
      await expect(
        dialog.getByRole("button", { name: "发送", exact: true }),
      ).toBeDisabled();
      const original = await input.elementHandle();
      const desktop =
        (await page
          .locator("[data-product-shell]")
          .getAttribute("data-desktop")) === "true";
      if (desktop)
        await expect.poll(() => reads.includes("messages")).toBe(true);
      else expect(reads.filter((path) => path === "messages")).toEqual([]);
      resolvePair();
      if (existing) {
        await expect
          .poll(() => reads.includes(`messages/${conversation.id}`))
          .toBe(true);
        await expect(dialog.locator('[data-dm-view="pending"]')).toBeVisible();
        await expect(input).toHaveValue("加载期间的草稿");
        await expect(
          dialog.getByRole("button", { name: "发送", exact: true }),
        ).toBeDisabled();
      }
      resolveHistory();
      await expect(
        dialog.locator(
          `[data-dm-view="${existing ? "conversation" : "start"}"]`,
        ),
      ).toBeVisible();
      await expect(input).toHaveValue("加载期间的草稿");
      expect(
        await input.evaluate((current, first) => current === first, original),
      ).toBe(true);
      await expect(input).toBeFocused();
      await expect(
        dialog.getByRole("button", { name: "发送", exact: true }),
      ).toBeEnabled();
      const layout = await dialog.evaluate((element) => {
        const composer = element.querySelector("[data-message-composer]")!;
        const textarea = composer.querySelector("textarea")!;
        const stream = element.querySelector("[data-dm-stream]")!;
        const safeArea = document.createElement("div");
        safeArea.style.paddingBottom = "env(safe-area-inset-bottom)";
        document.body.append(safeArea);
        const inset = parseFloat(getComputedStyle(safeArea).paddingBottom);
        safeArea.remove();
        return {
          padding: parseFloat(getComputedStyle(element).paddingBottom),
          bottomGap:
            element.getBoundingClientRect().bottom -
            composer.getBoundingClientRect().bottom,
          inputHeight: textarea.getBoundingClientRect().height,
          streamOverlap:
            stream.getBoundingClientRect().bottom -
            composer.getBoundingClientRect().top,
          inset,
          listFrames: (window as unknown as { dmListFrames: boolean[] })
            .dmListFrames,
        };
      });
      expect(layout.padding).toBe(layout.inset);
      expect(Math.abs(layout.bottomGap - layout.inset)).toBeLessThanOrEqual(2);
      expect(layout.inputHeight).toBe(44);
      expect(layout.streamOverlap).toBeLessThanOrEqual(1);
      // Desktop keeps its conversation list beside the editor; compact views
      // preserve the accepted single conversation frame without a list flash.
      expect(layout.listFrames.some(Boolean)).toBe(desktop);
      expect(sends).toEqual([]);
      await page.screenshot({ path: testInfo.outputPath("stable-chat.png") });
      await dialog.getByRole("button", { name: "返回", exact: true }).click();
      await expect(
        page.getByRole("dialog", { name: "消息", exact: true }),
      ).toBeVisible();
      await expect(
        page.locator('[data-dm-view="conversation"], [data-dm-view="start"]'),
      ).toHaveCount(0);
    } finally {
      resolvePair();
      resolveHistory();
    }
  });
}

for (const entry of ["list", "conversation"] as const) {
  test(`the private message ${entry} avatar opens a work and restores its original view`, async ({
    page,
  }) => {
    const sends = await fixture(page, true, undefined, actorAvatar);
    await page.goto("/");
    await expect(page.locator("[data-product-boot]")).toHaveCount(0);
    await page.getByRole("button", { name: "打开消息", exact: true }).click();
    const list = page.getByRole("dialog", { name: "消息", exact: true });
    const row = list.locator(`[data-dm-row="${conversation.id}"]`);
    const desktop =
      (await page
        .locator("[data-product-shell]")
        .getAttribute("data-desktop")) === "true";
    const session = page.locator(`[data-dm-conversation="${conversation.id}"]`);
    const draft = "退出查看作品前保留的私信草稿";
    await expect(row).toBeVisible();

    if (entry === "conversation") {
      await row
        .getByRole("button", {
          name: `打开与${participant.displayName}的私信`,
          exact: true,
        })
        .click();
      await expect(session).toBeVisible();
      await session.getByRole("textbox", { name: "私信内容" }).fill(draft);
    }
    const avatarHost =
      entry === "list"
        ? row
        : desktop
          ? session
          : await conversationDialog(page);
    const avatarButton = avatarHost.getByRole("button", {
      name: `查看${participant.displayName}的主页`,
      exact: true,
    });
    const image = avatarButton.locator("img");
    await expect(image).toHaveAttribute("src", actorAvatar.src);
    await expect
      .poll(() =>
        image.evaluate((photo: HTMLImageElement) => photo.naturalWidth),
      )
      .toBe(1);
    await avatarButton.click();

    const profile = page.locator(`[data-author-profile="${participant.id}"]`);
    const workButton = profile
      .locator(`[data-content-id="${workId}"]`)
      .getByRole("button", { name: `打开${work.title}`, exact: true });
    await expect(workButton).toBeVisible();
    await workButton.click();
    const detail = page.locator('[data-detail-state="loaded"]');
    await expect(detail).toBeVisible();
    await expect(page).toHaveURL(new RegExp(`workId=${workId}`));
    await expect(page.locator("dialog[open] [data-message-live]")).toHaveCount(
      0,
    );
    await detail.getByRole("button", { name: "返回", exact: true }).click();
    await expect(workButton).toBeVisible();
    await expect(detail).toHaveCount(0);
    await expect(page.locator("dialog[open] [data-message-live]")).toHaveCount(
      0,
    );
    await profile.getByRole("button", { name: "返回", exact: true }).click();
    await expect(profile).toHaveCount(0);

    if (entry === "conversation") {
      await expect(session).toBeVisible();
      await expect(
        session.getByRole("textbox", { name: "私信内容" }),
      ).toHaveValue(draft);
      await (
        await conversationDialog(page)
      )
        .getByRole("button", { name: "返回", exact: true })
        .click();
    }
    await expect(row).toBeVisible();
    await expect(session).toHaveCount(0);
    expect(sends).toEqual([]);
  });
}
