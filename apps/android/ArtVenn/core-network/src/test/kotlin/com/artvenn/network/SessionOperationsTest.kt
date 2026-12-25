package com.artvenn.network

import com.artvenn.model.ApiErrorCode
import com.artvenn.model.AuthChallengePurpose
import com.artvenn.model.AuthChallengeRequest
import com.artvenn.model.AuthChannel
import com.artvenn.model.AuthFactorCompleteRequest
import com.artvenn.model.AuthPasswordLoginRequest
import com.artvenn.model.AuthPasswordResetRequest
import com.artvenn.model.AuthProof
import com.artvenn.model.AuthRegistrationRequest
import com.artvenn.model.AuthUnlinkRequest
import com.artvenn.model.AuthVerifyRequest
import com.artvenn.model.AuthVerifyResult
import com.artvenn.model.AuthorPrivacy
import com.artvenn.model.AvatarUpdate
import com.artvenn.model.BackgroundUpdate
import com.artvenn.model.ContentRelationUpdate
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.GuestFavoriteMerge
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.ListPrivacy
import com.artvenn.model.PasswordIdentifier
import com.artvenn.model.PrivacyUpdate
import com.artvenn.model.ProfileUpdate
import com.artvenn.model.PublicApiDtoCodec
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.RelationshipUpdate
import com.artvenn.model.SessionCredential
import com.artvenn.model.SessionSecurity
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The requests [callEverySessionOperation] sends, so tests can compare bodies with the codec. */
internal object SessionRequests {
    val proof = AuthProof(SYNTHETIC_PROOF)
    val challenge = AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.SIGN_IN, REQUEST_ID, "m@example.test")
    val verify = AuthVerifyRequest(CHALLENGE_ID, "123456", proof, REQUEST_ID)
    val signIn = AuthPasswordLoginRequest(PasswordIdentifier.EMAIL, "m@example.test", SYNTHETIC_PASSWORD, REQUEST_ID)
    val registration = AuthRegistrationRequest(proof, "墨", REQUEST_ID, SYNTHETIC_PASSWORD)
    val reset = AuthPasswordResetRequest(proof, SYNTHETIC_PASSWORD, REQUEST_ID)
    val complete = AuthFactorCompleteRequest(CHALLENGE_ID, "123456", proof, proof, 3, REQUEST_ID)
    val unlink = AuthUnlinkRequest(AuthChannel.EMAIL, proof, 3, REQUEST_ID)
    val relation = ContentRelationUpdate(REQUEST_ID, ContentTarget(ContentTargetType.WORK, SESSION_WORK_ID), true)
    val relationship = RelationshipUpdate(REQUEST_ID, ACCOUNT_ID, true)
    val merge = GuestFavoriteMerge(REQUEST_ID, ACCOUNT_ID, listOf(ContentTarget(ContentTargetType.CATALOG, "catalog-1")))
    val privacy = PrivacyUpdate(
        REQUEST_ID,
        AuthorPrivacy(ListPrivacy.PUBLIC, ListPrivacy.PUBLIC, ListPrivacy.PRIVATE, ListPrivacy.PRIVATE),
    )
    val profile = ProfileUpdate(REQUEST_ID, "墨", "")
    val avatar = AvatarUpdate(REQUEST_ID, MEDIA_ID)
    val removeBackground = BackgroundUpdate(REQUEST_ID, null)
    val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)

    /** The JSON body the client must send for each operation [callEverySessionOperation] calls with one. */
    val bodies: Map<PublicApiOperation, String> = mapOf(
        PublicApiOperation.CREATE_SIGN_IN_CHALLENGE to PublicApiDtoCodec.encodeChallengeRequest(challenge),
        PublicApiOperation.VERIFY_SIGN_IN_CHALLENGE to PublicApiDtoCodec.encodeVerifyRequest(verify),
        PublicApiOperation.PASSWORD_SIGN_IN to PublicApiDtoCodec.encodePasswordLoginRequest(signIn),
        PublicApiOperation.REGISTER_PUBLIC_ACCOUNT to PublicApiDtoCodec.encodeRegistrationRequest(registration),
        PublicApiOperation.RESET_PUBLIC_ACCOUNT_PASSWORD to PublicApiDtoCodec.encodePasswordResetRequest(reset),
        PublicApiOperation.COMPLETE_AUTH_FACTOR to PublicApiDtoCodec.encodeFactorCompleteRequest(complete),
        PublicApiOperation.UNLINK_AUTH_FACTOR to PublicApiDtoCodec.encodeUnlinkRequest(unlink),
        PublicApiOperation.SET_CONTENT_LIKE to PublicApiDtoCodec.encodeContentRelationUpdate(relation),
        PublicApiOperation.SET_CONTENT_FAVORITE to PublicApiDtoCodec.encodeContentRelationUpdate(relation),
        PublicApiOperation.SET_FOLLOWING to PublicApiDtoCodec.encodeRelationshipUpdate(relationship),
        PublicApiOperation.SET_BLOCKING to PublicApiDtoCodec.encodeRelationshipUpdate(relationship),
        PublicApiOperation.MERGE_GUEST_FAVORITES to PublicApiDtoCodec.encodeGuestFavoriteMerge(merge),
        PublicApiOperation.UPDATE_OWN_PRIVACY to PublicApiDtoCodec.encodePrivacyUpdate(privacy),
        PublicApiOperation.UPDATE_OWN_PROFILE to PublicApiDtoCodec.encodeProfileUpdate(profile),
        PublicApiOperation.CHANGE_OWN_AVATAR to PublicApiDtoCodec.encodeAvatarUpdate(avatar),
        PublicApiOperation.CHANGE_OWN_BACKGROUND to PublicApiDtoCodec.encodeBackgroundUpdate(removeBackground),
    )
}

