package com.artvenn.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artvenn.journeys.APP_PACKAGE
import com.artvenn.journeys.FeedLayoutChoice
import com.artvenn.journeys.HomeFeedTab
import com.artvenn.journeys.Tags
import com.artvenn.journeys.closeDetail
import com.artvenn.journeys.ensureFeedLayout
import com.artvenn.journeys.launchToHome
import com.artvenn.journeys.openFirstInscription
import com.artvenn.journeys.openGalleryViewer
import com.artvenn.journeys.pageViewer
import com.artvenn.journeys.returnToHome
import com.artvenn.journeys.selectHomeFeed
import com.artvenn.journeys.skimFeed
import com.artvenn.journeys.waitForDiscoverFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Baseline Profile producer of A1 (r5 Part 7): the cold start to the 发现 first frame as the
 * startup profile, then the reading journeys the gates measure: 发现 in both layouts, the feed
 * Viewer, 碑刻 with Detail, and 书帖 全部. It runs on the acceptance device against the Development
 * runtime; the generated rules are committed only from that run (apps/android/PERFORMANCE.md).
 */
@RunWith(AndroidJUnit4::class)
class ArtVennProfile {
    @get:Rule
    val baseline = BaselineProfileRule()

    @Test
    fun startup() = baseline.collect(
        packageName = APP_PACKAGE,
        includeInStartupProfile = true,
    ) {
        pressHome()
        startActivityAndWait()
        waitForDiscoverFrame()
    }

    @Test
    fun readingJourneys() = baseline.collect(packageName = APP_PACKAGE) {
        launchToHome()
        ensureFeedLayout(FeedLayoutChoice.CALLIGRAPHY_MODE)
        skimFeed(Tags.DISCOVER_POSTS)
        // The feed Viewer, when the loaded feed has a post with several images.
        if (openGalleryViewer()) {
            pageViewer()
            returnToHome()
        }

        selectHomeFeed(HomeFeedTab.INSCRIPTIONS)
        skimFeed(Tags.INSCRIPTIONS_GRID)
        openFirstInscription()
        closeDetail()

        selectHomeFeed(HomeFeedTab.CALLIGRAPHY)
        skimFeed(Tags.CALLIGRAPHY_ALL_GRID)

        ensureFeedLayout(FeedLayoutChoice.NORMAL_MODE)
        skimFeed(Tags.DISCOVER_CARDS)
        // Leave the default layout for the next run.
        ensureFeedLayout(FeedLayoutChoice.CALLIGRAPHY_MODE)
    }
}
