package com.artvenn.app.settings

import com.artvenn.app.catalog.modelScope
import com.artvenn.app.data.AuthResult
import com.artvenn.app.data.CommandFailure
import com.artvenn.app.data.CommandMessage
import com.artvenn.app.data.ProofReply
import com.artvenn.app.data.SecurityRead
import com.artvenn.app.shell.SettingsChild
import com.artvenn.model.AuthorPrivacy
import com.artvenn.model.ListPrivacy
import com.artvenn.reading.account.AccountRow
import com.artvenn.reading.account.AccountRowState
import com.artvenn.reading.account.AccountsListing
import com.artvenn.reading.account.AuthAnswer
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.FactorAction
import com.artvenn.reading.account.FactorState
import com.artvenn.reading.account.FactorStep
import com.artvenn.reading.account.FactorSuccess
import com.artvenn.reading.account.HeldAccountName
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.account.RemoveResult
import com.artvenn.reading.account.ReplaceResult
import com.artvenn.reading.account.SecurityMessage
import com.artvenn.reading.account.SignOutAllDecision
import com.artvenn.reading.account.SignOutCurrentResult
import com.artvenn.reading.account.SwitchResult
import com.artvenn.reading.social.PrivacyList
import com.artvenn.reading.social.PrivacyStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The account part of Settings (A2b B11 to B16, B27 to B29, B33), with profile-settings.tsx,
 * account-switcher.tsx and account-security.tsx as the oracle.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountSettingsViewModelTest {
    private val sources = FakeAccountSettingsSources()

    /** A wall clock on the test scheduler (cooldowns compare with it). */
    private fun TestScope.model() = AccountSettingsViewModel(sources, modelScope()) { BASE_TIME + testScheduler.currentTime }

    private fun TestScope.settled(model: AccountSettingsViewModel): AccountSettingsState {
        runCurrent()
        return model.state.value
    }

    // ---------------------------------------------------------------------------------------
    // The account (B28)

    @Test
    fun aGuestHasNoAccountAndShowsTheSignInRow() = runTest {
        sources.identity.value = identity(null, IdentityStatus.GUEST)
        val model = model()
        val access = settled(model).access
        assertNull(access.accountId)
        assertFalse(access.pending)
        assertNull(access.problem)
        assertFalse(access.ownProfile)
        assertEquals(0, sources.profileReads.get())
    }

    @Test
    fun aCheckIsPendingAnUnansweredOneIsTheSessionProblemAndRetryChecksAgain() = runTest {
        sources.identity.value = identity(OWNER_ID, IdentityStatus.CHECKING)
        val model = model()
        assertTrue(settled(model).access.pending)
        sources.identity.value = identity(OWNER_ID, IdentityStatus.UNAVAILABLE)
        val access = settled(model).access
        assertFalse(access.pending)
        assertEquals(AccountProblem.SESSION, access.problem)
        model.retryAccount()
        advanceUntilIdle()
        assertEquals(1, sources.checks.get())
        sources.identity.value = identity(OWNER_ID, IdentityStatus.CONFIRMED, sequence = 2)
        advanceUntilIdle()
        assertTrue(settled(model).access.ownProfile)
    }

    @Test
    fun aConfirmedAccountReadsItsOwnProfileAndAFailedOrForeignReadIsTheProfileProblem() = runTest {
        sources.profiles.clear()
        sources.profiles += Result.failure(IllegalStateException("synthetic"))
        sources.profiles += Result.success(ownProfile(owner = false))
        sources.profiles += Result.success(ownProfile())
        val model = model()
        advanceUntilIdle()
        assertEquals(AccountProblem.PROFILE, settled(model).access.problem)
        model.retryAccount()
        advanceUntilIdle()
        assertEquals("not the owner", AccountProblem.PROFILE, settled(model).access.problem)
        model.retryAccount()
        advanceUntilIdle()
        val access = settled(model).access
        assertNull(access.problem)
        assertEquals(OWNER_ID, access.owner?.id)
        assertEquals(3, sources.profileReads.get())
        // The draft opens on the profile's privacy.
        assertEquals(ListPrivacy.PUBLIC, settled(model).privacy.value(PrivacyList.FOLLOWING))
        assertEquals(ListPrivacy.PRIVATE, settled(model).privacy.value(PrivacyList.FOLLOWERS))
    }

    @Test
    fun aSameAccountRecheckKeepsTheOwnerAndReadsNothingAgain() = runTest {
        val model = model()
        advanceUntilIdle()
        sources.identity.value = identity(OWNER_ID, IdentityStatus.CHECKING, sequence = 2)
        assertTrue(settled(model).access.pending)
        assertTrue("the owner stays shown", settled(model).access.ownProfile)
        sources.identity.value = identity(OWNER_ID, IdentityStatus.CONFIRMED, sequence = 2)
        advanceUntilIdle()
        assertEquals(1, sources.profileReads.get())
        assertFalse(settled(model).access.pending)
    }

    @Test
    fun anAccountChangeResetsThePrivateStateAndLeavesAPrivatePage() = runTest {
        val model = model()
        advanceUntilIdle()
        model.onPageShown(SettingsChild.PRIVACY)
        model.choosePrivacy(PrivacyList.LIKES, ListPrivacy.PRIVATE)
        assertTrue(settled(model).privacy.dirty)
        sources.identity.value = identity(null, IdentityStatus.GUEST, sequence = 2)
        val state = settled(model)
        assertFalse(state.privacy.dirty)
        assertNull(state.privacy.accountId)
        assertTrue(state.rootRequested)
        assertFalse(state.access.ownProfile)
        model.rootHandled()
        assertFalse(settled(model).rootRequested)
    }

    @Test
    fun aGuestWhoSignsInFromAPrivatePageStaysOnIt() = runTest {
        sources.identity.value = identity(null, IdentityStatus.GUEST)
        val model = model()
        advanceUntilIdle()
        model.onPageShown(SettingsChild.PRIVACY)
        sources.identity.value = identity(OWNER_ID, IdentityStatus.CHECKING, sequence = 2)
        advanceUntilIdle()
        assertFalse(settled(model).rootRequested)
        sources.identity.value = identity(OWNER_ID, IdentityStatus.CONFIRMED, sequence = 2)
        advanceUntilIdle()
        assertTrue(settled(model).access.ownProfile)
        assertEquals(OWNER_ID, settled(model).privacy.accountId)
    }

    @Test
    fun anAccountChangeOnTheAccountsPageStaysThere() = runTest {
        sources.listings += AccountsListing.Listed(view(null), currentRefused = true)
        val model = model()
        advanceUntilIdle()
        model.onPageShown(SettingsChild.ACCOUNTS)
        sources.identity.value = identity(null, IdentityStatus.GUEST, sequence = 2)
        advanceUntilIdle()
        assertFalse(settled(model).rootRequested)
    }

    // ---------------------------------------------------------------------------------------
    // 列表隐私 (B29)

    @Test
    fun privacySavesAllFourValuesThenShowsSavedAndBumpsTheRevision() = runTest {
        val model = model()
        advanceUntilIdle()
        assertEquals(PrivacyStatus.NONE, settled(model).privacy.status)
        model.choosePrivacy(PrivacyList.FAVORITES, ListPrivacy.PUBLIC)
        assertEquals(PrivacyStatus.UNSAVED, settled(model).privacy.status)
        assertTrue("the draft is unfinished work", UnfinishedWork.PRIVACY in settled(model).unfinishedWork)
        sources.privacyGate = CompletableDeferred()
        model.savePrivacy()
        runCurrent()
        assertTrue(settled(model).mutationBusy)
        assertTrue("blocked while saving", settled(model).blocked)
        model.choosePrivacy(PrivacyList.LIKES, ListPrivacy.PRIVATE)
        assertEquals("selects are disabled while saving", ListPrivacy.PUBLIC, settled(model).privacy.value(PrivacyList.LIKES))
        sources.privacyGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(AuthorPrivacy(ListPrivacy.PUBLIC, ListPrivacy.PRIVATE, ListPrivacy.PUBLIC, ListPrivacy.PUBLIC)), sources.privacyWrites.toList())
        val state = settled(model)
        assertEquals(PrivacyStatus.SAVED, state.privacy.status)
        assertFalse(state.privacy.dirty)
        assertFalse(state.mutationBusy)
        assertEquals(1, sources.revisions.get())
        // A later change clears 隐私设置已保存.
        model.choosePrivacy(PrivacyList.LIKES, ListPrivacy.PRIVATE)
        assertEquals(PrivacyStatus.UNSAVED, settled(model).privacy.status)
    }

    @Test
    fun aFailedPrivacySaveKeepsTheDraftAndItsMessage() = runTest {
        sources.privacyFailure = CommandFailure(CommandMessage.CONFLICT, 409, "synthetic conflict")
        val model = model()
        advanceUntilIdle()
        model.choosePrivacy(PrivacyList.FOLLOWING, ListPrivacy.PRIVATE)
        model.savePrivacy()
        advanceUntilIdle()
        val privacy = settled(model).privacy
        assertTrue(privacy.dirty)
        assertEquals(CommandMessage.CONFLICT, (privacy.failure as CommandFailure).kind)
        assertEquals(0, sources.revisions.get())
        assertFalse(settled(model).mutationBusy)
    }

    // ---------------------------------------------------------------------------------------
    // 已屏蔽账户 (B27)

    @Test
    fun blocksLoadWhenThePageShowsAndPageWithoutDuplicates() = runTest {
        sources.blockPages += Result.success(blocksPage(3, 1, blocked(1), blocked(2)))
        sources.blockPages += Result.success(blocksPage(3, 2, blocked(2), blocked(3)))
        val model = model()
        advanceUntilIdle()
        assertTrue("nothing is read before the page shows", sources.blockReads.isEmpty())
        model.onPageShown(SettingsChild.BLOCKS)
        advanceUntilIdle()
        assertEquals(listOf(1L), sources.blockReads.toList())
        assertTrue(settled(model).blocks.hasMore)
        model.loadMoreBlocks()
        advanceUntilIdle()
        val blocks = settled(model).blocks
        assertEquals(listOf(blocked(1), blocked(2), blocked(3)).map { it.id }, blocks.items.map { it.id })
        assertFalse(blocks.hasMore)
        // Returning to the page does not read again.
        model.onPageShown(null)
        model.onPageShown(SettingsChild.BLOCKS)
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L), sources.blockReads.toList())
    }

    @Test
    fun anEmptyListAndAFailedReadWithRetry() = runTest {
        sources.blockPages += Result.failure(CommandFailure(CommandMessage.FALLBACK, null))
        sources.blockPages += Result.success(blocksPage(0, 1))
        val model = model()
        advanceUntilIdle()
        model.onPageShown(SettingsChild.BLOCKS)
        advanceUntilIdle()
        assertEquals(BlocksErrorKind.READ, settled(model).blocks.error?.kind)
        assertFalse(settled(model).blocks.hasMore)
        model.retryBlocks()
        advanceUntilIdle()
        assertTrue(settled(model).blocks.empty)
        assertNull(settled(model).blocks.error)
    }

    @Test
    fun unblockRemovesTheRowBumpsTheRevisionAndReadsPageOneAgain() = runTest {
        sources.blockPages += Result.success(blocksPage(2, 1, blocked(1), blocked(2)))
        sources.blockPages += Result.success(blocksPage(1, 1, blocked(2)))
        val model = model()
        advanceUntilIdle()
        model.onPageShown(SettingsChild.BLOCKS)
        advanceUntilIdle()
        model.unblock(blocked(1).id)
        advanceUntilIdle()
        assertEquals(listOf(blocked(1).id), sources.unblocks.toList())
        assertEquals(listOf(1L, 1L), sources.blockReads.toList())
        assertEquals(1, sources.revisions.get())
        assertEquals(listOf(blocked(2).id), settled(model).blocks.items.map { it.id })
        assertFalse(settled(model).mutationBusy)
    }

    @Test
    fun anUnblockRefusedWith409ReadsAgainThenSaysTheBlockStays() = runTest {
        sources.blockPages += Result.success(blocksPage(1, 1, blocked(1)))
        sources.unblockFailure = CommandFailure(CommandMessage.CONFLICT, 409, "synthetic")
        val model = model()
        advanceUntilIdle()
        model.onPageShown(SettingsChild.BLOCKS)
        advanceUntilIdle()
        model.unblock(blocked(1).id)
        advanceUntilIdle()
        assertEquals(listOf(1L, 1L), sources.blockReads.toList())
        assertEquals(BlocksErrorKind.DELETED, settled(model).blocks.error?.kind)
        assertEquals(0, sources.revisions.get())

        sources.unblockFailure = CommandFailure(CommandMessage.GENERIC, 500)
        model.unblock(blocked(1).id)
        advanceUntilIdle()
        val error = settled(model).blocks.error
        assertEquals(BlocksErrorKind.UNBLOCK, error?.kind)
        assertEquals(CommandMessage.GENERIC, error?.failure?.kind)
    }

    // ---------------------------------------------------------------------------------------
    // 切换账号 (B11 to B15)

    private val ready = AccountRow.ready(otherAccount)
    private val stale = AccountRow.reauthRequired(THIRD_ID, "third")

    private fun TestScope.accountsModel(listing: AccountsListing = AccountsListing.Listed(view(ownerAccount, ready, stale), false)): AccountSettingsViewModel {
        sources.listings += listing
        val model = model()
        advanceUntilIdle()
        model.onPageShown(SettingsChild.ACCOUNTS)
        advanceUntilIdle()
        return model
    }

    @Test
    fun theAccountsPageChecksEveryHeldAccountEachTimeItShows() = runTest {
        sources.listings += AccountsListing.Unavailable(currentRefused = false)
        sources.listings += AccountsListing.Listed(view(ownerAccount, ready), false)
        val model = model()
        advanceUntilIdle()
        model.onPageShown(SettingsChild.ACCOUNTS)
        assertTrue("正在读取账户…", model.state.value.accounts.loading)
        advanceUntilIdle()
        assertTrue(settled(model).accounts.unavailable)
        assertNull(settled(model).accounts.view)
        model.retryAccounts()
        advanceUntilIdle()
        assertEquals(1, settled(model).accounts.view?.held?.minus(1))
        model.onPageShown(null)
        model.onPageShown(SettingsChild.ACCOUNTS)
        advanceUntilIdle()
        assertEquals(3, sources.listReads.get())
    }

    @Test
    fun aSwitchWithUnfinishedWorkConfirmsFirstAndThenDeparts() = runTest {
        sources.avatarSaving.value = true
        sources.switchResult = SwitchResult.Switched(otherAccount, OWNER_ID)
        val model = accountsModel()
        model.choosePrivacy(PrivacyList.LIKES, ListPrivacy.PRIVATE)
        model.requestSwitch(ready)
        val confirm = settled(model).accounts.confirming as AccountConfirm.Switch
        assertEquals(listOf(UnfinishedWork.AVATAR, UnfinishedWork.PRIVACY), confirm.work)
        assertTrue(sources.switches.isEmpty())
        assertTrue("actions are disabled while a panel is open", settled(model).accounts.disabled)
        model.confirmSwitch()
        advanceUntilIdle()
        assertEquals(listOf(OTHER_ID), sources.switches.toList())
        val accounts = settled(model).accounts
        assertTrue(accounts.departed)
        assertTrue("everything stays disabled until the reset", settled(model).blocked)
    }

    @Test
    fun aRefusedSwitchTargetBecomesReauthRequiredAndOtherFailuresChangeNothing() = runTest {
        sources.switchResult = SwitchResult.ReauthRequired
        val model = accountsModel()
        model.requestSwitch(ready)
        advanceUntilIdle()
        var accounts = settled(model).accounts
        assertEquals(AccountsError.Reauth("乙"), accounts.error)
        assertEquals(AccountRowState.REAUTH_REQUIRED, accounts.view?.others?.first { it.id == OTHER_ID }?.state)
        assertFalse(accounts.busy)

        sources.switchResult = SwitchResult.Unavailable
        model.requestSwitch(stale.copy(state = AccountRowState.READY))
        advanceUntilIdle()
        assertEquals(AccountsError.SwitchFailed, settled(model).accounts.error)

        sources.listings.clear()
        sources.listings += AccountsListing.Listed(view(ownerAccount), false)
        sources.switchResult = SwitchResult.NotFound
        model.requestSwitch(ready)
        advanceUntilIdle()
        accounts = settled(model).accounts
        assertEquals(AccountsError.NotFound, accounts.error)
        assertTrue("the list is read again", accounts.view!!.others.isEmpty())
    }

    @Test
    fun removeAlwaysConfirmsThenRemovesTheRowOrKeepsItOnFailure() = runTest {
        val model = accountsModel()
        model.requestRemove(stale)
        assertEquals(AccountConfirm.Remove(stale), settled(model).accounts.confirming)
        assertTrue(sources.removals.isEmpty())
        model.cancelConfirm()
        assertNull(settled(model).accounts.confirming)

        sources.removeResult = RemoveResult.FAILED
        model.requestRemove(stale)
        model.confirmRemove()
        advanceUntilIdle()
        var accounts = settled(model).accounts
        assertEquals(AccountsError.RemoveFailed, accounts.error)
        assertTrue(accounts.view!!.others.any { it.id == THIRD_ID })

        sources.removeResult = RemoveResult.REMOVED
        model.requestRemove(stale)
        model.confirmRemove()
        advanceUntilIdle()
        accounts = settled(model).accounts
        assertNull(accounts.error)
        assertEquals("@third", accounts.removed)
        assertFalse(accounts.view!!.others.any { it.id == THIRD_ID })
        assertEquals(listOf(THIRD_ID, THIRD_ID), sources.removals.toList())
    }

    @Test
    fun signOutAllConfirmsNamingTheWorkThenResetsOrStaysWithThePartialList() = runTest {
        val model = accountsModel()
        model.choosePrivacy(PrivacyList.LIKES, ListPrivacy.PRIVATE)
        model.requestSignOutAll()
        assertEquals(AccountConfirm.SignOutAll(listOf(UnfinishedWork.PRIVACY)), settled(model).accounts.confirming)

        val remaining = view(ownerAccount, ready)
        sources.signOutAllDecision = SignOutAllDecision.Stay(remaining)
        model.confirmSignOutAll()
        advanceUntilIdle()
        var accounts = settled(model).accounts
        assertEquals(AccountsError.Partial, accounts.error)
        assertEquals(remaining, accounts.view)
        assertNull(accounts.confirming)

        sources.signOutAllDecision = null
        model.requestSignOutAll()
        model.confirmSignOutAll()
        advanceUntilIdle()
        assertEquals(AccountsError.SignOutUnconfirmed, settled(model).accounts.error)

        sources.signOutAllDecision = SignOutAllDecision.ResetSignedOut(null)
        model.requestSignOutAll()
        model.confirmSignOutAll()
        advanceUntilIdle()
        accounts = settled(model).accounts
        assertTrue(accounts.departed)
        assertEquals(3, sources.signOutAllShown.size)
        assertEquals("the shown list decides the partial copy", view(ownerAccount, ready, stale), sources.signOutAllShown.first())
    }

    @Test
    fun addOpensTheSignInLayerAtOnceOrAfterTheUnfinishedWorkPanel() = runTest {
        val model = accountsModel()
        assertTrue(model.requestAdd(null))
        model.choosePrivacy(PrivacyList.LIKES, ListPrivacy.PRIVATE)
        assertFalse(model.requestAdd(stale))
        assertEquals(AccountConfirm.Add(stale, listOf(UnfinishedWork.PRIVACY)), settled(model).accounts.confirming)
        assertTrue(model.confirmAdd())
        assertNull(settled(model).accounts.confirming)
        assertFalse("no panel to confirm", model.confirmAdd())
    }

    @Test
    fun heldCountsTheCurrentAndReadyAccountsOnly() {
        val two = view(ownerAccount, AccountRow.ready(otherAccount), AccountRow.reauthRequired(THIRD_ID, "third"))
        assertEquals(2, two.held)
        assertFalse(two.full)
        val three = view(ownerAccount, AccountRow.ready(otherAccount), AccountRow.ready(otherAccount.copy(id = THIRD_ID, handle = "third")))
        assertTrue(three.full)
        assertEquals(0, view(null).held)
        // A partial result leaves the accounts still held, named as the page showed them.
        val left = com.artvenn.reading.account.AccountsView.remainingAfterSignOut(two, currentCleared = true, remaining = listOf(HeldAccountName(OTHER_ID, "other")))
        assertNull(left.current)
        assertEquals(listOf("乙"), left.others.map { it.name })
    }

    // ---------------------------------------------------------------------------------------
    // 账号与安全 (B16, B33)

    private fun TestScope.securityModel(): AccountSettingsViewModel {
        val model = model()
        runCurrent()
        model.onPageShown(SettingsChild.SECURITY)
        runCurrent()
        return model
    }

    @Test
    fun theSecurityPageReadsTheAccountAndUsesItOnlyForTheShownAccount() = runTest {
        sources.securityReads.clear()
        sources.securityReads += SecurityRead.Account(securityAccount(userId = OTHER_ID))
        sources.securityReads += SecurityRead.Thrown
        sources.securityReads += SecurityRead.NotOpen
        val model = securityModel()
        assertEquals(SecurityNote.NOT_OPEN, settled(model).security.note)
        model.retrySecurity()
        runCurrent()
        assertEquals(SecurityNote.THROWN, settled(model).security.note)
        model.retrySecurity()
        runCurrent()
        assertEquals(SecurityNote.NOT_OPEN, settled(model).security.note)
        assertNull(settled(model).security.account)
        // 退出登录 waits for an account answer.
        model.signOut()
        runCurrent()
        assertTrue(sources.signOuts.isEmpty())
    }

    @Test
    fun linkProvesWithTheOtherChannelThenSendsTheNewContactsCodeThenCompletes() = runTest {
        sources.completes += applied(securityAccount(phone = factor(FactorState.VERIFIED, true, "138****0000", 1)))
        val model = securityModel()
        // The phone is unbound: 绑定 proves with the usable email, sent at once.
        assertTrue(model.beginFactor(FactorAction.LINK, AuthChannel.PHONE))
        runCurrent()
        assertEquals(listOf(AuthChannel.EMAIL), sources.proofCalls.toList())
        var security = settled(model).security
        assertEquals(FactorStep.PROOF, security.flow?.step)
        assertEquals(60, security.remainingSeconds)
        assertFalse(security.canSubmit)
        model.updateCode("12a3456789")
        assertEquals("123456", settled(model).security.code)
        assertTrue(settled(model).security.canSubmit)
        model.submitFactor()
        runCurrent()
        security = settled(model).security
        assertEquals(FactorStep.IDENTIFIER, security.flow?.step)
        assertEquals("", security.code)
        model.updateIdentifier("  13800000000 ")
        model.submitFactor()
        runCurrent()
        assertEquals(listOf(false to "13800000000"), sources.factorChallengeCalls.toList())
        security = settled(model).security
        assertEquals(FactorStep.FACTOR, security.flow?.step)
        assertEquals("n***@example.test", security.flow?.masked)
        model.updateCode("654321")
        model.submitFactor()
        runCurrent()
        security = settled(model).security
        assertNull(security.flow)
        assertEquals(SecuritySuccess(FactorSuccess.LINKED, AuthChannel.PHONE), security.success)
        assertEquals("138****0000", security.account?.phone?.masked)
    }

    @Test
    fun aReplaceProvesWithTheTargetAndRefusalsNeverOpenAFlow() = runTest {
        sources.securityReads.clear()
        sources.securityReads += SecurityRead.Account(
            securityAccount(email = factor(FactorState.VERIFIED, false, "m***@example.test", 3)),
        )
        val model = securityModel()
        assertFalse(model.beginFactor(FactorAction.REPLACE, AuthChannel.EMAIL))
        assertEquals(SecurityError.Flow(SecurityMessage.REPLACE_PROOF_UNAVAILABLE, AuthChannel.EMAIL), settled(model).security.error)
        assertFalse(model.beginFactor(FactorAction.UNLINK, AuthChannel.EMAIL))
        assertEquals(SecurityError.Flow(SecurityMessage.KEEP_ONE_FACTOR, AuthChannel.EMAIL), settled(model).security.error)
        assertNull(settled(model).security.flow)
        assertTrue(sources.proofCalls.isEmpty())
    }

    @Test
    fun theProofCooldownIsRememberedPerChannelAndFallsBackToSixtySeconds() = runTest {
        val model = securityModel()
        model.beginFactor(FactorAction.REPLACE, AuthChannel.EMAIL)
        runCurrent()
        assertEquals(1, sources.proofCalls.size)
        assertTrue(model.cancelFlow())
        // Within the cooldown a new flow on the same proof channel does not send again.
        model.beginFactor(FactorAction.REPLACE, AuthChannel.EMAIL)
        runCurrent()
        assertEquals(1, sources.proofCalls.size)
        assertTrue(settled(model).security.remainingSeconds in 1..60)
        model.resendCode()
        runCurrent()
        assertEquals("resend waits for the cooldown", 1, sources.proofCalls.size)
        advanceTimeBy(61_000)
        runCurrent()
        assertEquals(0, settled(model).security.remainingSeconds)
        model.resendCode()
        runCurrent()
        assertEquals(2, sources.proofCalls.size)
    }

    @Test
    fun restartReasonsDisableSubmitAndUseTheAndroidStaleVersionCopy() = runTest {
        sources.verifies.clear()
        sources.verifies += AuthResult.Failed(AuthAnswer.Status(409, "AUTH_STALE_VERSION"))
        val model = securityModel()
        model.beginFactor(FactorAction.REPLACE, AuthChannel.EMAIL)
        runCurrent()
        model.updateCode("123456")
        model.submitFactor()
        runCurrent()
        val security = settled(model).security
        assertTrue(security.restartRequired)
        assertEquals(SecurityError.Flow(SecurityMessage.STALE_VERSION), security.error)
        assertFalse(security.canSubmit)
        model.restartFlow()
        runCurrent()
        assertNull(settled(model).security.flow)
        assertEquals("the account is read again", 2, sources.securityCount.get())
    }

    @Test
    fun aThrownRequestShowsTheNetworkCopyAndAnOutcomeOtherThanReauthenticatedCannotContinue() = runTest {
        sources.verifies.clear()
        sources.verifies += AuthResult.Failed(AuthAnswer.Thrown)
        sources.verifies += AuthResult.Done(ProofReply("other", null))
        val model = securityModel()
        model.beginFactor(FactorAction.REPLACE, AuthChannel.EMAIL)
        runCurrent()
        model.updateCode("123456")
        model.submitFactor()
        runCurrent()
        assertEquals(SecurityError.Flow(SecurityMessage.NETWORK), settled(model).security.error)
        assertFalse(settled(model).security.restartRequired)
        model.submitFactor()
        runCurrent()
        assertEquals(SecurityError.Flow(SecurityMessage.PROOF_CANNOT_CONTINUE), settled(model).security.error)
    }

    @Test
    fun unlinkRunsInTheSameOperationAndAnUncertainAnswerIsRetriedWithTheSameKey() = runTest {
        sources.securityReads.clear()
        sources.securityReads += SecurityRead.Account(
            securityAccount(phone = factor(FactorState.VERIFIED, true, "138****0000", 4)),
        )
        sources.unlinks += AuthResult.Failed(AuthAnswer.Thrown)
        sources.unlinks += AuthResult.Failed(AuthAnswer.Status(503, null))
        sources.unlinks += applied(securityAccount())
        val model = securityModel()
        assertTrue(model.beginFactor(FactorAction.UNLINK, AuthChannel.PHONE))
        runCurrent()
        assertEquals("unlink proves with the other channel", listOf(AuthChannel.EMAIL), sources.proofCalls.toList())
        model.updateCode("123456")
        model.submitFactor()
        runCurrent()
        assertEquals(1, sources.verifyCalls.size)
        assertEquals(SecurityError.Flow(SecurityMessage.NETWORK), settled(model).security.error)
        assertTrue("the proof is kept for the exact retry", settled(model).security.flow!!.unlinkSent)
        assertTrue(settled(model).security.canSubmit)
        model.submitFactor()
        runCurrent()
        model.submitFactor()
        runCurrent()
        assertEquals("the used proof code is never verified again", 1, sources.verifyCalls.size)
        val keys = sources.factorCalls.map { it.key }
        assertEquals(3, keys.size)
        assertEquals("ruling 25: one key for the exact retries", 1, keys.toSet().size)
        assertEquals(SecuritySuccess(FactorSuccess.UNLINKED, AuthChannel.PHONE), settled(model).security.success)
        assertNull(settled(model).security.flow)
    }

    @Test
    fun aDefiniteUnlinkRefusalGoesBackToTheProofCode() = runTest {
        sources.securityReads.clear()
        sources.securityReads += SecurityRead.Account(
            securityAccount(phone = factor(FactorState.VERIFIED, true, "138****0000", 4)),
        )
        sources.unlinks += AuthResult.Failed(AuthAnswer.Status(409, "AUTH_LAST_FACTOR"))
        val model = securityModel()
        model.beginFactor(FactorAction.UNLINK, AuthChannel.PHONE)
        runCurrent()
        model.updateCode("123456")
        model.submitFactor()
        runCurrent()
        val security = settled(model).security
        assertEquals(SecurityError.Flow(SecurityMessage.LAST_FACTOR), security.error)
        assertFalse(security.flow!!.unlinkSent)
    }

    @Test
    fun completeKeepsItsKeyAfterAnUncertainAnswerOnlyForTheSamePayload() = runTest {
        sources.completes += AuthResult.Failed(AuthAnswer.TimedOut)
        sources.completes += AuthResult.Failed(AuthAnswer.TimedOut)
        sources.completes += AuthResult.Failed(AuthAnswer.Status(400, "AUTH_CODE_INVALID"))
        sources.completes += AuthResult.Failed(AuthAnswer.Status(400, "AUTH_CODE_INVALID"))
        val model = securityModel()
        model.beginFactor(FactorAction.REPLACE, AuthChannel.EMAIL)
        runCurrent()
        model.updateCode("111111")
        model.submitFactor()
        runCurrent()
        model.updateIdentifier("new@example.test")
        model.submitFactor()
        runCurrent()
        assertEquals(listOf(true to "new@example.test"), sources.factorChallengeCalls.toList())
        model.updateCode("222222")
        model.submitFactor()
        runCurrent()
        model.submitFactor()
        runCurrent()
        model.updateCode("333333")
        model.submitFactor()
        runCurrent()
        model.submitFactor()
        runCurrent()
        val keys = sources.factorCalls.map { it.key }
        assertEquals(4, keys.size)
        assertEquals("the same payload reuses its key", keys[0], keys[1])
        assertNotEquals("another code mints a new key", keys[1], keys[2])
        assertNotEquals("a definite answer releases the key", keys[2], keys[3])
        assertEquals(SecurityError.Flow(SecurityMessage.CODE_INVALID), settled(model).security.error)
    }

    @Test
    fun aRotatedSessionThatCannotBeStoredAsksToSignInAgain() = runTest {
        sources.completes += applied(replaced = ReplaceResult.STORE_UNAVAILABLE)
        val model = securityModel()
        model.beginFactor(FactorAction.REPLACE, AuthChannel.EMAIL)
        runCurrent()
        model.updateCode("111111")
        model.submitFactor()
        runCurrent()
        model.updateIdentifier("new@example.test")
        model.submitFactor()
        runCurrent()
        model.updateCode("222222")
        model.submitFactor()
        runCurrent()
        val security = settled(model).security
        assertEquals(SecurityError.Flow(SecurityMessage.UNAUTHENTICATED), security.error)
        assertTrue(security.restartRequired)
        assertNull(security.success)
        assertEquals(1, sources.checks.get())
    }

    @Test
    fun anUnreadableAppliedAccountIsReadAgainElseTheChangeIsConfirmedWithoutRows() = runTest {
        sources.securityReads.clear()
        sources.securityReads += SecurityRead.Account(securityAccount())
        sources.securityReads += SecurityRead.Thrown
        sources.completes += applied(account = null)
        val model = securityModel()
        model.beginFactor(FactorAction.REPLACE, AuthChannel.EMAIL)
        runCurrent()
        model.updateCode("111111")
        model.submitFactor()
        runCurrent()
        model.updateIdentifier("new@example.test")
        model.submitFactor()
        runCurrent()
        model.updateCode("222222")
        model.submitFactor()
        runCurrent()
        val security = settled(model).security
        assertNull(security.flow)
        assertNull(security.account)
        assertEquals(SecurityNote.CHANGE_REREAD, security.note)
        assertNull(security.success)
    }

    @Test
    fun editIdentifierKeepsTheCooldownAndCancelEndsTheFlow() = runTest {
        val model = securityModel()
        model.beginFactor(FactorAction.REPLACE, AuthChannel.EMAIL)
        runCurrent()
        model.updateCode("111111")
        model.submitFactor()
        runCurrent()
        model.updateIdentifier("new@example.test")
        model.submitFactor()
        runCurrent()
        assertEquals(FactorStep.FACTOR, settled(model).security.flow?.step)
        model.editIdentifier()
        val security = settled(model).security
        assertEquals(FactorStep.IDENTIFIER, security.flow?.step)
        assertEquals("new@example.test", security.identifier)
        assertTrue("the factor cooldown still runs", security.remainingSeconds > 0)
        assertFalse(security.canSubmit)

        assertTrue(model.cancelFlow())
        assertNull(settled(model).security.flow)
    }

    @Test
    fun signOutIsAssertedWithTheShownAccountAndReportsMismatchAndFailure() = runTest {
        sources.signOutResult = SignOutCurrentResult.MISMATCH
        val model = securityModel()
        model.signOut()
        runCurrent()
        assertEquals(SecurityError.SignOutMismatch, settled(model).security.error)
        sources.signOutResult = SignOutCurrentResult.FAILED
        model.signOut()
        runCurrent()
        assertEquals(SecurityError.SignOutFailed, settled(model).security.error)
        sources.signOutResult = SignOutCurrentResult.SIGNED_OUT
        model.signOut()
        runCurrent()
        assertEquals(listOf(OWNER_ID, OWNER_ID, OWNER_ID), sources.signOuts.toList())
        assertTrue(settled(model).security.departed)
        assertTrue("busy until the reset", settled(model).security.busy)
        assertTrue(settled(model).blocked)
    }

    @Test
    fun leavingTheSecurityPagesEndsTheFlowAndTheNextVisitReadsAgain() = runTest {
        val model = securityModel()
        model.beginFactor(FactorAction.REPLACE, AuthChannel.EMAIL)
        runCurrent()
        model.onPageShown(SettingsChild.FACTOR)
        model.onPageShown(SettingsChild.SECURITY)
        assertEquals("factor and security share the page", 1, sources.securityCount.get())
        model.onPageShown(null)
        assertNull(settled(model).security.flow)
        model.onPageShown(SettingsChild.SECURITY)
        runCurrent()
        assertEquals(2, sources.securityCount.get())
    }

    // account-security.tsx trims the new contact with String.prototype.trim: every JS whitespace goes.
    @Test
    fun jsTrimStripsTheWholeJavaScriptWhitespaceSet() {
        val edges = "\u0009\u000A\u000B\u000C\u000D      " +
            "    　﻿"
        assertEquals("a　b", jsTrim(edges + "a　b" + edges))
        assertEquals("", jsTrim(edges))
        // Not JS whitespace: zero-width space and U+0085 stay.
        assertEquals("​a\u0085", jsTrim("​a\u0085"))
    }

    private companion object {
        const val BASE_TIME = 1_764_720_000_000L
    }
}
