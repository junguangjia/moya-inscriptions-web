import { expect, test } from "@playwright/test";

import type { Locator, Page } from "@playwright/test";

const runtimeIds = {
  calligraphy: "runtime-calligraphy",
  mismatch: "runtime-identity-mismatch",
  multiMedia: "runtime-inscription-multi-media",
  noMedia: "runtime-inscription-no-media",
} as const;

test.beforeEach(async ({ page }) => {
  await page.addInitScript(() =>
    localStorage.setItem("yoyi.desktop-feed-layout.v1", "double"),
  );
});

type PresentationPlatform = "pc" | "phone" | "tablet";

const expectedInitialPlatform = (projectName: string): PresentationPlatform => {
  if (projectName === "mobile-webkit") return "phone";
  if (projectName.startsWith("tablet")) return "tablet";
  return "pc";
};

const formalSurface = (page: Page) =>
  page.locator("[data-clean-product-preview]");

const productShell = (page: Page) =>
  formalSurface(page).locator("[data-product-shell]");

const primaryNavigation = (page: Page) =>
  formalSurface(page).getByRole("navigation", { name: "主要内容" });

const activeCatalogOpener = (shell: Locator, catalogId: string) =>
  shell
    .locator(
      '[data-primary-destination="home"] [data-home-feed-panel][aria-hidden="false"]',
    )
    .locator(`[data-catalog-id="${catalogId}"] [data-open-catalog]`);

const selectPrimaryDestination = async (
  page: Page,
  name: "首页" | "讨论" | "用户",
  destination: "home" | "discussion" | "user",
) => {
  // Browse-only hides the dock; an unguarded click would wait forever.
  const button = primaryNavigation(page).getByRole("button", {
    exact: true,
    name,
  });
  await expect(button).toBeVisible();
  await button.click();
  await expect(productShell(page)).toHaveAttribute(
    "data-active-destination",
    destination,
  );
};

/** Browse-only hides the whole dock; otherwise the dock is shown. */
const expectBrowseOnly = async (page: Page, browseOnly: boolean) => {
  const shell = productShell(page);
  await expect(shell).toHaveAttribute(
    "data-browse-only",
    browseOnly ? "true" : "false",
  );
  if (browseOnly) {
    await expect(
      shell.locator("[data-primary-navigation-layer]"),
    ).toHaveAttribute("hidden");
    await expect(primaryNavigation(page)).toHaveCount(0);
  } else {
    await expect(primaryNavigation(page)).toBeVisible();
  }
};

/** A browse-only Detail reads without comments, actions or a sign-in entry. */

const selectHomeFeed = async (
  page: Page,
  name: "发现" | "时间轴" | "碑刻" | "书帖",
  feed: "discover" | "timeline" | "inscriptions" | "calligraphy",
) => {
  // Reading may minimize navigation while Home is already selected. Re-clicking
  // its hidden label adds no navigation behavior and blocks the actual tab.
  if (
    (await productShell(page).getAttribute("data-active-destination")) !==
    "home"
  ) {
    await selectPrimaryDestination(page, "首页", "home");
  }
  const home = productShell(page).locator("[data-home-surface]");
  const tab = home.getByRole("tab", { exact: true, name });
  await expect(tab).toBeVisible();
  await tab.click();
  await expect(home).toHaveAttribute("data-active-home-feed", feed);
};

const openFormalRoot = async (page: Page, target = "/") => {
  const response = await page.goto(target);
  expect(response?.status()).toBe(200);
  const surface = formalSurface(page);
  const shell = productShell(page);
  await expect(surface).toBeVisible();
  await expect(shell).toBeVisible();
  await expect(surface.locator("[data-product-boot]")).toHaveCount(0);
  return { shell, surface };
};

const detailDialog = (page: Page) =>
  productShell(page).getByRole("dialog", { name: "资料详情" });

const viewerDialog = (page: Page) =>
  productShell(page).getByRole("dialog", { name: "图像查看" });

const isFormalPrimaryUrl = (url: URL) =>
  url.pathname === "/" &&
  url.searchParams.get("catalogId") === null &&
  url.searchParams.get("image") === null &&
  url.hash === "";

