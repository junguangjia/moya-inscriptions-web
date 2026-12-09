package com.artvenn.reading.account

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest

/**
 * The account set over the credential store (r7 rulings 1, 3, 6 and 7; B09 to B16). Ported from
 * apps/web/lib/public-api/community-accounts.test.ts, whose cases exercise the Web relay's cookie
 * jar; here they run against the native store and a scripted Backend. Where a native ruling
 * differs from the Web (ruling 3: the refused current account's credential is signed out; ruling
 * 6: re-adding signs the old credential out; ruling 7: every sign-out is asserted, and only 204
 * or 401 AUTH_UNAUTHENTICATED end one) the case asserts the native rule and says so. Cookie-only
 * cases (saved-list capacity, cookie ceilings, request parsing, cross-site checks, the trusted
 * source header) have no native counterpart. (No community-accounts-view.test.ts exists in the
 * merged Web; its parsers are Web-route-only.)
 */
class AccountSessionsTest {
    private val dispatcher = StandardTestDispatcher()
    private val gateway = FakeGateway()
    private val persistence = MemoryPersistence()
    private val cipher = FakeCipher()
    private val store = newStore(dispatcher, persistence, cipher)
    private val sessions = AccountSessions(store, gateway)

    /** Seeds the store: [current] first, then [others] in their listed order. */
    private suspend fun seed(current: SessionGrant?, vararg others: SessionGrant) {
        store.serialized {
            var next = snapshot
            current?.let {
                val record = seal(it.profile, it.credential, CredentialRole.ACCOUNT)
                next = next.adding(record).withCurrent(record.entryId)
            }
            for (other in others) next = next.adding(seal(other.profile, other.credential, CredentialRole.ACCOUNT))
            commit(next)
        }
        gateway.signOutCalls.clear()
    }

    private fun acceptAll() {
        gateway.accepts(SYNTHETIC_CREDENTIAL_A, ALICE)
        gateway.accepts(SYNTHETIC_CREDENTIAL_B, BOB)
        gateway.accepts(SYNTHETIC_CREDENTIAL_C, CAROL)
        gateway.accepts(SYNTHETIC_CREDENTIAL_D, DAVE)
        gateway.accepts(SYNTHETIC_CREDENTIAL_E, ERIN)
    }

    private suspend fun snapshot() = store.snapshot()

    private suspend fun othersIds() = snapshot().others.map { it.accountId }

    private suspend fun listed(): AccountsView = (sessions.listAccounts() as AccountsListing.Listed).view

    // --- adding accounts through the sign-in flow ---

    @Test
    fun keepsThePreviousAccountWhenAnotherOneSignsInAndListsBothWithoutAnyCredential() = runTest(dispatcher) {
        acceptAll()
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        assertIs<AddAdmission.Admitted>(sessions.admitAddition())
        val done = sessions.completeSignIn(grant(BOB, SYNTHETIC_CREDENTIAL_B), SignInKind.ADD)
        assertEquals(SignInCompletion.SignedIn(BOB, ALICE.id), done)
        val view = listed()
        assertEquals(AccountsView(BOB, listOf(AccountRow.ready(ALICE))), view)
        assertFalse(view.toString().contains("synthetic_"))
        assertFalse(snapshot().toString().contains("synthetic_"))
    }

    @Test
    fun addsFromASignedOutDeviceThatStillListsOtherAccounts() = runTest(dispatcher) {
        acceptAll()
        seed(null, grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        assertEquals(AddAdmission.Admitted(emptySet(), false), sessions.admitAddition())
        sessions.completeSignIn(grant(BOB, SYNTHETIC_CREDENTIAL_B), SignInKind.ADD)
        assertEquals(AccountsView(BOB, listOf(AccountRow.ready(ALICE))), listed())
    }

    @Test
    fun refusesAFourthAccountBeforeTheBackendIsAsked() = runTest(dispatcher) {
        acceptAll()
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(CAROL, SYNTHETIC_CREDENTIAL_C))
        assertEquals(AddAdmission.Refused(AddRefusal.LIMIT), sessions.admitAddition())
        assertTrue(gateway.signOutCalls.isEmpty())
        assertEquals(3, snapshot().records.size)
    }

