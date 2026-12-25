package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A synthetic session credential in the published 43-character grammar. */
private const val SYNTHETIC_SESSION = "synthetic_sssssssssssssssssssssssssssssssss"

/** A synthetic auth proof in the published 43-character grammar. */
private const val SYNTHETIC_PROOF = "synthetic_ppppppppppppppppppppppppppppppppp"

/** A synthetic password. */
private const val SYNTHETIC_PASSWORD = "synthetic_Password1"

private val ACCOUNT_ID = "user-" + "0123456789abcdef".repeat(2)
private val WORK_ID = "work-" + "fedcba9876543210".repeat(2)
private val CHALLENGE_ID = "challenge-" + "a".repeat(32)
private val MEDIA_ID = "user-media-" + "b".repeat(32)
private const val KEY = "123e4567-e89b-42d3-a456-426614174000"

private fun session(
    credential: String = SYNTHETIC_SESSION,
    expiresAt: String = "2027-01-02T03:04:05Z",
    profileId: String = ACCOUNT_ID,
    handle: String = "moya",
): String =
    """{"token":"$credential","expiresAt":"$expiresAt","profile":{"id":"$profileId","handle":"$handle","displayName":"墨"},"lineage":"x"}"""

private val CAPABILITIES = """
    {"profile":"full-local","email":{"available":true,"reason":null},"phone":{"available":false,"reason":"未开放"},
     "developmentOnly":false,"password":{"available":true,"identifiers":["email","phone","handle"],"reason":null},
     "registration":{"available":true,"agreement":{"version":"v6","title":"协议","body":"正文"},"reason":null,
                     "invitationRequired":true},"sso":{"available":false}}
""".trimIndent()

private fun factor(channel: String, state: String) =
    """{"channel":"$channel","state":"$state","masked":${if (state == "unbound") "null" else "\"m***\""},"usable":true,"version":2}"""

private val ACCOUNT = """{"userId":"$ACCOUNT_ID","email":${factor("email", "verified")},"phone":${factor("phone", "unbound")},
    "capabilities":{"profile":"email-first","email":{"available":true,"reason":null},"phone":{"available":true,"reason":null},
    "developmentOnly":true}}"""

class SessionDtoCodecTest {
    @Test
    fun capabilitiesReadTolerantlyAndAnUnfamiliarProfileIsUnknown() {
        val capabilities = PublicApiDtoCodec.decodeAuthCapabilities(CAPABILITIES)
        assertEquals(AuthCapabilityProfile.FULL_LOCAL, capabilities.profile)
        assertEquals(AuthChannelCapability(false, "未开放"), capabilities.phone)
        assertEquals(
            listOf(PasswordIdentifier.EMAIL, PasswordIdentifier.PHONE, PasswordIdentifier.HANDLE),
            capabilities.password?.identifiers,
        )
        assertEquals("v6", capabilities.registration?.agreement?.version)
        assertEquals(true, capabilities.registration?.invitationRequired)

        val future = PublicApiDtoCodec.decodeAuthCapabilities(
            CAPABILITIES.replace("\"full-local\"", "\"passkey-first\"").replace("\"handle\"]", "\"passkey\"]"),
        )
        assertEquals(AuthCapabilityProfile.UNKNOWN, future.profile)
        assertEquals(PasswordIdentifier.UNKNOWN, future.password?.identifiers?.last())

        val bare = PublicApiDtoCodec.decodeAuthCapabilities(
            """{"profile":"password-only","email":{"available":false,"reason":null},"phone":{"available":false,"reason":null},
               "developmentOnly":true,"password":null,"registration":null}""",
        )
        assertNull(bare.password)
        assertNull(bare.registration)
        val closed = PublicApiDtoCodec.decodeAuthCapabilities(
            CAPABILITIES.replace(
                Regex("\"registration\":\\{.*?\"invitationRequired\":true\\}", RegexOption.DOT_MATCHES_ALL),
                "\"registration\":{\"available\":false,\"agreement\":null,\"reason\":\"暂停注册\"}",
            ),
        )
        assertEquals(RegistrationCapability(false, null, "暂停注册"), closed.registration)
    }

    @Test
    fun capabilitiesKeepThePublishedRequiredShape() {
        val broken = listOf(
            CAPABILITIES.replace("\"email\":{\"available\":true,\"reason\":null},", ""),
            CAPABILITIES.replace("\"developmentOnly\":false", "\"developmentOnly\":\"false\""),
            CAPABILITIES.replace("\"phone\":{\"available\":false,\"reason\":\"未开放\"}", "\"phone\":{\"available\":false}"),
            CAPABILITIES.replace("\"agreement\":{\"version\":\"v6\",\"title\":\"协议\",\"body\":\"正文\"}", "\"agreement\":null"),
            CAPABILITIES.replace("\"profile\":\"full-local\"", "\"profile\":null"),
        )
        for (body in broken) assertSanitized { PublicApiDtoCodec.decodeAuthCapabilities(body) }
    }

