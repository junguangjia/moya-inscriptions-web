package com.artvenn.reading.account

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The logic cases of apps/web/features/auth/account-security.test.tsx (B33, rulings 8 and 25).
 * Busy gates, focus and rendering are app concerns.
 */
class AccountSecurityTest {
    private val now = 1_790_000_000_000L
    private val challengeId = "challenge-0123456789abcdef0123456789abcdef"

    private val account = SecurityAccount(
        userId = ALICE.id,
        email = FactorStatus(usable = true, state = FactorState.VERIFIED, version = 1, masked = "a***@example.com"),
        phone = FactorStatus(usable = false, state = FactorState.UNBOUND, version = 0, masked = null),
        emailCapability = true,
        phoneCapability = true,
    )
    private val linked = account.copy(phone = FactorStatus(true, FactorState.VERIFIED, 4, "138****8000"))

    private fun ok() = AuthAnswer.Status(200)

    private fun challengeBody(resendAt: String? = "2026-09-30T00:00:07Z") =
        ChallengeAnswer(challengeId, "a***@example.com", resendAt, SYNTHETIC_PROOF)

    private fun begin(action: FactorAction, target: AuthChannel, of: SecurityAccount = account, remembered: Long = 0): FactorFlow =
        FactorRules.begin(action, target, of, remembered).first!!

    // "binds a phone to the current account instead of registering"
    @Test
    fun bindsAPhoneThroughProofIdentifierAndFactor() {
        val flow = begin(FactorAction.LINK, AuthChannel.PHONE)
        assertEquals(AuthChannel.EMAIL, flow.proof)
        assertEquals(FactorStep.PROOF, flow.step)
        assertEquals(0, flow.expectedVersion)
        assertTrue(FactorRules.sendsProofAtBegin(flow, now))
        assertTrue(FactorRules.showsProgress(flow))
        val proofSent = (FactorRules.challenge(flow, FactorStep.PROOF, ok(), challengeBody(), now) as SecurityChallengeResult.Accepted).flow
        assertTrue(FactorRules.canSubmitCode(proofSent, "123456", restartRequired = false))
        assertFalse(FactorRules.canSubmitCode(proofSent, "12345", restartRequired = false))
        val identifier = (FactorRules.proofVerified(proofSent, ok(), "reauthenticated", SYNTHETIC_PROOF) as ProofVerified.Identifier).flow
        assertEquals(FactorStep.IDENTIFIER, identifier.step)
        assertNull(identifier.challenge)
        assertEquals(0, identifier.resendAtMillis)
        assertEquals(SYNTHETIC_PROOF, identifier.reauth!!.value)
        assertFalse(identifier.toString().contains("synthetic_"))
        assertTrue(FactorRules.canSendFactor(identifier, now, restartRequired = false))
        val factor = (FactorRules.challenge(identifier, FactorStep.FACTOR, ok(), challengeBody(), now) as SecurityChallengeResult.Accepted).flow
        assertEquals(FactorStep.FACTOR, factor.step)
        assertEquals(FactorSuccess.LINKED, FactorRules.success(factor.action))
    }

    // "shows last-factor protection without creating an account"
    @Test
    fun provesUnlinkWithTheTargetWhenItIsTheOnlyUsableFactorAndShowsTheRefusal() {
        val flow = begin(FactorAction.UNLINK, AuthChannel.EMAIL)
        assertEquals(AuthChannel.EMAIL, flow.proof)
        assertFalse(FactorRules.showsProgress(flow))
        val sent = (FactorRules.challenge(flow, FactorStep.PROOF, ok(), challengeBody(), now) as SecurityChallengeResult.Accepted).flow
        val unlink = assertIs<ProofVerified.Unlink>(FactorRules.proofVerified(sent, ok(), "reauthenticated", SYNTHETIC_PROOF))
        assertEquals(AuthChannel.EMAIL, unlink.channel)
        assertEquals(ReauthProof(SYNTHETIC_PROOF), unlink.reauth)
        assertEquals(1, unlink.expectedVersion)
        assertFalse(unlink.toString().contains("synthetic_"))
        assertEquals(SecurityFailure(SecurityMessage.LAST_FACTOR), SecurityReasons.failure(AuthAnswer.Status(409, "AUTH_LAST_FACTOR")))
    }

