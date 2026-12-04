package com.artvenn.app.data

import com.artvenn.network.PublicApiClient
import com.artvenn.network.PublicApiFailure

/**
 * Public API reads for the repositories. With no Backend origin configured (an empty origin in
 * local configuration) every read fails as the Backend's 503 would, which each surface presents
 * as its unavailable state (`classifyReadFailure` -> UNAVAILABLE); nothing crashes.
 */
class PublicApiAccess(private val client: () -> PublicApiClient?) {
    val configured: Boolean get() = client() != null

    suspend fun <T> read(block: suspend (PublicApiClient) -> T): T {
        val api = client() ?: throw PublicApiFailure(NOT_CONFIGURED_STATUS, null)
        return block(api)
    }

    private companion object {
        const val NOT_CONFIGURED_STATUS = 503
    }
}
