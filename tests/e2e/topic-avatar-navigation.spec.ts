import { fixtureWorkCard } from "./support/author-views";
import { expect, test } from "@playwright/test";
import type { Page } from "@playwright/test";
import {
  articleCollectionDetailSchema,
  articleDetailSchema,
  articleSummarySchema,
  contentCardSchema,
  discussionPageSchema,
  threadSummarySchema,
  workPageSchema,
  workSchema,
} from "@moya/contracts/schemas";
import { addSessionCookie } from "./support/session-cookie";

const viewer = {
  id: `user-${"1".repeat(32)}`,
  handle: "topic-nav-reader",
  displayName: "测试读者",
};
const actor = {
  id: `user-${"2".repeat(32)}`,
  handle: "topic-nav-commenter",
  displayName: "测试留言者",
};
const avatarId = `user-media-${"6".repeat(32)}`;
const avatarSrc = `/api/community/media/${avatarId}`;
const avatarPng = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII=",
  "base64",
);
const when = "2026-10-10T00:00:00.000Z";
const articleSummary = articleSummarySchema.parse({
  id: `article-${"1".repeat(32)}`,
  presentation: "news",
  title: "头像导航测试文章",
  subtitle: null,
  summary: "摘要",
  section: "测试",
  issue: null,
  byline: "测试编辑室",
  cover: null,
  firstPublishedAt: when,
  publishedAt: when,
  updatedAt: when,
});
const article = articleDetailSchema.parse({
  ...articleSummary,
  intro: null,
  sections: [
    {
      heading: null,
      paragraphs: ["用于验证头像导航的文章。"],
      image: null,
      imageCaption: null,
    },
  ],
  citations: [],
});
const collection = articleCollectionDetailSchema.parse({
  id: `collection-${"2".repeat(32)}`,
  title: "头像导航测试专题",
  subtitle: null,
  summary: null,
  category: null,
  issue: null,
  cover: null,
  memberTotal: 1,
  firstPublishedAt: when,
  publishedAt: when,
  updatedAt: when,
  members: [{ kind: "article", position: 0, article: articleSummary }],
});
const thread = threadSummarySchema.parse({
  id: `thread-${"3".repeat(32)}`,
  title: "头像导航测试话题",
  description: "用于验证返回话题帖子的阅读位置。",
  tags: [],
  status: "open",
  heat: 0,
  postCount: 1,
  latestActivityAt: when,
  createdAt: when,
  unread: false,
});
const workFixture = (person: typeof viewer, seed: string, title: string) =>
  workSchema.parse({
    id: `work-${seed.repeat(32)}`,
    authorId: person.id,
    authorName: person.displayName,
    title,
    text: title,
    media: [],
    firstPublishedAt: when,
    version: 1,
    canEdit: false,
    available: true,
  });
const threadPost = workFixture(viewer, "4", "话题原帖");
const profileWork = workFixture(actor, "5", "留言者的作品");
const commentText = "点头像打开留言者主页。";
const commentId = "comment-topic-navigation";
const contextComments = Array.from({ length: 8 }, (_, index) => ({
  id: `comment-topic-context-${index + 1}`,
  text: `上下文 ${index + 1}。${"保留原来的评论阅读位置。".repeat(7)}`,
}));
const discussion = (type: "article" | "work", id: string) => {
  const items = [...contextComments, { id: commentId, text: commentText }].map(
    (comment) => {
      const author = comment.id === commentId ? actor : viewer;
      return {
        ...comment,
        target: { type, id },
        author: { id: author.id, displayName: author.displayName },
        createdAt: when,
        likeCount: 0,
        liked: false,
        deleted: false,
        replies: [],
        replyTotal: 0,
        replyPageTotal: 0,
      };
    },
  );
  return discussionPageSchema.parse({
    visibleTotal: items.length,
    hot: [],
    items,
    total: items.length,
    page: 1,
    pageSize: 10,
    totalPages: 1,
  });
};

