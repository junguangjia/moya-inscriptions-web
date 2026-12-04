package com.artvenn.app.data

import com.artvenn.model.ProductAccess
import com.artvenn.model.ProductAccessMode
import com.artvenn.reading.ProductAccessApi
import com.artvenn.reading.ProductAccessState
import com.artvenn.reading.ProductAccessView
import com.artvenn.reading.ProductAccessWatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * The app's one product access watcher (N16, r6 ruling 10), created by the first read refused with
 * 401 or 403, never at launch (P5). It drives the reading logic's [ProductAccessWatch] on [scope]
 * (the main thread, so its single flight holds) and adds what an app needs on top of the Web's
 * watcher:
 *
 * - The question is asked only while the app is in the foreground ([isForeground]), as the Web
 *   asks nothing while the page is hidden. A refusal heard in the background is kept and asked
 *   once the app returns ([onForeground]), since an app in public mode asks nothing on return.
 * - Returning to the foreground asks again while a notice is shown (the Web's focus and
 *   visibility questions); 重试 on 暂时无法访问 asks once ([retry]).
 * - Each changed answer is a reload: [onReload] drops the in-memory product caches, and the shell
 *   rebuilds itself from [view]'s reload counter.
 *
 * With a session (A2b ruling 10, B17) it also keeps the last answer ([answer]), which tells the
 * notices apart (`restricted` with 退出登录, `sign_in_required` with 登录), and asks again
 * ([reask]) on return to the foreground while closed beta is known and an account is held
 * ([sessionHeld]), and after each session change, even while the product is shown, as the Web
 * watcher does in closed beta; public mode never asks this way. Such a question changes nothing
 * when it fails; a changed answer is handed to the watcher, which reloads without asking twice.
 *
 * [initial] is the product ([ProductAccessState.PUBLIC]) in the app; tests start from a notice.
 */
class ProductAccessGate(
    private val scope: CoroutineScope,
    private val api: ProductAccessApi,
    private val isForeground: () -> Boolean,
    private val onReload: () -> Unit,
    initial: ProductAccessState = ProductAccessState.PUBLIC,
    private val sessionHeld: () -> Boolean = { false },
) {
    /** An answer [reask] already received, handed to the watcher's next question (main thread only). */
    private var primed: ProductAccess? = null
    private var reasking = false
    private val answers = MutableStateFlow<ProductAccess?>(null)

    private val watch = ProductAccessWatch(
        scope,
        ProductAccessApi { (primed?.also { primed = null } ?: api.access()).also { answers.value = it } },
        initial,
    )

    /** What the reader is shown, and the reload counter. */
    val view: StateFlow<ProductAccessView> = watch.view

    /** The last well-formed or unfamiliar answer, or null before any. */
    val answer: StateFlow<ProductAccess?> = answers.asStateFlow()

    /** The status of a refusal heard while the app was in the background (main thread only). */
    private var waiting: Int? = null

    init {
        scope.launch {
            var seen = watch.view.value.reloads
            watch.view.collect { view ->
                if (view.reloads != seen) {
                    seen = view.reloads
                    onReload()
                }
            }
        }
    }

    /** A read was refused with [status] (401 or 403), on any thread. */
    fun onRefused(status: Int) {
        scope.launch {
            if (isForeground()) watch.onReadRefused(status) else waiting = status
        }
    }

    /** The app came to the foreground. */
    fun onForeground() {
        scope.launch {
            val refused = waiting
            waiting = null
            val shown = watch.view.value.state
            when {
                refused != null && shown == ProductAccessState.PUBLIC -> watch.onReadRefused(refused)
                shown == ProductAccessState.PUBLIC -> if (closedBetaWithSession()) reask()
                else -> watch.onResume()
            }
        }
    }

    /** The session changed (a sign-in, a switch, a sign-out or a refused account). */
    fun onSessionChange() {
        scope.launch {
            if (watch.view.value.state != ProductAccessState.PUBLIC || answers.value?.mode == ProductAccessMode.CLOSED_BETA) reask()
        }
    }

    private fun closedBetaWithSession(): Boolean = answers.value?.mode == ProductAccessMode.CLOSED_BETA && sessionHeld()

    /**
     * Asks once, whatever is shown; a failure changes nothing. An answer with another state is
     * handed to the watcher (which then reloads); one with the same state only updates [answer].
     */
    private fun reask() {
        if (reasking || watch.view.value.asking) return
        reasking = true
        scope.launch {
            try {
                val received = try {
                    api.access()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@launch
                }
                answers.value = received
                val state = ProductAccessState.of(received)
                val shown = watch.view.value.state
                if (state == ProductAccessState.UNAVAILABLE || state == shown) return@launch
                primed = received
                val asked = if (shown == ProductAccessState.PUBLIC) watch.onReadRefused(REFUSED) else watch.onResume()
                if (asked == null) primed = null
            } finally {
                reasking = false
            }
        }
    }

    /** 重试 on 暂时无法访问. */
    fun retry() {
        scope.launch { watch.retry() }
    }

    private companion object {
        /** The status that lets the watcher ask while the product is shown (a 403 keeps the session). */
        const val REFUSED = 403
    }
}
