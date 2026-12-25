package com.artvenn.macrobenchmark

import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.artvenn.journeys.APP_PACKAGE
import com.artvenn.journeys.HomeFeedTab
import com.artvenn.journeys.Tags
import com.artvenn.journeys.closeDetail
import com.artvenn.journeys.launchToHome
import com.artvenn.journeys.openFirstInscription
import com.artvenn.journeys.selectHomeFeed
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P3 opening Detail (r5 Part 7): the `DetailOpen` trace section, from the tap on a 碑刻 card (the
 * action that opens the layer) to the Detail layer's first drawn frame, median of 10 taps. Budget
 * 150 ms. The section is asynchronous (`detail/DetailOpenTrace.kt` in the app).
 */
@RunWith(AndroidJUnit4::class)
class DetailOpenBenchmark {
    @get:Rule
    val benchmark = MacrobenchmarkRule()

    @OptIn(ExperimentalMetricApi::class)
    @Test
    fun detailOpen() = benchmark.measureRepeated(
        packageName = APP_PACKAGE,
        metrics = listOf(TraceSectionMetric(DETAIL_OPEN_SECTION, TraceSectionMetric.Mode.First)),
        compilationMode = measuredCompilation,
        iterations = 10,
        setupBlock = {
            when {
                device.hasObject(By.res(Tags.DETAIL_LAYER)) -> closeDetail()
                !device.hasObject(By.res(Tags.INSCRIPTIONS_GRID)) -> {
                    launchToHome()
                    selectHomeFeed(HomeFeedTab.INSCRIPTIONS)
                }
            }
        },
    ) {
        openFirstInscription()
    }

    private companion object {
        /** `DetailOpenTrace.SECTION` in the app. */
        const val DETAIL_OPEN_SECTION = "DetailOpen"
    }
}
