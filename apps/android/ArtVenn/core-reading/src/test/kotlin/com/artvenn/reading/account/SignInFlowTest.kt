package com.artvenn.reading.account

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The logic cases of apps/web/features/auth/auth-flow.test.tsx (B02 to B08, rulings 6, 8, 9 and
 * 26) and of apps/web/lib/public-api/auth-client.ts (`hasCompletedAuthSession`). Rendering,
 * focus and timers are app concerns; the cases keep the Web test names in their comments.
 */
class SignInFlowTest {
    private val now = 1_790_000_000_000L
    private val challengeId = "challenge-" + "0".repeat(32)

    private fun capabilities(
        profile: AuthProfileKind = AuthProfileKind.FULL_LOCAL,
        passwordRule: PasswordCapability? = null,
        email: Boolean = true,
        phone: Boolean = true,
        developmentOnly: Boolean = true,
        registration: RegistrationCapability? = null,
    ) = AuthCapabilities(profile, passwordRule, email, phone, developmentOnly, registration)

    private fun context(
        capabilities: AuthCapabilities? = capabilities(),
        build: AuthBuild = AuthBuild.DEVELOPMENT,
        mode: SignInMode = SignInMode.SIGN_IN,
        method: SignInMethod = SignInMethod.PASSWORD,
        resetting: Boolean = false,
        channel: AuthChannel = AuthChannel.EMAIL,
        state: CapabilityState = CapabilityState.READY,
        identifier: String = "",
        addAccount: Boolean = false,
    ) = SignInContext(build, mode, method, resetting, channel, state, capabilities, identifier, addAccount)

    private fun switches(context: SignInContext) = SignInCapabilityRules.derive(context)

    private class Keys {
        var next = 0
        operator fun invoke(): String = "00000000-0000-4000-8000-" + (next++).toString().padStart(12, '0')
    }

    private val agreement = RegistrationAgreement("synthetic-agreement-v1", "注册说明", "正文")

    // "starts on email and presents unavailable phone without engineering instructions"
    @Test
    fun opensOnPasswordLoginWithTheEmailChannelAndAnUnavailablePhonePill() {
        val context = context(capabilities(phone = false))
        val switches = switches(context)
        assertTrue(switches.passwordLogin)
        assertEquals(PasswordIdentifier.EMAIL, switches.passwordIdentifier)
        assertTrue(switches.available)
        assertTrue(SignInCapabilityRules.channelEnabled(context, AuthChannel.EMAIL, locked = false))
        assertFalse(SignInCapabilityRules.channelEnabled(context, AuthChannel.PHONE, locked = false))
        assertFalse(SignInCapabilityRules.channelEnabled(context, AuthChannel.EMAIL, locked = true))
    }

    // "does not trust malformed capabilities or silently switch from unavailable email"
    @Test
    fun staysUnavailableWithoutCapabilitiesAndNeverSwitchesChannel() {
        assertFalse(switches(context(null, state = CapabilityState.ERROR)).available)
        assertFalse(switches(context(capabilities(), state = CapabilityState.LOADING)).available)
        val codeOnEmail = switches(context(capabilities(email = false), method = SignInMethod.CODE))
        assertFalse(codeOnEmail.available)
        assertEquals(PasswordIdentifier.EMAIL, codeOnEmail.passwordIdentifier)
    }

    // "does not advertise Development-only verification in a Production client" (ruling 26)
    @Test
    fun treatsDevelopmentOnlyCapabilitiesAsAnErrorInARelease() {
        val development = capabilities(developmentOnly = true)
        assertNull(SignInCapabilityRules.accept(development, AuthBuild.RELEASE))
        assertEquals(development, SignInCapabilityRules.accept(development, AuthBuild.DEVELOPMENT))
        assertEquals(capabilities(developmentOnly = false), SignInCapabilityRules.accept(capabilities(developmentOnly = false), AuthBuild.RELEASE))
    }

    // "places account-format errors beside the associated input before requesting a code"
    @Test
    fun placesIdentifierErrorsBesideTheFieldBeforeSending() {
        val switches = switches(context(method = SignInMethod.CODE))
        assertEquals(
            Checked.Invalid(SignInFeedback(SignInMessage.ENTER_VALID_EMAIL, SignInField.IDENTIFIER)),
            SignInChecks.send(switches, AuthChannel.EMAIL, "not-an-email", ""),
        )
        assertEquals(
            Checked.Invalid(SignInFeedback(SignInMessage.ENTER_VALID_PHONE, SignInField.IDENTIFIER)),
            SignInChecks.send(switches(context(method = SignInMethod.CODE, channel = AuthChannel.PHONE)), AuthChannel.PHONE, "123", ""),
        )
        assertEquals(Checked.Valid("+8613800138000" to null), SignInChecks.send(switches, AuthChannel.PHONE, "138 0013 8000", ""))
    }

    // "refreshes stale invitation capabilities and keeps the server refusal visible"
    @Test
    fun refreshesCapabilitiesAfterAnInvitationRefusal() {
        val failure = SignInReasons.failure(SignInOperation.SEND, "AUTH_INVITATION_INVALID", SignInStep.IDENTIFIER, invitationRequired = true)
        assertEquals(SignInFeedback(SignInMessage.INVITATION_INVALID, SignInField.INVITATION_CODE), failure.feedback)
        assertTrue(failure.reloadCapabilities && failure.toIdentifier && failure.clearProofs && failure.clearPasswords)
        // Outside register mode there is no invitation field: a form error (ambiguity A3).
        val atVerify = SignInReasons.failure(SignInOperation.VERIFY, "AUTH_INVITATION_REQUIRED", SignInStep.CODE, invitationRequired = false)
        assertEquals(SignInFeedback(SignInMessage.INVITATION_REQUIRED), atVerify.feedback)
    }

