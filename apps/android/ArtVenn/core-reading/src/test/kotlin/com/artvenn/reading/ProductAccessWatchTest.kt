package com.artvenn.reading

import com.artvenn.model.ProductAccess
import com.artvenn.model.ProductAccessMode
import com.artvenn.model.ProductAccessStanding
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Product access (r6 ruling 10, N16), ported from the signed-out cases of
 * apps/web/app/product-access.test.ts (P-1, P-3, P-5, P-6), the "never assumes access" case
 * of apps/web/lib/public-api/community-session.test.ts, and
 * apps/web/features/product-access/product-access-actions.test.tsx ("reloads when the answer
 * no longer matches", "changes nothing when the question fails").
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProductAccessWatchTest {
    private fun access(mode: ProductAccessMode, standing: ProductAccessStanding) = ProductAccess(mode, standing)
    private val public = access(ProductAccessMode.PUBLIC, ProductAccessStanding.GRANTED)
    private val signIn = access(ProductAccessMode.CLOSED_BETA, ProductAccessStanding.SIGN_IN_REQUIRED)

    /** Answers from [answers] in order; a thrown answer is a failed question. */
    private class Api(vararg answers: suspend () -> ProductAccess) : ProductAccessApi {
        var calls = 0
        val queue = answers.toMutableList()
        override suspend fun access(): ProductAccess {
            calls++
            return queue.removeAt(0).invoke()
        }
    }

    // P-1, P-3, P-6: public grants; closed beta asks a signed-out reader to sign in (here: 网站施工中 without 登录).
    @Test
    fun mapsTheAnswerToWhatTheReaderSees() {
        assertEquals(ProductAccessState.PUBLIC, ProductAccessState.of(public))
        assertEquals(ProductAccessState.PUBLIC, ProductAccessState.of(access(ProductAccessMode.CLOSED_BETA, ProductAccessStanding.GRANTED)))
        assertEquals(ProductAccessState.CLOSED_BETA, ProductAccessState.of(signIn))
        assertEquals(ProductAccessState.CLOSED_BETA, ProductAccessState.of(access(ProductAccessMode.CLOSED_BETA, ProductAccessStanding.RESTRICTED)))
    }

    // community-session: never assumes access (`{mode:"open", access:"granted"}` and unknown standings are unavailable).
    @Test
    fun neverAssumesAccessFromAnUnfamiliarAnswer() {
        assertEquals(ProductAccessState.UNAVAILABLE, ProductAccessState.of(access(ProductAccessMode.UNKNOWN, ProductAccessStanding.GRANTED)))
        assertEquals(ProductAccessState.UNAVAILABLE, ProductAccessState.of(access(ProductAccessMode.PUBLIC, ProductAccessStanding.UNKNOWN)))
    }

    // Ruling 10: only 401 and 403 are refusals.
    @Test
    fun treatsOnly401And403AsRefusals() {
        assertTrue(ProductAccessState.isRefusal(401))
        assertTrue(ProductAccessState.isRefusal(403))
        for (status in listOf(null, 200, 404, 409, 500, 503)) assertFalse(ProductAccessState.isRefusal(status), status.toString())
    }

    // P5 and W-4: nothing is asked at launch; a same answer changes nothing; a different one reloads.
    @Test
    fun asksOnlyAfterARefusalAndReloadsOnAChangedAnswer() = runTest {
        val api = Api({ public }, { signIn })
        val watch = ProductAccessWatch(this, api)
        advanceUntilIdle()
        assertEquals(0, api.calls)
        assertEquals(ProductAccessView(), watch.view.value)
        // Public mode never shows the notice, and a resume does not ask from the product.
        assertNull(watch.onResume())
        assertNull(watch.onReadRefused(404))
        assertNull(watch.onReadRefused(503))
        assertNull(watch.onReadRefused(null))
        advanceUntilIdle()
        assertEquals(0, api.calls)

        watch.onReadRefused(403)
        advanceUntilIdle()
        assertEquals(1, api.calls)
        assertEquals(ProductAccessView(ProductAccessState.PUBLIC, reloads = 0), watch.view.value)

        watch.onReadRefused(401)
        advanceUntilIdle()
        assertEquals(2, api.calls)
        assertEquals(ProductAccessView(ProductAccessState.CLOSED_BETA, reloads = 1), watch.view.value)
        // The notice reads nothing more on a refusal.
        assertNull(watch.onReadRefused(403))
        assertNull(watch.retry())
    }

    // W-5: a failed question changes nothing, from the product or on return to a notice.
    @Test
    fun aFailedQuestionAfterARefusalShowsUnavailableAndOnReturnChangesNothing() = runTest {
        // After a refused read the product cannot be used without an answer (N16).
        val failing = Api({ throw ReadingRequestException(503) })
        val watch = ProductAccessWatch(this, failing)
        watch.onReadRefused(403)
        advanceUntilIdle()
        assertEquals(ProductAccessState.UNAVAILABLE, watch.view.value.state)
        assertEquals(null, watch.onReadRefused(403))
        val unfamiliar = Api({ access(ProductAccessMode.UNKNOWN, ProductAccessStanding.GRANTED) })
        val other = ProductAccessWatch(this, unfamiliar)
        other.onReadRefused(401)
        advanceUntilIdle()
        assertEquals(ProductAccessState.UNAVAILABLE, other.view.value.state)

        // While a notice shows, a failed question on return keeps that notice (Web watcher).
        val api = Api({ throw ReadingRequestException(ReadingFailure.NETWORK) })
        val notice = ProductAccessWatch(this, api, ProductAccessState.CLOSED_BETA)
        notice.onResume()
        advanceUntilIdle()
        assertEquals(ProductAccessView(ProductAccessState.CLOSED_BETA), notice.view.value)
        assertEquals(1, failing.calls)
        assertEquals(1, api.calls)
    }

    // W-4 on the notice: returning asks again; a different answer reloads into the product.
    @Test
    fun asksAgainOnReturnWhileANoticeIsShown() = runTest {
        val api = Api({ signIn }, { public })
        val watch = ProductAccessWatch(this, api, ProductAccessState.CLOSED_BETA)
        watch.onResume()
        advanceUntilIdle()
        assertEquals(ProductAccessView(ProductAccessState.CLOSED_BETA), watch.view.value)
        watch.onResume()
        advanceUntilIdle()
        assertEquals(ProductAccessView(ProductAccessState.PUBLIC, reloads = 1), watch.view.value)
        assertNull(watch.onResume())
    }

    // P-5 and 重试 on 暂时无法访问: the Web's reload shows 暂时无法访问 again without an answer.
    @Test
    fun retriesFromTheUnavailableNotice() = runTest {
        val api = Api(
            { throw ReadingRequestException(ReadingFailure.NETWORK) },
            { access(ProductAccessMode.PUBLIC, ProductAccessStanding.UNKNOWN) },
            { signIn },
        )
        val watch = ProductAccessWatch(this, api, ProductAccessState.UNAVAILABLE)
        watch.retry()
        advanceUntilIdle()
        watch.retry()
        advanceUntilIdle()
        assertEquals(ProductAccessView(ProductAccessState.UNAVAILABLE), watch.view.value)
        watch.retry()
        advanceUntilIdle()
        assertEquals(ProductAccessView(ProductAccessState.CLOSED_BETA, reloads = 1), watch.view.value)
        assertNull(watch.retry())
    }

    // The watcher's single flight: one question at a time.
    @Test
    fun asksOneQuestionAtATime() = runTest {
        val gate = CompletableDeferred<ProductAccess>()
        val api = Api({ gate.await() })
        val watch = ProductAccessWatch(this, api)
        watch.onReadRefused(403)
        advanceUntilIdle()
        assertTrue(watch.view.value.asking)
        assertNull(watch.onReadRefused(401))
        gate.complete(signIn)
        advanceUntilIdle()
        assertEquals(1, api.calls)
        assertEquals(ProductAccessView(ProductAccessState.CLOSED_BETA, reloads = 1), watch.view.value)
    }
}
