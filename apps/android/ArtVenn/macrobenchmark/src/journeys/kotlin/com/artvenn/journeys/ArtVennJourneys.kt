package com.artvenn.journeys

import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import kotlin.math.roundToInt

// The reading journeys shared by the macrobenchmarks (measurement) and the Baseline Profile
// producer (profile generation): the same UiAutomator steps over the benchmark build of the
// product, which reads the Development runtime over `adb reverse` (apps/android/PERFORMANCE.md).
// Selectors are the app's test tags, exposed as resource ids (`testTagsAsResourceId` at the shell
// root). The design-system bars carry no tags, so their entries are found by their zh-Hans copy
// inside the labelled bar (app/src/main/res/values/strings.xml).

const val APP_PACKAGE: String = "com.artvenn.app"

/** The app's test tags (the `*_TAG` constants of the app module). */
object Tags {
    const val HOME_PAGER: String = "home-pager"
    const val DISCOVER_POSTS: String = "discover-posts"
    const val DISCOVER_CARDS: String = "discover-cards"
    const val INSCRIPTIONS_GRID: String = "inscriptions-grid"
    const val CALLIGRAPHY_ALL_GRID: String = "calligraphy-all-grid"
    const val TIMELINE_FEED: String = "timeline-feed"
    const val TIMELINE_ENTRY: String = "timeline-entry"
    const val TIMELINE_DECK: String = "timeline-deck"
    const val DETAIL_LAYER: String = "detail-layer"
    const val VIEWER_PAGER: String = "viewer-pager"
    const val POST_FIRST_PAGEABLE_IMAGE: String = "post-first-pageable-image"
    const val SETTINGS_DISPLAY: String = "settings-display"
    const val FEED_LAYOUT_SINGLE: String = "feed-layout-single"
    const val FEED_LAYOUT_DOUBLE: String = "feed-layout-double"
    const val POST_AUTHOR: String = "post-author"
    const val PROFILE_GRID: String = "profile-grid"
    const val USER_PAGE: String = "user-page"
    const val USER_BACKGROUND_PENCIL: String = "user-background-pencil"
}

/** The zh-Hans copy of the untagged bar entries (strings.xml names in comments). */
private object Copy {
    const val HOME_TABS: String = "首页内容范围" // home_tabs_label
    const val NAVIGATION: String = "主要内容" // primary_navigation_label
    const val DISCOVER: String = "发现" // home_tab_discover
    const val INSCRIPTIONS: String = "碑刻" // home_tab_inscriptions
    const val CALLIGRAPHY: String = "书帖" // home_tab_calligraphy
    const val TIMELINE: String = "时间轴" // home_tab_timeline
    const val TIMELINE_POSTS: String = "篇帖子" // a5_timeline_post_count
    const val TIMELINE_CLOSE: String = "关闭" // web_timeline_close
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
    TIMELINE(Copy.TIMELINE),
}

private const val SCREEN_TIMEOUT_MS = 10_000L
private const val CONTENT_TIMEOUT_MS = 30_000L
private const val SHORT_TIMEOUT_MS = 1_500L
private const val DISCOVER_SEARCH_SCROLLS = 12
private const val TIMELINE_SEARCH_SCROLLS = 12
private const val PAGE_SWIPE_DURATION_MS = 480L
private const val PAGE_SWIPE_LEFT = 0.21f
private const val PAGE_SWIPE_RIGHT = 0.79f

/**
 * A2b B23: with a session in the composition, a single tap on a 书法模式 stage image opens the
 * Viewer only after the 300 ms double-tap window (a second tap within it would like the post), and
 * taps are ignored for 500 ms after the Viewer closes. A journey taps a stage once, after the feed
 * has settled, and allows for the window on top of the screen wait.
 */
private const val STAGE_TAP_WINDOW_MS = 300L
private const val STAGE_TAP_SUPPRESSION_MS = 500L

/** The benchmark build's seeding hook (app/src/benchmarkRelease) and its success result. */
private const val SEED_RECEIVER = "$APP_PACKAGE/.benchmark.SignedInSeedReceiver"
private const val ACTIVATION_ACTIVITY = "$APP_PACKAGE/.benchmark.BenchmarkActivationActivity"
private const val PROFILE_INSTALL_RECEIVER = "$APP_PACKAGE/androidx.profileinstaller.ProfileInstallReceiver"
private const val RECEIVER_NOT_DELIVERED = 0
private const val SEED_SUCCESS = 1
private const val SEED_FAILURE = 2
private val BroadcastResultCode = Regex("""(?m)^Broadcast completed: result=(-?\d+)(?:[ ,]|$)""")