    // "keeps the send identity for an explicit network retry and replaces it when the payload changes"
    @Test
    fun keepsTheSendKeyForAnUnchangedRetryAfterAConnectionFailure() {
        val keys = SignInKeys(Keys()::invoke)
        val first = keys.keyFor(SignInOperation.SEND, "tester@example.com")
        keys.settle(SignInOperation.SEND, AuthAnswer.Thrown)
        assertEquals(first, keys.keyFor(SignInOperation.SEND, "tester@example.com"))
        keys.settle(SignInOperation.SEND, AuthAnswer.Thrown)
        assertNotEquals(first, keys.keyFor(SignInOperation.SEND, "second@example.com"))
        val thrown = SignInReasons.thrown(SignInOperation.SEND)
        assertEquals(SignInMessage.THROWN_SEND, thrown.feedback.message)
        assertTrue(thrown.toIdentifier && thrown.clearProofs)
    }

    // "does not claim unknown delivery succeeded and gives a later send a new identity"
    @Test
    fun returnsAnUnknownDeliveryToTheIdentifierAndDropsTheSendKey() {
        val keys = SignInKeys(Keys()::invoke)
        val first = keys.keyFor(SignInOperation.SEND, "tester@example.com")
        val answer = AuthAnswer.Status(503, "AUTH_DELIVERY_UNKNOWN")
        keys.settle(SignInOperation.SEND, answer)
        assertNotEquals(first, keys.keyFor(SignInOperation.SEND, "tester@example.com"))
        val failure = SignInReasons.failure(SignInOperation.SEND, answer, SignInStep.IDENTIFIER, false)
        assertEquals(SignInFeedback(SignInMessage.DELIVERY_UNKNOWN), failure.feedback)
        assertTrue(failure.toIdentifier && failure.clearProofs)
    }

    // "uses only the server resend deadline and never invents a fallback countdown"
    @Test
    fun takesTheCooldownOnlyFromResendAvailableAt() {
        val accepted = ChallengeRules.accept(ChallengeAnswer(challengeId, "t***@example.com", "2026-09-30T00:00:40.000Z", SYNTHETIC_PROOF), null)
        val challenge = (accepted as ChallengeAcceptance.Accepted).challenge
        val start = ChallengeRules.parseInstantMillis("2026-09-30T00:00:00.000Z")!!
        assertEquals(40, ChallengeRules.cooldownSeconds(challenge.resendAtMillis, start))
        assertEquals(1, ChallengeRules.cooldownSeconds(challenge.resendAtMillis, start + 39_001))
        assertEquals(0, ChallengeRules.cooldownSeconds(challenge.resendAtMillis, start + 40_000))
        // No deadline: the answer is not accepted and no countdown is invented.
        assertEquals(ChallengeAcceptance.Rejected(null), ChallengeRules.accept(ChallengeAnswer(challengeId, "t***", null, SYNTHETIC_PROOF), null))
    }

    // "does not enter verification without a continuation and honors the returned resend deadline"
    @Test
    fun refusesAFirstChallengeWithoutAContinuationButKeepsItsDeadline() {
        val acceptance = ChallengeRules.accept(ChallengeAnswer(challengeId, "t***", "2026-09-30T00:00:40Z", null), null)
        assertEquals(ChallengeAcceptance.Rejected(ChallengeRules.parseInstantMillis("2026-09-30T00:00:40Z")), acceptance)
    }

    // "retains a known continuation only when a replay has the same challenge identity"
    @Test
    fun keepsTheHeldContinuationForAReplayOfTheSameChallenge() {
        val first = (ChallengeRules.accept(ChallengeAnswer(challengeId, "t***", "2026-09-30T00:00:40Z", SYNTHETIC_PROOF), null) as ChallengeAcceptance.Accepted).challenge
        val replay = ChallengeRules.accept(ChallengeAnswer(challengeId, "t***", "2026-09-30T00:01:40Z", null), first)
        assertEquals(SYNTHETIC_PROOF, (replay as ChallengeAcceptance.Accepted).challenge.continuation)
        assertFalse(replay.challenge.toString().contains("synthetic_"))
    }

    // "refuses a new challenge that omitted its continuation"
    @Test
    fun refusesANewChallengeThatOmittedItsContinuation() {
        val first = (ChallengeRules.accept(ChallengeAnswer(challengeId, "t***", "2026-09-30T00:00:40Z", SYNTHETIC_PROOF), null) as ChallengeAcceptance.Accepted).challenge
        val other = ChallengeRules.accept(ChallengeAnswer("challenge-" + "1".repeat(32), "t***", "2026-09-30T00:01:40Z", null), first)
        assertIs<ChallengeAcceptance.Rejected>(other)
    }

