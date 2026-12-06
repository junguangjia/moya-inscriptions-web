package com.artvenn.app.media

import com.artvenn.model.ProfileMedia
import com.artvenn.reading.ProfileAvatars

/** The image each profile surface loads (apps/web/features/media/profile-image.ts). */
object ProfileImages {
    /**
     * A small avatar ([ProfileAvatars.thumb]: every rendition offered, the slot's demand picks the
     * smallest covering one) as an image of the pipeline.
     */
    fun avatarThumb(media: ProfileMedia): ImageMedia = ImageMedia(media.id, ProfileAvatars.thumb(media), placeholderColor = null)
}