/** Call every A2b operation once, signed in, with the assertion wherever the client takes one. */
internal suspend fun PublicApiClient.callEverySessionOperation() {
    val credential = SessionCredential(SYNTHETIC_SESSION)
    with(SessionRequests) {
        authCapabilities()
        createSignInChallenge(challenge, null)
        verifySignInChallenge(verify)
        passwordSignIn(signIn)
        registerPublicAccount(registration)
        resetPublicAccountPassword(reset)
        completeAuthFactor(complete, credential)
        unlinkAuthFactor(unlink, credential)
        authAccountSecurity(credential)
        signOutPublicSession(credential, ACCOUNT_ID)
        currentUser(credential)
        setContentLike(relation, credential, ACCOUNT_ID)
        setContentFavorite(relation, credential, ACCOUNT_ID)
        setFollowing(relationship, credential, ACCOUNT_ID)
        setBlocking(relationship, credential, ACCOUNT_ID)
        mergeGuestFavorites(merge, credential, ACCOUNT_ID)
        updateOwnPrivacy(privacy, credential, ACCOUNT_ID)
        updateOwnProfile(profile, credential, ACCOUNT_ID)
        changeOwnAvatar(avatar, credential, ACCOUNT_ID)
        changeOwnBackground(removeBackground, credential, ACCOUNT_ID)
        uploadOwnedMedia(png, REQUEST_ID, credential, ACCOUNT_ID)
        ownBlocks(1, credential, ACCOUNT_ID)
    }
}

class SessionOperationsTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    private class Seen(
        val operation: PublicApiOperation,
        val url: String,
        val authorization: String?,
        val assertion: String?,
        val requestId: String?,
        val contentType: String?,
        val body: ByteArray,
    )

    private fun operationOf(request: HttpRequestData): PublicApiOperation = PublicApiOperation.entries.first { op ->
        op.method == request.method.value &&
            Regex("^" + op.pathTemplate.replace(Regex("\\{[A-Za-z]+\\}"), "[^/]+") + "$").matches(request.url.encodedPath)
    }

    private fun recording(seen: MutableList<Seen>, answer: (PublicApiOperation) -> Pair<Int, String>? = { null }) =
        MockEngine { request ->
            val operation = operationOf(request)
            seen += Seen(
                operation,
                request.url.toString(),
                request.headers[HttpHeaders.Authorization],
                request.headers["x-author-account"],
                request.headers["x-request-id"],
                request.body.contentType?.toString(),
                request.body.toByteArray(),
            )
            val (status, body) = answer(operation)
                ?: (operation.successStatus to requireNotNull(sessionOperationBody(operation)))
            respond(body, HttpStatusCode.fromValue(status), json)
        }

    private fun client(engine: MockEngine) =
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() })

    @Test
    fun everyRequestCarriesExactlyItsDeclaredCredentialAssertionAndBody() = runBlocking {
        val seen = mutableListOf<Seen>()
        client(recording(seen)).use { api -> api.callEverySessionOperation() }

        val sessionOperations = PublicApiOperation.entries.filter { sessionOperationBody(it) != null }.toSet()
        assertEquals(sessionOperations, seen.map { it.operation }.toSet())
        for (request in seen) {
            val op = request.operation
            val expectedBearer = op.security == SessionSecurity.REQUIRED
            assertEquals(if (expectedBearer) "Bearer $SYNTHETIC_SESSION" else null, request.authorization, op.name)
            assertEquals(if (op.acceptsAuthorAssertion) ACCOUNT_ID else null, request.assertion, op.name)
            assertFalse(request.url.contains(SYNTHETIC_SESSION) || request.url.contains(SYNTHETIC_PROOF), op.name)
            assertFalse(request.url.contains(SYNTHETIC_PASSWORD) || request.url.contains('?') && op.method == "POST", op.name)
            when (op) {
                PublicApiOperation.SIGN_OUT_PUBLIC_SESSION -> {
                    assertEquals(0, request.body.size)
                    assertNull(request.contentType)
                }
                PublicApiOperation.UPLOAD_OWNED_MEDIA -> {
                    assertEquals("image/png", request.contentType)
                    assertEquals(REQUEST_ID, request.requestId)
                    assertContentEquals(SessionRequests.png, request.body)
                }
                in SessionRequests.bodies -> {
                    assertEquals("application/json", request.contentType?.substringBefore(';'), op.name)
                    assertEquals(SessionRequests.bodies.getValue(op), request.body.decodeToString(), op.name)
                }
                else -> assertEquals(0, request.body.size, op.name)
            }
            if (op != PublicApiOperation.UPLOAD_OWNED_MEDIA) assertNull(request.requestId, op.name)
        }
        assertEquals(
            setOf("page=1", "pageSize=20"),
            seen.single { it.operation == PublicApiOperation.READ_OWN_BLOCKS }.url.substringAfter('?').split('&').toSet(),
        )
    }

    @Test
    fun theChallengeCredentialFollowsThePurposeAndVerifyNeverCarriesOne() = runBlocking {
        val seen = mutableListOf<Seen>()
        val credential = SessionCredential(SYNTHETIC_SESSION)
        val reauthenticate = AuthChallengeRequest(AuthChannel.PHONE, AuthChallengePurpose.REAUTHENTICATE, REQUEST_ID)
        val replace = AuthChallengeRequest(
            AuthChannel.EMAIL, AuthChallengePurpose.REPLACE, REQUEST_ID, "n@example.test", reauthProof = SessionRequests.proof,
        )
        client(recording(seen)).use { api ->
            api.createSignInChallenge(reauthenticate, credential)
            api.createSignInChallenge(replace, credential)
            val verified = api.verifySignInChallenge(SessionRequests.verify)
            assertEquals(AuthVerifyResult.Reauthenticated(SessionRequests.proof), verified)
            assertFailsWith<IllegalArgumentException> { api.createSignInChallenge(reauthenticate, null) }
            assertFailsWith<IllegalArgumentException> { api.createSignInChallenge(SessionRequests.challenge, credential) }
        }
        assertEquals(listOf("Bearer $SYNTHETIC_SESSION", "Bearer $SYNTHETIC_SESSION", null), seen.map { it.authorization })
        assertEquals(
            """{"channel":"phone","purpose":"reauthenticate","idempotencyKey":"$REQUEST_ID"}""",
            seen.first().body.decodeToString(),
        )
    }

    @Test
    fun signedInReadsCarryTheCredentialOnlyWhenGiven() = runBlocking {
        val seen = mutableListOf<Seen>()
        val engine = MockEngine { request ->
            seen += Seen(operationOf(request), request.url.toString(), request.headers[HttpHeaders.Authorization], null, null, null, ByteArray(0))
            respond("""{"mode":"closed_beta","access":"granted"}""", HttpStatusCode.OK, json)
        }
        client(engine).use { api ->
            api.productAccess()
            api.productAccess(SessionCredential(SYNTHETIC_SESSION))
        }
        assertEquals(listOf(null, "Bearer $SYNTHETIC_SESSION"), seen.map { it.authorization })
    }

    @Test
    fun localRefusalsSendNothing() = runBlocking {
        val seen = mutableListOf<Seen>()
        val credential = SessionCredential(SYNTHETIC_SESSION)
        client(recording(seen)).use { api ->
            for (account in listOf("", "user a", "a\r\nb", "u".repeat(129))) {
                assertFailsWith<IllegalArgumentException> { api.setContentLike(SessionRequests.relation, credential, account) }
                assertFailsWith<IllegalArgumentException> { api.signOutPublicSession(credential, account) }
            }
            assertFailsWith<IllegalArgumentException> { api.uploadOwnedMedia(ByteArray(0), REQUEST_ID, credential, ACCOUNT_ID) }
            assertFailsWith<IllegalArgumentException> {
                api.uploadOwnedMedia(ByteArray(4 * 1024 * 1024 + 1), REQUEST_ID, credential, ACCOUNT_ID)
            }
            assertFailsWith<IllegalArgumentException> { api.uploadOwnedMedia(SessionRequests.png, "not-a-uuid", credential, ACCOUNT_ID) }
            assertFailsWith<IllegalArgumentException> { api.ownBlocks(0, credential) }
            assertFailsWith<IllegalArgumentException> { api.ownBlocks(10_001, credential) }
        }
        assertTrue(seen.isEmpty())
    }

    @Test
    fun anUnexpectedSuccessStatusIsAnInvalidPayload() = runBlocking {
        val seen = mutableListOf<Seen>()
        val credential = SessionCredential(SYNTHETIC_SESSION)
        val engine = recording(seen) { op ->
            when (op) {
                PublicApiOperation.REGISTER_PUBLIC_ACCOUNT -> 200 to requireNotNull(sessionOperationBody(op))
                PublicApiOperation.UPLOAD_OWNED_MEDIA -> 200 to requireNotNull(sessionOperationBody(op))
                PublicApiOperation.SIGN_OUT_PUBLIC_SESSION -> 200 to "{}"
                PublicApiOperation.PASSWORD_SIGN_IN -> 201 to requireNotNull(sessionOperationBody(op))
                PublicApiOperation.SET_CONTENT_LIKE -> 200 to """{"saved":false}"""
                PublicApiOperation.RESET_PUBLIC_ACCOUNT_PASSWORD -> 200 to """{"reset":false}"""
                else -> null
            }
        }
        client(engine).use { api ->
            assertFailsWith<InvalidPublicApiPayload> { api.registerPublicAccount(SessionRequests.registration) }
            assertFailsWith<InvalidPublicApiPayload> { api.uploadOwnedMedia(SessionRequests.png, REQUEST_ID, credential, ACCOUNT_ID) }
            assertFailsWith<InvalidPublicApiPayload> { api.signOutPublicSession(credential, null) }
            assertFailsWith<InvalidPublicApiPayload> { api.passwordSignIn(SessionRequests.signIn) }
            assertFailsWith<InvalidPublicApiPayload> { api.setContentLike(SessionRequests.relation, credential, ACCOUNT_ID) }
            assertFailsWith<InvalidPublicApiPayload> { api.resetPublicAccountPassword(SessionRequests.reset) }
        }
        assertEquals(6, seen.size)
        // Without an assertion, no header is sent (the single retry after AUTH_ACCOUNT_SUSPENDED).
        assertNull(seen.single { it.operation == PublicApiOperation.SIGN_OUT_PUBLIC_SESSION }.assertion)
    }

    @Test
    fun refusalsExposeStatusCodeAndReasonOnceWithoutBodyOrCredential() = runBlocking {
        val seen = mutableListOf<Seen>()
        val credential = SessionCredential(SYNTHETIC_SESSION)
        val engine = recording(seen) { op ->
            when (op) {
                PublicApiOperation.SIGN_OUT_PUBLIC_SESSION ->
                    401 to """{"error":{"code":"UNAUTHENTICATED","message":"AUTH_ACCOUNT_SUSPENDED","requestId":"r"}}"""
                PublicApiOperation.PASSWORD_SIGN_IN ->
                    422 to """{"error":{"code":"INVALID_INPUT","message":"AUTH_INVALID_CREDENTIALS","requestId":"r"},"debug":"$SYNTHETIC_SESSION"}"""
                PublicApiOperation.SET_FOLLOWING -> 502 to "<html>$SYNTHETIC_SESSION</html>"
                else -> null
            }
        }
        client(engine).use { api ->
            val suspended = assertFailsWith<PublicApiFailure> { api.signOutPublicSession(credential, ACCOUNT_ID) }
            assertEquals(401, suspended.status)
            assertEquals(ApiErrorCode.UNAUTHENTICATED, suspended.code)
            assertEquals("AUTH_ACCOUNT_SUSPENDED", suspended.reason)
            val refused = assertFailsWith<PublicApiFailure> { api.passwordSignIn(SessionRequests.signIn) }
            assertEquals("AUTH_INVALID_CREDENTIALS", refused.reason)
            val gateway = assertFailsWith<PublicApiFailure> { api.setFollowing(SessionRequests.relationship, credential, ACCOUNT_ID) }
            assertNull(gateway.reason)
            for (failure in listOf(suspended, refused, gateway)) {
                assertFalse(failure.message.orEmpty().contains(SYNTHETIC_SESSION))
                assertFalse(failure.toString().contains(SYNTHETIC_SESSION))
            }
        }
        // One attempt each: no automatic retry.
        assertEquals(3, seen.size)
    }

    @Test
    fun timeoutsAreToldApartFromConnectionFailures() = runBlocking {
        val failures = ArrayDeque<Exception>(
            listOf(
                HttpRequestTimeoutException("http://127.0.0.1:3001/v1/me", 15_000L, null),
                SocketTimeoutException("read timed out"),
                ConnectTimeoutException("connect timed out", null),
                IOException("connection reset"),
            ),
        )
        var attempts = 0
        val engine = MockEngine { _ ->
            attempts++
            throw failures.removeFirst()
        }
        val credential = SessionCredential(SYNTHETIC_SESSION)
        val outcomes = mutableListOf<Boolean>()
        client(engine).use { api ->
            repeat(4) {
                val error = assertFailsWith<PublicApiUnreachable> { api.currentUser(credential) }
                assertEquals("Public API unreachable", error.message)
                assertNull(error.cause)
                outcomes += error.timedOut
            }
        }
        assertEquals(listOf(true, true, false, false), outcomes)
        assertEquals(4, attempts)
        assertIs<ReadFailure>(classifyReadFailure(PublicApiUnreachable(timedOut = true)))
        assertEquals(ReadFailure.NETWORK, classifyReadFailure(PublicApiUnreachable(timedOut = true)))
    }

    @Test
    fun factorAnswersCarryTheReissuedSession() = runBlocking {
        val seen = mutableListOf<Seen>()
        client(recording(seen)).use { api ->
            val updated = api.completeAuthFactor(SessionRequests.complete, SessionCredential(SYNTHETIC_SESSION))
            assertEquals(SessionCredential(SYNTHETIC_ROTATED), updated.session.credential)
            assertEquals(ACCOUNT_ID, updated.account.userId)
            assertFalse(updated.toString().contains(SYNTHETIC_ROTATED))
            val acknowledged = api.mergeGuestFavorites(SessionRequests.merge, SessionCredential(SYNTHETIC_SESSION), ACCOUNT_ID)
            assertEquals(listOf(ContentTargetType.CATALOG, ContentTargetType.UNKNOWN), acknowledged.map { it.type })
            assertEquals(MEDIA_ID, api.uploadOwnedMedia(SessionRequests.png, REQUEST_ID, SessionCredential(SYNTHETIC_SESSION), ACCOUNT_ID).id)
        }
    }
}
