package com.artvenn.app.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennEmptyLine
import com.artvenn.designsystem.ArtVennErrorLine
import com.artvenn.designsystem.ArtVennSettingsIcons
import com.artvenn.designsystem.ArtVennLoadingLine
import com.artvenn.model.CatalogFilterDimension
import com.artvenn.model.CatalogFilterOptions
import com.artvenn.model.CatalogFilters
import com.artvenn.model.CatalogKind
import com.artvenn.reading.SearchQuery
import kotlin.coroutines.cancellation.CancellationException

private const val UNKNOWN = "@unknown"
private const val UNSUPPLIED = "@unsupplied"

/** The default list retains its own storage, order, paging and retry path. */
@Composable
internal fun CatalogFilterPanel(
    kind: CatalogKind,
    active: Boolean,
    contentPadding: PaddingValues,
    onOpenDetail: (String) -> Unit,
    modifier: Modifier,
    unfiltered: @Composable () -> Unit,
) {
    val sources = LocalListSources.current?.value
    val readOptions = sources?.filterOptions
    if (sources == null || readOptions == null) {
        Box(modifier.fillMaxSize()) { unfiltered() }
        return
    }
    val factory = remember(sources, kind) { viewModelFactory { initializer { CatalogFilterViewModel(sources, kind) } } }
    val model: CatalogFilterViewModel = viewModel(key = "filters:${kind.queryValue}", factory = factory)
    val results by model.results.collectAsStateWithLifecycle()
    val current = results
    var editing by remember(active) { mutableStateOf(false) }
    val spacing = ArtVennDesign.spacing
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = spacing.getValue(3)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
        ) {
            FooterButton(stringResource(R.string.filter_open), enabled = active, onClick = { editing = true })
            val terms = current?.filters
            val fields = listOfNotNull(
                R.string.detail_fact_dynasty to terms?.dynasty,
                R.string.detail_fact_script_style to terms?.script,
                R.string.detail_fact_calligrapher to terms?.calligrapher,
                R.string.detail_fact_text_author to terms?.textAuthor,
                if (kind == CatalogKind.INSCRIPTION) R.string.filter_region to terms?.originalRegion else null,
            )
            val labels = listOfNotNull(current?.search?.takeIf(String::isNotEmpty)) + fields.mapNotNull { (id, values) ->
                when {
                    values == null -> stringResource(id)
                    values.isEmpty() -> null
                    else -> stringResource(id) + " · " + values.map { displayName(it) }.joinToString("、")
                }
            }
            Text(
                labels.joinToString(if (current == null) " · " else "　"),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = ArtVennDesign.colors.getValue("text-secondary"),
                style = ArtVennDesign.type("body-small"),
            )
            if (current != null) {
                TextButton(onClick = { model.applyFilters(CatalogFilters(), "") }) { Text(stringResource(R.string.filter_clear)) }
            }
        }
        if (current == null) {
            unfiltered()
        } else key(current) {
            val state by current.list.state.collectAsStateWithLifecycle()
            LaunchedEffect(active) {
                if (active) current.onVisible()
            }
            InscriptionsContent(
                state = state,
                active = active && !editing,
                contentPadding = contentPadding,
                onOpenDetail = onOpenDetail,
                onLoadMore = { current.list.loadMore() },
                onRetry = { current.list.retry() },
                onPosition = {},
                kind = kind,
            )
        }
    }
    if (editing) {
        FilterSheet(kind, readOptions, current, onCancel = { editing = false }) { filters, keyword ->
            model.applyFilters(filters, keyword)
            editing = false
        }
    }
}

@Composable
private fun displayName(value: String): String = when (value) {
    UNKNOWN -> stringResource(R.string.filter_unknown)
    UNSUPPLIED -> stringResource(R.string.filter_unsupplied)
    else -> value
}

private class FilterGroup(
    val label: Int,
    options: CatalogFilterDimension?,
    val selected: List<String>,
    val update: (List<String>) -> Unit,
) {
    // A previously applied value can still be removed while options are unavailable.
    val choices = buildSet {
        if (options != null) {
            addAll(options.values.filter { it.length in 1..80 && it.trim() == it && '\u0000' !in it })
            if (options.unknown > 0) add(UNKNOWN)
            if (options.unsupplied > 0) add(UNSUPPLIED)
        }
        addAll(selected)
    }.toList()
}

