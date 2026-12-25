package com.artvenn.reading.account

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * The logic cases of apps/web/features/authors/account-switcher.test.tsx (B11 to B15) and the
 * sign-out classification of ruling 7. Rendering, focus and the reload are app concerns.
 */
class AccountSwitcherRulesTest {
    private val reauthCarol = AccountRow.reauthRequired(CAROL.id, CAROL.handle)

    // "marks the current account and lists the others by name and handle"
    @Test
    fun namesRowsByDisplayNameAndReauthRowsByHandle() {
        assertEquals("乙读者", AccountRow.ready(BOB).name)
        assertEquals("听雨斋", AccountRow.ready(BOB).studioName)
        assertEquals("@carol", reauthCarol.name)
    }

    // held counts the current account plus the ready others; 需重新登录 rows do not count.
    @Test
    fun countsHeldAccountsWithoutReauthRows() {
        val view = AccountsView(ALICE, listOf(AccountRow.ready(BOB), reauthCarol))
        assertEquals(2, view.held)
        assertFalse(view.full)
        assertTrue(view.hasReauthRequired)
        assertEquals(1, AccountsView(null, listOf(AccountRow.ready(BOB))).held)
    }

    // "refuses a fourth account before sign-in": 添加账号 and 重新登录 are disabled at three.
    @Test
    fun isFullAtThreeHeldAccounts() {
        assertTrue(AccountsView(ALICE, listOf(AccountRow.ready(BOB), AccountRow.ready(CAROL))).full)
        assertFalse(AccountsView(ALICE, listOf(AccountRow.ready(BOB), reauthCarol)).full)
        assertEquals(3, AccountsView.LIMIT)
    }

    // "shows a refused target as 需重新登录 and never claims success"
    @Test
    fun marksARefusedSwitchTargetAsReauthRequired() {
        val view = AccountsView(ALICE, listOf(AccountRow.ready(BOB), AccountRow.ready(CAROL)))
        assertEquals(
            AccountsView(ALICE, listOf(AccountRow.ready(BOB), AccountRow.ready(CAROL).copy(state = AccountRowState.REAUTH_REQUIRED))),
            view.withReauthRequired(CAROL.id),
        )
    }

    // "removes another account only after confirmation" / "removes a 需重新登录 account"
    @Test
    fun dropsARemovedRow() {
        val view = AccountsView(ALICE, listOf(AccountRow.ready(BOB), reauthCarol))
        assertEquals(AccountsView(ALICE, listOf(AccountRow.ready(BOB))), view.without(CAROL.id))
    }

    // "signs every account out after confirmation and reloads"
    @Test
    fun resetsSignedOutWithoutANoticeWhenEveryCredentialEnded() {
        val shown = AccountsView(ALICE, listOf(AccountRow.ready(BOB)))
        assertEquals(SignOutAllDecision.ResetSignedOut(null), SignOutAllRules.decide(shown, SignOutAllResult(true, emptyList())))
    }

    // "reloads as signed out when a partial sign-out ended the current account, and says so after the reload"
    @Test
    fun resetsSignedOutWithTheNoticeWhenThePartialResultEndedTheCurrentAccount() {
        val shown = AccountsView(ALICE, listOf(AccountRow.ready(BOB), reauthCarol))
        val decision = SignOutAllRules.decide(
            shown,
            SignOutAllResult(true, listOf(HeldAccountName(BOB.id, BOB.handle), HeldAccountName(CAROL.id, CAROL.handle))),
        )
        val notice = (decision as SignOutAllDecision.ResetSignedOut).notice!!
        assertEquals(2, notice.count)
        // A 需重新登录 account's sign-out was not confirmed either: named by its handle.
        assertEquals("「乙读者」、「@carol」", notice.quotedNames)
    }

    // "names a held account this page did not show by its handle"
    @Test
    fun namesAnAccountThePageDidNotShowByItsHandle() {
        val shown = AccountsView(ALICE, emptyList())
        val decision = SignOutAllRules.decide(shown, SignOutAllResult(true, listOf(HeldAccountName(DAVE.id, DAVE.handle))))
        assertEquals(SessionNotice(1, listOf("@dave")), (decision as SignOutAllDecision.ResetSignedOut).notice)
    }

