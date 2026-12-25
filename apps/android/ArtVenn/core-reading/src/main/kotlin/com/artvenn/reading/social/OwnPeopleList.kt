package com.artvenn.reading.social

import com.artvenn.model.AuthorPerson
import com.artvenn.reading.ProfileListFailure
import com.artvenn.reading.ProfilePage
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.ProfilePageSource
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.RequestIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

// Management of one's own 关注 and 粉丝 lists (r7 B25), ported from the `canManage` branch of
// apps/web/features/authors/people-list.tsx: paging with 加载更多 and 重试, 全选 reading every
// page, the selection, and the sequential 取关 / 拉黑 run with its outcomes. Other people's lists
// stay on the A2a reading list (ProfileListPaging).

/** Which own list: 关注 (rows are unfollowed) or 粉丝 (rows are blocked). */
public enum class PeopleListKind {
    /** Title 关注; action 取关; success 已取关; confirm 取消关注这 N 位用户？; empty 暂无关注. */
    FOLLOWING,

    /** Title 粉丝; action 拉黑; success 已拉黑; confirm 拉黑这 N 位用户？双方的关注关系将移除。; empty 暂无粉丝. */
    FOLLOWERS,
}

/** A failed read of the own list. */
public sealed interface PeopleReadFailure {
    /** 名单已变化，请重新读取后再全选 (全选 found more than 10 000 pages, an early empty page or a count mismatch). */
    public data object ListChanged : PeopleReadFailure

    /** A read failure: its message with 重试. [failure] says whether the rows were cleared. */
    public data class Read(public val failure: ProfileListFailure) : PeopleReadFailure
}

/**
 * One person's result in the outcome list 「{name}：{message}」: 已取关 / 已拉黑 on success, else
 * [cause]'s mapped message (fallback 操作未完成).
 */
public data class PeopleOutcome(
    public val id: String,
    public val name: String,
    public val success: Boolean,
    public val cause: Exception? = null,
)

/** `setFollowing(enabled=false)` for [PeopleListKind.FOLLOWING], `setBlocking(enabled=true)` for [PeopleListKind.FOLLOWERS]; throws on failure. */
public fun interface PeopleCommand {
    public suspend fun apply(kind: PeopleListKind, requestId: String, targetId: String)
}

/**
 * The state of an own list. [page] is the last page read (0 before the first answer).
 * [stopped] is 账户状态已变化，未继续处理剩余用户。请确认账户后重新读取名单。
 */
public data class OwnPeopleListState(
    public val kind: PeopleListKind,
    public val items: List<AuthorPerson> = emptyList(),
    public val page: Long = 0,
    public val total: Long = 0,
    public val loading: Boolean = false,
    public val selectingAll: Boolean = false,
    public val failure: PeopleReadFailure? = null,
    public val selected: Set<String> = emptySet(),
    public val processing: Boolean = false,
    public val outcomes: List<PeopleOutcome> = emptyList(),
    public val stopped: Boolean = false,
) {
    /** `busy || mutating`: the list's `aria-busy` and the status line. */
    public val busy: Boolean get() = loading || processing

    /** 加载更多 is shown (`items < total`). */
    public val hasMore: Boolean get() = page > 0 && items.size < total

    /** 暂无关注 / 暂无粉丝. */
    public val empty: Boolean get() = !loading && page > 0 && total == 0L

    /** 已完成 X 位 (outcomes that succeeded). */
    public val completed: Int get() = outcomes.count { it.success }

    /** 未完成 Y 位. */
    public val failed: Int get() = outcomes.count { !it.success }

    /** The selected rows in list order (the run's input for 取关所选 / 拉黑所选). */
    public val selectedPeople: List<AuthorPerson> get() = items.filter { it.id in selected }

    /**
     * Which controls are enabled. [allowed] is a confirmed own list (`canManage`, not checking,
     * no session error); [closing] is the dialog closing toward a profile.
     */
    public fun controls(allowed: Boolean, closing: Boolean = false): PeopleListControls {
        val idle = !loading && !processing && !closing
        return PeopleListControls(
            selectAll = allowed && idle,
            clearSelection = selected.isNotEmpty() && idle,
            applySelected = allowed && selected.isNotEmpty() && idle,
            rowSelection = allowed && idle,
            rowAction = allowed && idle,
            openPerson = !processing && !closing,
            loadMore = hasMore && idle,
            retry = idle,
            back = !processing,
        )
    }
}

