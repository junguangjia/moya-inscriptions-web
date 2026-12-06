package com.artvenn.macrobenchmark

import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artvenn.journeys.APP_PACKAGE
import com.artvenn.journeys.FeedLayoutChoice
import com.artvenn.journeys.HomeFeedTab
import com.artvenn.journeys.Tags
import com.artvenn.journeys.ensureFeedLayout
import com.artvenn.journeys.launchToHome
import com.artvenn.journeys.openAuthorProfile
import com.artvenn.journeys.openGalleryViewer
import com.artvenn.journeys.openOwnUserPage
import com.artvenn.journeys.openPageableTimelineDeck
import com.artvenn.journeys.pageTimelineDeck
import com.artvenn.journeys.pageViewer
import com.artvenn.journeys.selectHomeFeed
import com.artvenn.journeys.skimFeed
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P2 frame timing (r5 Part 7) on the five A1 journeys: scrolling 发现 in 书法模式 and in 正常模式,
 * scrolling 碑刻, scrolling 书帖 全部, and paging in the Viewer; and on the A2a profile grid
 * journey (r6 acceptance criterion 4): skimming an author's 作品 reading grid, which first
 * collapses the profile's cover; and on the A2b own-profile journey (r7 criterion 5): skimming the
 * signed-in 用户 page's own 作品 grid. A5 also pages a populated 时间轴 card deck. The budget holds when the 99th
 * percentile of `frameOverrunMs` is at most 0 ms (or, on a device that reports no overrun, the 99th
 * percentile of `frameDurationCpuMs` within the display's frame budget). Each iteration starts the
 * app fresh and reaches its surface in the setup; only the gestures are measured.
 */
@RunWith(AndroidJUnit4::class)
class FrameTimingBenchmarks {
    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private fun measure(setup: MacrobenchmarkScope.() -> Unit, journey: MacrobenchmarkScope.() -> Unit) = benchmark.measureRepeated(
        packageName = APP_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = measuredCompilation,
        iterations = ITERATIONS,
        setupBlock = {
            launchToHome()
            setup()
        },
        measureBlock = journey,
    )

    @Test
    fun discoverCalligraphyModeScroll() = measure(
        setup = { ensureFeedLayout(FeedLayoutChoice.CALLIGRAPHY_MODE) },
    ) { skimFeed(Tags.DISCOVER_POSTS) }

    @Test
    fun discoverNormalModeScroll() = measure(
        setup = { ensureFeedLayout(FeedLayoutChoice.NORMAL_MODE) },
    ) { skimFeed(Tags.DISCOVER_CARDS) }

    @Test
    fun inscriptionsScroll() = measure(
        setup = { selectHomeFeed(HomeFeedTab.INSCRIPTIONS) },
    ) { skimFeed(Tags.INSCRIPTIONS_GRID) }

    @Test
    fun calligraphyAllScroll() = measure(
        setup = { selectHomeFeed(HomeFeedTab.CALLIGRAPHY) },
    ) { skimFeed(Tags.CALLIGRAPHY_ALL_GRID) }

    /** Opens the feed Viewer on the first 书法模式 post with several images, then pages it. */
    @Test
    fun viewerPaging() = measure(
        setup = {
            ensureFeedLayout(FeedLayoutChoice.CALLIGRAPHY_MODE)
            check(openGalleryViewer()) { "发现 has no post with several images within reach; the Viewer journey needs one" }
        },
    ) { pageViewer() }

    /** Opens a published timeline entry with enough content to swipe to the next card and back. */
    @Test
    fun timelineDeckPaging() = measure(setup = { openPageableTimelineDeck() }) { pageTimelineDeck() }

    /** Opens the profile of the first work post's author from 书法模式 发现, then skims its 作品 grid. */
    @Test
    fun profileGridScroll() = measure(
        setup = {
            ensureFeedLayout(FeedLayoutChoice.CALLIGRAPHY_MODE)
            check(openAuthorProfile()) { "发现 has no work post within reach; the profile journey needs one" }
        },
    ) { skimFeed(Tags.PROFILE_GRID) }

    /**
     * Opens the 用户 page of the account signed in on the device, then skims its own 作品 grid. It
     * needs a real Development account with works, signed in by hand on the benchmark build
     * (apps/android/PERFORMANCE.md); a synthetic account would be refused.
     */
    @Test
    fun ownProfileGridScroll() = measure(
        setup = { openOwnUserPage() },
    ) { skimFeed(Tags.PROFILE_GRID) }

    private companion object {
        const val ITERATIONS = 5
    }
}