const isFormalDetailUrl = (url: URL, catalogId: string) =>
  url.pathname === "/" &&
  url.searchParams.get("catalogId") === catalogId &&
  url.searchParams.get("image") === null &&
  url.hash === "#detail";

const isFormalViewerUrl = (url: URL, catalogId: string, mediaId: string) =>
  url.pathname === "/" &&
  url.searchParams.get("catalogId") === catalogId &&
  url.searchParams.get("image") === mediaId &&
  url.hash === "#viewer";

test("Retired phone diagnostics links render the normal application", async ({
  page,
  request,
}) => {
  await openFormalRoot(page, "/?phoneDiagnostics=1");
  await expect(page.locator("[data-phone-diagnostics]")).toHaveCount(0);
  await expect(
    page.getByRole("button", { name: "开始记录", exact: true }),
  ).toHaveCount(0);
  const response = await request.post("/api/dev/phone-diagnostics", {
    data: {},
  });
  expect(response.status()).toBe(404);
});

test("Formal root serves only the request-rendered React Product Shell", async ({
  page,
  request,
}, testInfo) => {
  const getResponse = await request.get("/");
  expect(getResponse.status()).toBe(200);
  const initialHtml = await getResponse.text();
  expect(initialHtml).toContain("data-product-shell");
  expect(initialHtml).toContain("data-clean-product-preview");
  expect(initialHtml).not.toContain('data-formal-root="true"');
  expect(initialHtml).not.toContain("data-mobile-app");

  const headResponse = await request.head("/");
  expect(headResponse.status()).toBe(200);
  expect(await headResponse.body()).toHaveLength(0);

  const hydrationErrors: string[] = [];
  page.on("console", (message) => {
    if (message.type() === "error" && /hydration/iu.test(message.text())) {
      hydrationErrors.push(message.text());
    }
  });
  page.on("pageerror", (error) => {
    if (/hydration/iu.test(error.message)) hydrationErrors.push(error.message);
  });
  await page.addInitScript(() => {
    const runtime = window as Window & {
      __moyaOldFormalObserved?: boolean;
    };
    runtime.__moyaOldFormalObserved = false;
    const observeOldFormal = () => {
      if (
        document.documentElement?.hasAttribute("data-formal-root") === true ||
        document.querySelector("[data-mobile-app]") !== null
      ) {
        runtime.__moyaOldFormalObserved = true;
      }
    };
    observeOldFormal();
    new MutationObserver(observeOldFormal).observe(document, {
      attributes: true,
      childList: true,
      subtree: true,
    });
  });

  const { shell, surface } = await openFormalRoot(page);
  await expect(shell).toHaveAttribute(
    "data-platform",
    expectedInitialPlatform(testInfo.project.name),
  );

  await expectBrowseOnly(page, false);
  await expect(
    surface.getByRole("button", { exact: true, name: "打开搜索" }),
  ).toBeVisible();

  expect(
    await page.evaluate(
      () =>
        (window as Window & { __moyaOldFormalObserved?: boolean })
          .__moyaOldFormalObserved,
    ),
  ).toBe(false);
  expect(hydrationErrors).toEqual([]);
  await expect(page.locator('html[data-formal-root="true"]')).toHaveCount(0);
  await expect(page.locator("[data-mobile-app]")).toHaveCount(0);
  await expect(
    surface.locator(
      [
        "[data-qa-controls]",
        "[data-t02p-qa-harness]",
        "[data-development-primary-pager]",
        '[data-catalog-id^="qa-"]',
        '[data-media-id^="qa-"]',
      ].join(", "),
    ),
  ).toHaveCount(0);
  await expect(
    surface.locator(
      'input[type="search"], [role="search"], [data-calligraphy-filter]',
    ),
  ).toHaveCount(0);
});