/** The seeding hook's guest check (SignedInSeedReceiver.ACTION_CHECK_GUEST) and its results. */
private const val CHECK_GUEST_ACTION = "com.artvenn.app.benchmark.CHECK_GUEST"
private const val CHECK_GUEST_GUEST = 3
private const val CHECK_GUEST_SIGNED_IN = 4
private const val SHADER_CACHE_DROPPED = 14

/** Either layout of the 发现 feed. */
private val DiscoverFeed: BySelector = By.res(Pattern.compile("discover-(posts|cards)"))
private const val MULTIPLE_IMAGES = "(?:[2-9]|[1-9][0-9]+)"
private val FirstTimelineCardPosition: BySelector = By.text(Pattern.compile("^1 / $MULTIPLE_IMAGES$"))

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
        HomeFeedTab.TIMELINE -> waitFor(loaded(Tags.TIMELINE_FEED), "Loaded 时间轴", CONTENT_TIMEOUT_MS)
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
 * Checks the initial viewport and each viewport left by scrolling. A false scroll result can
 * still reveal the last item, so the final viewport gets one check before stopping.
 */
private inline fun MacrobenchmarkScope.findDiscoverPostElement(
    selector: BySelector,
    beforeSearch: () -> Unit = {},
): UiObject2? {
    var canScroll = true
    for (scrolls in 0..DISCOVER_SEARCH_SCROLLS) {
        beforeSearch()
        val posts = waitFor(By.res(Tags.DISCOVER_POSTS), "The 书法模式 posts")
        posts.findObject(selector)?.let { return it }
        if (!canScroll || scrolls == DISCOVER_SEARCH_SCROLLS) return null
        posts.setGestureMargins(device.displayWidth / 10, device.displayHeight / 5, device.displayWidth / 10, device.displayHeight / 4)
        canScroll = posts.scroll(Direction.DOWN, 0.6f)
    }
    return null
}

/** Opens the feed Viewer on the first paged gallery in 书法模式 within the search range. */
fun MacrobenchmarkScope.openGalleryViewer(): Boolean {
    // A tap that stops a fling never reaches the stage.
    val image = findDiscoverPostElement(By.res(Tags.POST_FIRST_PAGEABLE_IMAGE).clickable(true)) { device.waitForIdle() }
        ?: return false
    // One tap only (B23): a second one within the window would be the double-tap like. A
    // Viewer closed just before (a previous journey) leaves taps ignored for a moment.
    Thread.sleep(STAGE_TAP_SUPPRESSION_MS)
    image.click()
    waitFor(By.res(Tags.VIEWER_PAGER), "The Viewer", SCREEN_TIMEOUT_MS + STAGE_TAP_WINDOW_MS)
    return true
}

/** Opens an author header in 书法模式 and waits for its loaded 作品 grid. */
fun MacrobenchmarkScope.openAuthorProfile(): Boolean {
    val author = findDiscoverPostElement(By.res(Tags.POST_AUTHOR)) ?: return false
    author.click()
    waitFor(loaded(Tags.PROFILE_GRID), "The profile's loaded 作品 grid (does the author have public works?)", CONTENT_TIMEOUT_MS)
    return true
}

/**
 * Benchmark build only (A2b P1): stores a synthetic signed-in account through the app's seeding hook,
 * which the Backend refuses after the first frame. Run it in a setup block: it starts the app's
 * process, which the cold start measurement then kills.
 */
fun MacrobenchmarkScope.seedSignedInAccount() {
    val result = seedReceiverResult("Signed-in seed", action = null)
    check(result == SEED_SUCCESS) { "Signed-in seed: unexpected broadcast result $result" }
}

/**
 * Benchmark build only (A2b P1): fails unless the reader is a guest (no current account), so the guest
 * cold start never measures a signed-in start. Asks the app's seeding hook, which reads the public part
 * of the credential store and stores nothing. Run it in a setup block before the app is launched.
 */
