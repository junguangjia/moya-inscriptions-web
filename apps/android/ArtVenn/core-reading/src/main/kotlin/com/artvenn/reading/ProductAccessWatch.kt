package com.artvenn.reading

import com.artvenn.model.ProductAccess
import com.artvenn.model.ProductAccessMode
import com.artvenn.model.ProductAccessStanding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

// Product access for a signed-out reader (r6 ruling 10, N16), ported from
// apps/web/app/product-access.ts (the visitor state), lib/public-api/community-session.ts
// (anything but a well-formed answer is unavailable) and the ProductAccessWatcher of
// apps/web/features/product-access/product-access-actions.tsx (ask, compare, reload).

/** What the reader is shown. */
public enum class ProductAccessState {
    /** The product (access granted; the Web's public mode always grants). */
    PUBLIC,

    /** 网站施工中, without its 登录 action in A2a (`sign_in_required`, and `restricted`, which needs a session). */
    CLOSED_BETA,

    /** 暂时无法访问 with 重试: no well-formed answer. */
    UNAVAILABLE,
    ;

    public companion object {
        /**
         * The visitor state of an answer. An unfamiliar mode or standing is [UNAVAILABLE]: the
         * Web's strict schema refuses it and never assumes access.
         */
        public fun of(access: ProductAccess): ProductAccessState = when {
            access.mode == ProductAccessMode.UNKNOWN || access.access == ProductAccessStanding.UNKNOWN -> UNAVAILABLE
            access.access == ProductAccessStanding.GRANTED -> PUBLIC
            else -> CLOSED_BETA
        }

        /** Whether a refused read leads to the access question: only 401 and 403 (ruling 10). */
        public fun isRefusal(status: Int?): Boolean = status == 401 || status == 403
    }
}

/** `getProductAccess`. Failures are thrown (any status, no answer or an unreadable payload). */
public fun interface ProductAccessApi {
    public suspend fun access(): ProductAccess
}

/**
 * The access view: [state] to show, and [reloads], which grows by one each time an answer
 * changes the state; the app then rebuilds the shell (re-runs the first-frame reads and drops
 * every in-memory product cache), as the Web's full reload does.
 */
public data class ProductAccessView(
    public val state: ProductAccessState = ProductAccessState.PUBLIC,
    public val reloads: Int = 0,
    public val asking: Boolean = false,
)

/**
 * The access question (N16). Nothing is asked at launch (P5): the product is shown until a
 * read is refused with 401 or 403 ([onReadRefused]); public mode never refuses, so it never
 * asks. While a notice is shown the question is asked again when the app returns to the
 * foreground ([onResume]) and by 重试 on 暂时无法访问 ([retry]). One question at a time.
 *
 * As the Web's watcher, a question asked from the product or on return changes nothing when
 * it fails (no answer, or one the strict schema refuses); 重试 is the Web's reload, which shows
 * 暂时无法访问 for such an answer.
 */
public class ProductAccessWatch(
    private val scope: CoroutineScope,
    private val api: ProductAccessApi,
    initial: ProductAccessState = ProductAccessState.PUBLIC,
) {
    private val mutableView = MutableStateFlow(ProductAccessView(initial))
    public val view: StateFlow<ProductAccessView> = mutableView.asStateFlow()

    /**
     * A read was refused with [status]; only 401 and 403 ask, and only while the product is shown.
     * When the access question then fails or gives an unfamiliar answer, the product cannot be
     * used, so 暂时无法访问 with 重试 is shown (A2a N16; the Web watcher keeps the page instead).
     */
    public fun onReadRefused(status: Int?): Job? {
        if (!ProductAccessState.isRefusal(status) || mutableView.value.state != ProductAccessState.PUBLIC) return null
        return ask(failedAnswer = ProductAccessState.UNAVAILABLE)
    }

    /** The app returned to the foreground: ask again only while a notice is shown. */
    public fun onResume(): Job? {
        if (mutableView.value.state == ProductAccessState.PUBLIC) return null
        return ask(failedAnswer = null)
    }

    /** 重试 on 暂时无法访问. */
    public fun retry(): Job? {
        if (mutableView.value.state != ProductAccessState.UNAVAILABLE) return null
        return ask(failedAnswer = ProductAccessState.UNAVAILABLE)
    }

    private fun ask(failedAnswer: ProductAccessState?): Job? {
        if (mutableView.value.asking) return null
        mutableView.update { it.copy(asking = true) }
        return scope.launch {
            val answer = try {
                ProductAccessState.of(api.access()).takeIf { it != ProductAccessState.UNAVAILABLE } ?: failedAnswer
            } catch (cancelled: CancellationException) {
                mutableView.update { it.copy(asking = false) }
                throw cancelled
            } catch (_: Exception) {
                failedAnswer
            }
            mutableView.update { view ->
                if (answer == null || answer == view.state) view.copy(asking = false)
                else ProductAccessView(answer, view.reloads + 1, asking = false)
            }
        }
    }
}