test("Catalog filters keep separate selections across tabs and Detail", async ({
  page,
}) => {
  const { shell } = await openFormalRoot(page);
  const inscriptions = shell.locator('[data-home-feed-panel="inscriptions"]');
  const books = shell.locator('[data-home-feed-panel="calligraphy"]');
  const options = page.getByRole("dialog", { name: /^筛选/ });
  const icon = shell.locator("[data-home-feed-panel] [data-catalog-filter]");
  const choose = async (value: string) => {
    const choice = options.getByRole("button", { name: value, exact: true });
    await choice.click();
    await expect(choice).toHaveAttribute("aria-pressed", "true");
  };
  const apply = async () => {
    await options.getByRole("button", { name: "确定" }).click();
    await expect(options).toHaveCount(0);
  };
  const reset = async () => {
    await icon.click();
    await options.getByRole("button", { name: "重置" }).click();
    await apply();
    await expect(icon).toHaveAttribute("data-filter-count", "0");
  };
  await expect(icon).toHaveCount(0);
  await selectHomeFeed(page, "碑刻", "inscriptions");
  await expect(icon).toHaveAccessibleName("筛选碑刻");
  await expect(icon).toHaveText("筛选");
  await expect(shell.locator("header [data-catalog-filter]")).toHaveCount(0);
  await expect(inscriptions.locator("[data-catalog-filter]")).toHaveCount(1);
  await icon.click();
  await choose("唐");
  await expect(
    options.getByRole("button", { name: "地区", exact: true }),
  ).toBeVisible();
  await choose("书者");
  const nameLookup = options.getByRole("searchbox", { name: "查找书者" });
  await expect(nameLookup).toBeVisible();
  await nameLookup.fill("未匹配的书者");
  await expect(options.getByText("未找到匹配项")).toBeVisible();
  await options
    .getByRole("button", { name: "取消筛选" })
    .dispatchEvent("wheel", { deltaX: 100, deltaY: 0 });
  await expect(icon).toHaveAccessibleName("筛选碑刻");
  await expect(
    options.getByRole("button", { name: "移除朝代唐" }),
  ).toBeVisible();
  await apply();
  await expect(icon).toHaveAttribute("data-filter-count", "1");
  await icon.focus();
  await page.keyboard.press("Enter");
  await choose("书者");
  await nameLookup.fill("未匹配的书者");
  await options.getByRole("button", { name: "重置" }).click();
  await expect(nameLookup).toHaveValue("");
  await page.keyboard.press("Escape");
  await expect(options).toHaveCount(0);
  await expect(icon).toBeFocused();
  await expect(icon).toHaveAttribute("data-filter-count", "1");
  await expect(inscriptions.locator("[data-catalog-id]")).toHaveCount(1);
  await expect(inscriptions.getByText("运行时无图碑刻")).toBeVisible();
  await selectHomeFeed(page, "书帖", "calligraphy");
  await expect(icon).toHaveAccessibleName("筛选书帖");
  await expect(icon).toHaveAttribute("data-filter-count", "0");
  await icon.click();
  await choose("宋");
  await expect(
    options.getByRole("button", { name: "地区", exact: true }),
  ).toHaveCount(0);
  await choose("标题");
  await options.getByRole("searchbox", { name: "标题或别名" }).fill("  册页  ");
  await apply();
  await expect(icon).toHaveAttribute("data-filter-count", "2");
  await activeCatalogOpener(shell, runtimeIds.calligraphy).click();
  await expect(detailDialog(page)).toBeVisible();
  await detailDialog(page)
    .getByRole("button", { name: "返回", exact: true })
    .click();
  await expect(detailDialog(page)).toHaveCount(0);
  await expect(icon).toHaveAttribute("data-filter-count", "2");
  await icon.click();
  await options.getByRole("button", { name: "重置" }).click();
  await options
    .getByRole("button", { name: "取消筛选" })
    .click({ position: { x: 12, y: 15 } });
  await expect(options).toHaveCount(0);
  await expect(icon).toHaveAttribute("data-filter-count", "2");
  await icon.click();
  await choose("标题");
  await expect(
    options.getByRole("searchbox", { name: "标题或别名" }),
  ).toHaveValue("册页");
  await options
    .getByRole("searchbox", { name: "标题或别名" })
    .fill("无匹配标题");
  await apply();
  await expect(books.getByText("没有符合条件的内容")).toBeVisible();
  await reset();
  await expect(books.locator("[data-calligraphy-all]")).toBeVisible();
  await selectHomeFeed(page, "碑刻", "inscriptions");
  await expect(inscriptions.locator("[data-catalog-id]")).toHaveCount(1);
  await reset();
  await expect(inscriptions.locator("[data-catalog-id]")).toHaveCount(3);
});

