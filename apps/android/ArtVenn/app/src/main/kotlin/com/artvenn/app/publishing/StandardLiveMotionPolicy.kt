package com.artvenn.app.publishing

import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Android's port of the Web standard-live-v1 motion policy. The codec reports measured facts. */
internal object StandardLiveMotionPolicy {
    private const val MAX_DURATION_MS = 30_000L
    private const val DURATION_TOLERANCE_MS = 100L
    private const val MAX_LONG_EDGE = 1920
    private const val MAX_FRAME_RATE = 60
    private const val FIDELITY_THRESHOLD = 12.0
    const val TARGET_AUDIO_BITRATE = 128_000
    private const val MIN_ENCODED_AUDIO_BITRATE = 110_000

    enum class AudioMode { NONE, COPY_AAC, ENCODE_AAC_LC }

    enum class Refusal {
        STREAM_LAYOUT, INVALID_VIDEO, DURATION, VIDEO_DECODER, VIDEO_ENCODER,
        AUDIO_DECODER, AUDIO_ENCODER, COLOR, OUTPUT,
    }

    data class Dimensions(val width: Int, val height: Int)

    data class Color(
        val primaries: String? = null,
        val transfer: String? = null,
        val matrix: String? = null,
        val hdr: Boolean = false,
    ) {
        val untagged: Boolean get() = primaries == null || transfer == null || matrix == null
        val isSupported: Boolean
            get() = !hdr && (primaries == null || primaries == "bt709") &&
                (matrix == null || matrix == "bt709") &&
                (transfer == null || transfer == "bt709" || transfer == "iec61966-2-1")
    }

    data class Audio(
        val copyableAac: Boolean,
        val decodable: Boolean,
        val sampleRate: Int = 0,
        val channels: Int = 0,
    )

    data class Source(
        val videoTracks: Int,
        val audioTracks: Int,
        val durationMs: Long,
        val display: Dimensions,
        val averageFrameRate: Double,
        val color: Color,
        val videoDecodable: Boolean,
        val audio: Audio?,
    )

    data class Plan(
        val dimensions: Dimensions,
        /** Slower tracks keep their cadence. Variable-rate tracks use this ceiling throughout. */
        val frameRateCap: Int,
        val encoderProbeFrameRate: Double,
        val videoBitrate: Int,
        val audio: AudioMode,
        val tagBt709: Boolean,
    )

    data class Output(
        val display: Dimensions,
        val durationMs: Long,
        val videoTracks: Int,
        val audioTracks: Int,
        val measuredAudioBitrate: Int?,
        val meanChannelDifference: Double?,
        val avcHighMp4: Boolean,
        val measuredAverageFrameRate: Double?,
        val color: Color,
        val hasSourcePrivateMetadata: Boolean,
        val audioMatchesPlan: Boolean = true,
    )

    fun precheck(source: Source): Refusal? = when {
        source.videoTracks != 1 || source.audioTracks != (if (source.audio == null) 0 else 1) -> Refusal.STREAM_LAYOUT
        source.durationMs !in 1..MAX_DURATION_MS -> Refusal.DURATION
        source.display.width <= 0 || source.display.height <= 0 ||
            !source.averageFrameRate.isFinite() || source.averageFrameRate < 0.0 -> Refusal.INVALID_VIDEO
        !source.videoDecodable -> Refusal.VIDEO_DECODER
        !source.color.isSupported -> Refusal.COLOR
        else -> null
    }

    fun plan(source: Source): Plan {
        require(precheck(source) == null)
        val longEdge = max(source.display.width, source.display.height)
        val scale = minOf(1.0, MAX_LONG_EDGE.toDouble() / longEdge)
        val target = Dimensions(even(source.display.width * scale), even(source.display.height * scale))
        val audio = when {
            source.audio == null -> AudioMode.NONE
            source.audio.copyableAac -> AudioMode.COPY_AAC
            else -> AudioMode.ENCODE_AAC_LC
        }
        return Plan(
            dimensions = target,
            frameRateCap = MAX_FRAME_RATE,
            encoderProbeFrameRate = source.averageFrameRate.takeIf { it > 0.0 }
                ?.coerceAtMost(MAX_FRAME_RATE.toDouble()) ?: 30.0,
            videoBitrate = (6_000_000.0 * target.width * target.height / (1920 * 1080))
                .coerceIn(1_000_000.0, 8_000_000.0).roundToInt(),
            audio = audio,
            tagBt709 = source.color.untagged,
        )
    }

