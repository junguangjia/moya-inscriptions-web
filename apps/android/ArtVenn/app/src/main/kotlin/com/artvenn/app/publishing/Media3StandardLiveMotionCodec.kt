package com.artvenn.app.publishing

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.Mp4OrientationData
import androidx.media3.effect.Presentation
import androidx.media3.muxer.Muxer
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.DefaultMuxer
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.artvenn.app.publishing.StandardLiveMotionPolicy.Audio
import com.artvenn.app.publishing.StandardLiveMotionPolicy.AudioMode
import com.artvenn.app.publishing.StandardLiveMotionPolicy.Color
import com.artvenn.app.publishing.StandardLiveMotionPolicy.Dimensions
import com.artvenn.app.publishing.StandardLiveMotionPolicy.Output
import com.artvenn.app.publishing.StandardLiveMotionPolicy.Plan
import com.artvenn.app.publishing.StandardLiveMotionPolicy.Source
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Device-local MP4 export using the pinned Media3 1.11.1 codec pipeline. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class Media3StandardLiveMotionCodec(context: Context) : StandardLiveMotionCodec {
    private val appContext = context.applicationContext
    private val codecs by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS) }

    override suspend fun describe(source: File): Source = withContext(Dispatchers.IO) {
        MediaExtractor().reading(source) {
            val (videoTracks, audioTracks) = avTracks()
            val video = videoTracks.singleOrNull()?.let(::getTrackFormat)
            val audio = audioTracks.singleOrNull()?.let(::getTrackFormat)
            Source(
                videoTracks = videoTracks.size,
                audioTracks = audioTracks.size,
                durationMs = durationMs(videoTracks + audioTracks),
                display = video?.displayDimensions() ?: Dimensions(0, 0),
                averageFrameRate = videoTracks.singleOrNull()?.let { track -> frameStatistics(track, 120).frameRate } ?: 0.0,
                color = video?.color() ?: Color(),
                videoDecodable = video?.let { format -> codecAvailable { codecs.findDecoderForFormat(format) } } == true,
                audio = audio?.let { format ->
                    Audio(
                        copyableAac = format.getString(MediaFormat.KEY_MIME) == MimeTypes.AUDIO_AAC,
                        decodable = codecAvailable { codecs.findDecoderForFormat(format) },
                        sampleRate = format.int(MediaFormat.KEY_SAMPLE_RATE),
                        channels = format.int(MediaFormat.KEY_CHANNEL_COUNT),
                    )
                },
            )
        }
    }

    override fun supportsAvcHigh(plan: Plan): Boolean {
        val (width, height) = plan.dimensions
        return codecs.codecInfos.any { codec ->
            if (!codec.isEncoder || !codec.supportedTypes.contains(MimeTypes.VIDEO_H264)) return@any false
            val capabilities = codec.getCapabilitiesForType(MimeTypes.VIDEO_H264)
            val video = capabilities.videoCapabilities ?: return@any false
            capabilities.profileLevels.any { it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh } &&
                (video.areSizeAndRateSupported(width, height, plan.encoderProbeFrameRate) ||
                    video.areSizeAndRateSupported(height, width, plan.encoderProbeFrameRate))
        }
    }

    override fun supportsAacLc(source: Source, bitrate: Int): Boolean {
        val audio = source.audio ?: return false
        if (audio.sampleRate <= 0 || audio.channels <= 0) return false
        val settings = MediaFormat.createAudioFormat(MimeTypes.AUDIO_AAC, audio.sampleRate, audio.channels)
        settings.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        settings.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        return codecAvailable { codecs.findEncoderForFormat(settings) }
    }

    override suspend fun transcode(source: File, stagingOutput: File, plan: Plan): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val encoder = DefaultEncoderFactory.Builder(appContext)
                .setEnableFallback(false)
                .setEnableFormatFallback(false)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(plan.videoBitrate).build())
            if (plan.audio == AudioMode.ENCODE_AAC_LC) {
                encoder.setRequestedAudioEncoderSettings(
                    AudioEncoderSettings.Builder()
                        .setProfile(MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                        .setBitrate(StandardLiveMotionPolicy.TARGET_AUDIO_BITRATE)
                        .build(),
                )
            }
            val builder = Transformer.Builder(appContext)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setEncoderFactory(encoder.build())
                .setMuxerFactory(onlyOrientationMetadata(DefaultMuxer.Factory()))
                .setUsePlatformDiagnostics(false)
            if (plan.audio != AudioMode.NONE) builder.setAudioMimeType(MimeTypes.AUDIO_AAC)
            val transformer = builder.build()
            val presentation = Presentation.createForWidthAndHeight(
                plan.dimensions.width, plan.dimensions.height, Presentation.LAYOUT_SCALE_TO_FIT,
            )
            val input = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source)))
                .setEffects(Effects(emptyList(), listOf(presentation)))
                .setFrameRate(plan.frameRateCap)
                .build()
            try {
                suspendCancellableCoroutine { continuation ->
                    transformer.addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (!continuation.isActive) return
                            // PCM can bypass the decoder yet still use the AAC encoder. The
                            // encoder names distinguish that case from true AAC packet copying.
                            val audioAccepted = when (plan.audio) {
                                AudioMode.NONE -> exportResult.audioMimeType == null && exportResult.audioEncoderName == null
                                AudioMode.COPY_AAC -> exportResult.audioMimeType == MimeTypes.AUDIO_AAC &&
                                    exportResult.audioEncoderName == null
                                AudioMode.ENCODE_AAC_LC -> exportResult.audioMimeType == MimeTypes.AUDIO_AAC &&
                                    !exportResult.audioEncoderName.isNullOrBlank()
                            }
                            continuation.resume(
                                audioAccepted && exportResult.videoMimeType == MimeTypes.VIDEO_H264 &&
                                    !exportResult.videoEncoderName.isNullOrBlank(),
                            )
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (continuation.isActive) continuation.resume(false)
                        }
                    })
                    transformer.start(input, stagingOutput.absolutePath)
                }
            } finally {
                transformer.cancel()
            }
        }

    override suspend fun measure(source: File, output: File, plan: Plan): Output = withContext(Dispatchers.IO) {
        val measured = MediaExtractor().reading(output) {
            val (videoTracks, audioTracks) = avTracks()
            val videoIndex = videoTracks.singleOrNull()
            val audioIndex = audioTracks.singleOrNull()
            val video = videoIndex?.let(::getTrackFormat)
            val audio = audioIndex?.let(::getTrackFormat)
            Output(
                display = video?.displayDimensions() ?: Dimensions(0, 0),
                durationMs = durationMs(videoTracks + audioTracks),
                videoTracks = videoTracks.size,
                audioTracks = audioTracks.size,
                measuredAudioBitrate = audioIndex?.let { track ->
                    val durationUs = getTrackFormat(track).long(MediaFormat.KEY_DURATION)
                    frameStatistics(track, Int.MAX_VALUE).bitsPerSecond(durationUs)
                },
                meanChannelDifference = null,
                avcHighMp4 = output.hasMp4Signature() && video?.getString(MediaFormat.KEY_MIME) == MimeTypes.VIDEO_H264 &&
                    isAvcHigh(video.getByteBuffer("csd-0")),
                measuredAverageFrameRate = videoIndex?.let { frameStatistics(it, Int.MAX_VALUE).frameRate },
                color = video?.color() ?: Color(),
                hasSourcePrivateMetadata = false,
                audioMatchesPlan = when (plan.audio) {
                    AudioMode.NONE -> audioTracks.isEmpty()
                    AudioMode.COPY_AAC -> audio?.getString(MediaFormat.KEY_MIME) == MimeTypes.AUDIO_AAC
                    AudioMode.ENCODE_AAC_LC -> audio?.getString(MediaFormat.KEY_MIME) == MimeTypes.AUDIO_AAC &&
                        isAacLc(audio.getByteBuffer("csd-0"))
                },
            )
        }
        val sample = Dimensions(64, (64.0 * plan.dimensions.height / plan.dimensions.width).roundToInt().coerceIn(2, 1920))
        measured.copy(
            meanChannelDifference = compareFirstFrames(source, output, sample),
            hasSourcePrivateMetadata = hasLocation(output),
        )
    }

    private fun onlyOrientationMetadata(factory: Muxer.Factory): Muxer.Factory = object : Muxer.Factory by factory {
        override fun create(path: String): Muxer {
            val muxer = factory.create(path)
            return object : Muxer by muxer {
                override fun addMetadataEntry(metadataEntry: Metadata.Entry) {
                    if (metadataEntry is Mp4OrientationData) muxer.addMetadataEntry(metadataEntry)
                }
            }
        }
    }
}

