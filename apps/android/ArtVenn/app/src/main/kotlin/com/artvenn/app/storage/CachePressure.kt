package com.artvenn.app.storage

import com.artvenn.app.data.ReaderSnapshotStore
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

internal const val RECLAIM_AT = 176 * MIB
internal const val RECLAIM_TO = 152 * MIB

/**
 * One per installation, owned by the graph's IO scope. The fast path charges a conservative
 * growth estimate, including unsettled reservations. Only a fresh measurement can authorize
 * eviction. Never run a filesystem operation or wait for a store while holding this monitor.
 */
internal class CachePressure(
    private val scope: CoroutineScope,
    private val files: () -> StorageFiles,
    private val active: () -> String,
    private val snapshots: (String) -> ReaderSnapshotStore,
    private val reclaimInbox: suspend () -> Boolean,
    private val nanos: () -> Long = System::nanoTime,
) {
    private var started = false
    private var running = false
    private var incomplete = false
    private var retryAt: Long? = null
    private data class Usage(val total: Long, val inbox: Long)
    private var measured = 0L
    private var inboxHeadroom = INBOX_BYTES
    private var growth = 0L
    private var reserved = 0L

    /** Called after the first frame. Construction, startup reads and UI events never scan. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        incomplete = true
        schedule(0)
    }

    @Synchronized
    fun reserve(bytes: Long): Boolean {
        require(bytes in 1..CACHE_BYTES)
        val peak = measured + growth + reserved + bytes
        // SQLite's rollback journal and summary replacements can run independently
        // of display writes. Never lend any of the unused 32 MiB to those writers.
        val allowed = !incomplete && peak + inboxHeadroom <= CACHE_BYTES
        if (allowed) reserved += bytes
        if (incomplete || !allowed || peak >= RECLAIM_AT) schedule(if (allowed) 0 else bytes)
        return allowed
    }

    @Synchronized
    fun finish(bytes: Long, written: Long) {
        reserved -= bytes
        changed(written)
    }

    // Both the bounded SQL writes and encrypted summary replacements have their own
    // installation-wide sublimits. Charge their estimated growth until the next scan.
    @Synchronized
    fun privateWrite() {
        inboxHeadroom = (inboxHeadroom - 2 * MIB).coerceAtLeast(0L)
        changed(2 * MIB)
    }

    /** The private share is never lent to other writers. Observe global refusal as well. */
    @Synchronized
    fun canStorePrivate(): Boolean {
        val allowed = !incomplete && measured + growth + reserved + inboxHeadroom <= CACHE_BYTES
        if (!allowed) schedule(0)
        return allowed
    }

    private fun changed(bytes: Long) {
        growth = (growth + bytes).coerceAtMost(CACHE_BYTES)
        if (incomplete || measured + growth + reserved >= RECLAIM_AT) schedule(0)
    }

    private fun schedule(peak: Long) {
        if (!started || running || retryAt?.let { nanos() - it < 0 } == true) return
        running = true
        val charged = growth
        scope.launch {
            val result = try {
                yield()
                checkUsage(files(), peak)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null // Never infer free space from an incomplete traversal or failed store.
            }
            synchronized(this@CachePressure) {
                incomplete = result == null
                measured = result?.total ?: CACHE_BYTES
                inboxHeadroom = (INBOX_BYTES - (result?.inbox ?: 0L)).coerceAtLeast(0L)
                growth = (growth - charged).coerceAtLeast(0L)
                running = false
                // A pinned image, denied delete or damaged directory must not start a loop.
                // Retry only on a later writer. There is no recurring background job.
                retryAt = if (incomplete || measured >= RECLAIM_AT) nanos() + 15_000_000_000L else null
                if (growth > 0 && measured + growth + reserved >= RECLAIM_AT) schedule(0)
            }
        }
    }

    private fun measure(roots: StorageFiles, meter: Meter = Meter()): Usage? {
        // Include all image directories, SQLite sidecars, summaries, atomic files and
        // the timeline. The timeline and withdrawal markers are never eviction candidates.
        val inbox = meter.bytes(roots.inbox)
        val total = inbox + meter.bytes(roots.images) + roots.reading(meter) + meter.bytes(roots.directory)
        return Usage(total, inbox).takeIf { meter.complete }
    }

    private fun readers(root: File): List<String>? {
        val current = active()
        val ids = mutableListOf<String>()
        if (!children(root, 64) { if (readerName.matches(it.name) && it.isDirectory) ids += it.name }) return null
        return ids.sortedBy { it == current }
    }

    /**
     * Coil bounds bytes, not entries, so small renditions can hold more files than one walk may
     * visit. Release up to half the image budget from each idle cache through Coil's LRU, then walk again.
     * Writes stay refused until a walk completes; a later writer retries.
     */
    private suspend fun shrink(roots: StorageFiles): Usage? {
        for (identity in readers(roots.images) ?: return null) {
            yield()
            ImageDisks.trim(File(roots.images, identity), IMAGE_BYTES / 2)
        }
        yield()
        return measure(roots)
    }

    private suspend fun checkUsage(roots: StorageFiles, denied: Long): Usage? {
        val meter = Meter()
        val before = measure(roots, meter) ?: (if (meter.exhausted) shrink(roots) else null) ?: return null
        val peak = synchronized(this) { reserved } + denied
        val headroom = (INBOX_BYTES - before.inbox).coerceAtLeast(0L)
        if (before.total <= RECLAIM_TO) return before
        if (before.total + peak < RECLAIM_AT && before.total + peak + headroom <= CACHE_BYTES) return before
        val images = readers(roots.images) ?: return null
        val public = readers(roots.readers) ?: return null
        var need = before.total - RECLAIM_TO
        // Closed and idle caches can shrink via Coil's own journal and LRU. In-use
        // entries take priority over meeting the target on this particular pass.
        for (identity in images) {
            if (need <= 0) break
            yield()
            need -= ImageDisks.trim(File(roots.images, identity), need.coerceAtMost(32 * MIB))
        }
        // Files are selected under the matching store's lock, eight at a time.
        if (need > 0) {
            var batches = 0
            for (identity in public) {
                val store = snapshots(identity)
                do {
                    yield()
                    val released = store.reclaim(need, active() == identity)
                    need -= released
                    if (released == 0L) break
                } while (need > 0 && ++batches < 16)
                if (need <= 0 || batches >= 16) break
            }
        }
        // Never convert row counts to bytes. Ask SQLite's owner for one bounded batch
        // only if actual files still exceed the target, then remeasure the entire pool.
        yield()
        val remaining = measure(roots) ?: return null
        if (remaining.total <= RECLAIM_TO || !File(roots.inbox, "reading.db").isFile) return remaining
        reclaimInbox()
        return measure(roots)
    }
}