    @Test
    fun rejectsMalformedChallengeFields() {
        assertEquals(ChallengeAcceptance.Rejected(null), ChallengeRules.accept(ChallengeAnswer("challenge-1", "t", "2026-09-30T00:00:40Z", SYNTHETIC_PROOF), null))
        assertEquals(ChallengeAcceptance.Rejected(null), ChallengeRules.accept(ChallengeAnswer(challengeId, "", "2026-09-30T00:00:40Z", SYNTHETIC_PROOF), null))
        assertEquals(ChallengeAcceptance.Rejected(null), ChallengeRules.accept(ChallengeAnswer(challengeId, "x".repeat(81), "2026-09-30T00:00:40Z", SYNTHETIC_PROOF), null))
        assertEquals(ChallengeAcceptance.Rejected(null), ChallengeRules.accept(ChallengeAnswer(challengeId, "t", "soon", SYNTHETIC_PROOF), null))
        assertEquals(ChallengeAcceptance.Rejected(null), ChallengeRules.accept(ChallengeAnswer(challengeId, "t", "2026-09-30T00:00:40Z", "short"), null))
    }

    // "allows only a manual verification network retry, reusing its identity and proof"
    @Test
    fun reusesTheVerifyKeyOnlyForAManualRetryAfterAConnectionFailure() {
        val keys = SignInKeys(Keys()::invoke)
        val payload = "$challengeId|123456"
        val first = keys.keyFor(SignInOperation.VERIFY, payload)
        keys.settle(SignInOperation.VERIFY, AuthAnswer.Thrown)
        assertEquals(first, keys.keyFor(SignInOperation.VERIFY, payload))
        val failure = SignInReasons.thrown(SignInOperation.VERIFY)
        assertEquals(SignInMessage.THROWN_VERIFY, failure.feedback.message)
        assertFalse(failure.clearProofs)
    }

    // "keeps an invalid code editable and gives a changed code a new operation identity"
    @Test
    fun keepsTheChallengeOnAnInvalidCodeAndDropsItsKey() {
        val keys = SignInKeys(Keys()::invoke)
        val first = keys.keyFor(SignInOperation.VERIFY, "$challengeId|111111")
        val answer = AuthAnswer.Status(422, "AUTH_CODE_INVALID")
        keys.settle(SignInOperation.VERIFY, answer)
        assertNotEquals(first, keys.keyFor(SignInOperation.VERIFY, "$challengeId|222222"))
        val failure = SignInReasons.failure(SignInOperation.VERIFY, answer, SignInStep.CODE, false)
        assertEquals(SignInFeedback(SignInMessage.CODE_INVALID, SignInField.CODE), failure.feedback)
        assertTrue(failure.selectCode)
        assertFalse(failure.clearProofs)
    }

    // "preserves the proof on an unknown verification result for explicit retry"
    @Test
    fun keepsTheProofAndKeyOnAnUnknownVerificationResult() {
        val keys = SignInKeys(Keys()::invoke)
        val first = keys.keyFor(SignInOperation.VERIFY, "p")
        val answer = AuthAnswer.Status(503, "AUTH_DELIVERY_UNKNOWN")
        keys.settle(SignInOperation.VERIFY, answer)
        assertEquals(first, keys.keyFor(SignInOperation.VERIFY, "p"))
        val failure = SignInReasons.failure(SignInOperation.VERIFY, answer, SignInStep.CODE, false)
        assertEquals(SignInFailure(SignInFeedback(SignInMessage.VERIFY_RESULT_UNKNOWN)), failure)
    }

    // "keeps Development agreement drafts and acceptance out of Production registration"
    @Test
    fun usesTheDevelopmentDraftOnlyInTheDebugBuild() {
        val withMaterial = capabilities(registration = RegistrationCapability(true, agreement, false))
        val debug = switches(context(withMaterial, mode = SignInMode.REGISTER))
        assertEquals(AgreementSource.DevelopmentDraft, debug.agreement)
        assertNull(debug.agreementVersion)
        assertFalse(debug.registrationUnavailable)
        // A release build without material has no agreement.
        val release = switches(context(capabilities(developmentOnly = false), build = AuthBuild.RELEASE, mode = SignInMode.REGISTER))
        assertEquals(AgreementSource.Unavailable, release.agreement)
        assertTrue(release.registrationUnavailable)
    }

    // "renders supplied Production agreement as plain text and binds manual registration retry to its version"
    @Test
    fun sendsTheSuppliedAgreementVersionInARelease() {
        val withMaterial = capabilities(developmentOnly = false, registration = RegistrationCapability(true, agreement, false))
        val release = switches(context(withMaterial, build = AuthBuild.RELEASE, mode = SignInMode.REGISTER))
        assertEquals(AgreementSource.Registration(agreement), release.agreement)
        assertEquals("synthetic-agreement-v1", release.agreementVersion)
    }

    // "keeps explicitly unavailable Production registration closed after an unknown-account handoff"
    @Test
    fun refusesTheProfileStepWithoutAnAgreement() {
        val closed = capabilities(developmentOnly = false, registration = RegistrationCapability(false, null, false))
        val signIn = switches(context(closed, build = AuthBuild.RELEASE))
        assertEquals(AgreementSource.Unavailable, signIn.agreement)
        // In sign-in mode the switch is off, so the code step still runs (ambiguity A3) ...
        assertFalse(signIn.registrationUnavailable)
        // ... and the profile step stops at the agreement.
        assertEquals(
            SignInChecks.ProfileCheck.Invalid(SignInFeedback(SignInMessage.AGREEMENT_REQUIRED, SignInField.AGREEMENT)),
            SignInChecks.profile("读者", agreed = true, agreementAvailable = false, "", "斋", "Abc123", "Abc123"),
        )
    }