private fun codecAvailable(find: () -> String?): Boolean =
    try { find() != null } catch (_: IllegalArgumentException) { false }

private inline fun <T> MediaExtractor.reading(file: File, run: MediaExtractor.() -> T): T {
    try {
        setDataSource(file.absolutePath)
        return run()
    } finally {
        release()
    }
}

private fun MediaExtractor.avTracks(): Pair<List<Int>, List<Int>> {
    val indices = (0 until trackCount).groupBy { getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.substringBefore('/') }
    return indices["video"].orEmpty() to indices["audio"].orEmpty()
}

private fun MediaExtractor.durationMs(indices: List<Int>): Long =
    ((indices.maxOfOrNull { getTrackFormat(it).long(MediaFormat.KEY_DURATION) } ?: 0) / 1000.0).roundToLong()

private data class PacketStats(val frameRate: Double, val bytes: Long, val firstTimeUs: Long?) {
    fun bitsPerSecond(durationUs: Long): Int? =
        if (durationUs > 0) (bytes * 8_000_000.0 / durationUs).roundToInt() else null
}

private fun MediaExtractor.frameStatistics(index: Int, limit: Int): PacketStats {
    selectTrack(index)
    try {
        seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        var minimum = Long.MAX_VALUE
        var maximum = Long.MIN_VALUE
        var count = 0
        var bytes = 0L
        while (count < limit && sampleTrackIndex == index && sampleSize >= 0) {
            bytes += sampleSize
            minimum = minOf(minimum, sampleTime)
            maximum = maxOf(maximum, sampleTime)
            count++
            if (!advance()) break
        }
        val nominal = getTrackFormat(index).nominalFrameRate()
        val rate = if (count > 1 && maximum > minimum) (count - 1) * 1_000_000.0 / (maximum - minimum) else nominal
        return PacketStats((rate * 100).roundToInt() / 100.0, bytes, minimum.takeIf { count > 0 })
    } finally {
        unselectTrack(index)
    }
}

