package com.artvenn.app.catalog

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.ListSources
import com.artvenn.model.CatalogFilters
import com.artvenn.model.CatalogKind
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.InscriptionList
import com.artvenn.reading.ListPageSizes
import com.artvenn.reading.ScopedDiscoverApi
import com.artvenn.reading.SearchQuery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job

/** Each tab owns an in-memory cursor. Filtered reads never go through a first-page snapshot writer. */
internal class CatalogFilterViewModel(
    private val sources: ListSources,
    private val kind: CatalogKind,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work = scope ?: viewModelScope
    private val current = MutableStateFlow<Results?>(null)
    val results = current.asStateFlow()

    // Only the visibility is shared with the list. The unconfirmed choices stay in the sheet.
    var editing by mutableStateOf(false)

    class Results(
        val filters: CatalogFilters,
        val search: String,
        val list: InscriptionList,
        val scope: CoroutineScope,
    ) {
        private var opened = false

        fun onVisible() {
            if (opened) list.revalidate()
            opened = true
        }
    }

    fun applyFilters(filters: CatalogFilters, keyword: String) {
        val search = SearchQuery.submitted(keyword).orEmpty()
        val old = current.value
        // Re-selecting the same values in a different order must preserve the cursor and rows.
        if (old != null && old.search == search && old.filters.sameSelection(filters)) return
        old?.scope?.cancel()
        if (filters == CatalogFilters() && search.isEmpty()) {
            current.value = null
            return
        }
        // Keep the list and every in-flight page local to this exact selection. Even an
        // uncooperative late response can only update its own, now detached list.
        val session = CoroutineScope(work.coroutineContext + SupervisorJob(work.coroutineContext.job))
        val inscription = kind == CatalogKind.INSCRIPTION
        val expected = if (inscription) ContentKind.INSCRIPTION else ContentKind.CALLIGRAPHY
        val read = ScopedDiscoverApi { cursor ->
            val page = sources.discover.discover(
                cursor.copy(
                    kind = kind,
                    pageSize = if (inscription) ListPageSizes.INSCRIPTIONS else ListPageSizes.CALLIGRAPHY,
                    filters = filters,
                    search = search,
                ),
            )
            page.copy(items = page.items.filter { it.target.type == ContentTargetType.CATALOG && it.kind == expected })
        }
        val cards = ContentCardReader { target ->
            sources.filteredCards.card(target).takeIf { it.target == target && it.kind == expected }
                ?: throw ReadingRequestException(ReadingFailure.NOT_FOUND)
        }
        val list = InscriptionList(session, read, cards)
        current.value = Results(filters, search, list, session)
        list.loadInitial()
    }
}

/** Each group is a bounded set of unique tokens. Keep the original order on the wire while paging. */
private fun CatalogFilters.sameSelection(other: CatalogFilters): Boolean =
    this == other || (
        dynasty.toSet() == other.dynasty.toSet() &&
            script.toSet() == other.script.toSet() &&
            calligrapher.toSet() == other.calligrapher.toSet() &&
            textAuthor.toSet() == other.textAuthor.toSet() &&
            originalRegion.toSet() == other.originalRegion.toSet()
        )
