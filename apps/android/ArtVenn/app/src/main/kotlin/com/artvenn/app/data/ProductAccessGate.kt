package com.artvenn.app.data

import com.artvenn.reading.ProductAccessApi
import com.artvenn.reading.ProductAccessState
import com.artvenn.reading.ProductAccessView
import com.artvenn.reading.ProductAccessWatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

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
 * [initial] is the product ([ProductAccessState.PUBLIC]) in the app; tests start from a notice.
 */
class ProductAccessGate(
    private val scope: CoroutineScope,
    api: ProductAccessApi,
    private val isForeground: () -> Boolean,
    private val onReload: () -> Unit,
    initial: ProductAccessState = ProductAccessState.PUBLIC,
) {
    private val watch = ProductAccessWatch(scope, api, initial)

    /** What the reader is shown, and the reload counter. */
    val view: StateFlow<ProductAccessView> = watch.view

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
            if (refused != null && watch.view.value.state == ProductAccessState.PUBLIC) {
                watch.onReadRefused(refused)
            } else {
                watch.onResume()
            }
        }
    }

    /** 重试 on 暂时无法访问. */
    fun retry() {
        scope.launch { watch.retry() }
    }
}