private fun MediaFormat.int(key: String) = if (containsKey(key)) getInteger(key) else 0
private fun MediaFormat.long(key: String) = if (containsKey(key)) getLong(key) else 0L

private fun MediaFormat.nominalFrameRate(): Double =
    try {
        int(MediaFormat.KEY_FRAME_RATE).toDouble()
    } catch (_: ClassCastException) {
        getFloat(MediaFormat.KEY_FRAME_RATE).toDouble()
    }

private fun MediaFormat.displayDimensions(): Dimensions {
    val width = int(MediaFormat.KEY_WIDTH)
    val height = int(MediaFormat.KEY_HEIGHT)
    return if (int(MediaFormat.KEY_ROTATION) % 180 != 0) Dimensions(height, width) else Dimensions(width, height)
}

private fun MediaFormat.color(): Color =
    platformMotionColor(int(MediaFormat.KEY_COLOR_STANDARD), int(MediaFormat.KEY_COLOR_TRANSFER))

// AOSP's extended color standard for unspecified primaries and a BT.709 matrix.
// A mixed tag is legal under the Web profile and still needs explicit BT.709 output tags.
private const val BT709_MATRIX_UNSPECIFIED_PRIMARIES = 71

internal fun platformMotionColor(standard: Int, transfer: Int): Color {
    val primaries = when (standard) {
        0, BT709_MATRIX_UNSPECIFIED_PRIMARIES -> null
        MediaFormat.COLOR_STANDARD_BT709 -> "bt709"
        else -> "unsupported"
    }
    val matrix = if (standard == BT709_MATRIX_UNSPECIFIED_PRIMARIES) "bt709" else primaries
    return Color(
        primaries,
        when (transfer) { 0 -> null; MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> "bt709"; else -> "unsupported" },
        matrix,
        transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084,
    )
}