fun MacrobenchmarkScope.requireGuestReader() {
    val result = seedReceiverResult("Guest check", CHECK_GUEST_ACTION)
    check(result != CHECK_GUEST_SIGNED_IN) {
        "An account is signed in on the benchmark build: sign out in 设置 before the guest cold start (apps/android/PERFORMANCE.md)"
    }
    check(result == CHECK_GUEST_GUEST) { "Guest check: unexpected broadcast result $result" }
}

private fun MacrobenchmarkScope.seedReceiverResult(operation: String, action: String?): Int {
    val command = buildString {
        append("am broadcast --include-stopped-packages -n $SEED_RECEIVER")
        if (action != null) append(" -a $action")
    }
    val firstResult = orderedBroadcastResult(command, operation)
    if (firstResult != RECEIVER_NOT_DELIVERED) return firstResult

    // Some devices suppress broadcasts to a stopped package even when explicitly included.
    // Activate without opening MainActivity, which could otherwise revalidate a stored account.
    activateBenchmarkPackage(operation)
    return orderedBroadcastResult(command, operation)
}

private fun MacrobenchmarkScope.activateBenchmarkPackage(operation: String) {
    val (output, _) = benchmarkShellResult("am start -W -n $ACTIVATION_ACTIVITY", "$operation activation")
    check(output.lineSequence().any { it.trim() == "Status: ok" }) {
        "$operation: benchmark package activation did not complete"
    }
}

/** Clear the same shader cache when AndroidX cannot parse a result with OEM broadcast extras. */
fun MacrobenchmarkScope.dropBenchmarkShaderCache() {
    val operation = "Cold start shader cache"
    activateBenchmarkPackage(operation)
    val command = "am broadcast -a androidx.profileinstaller.action.BENCHMARK_OPERATION " +
        "--es EXTRA_BENCHMARK_OPERATION DROP_SHADER_CACHE -n $PROFILE_INSTALL_RECEIVER"
    val result = orderedBroadcastResult(command, operation)
    check(result == SHADER_CACHE_DROPPED) { "$operation: unexpected broadcast result $result" }
}

private fun MacrobenchmarkScope.orderedBroadcastResult(command: String, operation: String): Int {
    val (output, errors) = benchmarkShellResult(command, operation)
    val code = BroadcastResultCode.find(output)?.groupValues?.get(1)?.toIntOrNull()
    checkNotNull(code) {
        if (errors.isBlank()) "$operation: no ordered broadcast completion"
        else "$operation: broadcast command reported a shell error"
    }
    check(code != SEED_FAILURE) { "$operation: benchmark receiver could not access its test account state (result $code)" }
    return code
}

private fun MacrobenchmarkScope.benchmarkShellResult(command: String, operation: String): Pair<String, String> {
    val (output, errors) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val flags = Configurator.getInstance().uiAutomationFlags
        val automation = InstrumentationRegistry.getInstrumentation().getUiAutomation(flags)
        val (stdout, stdin, stderr) = automation.executeShellCommandRwe(command)
        ParcelFileDescriptor.AutoCloseInputStream(stdout).bufferedReader().use { reader ->
            ParcelFileDescriptor.AutoCloseInputStream(stderr).bufferedReader().use { errorReader ->
                stdin.close()
                reader.readText() to errorReader.readText()
            }
        }
    } else {
        device.executeShellCommand(command) to ""
    }
    val permissionDenied = sequenceOf(output, errors).any {
        it.contains("Permission Denial", ignoreCase = true) || it.contains("Permission denied", ignoreCase = true)
    }
    check(!permissionDenied) { "$operation: shell permission denied during benchmark setup" }
    return output to errors
}

/**
 * Opens the 用户 destination of the account signed in on the device (A2b B19) and waits for its own
 * 作品 grid with loaded cards. Fails when no account is signed in (the own page shows the 编辑主页背景
 * pencil; the guest page does not) or when the account has no works.
 */
fun MacrobenchmarkScope.openOwnUserPage() {
    entry(Copy.NAVIGATION, Copy.USER).click()
    waitFor(By.res(Tags.USER_PAGE), "The 用户 page")
    waitFor(By.res(Tags.USER_BACKGROUND_PENCIL), "The own 用户 page (sign in on the benchmark build first)", CONTENT_TIMEOUT_MS)
    waitFor(By.res(Tags.USER_PAGE).hasDescendant(loaded(Tags.PROFILE_GRID)), "The own loaded 作品 grid (does the account have works?)", CONTENT_TIMEOUT_MS)
}

