package com.artvenn.app.publishing

import com.artvenn.model.PublishingContentItem
import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingFeedFit
import com.artvenn.model.PublishingQuality

internal sealed interface PublishingAlbumPhoto {
    val key: String

    data class Retained(val item: PublishingContentItem) : PublishingAlbumPhoto {
        override val key: String get() = item.key
    }

    data class Local(val photo: LocalPublishingPhoto) : PublishingAlbumPhoto {
        override val key: String get() = photo.key
    }
}

internal val PublishingJournal.album: List<PublishingAlbumPhoto>
    get() {
        val entries: List<PublishingAlbumPhoto> = content.items.map { PublishingAlbumPhoto.Retained(it) } +
            photos.map { PublishingAlbumPhoto.Local(it) }
        if (albumOrder.isEmpty()) return entries
        val byKey = entries.associateBy(PublishingAlbumPhoto::key)
        return (albumOrder.mapNotNull(byKey::get) + entries).distinctBy(PublishingAlbumPhoto::key)
    }

internal val PublishingJournal.explicitAlbumCoverKey: String?
    get() = coverPhotoKey ?: content.coverKey

internal val PublishingJournal.albumCoverKey: String?
    get() {
        val entries = album
        return explicitAlbumCoverKey?.takeIf { key -> entries.any { it.key == key } } ?: entries.firstOrNull()?.key
    }

internal val PublishingJournal.albumCoverCrop: PublishingCrop?
    get() = if (coverPhotoKey != null) coverPhotoCrop else content.coverCrop

internal fun PublishingJournal.withAlbumCover(key: String?, crop: PublishingCrop?): PublishingJournal {
    val retained = key != null && content.items.any { it.key == key }
    return copy(
        content = content.copy(coverKey = key.takeIf { retained }, coverCrop = crop.takeIf { retained }),
        coverPhotoKey = key.takeUnless { retained },
        coverPhotoCrop = crop.takeUnless { retained },
        dirty = true,
    )
}

internal fun PublishingJournal.withAlbum(next: List<PublishingAlbumPhoto>): PublishingJournal {
    val retained = next.filterIsInstance<PublishingAlbumPhoto.Retained>().map { it.item }
    val local = next.filterIsInstance<PublishingAlbumPhoto.Local>().map { it.photo }
    val nextOrder = next.map(PublishingAlbumPhoto::key)
    val defaultOrder = retained.map(PublishingContentItem::key) + local.map(LocalPublishingPhoto::key)
    val first = nextOrder.firstOrNull()
    // An older edition can carry a non-first explicit cover until its first item changes.
    val coverKey = explicitAlbumCoverKey?.takeIf {
        it in nextOrder && (first == album.firstOrNull()?.key || it == first)
    }
    return copy(
        content = content.copy(items = retained),
        photos = local,
        albumOrder = nextOrder.takeUnless { it == defaultOrder }.orEmpty(),
    ).withAlbumCover(coverKey, albumCoverCrop.takeIf { coverKey != null })
}

internal val PublishingAlbumPhoto.edit: PublishingEdit
    get() = when (this) {
        is PublishingAlbumPhoto.Local -> photo.edit
        is PublishingAlbumPhoto.Retained -> item.edit
    }

internal val PublishingAlbumPhoto.canEditPixels: Boolean
    get() = edit.feed?.fit != PublishingFeedFit.UNKNOWN && when (this) {
        is PublishingAlbumPhoto.Local -> photo.cancelId == null
        is PublishingAlbumPhoto.Retained -> item.itemId != null &&
            (item.qualityMode == PublishingQuality.STANDARD || item.qualityMode == PublishingQuality.ORIGINAL)
    }

/** Keep the two storage lists and album order intact. Feed placement never changes cover pixels. */
internal fun PublishingJournal.withAlbumEdits(edits: Map<String, PublishingEdit>): PublishingJournal {
    val key = albumCoverKey
    val before = album.firstOrNull { it.key == key }?.edit
    val after = key?.let(edits::get)
    val reset = before != null && after != null && (before.rotation != after.rotation || before.crop != after.crop)
    return copy(
        photos = photos.map { photo -> edits[photo.key]?.let { photo.copy(edit = it) } ?: photo },
        content = content.copy(
            items = content.items.map { item -> edits[item.key]?.let { item.copy(edit = it) } ?: item },
            coverCrop = content.coverCrop.takeUnless { reset },
        ),
        coverPhotoCrop = coverPhotoCrop.takeUnless { reset },
        dirty = true,
    )
}