private fun File.hasMp4Signature(): Boolean = inputStream().use { stream ->
    val prefix = ByteArray(8)
    stream.read(prefix) == 8 && prefix.decodeToString(4, 8) == "ftyp"
}

internal fun isAvcHigh(data: ByteBuffer?): Boolean {
    val bytes = data?.duplicate() ?: return false
    val start = bytes.position()
    fun byte(offset: Int) = bytes.get(start + offset).toInt() and 0xff
    if (bytes.remaining() < 4) return false
    if (byte(0) == 1) {
        // AVCDecoderConfigurationRecord has a length-prefixed sequence parameter set.
        if (bytes.remaining() < 10 || byte(1) != 100 || (byte(5) and 0x1f) == 0) return false
        val spsSize = (byte(6) shl 8) or byte(7)
        return spsSize in 2..(bytes.remaining() - 8) && (byte(8) and 0x1f) == 7 && byte(9) == 100
    }
    val prefix = when {
        byte(0) == 0 && byte(1) == 0 && byte(2) == 1 -> 3
        bytes.remaining() >= 6 && byte(0) == 0 && byte(1) == 0 && byte(2) == 0 && byte(3) == 1 -> 4
        else -> return false
    }
    return bytes.remaining() > prefix + 1 && (byte(prefix) and 0x1f) == 7 && byte(prefix + 1) == 100
}

private fun isAacLc(data: ByteBuffer?): Boolean = data?.duplicate()?.takeIf(ByteBuffer::hasRemaining)
    ?.get()?.toInt()?.and(0xff)?.shr(3) == 2

private fun firstFrame(file: File, size: Dimensions): IntArray? {
    val timeUs = MediaExtractor().reading(file) {
        avTracks().first.singleOrNull()?.let { frameStatistics(it, 120).firstTimeUs }
    } ?: return null
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.absolutePath)
        val decoded = retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, size.width, size.height) ?: return null
        if (decoded.config != Bitmap.Config.HARDWARE) return decoded.pixelsAt(size)
        return try {
            decoded.copy(Bitmap.Config.ARGB_8888, false)?.pixelsAt(size)
        } finally {
            decoded.recycle()
        }
    } finally {
        retriever.release()
    }
}

private fun Bitmap.pixelsAt(size: Dimensions): IntArray {
    val bitmap = if (width == size.width && height == size.height) this else
        Bitmap.createScaledBitmap(this, size.width, size.height, true)
    try {
        return IntArray(size.width * size.height).also { bitmap.getPixels(it, 0, size.width, 0, 0, size.width, size.height) }
    } finally {
        if (bitmap !== this) bitmap.recycle()
        recycle()
    }
}

private fun compareFirstFrames(source: File, output: File, size: Dimensions): Double? {
    val left = firstFrame(source, size) ?: return null
    val right = firstFrame(output, size) ?: return null
    var difference = 0L
    for (index in left.indices) {
        val lhs = left[index]
        val rhs = right[index]
        difference += abs((lhs and 0xff) - (rhs and 0xff))
        difference += abs(((lhs shr 8) and 0xff) - ((rhs shr 8) and 0xff))
        difference += abs(((lhs shr 16) and 0xff) - ((rhs shr 16) and 0xff))
    }
    return difference / (left.size * 3.0)
}

private fun hasLocation(file: File): Boolean {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.absolutePath)
        return retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION) != null
    } finally {
        retriever.release()
    }
}
