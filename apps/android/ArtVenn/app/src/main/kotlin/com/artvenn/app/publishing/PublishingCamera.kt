package com.artvenn.app.publishing

import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import com.artvenn.app.R
import com.artvenn.model.RequestIdentity
import com.artvenn.reading.CommunityIdentifiers
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

public class PublishingCameraProvider : FileProvider()

internal data class PublishingCamera(
    val available: Boolean,
    val pending: Boolean,
    val failed: Boolean,
    val recoverable: Boolean,
    val launch: () -> Unit,
)

internal data class PendingCameraPhoto(
    val actor: PublishingActor, val key: String, val originalQuality: Boolean = false, val temporary: Boolean = false,
) {
    fun saved(): String = "${actor.id}:${actor.revision}:$key" +
        (if (originalQuality) ":original" else "") + (if (temporary) ":temporary" else "")

    fun canImport(identity: PublishingActor?, view: PublishingViewState): Boolean =
        actor == identity && actor == view.actor && temporary == view.temporary && view.limits != null &&
            !view.busy && !view.uploading && !view.queued && view.pendingRemoval == null &&
            view.journal?.commandPending != true && when (view.screen) {
                PublishingScreen.START, PublishingScreen.MEDIA -> true
                PublishingScreen.EDIT -> view.journal?.content?.canEditText() == true
                PublishingScreen.DRAFTS, PublishingScreen.PREVIEW -> false
            }

    companion object {
        fun restore(saved: String?): PendingCameraPhoto? {
            val temporary = saved?.endsWith(":temporary") == true
            val fields = saved?.removeSuffix(":temporary")?.split(':') ?: return null
            if (fields.size !in 3..4 || !CommunityIdentifiers.isAuthorId(fields[0]) || !RequestIdentity.isValid(fields[2])) {
                return null
            }
            val quality = fields.getOrNull(3)
            if (quality != null && quality != "original") return null
            val revision = fields[1].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            return PendingCameraPhoto(PublishingActor(fields[0], revision), fields[2], originalQuality = quality != null, temporary = temporary)
        }
    }
}

/** The camera receives only the original FileProvider grant. Each account can recover
 * its own captures after a cancelled import, a slow recheck or a process restart. */
internal class PublishingCameraFiles(private val cache: File, private val privateFiles: File) {
    private fun directory(account: String, durable: Boolean): File {
        require(CommunityIdentifiers.isAuthorId(account))
        return if (durable) File(privateFiles, "standard-photo-cache/$account")
            else File(cache, "publishing-camera/$account")
    }

    fun file(photo: PendingCameraPhoto, durable: Boolean = false): File {
        require(RequestIdentity.isValid(photo.key))
        val mode = if (photo.temporary) "temporary" else "capture"
        val quality = if (photo.originalQuality) "original" else "standard"
        return File(directory(photo.actor.id, durable), "$mode-$quality-${photo.key}.jpg")
    }

    fun reserve(photo: PendingCameraPhoto, now: Long = System.currentTimeMillis()): File {
        val output = file(photo)
        val parent = requireNotNull(output.parentFile)
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) throw IOException("Camera cache unavailable")
        parent.listFiles()?.forEach { candidate ->
            val old = parse(photo.actor, candidate) ?: return@forEach
            if (candidate.length() == 0L && candidate.lastModified() < now - 3_600_000L) removeEmpty(old)
        }
        if (file(photo, true).exists() || !output.createNewFile()) throw IOException("Camera destination already exists")
        // One inode, no second copy. A system cache purge cannot remove the ordinary
        // capture while the private link is held. Temporary sessions keep no private link.
        if (!photo.temporary) {
            val held = file(photo, true)
            try {
                held.parentFile?.mkdirs()
                Files.createLink(held.toPath(), output.toPath())
            } catch (_: IOException) {
                // A provider without hard links still retains the account-scoped camera file.
            } catch (_: UnsupportedOperationException) {
                // Same fallback on a filesystem that cannot link across the two directories.
            }
        }
        return output
    }

    private fun parse(actor: PublishingActor, candidate: File): PendingCameraPhoto? {
        val match = captureName.matchEntire(candidate.name) ?: return null
        val key = match.groupValues[3]
        if (!RequestIdentity.isValid(key) || Files.isSymbolicLink(candidate.toPath()) || !candidate.isFile) return null
        return PendingCameraPhoto(actor, key, match.groupValues[2] == "original", match.groupValues[1] == "temporary")
    }

    fun recover(actor: PublishingActor, temporary: Boolean): PendingCameraPhoto? {
        for (durable in if (temporary) listOf(false) else listOf(true, false)) {
            for (entry in directory(actor.id, durable).listFiles().orEmpty()) {
                val photo = parse(actor, entry) ?: continue
                if (photo.temporary == temporary && entry.length() > 0) return photo
            }
        }
        return null
    }

    fun readable(photo: PendingCameraPhoto): File {
        val output = file(photo)
        if (!photo.temporary && !output.exists()) {
            output.parentFile?.mkdirs()
            Files.createLink(output.toPath(), file(photo, true).toPath())
        }
        if (Files.isSymbolicLink(output.toPath()) || !output.isFile || output.length() == 0L) {
            throw IOException("Camera photo unavailable")
        }
        return output
    }

    fun removeEmpty(photo: PendingCameraPhoto) {
        for (entry in listOf(file(photo), file(photo, true))) {
            if (entry.length() == 0L) entry.delete()
        }
    }

    fun discard(photo: PendingCameraPhoto): Boolean {
        val removed = file(photo).let { it.delete() || !it.exists() }
        val released = file(photo, true).let { it.delete() || !it.exists() }
        return removed && released
    }

    private companion object {
        val captureName = Regex("(capture|temporary)-(standard|original)-([a-f0-9-]{36})[.]jpg")
    }
}