test("Formal root composes truthful runtime list states", async ({ page }) => {
  // The shared anonymous fixture normally returns healthy empty lists. Keep
  // this failure-state journey explicit rather than relying on a missing route.
  let topicsUnavailable = true;
  await page.route("**/api/community/editorial/articles?*", async (route) => {
    if (
      topicsUnavailable &&
      new URL(route.request().url()).searchParams.get("presentation") ===
        "academic"
    ) {
      await route.fulfill({ status: 503 });
    } else {
      await route.continue();
    }
  });
  const { shell } = await openFormalRoot(page);
  const home = shell.locator("[data-home-surface]");
  const multiMediaCard = home.locator(
    `[data-home-feed-panel="discover"] [data-catalog-id="${runtimeIds.multiMedia}"]`,
  );
  await expect(multiMediaCard).toContainText("运行时多图碑刻");
  // unified-media-pipeline-v1: the card offers its candidates up to the
  // anchor, which stays its src, and the browser loads a real WebP from them.
  // A phone single-column post shows its whole gallery; the first image is
  // the card image.
  const cardImage = multiMediaCard.locator("img").first();
  await expect(cardImage).toHaveAttribute("srcset", /1200w$/u);
  const [src, srcset] = await Promise.all([
    cardImage.getAttribute("src"),
    cardImage.getAttribute("srcset"),
  ]);
  expect(src).toMatch(
    /\/media\/renditions\/inscription-front-card-1200x1600\.webp$/u,
  );
  expect(srcset?.split(", ").map((entry) => entry.split(" ")[1])).toEqual([
    "360w",
    "810w",
    "1200w",
  ]);
  expect(srcset).toContain(`${src} 1200w`);
  await expect
    .poll(() =>
      cardImage.evaluate(
        (image) =>
          (image as HTMLImageElement).complete &&
          (image as HTMLImageElement).naturalWidth > 0,
      ),
    )
    .toBe(true);

  // The timeline asks for its rows only once its feed has opened.
  await selectHomeFeed(page, "时间轴", "timeline");
  const timeline = home.locator('[data-home-feed-panel="timeline"]');
  await expect(timeline.locator("[data-timeline-feed]")).toBeVisible();
  await expect(
    timeline.locator(`[data-catalog-id="${runtimeIds.multiMedia}"]`).first(),
  ).toContainText("运行时多图碑刻");
  await expect(timeline).not.toContainText("时间轴暂时不可用");

  await selectPrimaryDestination(page, "讨论", "discussion");
  const discussion = shell.locator("[data-discussion-surface]");
  const topicsTab = discussion.getByRole("tab", { exact: true, name: "专题" });
  await expect(topicsTab).toBeVisible();
  await topicsTab.click();
  await expect(discussion).toHaveAttribute(
    "data-active-discussion-feed",
    "topics",
  );
  if ((await shell.getAttribute("data-desktop")) === "true")
    await expect(
      discussion.getByRole("heading", { name: "专题", exact: true, level: 1 }),
    ).toBeVisible();
  await expect(
    discussion.getByRole("tabpanel", { name: "专题" }),
  ).toContainText("专题暂时不可用");
  topicsUnavailable = false;
  const retry = discussion
    .getByRole("tabpanel", { name: "专题" })
    .getByRole("button", { name: "重试" });
  await expect(retry).toBeVisible();
  await retry.click();
  await expect(
    discussion.getByRole("tabpanel", { name: "专题" }),
  ).toContainText("暂无专题");

  await selectPrimaryDestination(page, "首页", "home");
  // The existing inscription sequence loads when its Home tab becomes active.
  await selectHomeFeed(page, "碑刻", "inscriptions");
  await expect(
    home.locator(
      `[data-home-feed-panel="inscriptions"] [data-catalog-id="${runtimeIds.noMedia}"]`,
    ),
  ).toContainText("运行时无图碑刻");

  await selectHomeFeed(page, "书帖", "calligraphy");
  const calligraphy = home.locator('[data-home-feed-panel="calligraphy"]');
  await expect(
    calligraphy.locator(
      `[data-calligraphy-all] [data-catalog-id="${runtimeIds.calligraphy}"]`,
    ),
  ).toContainText("运行时书帖");
  await expect(calligraphy.getByRole("tablist")).toHaveCount(0);
  await expect(
    calligraphy.locator("[data-calligraphy-category-panel]"),
  ).toHaveCount(0);
  await expect(calligraphy).not.toContainText("视觉 QA 合成");
});

