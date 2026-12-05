package com.artvenn.app.editorial

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.app.data.PublicApiAccess
import com.artvenn.app.data.SessionTransport
import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.app.discussion.discussionReader
import com.artvenn.model.SessionCredential
import com.artvenn.model.Timeline
import com.artvenn.network.PublicApiClient
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal val LocalEditorialSources = staticCompositionLocalOf<Lazy<EditorialSources>?> { null }

/** Public reads use the confirmed reader when available. An in-flight result cannot cross an account change. */
internal class EditorialSources(
    private val api: PublicApiAccess,
    private val transport: () -> SessionTransport,
    private val io: CoroutineDispatcher,
    val contentRevision: StateFlow<Long>,
) {
    private data class TimelineCache(val reader: DiscussionReader, val readAt: Long, val value: Timeline)

    val identity: StateFlow<IdentityState> get() = transport().identity
    private val timelineLock = Mutex()
    private var timeline: TimelineCache? = null

    suspend fun timeline(reader: DiscussionReader): Timeline = timelineLock.withLock {
        check(identity.value.discussionReader() == reader)
        val now = SystemClock.elapsedRealtime()
        timeline?.takeIf { it.reader == reader && now - it.readAt < 60_000 }?.value ?: read(reader) { client, credential ->
            client.readTimeline(credential)
        }.also { timeline = TimelineCache(reader, SystemClock.elapsedRealtime(), it) }
    }

    suspend fun <T> read(
        reader: DiscussionReader,
        request: suspend (PublicApiClient, SessionCredential?) -> T,
    ): T = withContext(io) {
        val session = transport()
        session.load()
        check(identity.value.discussionReader() == reader)
        val account = reader.confirmedAccountId
        val result = try {
            if (account == null) {
                api.read { client ->
                    check(identity.value.discussionReader() == reader)
                    request(client, null)
                }
            } else {
                session.authorized { client, credential, actual ->
                    check(actual == account && identity.value.discussionReader() == reader)
                    request(client, credential)
                }
            }
        } catch (failure: PublicApiFailure) {
            if (identity.value.discussionReader() == reader) api.reportFailure(failure)
            throw failure
        }
        check(identity.value.discussionReader() == reader)
        result
    }
}

internal sealed interface EditorialRead<out T> {
    data object Loading : EditorialRead<Nothing>
    data class Ready<T>(val value: T) : EditorialRead<T>
    data class Failed(val unavailable: Boolean) : EditorialRead<Nothing>
}

internal class EditorialRequest<T> {
    var state: EditorialRead<T> by mutableStateOf(EditorialRead.Loading)
    var attempt by mutableIntStateOf(0)
        private set

    fun retry() {
        state = EditorialRead.Loading
        attempt++
    }
}

@Composable
internal fun <T> rememberEditorialRequest(
    sources: EditorialSources,
    reader: DiscussionReader,
    key: Any,
    active: Boolean = true,
    load: suspend () -> T,
): EditorialRequest<T> {
    val result = remember(sources, reader, key) { EditorialRequest<T>() }
    LaunchedEffect(result, active, result.attempt) {
        if (!active || result.state != EditorialRead.Loading) return@LaunchedEffect
        result.state = try {
            EditorialRead.Ready(load())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            EditorialRead.Failed((error as? PublicApiFailure)?.status == 404)
        }
    }
    return result
}