    // "stays with the error and what is still held when the current account was kept"
    @Test
    fun staysWhenTheCurrentAccountWasKept() {
        val shown = AccountsView(ALICE, listOf(AccountRow.ready(BOB), AccountRow.ready(CAROL)))
        val decision = SignOutAllRules.decide(shown, SignOutAllResult(false, listOf(HeldAccountName(CAROL.id, CAROL.handle))))
        assertEquals(SignOutAllDecision.Stay(AccountsView(ALICE, listOf(AccountRow.ready(CAROL)))), decision)
    }

    // "never shows the kept current account's own saved copy as another account"
    @Test
    fun neverListsTheKeptCurrentAccountAsAnotherAccount() {
        val shown = AccountsView(ALICE, listOf(AccountRow.ready(BOB)))
        val view = AccountsView.remainingAfterSignOut(shown, false, listOf(HeldAccountName(ALICE.id, ALICE.handle)))
        assertEquals(AccountsView(ALICE, emptyList()), view)
    }

    // "shows a former current account still held after a partial sign-out by its name"
    @Test
    fun showsAFormerCurrentAccountStillHeldByItsName() {
        val shown = AccountsView(ALICE, listOf(AccountRow.ready(BOB)))
        val view = AccountsView.remainingAfterSignOut(shown, true, listOf(HeldAccountName(ALICE.id, ALICE.handle)))
        assertEquals(AccountsView(null, listOf(AccountRow.ready(ALICE))), view)
    }

    // "stays on a signed-out page and lists what is left"
    @Test
    fun staysOnASignedOutPageAndListsWhatIsLeft() {
        val shown = AccountsView(null, listOf(AccountRow.ready(BOB), AccountRow.ready(CAROL)))
        val decision = SignOutAllRules.decide(shown, SignOutAllResult(true, listOf(HeldAccountName(BOB.id, BOB.handle))))
        assertEquals(SignOutAllDecision.Stay(AccountsView(null, listOf(AccountRow.ready(BOB)))), decision)
    }

    @Test
    fun namesAnUnknownHeldAccountByItsHandleInTheList() {
        val view = AccountsView.remainingAfterSignOut(null, true, listOf(HeldAccountName(DAVE.id, DAVE.handle)))
        assertEquals("@dave", view.others.single().name)
    }

    // Ruling 7: only 204 and 401 AUTH_UNAUTHENTICATED end a credential.
    @Test
    fun classifiesSignOutAnswers() {
        assertEquals(SignOutOutcome.ENDED, SignOutRules.classify(ENDED, asserted = true))
        assertEquals(SignOutOutcome.ENDED, SignOutRules.classify(UNAUTHENTICATED, asserted = false))
        assertEquals(SignOutOutcome.RETRY_WITHOUT_ASSERTION, SignOutRules.classify(SUSPENDED, asserted = true))
        assertEquals(SignOutOutcome.KEPT, SignOutRules.classify(SUSPENDED, asserted = false))
        assertEquals(SignOutOutcome.MISMATCH, SignOutRules.classify(MISMATCH, asserted = true))
        assertEquals(SignOutOutcome.KEPT, SignOutRules.classify(SignOutAnswer.Status(200), asserted = true))
        assertEquals(SignOutOutcome.KEPT, SignOutRules.classify(SignOutAnswer.Status(401, "AUTH_SOURCE_UNTRUSTED"), asserted = true))
        assertEquals(SignOutOutcome.KEPT, SignOutRules.classify(SignOutAnswer.Status(401), asserted = true))
        assertEquals(SignOutOutcome.KEPT, SignOutRules.classify(UNAVAILABLE, asserted = true))
        assertEquals(SignOutOutcome.KEPT, SignOutRules.classify(SignOutAnswer.Thrown, asserted = true))
    }

    // auth-client.test.ts "names the account a sign-out is meant for": each credential carries
    // its own account's assertion; the suspended retry is the only unasserted call.
    @Test
    fun assertsEverySignOutAndRetriesASuspendedOneOnce() = runTest {
        val gateway = FakeGateway()
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_A, SUSPENDED, SUSPENDED)
        assertEquals(SignOutResult.KEPT, SignOutRules.signOut(gateway, credential(SYNTHETIC_CREDENTIAL_A), ALICE.id))
        assertEquals(
            listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, ALICE.id), FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, null)),
            gateway.signOutCalls,
        )
    }
}
