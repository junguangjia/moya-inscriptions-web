package com.artvenn.app.publishing

import com.artvenn.model.OriginalStillType
import com.artvenn.model.PublicApiDtoCodec
import com.artvenn.model.PublishingComponentRole
import com.artvenn.model.PublishingComponentState
import com.artvenn.model.PublishingHolder
import com.artvenn.model.PublishingItemKind
import com.artvenn.model.PublishingMediaComponent
import com.artvenn.model.PublishingMediaItem
import com.artvenn.model.PublishingMediaState
import com.artvenn.model.PublishingQuality
import com.artvenn.model.RegisterOriginalMotionPhoto
import com.artvenn.model.RegisterStandardLivePhoto
import com.artvenn.model.RequestIdentity
import com.artvenn.model.StandardStillOutcome
import com.artvenn.model.StandardStillType
import java.io.DataOutputStream
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PublishingMotionPhotoTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun validatesMotionPhotoDirectoryAgainstContainerBytes() {
        val file = writeContainer("motion.jpg")
        val xmp = directory(videoLength = 24)
        assertEquals(PreparedMotionPhoto(1_501, 4, 4, 24), validatePublishingMotionPhoto(file, OriginalStillType.JPEG, xmp))
        assertNull(validatePublishingMotionPhoto(file, OriginalStillType.JPEG, "<xmp/>".encodeToByteArray()))
        assertNull(validatePublishingMotionPhoto(file, OriginalStillType.JPEG, byteArrayOf(-1, -2)))
        assertThrows(IllegalArgumentException::class.java) {
            validatePublishingMotionPhoto(file, OriginalStillType.JPEG, directory(videoLength = 25))
        }
        assertThrows(IllegalArgumentException::class.java) {
            validatePublishingMotionPhoto(file, OriginalStillType.JPEG, directory(videoLength = 24, prefix = "<!DOCTYPE xmp>"))
        }
    }

    @Test
    fun validatesHeicVideoBoxAndRejectsMissingMovieMetadata() {
        val correct = writeContainer("motion.heic", heic = true)
        val xmp = directory(videoLength = 24, heic = true)
        assertEquals(PreparedMotionPhoto(1_501, 8, 16, 24), validatePublishingMotionPhoto(correct, OriginalStillType.HEIC, xmp))
        val invalid = writeContainer("bad.heic", heic = true, withMovieMetadata = false)
        assertThrows(IllegalArgumentException::class.java) {
            validatePublishingMotionPhoto(invalid, OriginalStillType.HEIC, xmp)
        }
    }

    @Test
    fun standardRegistrationUsesSeparateOptimizedVideoWithoutInventingAnIdentifier() {
        val holder = PublishingHolder(sessionId = "publishing-session-${"b".repeat(32)}")
        val request = RegisterStandardLivePhoto(
            RequestIdentity.next(), holder, 100, StandardStillType.WEBP, StandardStillOutcome.RETAINED,
            500, identifierSha256 = null, stillTimeMs = 1400,
        )
        fun encode(input: RegisterStandardLivePhoto) =
            Json.parseToJsonElement(PublicApiDtoCodec.encodeRegisterStandardLivePhoto(input)).jsonObject

        val wire = encode(request)
        assertEquals("standard-live-v1", wire.getValue("processingProfile").jsonPrimitive.content)
        val components = wire.getValue("components").jsonArray.map { it.jsonObject }
        assertEquals(listOf("still", "motion"), components.map { it.getValue("role").jsonPrimitive.content })
        assertEquals(listOf("image/webp", "video/mp4"), components.map { it.getValue("contentType").jsonPrimitive.content })
        assertEquals(listOf("retained", "optimized"), components.map { it.getValue("standardOutcome").jsonPrimitive.content })
        val pairing = wire.getValue("clientPairing").jsonObject
        assertEquals("motion-photo-container", pairing.getValue("method").jsonPrimitive.content)
        assertEquals("1400", pairing.getValue("stillTimeMs").jsonPrimitive.content)
        assertFalse(pairing.containsKey("identifierSha256"))
        val apple = encode(request.copy(identifierSha256 = "c".repeat(64))).getValue("clientPairing").jsonObject
        assertEquals("apple-content-identifier", apple.getValue("method").jsonPrimitive.content)
    }

    @Test
    fun writesExistingRegistrationContractAndOnlyAcceptsPackageReceipt() {
        val payload = PublicApiDtoCodec.encodeRegisterOriginalMotionPhoto(RegisterOriginalMotionPhoto(
            RequestIdentity.next(), PublishingHolder(sessionId = "publishing-session-${"b".repeat(32)}"),
            100, OriginalStillType.JPEG, stillTimeMs = null,
        ))
        val command = Json.parseToJsonElement(payload).jsonObject
        assertEquals("live", command.getValue("kind").jsonPrimitive.content)
        assertEquals("original", command.getValue("qualityMode").jsonPrimitive.content)
        val pairing = command.getValue("clientPairing").jsonObject
        assertEquals("motion-photo-container", pairing.getValue("method").jsonPrimitive.content)
        assertFalse(pairing.containsKey("stillTimeMs"))
        val component = command.getValue("components").jsonArray.single().jsonObject
        assertEquals("package", component.getValue("role").jsonPrimitive.content)
        val photo = LocalPublishingPhoto(
            PreparedPublishingPhoto(RequestIdentity.next(), 200, 200, 100, digest = "a".repeat(64),
                originalType = OriginalStillType.JPEG, motionPhoto = PreparedMotionPhoto(null)),
            RequestIdentity.next(),
        )
        val serverComponent = PublishingMediaComponent(
            "media-component-${"b".repeat(32)}", PublishingComponentRole.PACKAGE, PublishingComponentState.VERIFIED, 100, 100,
        )
        val item = PublishingMediaItem(
            "media-item-${"a".repeat(32)}", PublishingItemKind.LIVE, PublishingQuality.ORIGINAL,
            PublishingMediaState.READY, null, listOf(serverComponent),
        )
        assertEquals(PublishingItemKind.LIVE, photo.observe(item).contentItem().kind)
        assertThrows(IllegalStateException::class.java) {
            photo.observe(item.copy(components = listOf(serverComponent.copy(role = PublishingComponentRole.STILL))))
        }
    }

    private fun directory(videoLength: Int, heic: Boolean = false, prefix: String = ""): ByteArray = """
        $prefix<xmp xmlns:c="http://ns.google.com/photos/1.0/container/"
             xmlns:entry="http://ns.google.com/photos/1.0/container/item/"
             xmlns:camera="http://ns.google.com/photos/1.0/camera/"
             camera:MotionPhotoPresentationTimestampUs="1500500">
          <c:Directory>
            <c:Item entry:Semantic="Primary" entry:Mime="${if (heic) "image/heic" else "image/jpeg"}"
                    entry:Padding="${if (heic) 8 else 0}"/>
            <c:Item entry:Semantic="MotionPhoto"><entry:Mime>video/mp4</entry:Mime><entry:Length>$videoLength</entry:Length></c:Item>
          </c:Directory>
        </xmp>
    """.trimIndent().encodeToByteArray()

    private fun writeContainer(name: String, heic: Boolean = false, withMovieMetadata: Boolean = true): File =
        temporary.newFile(name).also { file ->
            DataOutputStream(file.outputStream()).use { bytes ->
                if (heic) {
                    bytes.writeInt(8)
                    bytes.writeBytes("mdat")
                    bytes.writeInt(32)
                    bytes.writeBytes("mpvd")
                } else {
                    bytes.writeShort(0xffd8)
                    bytes.writeShort(0xffd9)
                }
                bytes.writeInt(16)
                bytes.writeBytes("ftypisom")
                bytes.writeInt(0)
                bytes.writeInt(8)
                bytes.writeBytes(if (withMovieMetadata) "moov" else "mdat")
            }
        }
}