    // proofFor: link and unlink use the other usable channel; replace uses the target.
    @Test
    fun choosesTheProofChannelAsTheWebDoes() {
        assertEquals(ProofChoice.Proof(AuthChannel.PHONE), FactorRules.proofFor(FactorAction.UNLINK, AuthChannel.EMAIL, linked))
        assertEquals(ProofChoice.Proof(AuthChannel.EMAIL), FactorRules.proofFor(FactorAction.LINK, AuthChannel.PHONE, account))
        assertEquals(ProofChoice.Proof(AuthChannel.EMAIL), FactorRules.proofFor(FactorAction.REPLACE, AuthChannel.EMAIL, linked))
        val none = account.copy(email = account.email.copy(usable = false))
        assertEquals(ProofChoice.Refused(SecurityMessage.KEEP_ONE_FACTOR), FactorRules.proofFor(FactorAction.LINK, AuthChannel.PHONE, none))
    }

    // "does not substitute the other factor when the old target cannot be verified"
    @Test
    fun refusesAReplacementWhoseOldTargetCannotBeVerified() {
        val unusable = linked.copy(email = linked.email.copy(usable = false))
        val (flow, choice) = FactorRules.begin(FactorAction.REPLACE, AuthChannel.EMAIL, unusable, 0)
        assertNull(flow)
        assertEquals(ProofChoice.Refused(SecurityMessage.REPLACE_PROOF_UNAVAILABLE), choice)
    }

    // "uses the server resend deadline and preserves it across cancel and reopen"
    @Test
    fun remembersTheProofCooldownAcrossCancelAndReopen() {
        val start = ChallengeRules.parseInstantMillis("2026-09-30T00:00:00Z")!!
        val sent = (FactorRules.challenge(begin(FactorAction.REPLACE, AuthChannel.EMAIL, linked), FactorStep.PROOF, ok(), challengeBody(), start) as SecurityChallengeResult.Accepted).flow
        assertEquals(7, ChallengeRules.cooldownSeconds(sent.resendAtMillis, start))
        val reopened = begin(FactorAction.REPLACE, AuthChannel.EMAIL, linked, remembered = sent.resendAtMillis)
        assertFalse(FactorRules.sendsProofAtBegin(reopened, start + 1_000))
        assertTrue(FactorRules.sendsProofAtBegin(reopened, start + 7_000))
    }

    // Ruling 8: 账号与安全 falls back to 60 s when resendAvailableAt is missing or unparseable.
    @Test
    fun fallsBackToSixtySecondsWithoutADeadline() {
        val flow = begin(FactorAction.LINK, AuthChannel.PHONE)
        val sent = (FactorRules.challenge(flow, FactorStep.PROOF, ok(), challengeBody(resendAt = null), now) as SecurityChallengeResult.Accepted).flow
        assertEquals(now + 60_000, sent.resendAtMillis)
        val garbled = (FactorRules.challenge(flow, FactorStep.PROOF, ok(), challengeBody(resendAt = "soon"), now) as SecurityChallengeResult.Accepted).flow
        assertEquals(now + 60_000, garbled.resendAtMillis)
    }

    @Test
    fun refusesAChallengeAnswerWithoutItsIdOrContinuation() {
        val flow = begin(FactorAction.LINK, AuthChannel.PHONE)
        assertEquals(
            SecurityChallengeResult.Failed(SecurityFailure(SecurityMessage.CHALLENGE_CANNOT_CONTINUE)),
            FactorRules.challenge(flow, FactorStep.PROOF, ok(), ChallengeAnswer(challengeId, "m", null, null), now),
        )
        assertEquals(
            SecurityChallengeResult.Failed(SecurityFailure(SecurityMessage.CHALLENGE_CANNOT_CONTINUE)),
            FactorRules.challenge(flow, FactorStep.PROOF, ok(), null, now),
        )
    }

