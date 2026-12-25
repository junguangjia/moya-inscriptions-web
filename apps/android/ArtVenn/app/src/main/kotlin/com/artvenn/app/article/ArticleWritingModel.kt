package com.artvenn.app.article

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.R
import com.artvenn.model.ArticleDraftSummary
import com.artvenn.model.ArticleValidationResult
import com.artvenn.model.CatalogDetail
import com.artvenn.network.PublicApiFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal enum class WritingPage { LIBRARY, EDIT, MEDIA, CATALOG, PREVIEW }
internal enum class ArticleInsert { IMAGE, GALLERY, GALLERY_ADD, CATALOG, CATALOG_IMAGE }

internal class ArticleWritingModel(val source: ArticleSources, entry: ArticleEditorEntry) : ViewModel() {
    var page by mutableStateOf(if (entry == ArticleEditorEntry.NEW) WritingPage.EDIT else WritingPage.LIBRARY)
    var copy by mutableStateOf(ArticleCopy())
        private set
    var local by mutableStateOf<List<Pair<ArticleLocalDraft, ArticleCopy>>>(emptyList())
        private set
    var remote by mutableStateOf<List<ArticleDraftSummary>>(emptyList())
        private set
    var libraryFocus: String? = null
    var listFailed by mutableStateOf(false)
        private set
    var listLoading by mutableStateOf(false)
        private set
    var insertMode by mutableStateOf(ArticleInsert.IMAGE)
        private set
    var cursor by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<Int?>(null)
    var busy by mutableStateOf(false)
        private set
    var synced by mutableStateOf(true)
        private set
    var libraryUnavailable by mutableStateOf(false)
        private set
    var selected by mutableStateOf(copy.blocks.first().id)
    var comparison by mutableStateOf<ArticleCopy?>(null)
        private set
    private var journal: ArticleLocalDraft? = null
    private var session = articleId()
    private val serial = Mutex()
    private var settle: Job? = null
    private var listing: Job? = null
    // A gallery can show many images from one record. Share one lookup within this editor only.
    private val records = linkedMapOf<String, Deferred<CatalogDetail>>()
    suspend fun catalog(id: String, read: suspend () -> CatalogDetail): CatalogDetail {
        check(source.current())
        val job = records.getOrPut(id) {
            if (records.size >= 30) records.remove(records.keys.first())
            viewModelScope.async { read().also { check(it.id == id) } }
        }
        return try {
            job.await().also { check(source.current()) }
        } finally {
            if (job.isCancelled && records[id] === job) records.remove(id)
        }
    }

    private var hasLibrary = entry == ArticleEditorEntry.DRAFTS
    val writable get() = !busy && !copy.awaitingPublication && copy.status != "pending"

    init {
        if (entry == ArticleEditorEntry.DRAFTS) refresh()
    }

    // Keep only the current editing session's last few edits, never a second persistent draft.
    // JSON subtrees are immutable. Restoring content must not rewind server versions or retry IDs.
    private class Change(val value: ArticleCopy, val selection: String)
    private val undoStack = mutableStateListOf<Change>()
    private val redoStack = mutableStateListOf<Change>()
    val canUndo get() = writable && undoStack.isNotEmpty()
    val canRedo get() = writable && redoStack.isNotEmpty()

    fun undo() = restore(undoStack, redoStack)
    fun redo() = restore(redoStack, undoStack)

    private fun restore(from: MutableList<Change>, to: MutableList<Change>) {
        if (!writable || !source.current() || from.isEmpty()) return
        val step = from.removeAt(from.lastIndex)
        to.add(Change(copy, selected))
        val old = step.value
        change(copy.copy(title = old.title, document = old.document, cover = old.cover, temporaryImages = old.temporaryImages))
        selected = step.selection.takeIf { id -> copy.flat.any { it.id == id } } ?: copy.blocks.first().id
    }

