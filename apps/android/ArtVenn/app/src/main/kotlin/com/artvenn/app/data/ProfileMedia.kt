package com.artvenn.app.data

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.app.media.ProfilePhotoTools
import com.artvenn.model.AuthorProfile
import com.artvenn.model.BackgroundUpdate
import com.artvenn.model.ProfileMedia
import com.artvenn.model.ProfileUpdate
import com.artvenn.network.PublicApiFailure
import com.artvenn.network.PublicApiUnreachable
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.media.AvatarSaveStart
import com.artvenn.reading.media.AvatarSaveStatus
import com.artvenn.reading.media.CoverSaveFailure
import com.artvenn.reading.media.HeaderBox
import com.artvenn.reading.social.ProfileStudioFields
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// What the profile editors reach (A2b B30 to B32, B06): the own profile, 编辑资料's
// `updateOwnProfile` (a community command: one attempt per tap with a fresh requestId and the
// confirmed account's assertion, ruling 8), the durable avatar save, the background's upload and
// bind (each one attempt; a retry is the author's, with the same ids), the header's picture, and
// the notices of the feedback bar. Every call runs and decodes off the main thread.

/** The profile sources, as a lazy handle: nothing is built until an editor or an own entry asks. */
val LocalProfileMediaSources = staticCompositionLocalOf<Lazy<ProfileMediaSources>?> { null }

/** A notice of the profile editors in the feedback bar (author-context.tsx `notify`). */
enum class ProfileNotice {
    /** 资料已保存 */
    PROFILE_SAVED,

    /** 头像已更换 */
    AVATAR_CHANGED,

    /** 保存已确认，当前头像已在其他设备更新。 (r7 ruling 28) */
    AVATAR_ELSEWHERE,

    /** 主页背景已更新 */
    BACKGROUND_UPDATED,

    /** 主页背景已移除 */
    BACKGROUND_REMOVED,

    /** 主页背景已保存，重新打开主页后显示 (r7 ruling 28): the header did not catch up within 15 s. */
    BACKGROUND_SAVED_LATER,

    /** 主页背景已保存: a save confirmed after the editor left. */
    BACKGROUND_SAVED,
}

/** A background request that failed, classified as `coverErrorMessage` reads it. */
class CoverRequestException(val failure: CoverSaveFailure) : Exception("background request failed")

/**
 * The own cover as it is on screen (A2b ruling 24, B32), reported by the own 用户 page and the own
 * profile layer: the header box last laid out (the background editor's guides) and the pictures
 * the cover has drawn (the editor closes once the header shows its new picture).
 */
class OwnHeaderBoxes {
    @Volatile
    private var latest: Pair<String, HeaderBox>? = null
    private val shown = MutableStateFlow<List<Pair<String, String>>>(emptyList())

    fun report(accountId: String, box: HeaderBox) {
        latest = accountId to box
    }

    /** The header of [accountId] as last laid out, or null (the 390 × 844 reference applies). */
    fun of(accountId: String?): HeaderBox? = latest?.takeIf { it.first == accountId }?.second

    /** [accountId]'s cover on screen drew [mediaId] (or gave up on it: the Web's `load` or `error`). */
    fun showed(accountId: String, mediaId: String) {
        val entry = accountId to mediaId
        shown.update { old -> if (entry in old) old else (old + entry).takeLast(SHOWN_KEPT) }
    }

    /** Suspends until [accountId]'s cover on screen has drawn [mediaId]. */
    suspend fun awaitShown(accountId: String, mediaId: String) {
        shown.first { (accountId to mediaId) in it }
    }

    private companion object {
        const val SHOWN_KEPT = 8
    }
}

/** What the profile editors reach; tests supply their own. */
interface ProfileMediaSources {
    /** The current account and whether it is confirmed (B10). */
    val identity: StateFlow<IdentityState>

    /** The current account's avatar status line (ruling 23), null without an intent. */
    val avatarStatus: StateFlow<AvatarSaveStatus?>

    /** True while the current account's avatar save is pending and has not failed. */
    val avatarSaving: StateFlow<Boolean>

    /** Accounts whose avatar save completed. */
    val avatarSaved: SharedFlow<String>

    /** The photo source and the exports. */
    val photos: ProfilePhotoTools

    /** 重新确认账户: the identity check. */
    suspend fun checkIdentity()

    /** The owner's own profile (`readAuthor` with the session); failures are thrown. */
    suspend fun ownProfile(accountId: String): AuthorProfile

    /** `updateOwnProfile`; a failure is a [CommandFailure]. */
    suspend fun saveProfile(displayName: String, bio: String, studio: ProfileStudioFields?)

    /** 保存头像: the durable intent (ruling 23). */
    suspend fun beginAvatar(png: ByteArray): AvatarSaveStart

    /** 重试保存 of the avatar. */
    fun retryAvatar()

    /** `uploadOwnedMedia` with `x-request-id` = [uploadId]; a failure is a [CoverRequestException]. */
    suspend fun uploadBackground(png: ByteArray, uploadId: String): String

