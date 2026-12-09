package com.artvenn.app.article

import com.artvenn.reading.account.SessionCredential
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One UI-thread owner coordinates this app process's editor cookie across recreated screens. */
internal class ArticleCookieCoordinator(
    private val cleanup: CoroutineScope,
    private val clear: suspend (ArticleEditorOrigin) -> Boolean,
    private val write: suspend (ArticleEditorOrigin, SessionCredential) -> Boolean,
) {
    class Owner internal constructor(internal val origin: ArticleEditorOrigin)

    private val operations = Mutex()
    private var requested: Owner? = null
    private var installed: Owner? = null

    fun open(origin: ArticleEditorOrigin): Owner = Owner(origin).also { requested = it }

    fun owns(owner: Owner): Boolean = requested === owner

    suspend fun install(
        owner: Owner,
        credential: SessionCredential,
        actorIsCurrent: () -> Boolean,
    ): Boolean = withContext(NonCancellable) {
        operations.withLock {
            if (!owns(owner) || !actorIsCurrent()) return@withLock false
            val previous = installed
            if (previous != null && previous.origin.baseUrl != owner.origin.baseUrl && !clear(previous.origin)) {
                return@withLock false
            }
            if (!clear(owner.origin)) return@withLock false
            installed = null
            if (!owns(owner) || !actorIsCurrent()) return@withLock false

            installed = owner
            val accepted = write(owner.origin, credential)
            val current = accepted && owns(owner) && actorIsCurrent()
            if (!current && clear(owner.origin)) installed = null
            current
        }
    }

    fun close(owner: Owner) {
        if (requested === owner) requested = null
        cleanup.launch {
            // A WebView cookie write can complete after Compose cancels its effect.
            // Wait for the callback under the same lock before clearing that owner.
            operations.withLock {
                if (installed === owner && clear(owner.origin)) installed = null
            }
        }
    }
}
