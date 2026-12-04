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
     * An avatar drawn at 48 dp or less (a post header, a work Detail's author row, the people list,
     * the profile summary). The Web's `avatarThumbSrc` loads the smallest rendition (by width, then
     * height), else the original; Android offers every rendition and the slot picks the smallest
     * that covers it ([ProfileMediaChoice.bySlot], record section 6, D22).
     */
    public fun thumb(media: ProfileMedia): ResponsiveMedia = ProfileMediaChoice.bySlot(media)
}