    // "does not send an explicit Production registration challenge without agreement material"
    // and "keeps existing-account Production sign-in independent of registration availability"
    @Test
    fun keepsSignInAvailableWhileRegistrationIsClosed() {
        val closed = capabilities(developmentOnly = false, registration = RegistrationCapability(false, null, false))
        assertTrue(switches(context(closed, build = AuthBuild.RELEASE, mode = SignInMode.REGISTER, method = SignInMethod.CODE)).registrationUnavailable)
        assertTrue(switches(context(closed, build = AuthBuild.RELEASE)).available)
        assertEquals(SignInSubtitle.REGISTRATION_CLOSED, SignInCapabilityRules.subtitle(context(closed, build = AuthBuild.RELEASE), SignInStep.IDENTIFIER))
    }

    // "asks an already registered account to go to login and verify again"
    @Test
    fun sendsAnAlreadyRegisteredAccountToSignIn() {
        val outcome = SignInOutcomes.verify(SignInMode.REGISTER, false, AuthChannel.EMAIL, VerifyAnswer("already_registered", false, null, null, null))
        assertEquals(VerifyOutcome.AlreadyRegistered, outcome)
        assertEquals(
            SignInFailure(SignInFeedback(SignInMessage.ALREADY_REGISTERED, recovery = SignInRecovery.LOGIN), clearProofs = true),
            SignInOutcomes.feedback(outcome),
        )
    }

    @Test
    fun continuesARegistrationOrResetWithItsHandoff() {
        val registration = SignInOutcomes.verify(
            SignInMode.SIGN_IN, false, AuthChannel.EMAIL,
            VerifyAnswer("registration_required", false, SYNTHETIC_HANDOFF, "email", "t***@example.com"),
        )
        assertEquals(SYNTHETIC_HANDOFF, (registration as VerifyOutcome.ContinueToPassword).handoff)
        assertFalse(registration.toString().contains("synthetic_"))
        val reset = SignInOutcomes.verify(
            SignInMode.SIGN_IN, true, AuthChannel.PHONE,
            VerifyAnswer("password_reset_required", false, SYNTHETIC_HANDOFF, "phone", "138****8000"),
        )
        assertIs<VerifyOutcome.ContinueToPassword>(reset)
        // Another channel than the flow's does not continue.
        assertEquals(
            VerifyOutcome.CannotContinue,
            SignInOutcomes.verify(SignInMode.SIGN_IN, true, AuthChannel.EMAIL, VerifyAnswer("password_reset_required", false, SYNTHETIC_HANDOFF, "phone", "138")),
        )
        assertEquals(VerifyOutcome.SignedIn, SignInOutcomes.verify(SignInMode.SIGN_IN, false, AuthChannel.EMAIL, VerifyAnswer("signed_in", true, null, null, null)))
    }

    // "rejects malformed verify success and a registration 201 without its registered outcome"
    @Test
    fun rejectsMalformedVerifySuccessAndABare201() {
        assertEquals(
            VerifyOutcome.CannotContinue,
            SignInOutcomes.verify(SignInMode.SIGN_IN, false, AuthChannel.EMAIL, VerifyAnswer("signed_in", false, null, null, null)),
        )
        assertEquals(
            VerifyOutcome.CannotContinue,
            SignInOutcomes.verify(SignInMode.REGISTER, false, AuthChannel.EMAIL, VerifyAnswer("registration_required", false, "short", "email", "t")),
        )
        assertEquals(
            SignInFailure(SignInFeedback(SignInMessage.VERIFY_CANNOT_CONTINUE, recovery = SignInRecovery.RESTART), clearProofs = true),
            SignInOutcomes.feedback(VerifyOutcome.CannotContinue),
        )
        assertEquals(RegistrationOutcome.UNCONFIRMED, SignInOutcomes.registration(201, "signed_in", true))
        assertEquals(RegistrationOutcome.UNCONFIRMED, SignInOutcomes.registration(201, "registered", false))
        assertEquals(RegistrationOutcome.REGISTERED, SignInOutcomes.registration(201, "registered", true))
        assertEquals(RegistrationOutcome.FAILED, SignInOutcomes.registration(200, "registered", true))
    }

    // "does not accept a signed-in response for the password-reset purpose"
    @Test
    fun refusesASignedInAnswerWhileResetting() {
        assertEquals(
            VerifyOutcome.CannotContinue,
            SignInOutcomes.verify(SignInMode.SIGN_IN, true, AuthChannel.EMAIL, VerifyAnswer("signed_in", true, null, null, null)),
        )
    }

    // hasCompletedAuthSession, plus a storable credential natively.
    @Test
    fun requiresAStorableCredentialAParseableExpiryAndAValidProfile() {
        assertTrue(SignInOutcomes.sessionComplete(SYNTHETIC_CREDENTIAL_A, SYNTHETIC_EXPIRES, ALICE))
        assertFalse(SignInOutcomes.sessionComplete("synthetic_short", SYNTHETIC_EXPIRES, ALICE))
        assertFalse(SignInOutcomes.sessionComplete(SYNTHETIC_CREDENTIAL_A, "tomorrow", ALICE))
        assertFalse(SignInOutcomes.sessionComplete(SYNTHETIC_CREDENTIAL_A, SYNTHETIC_EXPIRES, ALICE.copy(id = "user-1")))
        assertFalse(SignInOutcomes.sessionComplete(SYNTHETIC_CREDENTIAL_A, SYNTHETIC_EXPIRES, null))
        assertTrue(SignInOutcomes.passwordSignedIn(200, true))
        assertFalse(SignInOutcomes.passwordSignedIn(201, true))
    }