test("Formal PC feeds keep their scroll across a shorter feed", async ({
  page,
}, testInfo) => {
  test.skip(
    testInfo.project.name !== "desktop-chromium",
    "The document scroller belongs to the PC presentation.",
  );
  // Short enough that Discover scrolls: the timeline panel, not yet activated
  // and so without height, clamps the document when the pager sizes it.
  await page.setViewportSize({ width: 1280, height: 420 });
  const { shell } = await openFormalRoot(page);
  const discover = shell.locator('[data-home-feed-panel="discover"]');
  await expect(discover.locator("[data-catalog-id]").first()).toBeVisible();
  const scrollY = () => page.evaluate(() => window.scrollY);
  const room = await page.evaluate(
    () => document.documentElement.scrollHeight - window.innerHeight,
  );
  expect(room).toBeGreaterThan(100);
  await page.evaluate((top) => window.scrollTo(0, top), room);
  await expect.poll(scrollY).toBe(room);
  await selectHomeFeed(page, "时间轴", "timeline");
  // The case guards the save only while the switch really clamps the page.
  await expect.poll(scrollY).toBeLessThan(room);
  await selectHomeFeed(page, "发现", "discover");
  await expect.poll(scrollY).toBe(room);
});

test("Formal timeline keeps the policy notice readable and closable", async ({
  page,
}) => {
  // The notice ends itself on 2026-12-05, so this case stays inside its window.
  // It shifts Date.now and leaves time running: a frozen clock never lets the
  // pager's motion settle, so the click would wait for ever on WebKit.
  await page.addInitScript(() => {
    const realNow = Date.now.bind(Date);
    const offset = Date.parse("2026-11-10T00:00:00+08:00") - realNow();
    Date.now = () => realNow() + offset;
  });
  const { shell } = await openFormalRoot(page);
  await selectHomeFeed(page, "时间轴", "timeline");
  const timeline = shell.locator('[data-home-feed-panel="timeline"]');
  const notice = timeline.locator("[data-policy-update-notice]");
  await expect(notice).toBeVisible();
  // A PC's fixed chrome must not cover it; the click checks the real hit target.
  await notice.getByRole("button", { name: "关闭提示" }).click();
  await expect(notice).toHaveCount(0);
  await expect(timeline.locator("[data-timeline-feed]")).toBeVisible();
});

test("Formal timeline says it is unavailable when its rows cannot load", async ({
  page,
}) => {
  await page.route(/\/api\/community\/timeline(?:\/|$)/u, (route) =>
    route.fulfill({ status: 503 }),
  );
  const { shell } = await openFormalRoot(page);
  await selectHomeFeed(page, "时间轴", "timeline");
  const timeline = shell.locator('[data-home-feed-panel="timeline"]');
  await expect(timeline).toContainText("时间轴暂时不可用");
  await expect(timeline).toContainText("请稍后再试。");
  // The page may have brought the first rows, or gone out without them when
  // they were late (timeline-fast-load-v1); nothing of the rest is shown.
  await expect(timeline).not.toContainText("运行时多图碑刻");
  await selectHomeFeed(page, "发现", "discover");
  await expect(
    shell.locator(
      `[data-home-feed-panel="discover"] [data-catalog-id="${runtimeIds.multiMedia}"]`,
    ),
  ).toContainText("运行时多图碑刻");
});

test("Formal links shared before the timeline replaced 附近 open the timeline", async ({
  page,
}) => {
  const { shell } = await openFormalRoot(page, "/?feed=nearby");
  await expect(shell.locator("[data-home-surface]")).toHaveAttribute(
    "data-active-home-feed",
    "timeline",
  );
});