/** Pages the open Viewer to the next image and back, twice (P2). */
fun MacrobenchmarkScope.pageViewer() {
    val pager = waitFor(By.res(Tags.VIEWER_PAGER), "The Viewer")
    val y = pager.visibleBounds.centerY()
    // The feed Viewer pages right to left: the next image is on the left.
    repeat(2) {
        swipePage(pager, y, toRight = true, surface = "Viewer")
        waitFor(viewerPosition(2), "The second Viewer page")
        swipePage(pager, y, toRight = false, surface = "Viewer")
        waitFor(viewerPosition(1), "The first Viewer page after swiping back")
    }
}

private fun viewerPosition(page: Int): BySelector = By.text(Pattern.compile("^$page / $MULTIPLE_IMAGES$"))
    .descStartsWith("第 $page 张图像：") // viewer_position

/** A timed physical swipe using the endpoints verified on the acceptance phone. */
private fun MacrobenchmarkScope.swipePage(pager: UiObject2, y: Int, toRight: Boolean, surface: String) {
    val width = device.displayWidth
    val left = (width * PAGE_SWIPE_LEFT).roundToInt()
    val right = (width * PAGE_SWIPE_RIGHT).roundToInt()
    val bounds = pager.visibleBounds
    check(bounds.contains(left, y) && bounds.contains(right, y)) { "$surface swipe endpoints are outside the pager" }
    val start = if (toRight) left else right
    val end = if (toRight) right else left
    val (output, errors) = benchmarkShellResult("input swipe $start $y $end $y $PAGE_SWIPE_DURATION_MS", surface)
    check(output.isBlank() && errors.isBlank()) { "$surface touch injection failed" }
}

/** Finds a populated 时间轴 entry whose deck has at least two cards. */
fun MacrobenchmarkScope.openPageableTimelineDeck() {
    selectHomeFeed(HomeFeedTab.TIMELINE)
    val posted = By.textContains(Copy.TIMELINE_POSTS)
    val feed = By.res(Tags.TIMELINE_FEED)
    device.wait(Until.hasObject(By.res(Tags.TIMELINE_FEED).hasDescendant(posted)), SHORT_TIMEOUT_MS)
    var canScroll = true
    for (scrolls in 0..TIMELINE_SEARCH_SCROLLS) {
        val visible = waitFor(feed, "时间轴").findObjects(posted).size
        repeat(visible) { index ->
            val list = waitFor(feed, "时间轴")
            val meta = list.findObjects(posted).getOrNull(index) ?: return@repeat
            val row = generateSequence(meta) { it.parent }.firstOrNull { it.isClickable } ?: return@repeat
            row.click()
            if (device.wait(Until.hasObject(FirstTimelineCardPosition), SHORT_TIMEOUT_MS) && device.hasObject(By.res(Tags.TIMELINE_DECK))) return
            if (device.hasObject(By.res(Tags.TIMELINE_ENTRY)) || device.hasObject(By.desc(Copy.TIMELINE_CLOSE))) device.pressBack()
        }
        if (!canScroll || scrolls == TIMELINE_SEARCH_SCROLLS) break
        val list = waitFor(feed, "时间轴")
        list.setGestureMargins(device.displayWidth / 10, device.displayHeight / 5, device.displayWidth / 10, device.displayHeight / 4)
        canScroll = list.scroll(Direction.DOWN, 0.6f)
    }
    error("时间轴 needs a visible entry with at least two cards, such as a published 碑刻 and an attached public work")
}

/** Swipes between two real timeline cards, twice, and checks that each swipe turns a page. */
fun MacrobenchmarkScope.pageTimelineDeck() {
    val pager = waitFor(By.res(Tags.TIMELINE_DECK), "The 时间轴 card deck")
    val first = waitFor(FirstTimelineCardPosition, "The first card position").text
    val second = "2 / ${first.substringAfter(" / ")}"
    val y = device.displayHeight / 2
    repeat(2) {
        swipePage(pager, y, toRight = false, surface = "The 时间轴 card deck")
        waitFor(By.text(second), "The second 时间轴 card")
        swipePage(pager, y, toRight = true, surface = "The 时间轴 card deck")
        waitFor(By.text(first), "The first 时间轴 card after swiping back")
    }
}
