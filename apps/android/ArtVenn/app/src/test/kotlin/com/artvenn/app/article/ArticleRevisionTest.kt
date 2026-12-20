package com.artvenn.app.article

import androidx.lifecycle.viewModelScope
import com.artvenn.app.R
import com.artvenn.model.ArticleDraft
import com.artvenn.model.ArticleDraftPage
import com.artvenn.network.PublicApiFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ArticleRevisionTest {
    private val store = WritingSources()
    private fun media(n: Int) = "media-item-" + n.toString().repeat(32)
    private fun draft(copy: ArticleCopy, version: Int = 2) = ArticleDraft(
        store.id, store.actor.id, version, copy.title, copy.cover, copy.document, "draft", 1,
        "2026-12-01T00:00:00Z", version.toString().repeat(64),
    )
    private suspend fun ArticleWritingModel.settled() {
        repeat(2) { viewModelScope.coroutineContext.job.children.toList().joinAll() }
        assertFalse(busy)
    }
    private fun exercise(source: ArticleSources = store, block: suspend ArticleWritingModel.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val model = ArticleWritingModel(source, ArticleEditorEntry.DRAFTS)
        try {
            model.settled()
            model.block()
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun aForegroundRecheckDuringTheFirstReadDoesNotLockTheShelf() = exercise(
        object : ArticleSources by store {
            private var disconnect = true
            override suspend fun local(): List<ArticleLocalDraft> {
                if (disconnect) { store.active = false; disconnect = false }
                return emptyList()
            }
        },
    ) {
        assertFalse(listLoading)
        assertTrue(listFailed)
        store.active = true
        refresh()
        settled()
        assertFalse(listFailed || listLoading)
        assertEquals(listOf("list"), store.remote)
    }

    @Test fun addingImagesIsAtomicAndRestoresOrderAfterUndoAndReopen() = exercise {
        start()
        val blank = copy
        insert(ArticleInsert.GALLERY)
        chooseBatch(listOf(media(1), media(1)), true)
        assertEquals(blank, copy)
        assertEquals(WritingPage.EDIT, page)
        insert(ArticleInsert.GALLERY)
        chooseBatch(listOf(media(2), media(1)), true)
        val group = copy.row(selected)!!
        assertEquals(listOf(media(2), media(1)), copy.members(group).map(copy::image))
        assertEquals(2, copy.temporaryImages.size)
        undo()
        assertEquals(blank.document, copy.document)
        assertTrue(copy.temporaryImages.isEmpty())
        redo()
        insert(ArticleInsert.GALLERY_ADD)
        page = WritingPage.CATALOG
        chooseCatalog("catalog-a", "image-b")
        assertEquals("image-b", copy.media(copy.members(group).last()))
        val expected = copy.document
        library()
        settled()
        val saved = local.single()
        start(saved.second, saved.first)
        assertEquals(expected, copy.document)
        assertFalse(canUndo || canRedo)
        assertTrue(store.saved.isEmpty())
    }

    @Test fun conflictDoesNotOverwriteEitherRevisionUntilExplicitComparison() {
        val original = draft(ArticleCopy(title = "原版"))
        var online = original
        val requests = mutableListOf<Int>()
        val source = object : ArticleSources by store {
            override suspend fun read(id: String) = online
            override suspend fun save(copy: ArticleCopy): ArticleDraft {
                requests.add(copy.version)
                if (copy.version != online.version) throw PublicApiFailure(409, null)
                online = draft(copy, online.version + 1)
                return online
            }
        }
        exercise(source) {
            openRemote(original.id)
            settled()
            edit(copy.copy(title = "本机输入"))
            online = original.copy(title = "他处修改", version = 3, fingerprint = "d".repeat(64))
            save()
            settled()
            assertEquals(R.string.article_stale, message)
            assertEquals("本机输入", store.storedCopy?.title)
            compare()
            settled()
            assertEquals("他处修改", comparison?.title)
            dismissComparison()
            library()
            settled()
            assertEquals(2, store.remote.count { it == "list" })
            assertEquals(listOf(2), requests)
            val localFile = local.single()
            start(localFile.second, localFile.first)
            compare()
            settled()
            saveComparedRevision()
            settled()
            assertEquals(listOf(2, 3), requests)
            assertEquals(4, online.version)
            assertEquals("本机输入", online.title)
            assertEquals(online.document, copy.document)
        }
    }

    @Test fun untouchedWebFieldsSurviveCloudSaveAndLocalRecovery() {
        val initial = ArticleCopy(title = "题记")
        val link = "https://例子.test/拓本[1]"
        assertTrue(safeArticleLink(link))
        assertFalse(safeArticleLink("https://u@例子.test/"))
        assertFalse(safeArticleLink("https://例子.test:99999/"))
        val inner = ArticleBlock.blank("bulletListItem").withRuns(listOf(
            Ink("𠀀", href = link).color("textColor", "red"), Ink("乙").toggle("bold", true),
        ))
        val root = ArticleBlock.blank("numberedListItem").number("start", 5).withChildren(listOf(inner))
        val old = initial.rearrange(listOf(root, initial.blocks.single()))
            .addToGallery(root.id, media(1)).insertCatalog(root.id, "catalog-1")
            .insertCatalog(root.id, "catalog-2", "image-2").copy(cover = null)
        val remote = draft(old)
        val source = object : ArticleSources by store {
            override suspend fun read(id: String) = remote
        }
        exercise(source) {
            openRemote(remote.id)
            settled()
            assertEquals(remote.document, copy.document)
            assertTrue(store.saved.isEmpty())
            assertNull(store.storedCopy)
            edit(copy.copy(title = "修改标题"))
            save()
            settled()
            assertEquals(remote.document, store.saved.single().document)
            assertEquals(remote.document, store.storedCopy?.document)
            assertNull(copy.insert(root.id, media(3)).cover)
            assertTrue(copy.valid())
        }
    }

    @Test fun numericEquivalenceDoesNotMaskTextOrGeometryChanges() {
        val blank = ArticleCopy()
        val attached = blank.insert(blank.blocks.first().id, media(2))
        val figure = attached.blocks.first { it.kind == "managedImage" }
        val row = figure.number("cropX", .0005).number("cropY", 0)
            .number("cropWidth", .6).number("cropHeight", .8).withProp("caption", "0.0005")
        val doc = attached.update(row).document
        fun parsed(value: String): JsonObject = Json.parseToJsonElement(value).jsonObject
        val server = parsed(doc.toString().replace("5.0E-4", "0.0005"))
        assertTrue(sameArticleDocument(doc, server))
        assertFalse(sameArticleDocument(doc, attached.update(row.number("cropX", .0006)).document))
        assertFalse(sameArticleDocument(doc, attached.update(row.withProp("caption", "5.0E-4")).document))
    }
}
