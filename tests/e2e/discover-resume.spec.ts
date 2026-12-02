import { expect, test } from "@playwright/test";
import { readPagingWebPort } from "./support/e2e-ports";

test("phone Discover reload preserves cards below the measured masonry viewport", async ({
  page,
}, info) => {
  test.skip(
    info.project.name !== "desktop-chromium",
    "Use one deterministic phone-size viewport",
  );
  await page.setViewportSize({ width: 390, height: 620 });
  await page.addInitScript(() =>
    localStorage.setItem("yoyi.home-feed-layout.v2", "single"),
  );
  const starts: { after: number; passed: number[] }[] = [];
  page.on("request", (request) => {
    if (
      request.method() === "POST" &&
      new URL(request.url()).pathname === "/api/community/discover/queue"
    ) {
      const body = request.postDataJSON();
      starts.push({ after: body.after, passed: body.passed });
    }
  });
  await page.goto("http://127.0.0.1:" + readPagingWebPort() + "/");
  const feed = page.locator('[data-home-feed-panel="discover"]');
  await expect(
    feed.locator('[data-layout-ready="true"]').first(),
  ).toBeVisible();
  const cards = feed.locator("[data-discover-ordinal]");
  await expect.poll(() => cards.count()).toBeGreaterThanOrEqual(12);
  const below = await cards.evaluateAll((nodes) =>
    nodes
      .filter((n) => {
        const box = n.firstElementChild?.getBoundingClientRect();
        return box && box.height > 0 && box.top > innerHeight + 150;
      })
      .map((n) => Number((n as HTMLElement).dataset.discoverOrdinal)),
  );
  expect(below.length).toBeGreaterThan(0);
  const initial = starts.length;
  await page.reload();
  await expect.poll(() => starts.length).toBeGreaterThan(initial);
  const resume = starts[initial]!;
  expect(
    below.every((n) => n > resume.after && !resume.passed.includes(n)),
  ).toBe(true);
  await expect(
    feed.locator('[data-discover-ordinal="' + below[0] + '"]'),
  ).toHaveCount(1);
});
