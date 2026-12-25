package com.artvenn.app.graph

import android.content.Context
import com.artvenn.app.BuildConfig
import com.artvenn.network.PublicApiClient
import com.artvenn.network.PublishingDirectPartUploader
import com.artvenn.network.configureForPublicApi
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.engine.okhttp.OkHttpConfig
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.OkHttpClient

/**
 * How the graph reaches the network. Production uses the defaults; tests pass an [observer]
 * (the P4 request-counting hook) and [interceptors] that answer requests without a network.
 */
class NetworkConfig(
    val backendOrigin: String = BuildConfig.BACKEND_ORIGIN,
    val allowCleartext: Boolean = BuildConfig.LOOPBACK_CLEARTEXT,
    val observer: RequestObserver? = null,
    val interceptors: List<Interceptor> = emptyList(),
    val transportObserver: ReadTransportObserver? = null,
) {
    /** The configured Backend origin, or null when none is configured (an empty origin). */
    val origin: String? get() = backendOrigin.trim().trimEnd('/').ifEmpty { null }
}

/**
 * The shared API and fallback image stack: one [OkHttpClient] (one connection pool, no automatic retry,
 * no logging interceptor, no redirect followed at the OkHttp level) behind two Ktor clients that
 * reuse it through the OkHttp engine's `preconfigured` client. Every member is created on first
 * use (P5). Redirects are Ktor's to follow: the Public API client follows none, so Bearer never
 * reaches another host (criterion 4); the image client, which never carries a credential, does.
 */
class NetworkStack(context: Context, private val config: NetworkConfig) {
    private val appContext = context.applicationContext

    /** The request registry, present only for a test or an explicit measurement run. */
    val observation: RequestObservation? =
        if (config.observer != null || config.transportObserver != null) RequestObservation(config.observer) else null

    val okHttp: OkHttpClient by lazy {
        // OkHttp's Android platform learns the application context here, on first use, instead
        // of through its androidx.startup initializer (removed in the manifest, P5).
        okhttp3.OkHttp.initialize(appContext)
        OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_S, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_S, TimeUnit.SECONDS)
            .apply {
                val registry = observation
                if (registry != null) {
                    if (config.observer != null) addInterceptor(registry.interceptor)
                    config.transportObserver?.let { eventListenerFactory(readTransportEvents(registry, it)) }
                }
                if (config.allowCleartext) {
                    // Android allows cleartext only to Development loopback. adb reverse can hide
                    // the Backend's idle socket closure, so keep these connections out of the pool.
                    addNetworkInterceptor { chain ->
                        val request = chain.request()
                        val outgoing = if (request.url.isHttps) {
                            request
                        } else {
                            request.newBuilder().header("Connection", "close").build()
                        }
                        chain.proceed(outgoing)
                    }
                }
                config.interceptors.forEach(::addInterceptor)
            }
            .build()
    }

    /** The Public API client: no redirects, per-request timeouts (`configureForPublicApi`). */
    val publicApiHttp: HttpClient by lazy {
        HttpClient(OkHttp) {
            engine { shareOkHttp() }
            configureForPublicApi()
        }
    }

    /** The image client used by Coil: redirects allowed, success checked by Coil. */
    val imageHttp: HttpClient by lazy {
        HttpClient(OkHttp) {
            engine { shareOkHttp() }
            followRedirects = true
            expectSuccess = false
        }
    }

    /** The same pool and policies, with a timeout appropriate for a long-lived response. */
    internal val notificationStreamOkHttp: OkHttpClient by lazy {
        okHttp.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS).build()
    }

    private val notificationStreamHttp: HttpClient by lazy {
        HttpClient(OkHttp) {
            engine { shareOkHttp(notificationStreamOkHttp) }
            configureForPublicApi()
        }
    }


    private val publishingPartHttp: HttpClient by lazy {
        HttpClient(OkHttp) {
            engine {
                config {
                    retryOnConnectionFailure(false)
                    followRedirects(false)
                    followSslRedirects(false)
                }
            }
            configureForPublicApi()
        }
    }

    internal val publishingDirectParts: PublishingDirectPartUploader by lazy {
        PublishingDirectPartUploader(
            { publishingPartHttp },
            developmentBackendOrigin = config.origin.takeIf { config.allowCleartext },
        )
    }

    /** The Public API on the configured origin, or null when no origin is configured. */
    val publicApi: PublicApiClient? by lazy {
        config.origin?.let { PublicApiClient(
                it,
                publicApiHttp,
                notificationStreamClient = { notificationStreamHttp },
                publishingTransferClient = { notificationStreamHttp },
            ) }
    }

    private fun OkHttpConfig.shareOkHttp(client: OkHttpClient = okHttp) {
        preconfigured = client
        // The engine's default configuration turns automatic retry back on; keep it off, and keep
        // OkHttp from following redirects whatever an engine default would do (criterion 4).
        config {
            retryOnConnectionFailure(false)
            followRedirects(false)
            followSslRedirects(false)
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_S = 10L
        const val READ_TIMEOUT_S = 20L
        const val WRITE_TIMEOUT_S = 20L
        const val CALL_TIMEOUT_S = 60L
    }
}
