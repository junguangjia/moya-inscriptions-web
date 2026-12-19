package com.artvenn.app.media

import coil3.Extras
import coil3.network.NetworkClient
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import okio.Buffer
import okio.BufferedSink
import okio.FileSystem
import okio.ForwardingSink
import okio.Path
import okio.buffer

/** Attached only to an eligible public Discover still. Never propagate a hint across URLs. */
internal val DiscoverTransferKey = Extras.Key<DiscoverTransfer?>(default = null)
internal class DiscoverTransfer(val url: String, val capacity: (Boolean) -> Unit)

/**
 * Measure body delivery separately from DNS and server latency. A zero-duration sample from
 * an already buffered response cannot open a second speculative slot by itself.
 */
internal class DiscoverBodyRate(
    private val headersAt: Long,
    private val headerDelayMs: Long,
    private val capacity: (Boolean) -> Unit,
) {
    private var windowAt = headersAt
    private var bytes = 0L
    private var admitted = false
    private var done = false

    fun append(count: Long, nowMs: Long) {
        if (done || count <= 0) return
        bytes += count
        if (bytes < 64 * 1024) return
        val elapsed = nowMs - windowAt
        if (!admitted) {
            // A high-latency link benefits from overlapping round trips. Short round trips
            // need more headroom before a second transfer is worth competing for bandwidth.
            val budgetMs = if (headerDelayMs >= 350L) 260L else 100L
            admitted = elapsed in 1L..budgetMs
            // An intermediate sample is inconclusive. Only a clear slowdown should
            // tear down a transfer that another fast sample has already admitted.
            if (admitted || elapsed >= 400L) capacity(admitted)
            if (!admitted) done = true
        } else if (elapsed >= 400L) {
            // Withdraw the extra slot if the current transfer stalls under contention.
            done = true
            capacity(false)
        }
        windowAt = nowMs
        bytes = 0
    }
}

/** Coil still owns disk writes, decode, completion and cancellation. No extra body copy. */
internal class DiscoverNetworkClient(
    private val delegate: NetworkClient,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : NetworkClient {
    override suspend fun <T> executeRequest(
        request: NetworkRequest,
        block: suspend (NetworkResponse) -> T,
    ): T {
        val transfer = request.extras[DiscoverTransferKey]
        if (transfer == null || request.url != transfer.url) return delegate.executeRequest(request, block)
        val start = nowMs()
        return delegate.executeRequest(request) incoming@{ response ->
            val body = response.body
            if (body == null || response.code != 200) return@incoming block(response)
            val headersAt = nowMs()
            val rate = DiscoverBodyRate(headersAt, headersAt - start, transfer.capacity)
            val measured = object : NetworkResponseBody by body {
                override suspend fun writeTo(sink: BufferedSink) {
                    val output = object : ForwardingSink(sink) {
                        override fun write(source: Buffer, byteCount: Long) {
                            super.write(source, byteCount)
                            rate.append(byteCount, nowMs())
                        }
                    }.buffer()
                    body.writeTo(output)
                    output.emit()
                }

                override suspend fun writeTo(fileSystem: FileSystem, path: Path) {
                    fileSystem.sink(path).buffer().use { writeTo(it) }
                }
            }
            block(response.copy(body = measured))
        }
    }
}
