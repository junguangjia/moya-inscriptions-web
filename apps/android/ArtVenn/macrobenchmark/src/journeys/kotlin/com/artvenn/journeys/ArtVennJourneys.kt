package com.artvenn.journeys

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

// The A1 journeys shared by the macrobenchmarks (measurement) and the Baseline Profile producer
// (profile generation): the same UiAutomator steps over the benchmark build of the product, which
// reads the Development runtime over `adb reverse` (apps/android/PERFORMANCE.md). Selectors are
// the app's test tags, exposed as resource ids (`testTagsAsResourceId` at the shell root). The
// design-system bars carry no tags, so their entries are found by their zh-Hans copy inside the
// labelled bar (app/src/main/res/values/strings.xml).

const val APP_PACKAGE: String = "com.artvenn.app"

/** The app's test tags (the `*_TAG` constants of the app module). */
object Tags {
    const val HOME_PAGER: String = "home-pager"
    const val DISCOVER_POSTS: String = "discover-posts"
    const val DISCOVER_CARDS: String = "discover-cards"
    const val INSCRIPTIONS_GRID: String = "inscriptions-grid"
    const val CALLIGRAPHY_ALL_GRID: String = "calligraphy-all-grid"
    const val DETAIL_LAYER: String = "detail-layer"
    const val VIEWER_PAGER: String = "viewer-pager"
    const val POST_GALLERY: String = "post-gallery"
    const val SETTINGS_DISPLAY: String = "settings-display"
    const val FEED_LAYOUT_SINGLE: String = "feed-layout-single"
    const val FEED_LAYOUT_DOUBLE: String = "feed-layout-double"
    const val POST_AUTHOR: String = "post-author"
    const val PROFILE_GRID: String = "profile-grid"
}

/** The zh-Hans copy of the untagged bar entries (strings.xml names in comments). */
private object Copy {
    const val HOME_TABS: String = "首页内容范围" // home_tabs_label
    const val NAVIGATION: String = "主要内容" // primary_navigation_label
    const val DISCOVER: String = "发现" // home_tab_discover
    const val INSCRIPTIONS: String = "碑刻" // home_tab_inscriptions
    const val CALLIGRAPHY: String = "书帖" // home_tab_calligraphy
    const val USER: String = "用户" // destination_user
    const val SETTINGS: String = "设置" // settings_open
}

/** The 首页布局 setting the 发现 journeys need, chosen in Settings like a reader would. */
enum class FeedLayoutChoice(val choiceTag: String, val feedTag: String) {
    /** 书法模式: one column of posts. */
    CALLIGRAPHY_MODE(Tags.FEED_LAYOUT_SINGLE, Tags.DISCOVER_POSTS),

    /** 正常模式: the two-column card grid. */
    NORMAL_MODE(Tags.FEED_LAYOUT_DOUBLE, Tags.DISCOVER_CARDS),
}

/** The Home feeds a journey can select. */
enum class HomeFeedTab(internal val label: String) {
    DISCOVER(Copy.DISCOVER),
    INSCRIPTIONS(Copy.INSCRIPTIONS),
    CALLIGRAPHY(Copy.CALLIGRAPHY),
}

private const val SCREEN_TIMEOUT_MS = 10_000L
private const val CONTENT_TIMEOUT_MS = 30_000L
private const val SHORT_TIMEOUT_MS = 1_500L
private const val GALLERY_SEARCH_SCROLLS = 12

/** Either layout of the 发现 feed. */
private val DiscoverFeed: BySelector = By.res(Pattern.compile("discover-(posts|cards)"))

private fun MacrobenchmarkScope.waitFor(selector: BySelector, what: String, timeoutMs: Long = SCREEN_TIMEOUT_MS): UiObject2 =
    checkNotNull(device.wait(Until.findObject(selector), timeoutMs)) { "$what did not appear" }

/** A content selector with loaded items: a clickable card, post image or button inside it. */
private fun loaded(tag: String): BySelector = By.res(tag).hasDescendant(By.clickable(true))

private fun MacrobenchmarkScope.entry(container: String, label: String): UiObject2 {
    val bar = waitFor(By.desc(container), "The bar $container")
    return checkNotNull(bar.findObject(By.text(label)) ?: bar.findObject(By.desc(label))) { "$label is not in $container" }
}

/** Starts (or brings back) the app and waits for 首页 with no layer above. */
fun MacrobenchmarkScope.launchToHome() {
    pressHome()
    startActivityAndWait()
    returnToHome()
}

/** Waits until the 发现 feed (either layout) shows loaded content. */
fun MacrobenchmarkScope.waitForDiscoverContent() {
    waitFor(DiscoverFeed.hasDescendant(By.clickable(true)), "Loaded 发现 content (is the Development runtime reachable?)", CONTENT_TIMEOUT_MS)
}

/** Waits for the first frame of 发现 after a launch: the restored cards (or the loading state). */
fun MacrobenchmarkScope.waitForDiscoverFrame() {
    waitFor(DiscoverFeed, "The 发现 feed")
}

/** Selects a Home feed by its tab and waits for its loaded content when it is a list. */
fun MacrobenchmarkScope.selectHomeFeed(tab: HomeFeedTab) {
    entry(Copy.HOME_TABS, tab.label).click()
    when (tab) {
        HomeFeedTab.DISCOVER -> waitForDiscoverContent()
        HomeFeedTab.INSCRIPTIONS -> waitFor(loaded(Tags.INSCRIPTIONS_GRID), "Loaded 碑刻", CONTENT_TIMEOUT_MS)
        HomeFeedTab.CALLIGRAPHY -> waitFor(loaded(Tags.CALLIGRAPHY_ALL_GRID), "Loaded 书帖 全部", CONTENT_TIMEOUT_MS)
    }
}