/** Enabled controls of an own list (B25: everything waits while busy; Back is disabled while processing). */
public data class PeopleListControls(
    public val selectAll: Boolean,
    public val clearSelection: Boolean,
    public val applySelected: Boolean,
    public val rowSelection: Boolean,
    public val rowAction: Boolean,
    public val openPerson: Boolean,
    public val loadMore: Boolean,
    public val retry: Boolean,
    public val back: Boolean,
)

/**
 * One own list. Reads go through [source] with [ProfilePageSizes.PEOPLE] per page.
 *
 * - [load] (on open and on each revision) reads pages 1 through the last page read and replaces
 *   the rows; it supersedes any read under way. [loadMore] appends the next page, [retry] repeats
 *   the failed read, and [selectAll] reads every page and selects them all. A 401, 403 or 404
 *   clears the rows and the selection; any other failure keeps them.
 * - [apply] runs one command per person, in order, after the confirmation. A success removes the
 *   row, decrements the total and clears its selection. A failure keeps the row selected. The run
 *   stops when [allowed] turns false, the account epoch changes or the list is [close]d; then the
 *   rest is not processed and [OwnPeopleListState.stopped] is set.
 *
 * [onBlocked] is told each blocked follower (drop that author's cached works); [onChanged] runs
 * once after a run with any success (bump the revision).
 */
