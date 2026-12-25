package com.artvenn.reading.account

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The identity check (r7 rulings 2, 3 and 15; B10). The Web has no unit test of
 * AuthorProvider.refresh; these cases follow apps/web/features/authors/author-context.tsx:111-212
 * and the native rulings.
 */
class IdentityCheckTest {
    private fun confirmedAlice(): IdentityState {
        val (checking, ticket) = IdentityChecks.begin(IdentityChecks.initial(ALICE.id, ALICE))
        return IdentityChecks.answer(checking, ticket!!, IdentityAnswer.Accepted(ALICE)).state
    }

    @Test
    fun showsTheStoredProfileBeforeTheFirstCheckWithoutConfirmingIt() {
        val state = IdentityChecks.initial(ALICE.id, ALICE)
        assertEquals(ALICE, state.profile)
        assertEquals(IdentityStatus.CHECKING, state.status)
        assertNull(state.confirmedAccountId)
        assertFalse(state.canWrite)
        assertEquals(IdentityStatus.GUEST, IdentityChecks.initial(null, null).status)
        // A stored profile of another account is never shown.
        assertNull(IdentityChecks.initial(ALICE.id, BOB).profile)
    }

    @Test
    fun aGuestHasNothingToCheck() {
        val guest = IdentityChecks.initial(null, null)
        assertNull(IdentityChecks.begin(guest).second)
    }

    @Test
    fun confirmsTheAccountWithoutBumpingTheRevisionAtColdStart() {
        val (checking, ticket) = IdentityChecks.begin(IdentityChecks.initial(ALICE.id, ALICE))
        val transition = IdentityChecks.answer(checking, ticket!!, IdentityAnswer.Accepted(ALICE))
        assertTrue(transition.confirmed)
        assertFalse(transition.identityChanged)
        assertEquals(0, transition.state.revision)
        assertEquals(ALICE.id, transition.state.confirmedAccountId)
    }

    // Ruling 15: a same-account re-check does not bump the revision, but a changed name is shown.
    @Test
    fun aSameAccountRecheckKeepsTheRevisionAndUpdatesTheName() {
        val confirmed = confirmedAlice()
        val (checking, ticket) = IdentityChecks.begin(confirmed)
        assertEquals(ALICE, checking.profile)
        val renamed = ALICE.copy(displayName = "新名字")
        val transition = IdentityChecks.answer(checking, ticket!!, IdentityAnswer.Accepted(renamed))
        assertEquals(confirmed.revision, transition.state.revision)
        assertEquals(renamed, transition.state.profile)
        assertTrue(transition.confirmed)
    }

    @Test
    fun bumpsTheRevisionWhenTheConfirmedAccountFirstAppears() {
        val (checking, ticket) = IdentityChecks.begin(IdentityChecks.initial(ALICE.id, null))
        val transition = IdentityChecks.answer(checking, ticket!!, IdentityAnswer.Accepted(ALICE))
        assertTrue(transition.identityChanged)
        assertEquals(1, transition.state.revision)
    }

    // Ruling 3: a refused current account becomes a guest silently and its sign-out is queued.
    @Test
    fun aRefusedCurrentAccountBecomesAPendingSignOut() {
        val confirmed = confirmedAlice()
        val (checking, ticket) = IdentityChecks.begin(confirmed)
        val transition = IdentityChecks.answer(checking, ticket!!, IdentityAnswer.Refused)
        assertEquals(ALICE.id, transition.refusedAccountId)
        assertTrue(transition.identityChanged)
        assertEquals(IdentityStatus.GUEST, transition.state.status)
        assertNull(transition.state.profile)
        assertNull(transition.state.accountId)
        assertEquals(confirmed.revision + 1, transition.state.revision)
    }

    // Ruling 2: a check that cannot reach the Backend never signs anyone out; writes are refused.
    @Test
    fun anUnansweredCheckKeepsTheProfileAndRefusesWrites() {
        val confirmed = confirmedAlice()
        val (checking, ticket) = IdentityChecks.begin(confirmed)
        val transition = IdentityChecks.answer(checking, ticket!!, IdentityAnswer.Unanswered)
        assertEquals(IdentityStatus.UNAVAILABLE, transition.state.status)
        assertEquals(ALICE, transition.state.profile)
        assertFalse(transition.state.canWrite)
        assertNull(transition.refusedAccountId)
        assertFalse(transition.identityChanged)
        assertEquals(confirmed.revision, transition.state.revision)
    }

    @Test
    fun anAnswerNamingAnotherAccountSignsNobodyOut() {
        val (checking, ticket) = IdentityChecks.begin(IdentityChecks.initial(ALICE.id, ALICE))
        val transition = IdentityChecks.answer(checking, ticket!!, IdentityAnswer.Accepted(BOB))
        assertEquals(IdentityStatus.UNAVAILABLE, transition.state.status)
        assertNull(transition.refusedAccountId)
    }

    // B10: a late answer for another account is dropped.
    @Test
    fun dropsALateAnswerForAnotherAccount() {
        val (checking, aliceTicket) = IdentityChecks.begin(IdentityChecks.initial(ALICE.id, ALICE))
        val switched = IdentityChecks.current(checking, BOB.id, BOB)
        val transition = IdentityChecks.answer(switched, aliceTicket!!, IdentityAnswer.Refused)
        assertTrue(transition.dropped)
        assertEquals(switched, transition.state)
        assertNull(transition.refusedAccountId)
    }

    @Test
    fun dropsAnAnswerToASupersededCheckOfTheSameAccount() {
        val (first, oldTicket) = IdentityChecks.begin(IdentityChecks.initial(ALICE.id, ALICE))
        val (second, newTicket) = IdentityChecks.begin(first)
        assertTrue(IdentityChecks.answer(second, oldTicket!!, IdentityAnswer.Refused).dropped)
        assertFalse(IdentityChecks.answer(second, newTicket!!, IdentityAnswer.Accepted(ALICE)).dropped)
    }

    @Test
    fun aSwitchOrSignOutIsAnIdentityChange() {
        val confirmed = confirmedAlice()
        val switched = IdentityChecks.current(confirmed, BOB.id, BOB)
        assertEquals(confirmed.revision + 1, switched.revision)
        assertEquals(IdentityStatus.CHECKING, switched.status)
        assertNull(switched.confirmedAccountId)
        val signedOut = IdentityChecks.current(switched, null, null)
        assertEquals(IdentityStatus.GUEST, signedOut.status)
        assertEquals(switched.revision + 1, signedOut.revision)
        // Re-adding the current account keeps its identity.
        assertEquals(confirmed.revision, IdentityChecks.current(confirmed, ALICE.id, ALICE).revision)
    }
}