test("Formal Home, Inscriptions, and Calligraphy reuse one Detail and Viewer journey", async ({
  page,
}) => {
  const { shell } = await openFormalRoot(page);
  const detail = detailDialog(page);
  const back = detail.getByRole("button", { exact: true, name: "返回" });

  await expectBrowseOnly(page, false);

  const openAndReturn = async (catalogId: string, title: string) => {
    const opener = activeCatalogOpener(shell, catalogId);
    await expect(opener).toBeVisible();
    await Promise.all([
      page.waitForURL((url) => isFormalDetailUrl(url, catalogId), {
        timeout: 10_000,
      }),
      opener.click(),
    ]);
    await expect(detail).toBeVisible();
    await expect(detail).toHaveAttribute("data-detail-source", "runtime");
    await expect(detail.locator("[data-detail-title]")).toHaveText(title);

    await expect(back).toBeVisible();
    await Promise.all([
      page.waitForURL(isFormalPrimaryUrl, { timeout: 10_000 }),
      back.click(),
    ]);
    await expect(detail).toHaveCount(0);
    await expect(opener).toBeFocused();
  };

  await openAndReturn(runtimeIds.noMedia, "运行时无图碑刻");

  await selectHomeFeed(page, "碑刻", "inscriptions");
  const inscriptionsOpener = activeCatalogOpener(shell, runtimeIds.multiMedia);
  await expect(inscriptionsOpener).toBeVisible();
  await Promise.all([
    page.waitForURL((url) => isFormalDetailUrl(url, runtimeIds.multiMedia), {
      timeout: 10_000,
    }),
    inscriptionsOpener.click(),
  ]);
  await expect(detail).toBeVisible();
  await expect(detail.locator("[data-detail-title]")).toHaveText(
    "运行时多图碑刻",
  );

  const mainImage = detail.locator(
    "[data-detail-main-image], [data-feed-slide][aria-hidden=false] img",
  );
  await expect(mainImage).toBeVisible();
  await Promise.all([
    page.waitForURL(
      (url) =>
        isFormalViewerUrl(
          url,
          runtimeIds.multiMedia,
          "runtime-inscription-front",
        ),
      { timeout: 10_000 },
    ),
    mainImage.click(),
  ]);
  const viewer = viewerDialog(page);
  await expect(viewer).toBeVisible();
  await Promise.all([
    page.waitForURL((url) => isFormalDetailUrl(url, runtimeIds.multiMedia), {
      timeout: 10_000,
    }),
    page.keyboard.press("Escape"),
  ]);
  await expect(viewer).toBeHidden();
  await expect(detail).toBeVisible();
  await expect(back).toBeVisible();
  await Promise.all([
    page.waitForURL(isFormalPrimaryUrl, { timeout: 10_000 }),
    back.click(),
  ]);
  await expect(detail).toHaveCount(0);
  await expect(inscriptionsOpener).toBeFocused();

  await selectHomeFeed(page, "书帖", "calligraphy");
  await openAndReturn(runtimeIds.calligraphy, "运行时书帖");
});