public class OwnPeopleList(
    private val scope: CoroutineScope,
    kind: PeopleListKind,
    private val source: ProfilePageSource<AuthorPerson>,
    private val command: PeopleCommand,
    private val allowed: () -> Boolean,
    private val accountEpoch: () -> Long,
    private val onBlocked: (String) -> Unit = {},
    private val onChanged: () -> Unit = {},
    private val requestId: () -> String = RequestIdentity::next,
) {
    private data class Request(val from: Long, val through: Long, val all: Boolean)

    private class ListChangedException : Exception("List changed")

    private val mutableState = MutableStateFlow(OwnPeopleListState(kind))
    public val state: StateFlow<OwnPeopleListState> = mutableState.asStateFlow()

    private var epoch = 0L
    private var reading: Job? = null
    private var failedRequest: Request? = null
    private var writing = false
    private var closed = false

    /** Read pages 1 through the last page read (at least 1), replacing the rows. */
    public fun load(): Job? = read(Request(1, maxOf(1, mutableState.value.page), all = false), supersede = true)

    /** 加载更多 (or the near-end trigger): the next page. */
    public fun loadMore(): Job? {
        val current = mutableState.value
        if (!current.hasMore || current.loading || current.processing) return null
        return read(Request(current.page + 1, current.page + 1, all = false), supersede = false)
    }

    /** 重试: the failed read again. */
    public fun retry(): Job? {
        val request = failedRequest ?: return null
        if (mutableState.value.loading || mutableState.value.processing) return null
        return read(request, supersede = false)
    }

    /** 全选: read every page, then select every row; refused unless [allowed]. */
    public fun selectAll(): Job? {
        val current = mutableState.value
        if (!allowed() || current.loading || current.processing) return null
        return read(Request(1, 1, all = true), supersede = false)
    }

    public fun setSelected(id: String, selected: Boolean) {
        mutableState.update { state ->
            if (state.items.none { it.id == id }) state
            else state.copy(selected = if (selected) state.selected + id else state.selected - id)
        }
    }

    /** 取消选择. */
    public fun clearSelection() {
        mutableState.update { it.copy(selected = emptySet()) }
    }

    /** The list left composition (or its identity changed): reads stop and a running batch stops before its next person. */
    public fun close() {
        closed = true
        epoch++
        reading?.cancel()
    }

    /**
     * 取关 / 拉黑 [people] (a row action or the selection), after the confirmation. Null when
     * refused: not [allowed], already processing, reading, or nothing to process.
     */
    public fun apply(people: List<AuthorPerson>): Job? {
        val current = mutableState.value
        if (!allowed() || writing || current.loading || people.isEmpty() || closed) return null
        val accountRun = accountEpoch()
        val live = { !closed && allowed() && accountEpoch() == accountRun }
        writing = true
        mutableState.update { it.copy(processing = true, failure = null, stopped = false, outcomes = emptyList()) }
        val kind = current.kind
        return scope.launch {
            val results = ArrayList<PeopleOutcome>()
            try {
                for (person in people) {
                    if (!live()) break
                    try {
                        command.apply(kind, requestId(), person.id)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (!live()) break
                        results += PeopleOutcome(person.id, person.displayName, success = false, cause = error)
                        mutableState.update { it.copy(outcomes = results.toList()) }
                        continue
                    }
                    // A blocked author's held works must no longer seed Detail or bodies.
                    if (kind == PeopleListKind.FOLLOWERS) onBlocked(person.id)
                    if (!live()) break
                    results += PeopleOutcome(person.id, person.displayName, success = true)
                    mutableState.update { state ->
                        state.copy(
                            items = state.items.filter { it.id != person.id },
                            total = maxOf(0, state.total - 1),
                            selected = state.selected - person.id,
                            outcomes = results.toList(),
                        )
                    }
                }
                if (!closed) {
                    if (results.size < people.size) mutableState.update { it.copy(stopped = true) }
                    if (results.any { it.success }) onChanged()
                }
            } finally {
                writing = false
                if (!closed) mutableState.update { it.copy(processing = false) }
            }
        }
    }

    private fun read(request: Request, supersede: Boolean): Job? {
        if (closed) return null
        if (!supersede && reading?.isActive == true) return null
        reading?.cancel()
        val run = ++epoch
        mutableState.update { it.copy(loading = true, selectingAll = request.all, failure = null) }
        val job = scope.launch {
            try {
                val pages = ArrayList<AuthorPerson>()
                var through = request.through
                var last = request.from
                var page = request.from
                var answer: ProfilePage<AuthorPerson>? = null
                while (page <= through) {
                    val result = source.page(page, ProfilePageSizes.PEOPLE)
                    if (run != epoch) return@launch
                    pages += result.items
                    answer = result
                    last = page
                    if (request.all) {
                        through = maxOf(1L, ceilDiv(result.total, ProfilePageSizes.PEOPLE.toLong()))
                        if (through > MAX_PAGES || (page < through && result.items.isEmpty())) throw ListChangedException()
                    }
                    page++
                }
                if (answer == null) return@launch
                val merged = LinkedHashMap<String, AuthorPerson>()
                if (request.from != 1L) mutableState.value.items.forEach { merged[it.id] = it }
                pages.forEach { merged[it.id] = it }
                val items = merged.values.toList()
                if (request.all && items.size.toLong() != answer.total) throw ListChangedException()
                failedRequest = null
                mutableState.update { state ->
                    val ids = items.mapTo(HashSet()) { it.id }
                    state.copy(
                        items = items,
                        page = last,
                        total = answer.total,
                        selected = if (request.all) ids else state.selected.filterTo(HashSet()) { it in ids },
                        loading = false,
                        selectingAll = false,
                        failure = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (run != epoch) return@launch
                failedRequest = request
                val failure = when (error) {
                    is ListChangedException -> PeopleReadFailure.ListChanged
                    is ReadingRequestException -> PeopleReadFailure.Read(ProfileListFailure(error.failure, error.status))
                    else -> PeopleReadFailure.Read(ProfileListFailure(ReadingFailure.UNEXPECTED))
                }
                val clears = (failure as? PeopleReadFailure.Read)?.failure?.clearsRecords == true
                mutableState.update { state ->
                    state.copy(
                        items = if (clears) emptyList() else state.items,
                        page = if (clears) 0 else state.page,
                        total = if (clears) 0 else state.total,
                        selected = if (clears) emptySet() else state.selected,
                        loading = false,
                        selectingAll = false,
                        failure = failure,
                    )
                }
            }
        }
        reading = job
        job.invokeOnCompletion { if (run == epoch && job.isCancelled) mutableState.update { it.copy(loading = false, selectingAll = false) } }
        return job
    }

    public companion object {
        /** 全选 refuses a list of more pages than this. */
        public const val MAX_PAGES: Long = 10_000

        private fun ceilDiv(total: Long, size: Long): Long = if (total <= 0) 0 else (total + size - 1) / size
    }
}
