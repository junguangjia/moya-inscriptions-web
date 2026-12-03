package com.artvenn.app.media

import com.artvenn.model.ProfileMedia
import com.artvenn.reading.ProfileAvatars

/** The image each profile surface loads (apps/web/features/media/profile-image.ts). */
object ProfileImages {
    /** `avatarThumbSrc` ([ProfileAvatars.thumb]) as an image of the pipeline. */
    fun avatarThumb(media: ProfileMedia): ImageMedia = ImageMedia(media.id, ProfileAvatars.thumb(media), placeholderColor = null)
}
