package com.artvenn.app.article

import com.artvenn.model.ArticleDraftSummary
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ArticleLibraryTest {
    private val cloud = ArticleDraftSummary(
        id = "article-" + "a".repeat(32), ownerId = "user-" + "a".repeat(32), version = 3,
        title = "石刻题记", coverRefId = null, status = "draft", publicVersion = 1,
        updatedAt = "2026-12-01T18:00:00+08:00", fingerprint = "c".repeat(64),
    )
    private val same = ArticleCopy(
        title = cloud.title, version = cloud.version, fingerprint = cloud.fingerprint,
        remote = cloud.id, modified = false,
    )
    private val file = ArticleLocalDraft(articleId(), "{}", 1, 2)

    @Test fun verifiedPairOpensLocallyAndKeepsSeparateActionTargets() {
        val row = articleLibraryEntries(listOf(file to same), listOf(cloud)).single()
        assertSame(file, row.local?.first)
        assertSame(same, row.local?.second)
        assertSame(cloud, row.deletableRemote)
        assertEquals(cloud.id, row.publicId)
        assertEquals(Instant.parse("2026-12-01T10:00:00Z").toEpochMilli(), row.editedAt)
        assertNull(articleLibraryEntries(emptyList(), listOf(cloud)).single().local)
        val offline = articleLibraryEntries(listOf(file to same), emptyList()).single()
        assertNull(offline.deletableRemote)
        assertNull(offline.publicId)
        assertEquals(row.key, offline.key)
    }

    @Test fun unsavedDivergedAndUnconfirmedVariantsHaveTheirOwnRowAndNoCloudActions() {
        val candidates = listOf(
            same.copy(modified = true),
            same.copy(title = "石刻题跋"),
            same.copy(cover = "cover"),
            same.copy(version = 2),
            same.copy(remote = "article-" + "b".repeat(32)),
            same.copy(fingerprint = "e".repeat(64)),
            same.copy(status = "withdrawn"),
            same.copy(temporaryImages = setOf("ref")),
            same.copy(awaitingPublication = true),
            same.copy(saving = SaveAttempt(same.saveId, same.title, same.document, null)),
        )
        for (copy in candidates) {
            val entries = articleLibraryEntries(listOf(file to copy), listOf(cloud))
            assertEquals(2, entries.size)
            val draft = entries.single { it.local != null }
            assertSame(copy, draft.local?.second)
            assertNull(draft.publicId)
            assertNull(draft.deletableRemote)
            assertSame(cloud, entries.single { it.local == null }.remote)
        }
    }

    @Test fun aPendingRevisionHasNoCloudDeleteOrInventedPublicEdition() {
        val review = cloud.copy(status = "pending", publicVersion = null)
        val row = articleLibraryEntries(emptyList(), listOf(review)).single()
        assertNull(row.publicId)
        assertNull(row.deletableRemote)
        val published = cloud.copy(status = "published", publicVersion = null)
        assertNull(articleLibraryEntries(emptyList(), listOf(published)).single().publicId)
    }

    @Test fun timestampsOrderIndependentVersionsAndPageOverlapNeverDuplicatesActions() {
        val older = cloud.copy(id = "article-" + "b".repeat(32), updatedAt = "2026-12-01T09:00:00Z")
        val recent = file.copy(editedAt = Instant.parse("2026-12-01T09:30:00Z").toEpochMilli())
        val rows = articleLibraryEntries(listOf(recent to ArticleCopy()), listOf(older, cloud, cloud))
        assertEquals(listOf(cloud.id, null, older.id), rows.map { it.remote?.id })
        assertSame(recent, rows[1].local?.first)
        assertEquals(3, rows.map { it.key }.distinct().size)
    }
}