    /** `changeOwnBackground` (null removes); a failure is a [CoverRequestException]. */
    suspend fun bindBackground(saveId: String, mediaId: String?)

    /** Suspends until [accountId]'s own cover on screen has drawn [background] (loaded or failed). */
    suspend fun awaitHeaderPicture(accountId: String, background: ProfileMedia)

    /** The measured own phone header of [accountId], or null. */
    fun headerBox(accountId: String?): HeaderBox? = null

    /** The profile changed: the own profile and lists read again (ruling 15). */
    fun profileChanged()

    /**
     * After a background bind without a definite answer, once the author leaves the step: one read
     * of [accountId]'s profile; only a changed background refreshes and says 主页背景已保存 or
     * 主页背景已移除. Runs past the editor's own lifetime.
     */
    fun checkUncertainBackground(accountId: String, shownId: String?)

    /** A notice in the feedback bar. */
    fun notify(notice: ProfileNotice)

    /** A fresh RFC 4122 v4 request identity. */
    fun newKey(): String = UUID.randomUUID().toString()

    /** A scope that outlives the editors (the app's main thread): 编辑资料's save lands after its page closed. */
    val detached: CoroutineScope
}

/** The app's profile sources over the session transport. */
class PublicProfileMediaSources(
    private val transport: () -> SessionTransport,
    private val avatars: () -> AvatarSaves,
    private val photoTools: () -> ProfilePhotoTools,
    private val revisions: RevisionBus,
    private val feedback: () -> ContentActions,
    private val forgetOwn: (String) -> Unit,
    private val headers: OwnHeaderBoxes,
    private val reportRefusal: (Throwable) -> Unit,
    private val scope: CoroutineScope,
) : ProfileMediaSources {
    override val identity: StateFlow<IdentityState> get() = transport().identity
    override val avatarStatus: StateFlow<AvatarSaveStatus?> get() = avatars().status
    override val avatarSaving: StateFlow<Boolean> get() = avatars().saving
    override val avatarSaved: SharedFlow<String> get() = avatars().saved
    override val photos: ProfilePhotoTools get() = photoTools()
    override val detached: CoroutineScope get() = scope

    override suspend fun checkIdentity() {
        transport().checkIdentity().await()
    }

    override suspend fun ownProfile(accountId: String): AuthorProfile =
        transport().reading { client, credential -> client.author(accountId, credential) }

    override suspend fun saveProfile(displayName: String, bio: String, studio: ProfileStudioFields?) {
        try {
            transport().write { client, credential, account ->
                val update = ProfileUpdate(newKey(), displayName, bio, studio?.studioName, studio?.studioNameSuffix)
                client.updateOwnProfile(update, credential, account)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (failure is PublicApiFailure && failure.status == FORBIDDEN) reportRefusal(failure)
            throw failure.toCommandFailure()
        }
    }

    override suspend fun beginAvatar(png: ByteArray): AvatarSaveStart = avatars().begin(png)

    override fun retryAvatar() {
        avatars().retry()
    }

    override suspend fun uploadBackground(png: ByteArray, uploadId: String): String = background {
        transport().write { client, credential, account -> client.uploadOwnedMedia(png, uploadId, credential, account).id }
    }

    override suspend fun bindBackground(saveId: String, mediaId: String?) {
        background { transport().write { client, credential, account -> client.changeOwnBackground(BackgroundUpdate(saveId, mediaId), credential, account) } }
    }

    override suspend fun awaitHeaderPicture(accountId: String, background: ProfileMedia) {
        headers.awaitShown(accountId, background.id)
    }

    override fun headerBox(accountId: String?): HeaderBox? = headers.of(accountId)

    override fun profileChanged() {
        identity.value.accountId?.let(forgetOwn)
        revisions.bump()
    }

    override fun checkUncertainBackground(accountId: String, shownId: String?) {
        scope.launch {
            val fresh = try {
                ownProfile(accountId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
            val now = fresh.background?.id
            if (now == shownId) return@launch
            profileChanged()
            notify(if (now != null) ProfileNotice.BACKGROUND_SAVED else ProfileNotice.BACKGROUND_REMOVED)
        }
    }

    override fun notify(notice: ProfileNotice) {
        feedback().showProfile(notice)
    }

    /** A background request: its failure classified (`coverErrorMessage`); a 403 also reaches the access gate. */
    private suspend fun <T> background(block: suspend () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: PublicApiFailure) {
        if (failure.status == FORBIDDEN) reportRefusal(failure)
        throw CoverRequestException(CoverSaveFailure.Http(failure.status))
    } catch (_: SessionRequired) {
        throw CoverRequestException(CoverSaveFailure.Http(UNAUTHENTICATED))
    } catch (unreachable: PublicApiUnreachable) {
        throw CoverRequestException(if (unreachable.timedOut) CoverSaveFailure.Timeout else CoverSaveFailure.Network)
    } catch (_: Exception) {
        throw CoverRequestException(CoverSaveFailure.Network)
    }

    private companion object {
        const val FORBIDDEN = 403
        const val UNAUTHENTICATED = 401
    }
}
