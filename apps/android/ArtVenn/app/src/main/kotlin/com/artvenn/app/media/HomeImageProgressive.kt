package com.artvenn.app.media

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.reading.RenditionCandidate
import com.artvenn.reading.RenditionSelection
import com.artvenn.reading.ResponsiveMedia
import kotlin.math.abs

private const val SLOW_HOME_IMAGE_MS = 1_200L
internal const val HOME_IMAGE_UPGRADE_SETTLE_MS = 1_000L

/** One Home reader's hint, based on a visible still fetched from the network. */
@Stable
internal class HomeImageProgressive {
    private data class Window(val registration: Any, val keys: Set<DiscoverImagePrefetchQueue.Key>)

    private val windows = mutableStateMapOf<DiscoverImageLookAhead, Window>()

    var slow by mutableStateOf(false)
        private set

    fun recordNetworkLoad(elapsedMs: Long) {
        if (elapsedMs >= SLOW_HOME_IMAGE_MS) slow = true
    }

    fun updateWindow(lane: DiscoverImageLookAhead, registration: Any, requests: List<DiscoverImagePrefetchQueue.Request>) {
        val keys = requests.filter { it.homePreview }.map { it.key }.toSet()
        if (keys.isNotEmpty()) windows[lane] = Window(registration, keys)
        else if (windows[lane]?.registration === registration) windows.remove(lane)
    }

    fun expectsPreview(source: ImageSource, frame: InlineImageFrame): Boolean {
        val key = DiscoverImagePrefetchQueue.Request(source, frame).key
        return windows.values.any { key in it.keys }
    }
}

internal val LocalHomeImageProgressive = staticCompositionLocalOf<HomeImageProgressive?> { null }
internal val LocalHomeImageUpgradeAllowed = staticCompositionLocalOf { false }

private val publishedStill = Regex(
    "(https?://[^/?#]+/v1/[0-9a-f]{32}/[0-9a-f]{32}/(?:base|[0-9a-f]{32}))/" +
        "(thumb|cover|display)\\.r([1-9][0-9]{0,9})\\.(?:webp|jpg)",
)

/** A cover crop changes the edit key. An exact prefix and matching shape preserve the frame. */
internal fun homePreviewCandidate(media: ResponsiveMedia, display: RenditionCandidate): RenditionCandidate? {
    val displayKey = publishedStill.matchEntire(display.src) ?: return null
    if (displayKey.groupValues[2] != "display" || display.width <= 0 || display.height <= 0) return null
    return RenditionSelection.inline(media).firstOrNull { candidate ->
        if (candidate.width >= display.width || candidate.height >= display.height) return@firstOrNull false
        val previewKey = publishedStill.matchEntire(candidate.src) ?: return@firstOrNull false
        if (previewKey.groupValues[2] == "display" || previewKey.groupValues[1] != displayKey.groupValues[1] ||
            previewKey.groupValues[3] != displayKey.groupValues[3]) return@firstOrNull false
        val ratio = candidate.width.toDouble() * display.height / (candidate.height.toDouble() * display.width)
        abs(ratio - 1) <= 0.02
    }
}
