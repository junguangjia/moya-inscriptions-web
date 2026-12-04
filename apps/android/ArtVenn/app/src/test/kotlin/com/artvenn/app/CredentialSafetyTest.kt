package com.artvenn.app

import android.app.Application
import android.os.Bundle
import android.os.Parcel
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import coil3.decode.BitmapFactoryDecoder
import com.artvenn.app.data.ACCESS
import com.artvenn.app.data.AuthResult
import com.artvenn.app.data.CAPABILITIES
import com.artvenn.app.data.CredentialFiles
import com.artvenn.app.data.FileCredentialPersistence
import com.artvenn.app.data.KeystoreCredentialCipher
import com.artvenn.app.data.LIKE
import com.artvenn.app.data.ME
import com.artvenn.app.data.PASSWORD_LOGIN
import com.artvenn.app.data.READER_ID
import com.artvenn.app.data.READER_JSON
import com.artvenn.app.data.SESSION_BACKEND
import com.artvenn.app.data.SESSION_JSON
import com.artvenn.app.data.SIGN_OUT
import com.artvenn.app.data.SYNTHETIC_PASS
import com.artvenn.app.data.SYNTHETIC_SESSION_VALUE
import com.artvenn.app.data.ScriptedBackend
import com.artvenn.app.data.SessionRequired
import com.artvenn.app.data.softwareKey
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.FakeNetwork
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.app.graph.RequestRecord
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.shell.SettingsChild
import com.artvenn.app.shell.Destination
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellViewModel
import com.artvenn.app.signin.SIGNIN_IDENTIFIER_TAG
import com.artvenn.app.signin.SIGNIN_PASSWORD_TAG
import com.artvenn.app.signin.SIGNIN_PRIMARY_TAG
import com.artvenn.model.CardMedia
import com.artvenn.model.ContentRelationUpdate
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.RequestIdentity
import com.artvenn.network.PublicApiFailure
import com.artvenn.network.PublicApiUnreachable
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.CredentialCipher
import com.artvenn.reading.account.CredentialPersistence
import com.artvenn.reading.account.CredentialRole
import com.artvenn.reading.account.CredentialStore
import com.artvenn.reading.account.CredentialStoreException
import com.artvenn.reading.account.PasswordIdentifier
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInKind
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/**
 * Credential safety (A2b r7 criterion 4): a session credential never appears in a URL the client
 * builds, a log line, an exception message or `toString` (the grant, the store records and
 * snapshot, the session transport and its identity), the saved instance state after a sign-in
 * (the shell and its layers, with the composition's saveable values), an image cache key or any
 * file outside the sealed credential store; and Bearer goes only to the configured Backend origin,
 * never to the image host or the Web origin; a redirect from the Backend is never followed, so
 * Bearer never reaches another host. The signed-in surfaces (用户, 账号与安全, 切换账号) show no
 * credential in any node and are captured as images; no test fixture holds a credential-shaped
 * value that is not synthetic; a crash on a credential path quotes none. Backup and device
 * transfer exclude the store: asserted by `data.CredentialBackupRulesTest`. Every value here is
 * synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = StartupTestApplication::class)
class CredentialSafetyTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()

    /** Every request of the shared client: its URL and its `Authorization` header. */
    private class SeenCall(val url: String, val host: String, val path: String, val authorization: String?)

    /**
     * The test network: records every request, answers image paths with a tiny PNG and hands the
     * rest to the scripted Backend.
     */
    private class SplitNetwork(private val backend: ScriptedBackend) : Interceptor {
        val seen = CopyOnWriteArrayList<SeenCall>()

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            seen += SeenCall(request.url.toString(), request.url.host, request.url.encodedPath, request.header("Authorization"))
            if (!IMAGE_PATH.containsMatchIn(request.url.encodedPath)) return backend.intercept(chain)
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(FakeNetwork.SYNTHETIC_PNG.toResponseBody("image/png".toMediaType())).build()
        }
    }

    private val backend = ScriptedBackend()
    private val network = SplitNetwork(backend)
    private val records = CopyOnWriteArrayList<RequestRecord>()
    private val aes = softwareKey()

    private fun signedInGraph(): AppGraph {
        File(context.noBackupFilesDir, "credentials").deleteRecursively()
        File(context.filesDir, "reader").deleteRecursively()
        File(context.cacheDir, "images").deleteRecursively()
        return AppGraph(
            context,
            NetworkConfig(backendOrigin = SESSION_BACKEND, allowCleartext = false, observer = records::add, interceptors = listOf(network)),
            webOrigin = WEB_ORIGIN,
            imageDecoders = listOf(BitmapFactoryDecoder.Factory()),
            credentialCipher = { KeystoreCredentialCipher { aes } },
        )
    }

    /**
     * A whole signed-in run on the data layer: a password sign-in, the identity check, a read, a
     * write, two images (the media host and a relay path on the Backend), a share link, failures of
     * every kind, then the sign-out.
     */
    @Test
    fun aSignedInRunKeepsTheCredentialOutOfUrlsLogsMessagesAndCacheKeysAndBearerOnTheBackend() = runBlocking {
        ShadowLog.reset()
        val graph = signedInGraph()
        backend.answer(PASSWORD_LOGIN, 200, SESSION_JSON)
        backend.answer(ME, 200, READER_JSON)
        backend.answer(ACCESS, 500)
        backend.answer(LIKE, 200, """{"saved":true}""")
        backend.answer(SIGN_OUT, 204, "")
        val transport = graph.sessionTransportHandle.value
        val messages = mutableListOf<String>()

        // The sign-in: the grant reaches the store through the transport, never a string.
        val result = graph.signInSourcesHandle.value.passwordSignIn(PasswordIdentifier.EMAIL, "reader@example.test", SYNTHETIC_PASS, RequestIdentity.next())
        val grant = (result as AuthResult.Done<SessionGrant>).value
        assertEquals(SYNTHETIC_SESSION_VALUE, grant.credential.value)
        transport.completeSignIn(grant, SignInKind.ORDINARY, emptySet())
        assertTrue(transport.checkIdentity().await()!!.confirmed)
        transport.write { api, credential, account ->
            api.setContentLike(ContentRelationUpdate(RequestIdentity.next(), ContentTarget(ContentTargetType.WORK, WORK_ID), enabled = true), credential, account)
        }

        // toString of the grant, the credentials, the store and the transport.
        val snapshot = graph.credentialStore.snapshot()
        messages += listOf(
            grant.toString(), grant.credential.toString(), com.artvenn.model.SessionCredential(SYNTHETIC_SESSION_VALUE).toString(),
            snapshot.toString(), snapshot.records.joinToString(), transport.toString(), transport.identity.value.toString(),
            graph.credentialStore.snapshots.value.toString(),
        )

        // Failures on credentialed calls: a status, an unreachable Backend, a refused write after
        // sign-out, a sealed payload opened with another key and a credential outside the grammar.
        messages += failure<PublicApiFailure> { transport.read { api, credential -> api.productAccess(credential) } }
        backend.fail(ACCESS, IOException("synthetic"))
        messages += failure<PublicApiUnreachable> { transport.read { api, credential -> api.productAccess(credential) } }
        val foreign = CredentialStore(
            FileCredentialPersistence({ CredentialFiles.store(context) }, Dispatchers.IO),
            KeystoreCredentialCipher { softwareKey() },
            { UUID.randomUUID().toString() },
        )
        messages += failure<CredentialStoreException> { foreign.credentialOf(foreign.snapshot().current!!) }
        messages += failure<IllegalArgumentException> { com.artvenn.model.SessionCredential("$SYNTHETIC_SESSION_VALUE!") }

        // Images: the media host and a relay path on the Backend, both through the shared client.
        val pipeline = graph.imagePipeline
        val images = listOf(
            ImageMedia.of(CardMedia(id = "media-a", src = "$MEDIA/a/480x270.webp?sig=synthetic", width = 480, height = 270)),
            ImageMedia.of(CardMedia(id = "relay", src = "/api/community/publishing/media/media-item-${"b".repeat(32)}/display/base", width = 900, height = 1200)),
        )
        val requests = images.map { pipeline.request(checkNotNull(pipeline.inlineSource(it, 200.0))) }
        requests.forEach(pipeline.imageLoader::enqueue)
        waitWithMainLooper { (pipeline.imageLoader.memoryCache?.keys?.size ?: 0) >= requests.size }

        // The share link the client builds on the Web origin.
        val share = graph.contentActionsHandle.value.shareLink(ContentTarget(ContentTargetType.WORK, WORK_ID))
        assertTrue(share!!.startsWith(WEB_ORIGIN))

        transport.signOutCurrent(READER_ID)
        messages += failure<SessionRequired> {
            transport.write { api, credential, account ->
                api.setContentLike(ContentRelationUpdate(RequestIdentity.next(), ContentTarget(ContentTargetType.WORK, WORK_ID), enabled = false), credential, account)
            }
        }

        // URLs: none carries the credential; Bearer only on the Backend origin; images never carry it.
        assertTrue(network.seen.size >= 8)
        assertEquals(emptyList<String>(), network.seen.map { it.url }.filter(::leaks) + listOfNotNull(share).filter(::leaks))
        val backendHost = SESSION_BACKEND.removePrefix("https://")
        val bearers = network.seen.filter { it.authorization != null }
        assertTrue("Bearer was sent", "Bearer $SYNTHETIC_SESSION_VALUE" in bearers.map { it.authorization })
        assertEquals(setOf(backendHost), bearers.map { it.host }.toSet())
        val imageCalls = network.seen.filter { IMAGE_PATH.containsMatchIn(it.path) }
        assertEquals(setOf(backendHost, MEDIA.removePrefix("https://")), imageCalls.map { it.host }.toSet())
        assertTrue("No image request carries a credential", imageCalls.all { it.authorization == null })
        assertTrue("Nothing is sent to the Web origin", network.seen.none { it.url.startsWith(WEB_ORIGIN) })
        assertTrue("The sign-in call carries none", network.seen.single { it.path == PASSWORD_LOGIN }.authorization == null)

        // Messages, toString and stack traces.
        assertEquals(emptyList<String>(), messages.filter(::leaks))
        // Logs: nothing is logged with it (and nothing in the product logs at all: see below).
        assertEquals(emptyList<String>(), ShadowLog.getLogs().map { "${it.tag}: ${it.msg} ${it.throwable}" }.filter(::leaks))

        // Image cache keys: the observed cache identities, the memory keys and the disk cache files.
        val keys = records.mapNotNull { it.cacheIdentity } + pipeline.imageLoader.memoryCache!!.keys.map { "${it.key} ${it.extras}" }
        assertEquals(2, records.count { it.cacheIdentity != null })
        assertEquals(emptyList<String>(), keys.filter(::leaks))
        assertEquals(emptyList<String>(), leakingFiles(File(context.cacheDir, "images")))
    }

    /**
     * A sign-in through the product's own sign-in layer, then the saved instance state of the
     * activity (the shell, the layers and the composition's saveable values) as the process would
     * keep it, and every file of the app: the credential is only in the sealed store.
     */
    /** The application, its sign-in answers set to grant [SYNTHETIC_UI_VALUE]. */
    private fun signInApplication(): StartupTestApplication {
        val app = ApplicationProvider.getApplicationContext<StartupTestApplication>()
        File(app.noBackupFilesDir, "credentials").deleteRecursively()
        app.answers[CAPABILITIES] =
            """{"profile":"full-local","password":{"available":true,"identifiers":["email","handle"],"reason":null},""" +
            """"email":{"available":true,"reason":null},"phone":{"available":false,"reason":"off"},"developmentOnly":true,""" +
            """"registration":{"available":true,"agreement":{"version":"v1","title":"说明","body":"正文"},"reason":null,"invitationRequired":false}}"""
        app.answers[PASSWORD_LOGIN] =
            """{"session":{"token":"$SYNTHETIC_UI_VALUE","expiresAt":"2026-12-10T00:00:00.000Z",""" +
            """"profile":{"id":"${StartupTestApplication.READER_ID}","handle":"reader","displayName":"读者甲"}}}"""
        return app
    }

    /** A password sign-in through the product's own sign-in layer, from the 用户 destination. */
    private fun signInThroughTheLayer(app: StartupTestApplication, scenario: ActivityScenario<MainActivity>) {
        rule.waitWithMainLooper { rule.showsDiscoverList() }
        scenario.onActivity { activity ->
            val shell = ViewModelProvider(activity)[ShellViewModel::class.java]
            shell.dispatch(ShellAction.SelectDestination(Destination.USER))
            shell.dispatch(ShellAction.OpenSignIn())
        }
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performTextInput("reader@example.test")
        rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).performTextInput(SYNTHETIC_PASS)
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).performScrollTo().performClick()
        val graph = checkNotNull(app.built)
        rule.waitWithMainLooper { graph.sessionTransportHandle.value.identity.value.canWrite }
    }

    @Test
    fun afterASignInTheSavedStateAndTheAppFilesHoldNoCredential() {
        val app = signInApplication()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            signInThroughTheLayer(app, scenario)
            // The 用户 page and Settings of the signed-in account are open when the state is saved.
            scenario.onActivity { ViewModelProvider(it)[ShellViewModel::class.java].dispatch(ShellAction.OpenSettings) }
            rule.waitForIdle()

            scenario.moveToState(Lifecycle.State.CREATED)
            var saved: Bundle? = null
            scenario.onActivity { activity ->
                saved = Bundle().also { InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(activity, it) }
            }
            val parcelled = parcelledText(checkNotNull(saved))
            assertTrue("The shell state is saved", parcelled.contains("\"destination\":\"user\""))
            assertTrue("The composition's saveable values are saved", parcelled.contains("SaveableStateRegistry"))
            assertFalse("No credential in the saved state", parcelled.contains(SYNTHETIC_UI_VALUE))

            // Bearer went to the configured Backend only, and it was sent.
            val bearers = app.network.seen.filter { it.authorization != null }
            assertTrue("Bearer $SYNTHETIC_UI_VALUE" in bearers.map { it.authorization })
            assertTrue(bearers.all { it.url.startsWith("${StartupTestApplication.BACKEND}/") })
            assertTrue(app.network.seen.none { leaks(it.url, SYNTHETIC_UI_VALUE) })
        }
        // Every file of the app: the store holds the credential sealed, nothing holds it in clear.
        val store = CredentialFiles.store(app)
        assertTrue(store.isFile)
        assertEquals(emptyList<String>(), leakingFiles(app.dataDir, SYNTHETIC_UI_VALUE))
    }

    /**
     * Criterion 4, screenshots: after a sign-in the signed-in surfaces (the 用户 page, Settings
     * 账号与安全 and 切换账号) show the account, no semantics node's text, editable text or content
     * description holds the credential, and each surface is captured as an image (nothing blocks a
     * screenshot, so nothing on screen may hold it).
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theSignedInSurfacesShowNoCredentialInAnyNodeOrCapture() {
        val app = signInApplication()
        val readerId = StartupTestApplication.READER_ID
        // The account's own author record and its 账号与安全 read, so each page shows its account.
        app.answers["/v1/community/authors/$readerId"] =
            """{"id":"$readerId","handle":"reader","displayName":"读者甲","bio":"","avatar":null,"background":null,""" +
            """"isOwner":true,"following":false,"ipLocation":null,""" +
            """"privacy":{"following":"public","followers":"public","favorites":"public","likes":"public"},""" +
            """"totals":{"works":0,"following":0,"followers":0,"favorites":0,"likes":0},"nextAvatarChangeAt":null}"""
        app.answers["/v1/community/auth/account"] =
            """{"userId":"$readerId","email":{"channel":"email","state":"verified","masked":"m***@example.test","usable":true,"version":3},""" +
            """"phone":{"channel":"phone","state":"unbound","masked":null,"usable":false,"version":0},"capabilities":""" +
            app.answers.getValue(CAPABILITIES) + "}"
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            signInThroughTheLayer(app, scenario)
            val shell = { action: ShellAction -> scenario.onActivity { ViewModelProvider(it)[ShellViewModel::class.java].dispatch(action) } }

            // The 用户 page of the signed-in account: its display name is shown.
            rule.waitWithMainLooper { rule.semanticsText().contains("读者甲") }
            assertSurfaceHoldsNoCredential("用户")

            shell(ShellAction.OpenSettings)
            shell(ShellAction.OpenSettingsChild(SettingsChild.SECURITY))
            // The overview of 账号与安全 with the account's factors (its section is described as 登录与安全).
            rule.waitWithMainLooper { rule.semanticsText().let { "登录与安全" in it && it.any { text -> text.contains("m***@example.test") } } }
            assertSurfaceHoldsNoCredential("账号与安全")

            shell(ShellAction.Back)
            shell(ShellAction.OpenSettingsChild(SettingsChild.ACCOUNTS))
            // The accounts list, read: 当前账户 with the signed-in account.
            rule.waitWithMainLooper { rule.semanticsText().let { "当前账户" in it && it.any { text -> text.contains("读者甲") } } }
            assertSurfaceHoldsNoCredential("切换账号")
        }
    }

    private fun assertSurfaceHoldsNoCredential(surface: String) {
        rule.waitForIdle()
        val shown = rule.semanticsText()
        assertTrue("$surface shows something", shown.isNotEmpty())
        assertEquals(surface, emptyList<String>(), shown.filter { leaks(it, SYNTHETIC_UI_VALUE) })
        val image = rule.onRoot(useUnmergedTree = true).captureToImage()
        assertTrue("$surface is captured", image.width > 0 && image.height > 0)
    }

    /** Every text, editable text, content and state description in the tree, unmerged. */
    private fun ComposeTestRule.semanticsText(): List<String> =
        onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
            val config = node.config
            config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text) +
                config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                listOfNotNull(config.getOrNull(SemanticsProperties.StateDescription))
        }

    /**
     * Criterion 4, "Bearer is sent only to the configured Backend origin": the Backend answers
     * every credentialed call (identity check, read, sign-out) with 302 to another host. The shared
     * OkHttp and Ktor stack follows none of them: the other host is never reached, so no request
     * with Authorization arrives there. Both run in process on the loopback interface.
     */
    @Test
    fun aRedirectFromTheBackendIsNeverFollowedSoBearerNeverReachesAnotherHost() = runBlocking {
        LoopbackResponder { "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}" }.use { elsewhere ->
            val location = "http://localhost:${elsewhere.port}/v1/me"
            LoopbackResponder { "HTTP/1.1 302 Found\r\nLocation: $location\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" }.use { origin ->
                File(context.noBackupFilesDir, "credentials").deleteRecursively()
                val graph = AppGraph(
                    context,
                    NetworkConfig(backendOrigin = "http://127.0.0.1:${origin.port}", allowCleartext = true),
                    webOrigin = "",
                    credentialCipher = { KeystoreCredentialCipher { aes } },
                )
                val reader = AccountProfile(READER_ID, "reader", "读者甲")
                graph.accountSessions.completeSignIn(
                    SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), reader),
                    SignInKind.ORDINARY,
                )
                val transport = graph.sessionTransportHandle.value
                val transition = transport.checkIdentity().await()
                assertFalse("A redirect confirms nothing", transition?.confirmed == true)
                failure<PublicApiFailure> { transport.read { api, credential -> api.productAccess(credential) } }
                transport.signOutCurrent(READER_ID)

                // The Backend saw each credentialed call, with Bearer (the positive control).
                val bearer = "authorization: bearer ${SYNTHETIC_SESSION_VALUE.lowercase()}"
                assertTrue(origin.requests.size >= 3)
                assertTrue(origin.requests.all { it.lowercase().contains(bearer) })
                // No redirect was followed: the other host was never reached.
                assertEquals(emptyList<String>(), elsewhere.requests.toList())
            }
        }
        // The shared client follows nothing itself either, whatever an engine default would do.
        val stack = com.artvenn.app.graph.NetworkStack(context, NetworkConfig(backendOrigin = SESSION_BACKEND, allowCleartext = false))
        assertFalse(stack.okHttp.followRedirects)
        assertFalse(stack.okHttp.followSslRedirects)
    }

    /**
     * Criterion 4, fixtures: every credential-shaped literal (43 characters of the session grammar)
     * in the test sources and test resources is synthetic: its value starts with `synthetic_`.
     */
    @Test
    fun everyCredentialShapedFixtureIsSynthetic() {
        // The test runs in the app module (apps/android/ArtVenn/app).
        // Every source set that holds test or benchmark values: the unit tests of each module, the
        // debug-only tests, the benchmark build's seed, and the macrobenchmark and Baseline Profile
        // journeys.
        val roots = listOf(
            "src/test", "src/testDebug", "src/benchmarkRelease",
            "../core-model/src/test", "../core-network/src/test", "../core-reading/src/test", "../design-system/src/test",
            "../macrobenchmark/src", "../baselineprofile/src",
        ).map(::File).filter(File::isDirectory)
        assertTrue("test sources not found from ${File(".").canonicalPath}", roots.size >= 8)
        val files = roots.flatMap { root ->
            root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java", "json", "txt", "xml") }.toList()
        }
        assertTrue(files.size > 100)
        var shaped = 0
        val offending = files.flatMap { file ->
            file.readLines().flatMapIndexed { index, line ->
                STRING_LITERAL.findAll(line).flatMap { literal -> CREDENTIAL_SHAPED.findAll(literal.value) }.map { it.value }
                    // A contract identifier (`<kind>-<32 hex digits>`) is not a credential.
                    .filterNot { PLATFORM_IDENTIFIER.matches(it) }
                    .onEach { shaped++ }
                    .filterNot { it.startsWith("synthetic_") }
                    .map { "${file.path}:${index + 1}: $it" }
                    .toList()
            }
        }
        assertTrue("the scan finds the synthetic credentials", shaped > 10)
        assertEquals(emptyList<String>(), offending)
    }

    /**
     * Criterion 4, crash payloads: an uncaught exception from a credential path (a cipher that
     * quotes what it seals, a store whose bytes cannot be read, a transport failure on a
     * credentialed call, a write refused by the Backend) holds no credential in its message, its
     * cause chain or its stack trace, as a crash report would carry them.
     */
    @Test
    fun aCrashOnACredentialPathQuotesNoCredential() {
        val credential = SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z")
        val reader = AccountProfile(READER_ID, "reader", "读者甲")
        val quoting = object : CredentialCipher {
            override fun encrypt(plain: ByteArray, binding: ByteArray): ByteArray = throw IllegalStateException(plain.decodeToString())

            override fun decrypt(sealed: ByteArray, binding: ByteArray): ByteArray = throw IllegalStateException(SYNTHETIC_SESSION_VALUE)
        }
        val unreadable = object : CredentialPersistence {
            override suspend fun read(): ByteArray = throw IOException(SYNTHETIC_SESSION_VALUE)

            override suspend fun write(bytes: ByteArray) = throw IOException(SYNTHETIC_SESSION_VALUE)

            override suspend fun quarantine() = throw IOException(SYNTHETIC_SESSION_VALUE)
        }
        val memory = object : CredentialPersistence {
            var bytes: ByteArray? = null

            override suspend fun read(): ByteArray? = bytes

            override suspend fun write(bytes: ByteArray) {
                this.bytes = bytes
            }

            override suspend fun quarantine() {
                bytes = null
            }
        }
        val payloads = mutableListOf<String>()
        payloads += crashPayload {
            CredentialStore(memory, quoting, { UUID.randomUUID().toString() }).serialized { seal(reader, credential, CredentialRole.ACCOUNT) }
        }
        payloads += crashPayload { CredentialStore(unreadable, quoting, { UUID.randomUUID().toString() }).snapshot() }
        // A record sealed with a working key, opened by a cipher whose failure quotes the credential.
        val sealing = CredentialStore(memory, KeystoreCredentialCipher { aes }, { UUID.randomUUID().toString() })
        val record = runBlocking {
            sealing.serialized {
                seal(reader, credential, CredentialRole.ACCOUNT).also { commit(snapshot.adding(it).withCurrent(it.entryId)) }
            }
        }
        payloads += crashPayload { CredentialStore(memory, quoting, { UUID.randomUUID().toString() }).credentialOf(record) }

        // Transport failures on credentialed calls.
        val graph = signedInGraph()
        backend.answer(ME, 200, READER_JSON)
        backend.answer(LIKE, 500)
        val transport = graph.sessionTransportHandle.value
        runBlocking {
            transport.completeSignIn(SessionGrant(credential, reader), SignInKind.ORDINARY, emptySet())
            assertTrue(transport.checkIdentity().await()!!.confirmed)
        }
        backend.fail(ACCESS, IOException("synthetic transport failure"))
        payloads += crashPayload { transport.read { api, value -> api.productAccess(value) } }
        payloads += crashPayload {
            transport.write { api, value, account ->
                api.setContentLike(ContentRelationUpdate(RequestIdentity.next(), ContentTarget(ContentTargetType.WORK, WORK_ID), enabled = true), value, account)
            }
        }
        assertTrue("the credential was sent", "Bearer $SYNTHETIC_SESSION_VALUE" in network.seen.map { it.authorization })

        assertEquals(5, payloads.size)
        assertEquals(emptyList<String>(), payloads.filter(::leaks))
    }

    /**
     * Runs [block] on its own thread without catching anything and answers what a crash report
     * would carry for the uncaught exception: its message, the cause chain and the stack trace.
     */
    private fun crashPayload(block: suspend () -> Unit): String {
        var uncaught: Throwable? = null
        val thread = Thread { runBlocking { block() } }
        thread.setUncaughtExceptionHandler { _, thrown -> uncaught = thrown }
        thread.start()
        thread.join(MAIN_LOOPER_WAIT_MS)
        val thrown = checkNotNull(uncaught) { "expected an uncaught exception" }
        val chain = generateSequence(thrown) { it.cause }.joinToString("\n") { "${it::class.java.name}: ${it.message}" }
        return "$chain\n${thrown.stackTraceToString()}"
    }

    /**
     * An in-process HTTP/1.1 responder on the loopback interface, for the redirect test: it records
     * each request's head and answers every one with [response]. Closed at the end of the test.
     */
    private class LoopbackResponder(private val response: () -> String) : AutoCloseable {
        private val socket = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val port: Int = socket.localPort
        val requests = CopyOnWriteArrayList<String>()
        private val thread = Thread {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                client.use {
                    requests += readHead(it.getInputStream())
                    it.getOutputStream().apply {
                        write(response().toByteArray(Charsets.ISO_8859_1))
                        flush()
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun readHead(input: InputStream): String {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) {
                val next = input.read()
                if (next < 0) break
                head.append(next.toChar())
            }
            return head.toString()
        }

        override fun close() {
            socket.close()
            thread.join(MAIN_LOOPER_WAIT_MS)
        }
    }

    /** No product source calls a logging API (criterion 4: nothing logs a credential, a URL or a body). */
    @Test
    fun noProductSourceLogs() {
        // The test runs in the app module (apps/android/ArtVenn/app).
        val roots = listOf(
            "src/main", "src/debug", "src/benchmarkRelease", "src/nonMinifiedRelease",
            "../core-model/src/main", "../core-network/src/main", "../core-reading/src/main", "../design-system/src/main",
        ).map(::File).filter(File::isDirectory)
        assertTrue("sources not found from ${File(".").canonicalPath}", roots.size >= 6)
        val sources = roots.flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.toList() }
        assertTrue(sources.size > 100)
        val calls = sources.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line -> if (LOGGING.containsMatchIn(line)) "${file.path}:${index + 1}: ${line.trim()}" else null }
        }
        assertEquals(emptyList<String>(), calls)
    }

    private suspend inline fun <reified T : Throwable> failure(crossinline block: suspend () -> Unit): String {
        try {
            block()
        } catch (thrown: Throwable) {
            if (thrown !is T) throw thrown
            return "${thrown.message} $thrown ${thrown.stackTraceToString()}"
        }
        fail("expected ${T::class.simpleName}")
        error("unreachable")
    }

    private fun leaks(text: String): Boolean = leaks(text, SYNTHETIC_SESSION_VALUE)

    private fun leaks(text: String, value: String): Boolean = text.contains(value) || text.contains(value.removePrefix("synthetic_"))

    /** Files under [root] holding [value] in UTF-8 or UTF-16 (the sealed store holds it encrypted). */
    private fun leakingFiles(root: File, value: String = SYNTHETIC_SESSION_VALUE): List<String> {
        val needles = listOf(value.toByteArray(Charsets.UTF_8), value.toByteArray(Charsets.UTF_16LE))
        return root.walkTopDown().filter { it.isFile }.filter { file ->
            val bytes = file.readBytes()
            needles.any { needle -> bytes.indexOf(needle) >= 0 }
        }.map { it.path }.toList()
    }

    private fun ByteArray.indexOf(needle: ByteArray): Int {
        outer@ for (start in 0..size - needle.size) {
            for (offset in needle.indices) if (this[start + offset] != needle[offset]) continue@outer
            return start
        }
        return -1
    }

    private fun parcelledText(state: Bundle): String {
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(state)
            val bytes = parcel.marshall()
            return String(bytes, Charsets.UTF_16LE) + String(bytes, Charsets.UTF_8)
        } finally {
            parcel.recycle()
        }
    }

    private companion object {
        const val MEDIA = "https://media.example.invalid"
        const val WEB_ORIGIN = "https://web.example.invalid"
        const val SYNTHETIC_UI_VALUE = "synthetic_credentialUiiiiiiiiiiiiiiiiiiiiii"
        val WORK_ID = "work-" + "b".repeat(32)
        val IMAGE_PATH = Regex("(\\.webp|\\.png|/media/)")
        val STRING_LITERAL = Regex(""""(?:[^"\\]|\\.)*"""")
        val PLATFORM_IDENTIFIER = Regex("[a-z]+(-[a-z]+)*-[0-9a-f]{32}")
        val CREDENTIAL_SHAPED = Regex("(?<![A-Za-z0-9_-])[A-Za-z0-9_-]{43}(?![A-Za-z0-9_-])")
        val LOGGING = Regex("""android\.util\.Log\b|\bLog\.(v|d|i|w|e|wtf)\(|\bprintln\(|printStackTrace\(|System\.(out|err)\b|\bTimber\b""")
    }
}