    // "defaults to password login and sends existing passwords without imposing the creation policy"
    @Test
    fun acceptsAnExistingPasswordWithoutTheCreationPolicy() {
        val switches = switches(context())
        assertEquals(
            Checked.Valid(PasswordLoginIdentifier(PasswordIdentifier.EMAIL, "tester@example.com")),
            SignInChecks.passwordLogin(switches, AuthChannel.EMAIL, " tester@example.com ", "short"),
        )
        assertEquals(
            Checked.Invalid(SignInFeedback(SignInMessage.ENTER_PASSWORD, SignInField.PASSWORD)),
            SignInChecks.passwordLogin(switches, AuthChannel.EMAIL, "tester@example.com", ""),
        )
        // The identifier is checked first.
        assertEquals(
            Checked.Invalid(SignInFeedback(SignInMessage.ENTER_VALID_EMAIL, SignInField.IDENTIFIER)),
            SignInChecks.passwordLogin(switches, AuthChannel.EMAIL, "nope", ""),
        )
    }

    // "reuses a password login identity only for an explicit unchanged network retry"
    @Test
    fun reusesThePasswordLoginKeyOnlyForAnUnchangedRetry() {
        val keys = SignInKeys(Keys()::invoke)
        val first = keys.keyFor(SignInOperation.PASSWORD_LOGIN, "email|tester@example.com|Abc123")
        keys.settle(SignInOperation.PASSWORD_LOGIN, AuthAnswer.Thrown)
        assertEquals(first, keys.keyFor(SignInOperation.PASSWORD_LOGIN, "email|tester@example.com|Abc123"))
        keys.settle(SignInOperation.PASSWORD_LOGIN, AuthAnswer.Status(401, "AUTH_INVALID_CREDENTIALS"))
        assertNotEquals(first, keys.keyFor(SignInOperation.PASSWORD_LOGIN, "email|tester@example.com|Abc123"))
        assertEquals(
            SignInFeedback(SignInMessage.INVALID_CREDENTIALS),
            SignInReasons.failure(SignInOperation.PASSWORD_LOGIN, "AUTH_INVALID_CREDENTIALS", SignInStep.IDENTIFIER, false).feedback,
        )
    }

    // "validates confirmation and exact Unicode creation policy before advancing or creating"
    @Test
    fun checksThePolicyBeforeTheConfirmation() {
        assertEquals(SignInFeedback(SignInMessage.INVALID_PASSWORD, SignInField.PASSWORD), SignInChecks.newPassword("abc", "def"))
        assertEquals(SignInFeedback(SignInMessage.PASSWORD_MISMATCH, SignInField.PASSWORD_CONFIRM), SignInChecks.newPassword("Abc123", "Abc124"))
        assertNull(SignInChecks.newPassword("Abc12🌿", "Abc12🌿"))
        assertEquals(
            SignInChecks.ProfileCheck.BackToPassword(SignInFeedback(SignInMessage.PASSWORD_MISMATCH, SignInField.PASSWORD_CONFIRM)),
            SignInChecks.profile("读者", true, true, "", "斋", "Abc123", "Abc124"),
        )
    }

    // "registers the optional five-codepoint name with an independently selected suffix"
    @Test
    fun checksTheProfileStepInTheWebsOrder() {
        assertEquals(
            SignInChecks.ProfileCheck.Valid("读者", StudioNameWrite("🌿".repeat(5) + "书屋", "书屋")),
            SignInChecks.profile(" 读者 ", true, true, "🌿".repeat(5), "书屋", "Abc123", "Abc123"),
        )
        assertEquals(
            SignInChecks.ProfileCheck.Valid("读者", StudioNameWrite("", "")),
            SignInChecks.profile("读者", true, true, "", "斋", "Abc123", "Abc123"),
        )
        assertEquals(
            SignInChecks.ProfileCheck.Invalid(SignInFeedback(SignInMessage.INVALID_DISPLAY_NAME, SignInField.DISPLAY_NAME)),
            SignInChecks.profile("  ", false, true, "坏名字超过五", "", "", ""),
        )
        assertEquals(
            SignInChecks.ProfileCheck.Invalid(SignInFeedback(SignInMessage.AGREEMENT_REQUIRED, SignInField.AGREEMENT)),
            SignInChecks.profile("读者", false, true, "坏名字超过五", "", "", ""),
        )
        assertEquals(
            SignInChecks.ProfileCheck.Invalid(SignInFeedback(SignInMessage.INVALID_STUDIO_NAME, SignInField.STUDIO_NAME)),
            SignInChecks.profile("读者", true, true, "听雨", "", "", ""),
        )
    }

    // "resets only after explicit matching-password submission and returns to fresh login without a session"
    @Test
    fun completesAResetOnlyWithResetTrue() {
        assertTrue(SignInOutcomes.resetSucceeded(200, true))
        assertFalse(SignInOutcomes.resetSucceeded(200, null))
        assertFalse(SignInOutcomes.resetSucceeded(204, true))
        assertEquals(SignInTitle.RESET_COMPLETE, SignInCapabilityRules.title(SignInStep.RESET_COMPLETE, SignInMode.SIGN_IN, false, false))
    }