async function installFixture(page: Page) {
  const baseURL = test.info().project.use.baseURL;
  if (typeof baseURL !== "string") throw new Error("Missing E2E base URL");
  await addSessionCookie(page.context(), baseURL);
  await page.route("**/api/community/**", async (route) => {
    const url = new URL(route.request().url());
    const path = url.pathname;
    if (path === "/api/community/me") return route.fulfill({ json: viewer });
    if (path === "/api/community/notifications/stream") return route.abort();
    if (path === "/api/community/messages/unread")
      return route.fulfill({ json: { unreadConversations: 0 } });
    if (path === "/api/community/messages")
      return route.fulfill({ json: { items: [], nextCursor: null } });
    if (path === `/api/community/messages/with/${actor.id}`)
      return route.fulfill({ json: { conversation: null } });
    if (path === avatarSrc)
      return route.fulfill({ contentType: "image/png", body: avatarPng });
    if (path === `/api/community/editorial/articles/${article.id}`)
      return route.fulfill({ json: article });
    if (path === `/api/community/editorial/collections/${collection.id}`)
      return route.fulfill({ json: collection });
    if (path === `/api/community/discussion/article/${article.id}`)
      return route.fulfill({ json: discussion("article", article.id) });
    if (path === `/api/community/threads/${thread.id}`)
      return route.fulfill({ json: thread });
    if (path === `/api/community/threads/${thread.id}/posts`)
      return route.fulfill({
        json: workPageSchema.parse({
          items: [threadPost],
          total: 1,
          page: 1,
          pageSize: 20,
        }),
      });
    if (path === `/api/community/threads/${thread.id}/read`)
      return route.fulfill({ json: { observedActivityAt: when } });
    if (path === `/api/community/discussion/work/${threadPost.id}`)
      return route.fulfill({ json: discussion("work", threadPost.id) });
    if (
      path === `/api/community/authors/${actor.id}` ||
      path === `/api/community/authors/${viewer.id}`
    ) {
      const person = path.endsWith(actor.id) ? actor : viewer;
      if (url.searchParams.get("view") === "badge")
        return route.fulfill({
          json: {
            ...person,
            avatar:
              person.id === actor.id
                ? { id: avatarId, src: avatarSrc, width: 1, height: 1 }
                : null,
            following: false,
          },
        });
      return route.fulfill({
        json: {
          ...person,
          bio: "",
          avatar:
            person.id === actor.id
              ? { id: avatarId, src: avatarSrc, width: 1, height: 1 }
              : null,
          isOwner: person.id === viewer.id,
          following: false,
          privacy: {
            following: "public",
            followers: "public",
            favorites: "public",
            likes: "public",
          },
          totals: {
            works: person.id === actor.id ? 1 : 0,
            following: 0,
            followers: 0,
            favorites: 0,
            likes: 0,
          },
          nextAvatarChangeAt: null,
        },
      });
    }
    if (
      path === `/api/community/authors/${actor.id}/works` &&
      url.searchParams.get("view") === "cards"
    )
      return route.fulfill({
        json: {
          items: [fixtureWorkCard(profileWork)],
          total: 1,
          page: 1,
          pageSize: 12,
        },
      });
    if (path === `/api/community/authors/${actor.id}/works`)
      return route.fulfill({
        json: workPageSchema.parse({
          items: [profileWork],
          total: 1,
          page: 1,
          pageSize: 12,
        }),
      });
    if (path === `/api/community/works/${profileWork.id}`)
      return route.fulfill({ json: profileWork });
    if (path === `/api/community/content/work/${profileWork.id}/card`)
      return route.fulfill({
        json: contentCardSchema.parse({
          target: { type: "work", id: profileWork.id },
          title: profileWork.title,
          excerpt: profileWork.text,
          aliases: [],
          kind: null,
          authorId: actor.id,
          firstPublishedAt: when,
          media: null,
        }),
      });
    return route.continue();
  });
}

