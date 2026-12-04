package com.artvenn.app.data

import com.artvenn.network.PublicApiClient
import com.artvenn.network.PublicApiFailure
import com.artvenn.network.isAccessRefusal

/**
 * Public API reads for the repositories. With no Backend origin configured (an empty origin in
 * local configuration) every read fails as the Backend's 503 would, which each surface presents
 * as its unavailable state (`classifyReadFailure` -> UNAVAILABLE); nothing crashes.
 *
 * [onRefused] hears every read refused with 401 or 403 (`isAccessRefusal`, N16) with its status,
 * on the thread that read it; nothing else is reported, and the failure still reaches the surface.
 */
class PublicApiAccess(
    private val onRefused: (status: Int) -> Unit = {},
    private val client: () -> PublicApiClient?,
) {
    val configured: Boolean get() = client() != null

    suspend fun <T> read(block: suspend (PublicApiClient) -> T): T {
        val api = client() ?: throw PublicApiFailure(NOT_CONFIGURED_STATUS, null)
        return block(api)
    }

    /** Reports [error] to [onRefused] when it is an access refusal (401 or 403). */
    fun reportFailure(error: Throwable) {
        if (isAccessRefusal(error)) onRefused((error as PublicApiFailure).status)
    }

    private companion object {
        const val NOT_CONFIGURED_STATUS = 503
    }
}
