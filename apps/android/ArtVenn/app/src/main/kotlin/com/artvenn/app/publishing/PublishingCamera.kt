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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.artvenn.model.RequestIdentity
import com.artvenn.reading.CommunityIdentifiers
import java.io.File
import java.io.IOException

public class PublishingCameraProvider : FileProvider()

internal data class PublishingCamera(
    val available: Boolean,
    val pending: Boolean,
    val failed: Boolean,
    val launch: () -> Unit,
)

internal data class PendingCameraPhoto(
    val actor: PublishingActor, val key: String, val originalQuality: Boolean = false,
) {
    fun saved(): String = "${actor.id}:${actor.revision}:$key" + if (originalQuality) ":original" else ""

    companion object {
        fun restore(saved: String?): PendingCameraPhoto? {
            val fields = saved?.split(':') ?: return null
            if (fields.size !in 3..4 || !CommunityIdentifiers.isAuthorId(fields[0]) || !RequestIdentity.isValid(fields[2])) {
                return null
            }
            val quality = fields.getOrNull(3)
            if (quality != null && quality != "original") return null
            val revision = fields[1].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            return PendingCameraPhoto(PublishingActor(fields[0], revision), fields[2], originalQuality = quality != null)
        }
    }
}

internal class PublishingCameraFiles(cacheDirectory: File) {
    private val directory = File(cacheDirectory, "publishing-camera")

    fun file(key: String): File {
        require(RequestIdentity.isValid(key))
        return File(directory, "$key.jpg")
    }

    fun reserve(key: String, now: Long = System.currentTimeMillis()): File {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("Camera cache unavailable")
        directory.listFiles()?.forEach { candidate ->
            if (candidate.extension == "jpg" && RequestIdentity.isValid(candidate.nameWithoutExtension) &&
                candidate.lastModified() < now - MAX_ABANDONED_AGE_MILLIS
            ) candidate.delete()
        }
        return file(key).also {
            if (!it.createNewFile()) throw IOException("Camera destination already exists")
        }
    }

    private companion object {
        const val MAX_ABANDONED_AGE_MILLIS = 60 * 60 * 1_000L
    }
}

@Composable
internal fun rememberPublishingCamera(
    actor: PublishingActor?, model: PublishingModel, originalQuality: Boolean,
): PublishingCamera {
    val context = LocalContext.current.applicationContext
    val files = remember(context) { PublishingCameraFiles(context.cacheDir) }
    val camera = remember(context, actor) { if (actor != null) systemCamera(context) else null }
    var savedPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by remember(actor) { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val pending = PendingCameraPhoto.restore(savedPhoto)
        savedPhoto = null
        if (pending != null) {
            val file = files.file(pending.key)
            val uri = runCatching { cameraUri(context, file) }.getOrNull()
            if (uri != null) context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val succeeded = result.resultCode == Activity.RESULT_OK
            if (succeeded && pending.actor == actor && uri != null && file.isFile && file.length() > 0) {
                model.pickPhotos(pending.actor, listOf(uri), originalQuality = pending.originalQuality) { file.delete() }
            } else {
                file.delete()
                if (succeeded && pending.actor == actor) failed = true
            }
        }
    }
    return PublishingCamera(camera != null, savedPhoto != null, failed) {
        if (actor != null && camera != null && savedPhoto == null) {
            val key = RequestIdentity.next()
            var file: File? = null
            failed = false
            try {
                file = files.reserve(key)
                val uri = cameraUri(context, file)
                val capture = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                    component = camera
                    putExtra(MediaStore.EXTRA_OUTPUT, uri)
                    clipData = ClipData.newRawUri("photo", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
                savedPhoto = PendingCameraPhoto(actor, key, originalQuality).saved()
                launcher.launch(capture)
            } catch (_: Exception) {
                failed = true
                file?.delete()
                savedPhoto = null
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