    @Test
    fun verifyOutcomesSelectTheirVariantAndAnUnfamiliarOutcomeIsUnknown() {
        val signedIn = PublicApiDtoCodec.decodeVerifyResult("""{"outcome":"signed_in","session":${session()}}""")
        assertIs<AuthVerifyResult.SignedIn>(signedIn)
        assertEquals(SessionCredential(SYNTHETIC_SESSION), signedIn.session.credential)
        assertEquals(PublicUserProfile(ACCOUNT_ID, "moya", "墨"), signedIn.session.profile)

        val registration = PublicApiDtoCodec.decodeVerifyResult(
            """{"outcome":"registration_required","handoffToken":"$SYNTHETIC_PROOF","channel":"phone","maskedTarget":"138****0000"}""",
        )
        assertEquals(AuthVerifyResult.RegistrationRequired(AuthProof(SYNTHETIC_PROOF), AuthChannel.PHONE, "138****0000"), registration)
        val reset = PublicApiDtoCodec.decodeVerifyResult(
            """{"outcome":"password_reset_required","handoffToken":"$SYNTHETIC_PROOF","channel":"pager","maskedTarget":"m"}""",
        )
        assertEquals(AuthChannel.UNKNOWN, (reset as AuthVerifyResult.PasswordResetRequired).channel)
        assertEquals(
            AuthVerifyResult.AlreadyRegistered(AuthChannel.EMAIL),
            PublicApiDtoCodec.decodeVerifyResult("""{"outcome":"already_registered","channel":"email","hint":1}"""),
        )
        assertEquals(
            AuthVerifyResult.Reauthenticated(AuthProof(SYNTHETIC_PROOF)),
            PublicApiDtoCodec.decodeVerifyResult("""{"outcome":"reauthenticated","reauthToken":"$SYNTHETIC_PROOF"}"""),
        )
        assertEquals(
            AuthVerifyResult.Unknown,
            PublicApiDtoCodec.decodeVerifyResult("""{"outcome":"second_factor_required","session":null}"""),
        )
    }

    @Test
    fun verifyOutcomesRejectMalformedVariantsAndGrants() {
        val broken = listOf(
            """{"session":${session()}}""",
            """{"outcome":1}""",
            """[]""",
            """{"outcome":"signed_in"}""",
            """{"outcome":"signed_in","session":${session(credential = SYNTHETIC_SESSION.dropLast(1))}}""",
            """{"outcome":"signed_in","session":${session(credential = SYNTHETIC_SESSION + "s")}}""",
            """{"outcome":"signed_in","session":${session(credential = SYNTHETIC_SESSION.dropLast(1) + ".")}}""",
            """{"outcome":"signed_in","session":${session(expiresAt = "soon")}}""",
            """{"outcome":"signed_in","session":${session(profileId = "")}}""",
            """{"outcome":"signed_in","session":${session(profileId = "user one")}}""",
            """{"outcome":"signed_in","session":${session(profileId = "user\u3000one")}}""",
            """{"outcome":"signed_in","session":${session(profileId = "u".repeat(129))}}""",
            """{"outcome":"signed_in","session":${session(handle = "Moya")}}""",
            """{"outcome":"reauthenticated","reauthToken":"short"}""",
            """{"outcome":"registration_required","handoffToken":"$SYNTHETIC_PROOF","channel":"email"}""",
        )
        for (body in broken) assertSanitized { PublicApiDtoCodec.decodeVerifyResult(body) }
    }

