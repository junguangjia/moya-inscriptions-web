package com.artvenn.app.publishing

import com.artvenn.app.publishing.StandardLiveMotionPolicy.Audio
import com.artvenn.app.publishing.StandardLiveMotionPolicy.AudioMode
import com.artvenn.app.publishing.StandardLiveMotionPolicy.Color
import com.artvenn.app.publishing.StandardLiveMotionPolicy.Dimensions
import com.artvenn.app.publishing.StandardLiveMotionPolicy.Output
import com.artvenn.app.publishing.StandardLiveMotionPolicy.Plan
import com.artvenn.app.publishing.StandardLiveMotionPolicy.Refusal
import com.artvenn.app.publishing.StandardLiveMotionPolicy.Source
import java.io.File
import java.nio.ByteBuffer
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardLiveMotionPolicyTest {
    private val tagged = Color("bt709", "bt709", "bt709")
    private val source = Source(1, 1, 3_000, Dimensions(3840, 2160), 120.0, Color(), true, Audio(false, true))
    private val output = Output(Dimensions(1920, 1080), 3_100, 1, 1, 110_000, 12.0, true, 60.0, tagged, false)
    private val plan = StandardLiveMotionPolicy.plan(source)

    @Test
    fun scalesDisplayAndSetsWebBitrates() {
        assertEquals(Plan(Dimensions(1920, 1080), 60, 60.0, 6_000_000, AudioMode.ENCODE_AAC_LC, true), plan)
        val small = StandardLiveMotionPolicy.plan(
            source.copy(display = Dimensions(192, 344), averageFrameRate = 24.0, color = tagged, audio = Audio(true, false)),
        )
        assertEquals(Plan(Dimensions(192, 344), 60, 24.0, 1_000_000, AudioMode.COPY_AAC, false), small)
    }

    @Test
    fun rejectsUnsupportedStreams() {
        assertNull(StandardLiveMotionPolicy.precheck(source))
        assertEquals(Refusal.STREAM_LAYOUT, StandardLiveMotionPolicy.precheck(source.copy(videoTracks = 2)))
        assertEquals(Refusal.STREAM_LAYOUT, StandardLiveMotionPolicy.precheck(source.copy(audioTracks = 0)))
        assertEquals(Refusal.DURATION, StandardLiveMotionPolicy.precheck(source.copy(durationMs = 30_001)))
        assertEquals(Refusal.COLOR, StandardLiveMotionPolicy.precheck(source.copy(color = tagged.copy(hdr = true))))
        assertEquals(Refusal.COLOR, StandardLiveMotionPolicy.precheck(source.copy(color = tagged.copy(matrix = "bt2020"))))
        assertEquals(Refusal.VIDEO_DECODER, StandardLiveMotionPolicy.precheck(source.copy(videoDecodable = false)))
    }

    @Test
    fun permitsAndroidBt709MatrixWithUnspecifiedPrimariesAndKeepsOtherGamutChecks() {
        val partial = platformMotionColor(71, 0)
        assertEquals(Color(matrix = "bt709"), partial)
        val input = source.copy(color = partial)
        assertNull(StandardLiveMotionPolicy.precheck(input))
        assertTrue(StandardLiveMotionPolicy.plan(input).tagBt709)
        assertEquals(Refusal.COLOR, StandardLiveMotionPolicy.precheck(source.copy(color = platformMotionColor(2, 0))))
    }

    @Test
    fun refusesFailedOutputMeasurementsOrProfile() {
        assertTrue(StandardLiveMotionPolicy.accept(source, plan, output))
        listOf(
            output.copy(durationMs = 3_101),
            output.copy(audioTracks = 0),
            output.copy(measuredAudioBitrate = 109_999),
            output.copy(meanChannelDifference = 12.01),
            output.copy(meanChannelDifference = null),
            output.copy(meanChannelDifference = Double.NaN),
            output.copy(avcHighMp4 = false),
            output.copy(audioMatchesPlan = false),
            output.copy(measuredAverageFrameRate = null),
            output.copy(measuredAverageFrameRate = 61.0),
            output.copy(color = Color()),
            output.copy(hasSourcePrivateMetadata = true),
        ).forEach { assertFalse(it.toString(), StandardLiveMotionPolicy.accept(source, plan, it)) }
    }

    @Test
    fun doesNotApplyEncodingBitrateFloorToCopiedAac() {
        val aac = source.copy(audio = Audio(true, false))
        assertTrue(StandardLiveMotionPolicy.accept(aac, StandardLiveMotionPolicy.plan(aac), output.copy(measuredAudioBitrate = 64_000)))
        val silent = source.copy(audio = null, audioTracks = 0)
        assertTrue(StandardLiveMotionPolicy.accept(silent, StandardLiveMotionPolicy.plan(silent), output.copy(audioTracks = 0)))
    }

    @Test
    fun validatesSpsProfileIdcAndPreservesBufferPosition() {
        val avcc = ByteBuffer.wrap(byteArrayOf(99, 1, 100, 0, 42, -1, -31, 0, 2, 103, 100)).apply { position(1) }
        assertTrue(isAvcHigh(avcc))
        assertEquals(1, avcc.position())
        assertFalse(isAvcHigh(ByteBuffer.wrap(byteArrayOf(1, 100, 0, 42))))
        assertFalse(isAvcHigh(ByteBuffer.wrap(byteArrayOf(1, 100, 0, 42, -1, -31, 0, 2, 103, 66))))
        assertTrue(isAvcHigh(ByteBuffer.wrap(byteArrayOf(0, 0, 0, 1, 103, 100))))
        assertTrue(isAvcHigh(ByteBuffer.wrap(byteArrayOf(0, 0, 1, 103, 100))))
        assertFalse(isAvcHigh(ByteBuffer.wrap(byteArrayOf(0, 0, 0, 1, 103, 66))))
        assertFalse(isAvcHigh(ByteBuffer.wrap(byteArrayOf(0, 0, 0, 1, 104, 100))))
        assertFalse(isAvcHigh(ByteBuffer.wrap(byteArrayOf(0, 0, 1, 103))))
        assertFalse(isAvcHigh(null))
    }

    @Test
    fun rejectsExportPastServerDurationLimitEvenInsideEncoderTolerance() {
        val longest = source.copy(durationMs = 30_000)
        val plan = StandardLiveMotionPolicy.plan(longest)
        assertTrue(StandardLiveMotionPolicy.accept(longest, plan, output.copy(durationMs = 30_000)))
        assertFalse(StandardLiveMotionPolicy.accept(longest, plan, output.copy(durationMs = 30_001)))
    }

    @Test
    fun convertsToFreshFileOnlyAfterCodecAndOutputChecks() = runBlocking {
        val directory = createTempDirectory().toFile()
        try {
            val input = File(directory, "input").apply { writeText("synthetic motion bytes") }
            val staging = File(directory, "converted")
            val codec = FakeMotionCodec()
            val processor = StandardLiveMotionProcessor(codec)
            codec.videoAvailable = false
            assertEquals(StandardLiveMotionProcessor.Result.Unsupported(Refusal.VIDEO_ENCODER), processor.preprocess(input, staging))
            assertFalse(staging.exists())
            codec.videoAvailable = true
            codec.measurement = output.copy(meanChannelDifference = 44.0)
            assertEquals(StandardLiveMotionProcessor.Result.Unsupported(Refusal.OUTPUT), processor.preprocess(input, staging))
            assertEquals("synthetic motion bytes", input.readText())
            staging.delete()
            codec.measurement = output
            assertEquals(StandardLiveMotionProcessor.Result.Optimized(staging, output), processor.preprocess(input, staging))
        } finally {
            directory.deleteRecursively()
        }
    }

    private inner class FakeMotionCodec : StandardLiveMotionCodec {
        var videoAvailable = true
        var measurement = output
        override suspend fun describe(source: File) = this@StandardLiveMotionPolicyTest.source
        override fun supportsAvcHigh(plan: Plan) = videoAvailable
        override fun supportsAacLc(source: Source, bitrate: Int) = true
        override suspend fun transcode(source: File, stagingOutput: File, plan: Plan): Boolean {
            stagingOutput.writeText("synthetic converted bytes")
            return true
        }
        override suspend fun measure(source: File, output: File, plan: Plan) = measurement
    }
}
