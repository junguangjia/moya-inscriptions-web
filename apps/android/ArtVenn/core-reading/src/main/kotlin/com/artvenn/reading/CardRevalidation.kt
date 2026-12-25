package com.artvenn.reading

import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.cancellation.CancellationException

/**
 * `GET v1/community/content/{type}/{id}/card`. Failures are thrown, as a
 * [ReadingRequestException] when the Backend answered.
 */
public fun interface ContentCardReader {
    public suspend fun card(target: ContentTarget): ContentCard
}

/** The fresh copies of a revalidation, keyed by [identityKey]; a shown card without one was withdrawn. */
public class RevalidatedCards internal constructor(
    public val originalKeys: Set<String>,
    public val fresh: Map<String, ContentCard>,
)

/**
 * Re-reading the cards on screen when 发现 or 碑刻 becomes active again (M17),
 * from the revalidation effect of `discovery-feed.tsx`.
 */
public object CardRevalidation {
    public const val BATCH_SIZE: Int = 12

    /**
     * Read every card of [original] in sequential batches of [BATCH_SIZE], each
     * batch in parallel. A 404 marks a card withdrawn. Any other failure, or
     * [stillCurrent] turning false before a batch, abandons the run and returns
     * null, so an uncertain network state never withdraws content.
     */
    public suspend fun read(
        original: List<ContentCard>,
        reader: ContentCardReader,
        stillCurrent: () -> Boolean = { true },
    ): RevalidatedCards? {
        val fresh = LinkedHashMap<String, ContentCard>()
        try {
            for (batch in original.chunked(BATCH_SIZE)) {
                if (!stillCurrent()) return null
                val cards = coroutineScope {
                    batch.map { item ->
                        async {
                            try {
                                reader.card(item.target)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                if (error.readingFailure() == ReadingFailure.NOT_FOUND) null else throw error
                            }
                        }
                    }.awaitAll()
                }
                for (card in cards) if (card != null) fresh[card.target.identityKey] = card
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        return RevalidatedCards(original.mapTo(HashSet()) { it.target.identityKey }, fresh)
    }

    /**
     * Revalidate the viewport before starting the rest of a long scrollback. Commit its
     * answer independently so later failures cannot delay or undo a confirmed withdrawal.
     * Each group retains the existing all-or-nothing rule on uncertain network errors.
     */
    internal suspend fun readVisibleFirst(
        original: List<ContentCard>,
        visibleKeys: Set<String>,
        reader: ContentCardReader,
        stillCurrent: () -> Boolean,
        accept: (RevalidatedCards) -> Unit,
    ) {
        val groups = if (visibleKeys.isEmpty() || original.size <= BATCH_SIZE) {
            listOf(original)
        } else {
            val (visible, rest) = original.partition { it.target.identityKey in visibleKeys }
            listOf(visible, rest)
        }
        for (group in groups) {
            if (group.isEmpty()) continue
            currentCoroutineContext().ensureActive()
            val result = read(group, reader, stillCurrent) ?: return
            currentCoroutineContext().ensureActive()
            if (!stillCurrent()) return
            accept(result)
        }
    }

    /**
     * Apply [result] to the current list: an item that was revalidated is replaced
     * by its fresh card or removed; items added since the run started are kept.
     */
    public fun <T> apply(
        current: List<T>,
        result: RevalidatedCards,
        key: (T) -> String,
        replace: (T, ContentCard) -> T,
    ): List<T> = current.mapNotNull { item ->
        val k = key(item)
        if (k !in result.originalKeys) item else result.fresh[k]?.let { replace(item, it) }
    }
}