    @Test
    fun sessionResultsChallengesAndResetsReadTheirFields() {
        val registered = PublicApiDtoCodec.decodeSessionResult("""{"outcome":"registered","session":${session()}}""")
        assertEquals("2027-01-02T03:04:05Z", registered.session.expiresAt)
        val signedIn = PublicApiDtoCodec.decodeSessionResult(
            """{"outcome":"signed_in","session":${session().replace("\"displayName\":\"墨\"", "\"displayName\":\"墨\",\"studioName\":null")}}""",
        )
        assertNull(signedIn.session.profile.studioName)
        assertSanitized { PublicApiDtoCodec.decodeSessionResult("""{"outcome":"signed_in"}""") }

        val challenge = PublicApiDtoCodec.decodeChallengeAccepted(
            """{"challengeId":"$CHALLENGE_ID","maskedTarget":"m***","resendAvailableAt":null,"continuationToken":"$SYNTHETIC_PROOF","x":1}""",
        )
        assertEquals(AuthChallengeAccepted(CHALLENGE_ID, "m***", null, AuthProof(SYNTHETIC_PROOF)), challenge)
        assertNull(PublicApiDtoCodec.decodeChallengeAccepted("""{"challengeId":"$CHALLENGE_ID","maskedTarget":"m"}""").continuation)
        assertSanitized {
            PublicApiDtoCodec.decodeChallengeAccepted("""{"challengeId":"$CHALLENGE_ID","maskedTarget":"m","continuationToken":"x"}""")
        }

        assertEquals(AuthPasswordResetResult(true), PublicApiDtoCodec.decodePasswordResetResult("""{"reset":true}"""))
        assertSanitized { PublicApiDtoCodec.decodePasswordResetResult("""{"reset":false}""") }
        assertSanitized { PublicApiDtoCodec.decodePasswordResetResult("""{}""") }
    }

    @Test
    fun accountSecurityFactorsAndTheReissuedSessionRead() {
        val account = PublicApiDtoCodec.decodeAccountSecurity(ACCOUNT)
        assertEquals(AuthFactor(AuthChannel.EMAIL, AuthFactorState.VERIFIED, "m***", true, 2), account.email)
        assertNull(account.phone.masked)
        assertNull(account.capabilities.password)
        val future = PublicApiDtoCodec.decodeAccountSecurity(ACCOUNT.replace("\"verified\"", "\"locked\""))
        assertEquals(AuthFactorState.UNKNOWN, future.email.state)
        assertSanitized { PublicApiDtoCodec.decodeAccountSecurity(ACCOUNT.replace("\"version\":2", "\"version\":2.5")) }

        val updated = PublicApiDtoCodec.decodeFactorUpdated("""{"outcome":"updated","account":$ACCOUNT,"session":${session()}}""")
        assertEquals(ACCOUNT_ID, updated.account.userId)
        assertEquals(SessionCredential(SYNTHETIC_SESSION), updated.session.credential)
        assertSanitized { PublicApiDtoCodec.decodeFactorUpdated("""{"outcome":"updated","account":$ACCOUNT}""") }

        val user = PublicApiDtoCodec.decodeCurrentUser("""{"id":"$ACCOUNT_ID","handle":"moya","displayName":"墨","studioName":"墨斋","role":"x"}""")
        assertEquals("墨斋", user.studioName)
        assertSanitized { PublicApiDtoCodec.decodeCurrentUser("""{"id":"$ACCOUNT_ID","handle":"moya"}""") }
    }

    @Test
    fun commandAnswersReadStrictlyWhereTheWebDoes() {
        assertEquals(SavedResult(true), PublicApiDtoCodec.decodeSaved("""{"saved":true,"extra":1}"""))
        assertSanitized { PublicApiDtoCodec.decodeSaved("""{"saved":false}""") }
        assertSanitized { PublicApiDtoCodec.decodeSaved("""{"saved":"true"}""") }

        val merged = PublicApiDtoCodec.decodeGuestFavoriteMerge(
            """{"acknowledged":[{"type":"work","id":"$WORK_ID"},{"type":"thread","id":"t"}]}""",
        )
        assertEquals(listOf(ContentTargetType.WORK, ContentTargetType.UNKNOWN), merged.acknowledged.map { it.type })

        assertNull(PublicApiDtoCodec.decodeAvatarUpdate("""{"nextChangeAt":null}""").nextChangeAt)
        assertEquals("2026-12-04T00:00:00Z", PublicApiDtoCodec.decodeAvatarUpdate("""{"nextChangeAt":"2026-12-04T00:00:00Z"}""").nextChangeAt)

        assertEquals(
            MEDIA_ID,
            PublicApiDtoCodec.decodeUploadedMedia(
                """{"id":"$MEDIA_ID","src":"/api/community/media/$MEDIA_ID","width":1,"height":1,"renditions":null}""",
            ).id,
        )
        assertSanitized { PublicApiDtoCodec.decodeUploadedMedia("""{"id":"media-1"}""") }
    }

