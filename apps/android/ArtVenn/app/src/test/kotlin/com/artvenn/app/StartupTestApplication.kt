package com.artvenn.app

import coil3.decode.BitmapFactoryDecoder
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.FakeNetwork
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.app.graph.RequestRecord
import com.artvenn.model.CardMedia
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The product application with an observed graph (P5, acceptance criterion 6): every request the
 * shared client starts is recorded (operation or image identity only) and answered in process by a
 * [FakeNetwork] with synthetic data. Nothing else differs from [ArtVennApplication]. A test may set
 * the 发现 queue answer and hold it behind a gate, to look at the first frame before it arrives.
 */
class StartupTestApplication : ArtVennApplication() {
    val records = CopyOnWriteArrayList<RequestRecord>()
    val network = FakeNetwork(json = ::answer)

    /** The `getProductAccess` answer (N16); public mode unless a test changes it. */
    @Volatile
    var access: String = PUBLIC_ACCESS

    /** The answer to the 发现 queue request; an empty first page unless a test sets one. */
    @Volatile
    var queueAnswer: String = EMPTY_QUEUE_PAGE

    /** While set, the queue answer waits (on the network thread) until it opens. */
    @Volatile
    var queueGate: CountDownLatch? = null

    /** How many queue answers have passed the gate. */
    val queueAnswers = AtomicInteger()

    /** The graph this application built, or null while nothing has asked for it. */
    @Volatile
    var built: AppGraph? = null
        private set

    override fun createGraph(): AppGraph = AppGraph(
        this,
        NetworkConfig(backendOrigin = BACKEND, allowCleartext = false, observer = records::add, interceptors = listOf(network)),
        webOrigin = "",
        imageDecoders = listOf(BitmapFactoryDecoder.Factory()),
    ).also { built = it }

    private fun answer(path: String): String? = when (path) {
        "/v1/community/discover/queue" -> {
            queueGate?.await(GATE_MS, TimeUnit.MILLISECONDS)
            queueAnswers.incrementAndGet()
            queueAnswer
        }
        "/v1/community/discover/interests" -> """{"options":[]}"""
        "/v1/community/access" -> access
        "/v1/catalog/$CATALOG_ID" ->
            """{"id":"$CATALOG_ID","kind":"inscription","title":"合成碑刻","aliases":[],
               |"media":[{"id":"$MEDIA_ID","kind":"image","src":"$MEDIA/detail.png","alt":"合成图像","width":10,"height":10}],
               |"sourceCitations":[]}
            """.trimMargin()
        else -> null
    }

    companion object {
        const val BACKEND = "https://backend.example.invalid"
        const val MEDIA = "https://media.example.invalid"
        const val QUEUE = "8f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"
        const val CATALOG_ID = "startup-c1"
        const val MEDIA_ID = "startup-m1"
        const val PUBLIC_ACCESS = """{"mode":"public","access":"granted"}"""
        const val CLOSED_BETA_ACCESS = """{"mode":"closed_beta","access":"sign_in_required"}"""

        private const val GATE_MS = 10_000L

        // An empty first page: the first screen shows no card, so it needs no image.
        const val EMPTY_QUEUE_PAGE =
            """{"items":[],"ordinals":[],"hasMore":false,"queue":"$QUEUE","rankingVersion":"d1:open","token":"synthetic_next"}"""

        /** The device's queue record for [QUEUE] with nothing passed (the Web's stored shape). */
        const val STORED_QUEUE_RECORD =
            """{"queue":"$QUEUE","token":"synthetic_stored","owner":null,"after":0,"passed":[]}"""

        /** A synthetic Catalog card with one portrait image (600 x 800, no renditions). */
        fun card(n: Long): ContentCard = ContentCard(
            target = ContentTarget(ContentTargetType.CATALOG, "startup-card-$n"),
            title = "合成碑刻$n",
            aliases = emptyList(),
            authorId = null,
            firstPublishedAt = null,
            kind = ContentKind.INSCRIPTION,
            media = CardMedia(id = "startup-media-$n", src = imageSource(n), width = 600, height = 800),
        )

        fun imageSource(n: Long): String = "$MEDIA/startup-card-$n.png"

        /** The continuation page of [QUEUE] serving the [cards] again, with more to come. */
        fun queuePage(cards: LongRange): String {
            val items = cards.joinToString(",") { n ->
                """{"target":{"type":"catalog","id":"startup-card-$n"},"title":"合成碑刻$n","aliases":[],"authorId":null,""" +
                    """"firstPublishedAt":null,"kind":"inscription",""" +
                    """"media":{"id":"startup-media-$n","src":"${imageSource(n)}","width":600,"height":800}}"""
            }
            return """{"items":[$items],"ordinals":[${cards.joinToString(",")}],"hasMore":true,"queue":"$QUEUE","rankingVersion":"d1:open"}"""
        }
    }
}