/**
 * Presses Back until 首页 shows with no layer above (at most [limit] times). A layer hides 首页 from
 * accessibility, so the pager is visible only once every layer is closed; Back is never pressed on
 * a visible 首页, where it would leave the app.
 */
fun MacrobenchmarkScope.returnToHome(limit: Int = 4) {
    repeat(limit) {
        if (device.wait(Until.hasObject(By.res(Tags.HOME_PAGER)), SHORT_TIMEOUT_MS)) return
        device.pressBack()
    }
    waitFor(By.res(Tags.HOME_PAGER), "首页")
}

/**
 * Makes [choice] the 首页布局 through Settings (用户 → 设置 → 外观 → the choice) when 发现 shows the
 * other layout, then returns to 发现. The setting persists on the device, so later runs skip it.
 */
fun MacrobenchmarkScope.ensureFeedLayout(choice: FeedLayoutChoice) {
    selectHomeFeed(HomeFeedTab.DISCOVER)
    if (device.hasObject(By.res(choice.feedTag))) return
    entry(Copy.NAVIGATION, Copy.USER).click()
    waitFor(By.desc(Copy.SETTINGS), "The 设置 action").click()
    waitFor(By.res(Tags.SETTINGS_DISPLAY), "The 外观 row").click()
    waitFor(By.res(choice.choiceTag), "The 首页布局 choice").click()
    returnToHome()
    selectHomeFeed(HomeFeedTab.DISCOVER)
    waitFor(By.res(choice.feedTag), "发现 in the chosen layout")
}

/** Flings a feed down twice and back up once, as a reader skims it (P2). */
fun MacrobenchmarkScope.skimFeed(tag: String) {
    val list = waitFor(By.res(tag), "The list $tag")
    // Keep the gestures clear of the header, the bottom bar and the system gesture areas.
    list.setGestureMargins(device.displayWidth / 10, device.displayHeight / 5, device.displayWidth / 10, device.displayHeight / 4)
    list.fling(Direction.DOWN)
    list.fling(Direction.DOWN)
    list.fling(Direction.UP)
}

/** Taps the first card of the 碑刻 list and waits for the Detail layer (P3). */
fun MacrobenchmarkScope.openFirstInscription() {
    val grid = waitFor(loaded(Tags.INSCRIPTIONS_GRID), "Loaded 碑刻", CONTENT_TIMEOUT_MS)
    checkNotNull(grid.findObject(By.clickable(true))) { "No 碑刻 card to open" }.click()
    waitFor(By.res(Tags.DETAIL_LAYER), "The Detail layer")
}

/** Closes the Detail layer and waits for the 碑刻 list again. */
fun MacrobenchmarkScope.closeDetail() {
    device.pressBack()
    waitFor(loaded(Tags.INSCRIPTIONS_GRID), "Loaded 碑刻")
}

/**
 * In 书法模式, scrolls 发现 to the first post with a paged gallery (two or more images) and opens
 * the feed Viewer on it. Returns false when the loaded feed has no such post.
 */
fun MacrobenchmarkScope.openGalleryViewer(): Boolean {
    val posts = waitFor(By.res(Tags.DISCOVER_POSTS), "The 书法模式 posts")
    posts.setGestureMargins(device.displayWidth / 10, device.displayHeight / 5, device.displayWidth / 10, device.displayHeight / 4)
    repeat(GALLERY_SEARCH_SCROLLS) {
        val gallery = device.findObject(By.res(Tags.POST_GALLERY))
        if (gallery != null) {
            gallery.click()
            waitFor(By.res(Tags.VIEWER_PAGER), "The Viewer")
            return true
        }
        posts.scroll(Direction.DOWN, 0.6f)
    }
    return false
}

/**
 * In 书法模式, scrolls 发现 to the first work post's author header and opens that author's profile
 * (A2a N01, N02), then waits for its 作品 grid with loaded cards. Returns false when the loaded feed
 * has no work post within reach.
 */
fun MacrobenchmarkScope.openAuthorProfile(): Boolean {
    val posts = waitFor(By.res(Tags.DISCOVER_POSTS), "The 书法模式 posts")
    posts.setGestureMargins(device.displayWidth / 10, device.displayHeight / 5, device.displayWidth / 10, device.displayHeight / 4)
    repeat(GALLERY_SEARCH_SCROLLS) {
        val author = device.findObject(By.res(Tags.POST_AUTHOR))
        if (author != null) {
            author.click()
            waitFor(loaded(Tags.PROFILE_GRID), "The profile's loaded 作品 grid (does the author have public works?)", CONTENT_TIMEOUT_MS)
            return true
        }
        posts.scroll(Direction.DOWN, 0.6f)
    }
    return false
}

/** Pages the open Viewer to the next image and back, twice (P2). */
fun MacrobenchmarkScope.pageViewer() {
    val pager = waitFor(By.res(Tags.VIEWER_PAGER), "The Viewer")
    pager.setGestureMargin(device.displayWidth / 5)
    // The feed Viewer pages right to left: the next image is on the left.
    repeat(2) {
        pager.scroll(Direction.LEFT, 1f)
        pager.scroll(Direction.RIGHT, 1f)
    }
}
