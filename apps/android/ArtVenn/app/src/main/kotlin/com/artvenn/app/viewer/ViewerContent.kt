package com.artvenn.app.viewer

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.ViewModel
import com.artvenn.app.media.ImageMedia
import com.artvenn.model.PublishedLivePhoto

/** One image of the Viewer: its media (id, renditions, placeholder) and its alt text or label. */
@Immutable
data class ViewerImage(
    val media: ImageMedia,
    val alt: String,
    val catalogZoom: CatalogViewerZoom? = null,
    val livePhoto: PublishedLivePhoto? = null,
)

@Immutable
data class CatalogViewerZoom(val catalogId: String, val width: Int, val height: Int)

/**
 * What a Viewer pages through: the owner's images in order, and the paging direction. A feed post
 * and the 书法模式 Detail page right to left (the next image on the left), as on the Web.
 */
@Immutable
data class ViewerContent(val images: List<ViewerImage>, val rightToLeft: Boolean)

/** The owner's images as the Viewer layer sees them. */
@Immutable
sealed interface ViewerResolution {
    /** The owner is still restoring or reading: the Viewer shows its page color only. */
    data object Pending : ViewerResolution

    /** The owner settled without the images (or without the opened one): the Viewer closes. */
    data object Unavailable : ViewerResolution

    data class Ready(val content: ViewerContent) : ViewerResolution
}

/**
 * The state of one Viewer session, kept in the Viewer layer's own store (it survives rotation and
 * ends when the layer closes): the sources whose zoom upgrade failed, never requested again
 * (`refused`), and the images whose fit source failed, shown as 图像无法加载 while their media id
 * and source stay the same.
 */
class ViewerSession : ViewModel() {
    private val refusedSources = mutableStateMapOf<String, Boolean>()
    private val failedSources = mutableStateMapOf<String, Boolean>()

    val refused: Set<String> get() = refusedSources.keys.toSet()

    fun refuse(src: String) {
        refusedSources[src] = true
    }

    fun fail(mediaId: String, src: String) {
        failedSources[key(mediaId, src)] = true
    }

    fun hasFailed(mediaId: String, src: String): Boolean = failedSources[key(mediaId, src)] == true

    // The Web's failure key is JSON [id, src]; a separator that neither contains is enough here.
    private fun key(mediaId: String, src: String): String = "$mediaId\u0000$src"
}
