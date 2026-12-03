package com.artvenn.app

import coil3.decode.BitmapFactoryDecoder
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.FakeNetwork
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.app.graph.RequestRecord
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The product application with an observed graph (P5, acceptance criterion 6): every request the
 * shared client starts is recorded (operation or image identity only) and answered in process by a
 * [FakeNetwork] with synthetic data. Nothing else differs from [ArtVennApplication].
 */
class StartupTestApplication : ArtVennApplication() {
    val records = CopyOnWriteArrayList<RequestRecord>()
    val network = FakeNetwork(json = ::answer)

    /** The `getProductAccess` answer (N16); public mode unless a test changes it. */
    @Volatile
    var access: String = PUBLIC_ACCESS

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
        // An empty first page: the first screen shows no card, so it needs no image.
        "/v1/community/discover/queue" ->
            """{"items":[],"ordinals":[],"hasMore":false,"queue":"$QUEUE","rankingVersion":"d1:open","token":"synthetic_next"}"""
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
    }
}