    @Test
    fun requestsEncodeThePublishedFieldNamesAndNulls() {
        val proof = AuthProof(SYNTHETIC_PROOF)
        assertEquals(
            """{"channel":"email","purpose":"replace","idempotencyKey":"$KEY","identifier":"n@example.test","reauthToken":"$SYNTHETIC_PROOF"}""",
            PublicApiDtoCodec.encodeChallengeRequest(
                AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.REPLACE, KEY, "n@example.test", null, proof),
            ),
        )
        assertEquals(
            """{"challengeId":"$CHALLENGE_ID","code":"012345","continuationToken":"$SYNTHETIC_PROOF","idempotencyKey":"$KEY"}""",
            PublicApiDtoCodec.encodeVerifyRequest(AuthVerifyRequest(CHALLENGE_ID, "012345", proof, KEY)),
        )
        assertEquals(
            """{"channel":"handle","identifier":"moya","password":"$SYNTHETIC_PASSWORD","idempotencyKey":"$KEY"}""",
            PublicApiDtoCodec.encodePasswordLoginRequest(AuthPasswordLoginRequest(PasswordIdentifier.HANDLE, "moya", SYNTHETIC_PASSWORD, KEY)),
        )
        assertEquals(
            """{"handoffToken":"$SYNTHETIC_PROOF","displayName":"墨","idempotencyKey":"$KEY","agreement":true}""",
            PublicApiDtoCodec.encodeRegistrationRequest(AuthRegistrationRequest(proof, "墨", KEY)),
        )
        assertEquals(
            """{"requestId":"$KEY","mediaId":null}""",
            PublicApiDtoCodec.encodeBackgroundUpdate(BackgroundUpdate(KEY, null)),
        )
        assertEquals(
            """{"requestId":"$KEY","displayName":"墨","bio":""}""",
            PublicApiDtoCodec.encodeProfileUpdate(ProfileUpdate(KEY, "墨", "")),
        )
        assertEquals(
            """{"requestId":"$KEY","target":{"type":"catalog","id":"碑"},"enabled":false}""",
            PublicApiDtoCodec.encodeContentRelationUpdate(ContentRelationUpdate(KEY, ContentTarget(ContentTargetType.CATALOG, "碑"), false)),
        )
        assertEquals(
            """{"channel":"phone","reauthToken":"$SYNTHETIC_PROOF","expectedVersion":1,"idempotencyKey":"$KEY"}""",
            PublicApiDtoCodec.encodeUnlinkRequest(AuthUnlinkRequest(AuthChannel.PHONE, proof, 1, KEY)),
        )
    }

    @Test
    fun requestsRefuseWhatTheContractRefuses() {
        val proof = AuthProof(SYNTHETIC_PROOF)
        val target = ContentTarget(ContentTargetType.WORK, WORK_ID)
        val invalid: List<() -> Any> = listOf(
            { AuthChallengeRequest(AuthChannel.UNKNOWN, AuthChallengePurpose.SIGN_IN, KEY, "m") },
            { AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.SIGN_IN, "not-a-uuid", "m") },
            { AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.SIGN_IN, KEY) },
            { AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.SIGN_IN, KEY, "") },
            { AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.SIGN_IN, KEY, "m".repeat(255)) },
            { AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.SIGN_IN, KEY, "m", "i".repeat(22)) },
            { AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.REGISTER, KEY, "m", "i".repeat(21)) },
            { AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.REAUTHENTICATE, KEY, "m") },
            { AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.LINK, KEY, "m") },
            { AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.SIGN_IN, KEY, "m", null, proof) },
            { AuthVerifyRequest(CHALLENGE_ID, "12345", proof, KEY) },
            { AuthVerifyRequest(CHALLENGE_ID, "１２３４５６", proof, KEY) },
            { AuthVerifyRequest("challenge-x", "123456", proof, KEY) },
            { AuthPasswordLoginRequest(PasswordIdentifier.UNKNOWN, "m", SYNTHETIC_PASSWORD, KEY) },
            { AuthPasswordLoginRequest(PasswordIdentifier.EMAIL, "m", "P".repeat(81), KEY) },
            { AuthRegistrationRequest(proof, "", KEY) },
            { AuthRegistrationRequest(proof, "墨".repeat(41), KEY) },
            { AuthRegistrationRequest(proof, "墨", KEY, studioName = "墨斋") },
            { AuthRegistrationRequest(proof, "墨", KEY, agreementVersion = "") },
            { AuthRegistrationRequest(proof, "墨", KEY, agreement = false) },
            { AuthFactorCompleteRequest(CHALLENGE_ID, "123456", proof, proof, -1, KEY) },
            { AuthUnlinkRequest(AuthChannel.EMAIL, proof, 0, KEY) },
            { AuthUnlinkRequest(AuthChannel.UNKNOWN, proof, 1, KEY) },
            { ContentRelationUpdate(KEY, ContentTarget(ContentTargetType.UNKNOWN, "x"), true) },
            { ContentRelationUpdate(KEY, ContentTarget(ContentTargetType.WORK, "work-x"), true) },
            { ContentRelationUpdate(KEY, ContentTarget(ContentTargetType.CATALOG, "a b"), true) },
            { ContentRelationUpdate(KEY, ContentTarget(ContentTargetType.CATALOG, "a\u3000b"), true) },
            { ContentRelationUpdate(KEY, ContentTarget(ContentTargetType.CATALOG, "a\u00A0b"), true) },
            { ContentRelationUpdate(KEY, ContentTarget(ContentTargetType.CATALOG, "c".repeat(129)), true) },
            { RelationshipUpdate(KEY, "user-x", true) },
            { GuestFavoriteMerge(KEY, ACCOUNT_ID, emptyList()) },
            { GuestFavoriteMerge(KEY, ACCOUNT_ID, List(101) { target }) },
            { GuestFavoriteMerge(KEY, "u", listOf(target)) },
            { PrivacyUpdate(KEY, AuthorPrivacy(ListPrivacy.PUBLIC, ListPrivacy.UNKNOWN, ListPrivacy.PUBLIC, ListPrivacy.PUBLIC)) },
            { ProfileUpdate(KEY, "墨".repeat(41), "") },
            { ProfileUpdate(KEY, "墨", "简".repeat(501)) },
            { ProfileUpdate(KEY, "墨", "", studioNameSuffix = "斋") },
            { AvatarUpdate(KEY, "media-1") },
            { BackgroundUpdate(KEY, "media-1") },
            { BackgroundUpdate("", null) },
        )
        for (build in invalid) assertFailsWith<IllegalArgumentException> { build() }
        assertTrue(RequestIdentity.isValid(RequestIdentity.next()))
        assertNotEquals(RequestIdentity.next(), RequestIdentity.next())
    }

    @Test
    fun noCredentialProofPasswordOrCodeAppearsInToStringOrErrors() {
        val credential = SessionCredential(SYNTHETIC_SESSION)
        val proof = AuthProof(SYNTHETIC_PROOF)
        val signedIn = PublicApiDtoCodec.decodeVerifyResult("""{"outcome":"signed_in","session":${session()}}""")
        val values: List<Any> = listOf(
            credential,
            proof,
            signedIn,
            PublicApiDtoCodec.decodeSessionResult("""{"outcome":"signed_in","session":${session()}}"""),
            PublicApiDtoCodec.decodeFactorUpdated("""{"outcome":"updated","account":$ACCOUNT,"session":${session()}}"""),
            AuthVerifyResult.RegistrationRequired(proof, AuthChannel.EMAIL, "m"),
            AuthVerifyResult.Reauthenticated(proof),
            AuthChallengeAccepted(CHALLENGE_ID, "m", null, proof),
            AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.LINK, KEY, "m", null, proof),
            AuthVerifyRequest(CHALLENGE_ID, "864209", proof, KEY),
            AuthPasswordLoginRequest(PasswordIdentifier.EMAIL, "m", SYNTHETIC_PASSWORD, KEY),
            AuthRegistrationRequest(proof, "墨", KEY, SYNTHETIC_PASSWORD),
            AuthPasswordResetRequest(proof, SYNTHETIC_PASSWORD, KEY),
            AuthFactorCompleteRequest(CHALLENGE_ID, "864209", proof, proof, 1, KEY),
            AuthUnlinkRequest(AuthChannel.EMAIL, proof, 1, KEY),
        )
        for (value in values) {
            val text = value.toString()
            for (secret in listOf(SYNTHETIC_SESSION, SYNTHETIC_PROOF, SYNTHETIC_PASSWORD, "864209")) {
                assertFalse(text.contains(secret), "${value.javaClass.simpleName} shows a secret")
            }
        }
        assertEquals("SessionCredential(redacted)", credential.toString())
        assertEquals(credential, SessionCredential(SYNTHETIC_SESSION))
        assertNotEquals<Any>(credential, AuthProof(SYNTHETIC_SESSION))

        val malformed = SYNTHETIC_SESSION.dropLast(1) + "!"
        val refused = assertFailsWith<IllegalArgumentException> { SessionCredential(malformed) }
        assertFalse(refused.message.orEmpty().contains(malformed))
        val invalid = assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodeVerifyResult("""{"outcome":"signed_in","session":${session(credential = malformed)}}""")
        }
        assertNull(invalid.cause)
        assertFalse(invalid.message.orEmpty().contains(malformed))
    }

    private fun assertSanitized(decode: () -> Unit) {
        val error = assertFailsWith<InvalidPublicApiPayload>(block = decode)
        assertNull(error.cause)
    }
}
