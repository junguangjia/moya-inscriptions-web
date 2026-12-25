package com.artvenn.app.article

import com.artvenn.reading.account.SessionCredential
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ArticleCookieCoordinatorTest {
    private val origin = checkNotNull(ArticleEditorOrigin.from("https://editor.example.test", allowLoopback = false))
    private val first = SessionCredential("a".repeat(43), "2030-01-01T00:00:00Z")
    private val next = SessionCredential("b".repeat(43), "2030-01-01T00:00:00Z")

    @Test
    fun aLateCookieWriteCannotSurviveItsPreviousEditorOrClearTheReplacement() = runTest {
        val finishFirst = CompletableDeferred<Unit>()
        var cookie: SessionCredential? = null
        val coordinator = ArticleCookieCoordinator(
            cleanup = backgroundScope,
            clear = { cookie = null; true },
            write = { _, value ->
                if (value === first) finishFirst.await()
                cookie = value
                true
            },
        )

        val oldOwner = coordinator.open(origin)
        val oldWrite = async { coordinator.install(oldOwner, first) { true } }
        runCurrent()
        coordinator.close(oldOwner)
        val newOwner = coordinator.open(origin)
        val newWrite = async { coordinator.install(newOwner, next) { true } }
        runCurrent()
        assertFalse(newWrite.isCompleted)

        finishFirst.complete(Unit)
        runCurrent()
        assertFalse(oldWrite.await())
        assertTrue(newWrite.await())
        assertSame(next, cookie)

        coordinator.close(oldOwner)
        runCurrent()
        assertSame(next, cookie)
        coordinator.close(newOwner)
        runCurrent()
        assertNull(cookie)
    }

    @Test
    fun accountChangeDuringTheCallbackClearsTheNewlyWrittenCookie() = runTest {
        var current = true
        var cookie: SessionCredential? = null
        val coordinator = ArticleCookieCoordinator(
            cleanup = backgroundScope,
            clear = { cookie = null; true },
            write = { _, value ->
                cookie = value
                current = false
                true
            },
        )
        val owner = coordinator.open(origin)
        assertFalse(coordinator.install(owner, first) { current })
        assertNull(cookie)
    }
}
