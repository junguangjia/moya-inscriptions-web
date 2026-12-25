package com.artvenn.network

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.LineEnding
import io.ktor.utils.io.readLineStrict
import java.io.EOFException

private const val MAX_REFRESH_LINE_BYTES = 128L

/**
 * B2 refresh frames carry no model. An incomplete frame is discarded and only
 * a complete event with one empty-object data field produces a signal.
 */
internal suspend fun ByteReadChannel.readNotificationRefreshes(onRefresh: suspend () -> Unit) {
    var isRefresh = false
    var hasData = false
    var hasExactlyOneEmptyObject = false
    while (true) {
        val line = try {
            readLineStrict(MAX_REFRESH_LINE_BYTES, LineEnding.Lenient)
        } catch (_: EOFException) {
            return
        } ?: return

        when {
            line.isEmpty() -> {
                if (isRefresh && hasExactlyOneEmptyObject) onRefresh()
                isRefresh = false
                hasData = false
                hasExactlyOneEmptyObject = false
            }
            line.startsWith("event:") -> {
                isRefresh = line.removePrefix("event:").removePrefix(" ") == "refresh"
            }
            line.startsWith("data:") -> {
                hasExactlyOneEmptyObject = !hasData && line.removePrefix("data:").removePrefix(" ") == "{}"
                hasData = true
            }
            // Other SSE fields and comments carry no state for this operation.
        }
    }
}