@Composable
private fun FilterSheet(
    kind: CatalogKind,
    readOptions: suspend (CatalogKind) -> CatalogFilterOptions,
    current: CatalogFilterViewModel.Results?,
    onCancel: () -> Unit,
    onApply: (CatalogFilters, String) -> Unit,
) {
    var draft by remember { mutableStateOf(current?.filters ?: CatalogFilters()) }
    var keyword by remember { mutableStateOf(current?.search.orEmpty()) }
    var options by remember { mutableStateOf<CatalogFilterOptions?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        failed = false
        try {
            options = readOptions(kind)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    val groups = remember(options, draft) {
        listOfNotNull(
            FilterGroup(R.string.detail_fact_dynasty, options?.dynasty, draft.dynasty) { draft = draft.copy(dynasty = it) },
            FilterGroup(R.string.detail_fact_script_style, options?.script, draft.script) { draft = draft.copy(script = it) },
            FilterGroup(R.string.detail_fact_calligrapher, options?.calligrapher, draft.calligrapher) { draft = draft.copy(calligrapher = it) },
            FilterGroup(R.string.detail_fact_text_author, options?.textAuthor, draft.textAuthor) { draft = draft.copy(textAuthor = it) },
            if (kind == CatalogKind.INSCRIPTION) {
                FilterGroup(R.string.filter_region, options?.originalRegion, draft.originalRegion) { draft = draft.copy(originalRegion = it) }
            } else null,
        ).filter { it.choices.isNotEmpty() }
    }
    val spacing = ArtVennDesign.spacing
    val title = if (kind == CatalogKind.INSCRIPTION) R.string.filter_inscriptions else R.string.filter_calligraphy
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.BottomCenter) {
            Surface(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().fillMaxHeight(0.9f),
                color = ArtVennDesign.colors.getValue("background-elevated"),
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            ) {
                Column(Modifier.navigationBarsPadding().padding(horizontal = spacing.getValue(5), vertical = spacing.getValue(3))) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(title), Modifier.weight(1f).semantics { heading() }, style = ArtVennDesign.type("section-title"))
                        TextButton(onClick = onCancel) { Text(stringResource(R.string.dialog_cancel)) }
                    }
                    FilterFields(
                        keyword, { keyword = it }, groups, failed, options == null, { attempt++ },
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(top = spacing.getValue(3)),
                        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
                    ) {
                        TextButton(onClick = { onApply(CatalogFilters(), "") }) { Text(stringResource(R.string.filter_clear)) }
                        Button(modifier = Modifier.weight(1f), onClick = { onApply(draft, keyword) }) {
                            Text(stringResource(R.string.filter_apply))
                        }
                    }
                }
            }
        }
    }
}

/** Lazy choices keep large author lists out of the initial composition. */
@Composable
private fun FilterFields(
    keyword: String,
    changeKeyword: (String) -> Unit,
    groups: List<FilterGroup>,
    failed: Boolean,
    loading: Boolean,
    retry: () -> Unit,
    modifier: Modifier,
) {
    val spacing = ArtVennDesign.spacing
    var queries by remember { mutableStateOf(emptyMap<Int, String>()) }
    var expanded by remember { mutableStateOf(emptySet<Int>()) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(92.dp),
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { if (it.length <= SearchQuery.MAX_LENGTH && '\u0000' !in it) changeKeyword(it) },
                label = { Text(stringResource(R.string.filter_title)) },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                stringResource(R.string.filter_hint),
                modifier = Modifier.padding(top = spacing.getValue(3)),
                color = ArtVennDesign.colors.getValue("text-secondary"),
                style = ArtVennDesign.type("body-small"),
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            when {
                failed -> ArtVennErrorLine(stringResource(R.string.filter_error), stringResource(R.string.retry), retry)
                loading -> ArtVennLoadingLine(stringResource(R.string.loading))
                groups.isEmpty() -> ArtVennEmptyLine(stringResource(R.string.filter_none))
            }
        }
        for (group in groups) {
            val id = group.label
            val full = group.selected.size >= CatalogFilters.MAX_SELECTIONS
            val query = queries[id].orEmpty()
            val large = group.choices.size > 10
            val open = id in expanded
            item(key = id, span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(id),
                            modifier = Modifier.weight(1f).padding(vertical = spacing.getValue(4)).semantics { heading() },
                            style = ArtVennDesign.type("card-title"),
                        )
                        if (large) {
                            TextButton(onClick = { expanded = if (open) expanded - id else expanded + id }) {
                                Text(stringResource(if (open) R.string.filter_less else R.string.filter_more))
                            }
                        }
                    }
                    if (full) Text(stringResource(R.string.filter_limit, CatalogFilters.MAX_SELECTIONS))
                    if (large && open) {
                        OutlinedTextField(
                            value = query, onValueChange = { queries = queries + (id to it) },
                            label = { Text(stringResource(R.string.filter_find, stringResource(id))) },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            val shown = when {
                !large -> group.choices
                !open -> (group.choices.take(10) + group.selected).distinct()
                query.isEmpty() -> group.choices
                else -> group.choices.filter { it.contains(query.trim(), ignoreCase = true) }
            }
            items(shown, key = { "$id:$it" }) { value ->
                val selected = value in group.selected
                FilterChip(
                    selected = selected,
                    onClick = { group.update(if (selected) group.selected - value else group.selected + value) },
                    enabled = selected || !full,
                    label = { Text(displayName(value), style = ArtVennDesign.type("body-small")) },
                    leadingIcon = if (selected) ({ Icon(ArtVennSettingsIcons.Check, contentDescription = null) }) else null,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ArtVennDesign.colors.getValue("seal-red-muted"),
                        selectedLabelColor = ArtVennDesign.colors.getValue("text-primary"),
                    ),
                )
            }
        }
    }
}
