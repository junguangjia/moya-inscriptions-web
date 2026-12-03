package com.artvenn.reading

import com.artvenn.model.ProfileMedia

// The community identifiers the Web validates before opening an author or a work
// (apps/web/features/product-shell/product-shell.tsx, packages/contracts/src/schemas.ts
// `userIdSchema` / `workIdSchema`) and the avatar thumbnail rule of
// apps/web/features/media/profile-image.ts.

/** Author and work identifiers: an author is `^user-[0-9a-f]{32}$`, a work `^work-[0-9a-f]{32}$`. */
public object CommunityIdentifiers {
    private val AUTHOR_ID = Regex("^user-[0-9a-f]{32}$")
    private val WORK_ID = Regex("^work-[0-9a-f]{32}$")

    public fun isAuthorId(value: String?): Boolean = value != null && AUTHOR_ID.matches(value)

    public fun isWorkId(value: String?): Boolean = value != null && WORK_ID.matches(value)
}

/** The image each small profile surface loads. */
public object ProfileAvatars {
    /**
     * `avatarThumbSrc`: an avatar drawn at 48 dp or less loads its smallest rendition (by width,
     * then height), else the original. Profile renditions (`avatar-128`, `avatar-512`) do not list
     * the original among them, so the chosen source is the image's only candidate.
     */
    public fun thumb(media: ProfileMedia): ResponsiveMedia {
        val smallest = media.renditions.orEmpty().minWithOrNull(compareBy({ it.width }, { it.height }))
        return if (smallest == null) {
            ResponsiveMedia(media.src, media.width.toLong(), media.height.toLong(), null)
        } else {
            ResponsiveMedia(smallest.src, smallest.width.toLong(), smallest.height.toLong(), null)
        }
    }
}