    // "offers a fresh account read after AUTH_PROOF_REJECTED / AUTH_STALE_VERSION without claiming success"
    @Test
    fun requiresARestartAfterTheFourRestartReasons() {
        for (reason in listOf("AUTH_PROOF_REJECTED", "AUTH_STALE_VERSION", "AUTH_UNAUTHENTICATED", "AUTH_PROVENANCE_REJECTED")) {
            assertTrue(SecurityReasons.failure(reason).restartRequired, reason)
        }
        assertFalse(SecurityReasons.failure("AUTH_IDENTIFIER_CONFLICT").restartRequired)
        // Ruling 28 replaces the copy of STALE_VERSION; the key stays.
        assertEquals(SecurityMessage.STALE_VERSION, SecurityReasons.failure("AUTH_STALE_VERSION").message)
        val factor = (FactorRules.challenge(begin(FactorAction.REPLACE, AuthChannel.EMAIL, linked).copy(step = FactorStep.IDENTIFIER, reauth = ReauthProof(SYNTHETIC_PROOF)), FactorStep.FACTOR, ok(), challengeBody(), now) as SecurityChallengeResult.Accepted).flow
        assertFalse(FactorRules.canSubmitCode(factor, "123456", restartRequired = true))
    }

    // "keeps the original binding on conflict and permits editing the new contact"
    @Test
    fun editsTheNewContactKeepingTheCooldown() {
        val identifier = begin(FactorAction.REPLACE, AuthChannel.EMAIL, linked).copy(step = FactorStep.IDENTIFIER, reauth = ReauthProof(SYNTHETIC_PROOF))
        val factor = (FactorRules.challenge(identifier, FactorStep.FACTOR, ok(), challengeBody(), now) as SecurityChallengeResult.Accepted).flow
        assertEquals(SecurityFailure(SecurityMessage.IDENTIFIER_CONFLICT), SecurityReasons.failure(AuthAnswer.Status(409, "AUTH_IDENTIFIER_CONFLICT")))
        val edited = FactorRules.editIdentifier(factor)
        assertEquals(FactorStep.IDENTIFIER, edited.step)
        assertEquals(factor.resendAtMillis, edited.resendAtMillis)
        assertFalse(FactorRules.canSendFactor(edited, factor.resendAtMillis - 1, restartRequired = false))
        assertTrue(FactorRules.canSendFactor(edited, factor.resendAtMillis, restartRequired = false))
        assertEquals(FactorSuccess.REPLACED, FactorRules.success(FactorAction.REPLACE))
    }

    // "blocks another replacement until a stale account refresh finishes": the next flow takes
    // the refreshed version.
    @Test
    fun takesTheExpectedVersionFromTheAccountRead() {
        val refreshed = linked.copy(email = linked.email.copy(version = 9))
        assertEquals(9, begin(FactorAction.REPLACE, AuthChannel.EMAIL, refreshed).expectedVersion)
    }

    // "rejects account data belonging to a different viewer" and "ignores late successful
    // completion after the viewer changes"
    @Test
    fun usesAnAccountReadOnlyForTheShownAccount() {
        assertTrue(FactorRules.matches(account, ALICE.id))
        assertFalse(FactorRules.matches(account, BOB.id))
        assertTrue(FactorRules.matches(account, null))
    }

    // "reports rate limits without pretending a code was sent"
    @Test
    fun reportsRateLimitsWithoutAChallenge() {
        val result = FactorRules.challenge(begin(FactorAction.LINK, AuthChannel.PHONE), FactorStep.PROOF, AuthAnswer.Status(429, "AUTH_RATE_LIMITED"), null, now)
        assertEquals(SecurityChallengeResult.Failed(SecurityFailure(SecurityMessage.RATE_LIMITED)), result)
    }

    // "recovers from network failure without hiding the error or holding the gate"
    @Test
    fun showsTheNetworkCopyForAThrownRequest() {
        assertEquals(SecurityFailure(SecurityMessage.NETWORK), SecurityReasons.failure(AuthAnswer.Thrown))
        assertEquals(SecurityFailure(SecurityMessage.NETWORK), SecurityReasons.failure(AuthAnswer.TimedOut))
        assertIs<ProofVerified.Failed>(FactorRules.proofVerified(begin(FactorAction.LINK, AuthChannel.PHONE), AuthAnswer.Thrown, null, null))
    }

    // "makes unavailable challenge failures visible and supports an explicit retry"
    @Test
    fun showsUnavailableAndUnmappedFailures() {
        assertEquals(SecurityFailure(SecurityMessage.CHANNEL_UNAVAILABLE), SecurityReasons.failure("AUTH_CHANNEL_UNAVAILABLE"))
        assertEquals(SecurityFailure(SecurityMessage.FALLBACK), SecurityReasons.failure(AuthAnswer.Status(503)))
        assertEquals(SecurityFailure(SecurityMessage.FALLBACK), SecurityReasons.failure("AUTH_SOURCE_UNTRUSTED"))
    }