    // "keeps reset transport retries manual and stops using a rejected reset proof"
    @Test
    fun clearsARejectedResetProof() {
        val keys = SignInKeys(Keys()::invoke)
        val first = keys.keyFor(SignInOperation.RESET, "h|Abc123")
        keys.settle(SignInOperation.RESET, AuthAnswer.Thrown)
        assertEquals(first, keys.keyFor(SignInOperation.RESET, "h|Abc123"))
        assertEquals(SignInMessage.THROWN_RESET, SignInReasons.thrown(SignInOperation.RESET).feedback.message)
        val rejected = SignInReasons.failure(SignInOperation.RESET, "AUTH_PROOF_REJECTED", SignInStep.PASSWORD, false)
        assertEquals(SignInFailure(SignInFeedback(SignInMessage.PROOF_REJECTED, recovery = SignInRecovery.RESTART), clearProofs = true), rejected)
    }

    // "keeps registration identity across an uncertain relay 503 and accepts the committed replay",
    // "keeps reset identity across an uncertain relay 503 ...", "keeps a login identity across a relay 504 ..."
    @Test
    fun keepsKeysAcrossUncertainServerAnswers() {
        for (operation in listOf(SignInOperation.CONFIRM, SignInOperation.RESET, SignInOperation.PASSWORD_LOGIN)) {
            val keys = SignInKeys(Keys()::invoke)
            val first = keys.keyFor(operation, "payload")
            keys.settle(operation, AuthAnswer.Status(if (operation == SignInOperation.PASSWORD_LOGIN) 504 else 503))
            assertEquals(first, keys.keyFor(operation, "payload"), operation.name)
            assertEquals(SignInFeedback(SignInMessage.GENERIC), SignInReasons.failure(operation, null, SignInStep.PROFILE, false).feedback)
        }
        // A mapped ≥500 reason is a definite answer.
        assertFalse(SignInKeys.keeps(SignInOperation.CONFIRM, AuthAnswer.Status(503, "AUTH_NOT_CONFIGURED")))
        assertTrue(SignInKeys.keeps(SignInOperation.CONFIRM, AuthAnswer.Status(500, "INTERNAL_ERROR")))
    }

    // Ruling 9: a client timeout keeps the key and shows the generic copy.
    @Test
    fun treatsAClientTimeoutAsTheRelaysBodylessAnswer() {
        assertTrue(SignInKeys.keeps(SignInOperation.SEND, AuthAnswer.TimedOut))
        val failure = SignInReasons.failure(SignInOperation.SEND, AuthAnswer.TimedOut, SignInStep.IDENTIFIER, false)
        assertEquals(SignInFailure(SignInFeedback(SignInMessage.GENERIC)), failure)
    }

    // "retries an uncertain send with its identity but never verifies a replay without a continuation"
    @Test
    fun retriesAnUncertainSendWithItsKeyThenDropsIt() {
        val keys = SignInKeys(Keys()::invoke)
        val first = keys.keyFor(SignInOperation.SEND, "tester@example.com")
        keys.settle(SignInOperation.SEND, AuthAnswer.Status(503))
        assertEquals(first, keys.keyFor(SignInOperation.SEND, "tester@example.com"))
        keys.settle(SignInOperation.SEND, AuthAnswer.Status(200))
        assertIs<ChallengeAcceptance.Rejected>(ChallengeRules.accept(ChallengeAnswer(challengeId, "t", "2026-09-30T00:00:40Z", null), null))
        assertNotEquals(first, keys.keyFor(SignInOperation.SEND, "tester@example.com"))
    }

    @Test
    fun forgetsEveryKeyOnRestart() {
        val keys = SignInKeys(Keys()::invoke)
        val first = keys.keyFor(SignInOperation.VERIFY, "p")
        keys.settle(SignInOperation.VERIFY, AuthAnswer.Thrown)
        keys.clear()
        assertNotEquals(first, keys.keyFor(SignInOperation.VERIFY, "p"))
    }

    // "returns from forgot-password identifier to password login rather than OTP": titles.
    @Test
    fun titlesEachStep() {
        assertEquals(SignInTitle.SIGN_IN, SignInCapabilityRules.title(SignInStep.IDENTIFIER, SignInMode.SIGN_IN, false, false))
        assertEquals(SignInTitle.FIND_PASSWORD, SignInCapabilityRules.title(SignInStep.IDENTIFIER, SignInMode.SIGN_IN, true, true))
        assertEquals(SignInTitle.REGISTER, SignInCapabilityRules.title(SignInStep.IDENTIFIER, SignInMode.REGISTER, false, true))
        assertEquals(SignInTitle.ADD_ACCOUNT, SignInCapabilityRules.title(SignInStep.IDENTIFIER, SignInMode.SIGN_IN, false, true))
        assertEquals(SignInTitle.NEW_PASSWORD, SignInCapabilityRules.title(SignInStep.PASSWORD, SignInMode.SIGN_IN, true, false))
        assertEquals(SignInTitle.SET_PASSWORD, SignInCapabilityRules.title(SignInStep.PASSWORD, SignInMode.SIGN_IN, false, false))
        assertEquals(SignInTitle.CODE, SignInCapabilityRules.title(SignInStep.CODE, SignInMode.REGISTER, false, false))
        assertEquals("password_reset", SignInCapabilityRules.purpose(SignInMode.REGISTER, true))
        assertEquals("register", SignInCapabilityRules.purpose(SignInMode.REGISTER, false))
        assertEquals("sign_in", SignInCapabilityRules.purpose(SignInMode.SIGN_IN, false))
    }

