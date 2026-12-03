package com.artvenn.app.media

import com.artvenn.model.ProfileMedia
import com.artvenn.reading.ResponsiveMedia

/**
 * The image each profile surface loads (apps/web/features/media/profile-image.ts). Profile
 * renditions (`avatar-128`, `avatar-512`, through `readProfileMediaRendition`) do not list the
 * original among them, so they are chosen here rather than by the card rendition rules.
 */
object ProfileImages {
    /**
     * `avatarThumbSrc`: an avatar drawn at 48 dp or less loads its smallest rendition (by width,
     * then height), else the original. The chosen source is the image's only candidate.
     */
    fun avatarThumb(media: ProfileMedia): ImageMedia {
        val smallest = media.renditions.orEmpty().minWithOrNull(compareBy({ it.width }, { it.height }))
        val responsive = if (smallest == null) {
            ResponsiveMedia(media.src, media.width.toLong(), media.height.toLong(), null)
        } else {
            ResponsiveMedia(smallest.src, smallest.width.toLong(), smallest.height.toLong(), null)
        }
        return ImageMedia(media.id, responsive, placeholderColor = null)
    }
}
