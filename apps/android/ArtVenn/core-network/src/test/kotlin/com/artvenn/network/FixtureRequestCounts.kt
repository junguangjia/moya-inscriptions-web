package com.artvenn.network

import com.sun.net.httpserver.HttpExchange
import java.util.concurrent.ConcurrentHashMap

/** Captures counts for synthetic routes without retaining headers, queries, or hosts. */
internal class FixtureRequestCounts {
    private val counts = ConcurrentHashMap<Pair<String, String>, Int>()

    fun observe(exchange: HttpExchange) {
        counts.merge(exchange.requestMethod to exchange.requestURI.path, 1, Int::plus)
    }

    fun snapshot(): Map<Pair<String, String>, Int> = counts.toMap()
}