for (const source of ["article", "collection", "thread"] as const) {
  test(`${source} comment avatar returns from a profile work to the same comment view`, async ({
    page,
  }) => {
    await installFixture(page);
    const id =
      source === "article"
        ? article.id
        : source === "collection"
          ? collection.id
          : thread.id;
    await page.goto(`/?topic=${id}`);
    const topic = page.locator(
      source === "thread"
        ? `[data-thread-detail="${id}"]`
        : `[data-editorial-detail="${id}"]`,
    );
    if (source === "thread") {
      await topic
        .getByRole("button", { name: `阅读${viewer.displayName}的帖子` })
        .click();
    } else {
      if (source === "collection")
        await topic
          .getByRole("button", { name: `阅读文章 ${article.title}` })
          .click();
      await topic.locator("[data-preview-reader]").press("ArrowLeft");
    }
    const comment = topic.locator(`[data-comment-id="${commentId}"]`);
    const avatar = comment.getByRole("button", {
      name: `打开${actor.displayName}的主页`,
      exact: true,
    });
    const initial = topic
      .locator(`[data-comment-id="${contextComments[0]!.id}"]`)
      .getByRole("img", { name: `${viewer.displayName}的头像` });
    await expect(initial).toHaveText("测");
    await expect(initial.locator("img")).toHaveCount(0);
    await expect(avatar.locator("img")).toHaveAttribute("src", avatarSrc);
    await avatar.scrollIntoViewIfNeeded();
    await expect
      .poll(() =>
        avatar
          .locator("img")
          .evaluate((image: HTMLImageElement) => image.naturalWidth),
      )
      .toBe(1);
    const scroller = topic.locator(
      source === "thread"
        ? "[data-post-reader]"
        : '[data-reading-page="comments"]',
    );
    const commentTop = await scroller.evaluate((element) => element.scrollTop);
    expect(commentTop).toBeGreaterThan(0);
    const origin = page.url();
    await avatar.click();

    const profile = page.locator(`[data-author-profile="${actor.id}"]`);
    const work = profile
      .locator(`[data-content-id="${profileWork.id}"]`)
      .getByRole("button", { name: `打开${profileWork.title}`, exact: true });
    await expect(work).toBeVisible();
    await expect(topic).toBeHidden();
    await work.click();

    const detail = page.locator('[data-detail-state="loaded"]');
    await expect(detail).toBeVisible();
    await expect(page).toHaveURL(new RegExp(`workId=${profileWork.id}`));
    await expect(topic).toBeHidden();
    await detail.getByRole("button", { name: "返回", exact: true }).click();
    await expect(work).toBeVisible();
    await expect(topic).toBeHidden();
    await profile.getByRole("button", { name: "返回", exact: true }).click();

    await expect(page).toHaveURL(origin);
    await expect(comment.getByText(commentText, { exact: true })).toBeVisible();
    await expect(avatar).toBeInViewport();
    await expect(avatar).toBeFocused();
    await expect
      .poll(async () =>
        Math.abs(
          (await scroller.evaluate((element) => element.scrollTop)) -
            commentTop,
        ),
      )
      .toBeLessThan(1);
    await expect(profile).toHaveCount(0);
    if (source === "thread") {
      await expect(
        topic.locator(`[data-thread-post-detail="${threadPost.id}"]`),
      ).toBeVisible();
      await topic.getByRole("button", { name: "返回话题" }).click();
      const postCard = topic.getByRole("button", {
        name: `阅读${viewer.displayName}的帖子`,
      });
      await expect(postCard).toBeVisible();

      // A browser history-menu jump can skip the profile and the Thread post.
      await postCard.click();
      await avatar.click();
      await work.click();
      await expect(detail).toBeVisible();
      await page.evaluate(() => history.go(-3));
      await expect(postCard).toBeVisible();
      await expect(detail).toHaveCount(0);
      await expect(profile).toHaveCount(0);
    }
    if (source === "collection") {
      await topic.getByRole("button", { name: "返回专题" }).click();
      await expect(
        topic.getByRole("button", { name: `阅读文章 ${article.title}` }),
      ).toBeVisible();
    }
  });
}

test("a Thread comment author's profile can open their private message", async ({
  page,
}) => {
  await installFixture(page);
  await page.goto(`/?topic=${thread.id}`);
  const topic = page.locator(`[data-thread-detail="${thread.id}"]`);
  await topic
    .getByRole("button", { name: `阅读${viewer.displayName}的帖子` })
    .click();
  await topic
    .locator(`[data-comment-id="${commentId}"]`)
    .getByRole("button", {
      name: `打开${actor.displayName}的主页`,
      exact: true,
    })
    .click();
  await page
    .getByRole("button", {
      name: `给 ${actor.displayName} 发私信`,
      exact: true,
    })
    .click();
  await expect(page.locator(`[data-dm-start="${actor.id}"]`)).toBeVisible();
  await expect(topic).toHaveCount(0);
});