    @Test
    fun continuesOnlyAReauthenticatedProof() {
        val sent = (FactorRules.challenge(begin(FactorAction.LINK, AuthChannel.PHONE), FactorStep.PROOF, ok(), challengeBody(), now) as SecurityChallengeResult.Accepted).flow
        assertEquals(ProofVerified.Failed(SecurityFailure(SecurityMessage.PROOF_CANNOT_CONTINUE)), FactorRules.proofVerified(sent, ok(), "signed_in", SYNTHETIC_PROOF))
        assertEquals(ProofVerified.Failed(SecurityFailure(SecurityMessage.PROOF_CANNOT_CONTINUE)), FactorRules.proofVerified(sent, ok(), "reauthenticated", null))
        assertEquals(
            ProofVerified.Failed(SecurityFailure(SecurityMessage.CODE_INVALID)),
            FactorRules.proofVerified(sent, AuthAnswer.Status(422, "AUTH_CODE_INVALID"), null, null),
        )
    }

    // B33 rows: 绑定 for unbound; 换绑 and 解除 for verified or pending; nothing when unavailable
    // or when the channel's capability is off.
    @Test
    fun offersTheRowActionsByState() {
        assertEquals(listOf(FactorAction.LINK), FactorRules.actions(account.phone, true))
        assertEquals(listOf(FactorAction.REPLACE, FactorAction.UNLINK), FactorRules.actions(account.email, true))
        assertEquals(listOf(FactorAction.REPLACE, FactorAction.UNLINK), FactorRules.actions(account.email.copy(state = FactorState.PENDING), true))
        assertTrue(FactorRules.actions(account.email.copy(state = FactorState.UNAVAILABLE), true).isEmpty())
        assertTrue(FactorRules.actions(account.email.copy(state = FactorState.UNKNOWN), true).isEmpty())
        assertTrue(FactorRules.actions(account.email, false).isEmpty())
        assertEquals(FactorState.UNKNOWN, FactorState.fromWire("frozen"))
        assertEquals(FactorState.PENDING, FactorState.fromWire("pending"))
    }

    // Ruling 25 through the step machine: after an uncertain unlink answer the flow keeps the proof,
    // submit resends unlinkAuthFactor with the same key and payload (never a second verify of the
    // used proof code), and a definite answer drops both.
    @Test
    fun retriesAnUncertainUnlinkWithTheSameKeyAndPayload() {
        var next = 0
        val keys = SecurityKeys { "key-${next++}" }
        fun payload(flow: FactorFlow) = "${flow.target.wire}|${flow.expectedVersion}|${flow.reauth!!.value}"

        val sent = (FactorRules.challenge(begin(FactorAction.UNLINK, AuthChannel.EMAIL, linked), FactorStep.PROOF, ok(), challengeBody(), now) as SecurityChallengeResult.Accepted).flow
        assertFalse(sent.unlinkSent)
        val proven = assertIs<ProofVerified.Unlink>(FactorRules.proofVerified(sent, ok(), "reauthenticated", SYNTHETIC_PROOF)).flow
        assertTrue(proven.unlinkSent)
        assertEquals(FactorStep.PROOF, proven.step)
        val first = keys.keyFor(SecurityOperation.UNLINK_FACTOR, payload(proven))

        // A thrown request: the flow keeps the proof; submit retries the unlink, not the verify.
        keys.settle(SecurityOperation.UNLINK_FACTOR, AuthAnswer.Thrown)
        val retry = FactorRules.unlinkAnswered(proven, AuthAnswer.Thrown)
        assertEquals(proven, retry)
        assertEquals(SecurityFailure(SecurityMessage.NETWORK), SecurityReasons.failure(AuthAnswer.Thrown))
        assertFalse(FactorRules.canSubmitCode(retry, "123456", restartRequired = false))
        assertTrue(FactorRules.canRetryUnlink(retry, restartRequired = false))
        assertFalse(FactorRules.canRetryUnlink(retry, restartRequired = true))
        assertEquals(first, keys.keyFor(SecurityOperation.UNLINK_FACTOR, payload(retry)))

        // An unmapped 502 is uncertain as well; the second retry still reuses the key.
        keys.settle(SecurityOperation.UNLINK_FACTOR, AuthAnswer.Status(502))
        val again = FactorRules.unlinkAnswered(retry, AuthAnswer.Status(502))
        assertTrue(FactorRules.canRetryUnlink(again, restartRequired = false))
        assertEquals(first, keys.keyFor(SecurityOperation.UNLINK_FACTOR, payload(again)))

        // The 200 recovers the grant and the flow completes.
        keys.settle(SecurityOperation.UNLINK_FACTOR, ok())
        assertEquals(FactorSuccess.UNLINKED, FactorRules.success(again.action))
    }