    fun accept(source: Source, plan: Plan, output: Output): Boolean =
        output.avcHighMp4 && output.display == plan.dimensions &&
            output.videoTracks == 1 && output.audioTracks == source.audioTracks &&
            output.durationMs in 1..MAX_DURATION_MS &&
            abs(output.durationMs - source.durationMs) <= DURATION_TOLERANCE_MS &&
            output.color.isSupported && (!plan.tagBt709 || !output.color.untagged) &&
            !output.hasSourcePrivateMetadata && output.audioMatchesPlan &&
            output.measuredAverageFrameRate?.let { it.isFinite() && it > 0 && it <= MAX_FRAME_RATE } == true &&
            (plan.audio != AudioMode.ENCODE_AAC_LC ||
                (output.measuredAudioBitrate ?: 0) >= MIN_ENCODED_AUDIO_BITRATE) &&
            output.meanChannelDifference?.let { it.isFinite() && it in 0.0..FIDELITY_THRESHOLD } == true

    private fun even(value: Double): Int = ((value / 2).roundToInt() * 2).coerceAtLeast(2)
}

/** Codec operations are independent of the picker, photo queue and network. */
internal interface StandardLiveMotionCodec {
    suspend fun describe(source: File): StandardLiveMotionPolicy.Source
    fun supportsAvcHigh(plan: StandardLiveMotionPolicy.Plan): Boolean
    fun supportsAacLc(source: StandardLiveMotionPolicy.Source, bitrate: Int): Boolean
    suspend fun transcode(source: File, stagingOutput: File, plan: StandardLiveMotionPolicy.Plan): Boolean

    /** Reopen both files. Measure bitrate from output packets and RGB difference from real decoded frames. */
    suspend fun measure(
        source: File,
        output: File,
        plan: StandardLiveMotionPolicy.Plan,
    ): StandardLiveMotionPolicy.Output
}

/** Caller supplies a fresh staging file in app-private storage and owns disposal on refusal or failure. */
internal class StandardLiveMotionProcessor(private val codec: StandardLiveMotionCodec) {
    sealed interface Result {
        data class Optimized(val file: File, val facts: StandardLiveMotionPolicy.Output) : Result
        data class Unsupported(val reason: StandardLiveMotionPolicy.Refusal) : Result
        data object ProcessingFailed : Result
    }

    suspend fun preprocess(source: File, stagingOutput: File): Result {
        require(source.canonicalFile != stagingOutput.canonicalFile)
        require(source.isFile && source.length() > 0)
        require(!stagingOutput.exists())
        return try {
            processFile(source, stagingOutput)
        } catch (_: IOException) {
            Result.ProcessingFailed
        } catch (_: IllegalArgumentException) {
            Result.ProcessingFailed
        } catch (failure: IllegalStateException) {
            if (failure is java.util.concurrent.CancellationException) throw failure
            Result.ProcessingFailed
        }
    }

    private suspend fun processFile(source: File, stagingOutput: File): Result {
        val facts = codec.describe(source)
        StandardLiveMotionPolicy.precheck(facts)?.let { return Result.Unsupported(it) }
        val plan = StandardLiveMotionPolicy.plan(facts)
        if (!codec.supportsAvcHigh(plan)) {
            return Result.Unsupported(StandardLiveMotionPolicy.Refusal.VIDEO_ENCODER)
        }
        if (plan.audio == StandardLiveMotionPolicy.AudioMode.ENCODE_AAC_LC) {
            if (facts.audio?.decodable != true) {
                return Result.Unsupported(StandardLiveMotionPolicy.Refusal.AUDIO_DECODER)
            }
            if (!codec.supportsAacLc(facts, StandardLiveMotionPolicy.TARGET_AUDIO_BITRATE)) {
                return Result.Unsupported(StandardLiveMotionPolicy.Refusal.AUDIO_ENCODER)
            }
        }
        if (!codec.transcode(source, stagingOutput, plan) || !stagingOutput.isFile || stagingOutput.length() <= 0) {
            return Result.ProcessingFailed
        }
        val output = codec.measure(source, stagingOutput, plan)
        return if (StandardLiveMotionPolicy.accept(facts, plan, output)) {
            Result.Optimized(stagingOutput, output)
        } else {
            Result.Unsupported(StandardLiveMotionPolicy.Refusal.OUTPUT)
        }
    }
}
