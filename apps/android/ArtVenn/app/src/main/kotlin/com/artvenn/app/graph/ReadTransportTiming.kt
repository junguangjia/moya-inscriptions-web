package com.artvenn.app.graph

import com.artvenn.model.PublicApiOperation
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Protocol
import okhttp3.Response

/**
 * One opted-in read measurement. It carries no URL, account or cache key, addresses, message
 * bodies, headers or exception details. Connect time includes TLS. Header completion is
 * measured from call start and is not the exact first TCP payload byte. Body bytes and the
 * body-read period are reported by OkHttp; a Coil memory hit produces no network sample.
 */
data class ReadTransportTiming(
    val kind: RequestKind,
    val operation: PublicApiOperation?,
    val rendition: RenditionTag?,
    val protocol: Protocol?,
    val status: Int?,
    val dnsMillis: Long?,
    val connectMillis: Long?,
    val tlsMillis: Long?,
    val reusedConnection: Boolean?,
    val responseHeadersMillis: Long?,
    val bodyReadMillis: Long?,
    val bodyBytes: Long?,
    val elapsedMillis: Long,
    val outcome: ReadTransportOutcome,
)

enum class ReadTransportOutcome { COMPLETED, FAILED, CANCELLED }

/** Receives measurements only when explicitly supplied in [NetworkConfig]. */
fun interface ReadTransportObserver {
    fun onTiming(timing: ReadTransportTiming)
}

internal fun readTransportEvents(
    registry: RequestObservation,
    observer: ReadTransportObserver,
    clock: () -> Long = System::nanoTime,
): EventListener.Factory = EventListener.Factory { call ->
    val request = call.request()
    val record = registry.classify(request.method, request.url)
    when {
        record.kind == RequestKind.OTHER -> EventListener.NONE
        request.method == "GET" || request.method == "HEAD" ||
            record.operation == PublicApiOperation.SERVE_DISCOVER_QUEUE -> ReadTransportEvent(record, observer, clock)
        else -> EventListener.NONE
    }
}

private class ReadTransportEvent(
    record: RequestRecord,
    private val observer: ReadTransportObserver,
    private val clock: () -> Long,
) : EventListener() {
    private val kind = record.kind
    private val operation = record.operation
    private val rendition = record.rendition
    private val dns = Phase()
    private val tls = Phase()
    private var started = 0L
    private var connectStarted: Long? = null
    private var connectMillis: Long? = null
    private var headersAt: Long? = null
    private var bodyStarted: Long? = null
    private var bodyFinished: Long? = null
    private var bytes: Long? = null
    private var protocol: Protocol? = null
    private var status: Int? = null
    private var reusedConnection: Boolean? = null

    override fun callStart(call: Call) { started = clock() }
    override fun dnsStart(call: Call, domainName: String) { dns.start(clock()) }
    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) { dns.end(clock()) }

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        if (connectStarted == null) connectStarted = clock()
    }

    override fun secureConnectStart(call: Call) { tls.start(clock()) }
    override fun secureConnectEnd(call: Call, handshake: Handshake?) { tls.end(clock()) }

    override fun connectionAcquired(call: Call, connection: Connection) {
        val start = connectStarted
        reusedConnection = start == null
        connectMillis = start?.let { between(it, clock()) }
    }

    override fun responseHeadersEnd(call: Call, response: Response) {
        headersAt = clock()
        protocol = response.protocol
        status = response.code
    }

    override fun responseBodyStart(call: Call) { bodyStarted = clock() }

    override fun responseBodyEnd(call: Call, byteCount: Long) {
        bodyFinished = clock()
        bytes = byteCount
    }

    override fun callEnd(call: Call) = finish(ReadTransportOutcome.COMPLETED)

    override fun callFailed(call: Call, ioe: IOException) {
        finish(if (call.isCanceled()) ReadTransportOutcome.CANCELLED else ReadTransportOutcome.FAILED)
    }

    private fun finish(outcome: ReadTransportOutcome) {
        val end = clock()
        val firstHeader = headersAt
        val bodyStart = bodyStarted
        val bodyEnd = bodyFinished
        observer.onTiming(
            ReadTransportTiming(
                kind, operation, rendition, protocol, status, dns.millis, connectMillis, tls.millis,
                reusedConnection, firstHeader?.let { between(started, it) },
                if (bodyStart != null && bodyEnd != null) between(bodyStart, bodyEnd) else null,
                bytes, between(started, end), outcome,
            ),
        )
    }

    private class Phase {
        private var started: Long? = null
        private var total: Long? = null
        val millis: Long? get() = total?.let(TimeUnit.NANOSECONDS::toMillis)

        fun start(now: Long) { started = now }

        fun end(now: Long) {
            val start = started ?: return
            total = (total ?: 0L) + (now - start)
            started = null
        }
    }

    private fun between(from: Long, to: Long): Long = TimeUnit.NANOSECONDS.toMillis(to - from)
}