    @Test
    fun dropsTheUnlinkProofAfterADefiniteAnswer() {
        var next = 0
        val keys = SecurityKeys { "key-${next++}" }
        val sent = (FactorRules.challenge(begin(FactorAction.UNLINK, AuthChannel.EMAIL, linked), FactorStep.PROOF, ok(), challengeBody(), now) as SecurityChallengeResult.Accepted).flow
        val proven = assertIs<ProofVerified.Unlink>(FactorRules.proofVerified(sent, ok(), "reauthenticated", SYNTHETIC_PROOF)).flow
        val first = keys.keyFor(SecurityOperation.UNLINK_FACTOR, "payload")
        val refused = AuthAnswer.Status(409, "AUTH_LAST_FACTOR")
        keys.settle(SecurityOperation.UNLINK_FACTOR, refused)
        val back = FactorRules.unlinkAnswered(proven, refused)
        assertFalse(back.unlinkSent)
        assertNull(back.reauth)
        assertEquals(sent, back)
        assertFalse(FactorRules.canRetryUnlink(back, restartRequired = false))
        assertTrue(FactorRules.canSubmitCode(back, "123456", restartRequired = false))
        assertNotEquals(first, keys.keyFor(SecurityOperation.UNLINK_FACTOR, "payload"))
        // A new proof code also gives a held proof up.
        val resent = (FactorRules.challenge(proven, FactorStep.PROOF, ok(), challengeBody(), now) as SecurityChallengeResult.Accepted).flow
        assertFalse(resent.unlinkSent)
    }

    // auth-flow keys vs 账号与安全: a fresh key per request (Web; "starts binding on a plain-HTTP
    // LAN origin" only checks that a key exists).
    @Test
    fun mintsAFreshKeyForEveryChallengeAndVerify() {
        var next = 0
        val keys = SecurityKeys { "key-${next++}" }
        val first = keys.keyFor(SecurityOperation.CHALLENGE, "p")
        keys.settle(SecurityOperation.CHALLENGE, AuthAnswer.Thrown)
        assertNotEquals(first, keys.keyFor(SecurityOperation.CHALLENGE, "p"))
        val verify = keys.keyFor(SecurityOperation.VERIFY, "p")
        keys.settle(SecurityOperation.VERIFY, AuthAnswer.Thrown)
        assertNotEquals(verify, keys.keyFor(SecurityOperation.VERIFY, "p"))
    }

    // Ruling 25 (native; the Web mints a new key per tap): the factor commands keep their key and
    // payload after an uncertain answer, and drop it after a definite one.
    @Test
    fun keepsTheFactorCommandKeyAfterAnUncertainAnswer() {
        var next = 0
        val keys = SecurityKeys { "key-${next++}" }
        for (operation in listOf(SecurityOperation.COMPLETE_FACTOR, SecurityOperation.UNLINK_FACTOR)) {
            val first = keys.keyFor(operation, "payload")
            keys.settle(operation, AuthAnswer.Thrown)
            assertEquals(first, keys.keyFor(operation, "payload"))
            keys.settle(operation, AuthAnswer.TimedOut)
            assertEquals(first, keys.keyFor(operation, "payload"))
            keys.settle(operation, AuthAnswer.Status(502))
            assertEquals(first, keys.keyFor(operation, "payload"))
            // A changed payload is a new request.
            assertNotEquals(first, keys.keyFor(operation, "other"))
            keys.settle(operation, AuthAnswer.Status(409, "AUTH_STALE_VERSION"))
            assertNotEquals(first, keys.keyFor(operation, "payload"))
        }
        val held = keys.keyFor(SecurityOperation.COMPLETE_FACTOR, "x")
        keys.settle(SecurityOperation.COMPLETE_FACTOR, AuthAnswer.Thrown)
        keys.clear()
        assertNotEquals(held, keys.keyFor(SecurityOperation.COMPLETE_FACTOR, "x"))
    }
}
