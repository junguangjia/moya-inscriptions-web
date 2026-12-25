package com.artvenn.app.data

import com.artvenn.model.AuthorWorkCard
import com.artvenn.model.AuthorWorkCardPage
import com.artvenn.model.CardMedia
import com.artvenn.model.ContentTargetType
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.SessionCredential
import com.artvenn.network.PublicApiClient
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.WorkCards

// A migrated PNG can have a new, cropped publishing cover while the
// uncropped image still uses the older media identifier.
private val migratedCover = Regex("/api/community/publishing/media/(media-item-[0-9a-f]{32})/cover/(?:base|[0-9a-f]{32})")

private fun CardMedia.correctedCover(): CardMedia {
    if (!id.startsWith("user-media-")) return this
    val actual = migratedCover.matchEntire(src)?.groupValues?.get(1) ?: return this
    return copy(id = actual)
}

/** Older servers still deliver whole works. Never seed detail storage from a grid row. */
internal suspend fun PublicApiClient.authorWorkCards(
    authorId: String, page: Long, credential: SessionCredential? = null,
): AuthorWorkCardPage {
    val rows = workCardPage(authorId, page, credential) ?: authorWorks(authorId, page, credential).let { full ->
        AuthorWorkCardPage(full.items.map { work ->
            val card = WorkCards.card(work)
            AuthorWorkCard(
                card.copy(media = card.media?.correctedCover(), gallery = null, mediaCount = null), work.media.size.toLong(), work.available,
                // A legacy owner response cannot prove the two revisions match.
                // Open the same version the grid shows, even for text-only edits.
                work.canEdit,
                work.visibility, work.publiclyVisible,
            )
        }, full.total, full.page, full.pageSize)
    }
    if (rows.page != page || rows.pageSize != ProfilePageSizes.CONTENT || rows.items.size > rows.pageSize || rows.total < 0 ||
        rows.items.any { it.card.authorId != authorId || it.card.target.type != ContentTargetType.WORK ||
            it.mediaCount < 0 || (it.card.media != null && it.mediaCount == 0L) ||
            (credential == null && (it.ownerVersion || it.visibility != null || it.publiclyVisible != null)) }
    ) throw InvalidPublicApiPayload()
    return rows
}