@Composable
internal fun rememberPublishingCamera(
    actor: PublishingActor?, model: PublishingModel, originalQuality: Boolean, state: PublishingViewState, active: Boolean,
): PublishingCamera {
    val context = LocalContext.current.applicationContext
    val files = remember(context) { PublishingCameraFiles(context.cacheDir, context.noBackupFilesDir) }
    val camera = remember(context, actor) { if (actor != null) systemCamera(context) else null }
    val scope = rememberCoroutineScope()
    var savedPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    var returned by remember { mutableStateOf<PendingCameraPhoto?>(null) }
    var failed by remember(actor) { mutableStateOf(false) }
    var version by remember { mutableStateOf(0) }
    var recovering by remember(actor, state.temporary) { mutableStateOf<PendingCameraPhoto?>(null) }
    var choosing by remember(actor, state.temporary) { mutableStateOf(false) }
    var discarding by remember(actor, state.temporary) { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }

    LaunchedEffect(actor, state.temporary, savedPhoto, version) {
        recovering = if (actor == null || savedPhoto != null) null else withContext(Dispatchers.IO) {
            files.recover(actor, state.temporary)
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val pending = PendingCameraPhoto.restore(savedPhoto)
        savedPhoto = null
        if (pending != null) {
            val uri = runCatching { cameraUri(context, files.file(pending)) }.getOrNull()
            if (uri != null) context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            if (result.resultCode == Activity.RESULT_OK) returned = pending
            else scope.launch { withContext(Dispatchers.IO) { files.removeEmpty(pending) } }
            version++
        }
    }

    // One attempt for a successful capture. An interrupted or refused import stays
    // available via the camera tile, and only another explicit tap can retry it.
    LaunchedEffect(returned, actor, active, returned?.canImport(actor, state)) {
        val pending = returned ?: return@LaunchedEffect
        if (!active || !pending.canImport(actor, state)) return@LaunchedEffect
        if (model.needsOriginalDraft(state)) {
            // Keep the capture on disk. A later explicit recovery may import it.
            returned = null
            version++
            return@LaunchedEffect
        }
        val uri = try {
            withContext(Dispatchers.IO) { cameraUri(context, files.readable(pending)) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            returned = null
            failed = true
            return@LaunchedEffect
        }
        if (!pending.canImport(model.identity.value.publishingActor(), model.state.value)) return@LaunchedEffect
        returned = null
        model.pickPhotos(pending.actor, listOf(uri), originalQuality = pending.originalQuality, onStored = {
            withContext(NonCancellable + Dispatchers.IO) { files.discard(pending) }
        }, onCompletion = { version++ })
    }

    val previous = recovering?.takeIf { it.actor == actor && it.temporary == state.temporary }
    if (active && previous != null && choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.space_camera_resume)) },
            text = { Text(stringResource(R.string.space_camera_pending)) },
            confirmButton = {
                PublishingPhoneAction(stringResource(R.string.space_import_continue), {
                    choosing = false
                    returned = previous
                }, enabled = previous.canImport(actor, state))
            },
            dismissButton = {
                PublishingPhoneAction(stringResource(R.string.space_camera_discard), {
                    choosing = false
                    discarding = true
                })
            },
        )
    }
    if (active && previous != null && discarding) {
        PublishingConfirmation(R.string.space_camera_confirm, { discarding = false }) {
            discarding = false
            if (model.identity.value.publishingActor() == previous.actor) scope.launch {
                failed = !withContext(Dispatchers.IO) { files.discard(previous) }
                version++
            }
        }
    }

    return PublishingCamera(camera != null || previous != null, savedPhoto != null || preparing, failed, previous != null) {
        if (model.needsOriginalDraft(model.state.value)) return@PublishingCamera
        if (previous != null) choosing = true
        else if (actor != null && camera != null && savedPhoto == null && !preparing) {
            val pending = PendingCameraPhoto(actor, RequestIdentity.next(), originalQuality, state.temporary)
            failed = false
            preparing = true
            scope.launch {
                try {
                    val uri = withContext(Dispatchers.IO) { cameraUri(context, files.reserve(pending)) }
                    if (model.identity.value.publishingActor() != actor || !pending.canImport(actor, model.state.value)) {
                        withContext(Dispatchers.IO) { files.removeEmpty(pending) }
                        return@launch
                    }
                    val capture = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                        component = camera
                        putExtra(MediaStore.EXTRA_OUTPUT, uri)
                        clipData = ClipData.newRawUri("photo", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    }
                    savedPhoto = pending.saved()
                    launcher.launch(capture)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                    savedPhoto = null
                    withContext(Dispatchers.IO) { files.removeEmpty(pending) }
                } finally {
                    preparing = false
                }
            }
        }
    }
}

private fun cameraUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.publishing-camera", file)

@Suppress("DEPRECATION")
private fun systemCamera(context: Context): ComponentName? {
    val manager = context.packageManager
    if (!manager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) return null
    val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY
    val available = manager.queryIntentActivities(Intent(MediaStore.ACTION_IMAGE_CAPTURE), flags)
    val activity = available.firstOrNull { it.activityInfo.exported }?.activityInfo ?: return null
    return ComponentName(activity.packageName, activity.name)
}
