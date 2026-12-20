package com.artvenn.app.profile

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.os.Build
import android.provider.MediaStore
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * The single-photo source's fallback (record section 6, A2b ruling 21): each profile photo entry
 * (头像 on the 用户 page and in the avatar editor, the background editor, the registration avatar)
 * launches the AndroidX `PickVisualMedia` contract for images only, which picks the system photo
 * picker where the device has one, else the system's fallback picker, else the document picker
 * (`ACTION_OPEN_DOCUMENT` for `image/...`): no device is left without a way to choose a photo. The
 * older platform is stood in for by the platform version the contract reads; Robolectric runs one
 * device configuration.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhotoPickerFallbackTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)

    private fun intent(): Intent = ActivityResultContracts.PickVisualMedia().createIntent(context, request)

    /** Runs [block] as on a platform version without the system photo picker (API 29). */
    private fun <T> onAnOlderPlatform(block: () -> T): T {
        val actual = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.Q)
        try {
            return block()
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", actual)
        }
    }

    @Test
    fun aDeviceWithTheSystemPhotoPickerUsesIt() {
        val picked = intent()
        assertEquals(MediaStore.ACTION_PICK_IMAGES, picked.action)
        assertEquals("image/*", picked.type)
    }

    @Test
    fun withoutTheSystemPickerTheSystemFallbackPickerIsUsed() {
        val fallback = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = "com.example.picker"
                name = "com.example.picker.Pick"
                // The contract only takes a system app's fallback picker.
                applicationInfo = ApplicationInfo().apply {
                    packageName = "com.example.picker"
                    flags = ApplicationInfo.FLAG_SYSTEM
                }
            }
        }
        shadowOf(context.packageManager).addResolveInfoForIntent(
            Intent(ActivityResultContracts.PickVisualMedia.ACTION_SYSTEM_FALLBACK_PICK_IMAGES),
            fallback,
        )
        val picked = onAnOlderPlatform { intent() }
        assertEquals(ActivityResultContracts.PickVisualMedia.ACTION_SYSTEM_FALLBACK_PICK_IMAGES, picked.action)
        assertEquals("image/*", picked.type)
        assertEquals("com.example.picker.Pick", picked.component?.className)
    }

    @Test
    fun withNeitherTheDocumentPickerChoosesAnImage() {
        val picked = onAnOlderPlatform { intent() }
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picked.action)
        assertEquals("image/*", picked.type)
    }

    @Test
    fun publishingDocumentFallbackCanSelectBothPartsOfALivePhoto() {
        val picked = onAnOlderPlatform {
            ActivityResultContracts.PickMultipleVisualMedia(50).createIntent(
                context, PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
            )
        }
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picked.action)
        assertEquals(setOf("image/*", "video/*"), picked.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toSet())
    }

    /** Only work publishing uses the visual picker for matching Live Photo video. */
    @Test
    fun profileAndOtherPhotoEntriesKeepTheirImageOnlyPicker() {
        // The test runs in the app module (apps/android/ArtVenn/app).
        val sources = File("src/main/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(sources.size > 100)
        val launchers = sources.filter { it.readText().contains("rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia())") }
        assertEquals(
            setOf("AvatarEditor.kt", "BackgroundEditor.kt", "UserPage.kt", "RegistrationAvatar.kt", "ArticleMedia.kt"),
            launchers.map { it.name }.toSet(),
        )
        val multiPhoto = sources.filter { it.readText().contains("ActivityResultContracts.PickMultipleVisualMedia(") }
        assertEquals(1, multiPhoto.count { it.name == "PublishingLayer.kt" })
        val article = multiPhoto.single { it.name == "ArticleMedia.kt" }.readText()
        assertTrue(article.contains("PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)"))
        assertTrue(article.contains("batchPicker.launch(request)"))
        assertTrue(!article.contains("PickVisualMedia.ImageAndVideo"))
        for (file in launchers + multiPhoto) {
            val text = file.readText()
            val type = if (file.name == "PublishingLayer.kt") "ImageAndVideo" else "ImageOnly"
            assertTrue(file.name, text.contains("PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.$type)"))
        }
        val others = sources.filter { file ->
            val text = file.readText()
            OTHER_PICKERS.any { text.contains(it) }
        }
        assertEquals(listOf("PrivateEvidencePanel.kt"), others.map { it.name })
        val evidence = others.single().readText()
        assertTrue(evidence.contains("ActivityResultContracts.OpenDocument()"))
        assertTrue(evidence.contains("picker.launch(CommunityReportEvidenceMimeType.entries.map { it.wire }.toTypedArray())"))
    }

    private companion object {
        val OTHER_PICKERS = listOf("ACTION_GET_CONTENT", "ActivityResultContracts.GetContent", "ActivityResultContracts.OpenDocument", "ACTION_PICK_IMAGES")
    }
}
