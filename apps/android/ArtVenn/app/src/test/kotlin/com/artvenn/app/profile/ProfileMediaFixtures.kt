package com.artvenn.app.profile

import androidx.compose.ui.graphics.ImageBitmap
import com.artvenn.app.data.CommandFailure
import com.artvenn.app.data.CoverRequestException
import com.artvenn.app.data.ProfileMediaSources
import com.artvenn.app.data.ProfileNotice
import com.artvenn.app.media.AvatarExportException
import com.artvenn.app.media.ProfilePhoto
import com.artvenn.app.media.ProfilePhotoTools
import com.artvenn.model.AuthorPrivacy
import com.artvenn.model.AuthorProfile
import com.artvenn.model.AuthorTotals
import com.artvenn.model.ListPrivacy
import com.artvenn.model.ProfileMedia
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.media.AvatarSaveStart
import com.artvenn.reading.media.AvatarSaveStatus
import com.artvenn.reading.media.CoverExportException
import com.artvenn.reading.media.CoverExportResult
import com.artvenn.reading.media.CropArea
import com.artvenn.reading.media.HeaderBox
import com.artvenn.reading.social.ProfileStudioFields
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

internal val MEDIA_OWNER_ID = "user-" + "a".repeat(32)
internal val MEDIA_OTHER_ID = "user-" + "b".repeat(32)
internal val MEDIA_ONE = "user-media-" + "1".repeat(32)
internal val MEDIA_TWO = "user-media-" + "2".repeat(32)

/** A minimal PNG signature with an IEND chunk: what the exports hand on. */
internal val SYNTHETIC_EXPORT_PNG: ByteArray = byteArrayOf(
    137.toByte(), 80, 78, 71, 13, 10, 26, 10,
    0, 0, 0, 0, 73, 69, 78, 68, 0xAE.toByte(), 0x42, 0x60, 0x82.toByte(),
)

internal fun mediaIdentity(accountId: String?, status: IdentityStatus, revision: Long = 1): IdentityState =
    IdentityState(accountId, accountId?.let { AccountProfile(it, "owner", "主人甲") }, status, revision = revision, sequence = 1)

internal fun background(id: String) = ProfileMedia(id, "/v1/community/media/$id", 1600, 1200)

internal fun mediaProfile(
    id: String = MEDIA_OWNER_ID,
    background: ProfileMedia? = null,
    avatar: ProfileMedia? = null,
    studioName: String? = null,
    studioNameSuffix: String? = null,
    owner: Boolean = true,
) = AuthorProfile(
    id = id,
    handle = "owner",
    displayName = "主人甲",
    bio = "临池",
    avatar = avatar,
    isOwner = owner,
    following = false,
    privacy = AuthorPrivacy(ListPrivacy.PRIVATE, ListPrivacy.PRIVATE, ListPrivacy.PRIVATE, ListPrivacy.PRIVATE),
    totals = AuthorTotals(0, 0, 0, 0, 0),
    nextAvatarChangeAt = null,
    background = background,
    studioName = studioName,
    studioNameSuffix = studioNameSuffix,
)

/** A decoded photo; its display copy exists only where a test draws it (Robolectric). */
internal class FakePhoto(
    override val width: Int = 2000,
    override val height: Int = 1500,
    override val opaque: Boolean = true,
) : ProfilePhoto {
    override val display: ImageBitmap by lazy { ImageBitmap(width / 20, height / 20) }
    var released = false

    override fun release() {
        released = true
    }
}

internal class FakePhotoTools : ProfilePhotoTools {
    val reads = CopyOnWriteArrayList<String>()
    var readFailure: Exception? = null
    var nextPhoto: () -> ProfilePhoto = { FakePhoto() }
    val avatarExports = CopyOnWriteArrayList<CropArea>()
    var avatarFailure: AvatarExportException? = null
    var avatarGate: CompletableDeferred<Unit>? = null
    val coverExports = AtomicInteger()
    var coverFailure: Exception? = null
    var coverGate: CompletableDeferred<Unit>? = null

    override suspend fun read(uri: String): ProfilePhoto {
        reads += uri
        readFailure?.let { throw it }
        return nextPhoto()
    }

    override suspend fun exportAvatar(photo: ProfilePhoto, area: CropArea): ByteArray {
        avatarExports += area
        avatarGate?.await()
        // An export after the photo was released would draw from recycled pixels.
        check((photo as? FakePhoto)?.released != true) { "exported a released photo" }
        avatarFailure?.let { throw it }
        return SYNTHETIC_EXPORT_PNG
    }

