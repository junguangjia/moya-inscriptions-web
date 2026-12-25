package com.artvenn.app.signin

import androidx.compose.ui.text.TextRange
import com.artvenn.app.data.AuthResult
import com.artvenn.app.data.VerifyReply
import com.artvenn.reading.account.AddAdmission
import com.artvenn.reading.account.AddRefusal
import com.artvenn.reading.account.AgreementSource
import com.artvenn.reading.account.AuthBuild
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.AuthProfileKind
import com.artvenn.reading.account.CapabilityState
import com.artvenn.reading.account.PasswordIdentifier
import com.artvenn.reading.account.SignInCompletion
import com.artvenn.reading.account.SignInField
import com.artvenn.reading.account.SignInKind
import com.artvenn.reading.account.SignInMessage
import com.artvenn.reading.account.SignInMethod
import com.artvenn.reading.account.SignInMode
import com.artvenn.reading.account.SignInOperation
import com.artvenn.reading.account.SignInRecovery
import com.artvenn.reading.account.SignInStep
import com.artvenn.reading.account.SignInSubtitle
import com.artvenn.reading.account.SignInTitle
import com.artvenn.reading.account.VerifyAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sign-in layer's flow (A2b B01 to B08), ported from apps/web/features/auth/auth-flow.test.tsx:
 * capabilities, validation order and placement, the operations and their outcomes, keys, the
 * countdown, locking, superseded answers, add mode (ruling 6) and the Development agreement.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SignInViewModelTest {
    private val sources = FakeSignInSources()
    private var keyCount = 0

    private fun TestScope.model(addAccount: Boolean = false, from: FakeSignInSources = sources): SignInViewModel {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        return SignInViewModel(
            sources = from,
            addAccount = addAccount,
            clock = { NOW + testScheduler.currentTime },
            newKey = { "00000000-0000-4000-8000-" + (++keyCount).toString().padStart(12, '0') },
            scope = scope,
        ).also { runCurrent() }
    }

    private val SignInViewModel.now: SignInUiState get() = state.value

    @Test
    fun capabilitiesLoadIntoTheIdentifierStepOnPasswordSignIn() = runTest {
        val gate = CompletableDeferred<Unit>()
        sources.capabilityGate = gate
        val model = model()
        assertEquals(CapabilityState.LOADING, model.now.capabilityState)
        assertFalse(model.now.primaryEnabled)
        gate.complete(Unit)
        runCurrent()
        val state = model.now
        assertEquals(CapabilityState.READY, state.capabilityState)
        assertEquals(SignInStep.IDENTIFIER, state.step)
        assertEquals(SignInMethod.PASSWORD, state.method)
        assertEquals(SignInTitle.SIGN_IN, state.title)
        assertEquals(SignInSubtitle.DEFAULT, state.subtitle)
        assertEquals(PrimaryLabel.SIGN_IN, state.primaryLabel)
        assertTrue(state.primaryEnabled)
    }

    @Test
    fun anUnreadableUnknownOrReleaseDevelopmentAnswerIsTheErrorStateWithRetry() = runTest {
        sources.capabilityAnswer = null
        val model = model()
        assertEquals(CapabilityState.ERROR, model.now.capabilityState)
        sources.capabilityAnswer = authCapabilities(profile = AuthProfileKind.UNKNOWN)
        model.retryCapabilities()
        runCurrent()
        assertEquals(CapabilityState.ERROR, model.now.capabilityState)
        // Ruling 26: a release build treats developmentOnly as a capability error.
        val release = FakeSignInSources(AuthBuild.RELEASE).apply { capabilityAnswer = authCapabilities(developmentOnly = true) }
        assertEquals(CapabilityState.ERROR, model(from = release).now.capabilityState)
        release.capabilityAnswer = authCapabilities(developmentOnly = false, registration = APPROVED)
        val ready = model(from = release)
        assertEquals(CapabilityState.READY, ready.now.capabilityState)
        sources.capabilityAnswer = authCapabilities()
        model.retryCapabilities()
        runCurrent()
        assertEquals(CapabilityState.READY, model.now.capabilityState)
    }

    @Test
    fun onlyTheNewestCapabilityAnswerCounts() = runTest {
        val first = CompletableDeferred<Unit>()
        sources.capabilityGate = first
        sources.capabilityAnswer = null
        val model = model()
        sources.capabilityGate = null
        sources.capabilityAnswer = authCapabilities()
        model.retryCapabilities()
        runCurrent()
        assertEquals(CapabilityState.READY, model.now.capabilityState)
        first.complete(Unit)
        runCurrent()
        // The older (failed) answer arrives late and is ignored.
        assertEquals(CapabilityState.READY, model.now.capabilityState)
    }

    @Test
    fun passwordSignInChecksTheIdentifierThenThePasswordWithoutTheCreationPolicy() = runTest {
        val model = model()
        model.updateIdentifier("not an email")
        model.submit()
        assertEquals(SignInMessage.ENTER_VALID_EMAIL, model.now.feedback?.message)
        assertEquals(SignInField.IDENTIFIER, model.now.feedback?.field)
        assertEquals(SignInField.IDENTIFIER, model.now.focus?.field)
        // Typing clears that field's error.
        model.updateIdentifier(SYNTHETIC_EMAIL)
        assertNull(model.now.feedback)
        model.submit()
        assertEquals(SignInMessage.ENTER_PASSWORD, model.now.feedback?.message)
        assertEquals(SignInField.PASSWORD, model.now.feedback?.field)
        assertTrue(sources.calls.none { it.startsWith("password") })
        // Any non-empty password is sent: sign-in never applies the creation policy (B03).
        model.updatePassword("a")
        model.submit()
        runCurrent()
        assertEquals(listOf("capabilities", "password:email:$SYNTHETIC_EMAIL", "complete:ORDINARY"), sources.calls)
        assertTrue(model.now.closed)
    }

    @Test
    fun handleLoginAcceptsAHandleAndNamesItsChannel() = runTest {
        sources.capabilityAnswer = authCapabilities(identifiers = setOf(PasswordIdentifier.EMAIL, PasswordIdentifier.HANDLE))
        val model = model()
        assertTrue(model.now.switches.handleLogin)
        model.updateIdentifier("Reader")
        model.updatePassword(SYNTHETIC_SECRET)
        model.submit()
        assertEquals(SignInMessage.ENTER_VALID_EMAIL_OR_HANDLE, model.now.feedback?.message)
        model.updateIdentifier("reader")
        model.submit()
        runCurrent()
        assertTrue("password:handle:reader" in sources.calls)
    }

    @Test
    fun invalidCredentialsAreAFormErrorAndPendingShowsItsLabel() = runTest {
        val gate = CompletableDeferred<Unit>()
        sources.callGate = gate
        sources.passwordAnswer = FakeSignInSources.refused(401, "AUTH_INVALID_CREDENTIALS")
        val model = model()
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.updatePassword(SYNTHETIC_SECRET)
        model.submit()
        runCurrent()
        assertEquals(SignInOperation.PASSWORD_LOGIN, model.now.pending)
        assertEquals(PrimaryLabel.PENDING_PASSWORD_LOGIN, model.now.primaryLabel)
        assertTrue(model.now.locked)
        // While locked: back, channel, method and mode do nothing.
        model.returnToSource()
        model.changeChannel(AuthChannel.PHONE)
        model.changeMode(SignInMode.REGISTER)
        assertFalse(model.now.closed)
        assertEquals(AuthChannel.EMAIL, model.now.channel)
        gate.complete(Unit)
        runCurrent()
        assertNull(model.now.pending)
        assertEquals(SignInMessage.INVALID_CREDENTIALS, model.now.feedback?.message)
        assertNull(model.now.feedback?.field)
        assertTrue(sources.completed.isEmpty())
    }

    @Test
    fun aThrownRequestKeepsItsKeyForTheSamePayloadAndADefiniteAnswerDropsIt() = runTest {
        sources.passwordAnswer = FakeSignInSources.THROWN
        val model = model()
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.updatePassword(SYNTHETIC_SECRET)
        model.submit()
        runCurrent()
        assertEquals(SignInMessage.THROWN_PASSWORD_LOGIN, model.now.feedback?.message)
        // Ruling 9: the client timeout shows the generic copy and keeps the key too.
        sources.passwordAnswer = FakeSignInSources.TIMED_OUT
        model.submit()
        runCurrent()
        assertEquals(SignInMessage.GENERIC, model.now.feedback?.message)
        sources.passwordAnswer = FakeSignInSources.refused(401, "AUTH_INVALID_CREDENTIALS")
        model.submit()
        runCurrent()
        model.submit()
        runCurrent()
        val keys = sources.keys
        assertEquals(4, keys.size)
        assertEquals(keys[0], keys[1])
        assertEquals(keys[1], keys[2])
        assertNotEquals(keys[2], keys[3])
        // A changed payload gets a new key.
        model.updatePassword("${SYNTHETIC_SECRET}x")
        model.submit()
        runCurrent()
        assertNotEquals(keys[3], sources.keys[4])
    }

    @Test
    fun aCodeSendTakesItsCooldownOnlyFromResendAvailableAtAndTicksDown() = runTest {
        val model = model()
        model.changeMethod(SignInMethod.CODE)
        model.updateIdentifier(SYNTHETIC_EMAIL)
        assertEquals(PrimaryLabel.SEND, model.now.primaryLabel)
        model.submit()
        runCurrent()
        val state = model.now
        assertEquals(SignInStep.CODE, state.step)
        assertEquals(SignInTitle.CODE, state.title)
        assertEquals("r***@example.test", state.masked)
        assertEquals(60, state.remaining)
        assertEquals(Triple(AuthChannel.EMAIL, "sign_in", SYNTHETIC_EMAIL), sources.lastSend)
        // No auto-submit: six digits wait for the explicit confirmation.
        model.updateCode("12 34-56 78")
        assertEquals("123456", model.now.code)
        assertEquals(listOf("capabilities", "send:sign_in"), sources.calls)
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(30, model.now.remaining)
        model.resend()
        runCurrent()
        assertEquals(1, sources.calls.count { it.startsWith("send") })
        advanceTimeBy(31_000)
        runCurrent()
        assertEquals(0, model.now.remaining)
    }

    @Test
    fun aSendWithoutAUsableContinuationReturnsToTheIdentifierAndStillSetsTheCooldown() = runTest {
        sources.sendAnswer = AuthResult.Done(challengeAnswer(instantAfter(45), continuation = null))
        val model = model()
        model.changeMethod(SignInMethod.CODE)
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.submit()
        runCurrent()
        assertEquals(SignInStep.IDENTIFIER, model.now.step)
        assertEquals(SignInMessage.SEND_CANNOT_CONTINUE, model.now.feedback?.message)
        assertEquals(45, model.now.remaining)
        assertEquals(PrimaryLabel.COUNTDOWN, model.now.primaryLabel)
        assertFalse(model.now.primaryEnabled)
    }

    @Test
    fun aThrownSendReturnsToTheIdentifierWithItsCopy() = runTest {
        sources.sendAnswer = FakeSignInSources.THROWN
        val model = model()
        model.changeMethod(SignInMethod.CODE)
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.submit()
        runCurrent()
        assertEquals(SignInStep.IDENTIFIER, model.now.step)
        assertEquals(SignInMessage.THROWN_SEND, model.now.feedback?.message)
    }

    @Test
    fun anInvalidCodeKeepsTheChallengeAndSelectsTheCode() = runTest {
        val model = codeStep()
        sources.verifyAnswer = FakeSignInSources.refused(422, "AUTH_CODE_INVALID")
        model.updateCode("123456")
        model.submit()
        runCurrent()
        val state = model.now
        assertEquals(SignInMessage.CODE_INVALID, state.feedback?.message)
        assertEquals(SignInField.CODE, state.feedback?.field)
        assertTrue(state.hasChallenge)
        assertEquals(SignInField.CODE, state.focus?.field)
        assertTrue(state.focus!!.select)
    }

    @Test
    fun anExpiredCodeOffersRestartAndClearsTheProofs() = runTest {
        val model = codeStep()
        sources.verifyAnswer = FakeSignInSources.refused(409, "AUTH_CODE_EXPIRED")
        model.updateCode("123456")
        model.submit()
        runCurrent()
        assertEquals(SignInRecovery.RESTART, model.now.feedback?.recovery)
        assertFalse(model.now.hasChallenge)
        // Submitting is ignored while a recovery action shows.
        model.submit()
        runCurrent()
        assertEquals(1, sources.calls.count { it == "verify" })
        model.recover()
        assertEquals(SignInStep.IDENTIFIER, model.now.step)
        assertNull(model.now.feedback)
    }

    @Test
    fun aCodeSignInSignsInAndAnUnknownContactContinuesIntoRegistration() = runTest {
        val model = codeStep()
        model.updateCode("123456")
        model.submit()
        runCurrent()
        assertTrue(model.now.closed)
        assertEquals(SignInKind.ORDINARY, sources.completed.single().second)

        val other = codeStep(FakeSignInSources())
        val from = sourcesOf(other)
        from.verifyAnswer = AuthResult.Done(
            VerifyReply(VerifyAnswer("registration_required", false, SYNTHETIC_HANDOFF, "email", "r***@example.test"), null),
        )
        other.updateCode("123456")
        other.submit()
        runCurrent()
        assertEquals(SignInStep.PASSWORD, other.now.step)
        assertEquals(SignInTitle.SET_PASSWORD, other.now.title)
        assertTrue(other.now.registrationStep)
    }

    @Test
    fun alreadyRegisteredOffersSignInAndAnythingElseOffersRestart() = runTest {
        val model = codeStep()
        sources.verifyAnswer = AuthResult.Done(VerifyReply(VerifyAnswer("already_registered", false, null, "email", null), null))
        model.updateCode("123456")
        model.submit()
        runCurrent()
        assertEquals(SignInMessage.ALREADY_REGISTERED, model.now.feedback?.message)
        assertEquals(SignInRecovery.LOGIN, model.now.feedback?.recovery)
        model.recover()
        assertEquals(SignInMode.SIGN_IN, model.now.mode)
        assertEquals(SignInMethod.PASSWORD, model.now.method)

        val other = codeStep(FakeSignInSources())
        sourcesOf(other).verifyAnswer = AuthResult.Unusable
        other.updateCode("123456")
        other.submit()
        runCurrent()
        assertEquals(SignInMessage.VERIFY_CANNOT_CONTINUE, other.now.feedback?.message)
        assertEquals(SignInRecovery.RESTART, other.now.feedback?.recovery)
    }

    @Test
    fun registrationChecksThePasswordsThenTheProfileAndReachesTheAvatarStep() = runTest {
        val model = registrationPasswordStep()
        model.updatePassword("short")
        model.updatePasswordConfirm("short")
        model.submit()
        assertEquals(SignInMessage.INVALID_PASSWORD, model.now.feedback?.message)
        assertEquals(SignInField.PASSWORD, model.now.feedback?.field)
        model.updatePassword(SYNTHETIC_SECRET)
        model.updatePasswordConfirm("${SYNTHETIC_SECRET}2")
        model.submit()
        assertEquals(SignInMessage.PASSWORD_MISMATCH, model.now.feedback?.message)
        assertEquals(SignInField.PASSWORD_CONFIRM, model.now.feedback?.field)
        model.updatePasswordConfirm(SYNTHETIC_SECRET)
        model.submit()
        // Registration goes on to the profile with no request.
        assertEquals(SignInStep.PROFILE, model.now.step)
        assertEquals(SignInTitle.PROFILE, model.now.title)
        assertEquals(PrimaryLabel.CREATE, model.now.primaryLabel)
        assertFalse(model.now.primaryEnabled)
        model.updateDisplayName("  读者乙  ")
        model.updateStudio("听雨", "斋")
        assertFalse(model.now.primaryEnabled)
        model.setAgreed(true)
        assertTrue(model.now.primaryEnabled)
        model.submit()
        runCurrent()
        val (name, studio, version) = sources.lastRegistration!!
        assertEquals("读者乙", name)
        assertEquals("听雨斋", studio.studioName)
        // Ruling 26: the Development build sends no agreement version.
        assertNull(version)
        assertEquals(SignInStep.AVATAR, model.now.step)
        assertEquals(READER.displayName, model.now.createdName)
        assertFalse(model.now.closed)
        model.completeAvatar()
        assertTrue(model.now.closed)
    }

    @Test
    fun theProfileStepRefusesABadStudioNameAndAMissingAgreement() = runTest {
        val model = registrationPasswordStep()
        model.updatePassword(SYNTHETIC_SECRET)
        model.updatePasswordConfirm(SYNTHETIC_SECRET)
        model.submit()
        model.updateDisplayName("读者乙")
        model.updateStudio("听雨", "")
        model.setAgreed(true)
        model.submit()
        assertEquals(SignInMessage.INVALID_STUDIO_NAME, model.now.feedback?.message)
        assertEquals(SignInField.STUDIO_NAME, model.now.feedback?.field)
        model.updateStudio("", "斋")
        model.setAgreed(false)
        model.submit()
        // The button is disabled, but a submit still answers as the Web's confirm does.
        assertEquals(SignInMessage.AGREEMENT_REQUIRED, model.now.feedback?.message)
        assertTrue(sources.calls.none { it == "register" })
    }

    @Test
    fun anUnconfirmedRegistrationOffersRestart() = runTest {
        val model = registrationPasswordStep()
        sources.registerAnswer = AuthResult.Unusable
        model.updatePassword(SYNTHETIC_SECRET)
        model.updatePasswordConfirm(SYNTHETIC_SECRET)
        model.submit()
        model.updateDisplayName("读者乙")
        model.setAgreed(true)
        model.submit()
        runCurrent()
        assertEquals(SignInMessage.REGISTRATION_UNCONFIRMED, model.now.feedback?.message)
        assertEquals(SignInRecovery.RESTART, model.now.feedback?.recovery)
        assertFalse(model.now.hasHandoff)
        assertTrue(sources.completed.isEmpty())
    }

    @Test
    fun theReleaseBuildSendsTheApprovedAgreementVersion() = runTest {
        val release = FakeSignInSources(AuthBuild.RELEASE).apply {
            capabilityAnswer = authCapabilities(developmentOnly = false, registration = APPROVED)
        }
        val model = registrationPasswordStep(release)
        assertTrue(model.now.switches.agreement is AgreementSource.Registration)
        model.updatePassword(SYNTHETIC_SECRET)
        model.updatePasswordConfirm(SYNTHETIC_SECRET)
        model.submit()
        model.updateDisplayName("读者乙")
        model.setAgreed(true)
        model.submit()
        runCurrent()
        assertEquals("2026-12-01", release.lastRegistration!!.third)
    }

    @Test
    fun aReleaseBuildWithoutRegistrationCannotRegister() = runTest {
        val release = FakeSignInSources(AuthBuild.RELEASE).apply { capabilityAnswer = authCapabilities(developmentOnly = false) }
        val model = model(from = release)
        model.changeMode(SignInMode.REGISTER)
        assertTrue(model.now.switches.registrationUnavailable)
        assertFalse(model.now.primaryEnabled)
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.submit()
        runCurrent()
        assertTrue(release.calls.none { it.startsWith("send") })
    }

    @Test
    fun passwordResetEndsOnResetCompleteWithoutSigningIn() = runTest {
        val model = model()
        model.beginReset()
        assertEquals(SignInTitle.FIND_PASSWORD, model.now.title)
        assertNull(model.now.subtitle)
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.submit()
        runCurrent()
        assertEquals("send:password_reset", sources.calls.last())
        sources.verifyAnswer = AuthResult.Done(
            VerifyReply(VerifyAnswer("password_reset_required", false, SYNTHETIC_HANDOFF, "email", "r***@example.test"), null),
        )
        model.updateCode("123456")
        assertEquals(PrimaryLabel.CONFIRM_CODE, model.now.primaryLabel)
        model.submit()
        runCurrent()
        assertEquals(SignInTitle.NEW_PASSWORD, model.now.title)
        assertEquals(PrimaryLabel.RESET, model.now.primaryLabel)
        model.updatePassword(SYNTHETIC_SECRET)
        model.updatePasswordConfirm(SYNTHETIC_SECRET)
        model.submit()
        runCurrent()
        assertEquals(SignInStep.RESET_COMPLETE, model.now.step)
        assertEquals(SignInTitle.RESET_COMPLETE, model.now.title)
        assertTrue(sources.completed.isEmpty())
        model.changeMethod(SignInMethod.PASSWORD)
        assertEquals(SignInStep.IDENTIFIER, model.now.step)
        assertFalse(model.now.resetting)
    }

    @Test
    fun addModeRefusesAtTheLimitBeforeAnyRequest() = runTest {
        sources.admission = AddAdmission.Refused(AddRefusal.LIMIT)
        val model = model(addAccount = true)
        assertEquals(SignInTitle.ADD_ACCOUNT, model.now.title)
        assertEquals(SignInSubtitle.ADD_ACCOUNT, model.now.subtitle)
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.updatePassword(SYNTHETIC_SECRET)
        model.submit()
        runCurrent()
        assertEquals(SignInMessage.ACCOUNT_LIMIT, model.now.feedback?.message)
        assertNull(model.now.feedback?.field)
        assertEquals("", model.now.passwordText)
        assertEquals(listOf("capabilities", "admit"), sources.calls)

        sources.admission = AddAdmission.Refused(AddRefusal.STATE_UNAVAILABLE)
        model.changeMethod(SignInMethod.CODE)
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.submit()
        runCurrent()
        assertEquals(SignInMessage.ACCOUNT_STATE_UNAVAILABLE, model.now.feedback?.message)
        assertTrue(sources.calls.none { it.startsWith("send") })
    }

    @Test
    fun addModeAdmitsChallengesButNotResetsAndRefusesAFourthGrantedSession() = runTest {
        val model = model(addAccount = true)
        model.beginReset()
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.submit()
        runCurrent()
        assertEquals(listOf("capabilities", "send:password_reset"), sources.calls)

        val other = FakeSignInSources().apply { completion = SignInCompletion.LimitRefused }
        val add = model(addAccount = true, from = other)
        add.updateIdentifier(SYNTHETIC_EMAIL)
        add.updatePassword(SYNTHETIC_SECRET)
        add.submit()
        runCurrent()
        assertEquals(listOf("capabilities", "admit", "password:email:$SYNTHETIC_EMAIL", "complete:ADD"), other.calls)
        assertEquals(SignInMessage.ACCOUNT_LIMIT, add.now.feedback?.message)
        assertFalse(add.now.closed)
    }

    @Test
    fun aStoreThatCannotBeWrittenShowsTheStateLine() = runTest {
        sources.completion = SignInCompletion.StoreUnavailable
        val model = model()
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.updatePassword(SYNTHETIC_SECRET)
        model.submit()
        runCurrent()
        assertEquals(SignInMessage.ACCOUNT_STATE_UNAVAILABLE, model.now.feedback?.message)
        assertFalse(model.now.closed)
    }

    @Test
    fun aSendAnswerAfterAChannelChangeIsIgnored() = runTest {
        val gate = CompletableDeferred<Unit>()
        sources.callGate = gate
        val model = model()
        model.changeMethod(SignInMethod.CODE)
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.submit()
        runCurrent()
        assertEquals(SignInOperation.SEND, model.now.pending)
        // A send does not lock: the channel can change, and that discards the send's answer.
        assertFalse(model.now.locked)
        model.changeChannel(AuthChannel.PHONE)
        gate.complete(Unit)
        runCurrent()
        assertEquals(SignInStep.IDENTIFIER, model.now.step)
        assertEquals(AuthChannel.PHONE, model.now.channel)
        assertNull(model.now.pending)
    }

    @Test
    fun aTypedPhoneDropsItsDialCodeAndIsSentAsPlus86() = runTest {
        val model = model()
        model.changeMethod(SignInMethod.CODE)
        model.changeChannel(AuthChannel.PHONE)
        model.updateIdentifier("+8613800138000")
        assertEquals("13800138000", model.now.identifier)
        model.submit()
        runCurrent()
        assertEquals("+8613800138000", sources.lastSend!!.third)
    }

    @Test
    fun theInvitationIsCheckedAndSentOnlyWithARegistrationChallenge() = runTest {
        sources.capabilityAnswer = authCapabilities(
            registration = APPROVED.copy(invitationRequired = true),
        )
        val model = model()
        assertEquals(SignInSubtitle.INVITATION_ONLY, model.now.subtitle)
        model.changeMode(SignInMode.REGISTER)
        assertTrue(model.now.switches.invitationRequired)
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.updateInvitation("short")
        model.submit()
        assertEquals(SignInMessage.ENTER_VALID_INVITATION, model.now.feedback?.message)
        assertEquals(SignInField.INVITATION_CODE, model.now.feedback?.field)
        model.updateInvitation("A".repeat(22))
        model.submit()
        runCurrent()
        assertEquals("A".repeat(22), sources.lastInvitation)
    }

    @Test
    fun theAgreementViewOpensOnlyWhenAvailableAndNotLocked() = runTest {
        val model = registrationPasswordStep()
        model.updatePassword(SYNTHETIC_SECRET)
        model.updatePasswordConfirm(SYNTHETIC_SECRET)
        model.submit()
        assertTrue(model.now.switches.agreement is AgreementSource.DevelopmentDraft)
        model.openAgreement()
        assertTrue(model.now.agreementOpen)
        model.closeAgreement()
        assertFalse(model.now.agreementOpen)
    }

    @Test
    fun returnToSourceClosesTheLayerAndNoStateNamesAnInput() = runTest {
        val model = model()
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.updatePassword(SYNTHETIC_SECRET)
        val printed = model.now.toString()
        assertFalse(printed.contains(SYNTHETIC_SECRET))
        assertFalse(printed.contains(SYNTHETIC_EMAIL))
        model.returnToSource()
        assertTrue(model.now.closed)
        assertEquals("", model.now.passwordText)
    }

    // Helpers.

    private val models = HashMap<SignInViewModel, FakeSignInSources>()

    private fun sourcesOf(model: SignInViewModel): FakeSignInSources = models.getValue(model)

    /** A model on the code step of a sign-in by code. */
    private fun TestScope.codeStep(from: FakeSignInSources = sources): SignInViewModel {
        val model = model(from = from)
        models[model] = from
        model.changeMethod(SignInMethod.CODE)
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.submit()
        runCurrent()
        assertEquals(SignInStep.CODE, model.now.step)
        return model
    }

    /** A model on the registration password step (register mode, verified). */
    private fun TestScope.registrationPasswordStep(from: FakeSignInSources = sources): SignInViewModel {
        val model = model(from = from)
        model.changeMode(SignInMode.REGISTER)
        assertEquals(SignInTitle.REGISTER, model.now.title)
        model.updateIdentifier(SYNTHETIC_EMAIL)
        model.submit()
        runCurrent()
        from.verifyAnswer = AuthResult.Done(
            VerifyReply(VerifyAnswer("registration_required", false, SYNTHETIC_HANDOFF, "email", "r***@example.test"), null),
        )
        model.updateCode("123456")
        model.submit()
        runCurrent()
        assertEquals(SignInStep.PASSWORD, model.now.step)
        assertEquals(PrimaryLabel.NEXT, model.now.primaryLabel)
        return model
    }
}