    @Test
    fun answersUnavailableNotTheLimitWhenAHeldAccountCannotBeChecked() = runTest(dispatcher) {
        acceptAll()
        gateway.unanswered(SYNTHETIC_CREDENTIAL_C)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(CAROL, SYNTHETIC_CREDENTIAL_C))
        assertEquals(AddAdmission.Refused(AddRefusal.STATE_UNAVAILABLE), sessions.admitAddition())
    }

    // Ruling 6 (D21: the Web admits when another refusal made room): any unanswered check at the
    // limit refuses the step.
    @Test
    fun refusesWithUnavailableAtTheLimitEvenWhenARefusalMadeRoom() = runTest(dispatcher) {
        acceptAll()
        gateway.refuses(SYNTHETIC_CREDENTIAL_B)
        gateway.unanswered(SYNTHETIC_CREDENTIAL_C)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(CAROL, SYNTHETIC_CREDENTIAL_C))
        assertEquals(AddAdmission.Refused(AddRefusal.STATE_UNAVAILABLE), sessions.admitAddition())
        // The refused account was still let go: its sign-out was confirmed.
        assertEquals(listOf(CAROL.id), othersIds())
    }

    @Test
    fun letsAnAccountTheBackendNoLongerAcceptsMakeRoomSigningItOutFirst() = runTest(dispatcher) {
        acceptAll()
        gateway.refuses(SYNTHETIC_CREDENTIAL_C)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(CAROL, SYNTHETIC_CREDENTIAL_C))
        assertEquals(AddAdmission.Admitted(emptySet(), false), sessions.admitAddition())
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_C, CAROL.id)), gateway.signOutCalls)
        assertEquals(listOf(BOB.id), othersIds())
    }

    @Test
    fun doesNotCountARefusedAccountWhoseSignOutCannotBeConfirmedAndKeepsItListed() = runTest(dispatcher) {
        acceptAll()
        gateway.refuses(SYNTHETIC_CREDENTIAL_A)
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_A, UNAVAILABLE)
        seed(grant(CAROL, SYNTHETIC_CREDENTIAL_C), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        val admission = sessions.admitAddition()
        assertEquals(AddAdmission.Admitted(setOf(ALICE.id), false), admission)
        val done = sessions.completeSignIn(grant(DAVE, SYNTHETIC_CREDENTIAL_D), SignInKind.ADD, (admission as AddAdmission.Admitted).uncounted)
        assertIs<SignInCompletion.SignedIn>(done)
        assertEquals(
            AccountsView(DAVE, listOf(AccountRow.ready(CAROL), AccountRow.ready(BOB), AccountRow.reauthRequired(ALICE.id, ALICE.handle))),
            listed(),
        )
    }

    @Test
    fun replacesAHeldAccountsStoredCredentialInsteadOfDuplicatingIt() = runTest(dispatcher) {
        acceptAll()
        seed(grant(CAROL, SYNTHETIC_CREDENTIAL_C), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        gateway.accepts(SYNTHETIC_CREDENTIAL_E, BOB)
        val done = sessions.completeSignIn(grant(BOB, SYNTHETIC_CREDENTIAL_E), SignInKind.ADD)
        assertEquals(SignInCompletion.SignedIn(BOB, CAROL.id), done)
        assertEquals(listOf(CAROL.id, ALICE.id), othersIds())
        // The replaced credential was signed out, asserted, before the new one was stored.
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_B, BOB.id)), gateway.signOutCalls)
        assertEquals(SYNTHETIC_CREDENTIAL_E, sessions.currentCredential()!!.second.value)
        assertTrue(snapshot().pending.isEmpty())
    }

    @Test
    fun keepsAReplacedCredentialWhoseSignOutCannotBeConfirmedHiddenAndEndsItLater() = runTest(dispatcher) {
        acceptAll()
        seed(grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_A, UNAVAILABLE)
        gateway.accepts(SYNTHETIC_CREDENTIAL_E, ALICE)
        sessions.completeSignIn(grant(ALICE, SYNTHETIC_CREDENTIAL_E), SignInKind.ADD)
        // The copy is never another account.
        assertEquals(AccountsView(ALICE, listOf(AccountRow.ready(BOB))), listed())
        assertEquals(listOf(ALICE.id), snapshot().pending.map { it.accountId })
        // The pending sign-out is retried later, asserted, and the copy leaves once it ends.
        assertEquals(0, sessions.retryPendingSignOuts())
        assertEquals(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, ALICE.id), gateway.signOutCalls.last())
        assertTrue(snapshot().pending.isEmpty())
    }

    @Test
    fun signsANewSessionOutAgainWhenThreeAccountsAreHeld() = runTest(dispatcher) {
        acceptAll()
        seed(grant(CAROL, SYNTHETIC_CREDENTIAL_C), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        val before = persistence.bytes!!.copyOf()
        assertEquals(SignInCompletion.LimitRefused, sessions.completeSignIn(grant(DAVE, SYNTHETIC_CREDENTIAL_D), SignInKind.ADD))
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_D, DAVE.id)), gateway.signOutCalls)
        assertTrue(before.contentEquals(persistence.bytes!!))
    }

    // Native (rulings 6 and 7; the Web keeps a fourth account): a fourth session whose sign-out is
    // not confirmed waits hidden for its sign-out and never becomes a held account.
    @Test
    fun keepsAFourthSessionWhoseSignOutIsUnconfirmedHiddenForRetry() = runTest(dispatcher) {
        acceptAll()
        seed(grant(CAROL, SYNTHETIC_CREDENTIAL_C), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_D, UNAVAILABLE)
        assertEquals(SignInCompletion.LimitRefused, sessions.completeSignIn(grant(DAVE, SYNTHETIC_CREDENTIAL_D), SignInKind.ADD))
        assertEquals(AccountsView(CAROL, listOf(AccountRow.ready(BOB), AccountRow.ready(ALICE))), listed())
        assertEquals(listOf(DAVE.id), snapshot().pending.map { it.accountId })
    }

    // Native (ruling 6; the Web only replaces the cookie): re-adding the current account signs
    // its old credential out first.
    @Test
    fun reAddingTheCurrentAccountSignsTheOldCredentialOutFirst() = runTest(dispatcher) {
        acceptAll()
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        assertEquals(SignInCompletion.SignedIn(ALICE, null), sessions.completeSignIn(grant(ALICE, SYNTHETIC_CREDENTIAL_E), SignInKind.ADD))
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, ALICE.id)), gateway.signOutCalls)
        assertEquals(SYNTHETIC_CREDENTIAL_E, sessions.currentCredential()!!.second.value)
        assertTrue(snapshot().others.isEmpty())
    }

    @Test
    fun refusesTheStepWhileTheCurrentAccountCannotBeConfirmedSoItIsNeverLost() = runTest(dispatcher) {
        gateway.unanswered(SYNTHETIC_CREDENTIAL_A)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        assertEquals(AddAdmission.Refused(AddRefusal.STATE_UNAVAILABLE), sessions.admitAddition())
        assertEquals(ALICE.id, snapshot().current!!.accountId)
    }

    // Ruling 3 (native: the Web drops the refused credential): it is signed out, then deleted.
    @Test
    fun doesNotKeepACurrentAccountTheBackendRefuses() = runTest(dispatcher) {
        gateway.refuses(SYNTHETIC_CREDENTIAL_A)
        gateway.accepts(SYNTHETIC_CREDENTIAL_B, BOB)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        assertEquals(AddAdmission.Admitted(emptySet(), true), sessions.admitAddition())
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, ALICE.id)), gateway.signOutCalls)
        sessions.completeSignIn(grant(BOB, SYNTHETIC_CREDENTIAL_B), SignInKind.ADD)
        assertEquals(AccountsView(BOB, emptyList()), listed())
        assertTrue(snapshot().pending.isEmpty())
    }

    @Test
    fun refusesTheStepWhenTheStoreCannotBeRead() = runTest(dispatcher) {
        persistence.failReads = true
        assertEquals(AddAdmission.Refused(AddRefusal.STATE_UNAVAILABLE), sessions.admitAddition())
        assertEquals(AccountsListing.Unavailable(currentRefused = false), sessions.listAccounts())
    }

    @Test
    fun lettingGoOfAHeldCopyWhenAnOrdinarySignInSignsThatAccountInAgain() = runTest(dispatcher) {
        acceptAll()
        seed(null, grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        gateway.accepts(SYNTHETIC_CREDENTIAL_E, ALICE)
        sessions.completeSignIn(grant(ALICE, SYNTHETIC_CREDENTIAL_E), SignInKind.ORDINARY)
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, ALICE.id)), gateway.signOutCalls)
        assertEquals(AccountsView(ALICE, listOf(AccountRow.ready(BOB))), listed())
        // 退出登录 then leaves nothing of it.
        assertEquals(SignOutCurrentResult.SIGNED_OUT, sessions.signOutCurrent(ALICE.id))
        assertTrue(snapshot().records.none { it.accountId == ALICE.id })
    }

    // --- signing the current account out (B16) ---

    @Test
    fun signsTheCurrentAccountOutWithItsAssertionAndKeepsTheOthersListed() = runTest(dispatcher) {
        acceptAll()
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        assertEquals(SignOutCurrentResult.SIGNED_OUT, sessions.signOutCurrent(ALICE.id))
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, ALICE.id)), gateway.signOutCalls)
        assertEquals(AccountsView(null, listOf(AccountRow.ready(BOB))), listed())
    }

    @Test
    fun treatsAnAlreadyEndedSessionAsSignedOut() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_A, UNAUTHENTICATED)
        assertEquals(SignOutCurrentResult.SIGNED_OUT, sessions.signOutCurrent(ALICE.id))
        assertNull(snapshot().current)
    }

    @Test
    fun keepsTheCredentialWhenTheSignOutIsRefusedAsAnotherAccounts() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_A, MISMATCH)
        assertEquals(SignOutCurrentResult.MISMATCH, sessions.signOutCurrent(ALICE.id))
        assertEquals(ALICE.id, snapshot().current!!.accountId)
        assertEquals(2, snapshot().records.size)
    }

    @Test
    fun refusesLocallyWhenTheShownAccountIsNotCurrentAnyMore() = runTest(dispatcher) {
        seed(grant(BOB, SYNTHETIC_CREDENTIAL_B))
        assertEquals(SignOutCurrentResult.MISMATCH, sessions.signOutCurrent(ALICE.id))
        assertTrue(gateway.signOutCalls.isEmpty())
    }

    // Ruling 7 (native: the Web lets any refused 401 go and never retries).
    @Test
    fun retriesASuspendedSignOutOnceWithoutTheAssertion() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_A, SUSPENDED, ENDED)
        assertEquals(SignOutCurrentResult.SIGNED_OUT, sessions.signOutCurrent(ALICE.id))
        assertEquals(
            listOf(
                FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, ALICE.id),
                FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, null),
            ),
            gateway.signOutCalls,
        )
    }

    @Test
    fun keepsTheCredentialOnAnyOtherAnswer() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        gateway.signOutAnswers(
            SYNTHETIC_CREDENTIAL_A,
            SignOutAnswer.Status(401, "AUTH_SOURCE_UNTRUSTED"),
            SignOutAnswer.Status(500, "INTERNAL_ERROR"),
            SignOutAnswer.Thrown,
            SUSPENDED,
            SUSPENDED,
        )
        repeat(4) { assertEquals(SignOutCurrentResult.FAILED, sessions.signOutCurrent(ALICE.id)) }
        assertEquals(ALICE.id, snapshot().current!!.accountId)
    }

    // B17: the restricted notice signs out with the account getCurrentUser named, or unasserted.
    @Test
    fun signsOutFromTheRestrictedNoticeAssertedOnlyWhenTheAccountWasNamed() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_A, SUSPENDED)
        assertEquals(SignOutCurrentResult.FAILED, sessions.signOutCurrent(null))
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, null)), gateway.signOutCalls)
    }

    // --- listing and switching held accounts (B11, B13) ---

    @Test
    fun switchesAfterTheTargetCheckAndPutsTheLeavingAccountFirst() = runTest(dispatcher) {
        acceptAll()
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(CAROL, SYNTHETIC_CREDENTIAL_C))
        assertEquals(SwitchResult.Switched(CAROL, ALICE.id), sessions.switchTo(CAROL.id))
        assertEquals(listOf(SYNTHETIC_CREDENTIAL_C), gateway.identityCalls)
        assertEquals(CAROL.id, snapshot().current!!.accountId)
        assertEquals(listOf(ALICE.id, BOB.id), othersIds())
    }

    @Test
    fun answersARepeatedTapAsAlreadyCurrentAndAnUnknownAccountAsNotHeld() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        assertEquals(SwitchResult.Switched(ALICE, null), sessions.switchTo(ALICE.id))
        assertEquals(SwitchResult.NotFound, sessions.switchTo(DAVE.id))
        assertTrue(gateway.identityCalls.isEmpty())
    }

    @Test
    fun refusesATargetWhoseCredentialWasRefusedAndKeepsItListedAsReauthRequired() = runTest(dispatcher) {
        acceptAll()
        gateway.refuses(SYNTHETIC_CREDENTIAL_B)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        assertEquals(SwitchResult.ReauthRequired, sessions.switchTo(BOB.id))
        assertEquals(ALICE.id, snapshot().current!!.accountId)
        assertEquals(AccountsView(ALICE, listOf(AccountRow.reauthRequired(BOB.id, BOB.handle))), listed())
        // It stays listed on every read until it is removed.
        assertEquals(AccountsView(ALICE, listOf(AccountRow.reauthRequired(BOB.id, BOB.handle))), listed())
        assertTrue(gateway.signOutCalls.isEmpty())
    }

    @Test
    fun changesNothingWhileACredentialCannotBeChecked() = runTest(dispatcher) {
        acceptAll()
        gateway.unanswered(SYNTHETIC_CREDENTIAL_B)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        val before = persistence.bytes!!.copyOf()
        assertEquals(SwitchResult.Unavailable, sessions.switchTo(BOB.id))
        assertEquals(AccountsListing.Unavailable(currentRefused = false), sessions.listAccounts())
        assertTrue(before.contentEquals(persistence.bytes!!))
    }

    @Test
    fun answersTheListUnavailableWhenTheCurrentCheckGoesUnanswered() = runTest(dispatcher) {
        acceptAll()
        gateway.unanswered(SYNTHETIC_CREDENTIAL_A)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        assertEquals(AccountsListing.Unavailable(currentRefused = false), sessions.listAccounts())
    }

    // Ruling 3: a refused current account leaves the list silently; the others stay listed.
    @Test
    fun reportsARefusedCurrentAccountAsSignedOutAndStillListsTheOthers() = runTest(dispatcher) {
        acceptAll()
        gateway.refuses(SYNTHETIC_CREDENTIAL_A)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        assertEquals(AccountsListing.Listed(AccountsView(null, listOf(AccountRow.ready(BOB))), true), sessions.listAccounts())
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, ALICE.id)), gateway.signOutCalls)
        assertTrue(snapshot().records.none { it.accountId == ALICE.id })
    }

    // Ruling 3 holds even when another check then goes unanswered: the refused current
    // credential is committed as a pending sign-out and tried at once, and the read fails.
    @Test
    fun appliesRulingThreeToARefusedCurrentAccountWhenAnotherCheckGoesUnanswered() = runTest(dispatcher) {
        gateway.refuses(SYNTHETIC_CREDENTIAL_A)
        gateway.unanswered(SYNTHETIC_CREDENTIAL_B)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        assertEquals(AccountsListing.Unavailable(currentRefused = true), sessions.listAccounts())
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, ALICE.id)), gateway.signOutCalls)
        assertNull(snapshot().current)
        assertTrue(snapshot().records.none { it.accountId == ALICE.id })
        // The unanswered account is untouched.
        assertEquals(listOf(BOB.id), othersIds())
    }

    @Test
    fun keepsTheRefusedCurrentCredentialPendingWhenItsSignOutIsUnconfirmedAndAnotherCheckGoesUnanswered() =
        runTest(dispatcher) {
            gateway.refuses(SYNTHETIC_CREDENTIAL_A)
            gateway.unanswered(SYNTHETIC_CREDENTIAL_B)
            gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_A, UNAVAILABLE)
            seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
            assertEquals(AccountsListing.Unavailable(currentRefused = true), sessions.listAccounts())
            assertNull(snapshot().current)
            assertEquals(listOf(ALICE.id), snapshot().pending.map { it.accountId })
            assertEquals(PublicSessionState.SIGNED_OUT, CredentialStore.readPublic(persistence.bytes, dispatcher))
        }

    @Test
    fun keepsARefusedCurrentCredentialHiddenUntilItsSignOutIsConfirmed() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_A, SignOutAnswer.Thrown, SignOutAnswer.Status(401, "AUTH_UNAUTHENTICATED"))
        sessions.refuseCurrent(ALICE.id)
        assertNull(snapshot().current)
        assertEquals(1, snapshot().pending.size)
        assertEquals(0, sessions.retryPendingSignOuts())
        assertTrue(snapshot().records.isEmpty())
    }

    @Test
    fun ignoresARefusalForAnAccountThatIsNoLongerCurrent() = runTest(dispatcher) {
        seed(grant(BOB, SYNTHETIC_CREDENTIAL_B))
        sessions.refuseCurrent(ALICE.id)
        assertEquals(BOB.id, snapshot().current!!.accountId)
        assertTrue(gateway.signOutCalls.isEmpty())
    }

    @Test
    fun updatesStoredPublicProfilesFromTheChecks() = runTest(dispatcher) {
        val renamed = ALICE.copy(displayName = "新名字")
        gateway.accepts(SYNTHETIC_CREDENTIAL_A, renamed)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        listed()
        assertEquals(renamed, CredentialStore.readPublic(persistence.bytes, dispatcher).currentProfile)
    }

    // --- removing accounts and signing every account out (B14, B15) ---

    @Test
    fun signsARemovedAccountOutOnTheBackendNamingThatAccount() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        assertEquals(RemoveResult.REMOVED, sessions.remove(BOB.id))
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_B, BOB.id)), gateway.signOutCalls)
        assertTrue(othersIds().isEmpty())
        assertEquals(ALICE.id, snapshot().current!!.accountId)
    }

    @Test
    fun dropsAnAccountWhoseCredentialIsAlreadyEndedAndKeepsOneWhoseSignOutIsUnconfirmed() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(CAROL, SYNTHETIC_CREDENTIAL_C))
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_B, UNAUTHENTICATED)
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_C, UNAVAILABLE)
        assertEquals(RemoveResult.REMOVED, sessions.remove(BOB.id))
        assertEquals(RemoveResult.FAILED, sessions.remove(CAROL.id))
        assertEquals(listOf(CAROL.id), othersIds())
    }

    @Test
    fun removesTheAccountsHiddenCredentialsTooKeepingOnlyAnUnconfirmedOne() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        store.serialized { commit(snapshot.adding(seal(BOB, credential(SYNTHETIC_CREDENTIAL_E), CredentialRole.PENDING_SIGN_OUT))) }
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_E, UNAVAILABLE)
        assertEquals(RemoveResult.REMOVED, sessions.remove(BOB.id))
        assertEquals(listOf(BOB.id), snapshot().pending.map { it.accountId })
        assertTrue(othersIds().isEmpty())
    }

    @Test
    fun answersNotFoundForAnAccountThatIsNotHeld() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        assertEquals(RemoveResult.NOT_FOUND, sessions.remove(BOB.id))
        assertEquals(RemoveResult.NOT_FOUND, sessions.remove(ALICE.id))
        assertTrue(gateway.signOutCalls.isEmpty())
    }

    @Test
    fun signsEveryHeldAccountOutEachWithItsOwnAssertion() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(CAROL, SYNTHETIC_CREDENTIAL_C))
        assertEquals(SignOutAllResult(true, emptyList()), sessions.signOutAll())
        // Native (ruling 7): the current credential is asserted too (the Web sends none).
        assertEquals(
            listOf(
                FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, ALICE.id),
                FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_B, BOB.id),
                FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_C, CAROL.id),
            ),
            gateway.signOutCalls,
        )
        assertTrue(snapshot().records.isEmpty())
    }

    @Test
    fun keepsExactlyTheCredentialsWhoseSignOutCouldNotBeConfirmed() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(CAROL, SYNTHETIC_CREDENTIAL_C))
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_C, SignOutAnswer.Thrown)
        assertEquals(SignOutAllResult(true, listOf(HeldAccountName(CAROL.id, CAROL.handle))), sessions.signOutAll())
        assertNull(snapshot().current)
        assertEquals(listOf(CAROL.id), othersIds())
    }

    @Test
    fun saysWhenTheCurrentCredentialCouldNotBeSignedOutAndStaysCurrent() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_A, UNAVAILABLE)
        assertEquals(SignOutAllResult(false, emptyList()), sessions.signOutAll())
        assertEquals(ALICE.id, snapshot().current!!.accountId)
        assertTrue(othersIds().isEmpty())
    }

    @Test
    fun countsADeviceWithNoCurrentAccountAsCleared() = runTest(dispatcher) {
        seed(null, grant(BOB, SYNTHETIC_CREDENTIAL_B))
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_B, UNAVAILABLE)
        assertEquals(SignOutAllResult(true, listOf(HeldAccountName(BOB.id, BOB.handle))), sessions.signOutAll())
    }

    // --- an unwritable store (B09, ruling 7): documented results, no lost live session ---

    @Test
    fun signsAFreshGrantOutAgainWhenTheStoreCannotBeWritten() = runTest(dispatcher) {
        acceptAll()
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        val before = persistence.bytes!!.copyOf()
        persistence.failWrites = true
        assertEquals(SignInCompletion.StoreUnavailable, sessions.completeSignIn(grant(BOB, SYNTHETIC_CREDENTIAL_B), SignInKind.ADD))
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_B, BOB.id)), gateway.signOutCalls)
        assertEquals(ALICE.id, snapshot().current!!.accountId)
        assertTrue(snapshot().others.isEmpty())
        assertTrue(before.contentEquals(persistence.bytes!!))
    }

    @Test
    fun signsAFreshGrantOutAgainWhenTheStoreCannotBeRead() = runTest(dispatcher) {
        persistence.failReads = true
        assertEquals(SignInCompletion.StoreUnavailable, sessions.completeSignIn(grant(ALICE, SYNTHETIC_CREDENTIAL_A), SignInKind.ORDINARY))
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, ALICE.id)), gateway.signOutCalls)
    }

    // The fourth session's sign-out was already tried once; it is not sent twice.
    @Test
    fun answersStoreUnavailableWhenAnUnconfirmedFourthSessionCannotBeKeptHidden() = runTest(dispatcher) {
        acceptAll()
        seed(grant(CAROL, SYNTHETIC_CREDENTIAL_C), grant(BOB, SYNTHETIC_CREDENTIAL_B), grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_D, UNAVAILABLE)
        persistence.failWrites = true
        assertEquals(SignInCompletion.StoreUnavailable, sessions.completeSignIn(grant(DAVE, SYNTHETIC_CREDENTIAL_D), SignInKind.ADD))
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_D, DAVE.id)), gateway.signOutCalls)
        assertTrue(snapshot().pending.isEmpty())
    }

    @Test
    fun keepsTheRowWhenARemovalCannotBeWritten() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        persistence.failWrites = true
        assertEquals(RemoveResult.FAILED, sessions.remove(BOB.id))
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_B, BOB.id)), gateway.signOutCalls)
        assertEquals(listOf(BOB.id), othersIds())
        // Once the store is writable again the retry ends with 401 and removes it.
        persistence.failWrites = false
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_B, UNAUTHENTICATED)
        assertEquals(RemoveResult.REMOVED, sessions.remove(BOB.id))
        assertTrue(othersIds().isEmpty())
    }

    @Test
    fun answersFailedWhenTheSignOutOfTheCurrentAccountCannotBeWritten() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        persistence.failWrites = true
        assertEquals(SignOutCurrentResult.FAILED, sessions.signOutCurrent(ALICE.id))
        assertEquals(ALICE.id, snapshot().current!!.accountId)
    }

    @Test
    fun keepsListingCredentialsWhoseDeletionCannotBeWrittenInSignOutAll() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        persistence.failWrites = true
        assertEquals(SignOutAllResult(false, listOf(HeldAccountName(BOB.id, BOB.handle))), sessions.signOutAll())
        assertEquals(ALICE.id, snapshot().current!!.accountId)
        assertEquals(listOf(BOB.id), othersIds())
    }

    // --- ruling 25: the factor change's new session ---

    @Test
    fun replacesTheCurrentCredentialAtomicallyAfterAFactorChange() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        assertEquals(ReplaceResult.REPLACED, sessions.replaceCredential(grant(ALICE, SYNTHETIC_CREDENTIAL_E)))
        assertEquals(SYNTHETIC_CREDENTIAL_E, sessions.currentCredential()!!.second.value)
        assertEquals(listOf(BOB.id), othersIds())
        // No sign-out: the Backend revoked the old session itself.
        assertTrue(gateway.signOutCalls.isEmpty())
        assertEquals(ReplaceResult.NOT_CURRENT, sessions.replaceCredential(grant(BOB, SYNTHETIC_CREDENTIAL_F)))
        // The grant for an account that is no longer current is signed out, asserted, not left live.
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_F, BOB.id)), gateway.signOutCalls)
        assertEquals(SYNTHETIC_CREDENTIAL_E, sessions.currentCredential()!!.second.value)
    }

    @Test
    fun retriesAFailedCommitOfTheRotatedCredentialOnce() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        val writes = persistence.writes
        persistence.failNextWrites = 1
        assertEquals(ReplaceResult.REPLACED, sessions.replaceCredential(grant(ALICE, SYNTHETIC_CREDENTIAL_E)))
        assertEquals(writes + 1, persistence.writes)
        assertEquals(SYNTHETIC_CREDENTIAL_E, sessions.currentCredential()!!.second.value)
        assertEquals(listOf(BOB.id), othersIds())
        assertTrue(gateway.signOutCalls.isEmpty())
    }

    // Ruling 25 with an unwritable store: the grant is signed out again (asserted, ruling 7) and
    // the old, already revoked credential is not restored as a working session.
    @Test
    fun signsTheRotatedGrantOutWhenItsCommitFailsTwice() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        val before = persistence.bytes!!.copyOf()
        persistence.failNextWrites = 2
        assertEquals(ReplaceResult.STORE_UNAVAILABLE, sessions.replaceCredential(grant(ALICE, SYNTHETIC_CREDENTIAL_E)))
        assertEquals(0, persistence.failNextWrites)
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_E, ALICE.id)), gateway.signOutCalls)
        assertTrue(before.contentEquals(persistence.bytes!!))
        assertEquals(SYNTHETIC_CREDENTIAL_A, sessions.currentCredential()!!.second.value)
        // The next identity check refuses the revoked credential and ruling 3 removes it.
        gateway.refuses(SYNTHETIC_CREDENTIAL_A)
        gateway.accepts(SYNTHETIC_CREDENTIAL_B, BOB)
        assertEquals(AccountsListing.Listed(AccountsView(null, listOf(AccountRow.ready(BOB))), true), sessions.listAccounts())
        assertTrue(snapshot().records.none { it.accountId == ALICE.id })
    }

    @Test
    fun signsTheRotatedGrantOutWhenTheStoreCannotBeRead() = runTest(dispatcher) {
        persistence.failReads = true
        assertEquals(ReplaceResult.STORE_UNAVAILABLE, sessions.replaceCredential(grant(ALICE, SYNTHETIC_CREDENTIAL_E)))
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_E, ALICE.id)), gateway.signOutCalls)
    }

    // --- credentials that can never be opened (A2b C1) ---

    // A lost and regenerated Keystore key: no stored credential opens. They can be neither
    // presented nor signed out, so they are discarded locally and nothing is sent for them; the
    // app is a guest, and signing in, adding and signing out work again.
    @Test
    fun discardsCredentialsThatCanNeverBeOpenedAndWorksAgainAfterwards() = runTest(dispatcher) {
        acceptAll()
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        cipher.loseKey()
        assertNull(sessions.currentCredential())
        assertNull(snapshot().current)
        // 切换账号: the unreadable other leaves the list as well; nothing reached the Backend.
        assertEquals(AccountsListing.Listed(AccountsView(null, emptyList()), currentRefused = false), sessions.listAccounts())
        assertTrue(snapshot().records.isEmpty())
        assertTrue(gateway.identityCalls.isEmpty())
        assertTrue(gateway.signOutCalls.isEmpty())

        assertEquals(SignInCompletion.SignedIn(CAROL, null), sessions.completeSignIn(grant(CAROL, SYNTHETIC_CREDENTIAL_C), SignInKind.ORDINARY))
        assertIs<AddAdmission.Admitted>(sessions.admitAddition())
        assertEquals(SignInCompletion.SignedIn(DAVE, CAROL.id), sessions.completeSignIn(grant(DAVE, SYNTHETIC_CREDENTIAL_D), SignInKind.ADD))
        assertEquals(AccountsView(DAVE, listOf(AccountRow.ready(CAROL))), listed())
        assertEquals(SignOutCurrentResult.SIGNED_OUT, sessions.signOutCurrent(DAVE.id))
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_D, DAVE.id)), gateway.signOutCalls)
        assertEquals(listOf(CAROL.id), snapshot().others.map { it.accountId })
    }

    @Test
    fun signsOutAnUnreadableCurrentAccountLocally() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        cipher.loseKey()
        assertEquals(SignOutCurrentResult.SIGNED_OUT, sessions.signOutCurrent(ALICE.id))
        assertTrue(gateway.signOutCalls.isEmpty())
        assertTrue(snapshot().records.isEmpty())
    }

    @Test
    fun dropsUnreadablePendingSignOutsAndOthersInSignOutAll() = runTest(dispatcher) {
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A), grant(BOB, SYNTHETIC_CREDENTIAL_B))
        store.serialized { commit(snapshot.asPending(snapshot.others.single().entryId)) }
        cipher.loseKey()
        assertEquals(0, sessions.retryPendingSignOuts())
        val result = sessions.signOutAll()
        assertTrue(result.currentCleared)
        assertTrue(result.remaining.isEmpty())
        assertTrue(gateway.signOutCalls.isEmpty())
        assertTrue(snapshot().records.isEmpty())
    }

    // --- ruling 3 when its move cannot be written (A2b C5) ---

    // The Backend refused the current account but its move to a pending sign-out could not be
    // written. The next sign-in still treats it as a pending sign-out: it is signed out, never
    // listed as another account.
    @Test
    fun treatsARefusedCurrentAccountAsPendingWhenItsMoveCouldNotBeWritten() = runTest(dispatcher) {
        gateway.accepts(SYNTHETIC_CREDENTIAL_B, BOB)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        persistence.failWrites = true
        assertFailsWith<CredentialStoreException> { sessions.refuseCurrent(ALICE.id) }
        persistence.failWrites = false
        assertEquals(SignInCompletion.SignedIn(BOB, null), sessions.completeSignIn(grant(BOB, SYNTHETIC_CREDENTIAL_B), SignInKind.ORDINARY))
        assertEquals(listOf(FakeGateway.SignOutCall(SYNTHETIC_CREDENTIAL_A, ALICE.id)), gateway.signOutCalls)
        assertEquals(AccountsView(BOB, emptyList()), listed())
        assertTrue(snapshot().records.none { it.accountId == ALICE.id })
    }

    @Test
    fun keepsAnUnconfirmedRefusedCredentialHiddenAfterTheNextSignIn() = runTest(dispatcher) {
        gateway.accepts(SYNTHETIC_CREDENTIAL_B, BOB)
        gateway.signOutAnswers(SYNTHETIC_CREDENTIAL_A, UNAVAILABLE, UNAVAILABLE)
        seed(grant(ALICE, SYNTHETIC_CREDENTIAL_A))
        persistence.failWrites = true
        assertFailsWith<CredentialStoreException> { sessions.refuseCurrent(ALICE.id) }
        persistence.failWrites = false
        sessions.completeSignIn(grant(BOB, SYNTHETIC_CREDENTIAL_B), SignInKind.ORDINARY)
        assertEquals(listOf(ALICE.id), snapshot().pending.map { it.accountId })
        assertTrue(snapshot().others.isEmpty())
        assertEquals(AccountsView(BOB, emptyList()), listed())
    }
}