    override suspend fun exportCover(photo: ProfilePhoto, area: CropArea): CoverExportResult {
        coverExports.incrementAndGet()
        // The real export draws and encodes without suspending: a cancellation does not stop it.
        coverGate?.let { gate -> withContext(NonCancellable) { gate.await() } }
        // An export after the photo was released would draw from recycled pixels.
        check((photo as? FakePhoto)?.released != true) { "exported a released photo" }
        coverFailure?.let { throw it }
        // A new array per export: a retry is recognised by its identity.
        return CoverExportResult(SYNTHETIC_EXPORT_PNG.copyOf(), 1600, 1200)
    }
}

/** Scripted profile sources: each answer list is consumed in order (the last one repeats). */
internal class FakeProfileMediaSources(
    initial: IdentityState = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CONFIRMED),
) : ProfileMediaSources {
    override val identity = MutableStateFlow(initial)
    override val avatarStatus = MutableStateFlow<AvatarSaveStatus?>(null)
    override val avatarSaving = MutableStateFlow(false)
    override val avatarSaved = MutableSharedFlow<String>(extraBufferCapacity = 4)
    override val photos = FakePhotoTools()
    override val detached: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    val checks = AtomicInteger()
    val profiles = ArrayDeque<Result<AuthorProfile>>(listOf(Result.success(mediaProfile())))
    val profileReads = AtomicInteger()
    var profileGate: CompletableDeferred<Unit>? = null
    val profileSaves = CopyOnWriteArrayList<Triple<String, String, ProfileStudioFields?>>()
    var saveFailure: CommandFailure? = null
    var saveGate: CompletableDeferred<Unit>? = null
    val avatarStarts = CopyOnWriteArrayList<ByteArray>()
    var avatarStart: AvatarSaveStart? = null
    val avatarRetries = AtomicInteger()
    val uploads = CopyOnWriteArrayList<Pair<ByteArray, String>>()
    val uploadResults = ArrayDeque<Result<String>>(listOf(Result.success(MEDIA_ONE)))
    var uploadGate: CompletableDeferred<Unit>? = null
    val binds = CopyOnWriteArrayList<Pair<String, String?>>()
    val bindResults = ArrayDeque<Result<Unit>>(listOf(Result.success(Unit)))
    val headerPictures = CopyOnWriteArrayList<String>()
    var headerGate: CompletableDeferred<Unit>? = null
    var header: HeaderBox? = null
    val changes = AtomicInteger()
    val notices = CopyOnWriteArrayList<ProfileNotice>()
    val uncertainChecks = CopyOnWriteArrayList<Pair<String, String?>>()
    private val keys = AtomicInteger()

    private fun <T> ArrayDeque<T>.next(): T = if (size > 1) removeFirst() else first()

    override suspend fun checkIdentity() {
        checks.incrementAndGet()
    }

    override suspend fun ownProfile(accountId: String): AuthorProfile {
        profileReads.incrementAndGet()
        profileGate?.await()
        return profiles.next().getOrThrow()
    }

    override suspend fun saveProfile(displayName: String, bio: String, studio: ProfileStudioFields?) {
        profileSaves += Triple(displayName, bio, studio)
        saveGate?.await()
        saveFailure?.let { throw it }
    }

    override suspend fun beginAvatar(png: ByteArray): AvatarSaveStart {
        avatarStarts += png
        return avatarStart ?: error("no scripted avatar start")
    }

    override fun retryAvatar() {
        avatarRetries.incrementAndGet()
    }

    override suspend fun uploadBackground(png: ByteArray, uploadId: String): String {
        uploads += png to uploadId
        uploadGate?.await()
        return uploadResults.next().getOrThrow()
    }

    var onBind: (() -> Unit)? = null

    override suspend fun bindBackground(saveId: String, mediaId: String?) {
        binds += saveId to mediaId
        onBind?.invoke()
        bindResults.next().getOrThrow()
    }

    override suspend fun awaitHeaderPicture(accountId: String, background: ProfileMedia) {
        headerPictures += background.id
        headerGate?.await()
    }

    override fun headerBox(accountId: String?): HeaderBox? = header

    override fun profileChanged() {
        changes.incrementAndGet()
    }

    override fun checkUncertainBackground(accountId: String, shownId: String?) {
        uncertainChecks += accountId to shownId
    }

    override fun notify(notice: ProfileNotice) {
        notices += notice
    }

    override fun newKey(): String = "00000000-0000-4000-8000-" + keys.incrementAndGet().toString().padStart(12, '0')
}

internal fun httpFailure(status: Int) = CoverRequestException(com.artvenn.reading.media.CoverSaveFailure.Http(status))

internal fun refusedPhoto(code: com.artvenn.reading.media.CoverErrorCode) = CoverExportException(code)