/**
 * The code input's edit rule (ruling 27): digits only, six at most; a paste replaces the code. Each
 * case is the field's text after one edit and the range each change of that edit now occupies.
 */
class CodeEditTest {
    @Test
    fun typingKeepsDigitsAndAPasteKeepsItsFirstSixDigits() {
        assertEquals("1", codeEdit("1", listOf(TextRange(0, 1))))
        assertEquals("12", codeEdit("12", listOf(TextRange(1, 2))))
        assertEquals("12", codeEdit("12a", listOf(TextRange(2, 3))))
        assertEquals("123456", codeEdit("1234567", listOf(TextRange(6, 7))))
        assertEquals("1", codeEdit("1", listOf(TextRange(1))))
        // A paste: its own first six digits replace the code.
        assertEquals("123456", codeEdit("验证码 123 456 789", listOf(TextRange(0, 15))))
        assertEquals("654321", codeEdit("12654321", listOf(TextRange(2, 8))))
        // A paste without digits keeps the digits already typed.
        assertEquals("12", codeEdit("12ab", listOf(TextRange(2, 4))))
        assertEquals("12", codeEdit("1ab2", listOf(TextRange(1, 3))))
    }

    @Test
    fun aSelectAllPasteOverASharedPrefixKeepsThePastedCode() {
        // "12" typed, Select all, paste "123456": the change replaced 0..2 and now holds 0..6.
        assertEquals("123456", codeEdit("123456", listOf(TextRange(0, 6))))
        // "123456" selected, paste "129999": the shared "12" is part of the paste, not kept text.
        assertEquals("129999", codeEdit("129999", listOf(TextRange(0, 6))))
        // A selection in the middle replaced by a paste: the paste's digits replace the code.
        assertEquals("349", codeEdit("1234956", listOf(TextRange(2, 5))))
    }

    @Test
    fun keystrokesAreJudgedOneEditAtATime() {
        // Two keystrokes that reach the ViewModel together are still two edits of the field,
        // each inserting one digit, so both are kept (the earlier rule turned "1234" + "5" into "45").
        var code = codeEdit("1234", listOf(TextRange(3, 4)))
        assertEquals("1234", code)
        code = codeEdit(code + "5", listOf(TextRange(4, 5)))
        assertEquals("12345", code)
        // One edit that inserts two digits at once is a paste, as on the Web.
        assertEquals("45", codeEdit("12345", listOf(TextRange(3, 5))))
        // The first change that inserts more than one character decides the paste.
        assertEquals("78", codeEdit("1x78", listOf(TextRange(1, 2), TextRange(2, 4))))
    }
}
