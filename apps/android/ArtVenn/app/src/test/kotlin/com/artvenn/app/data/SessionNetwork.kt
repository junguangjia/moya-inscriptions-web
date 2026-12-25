package com.artvenn.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.NetworkConfig
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

// A scripted Backend for the session tests: answers per path in order, recording each request's
// method, path, URL, Authorization and x-author-account headers and body. Nothing leaves the
// process.

const val SESSION_BACKEND = "https://backend.example.invalid"
const val SYNTHETIC_SESSION_VALUE = "synthetic_credentialSssssssssssssssssssssss"
const val SYNTHETIC_OTHER_VALUE = "synthetic_credentialTtttttttttttttttttttttt"
const val SYNTHETIC_PASS = "synthetic_Pw1"
const val READER_ID = "user-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
const val ME = "/v1/me"
const val SIGN_OUT = "/v1/community/auth/sign-out"
const val ACCESS = "/v1/community/access"
const val LIKE = "/v1/community/content/like"
const val PASSWORD_LOGIN = "/v1/community/auth/passwords/login"
const val VERIFY = "/v1/community/auth/challenges/verify"
const val CAPABILITIES = "/v1/community/auth/capabilities"

val READER_JSON = """{"id":"$READER_ID","handle":"reader","displayName":"读者甲"}"""
val SESSION_JSON = """{"session":{"token":"$SYNTHETIC_SESSION_VALUE","expiresAt":"2026-12-10T00:00:00.000Z","profile":$READER_JSON}}"""
const val ACCESS_JSON = """{"mode":"closed_beta","access":"sign_in_required"}"""

class SeenCall(
    val method: String,
    val path: String,
    val url: String,
    val authorization: String?,
    val assertion: String?,
    val body: String?,
    val validator: String? = null,
)

class ScriptedBackend : Interceptor {
    val seen = CopyOnWriteArrayList<SeenCall>()
    private val answers = ConcurrentHashMap<String, ConcurrentLinkedDeque<Pair<Int, String>>>()
    private val failures = ConcurrentHashMap<String, ConcurrentLinkedDeque<IOException>>()
    private val heldResponses = ConcurrentHashMap<String, CountDownLatch>()

    /** Queues one answer for [path]; the last queued answer repeats. */
    fun answer(path: String, status: Int, body: String = "{}") {
        answers.getOrPut(path) { ConcurrentLinkedDeque() }.add(status to body)
    }

    /** The next request to [path] fails with [failure] (once) instead of being answered. */
    fun fail(path: String, failure: IOException) {
        failures.getOrPut(path) { ConcurrentLinkedDeque() }.add(failure)
    }

    /** Records the next request to [path], then waits for the test to release its response. */
    fun holdNextResponse(path: String): CountDownLatch = CountDownLatch(1).also {
        check(heldResponses.putIfAbsent(path, it) == null)
    }

    fun calls(path: String): List<SeenCall> = seen.filter { it.path == path }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() }
        val path = request.url.encodedPath
        seen += SeenCall(
            request.method,
            path,
            request.url.toString(),
            request.header("Authorization"),
            request.header("x-author-account"),
            body,
            request.header("If-None-Match"),
        )
        heldResponses.remove(path)?.let {
            check(it.await(10, TimeUnit.SECONDS)) { "Scripted response was not released" }
        }
        failures[path]?.poll()?.let { throw it }
        val queue = answers[path]
        val (status, text) = when {
            queue == null || queue.isEmpty() -> 404 to "{}"
            queue.size == 1 -> queue.peek()!!
            else -> queue.poll()!!
        }
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("synthetic")
            .apply {
                if (path.endsWith("/timeline/manifest")) header("ETag", "\"synthetic\"")
                if (path.startsWith("/v1/community/timeline/")) header("Cache-Control", "private, no-store")
            }
            .body(text.toResponseBody("application/json".toMediaType())).build()
    }
}

/** A software AES key: Robolectric has no AndroidKeyStore provider, so the cipher seam takes this. */
fun softwareKey(): SecretKey {
    val generator = KeyGenerator.getInstance("AES")
    generator.init(256)
    return generator.generateKey()
}

/** A graph on [backend] with a software-keyed cipher and an empty credential store. */
fun sessionGraph(backend: ScriptedBackend): AppGraph = sessionGraph(backend, softwareKey())

/** A graph on [backend] whose cipher seals with [aes]. */
fun sessionGraph(backend: ScriptedBackend, aes: SecretKey): AppGraph {
    val context = ApplicationProvider.getApplicationContext<Application>()
    File(context.noBackupFilesDir, "credentials").deleteRecursively()
    File(context.noBackupFilesDir, "public-timeline").deleteRecursively()
    File(context.filesDir, "reader").deleteRecursively()
    return AppGraph(
        context,
        NetworkConfig(backendOrigin = SESSION_BACKEND, allowCleartext = false, interceptors = listOf(backend)),
        credentialCipher = { KeystoreCredentialCipher { aes } },
    )
}
