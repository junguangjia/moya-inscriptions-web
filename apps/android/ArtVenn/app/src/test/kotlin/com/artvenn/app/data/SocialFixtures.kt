package com.artvenn.app.data

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.NetworkConfig
import java.io.File
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.robolectric.Shadows.shadowOf

// Synthetic records and Backend answers for the A2b social state tests (slice 7). No real
// account, record or media.

const val FAVORITE = "/v1/community/content/favorite"
const val FOLLOW = "/v1/community/relationships/follow"
const val BLOCK = "/v1/community/relationships/block"
const val SAVED = """{"saved":true}"""

/** Another author: their posts and profile show 关注. */
val SOCIAL_AUTHOR: String = "user-" + "c".repeat(32)

val SOCIAL_WORK: ContentTarget = ContentTarget(ContentTargetType.WORK, "work-" + "d".repeat(32))
val SOCIAL_CATALOG: ContentTarget = ContentTarget(ContentTargetType.CATALOG, "catalog-social")

/** The `readOwnContentState` path of [target]. */
fun statePath(target: ContentTarget): String = "/v1/community/content/${target.type.pathValue}/${target.id}/state"

fun authorPath(authorId: String): String = "/v1/community/authors/$authorId"

fun stateJson(
    liked: Boolean = false,
    favorite: Boolean = false,
    likeCount: Long = 0,
    favoriteCount: Long = 0,
    commentCount: Long = 0,
): String = """{"favorite":$favorite,"liked":$liked,"favoriteCount":$favoriteCount,"likeCount":$likeCount,"commentCount":$commentCount}"""

fun authorJson(
    id: String = SOCIAL_AUTHOR,
    name: String = "墨池拾遗",
    following: Boolean = false,
    isOwner: Boolean = false,
    followers: Int = 0,
): String = """
    {"id":"$id","handle":"synthetic","displayName":"$name","bio":"","avatar":null,"background":null,
     "isOwner":$isOwner,"following":$following,"ipLocation":null,
     "privacy":{"following":"public","followers":"public","favorites":"public","likes":"public"},
     "totals":{"works":1,"following":0,"followers":$followers,"favorites":0,"likes":0},
     "nextAvatarChangeAt":null}
""".trimIndent().replace("\n", "")

/** The scripted 409 body whose message the Web shows verbatim. */
fun conflictJson(message: String): String = """{"error":{"code":"CONFLICT","message":"$message","requestId":"r"}}"""

/** A graph on [backend] like [sessionGraph], with the share tests' Web origin (or [webOrigin]; empty for none). */
fun socialGraph(backend: ScriptedBackend, webOrigin: String = SHARE_WEB_ORIGIN): AppGraph {
    val context = ApplicationProvider.getApplicationContext<Application>()
    File(context.noBackupFilesDir, "credentials").deleteRecursively()
    File(context.filesDir, "reader").deleteRecursively()
    val aes = softwareKey()
    return AppGraph(
        context,
        NetworkConfig(backendOrigin = SESSION_BACKEND, allowCleartext = false, interceptors = listOf(backend)),
        webOrigin = webOrigin,
        credentialCipher = { KeystoreCredentialCipher { aes } },
    )
}

/** Signs [graph]'s reader in and confirms the account (the identity check answers 200). */
fun signInAndConfirm(graph: AppGraph, backend: ScriptedBackend) {
    val transport = graph.sessionTransportHandle.value
    val reader = AccountProfile(READER_ID, "reader", "读者甲")
    runBlocking {
        transport.completeSignIn(SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), reader), SignInKind.ORDINARY, emptySet())
        backend.answer(ME, 200, READER_JSON)
        assertTrue(transport.checkIdentity().await()!!.confirmed)
    }
}

/**
 * Settles before a "nothing was sent" assertion (UI-06): runs the main Looper until it has nothing
 * due and [activity] (the scripted Backend's request count, for example) has not changed for
 * [quietMillis], bounded by [timeoutMillis]. A request a regression would add (started on the main
 * thread, sent on the IO dispatcher through OkHttp to the scripted Backend) arrives well within
 * the quiet window: the same path answers each positive control in a few milliseconds.
 */
fun settle(quietMillis: Long = 300, timeoutMillis: Long = 5_000, activity: () -> Any?) {
    val end = System.currentTimeMillis() + timeoutMillis
    var last = activity()
    var quietSince = System.currentTimeMillis()
    while (true) {
        val looper = shadowOf(Looper.getMainLooper())
        looper.idle()
        val current = activity()
        val now = System.currentTimeMillis()
        if (current != last || !looper.isIdle) {
            last = current
            quietSince = now
        } else if (now - quietSince >= quietMillis) {
            return
        }
        if (now > end) fail("never settled")
        Thread.sleep(5)
    }
}

/** Runs the main looper (where the social state applies its answers) until [condition] holds. */
fun idleUntil(timeoutMillis: Long = 5_000, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMillis
    while (true) {
        shadowOf(Looper.getMainLooper()).idle()
        if (condition()) return
        if (System.currentTimeMillis() > end) fail("timed out")
        Thread.sleep(5)
    }
}