    // "uses the existing password form for a controlled handle while OTP operations are unavailable"
    @Test
    fun usesTheHandleFormInPasswordOnlyMode() {
        val passwordOnly = capabilities(
            AuthProfileKind.PASSWORD_ONLY,
            PasswordCapability(true, setOf(PasswordIdentifier.HANDLE)),
            email = false, phone = false, developmentOnly = false,
            registration = RegistrationCapability(false, null, false),
        )
        val context = context(passwordOnly, build = AuthBuild.RELEASE, identifier = "synthetic-operator")
        val switches = switches(context)
        assertTrue(switches.passwordOnly && switches.handleLogin && switches.handleOnly && switches.available)
        assertFalse(SignInCapabilityRules.showsChannels(switches))
        assertEquals(PasswordIdentifier.HANDLE, switches.passwordIdentifier)
        assertEquals(
            Checked.Valid(PasswordLoginIdentifier(PasswordIdentifier.HANDLE, "synthetic-operator")),
            SignInChecks.passwordLogin(switches, AuthChannel.EMAIL, "synthetic-operator", "anything"),
        )
        assertEquals(
            Checked.Invalid(SignInFeedback(SignInMessage.ENTER_VALID_HANDLE, SignInField.IDENTIFIER)),
            SignInChecks.passwordIdentifier(switches, AuthChannel.EMAIL, "Not A Handle"),
        )
    }

    @Test
    fun choosesHandleOrEmailByTheAtSignWhenBothAreAllowed() {
        val both = capabilities(passwordRule = PasswordCapability(true, setOf(PasswordIdentifier.EMAIL, PasswordIdentifier.HANDLE)))
        val handle = switches(context(both, identifier = "tester"))
        assertTrue(handle.handleLogin)
        assertFalse(handle.handleOnly)
        assertEquals(PasswordIdentifier.HANDLE, handle.passwordIdentifier)
        assertEquals(PasswordIdentifier.EMAIL, switches(context(both, identifier = "t@example.com")).passwordIdentifier)
        assertEquals(
            Checked.Invalid(SignInFeedback(SignInMessage.ENTER_VALID_EMAIL_OR_HANDLE, SignInField.IDENTIFIER)),
            SignInChecks.passwordIdentifier(handle, AuthChannel.EMAIL, "T"),
        )
        // The phone channel never logs in by handle, and a missing identifier kind is unavailable.
        val phone = switches(context(both, channel = AuthChannel.PHONE, identifier = "13800138000"))
        assertFalse(phone.handleLogin)
        assertEquals(PasswordIdentifier.PHONE, phone.passwordIdentifier)
        assertFalse(phone.available)
    }

    // "keeps email-first code login and password reset on the email channel when handle login is available"
    @Test
    fun keepsCodeFlowsOnTheChannelWhenHandleLoginIsAvailable() {
        val both = capabilities(AuthProfileKind.EMAIL_FIRST, PasswordCapability(true, setOf(PasswordIdentifier.EMAIL, PasswordIdentifier.HANDLE)), phone = false)
        val reset = switches(context(both, method = SignInMethod.CODE, resetting = true, identifier = "synthetic-operator"))
        assertFalse(reset.handleLogin)
        assertTrue(reset.available)
        assertEquals(
            Checked.Invalid(SignInFeedback(SignInMessage.ENTER_VALID_EMAIL, SignInField.IDENTIFIER)),
            SignInChecks.send(reset, AuthChannel.EMAIL, "synthetic-operator", ""),
        )
        assertEquals(Checked.Valid("tester@example.com" to null), SignInChecks.send(reset, AuthChannel.EMAIL, "tester@example.com", ""))
    }

    // "requires an invitation only when advertised and sends it only in the registration challenge"
    @Test
    fun requiresAnInvitationOnlyWhenAdvertisedForRegistration() {
        val invited = capabilities(registration = RegistrationCapability(true, agreement, invitationRequired = true))
        val register = switches(context(invited, mode = SignInMode.REGISTER, method = SignInMethod.CODE))
        assertTrue(register.invitationRequired)
        assertEquals(
            Checked.Invalid(SignInFeedback(SignInMessage.ENTER_VALID_INVITATION, SignInField.INVITATION_CODE)),
            SignInChecks.send(register, AuthChannel.EMAIL, "tester@example.com", "short"),
        )
        val code = "i".repeat(22)
        assertEquals(Checked.Valid("tester@example.com" to code), SignInChecks.send(register, AuthChannel.EMAIL, "tester@example.com", " $code "))
        // Sign-in and reset never send it.
        val signIn = switches(context(invited, method = SignInMethod.CODE))
        assertFalse(signIn.invitationRequired)
        assertEquals(Checked.Valid("tester@example.com" to null), SignInChecks.send(signIn, AuthChannel.EMAIL, "tester@example.com", code))
        assertFalse(switches(context(invited, mode = SignInMode.REGISTER, resetting = true)).invitationRequired)
        assertEquals(SignInSubtitle.INVITATION_ONLY, SignInCapabilityRules.subtitle(context(invited), SignInStep.IDENTIFIER))
    }