    private fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
    }

    fun edit(value: ArticleCopy) {
        if (!writable || !source.current() || copy == value) return
        if (value.flat.size > 400 || value.refs.size > 60 || value.catalogIds.size > 30 ||
            value.title.codePointCount(0, value.title.length) > 120
        ) {
            message = R.string.article_limit
            return
        }
        if (undoStack.size >= 20) undoStack.removeAt(0)
        undoStack.add(Change(copy, selected))
        redoStack.clear()
        change(value)
    }

    private fun change(value: ArticleCopy) {
        copy = value.copy(modified = true, saveId = articleId(), publishId = articleId())
        message = null
        synced = false
        settle?.cancel()
        settle = viewModelScope.launch {
            delay(350)
            persist()
        }
    }

    /** A write already in the atomic store must finish before a later keystroke can replace it. */
    private suspend fun persist(): Boolean = serial.withLock {
        if (synced) return@withLock true
        val snapshot = copy
        val before = journal
        val time = maxOf(System.currentTimeMillis(), before?.editedAt ?: 0)
        val encoded = withContext(Dispatchers.Default) { Json.encodeToString(ArticleCopy.serializer(), snapshot) }
        val next = ArticleLocalDraft(session, encoded, before?.createdAt ?: time, time)
        val result = withContext(kotlinx.coroutines.NonCancellable) {
            source.store(before, next).also { result ->
                if (result.saved) {
                    journal = next
                    if (copy === snapshot) synced = true
                }
            }
        }
        if (!result.saved) message = R.string.article_local_failed
        result.saved && synced
    }

    private fun run(after: (() -> Unit)? = null, action: suspend () -> Unit) {
        if (busy || !source.current()) return
        settle?.cancel()
        busy = true
        message = null
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = when {
                    copy.awaitingPublication -> R.string.article_unknown
                    failure is PublicApiFailure && failure.status == 409 -> {
                        loaded = false
                        R.string.article_stale
                    }
                    page == WritingPage.LIBRARY -> R.string.article_remote_failed
                    else -> R.string.article_sync_failed
                }
            } finally {
                busy = false
            }
            if (source.current()) after?.invoke()
        }
    }

    private val ArticleInsert.gallery get() = this == ArticleInsert.GALLERY || this == ArticleInsert.GALLERY_ADD

    fun insert(mode: ArticleInsert) {
        if (!writable || !source.current() || page != WritingPage.EDIT) return
        if (mode != ArticleInsert.GALLERY_ADD && copy.flat.size >= 400) {
            message = R.string.article_limit
            return
        }
        insertMode = mode
        page = if (mode == ArticleInsert.CATALOG || mode == ArticleInsert.CATALOG_IMAGE) WritingPage.CATALOG else WritingPage.MEDIA
    }

    val galleryLimit: Int get() = when (insertMode) {
        ArticleInsert.GALLERY -> 20
        ArticleInsert.GALLERY_ADD -> 20 - (copy.row(selected)?.let(copy::members)?.size ?: 0)
        else -> 1
    }

    fun chooseBatch(ids: List<String>, uploaded: Boolean) {
        if (page != WritingPage.MEDIA || !insertMode.gallery || !writable || !source.current()) return
        if (ids.size !in 1..galleryLimit) return attach(copy)
        var next = copy
        var anchor = selected
        for ((index, id) in ids.withIndex()) {
            val before = next
            next = before.addToGallery(anchor, id, uploaded, newGroup = index == 0 && insertMode == ArticleInsert.GALLERY)
            if (next == before) return attach(copy)
            if (index == 0 && insertMode == ArticleInsert.GALLERY) {
                anchor = next.blocks.first { it.groupId != null && before.row(it.id) == null }.id
            }
        }
        attach(next)
    }

    fun choosePhoto(id: String, uploaded: Boolean) {
        if (page != WritingPage.MEDIA || !writable || !source.current()) return
        attach(if (insertMode.gallery) copy.addToGallery(selected, id, uploaded, newGroup = insertMode == ArticleInsert.GALLERY)
            else copy.insert(selected, id, uploaded = uploaded))
    }

    fun chooseCatalog(id: String, media: String?) {
        if (page != WritingPage.CATALOG || !writable || !source.current()) return
        attach(if (insertMode.gallery) copy.addCatalogToGallery(selected, id, media ?: return, newGroup = insertMode == ArticleInsert.GALLERY)
            else copy.insertCatalog(selected, id, media))
    }

    private fun attach(next: ArticleCopy) {
        val before = copy
        if (next == before) {
            message = R.string.article_limit
        } else {
            edit(next)
            if (next.document == copy.document) {
                val ids = before.flat.mapTo(mutableSetOf()) { it.id }
                selected = copy.flat.firstOrNull { it.id !in ids }?.id ?: selected
            }
        }
        page = WritingPage.EDIT
    }

    fun leave(close: () -> Unit) {
        if (busy) return
        when (page) {
            WritingPage.MEDIA, WritingPage.PREVIEW -> page = WritingPage.EDIT
            WritingPage.CATALOG -> page = if (insertMode.gallery) WritingPage.MEDIA else WritingPage.EDIT
            WritingPage.LIBRARY -> close()
            WritingPage.EDIT -> if (hasLibrary) library() else if (synced) close() else run {
                if (persist()) close()
            }
        }
    }

    fun library() = run {
        if (!persist()) return@run
        hasLibrary = true
        clearHistory()
        page = WritingPage.LIBRARY
        load(refreshRemote = !loaded)
    }

    fun refresh() = run { load(refreshRemote = true) }
    fun more() = run {
        if (listLoading) return@run
        val result = source.list(cursor ?: return@run)
        check(source.current() && result.items.all { it.ownerId == source.actor.id })
        remote = (remote + result.items).distinctBy { it.id }
        cursor = result.nextCursor
    }

    private var loaded = false

    private suspend fun load(refreshRemote: Boolean) {
        if (refreshRemote) {
            listing?.cancel()
            listFailed = false
            listLoading = true
        }
        val stored = try {
            source.local()
        } catch (cancelled: CancellationException) {
            listLoading = false
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val decoded = withContext(Dispatchers.Default) {
            stored.orEmpty().mapNotNull { draft ->
                runCatching {
                    val value = Json.decodeFromString(ArticleCopy.serializer(), draft.payload)
                    if (value.recoverable()) draft to value else null
                }.getOrNull()
            }
        }
        if (!source.current() || page != WritingPage.LIBRARY) {
            listLoading = false
            listFailed = true
            loaded = false
            return
        }
        libraryUnavailable = stored == null || stored.size != decoded.size
        local = decoded
        if (!refreshRemote) return
        listing = viewModelScope.launch {
            try {
                val first = source.list(null)
                if (isActive && page == WritingPage.LIBRARY) {
                    check(source.current())
                    check(first.items.all { it.ownerId == source.actor.id })
                    loaded = true
                    remote = first.items
                    cursor = first.nextCursor
                }
            } catch (cancelled: CancellationException) {
                if (isActive) {
                    listFailed = true
                    loaded = false
                    listLoading = false
                }
                throw cancelled
            } catch (_: Exception) {
                if (isActive && page == WritingPage.LIBRARY) {
                    listFailed = true
                    loaded = false
                }
            } finally {
                if (isActive) listLoading = false
            }
        }
    }

    fun start(value: ArticleCopy = ArticleCopy(), stored: ArticleLocalDraft? = null) {
        if (busy || page != WritingPage.LIBRARY || !source.current()) return
        open(value, stored)
    }

    private fun open(value: ArticleCopy, stored: ArticleLocalDraft?) {
        if (!value.supported) {
            message = R.string.article_unsupported
            return
        }
        if (listLoading) loaded = false
        listing?.cancel()
        listLoading = false
        clearHistory()
        journal = stored
        session = stored?.id ?: articleId()
        synced = true
        copy = value
        selected = value.blocks.first().id
        message = if (value.awaitingPublication) R.string.article_unknown else null
        page = WritingPage.EDIT
    }

    fun openRemote(id: String) = run {
        val draft = source.read(id)
        check(source.current() && draft.ownerId == source.actor.id && draft.id == id)
        open(draft.asCopy(), null)
    }

    fun compare() = run {
        val id = copy.remote ?: return@run
        if (page != WritingPage.EDIT || !persist()) return@run
        val cloud = source.read(id)
        check(source.current() && cloud.ownerId == source.actor.id && cloud.id == id)
        comparison = cloud.asCopy()
    }

    fun dismissComparison() {
        comparison = null
        message = R.string.article_stale
    }

    fun useCloud() {
        val latest = comparison ?: return
        if (!synced || !source.current() || latest.remote != copy.remote) return
        // Leave the independently persisted local revision untouched and recoverable.
        comparison = null
        open(latest, null)
    }

    fun saveComparedRevision() = run {
        val latest = comparison ?: return@run
        if (page != WritingPage.EDIT || latest.remote != copy.remote || !copy.modified ||
            latest.status == "pending" || copy.saving != null || copy.awaitingPublication
        ) return@run
        comparison = null
        copy = copy.copy(version = latest.version, fingerprint = latest.fingerprint, status = latest.status,
            saveId = articleId(), publishId = articleId())
        synced = false
        if (synchronize()) message = R.string.article_saved
    }

    fun removeLocal(value: ArticleLocalDraft) = run {
        if (source.discard(value).saved) local = local.filterNot { it.first.id == value.id }
        else message = R.string.article_local_failed
    }

    fun deleteRemote(id: String, expected: Int) = run {
        if (listLoading) return@run
        val draft = source.read(id)
        check(source.current() && draft.ownerId == source.actor.id && draft.id == id)
        if (draft.version != expected || draft.status == "pending" || !source.delete(draft.asCopy())) {
            loaded = false
            message = R.string.article_stale
        } else remote = remote.filterNot { it.id == id }
    }

    private suspend fun synchronize(): Boolean {
        if (!persist()) return false
        if (!withContext(Dispatchers.Default) { copy.valid() }) {
            message = R.string.article_limit
            return false
        }
        if (!copy.modified && copy.remote != null) return true
        // Each iteration consumes one saved intent. A newer edit may follow the one
        // whose acknowledgement was lost. It gets its own version and request id.
        while (copy.modified) {
            val old = copy
            val attempt = old.saving ?: SaveAttempt(old.saveId, old.title, old.document, old.cover)
            if (old.saving == null) {
                copy = old.copy(saving = attempt)
                synced = false
                if (!persist()) {
                    copy = old
                    synced = true
                    return false
                }
            }
            val request = copy.copy(title = attempt.title, document = attempt.document, cover = attempt.cover, saveId = attempt.id)
            val result = try {
                source.save(request)
            } catch (failure: PublicApiFailure) {
                if (failure.status in 400..499) {
                    copy = copy.copy(saving = null, saveId = articleId())
                    synced = false
                    if (!persist()) return false
                }
                throw failure
            }
            check(result.ownerId == source.actor.id && (request.remote == null || request.remote == result.id) &&
                sameArticleDocument(result.document, attempt.document) && result.coverRefId == attempt.cover)
            loaded = false
            clearHistory()
            copy = if (copy.saveId == attempt.id) result.asCopy() else copy.copy(
                remote = result.id, version = result.version, fingerprint = result.fingerprint, saving = null,
            )
            synced = false
            if (!persist()) return false
        }
        return true
    }

    fun save(after: (() -> Unit)? = null) = run(after = {
        if (message == R.string.article_saved) after?.invoke()
    }) {
        if (!copy.awaitingPublication && synchronize()) message = R.string.article_saved
    }

    private fun verified(check: ArticleValidationResult): Boolean {
        if (check.valid) return true
        message = if (check.issues.any { it.code == "title_required" }) R.string.article_need_title
            else R.string.article_image_failed
        return false
    }

    // Called only by the explicit confirmation action. Never submit on open, resume or autosave.
    fun submit() = run {
        if (copy.status == "pending" || !copy.modified && copy.status == "published") return@run
        if (copy.title.isBlank()) {
            if (!persist()) return@run
            message = R.string.article_need_title
            return@run
        }
        if (!copy.awaitingPublication) {
            if (!synchronize() || !verified(source.validate(copy)) || !verified(source.preview(copy))) return@run
            val saved = copy
            copy = saved.copy(awaitingPublication = true)
            synced = false
            if (!persist()) {
                copy = saved
                synced = true
                return@run
            }
        }
        val receipt = try {
            source.publish(copy)
        } catch (failure: PublicApiFailure) {
            if (failure.status in 400..499) {
                copy = copy.copy(awaitingPublication = false, publishId = articleId())
                synced = false
                if (!persist()) return@run
                if (failure.status == 422) {
                    message = R.string.article_image_failed
                    return@run
                }
            }
            throw failure
        }
        check(receipt.requestId == copy.publishId && receipt.draft.ownerId == source.actor.id)
        complete(receipt.draft.asCopy(), if (receipt.status == "pending") R.string.article_pending else R.string.article_published)
    }

    fun withdraw() = run {
        if (copy.modified || copy.awaitingPublication || copy.status !in setOf("pending", "published")) return@run
        complete(source.withdraw(copy).asCopy(), R.string.article_withdrawn)
    }

    private suspend fun complete(value: ArticleCopy, notice: Int) {
        loaded = false
        clearHistory()
        copy = value
        synced = false
        if (!persist()) return
        journal?.let {
            if (source.discard(it).saved) {
                journal = null
                session = articleId()
            }
        }
        page = WritingPage.EDIT
        message = notice
    }
}
