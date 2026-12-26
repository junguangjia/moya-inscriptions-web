package com.artvenn.app.data

import com.artvenn.model.PublicApiDtoCodec
import com.artvenn.model.SessionCredential
import com.artvenn.model.Timeline
import com.artvenn.model.TimelineManifest
import com.artvenn.network.PublicApiClient
import com.artvenn.network.PublicApiFailure
import java.security.MessageDigest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable

internal const val TIMELINE_TTL = 86_400_000L

@Serializable
internal class TimelineHead(
    val owner: String,
    val manifest: TimelineManifest,
    val validator: String?,
    val confirmedAt: Long,
)

internal class TimelineChunk(val bytes: ByteArray, val page: Timeline) {
    companion object {
        fun verified(id: String, bytes: ByteArray): TimelineChunk {
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
            require(hash.take(16).joinToString("") { "%02x".format(it) } == id)
            return TimelineChunk(bytes, PublicApiDtoCodec.decodeTimeline(bytes.decodeToString(throwOnInvalidSequence = true)))
        }
    }
}

/** Only complete generations may be displayed or supply a conditional validator. */
internal class TimelineParts private constructor(
    val head: TimelineHead,
    val chunks: Map<String, TimelineChunk>,
    val timeline: Timeline,
) {
    constructor(head: TimelineHead, chunks: Map<String, TimelineChunk>) : this(
        head, chunks, Timeline(head.manifest.parts.flatMap { chunks.getValue(it.id).page.entries }),
    ) {
        val ids = HashSet<String>()
        require(timeline.entries.all { ids.add(it.id) })
    }

    fun visibleTo(owner: String, now: Long): Boolean =
        head.owner == owner && now - head.confirmedAt in 0 until TIMELINE_TTL

    companion object {
        /** Only an unavailable manifest on a legacy gateway permits the old whole-list GET. */
        suspend fun refresh(
            client: PublicApiClient, credential: SessionCredential?, owner: String, previous: TimelineParts?,
        ): TimelineParts? {
            val cached = previous?.takeIf { it.head.owner == owner }
            val available by lazy { cached?.chunks.orEmpty().toMutableMap() }
            for (attempt in 0..1) {
                val validator = cached?.head?.validator.takeIf { attempt == 0 }
                val (response, tag) = try {
                    client.readTimelineManifest(credential, validator)
                } catch (error: PublicApiFailure) {
                    if (error.status == 404 && attempt == 0 && previous == null) return null
                    throw error
                }
                val manifest = response ?: checkNotNull(cached).head.manifest
                val etag = tag ?: validator.takeIf { response == null }
                if (cached != null && manifest == cached.head.manifest) {
                    val head = TimelineHead(owner, manifest, etag, System.currentTimeMillis())
                    return TimelineParts(head, cached.chunks, cached.timeline)
                }
                try {
                    // Bound concurrency, never the number of chunks. Keep completed batches on retry.
                    manifest.parts.filterNot { it.id in available }.chunked(4).forEach { batch ->
                        val loaded = coroutineScope {
                            batch.map { ref ->
                                async {
                                    val bytes = client.readTimelinePart(ref, credential).encodeToByteArray()
                                    ref.id to TimelineChunk.verified(ref.id, bytes)
                                }
                            }.awaitAll()
                        }
                        available.putAll(loaded)
                    }
                    val head = TimelineHead(owner, manifest, etag, System.currentTimeMillis())
                    return TimelineParts(head, manifest.parts.associate { it.id to available.getValue(it.id) })
                } catch (error: PublicApiFailure) {
                    if (attempt != 0 || error.status != 404) throw error
                }
            }
            error("Unreachable")
        }
    }
}
