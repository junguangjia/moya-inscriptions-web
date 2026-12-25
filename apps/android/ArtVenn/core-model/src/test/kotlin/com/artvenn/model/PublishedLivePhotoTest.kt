package com.artvenn.model

import kotlinx.serialization.json.Json
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PublishedLivePhotoTest {
    private val id = "media-item-" + "a".repeat(32)
    private val other = "media-item-" + "b".repeat(32)
    private val motion = "/api/community/publishing/media/$id/motion/base"

    @Test
    fun exposesAudioFlagFromCurrentWireAndHandlesItsAbsence() {
        val wire = """{"id":"$id","src":"/api/community/publishing/media/$id/display/base","width":960,"height":1200,"kind":"live","motionSrc":"$motion","hasAudio":true}"""
        val current = Json.decodeFromString<WorkMedia>(wire)
        assertTrue(PublishedLivePhoto.of(current)!!.hasAudio)
        assertFalse(PublishedLivePhoto.of(current.copy(hasAudio = null))!!.hasAudio)
    }

    @Test
    fun acceptsOnlyOwnMotionRelayOrUnsignedPublishedHttps() {
        val source = assertIs<PublishedMotionSource.Relay>(PublishedLivePhoto.of(media(motion))!!.source)
        assertEquals(id, source.itemId)
        assertEquals("base", source.editKey)
        assertIs<PublishedMotionSource.UnsignedUrl>(PublishedLivePhoto.of(media("https://media.example.invalid/path/clip.mp4"))!!.source)

        assertNull(PublishedLivePhoto.of(media(motion.replace(id, other))))
        assertNull(PublishedLivePhoto.of(media(motion.replace("/motion/", "/display/"))))
        assertNull(PublishedLivePhoto.of(media(motion + "?version=example")))
        assertNull(PublishedLivePhoto.of(media("http://media.example.invalid/path/clip.mp4")))
        assertNull(PublishedLivePhoto.of(media("https://media.example.invalid/path/clip.mp4?query=example")))
        assertNull(PublishedLivePhoto.of(media("https://media.example.invalid/path/clip.mp4#fragment")))
    }

    @Test
    fun publishedArticleMediaUsesTheSameMotionPolicy() {
        val article = ArticleManagedMedia(
            id, "https://media.example.invalid/still.webp", 960, 1200,
            kind = WorkMediaKind.LIVE, motionSrc = motion, hasAudio = true,
        )
        assertEquals(PublishedLivePhoto.of(media(motion).copy(hasAudio = true)), PublishedLivePhoto.of(article))
        assertNull(PublishedLivePhoto.of(article.copy(motionSrc = motion.replace(id, other))))
        assertNull(PublishedLivePhoto.of(article.copy(kind = WorkMediaKind.STATIC)))
        assertNull(PublishedLivePhoto.of(article.copy(motionSrc = null)))
    }

    @Test
    fun excludesStaticLegacyAndIncompleteMotion() {
        assertNull(PublishedLivePhoto.of(media(motion).copy(kind = WorkMediaKind.STATIC)))
        assertNull(PublishedLivePhoto.of(media(motion).copy(kind = WorkMediaKind.UNKNOWN)))
        assertNull(PublishedLivePhoto.of(media(motion).copy(id = "user-media-" + "a".repeat(32))))
        assertNull(PublishedLivePhoto.of(media(null)))
    }

    private fun media(source: String?): WorkMedia =
        WorkMedia(id, "https://media.example.invalid/path/still.webp", 960, 1200, WorkMediaKind.LIVE, source)
}
