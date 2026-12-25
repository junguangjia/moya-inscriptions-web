package com.artvenn.app.qa

import android.content.Context
import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import coil3.ImageLoader
import coil3.Uri
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.size.Dimension
import coil3.size.Scale
import com.artvenn.app.media.ImagePipeline
import io.ktor.client.HttpClient
import okio.Buffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The QA media: the Web's demo SVG files, copied unchanged into the debug assets (`qa/media/`), served
 * to the product image pipeline under the loopback QA origin of the fixtures. They never touch a
 * network: [QaMediaFetcher] answers every QA URL from the assets (a file that is absent, the
 * scenario's intentionally missing medium, fails to load like the Web's 404) and the pipeline's
 * network client refuses any other request.
 */
object QaMedia {
    /** The fixtures' media origin (scripts/android-qa-fixtures.mjs MEDIA_ORIGIN). */
    const val HOST = "qa.localhost"
    const val ASSET_DIRECTORY = "qa/media"
    const val SVG_MIME = "image/svg+xml"

    /** The QA reader identity: its image caches never mix with the guest reader's. */
    const val READER_IDENTITY = "qa"

    /** The asset of a QA URL (its last path segment under `qa/media/`), or null for any other URL. */
    fun assetOf(uri: Uri): String? {
        if (uri.scheme != "https" || uri.authority != HOST) return null
        val name = uri.path?.substringAfterLast('/')?.takeIf { it.isNotEmpty() && it != "." && it != ".." } ?: return null
        return "$ASSET_DIRECTORY/$name"
    }

    /** The product [ImagePipeline] for the QA harness: the asset fetcher and SVG decoder, no network. */
    fun pipeline(context: Context): ImagePipeline {
        QaCreations.record()
        return ImagePipeline(
            context = context,
            readerIdentity = READER_IDENTITY,
            backendOrigin = null,
            allowCleartext = false,
            httpClient = { refuseNetwork() },
            fetchers = listOf(QaMediaFetcher.Factory(context.applicationContext)),
            decoders = listOf(QaSvgDecoder.Factory()),
        )
    }

    @Volatile
    private var shared: Lazy<ImagePipeline>? = null

    /**
     * The one QA pipeline of the process (one image loader per cache directory), as the lazy handle
     * the composition takes: nothing is built until a QA image loads.
     */
    fun shared(context: Context): Lazy<ImagePipeline> = shared ?: synchronized(this) {
        shared ?: lazy { pipeline(context.applicationContext) }.also { shared = it }
    }

    private fun refuseNetwork(): HttpClient = throw IllegalStateException("The QA harness has no network")
}

/** Serves a QA URL from the debug assets (on Coil's fetch dispatcher). */
class QaMediaFetcher(private val context: Context, private val asset: String, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val bytes = context.assets.open(asset).use { it.readBytes() }
        return SourceFetchResult(
            source = ImageSource(Buffer().write(bytes), options.fileSystem),
            mimeType = if (asset.endsWith(".svg")) QaMedia.SVG_MIME else null,
            dataSource = DataSource.DISK,
        )
    }

    class Factory(private val context: Context) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
            QaMedia.assetOf(data)?.let { QaMediaFetcher(context, it, options) }
    }
}

/**
 * Rasterizes a QA SVG ([QaSvg]) at the requested size, at most [MAX_SIDE] px on its longer side,
 * on Coil's decode dispatcher.
 */
class QaSvgDecoder(private val source: ImageSource, private val options: Options) : Decoder {
    override suspend fun decode(): DecodeResult {
        val svg = QaSvg.parse(source.source().readUtf8())
        val scale = scaleFor(svg.width, svg.height, options)
        val width = max(1, (svg.width * scale).roundToInt())
        val height = max(1, (svg.height * scale).roundToInt())
        val bitmap = createBitmap(width, height)
        val canvas = Canvas(bitmap)
        canvas.scale(width / svg.width, height / svg.height)
        QaSvg.draw(svg, canvas)
        return DecodeResult(image = bitmap.asImage(), isSampled = scale < 1f)
    }

    class Factory : Decoder.Factory {
        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? =
            if (result.mimeType == QaMedia.SVG_MIME) QaSvgDecoder(result.source, options) else null
    }

    companion object {
        const val MAX_SIDE = 2048

        /** The raster scale of a viewBox [width] x [height] for Coil's requested size and scale. */
        fun scaleFor(width: Float, height: Float, options: Options): Float {
            val targetWidth = (options.size.width as? Dimension.Pixels)?.px?.toFloat()
            val targetHeight = (options.size.height as? Dimension.Pixels)?.px?.toFloat()
            val wanted = when {
                targetWidth != null && targetHeight != null -> {
                    val x = targetWidth / width
                    val y = targetHeight / height
                    if (options.scale == Scale.FILL) max(x, y) else min(x, y)
                }
                targetWidth != null -> targetWidth / width
                targetHeight != null -> targetHeight / height
                else -> 1f
            }
            return min(wanted, MAX_SIDE / max(width, height))
        }
    }
}
