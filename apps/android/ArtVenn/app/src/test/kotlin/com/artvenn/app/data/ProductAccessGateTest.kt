package com.artvenn.app.data

import com.artvenn.model.ProductAccess
import com.artvenn.model.ProductAccessMode
import com.artvenn.model.ProductAccessStanding
import com.artvenn.reading.ProductAccessApi
import com.artvenn.reading.ProductAccessState
import com.artvenn.reading.ProductAccessView
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The app's product access watcher (N16, r6 ruling 10): a refused read asks once, only in the
 * foreground; a notice asks again on return; 重试 asks from 暂时无法访问; a changed answer reloads;
 * public mode never shows anything.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProductAccessGateTest {
    private val public = ProductAccess(ProductAccessMode.PUBLIC, ProductAccessStanding.GRANTED)
    private val closedBeta = ProductAccess(ProductAccessMode.CLOSED_BETA, ProductAccessStanding.SIGN_IN_REQUIRED)

    /** Answers in order; a null answer is a failed question (no answer). */
    private class Api(vararg answers: ProductAccess?) : ProductAccessApi {
        val queue = answers.toMutableList()
        var calls = 0

        override suspend fun access(): ProductAccess {
            calls++
            return queue.removeAt(0) ?: throw ReadingRequestException(ReadingFailure.NETWORK)
        }
    }

    /** The gate runs in the test's background scope (its reload collector never ends), driven by `runCurrent`. */
    private class Harness(scope: TestScope, val api: Api, initial: ProductAccessState = ProductAccessState.PUBLIC) {
        var foreground = true
        var reloads = 0
        var session = false
        val gate = ProductAccessGate(scope.backgroundScope, api, { foreground }, { reloads++ }, initial, sessionHeld = { session })
    }

    private val granted = ProductAccess(ProductAccessMode.CLOSED_BETA, ProductAccessStanding.GRANTED)
    private val restricted = ProductAccess(ProductAccessMode.CLOSED_BETA, ProductAccessStanding.RESTRICTED)

    // A2b ruling 10, B17: with a session in closed beta, every return asks again, even under the product.
    @Test
    fun withASessionInClosedBetaEachReturnAsksAndAChangedAnswerReloadsWithOneQuestion() = runTest {
        val harness = Harness(this, Api(granted, granted, restricted))
        harness.session = true
        harness.gate.onRefused(403)
        runCurrent()
        assertEquals("A 403 asks; granted keeps the product (and the session)", ProductAccessState.PUBLIC, harness.gate.view.value.state)
        assertEquals(granted, harness.gate.answer.value)
        harness.gate.onForeground()
        runCurrent()
        assertEquals(2, harness.api.calls)
        assertEquals(0, harness.reloads)
        // The account is no longer admitted: one question, then the restricted notice.
        harness.gate.onForeground()
        runCurrent()
        assertEquals(3, harness.api.calls)
        assertEquals(ProductAccessState.CLOSED_BETA, harness.gate.view.value.state)
        assertEquals(restricted, harness.gate.answer.value)
        assertEquals(1, harness.reloads)
    }

    @Test
    fun publicModeAndASignedOutReaderNeverAskOnReturnUnderTheProduct() = runTest {
        val harness = Harness(this, Api(public, granted))
        harness.session = true
        harness.gate.onRefused(403)
        runCurrent()
        harness.gate.onForeground()
        runCurrent()
        assertEquals("Public mode never asks", 1, harness.api.calls)
        val signedOut = Harness(this, Api(granted))
        signedOut.gate.onRefused(403)
        runCurrent()
        signedOut.gate.onForeground()
        runCurrent()
        assertEquals("No session: nothing asked", 1, signedOut.api.calls)
    }

    @Test
    fun aSignOutFromTheRestrictedNoticeAsksAgainAndShowsSignInRequired() = runTest {
        val harness = Harness(this, Api(restricted, closedBeta))
        harness.session = true
        harness.gate.onRefused(403)
        runCurrent()
        assertEquals(restricted, harness.gate.answer.value)
        harness.session = false
        harness.gate.onSessionChange()
        runCurrent()
        assertEquals(2, harness.api.calls)
        // The same notice state: no reload, the answer tells the notices apart.
        assertEquals(1, harness.reloads)
        assertEquals(closedBeta, harness.gate.answer.value)
    }

    @Test
    fun aSignInFromTheNoticeAsksAgainAndReloadsIntoTheProduct() = runTest {
        val harness = Harness(this, Api(closedBeta, granted))
        harness.gate.onRefused(401)
        runCurrent()
        harness.session = true
        harness.gate.onSessionChange()
        runCurrent()
        assertEquals(2, harness.api.calls)
        assertEquals(ProductAccessState.PUBLIC, harness.gate.view.value.state)
        assertEquals(2, harness.reloads)
    }

    @Test
    fun aRefusedReadAsksOnceAndShowsTheClosedBetaNotice() = runTest {
        val harness = Harness(this, Api(closedBeta))
        harness.gate.onRefused(401)
        runCurrent()
        assertEquals(1, harness.api.calls)
        assertEquals(ProductAccessView(ProductAccessState.CLOSED_BETA, reloads = 1), harness.gate.view.value)
        assertEquals(1, harness.reloads)

        // Under the notice a further refusal asks nothing.
        harness.gate.onRefused(403)
        runCurrent()
        assertEquals(1, harness.api.calls)
    }

    @Test
    fun aRefusalHeardInTheBackgroundIsAskedOnReturn() = runTest {
        val harness = Harness(this, Api(closedBeta))
        harness.foreground = false
        harness.gate.onRefused(401)
        runCurrent()
        assertEquals(0, harness.api.calls)

        harness.foreground = true
        harness.gate.onForeground()
        runCurrent()
        assertEquals(1, harness.api.calls)
        assertEquals(ProductAccessState.CLOSED_BETA, harness.gate.view.value.state)
    }

    @Test
    fun returningToANoticeAsksAgainAndAChangedAnswerReloads() = runTest {
        val harness = Harness(this, Api(closedBeta, null, public), ProductAccessState.CLOSED_BETA)
        // The same answer, then a failed question, change nothing.
        repeat(2) {
            harness.gate.onForeground()
            runCurrent()
        }
        assertEquals(ProductAccessView(ProductAccessState.CLOSED_BETA), harness.gate.view.value)
        assertEquals(0, harness.reloads)

        harness.gate.onForeground()
        runCurrent()
        assertEquals(3, harness.api.calls)
        assertEquals(ProductAccessView(ProductAccessState.PUBLIC, reloads = 1), harness.gate.view.value)
        assertEquals(1, harness.reloads)
    }

    @Test
    fun publicModeShowsNothing() = runTest {
        val harness = Harness(this, Api(public))
        harness.gate.onRefused(403)
        runCurrent()
        assertEquals(1, harness.api.calls)
        assertEquals(ProductAccessView(), harness.gate.view.value)
        assertEquals(0, harness.reloads)

        // The product never asks on return.
        harness.gate.onForeground()
        runCurrent()
        assertEquals(1, harness.api.calls)
    }

    @Test
    fun retryAsksFromTheUnavailableNotice() = runTest {
        val harness = Harness(this, Api(null, closedBeta), ProductAccessState.UNAVAILABLE)
        harness.gate.retry()
        runCurrent()
        assertEquals(ProductAccessView(ProductAccessState.UNAVAILABLE), harness.gate.view.value)

        harness.gate.retry()
        runCurrent()
        assertEquals(2, harness.api.calls)
        assertEquals(ProductAccessView(ProductAccessState.CLOSED_BETA, reloads = 1), harness.gate.view.value)
        assertEquals(1, harness.reloads)
    }
}