test("Formal query Detail and Viewer preserve Back, Forward, and reload", async ({
  page,
}) => {
  await openFormalRoot(page, `/?catalogId=${runtimeIds.multiMedia}`);
  const detail = detailDialog(page);
  const viewer = viewerDialog(page);
  await expect(detail).toBeVisible();
  await expect(detail.locator("[data-detail-title]")).toHaveText(
    "运行时多图碑刻",
  );
  // Rendition peers stay mounted for Viewer paging, but a closed Viewer must
  // not compete with the carousel by downloading their display anchors.
  await expect(
    productShell(page)
      .getByRole("dialog", { name: "图像查看", includeHidden: true })
      .locator('img[alt="运行时多图碑刻局部"]'),
  ).not.toHaveAttribute("src");

  const queryMainImage = detail.locator(
    "[data-detail-main-image], [data-feed-slide][aria-hidden=false] img",
  );
  await expect(queryMainImage).toBeVisible();
  await queryMainImage.click();
  await expect(viewer).toBeVisible();
  await expect(page).toHaveURL(/image=runtime-inscription-front/u);

  await page.goBack();
  await expect(viewer).toBeHidden();
  await expect(detail).toBeVisible();
  await expect(page).not.toHaveURL(/[?&]image=/u);

  await page.goForward();
  await expect(viewer).toBeVisible();
  await page.reload();
  await expect(viewer).toBeVisible();
  await expect(detail).toBeVisible();

  await openFormalRoot(
    page,
    `/?catalogId=${runtimeIds.multiMedia}&image=runtime-inscription-detail`,
  );
  await expect(viewerDialog(page)).toBeVisible();
  const viewerImage = viewerDialog(page).locator("[data-detail-viewer-image]");
  await expect(viewerImage).toHaveAttribute("alt", "运行时多图碑刻局部");
  // unified-media-pipeline-v1 (CW14): the Viewer opens on the fixture
  // candidate covering its fitted width, names its width, and the browser
  // shows exactly that WebP.
  await expect(viewerImage).toHaveAttribute(
    "data-detail-viewer-rendition-width",
    /^(?:480|1080|1600|3200)$/u,
  );
  await expect
    .poll(() =>
      viewerImage.evaluate((node) => {
        const image = node as HTMLImageElement;
        const width = Number(
          image.getAttribute("data-detail-viewer-rendition-width"),
        );
        return (
          image.complete &&
          image.naturalWidth === width &&
          new RegExp(
            `/media/renditions/inscription-detail-${width}x\\d+\\.webp$`,
            "u",
          ).test(image.currentSrc)
        );
      }),
    )
    .toBe(true);
});

test("Catalog redirect remains 307 and Formal Detail failures stay truthful", async ({
  page,
  request,
}) => {
  const redirect = await request.get(`/catalog/${runtimeIds.multiMedia}`, {
    maxRedirects: 0,
  });
  expect(redirect.status()).toBe(307);
  const location = redirect.headers().location;
  expect(location).toBeDefined();
  // Relative, so the browser keeps the public host it used (never the proxy's).
  expect(location!.startsWith("/")).toBe(true);
  expect(location!.startsWith("//")).toBe(false);
  const destination = new URL(location!, redirect.url());
  expect(destination.pathname).toBe("/");
  expect(destination.searchParams.get("catalogId")).toBe(runtimeIds.multiMedia);
  expect(destination.hash).toBe(`#detail-${runtimeIds.multiMedia}`);

  await openFormalRoot(page, `/catalog/${runtimeIds.multiMedia}`);
  await expect(detailDialog(page).locator("[data-detail-title]")).toHaveText(
    "运行时多图碑刻",
  );

  await openFormalRoot(page, `/?catalogId=${runtimeIds.noMedia}`);
  await expect(
    detailDialog(page).locator('[data-detail-media-state="missing"]'),
  ).toBeVisible();
  await expect(detailDialog(page)).toContainText("暂无公开图像");

  await page.route(`**/api/catalog/${runtimeIds.multiMedia}`, async (route) =>
    route.fulfill({ status: 503 }),
  );
  await openFormalRoot(page, `/?catalogId=${runtimeIds.multiMedia}`);
  await expect(detailDialog(page)).toContainText("暂时无法加载资料");
  await page.unroute(`**/api/catalog/${runtimeIds.multiMedia}`);

  await openFormalRoot(page, `/?catalogId=${runtimeIds.mismatch}`);
  await expect(detailDialog(page)).toContainText("暂时无法显示此页面");
  await expect(detailDialog(page)).not.toContainText("错误替代资源");
});

test("anonymous visitors keep product navigation and a real sign-in entry", async ({
  page,
}) => {
  await openFormalRoot(page);
  await expectBrowseOnly(page, false);
  await selectPrimaryDestination(page, "用户", "user");
  const login = page
    .locator('[data-author-profile="guest"]')
    .getByRole("link", { name: "登录", exact: true });
  await expect(login).toBeVisible();
  await login.click();
  await expect(page.locator('[data-auth-mode="sign-in"]')).toBeVisible();
  await expect(page).toHaveURL((url) => url.pathname === "/login");
});