    @Test
    fun mapsEveryFieldReasonToItsField() {
        val cases = mapOf(
            "AUTH_INVALID_IDENTIFIER" to SignInField.IDENTIFIER,
            "AUTH_INVALID_DISPLAY_NAME" to SignInField.DISPLAY_NAME,
            "AUTH_INVALID_PASSWORD" to SignInField.PASSWORD,
            "AUTH_INVALID_STUDIO_NAME" to SignInField.STUDIO_NAME,
            "AUTH_AGREEMENT_REQUIRED" to SignInField.AGREEMENT,
        )
        cases.forEach { (reason, field) ->
            assertEquals(field, SignInReasons.failure(SignInOperation.CONFIRM, reason, SignInStep.PROFILE, false).feedback.field, reason)
        }
        assertTrue(SignInReasons.failure(SignInOperation.CONFIRM, "AUTH_INVALID_PASSWORD", SignInStep.PROFILE, false).toPasswordStep)
        assertFalse(SignInReasons.failure(SignInOperation.RESET, "AUTH_INVALID_PASSWORD", SignInStep.PASSWORD, false).toPasswordStep)
        for (reason in listOf("AUTH_CODE_EXPIRED", "AUTH_CODE_SUPERSEDED", "AUTH_CODE_EXHAUSTED", "AUTH_PROOF_REJECTED", "AUTH_PROVENANCE_REJECTED", "AUTH_UNAUTHENTICATED")) {
            val failure = SignInReasons.failure(SignInOperation.VERIFY, reason, SignInStep.CODE, false)
            assertEquals(SignInRecovery.RESTART, failure.feedback.recovery, reason)
            assertTrue(failure.clearProofs)
        }
        val channel = SignInReasons.failure(SignInOperation.SEND, "AUTH_CHANNEL_UNAVAILABLE", SignInStep.IDENTIFIER, false)
        assertTrue(channel.reloadCapabilities)
        assertNull(channel.feedback.field)
        assertEquals(SignInFeedback(SignInMessage.GENERIC), SignInReasons.failure(SignInOperation.CONFIRM, "AUTH_IDENTIFIER_CONFLICT", SignInStep.PROFILE, false).feedback)
        assertEquals(SignInFeedback(SignInMessage.GENERIC), SignInReasons.failure(SignInOperation.SEND, "AUTH_SOURCE_UNTRUSTED", SignInStep.IDENTIFIER, false).feedback)
        val failedDelivery = SignInReasons.failure(SignInOperation.SEND, "AUTH_DELIVERY_FAILED", SignInStep.CODE, false)
        assertTrue(failedDelivery.toIdentifier && failedDelivery.clearProofs)
        assertEquals(SignInMessage.THROWN_CONFIRM, SignInReasons.thrown(SignInOperation.CONFIRM).feedback.message)
        assertEquals(SignInMessage.THROWN_PASSWORD_LOGIN, SignInReasons.thrown(SignInOperation.PASSWORD_LOGIN).feedback.message)
    }

    // add-account mode: "titles the page 添加账号 and names the mode on every request"
    @Test
    fun titlesAndSubtitlesTheAddAccountMode() {
        val add = context(addAccount = true)
        assertEquals(SignInTitle.ADD_ACCOUNT, SignInCapabilityRules.title(SignInStep.IDENTIFIER, add.mode, false, true))
        assertEquals(SignInSubtitle.ADD_ACCOUNT, SignInCapabilityRules.subtitle(add, SignInStep.IDENTIFIER))
        assertEquals(SignInSubtitle.DEFAULT, SignInCapabilityRules.subtitle(context(), SignInStep.IDENTIFIER))
        assertNull(SignInCapabilityRules.subtitle(context(), SignInStep.CODE))
        assertNull(SignInCapabilityRules.subtitle(context(resetting = true), SignInStep.IDENTIFIER))
    }

    // "explains a refused fourth account and never claims success" and "returns a limit refused
    // at verification to the first step"
    @Test
    fun returnsALimitRefusalToTheFirstStep() {
        val failure = SignInReasons.addRefusal(AddRefusal.LIMIT, SignInStep.CODE)
        assertEquals(SignInFeedback(SignInMessage.ACCOUNT_LIMIT), failure.feedback)
        assertTrue(failure.toIdentifier && failure.clearProofs && failure.clearPasswords)
    }

    // "explains when the held accounts cannot be checked"
    @Test
    fun explainsWhenTheHeldAccountsCannotBeChecked() {
        val failure = SignInReasons.addRefusal(AddRefusal.STATE_UNAVAILABLE, SignInStep.IDENTIFIER)
        assertEquals(SignInFailure(SignInFeedback(SignInMessage.ACCOUNT_STATE_UNAVAILABLE)), failure)
    }

    @Test
    fun parsesTheDeadlinesTheWebAccepts() {
        assertEquals(now, ChallengeRules.parseInstantMillis(java.time.Instant.ofEpochMilli(now).toString()))
        assertEquals(ChallengeRules.parseInstantMillis("2026-09-30T00:00:00Z"), ChallengeRules.parseInstantMillis("2026-09-30T08:00:00+08:00"))
        assertNull(ChallengeRules.parseInstantMillis(""))
    }
}
