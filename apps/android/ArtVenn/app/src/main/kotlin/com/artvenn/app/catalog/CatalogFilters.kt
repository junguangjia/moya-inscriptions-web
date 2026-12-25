package com.artvenn.app.catalog

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.data.ListSources
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennEmptyLine
import com.artvenn.designsystem.ArtVennErrorLine
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennLoadingLine
import com.artvenn.designsystem.ArtVennSettingsIcons
import com.artvenn.model.CatalogFilterDimension
import com.artvenn.model.CatalogFilterOptions
import com.artvenn.model.CatalogFilters
import com.artvenn.model.CatalogKind
import com.artvenn.reading.SearchQuery
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

private const val UNKNOWN = "@unknown"
private const val UNSUPPLIED = "@unsupplied"

/** Keep each catalog selection in the current reader’s store. */
@Composable
private fun filterModel(sources: ListSources, kind: CatalogKind): CatalogFilterViewModel {
    val factory = remember(sources, kind) { viewModelFactory { initializer { CatalogFilterViewModel(sources, kind) } } }
    return viewModel(key = "filters:${kind.queryValue}", factory = factory)
}

@Composable
private fun CatalogFilterAction(kind: CatalogKind, applied: Boolean, onOpen: () -> Unit) {
    val title = stringResource(if (kind == CatalogKind.INSCRIPTION) R.string.filter_inscriptions else R.string.filter_calligraphy)
    val appliedLabel = stringResource(R.string.filter_active)
    val colors = ArtVennDesign.colors
    val ink = colors.getValue(if (applied) "text-inverse" else "text-primary")
    Box(
        Modifier.heightIn(min = 48.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics {
                contentDescription = title
                if (applied) stateDescription = appliedLabel
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(colors.getValue(if (applied) "seal-red-hover" else "seal-red-muted"), CircleShape)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Same descending strokes as packages/ui/src/assets/icons/filter.svg.
            Canvas(Modifier.size(19.dp)) {
                val u = size.minDimension / 24f
                for (i in 0..2) {
                    val x = (4 + 3 * i) * u
                    val y = (6 + 6 * i) * u
                    drawLine(ink, Offset(x, y), Offset(size.width - x, y), 2f * u, StrokeCap.Round)
                }
            }
            Text(stringResource(R.string.filter_action), style = ArtVennDesign.type("body-small"), color = ink,
                fontWeight = FontWeight.SemiBold)
        }
    }
}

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
    val model = filterModel(sources, kind)
    val results by model.results.collectAsStateWithLifecycle()
    val current = results
    DisposableEffect(model, active) { onDispose { model.editing = false } }
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(end = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            if (active) CatalogFilterAction(kind, current != null) { model.editing = true }
        }
        if (current == null) {
            unfiltered()
        } else key(current) {
            val state by current.list.state.collectAsStateWithLifecycle()
            LaunchedEffect(active) {
                if (active) current.onVisible()
            }
            RefreshableInscriptions(
                state = state,
                active = active && !model.editing,
                contentPadding = contentPadding,
                onOpenDetail = onOpenDetail,
                onLoadMore = { current.list.loadMore() },
                onRetry = { current.list.retry() },
                onRefresh = { current.list.load(reset = true) },
                onPosition = {},
                kind = kind,
            )
        }
    }
    if (active && model.editing) {
        val title = stringResource(if (kind == CatalogKind.INSCRIPTION) R.string.filter_inscriptions else R.string.filter_calligraphy)
        FilterSheet(kind, title, readOptions, current, onDismiss = { model.editing = false }, onApply = model::applyFilters)
    }
}

@Composable
private fun displayName(value: String): String = when (value) {
    UNKNOWN -> stringResource(R.string.filter_unknown)
    UNSUPPLIED -> stringResource(R.string.filter_unsupplied)
    else -> value
}

// Display order only. Unrecognized labels retain the order and exact spelling provided by the API.
private val dynastyOrder = (
    "先秦 商 西周 东周 春秋 战国 秦 汉 西汉 新 东汉 三国 魏 蜀 吴 晋 两晋 西晋 东晋 十六国 南北朝 " +
        "北朝 北魏 东魏 西魏 北齐 北周 南朝 刘宋 南齐 梁 陈 隋 唐 五代 五代十国 辽 宋 北宋 南宋 西夏 金 元 明 清 民国 近现代 现代 当代"
    ).split(' ').withIndex().associate { it.value to it.index }

private class FilterGroup(
    val label: Int,
    val options: CatalogFilterDimension?,
    val selected: List<String>,
    val update: (List<String>) -> Unit,
) {
    val title get() = label == R.string.filter_title_name

    fun short(value: String) = CatalogFilterLabels.short(label, value)
    val selections = selected.groupBy(::short)

    fun choices(): List<String> {
        val data = options
        val tokens = buildSet {
            if (data != null) {
                addAll(data.values.filter { it.length in 1..80 && it.trim() == it && '\u0000' !in it })
            }
            // An old choice can still be removed even if the server no longer offers it.
            addAll(selected)
            if ((data?.unknown ?: 0) > 0) add(UNKNOWN)
            if ((data?.unsupplied ?: 0) > 0) add(UNSUPPLIED)
        }
        return tokens.sortedBy {
            when (it) {
                UNKNOWN -> Int.MAX_VALUE - 1
                UNSUPPLIED -> Int.MAX_VALUE
                else -> if (label == R.string.detail_fact_dynasty) dynastyOrder[short(it)] ?: dynastyOrder.size else 0
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(
    kind: CatalogKind,
    title: String,
    readOptions: suspend (CatalogKind) -> CatalogFilterOptions,
    current: CatalogFilterViewModel.Results?,
    onDismiss: () -> Unit,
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
    val groups = listOfNotNull(
        FilterGroup(R.string.detail_fact_dynasty, options?.dynasty, draft.dynasty) { draft = draft.copy(dynasty = it) },
        FilterGroup(R.string.detail_fact_script_style, options?.script, draft.script) { draft = draft.copy(script = it) },
        FilterGroup(R.string.detail_fact_calligrapher, options?.calligrapher, draft.calligrapher) { draft = draft.copy(calligrapher = it) },
        FilterGroup(R.string.filter_text_author, options?.textAuthor, draft.textAuthor) { draft = draft.copy(textAuthor = it) },
        if (kind == CatalogKind.INSCRIPTION) {
            FilterGroup(R.string.filter_region, options?.originalRegion, draft.originalRegion) { draft = draft.copy(originalRegion = it) }
        } else null,
        FilterGroup(R.string.filter_title_name, null, listOfNotNull(keyword.trim().takeIf(String::isNotEmpty))) { keyword = "" },
    )
    var field by remember { mutableIntStateOf(groups.indexOfFirst { it.selected.isNotEmpty() }.coerceAtLeast(0)) }
    var queries by remember { mutableStateOf(emptyMap<Int, String>()) }
    val group = groups[field]
    val choices = remember(group.label, group.options, group.selected) { group.choices() }
    val anySelected = groups.any { it.selected.isNotEmpty() }
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    val spacing = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        sheetMaxWidth = 560.dp,
        containerColor = colors.getValue("background-elevated"),
        scrimColor = colors.getValue("overlay"),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            Box(
                Modifier.padding(top = spacing.getValue(4), bottom = spacing.getValue(2))
                    .size(36.dp, 4.dp).background(colors.getValue("border-default"), CircleShape),
            )
        },
    ) {
        val focus = LocalFocusManager.current
        fun close(commit: Boolean) {
            focus.clearFocus()
            scope.launch {
                sheet.hide()
                if (!sheet.isVisible) {
                    if (commit) onApply(draft, keyword)
                    onDismiss()
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().height(468.dp)) {
            val short = maxHeight < 266.dp
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = spacing.getValue(6), end = spacing.getValue(3)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        title, modifier = Modifier.weight(1f).semantics { heading() },
                        style = ArtVennDesign.type("section-title", editorial = true),
                    )
                    IconButton(onClick = { close(false) }) {
                        Icon(ArtVennIcons.Close, stringResource(R.string.filter_close), modifier = Modifier.size(20.dp))
                    }
                }
                HorizontalDivider(color = colors.getValue("border-subtle"))
                Row(Modifier.weight(1f)) {
                    Column(
                        Modifier.width(102.dp).fillMaxHeight().background(colors.getValue("background-page"))
                            .verticalScroll(rememberScrollState()).selectableGroup(),
                    ) {
                        groups.forEachIndexed { index, item ->
                            FilterTab(item, index == field) {
                                focus.clearFocus()
                                field = index
                            }
                        }
                    }
                    key(group.label) {
                        FilterChoices(
                            group = group,
                            choices = choices,
                            loading = options == null,
                            failed = failed,
                            retry = { attempt++ },
                            input = if (group.title) keyword else queries[group.label].orEmpty(),
                            onChange = { value ->
                                if (group.title) keyword = value else queries = queries + (group.label to value)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                HorizontalDivider(color = colors.getValue("border-subtle"))
                if (anySelected && !short) SelectedFilters(groups)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = spacing.getValue(5), vertical = if (short) 0.dp else spacing.getValue(4)),
                    horizontalArrangement = Arrangement.spacedBy(spacing.getValue(4)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            draft = CatalogFilters()
                            keyword = ""
                            queries = emptyMap()
                            focus.clearFocus()
                        },
                        enabled = anySelected || queries.values.any { it.isNotEmpty() },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        colors = ButtonDefaults.textButtonColors(
                            containerColor = colors.getValue("background-page"),
                            contentColor = colors.getValue("text-primary"),
                            disabledContainerColor = colors.getValue("background-page"),
                            disabledContentColor = colors.getValue("text-disabled"),
                        ),
                    ) { Text(stringResource(R.string.filter_reset), style = ArtVennDesign.type("button")) }
                    Button(
                        onClick = { close(true) },
                        modifier = Modifier.weight(2f).heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.getValue("seal-red-hover"),
                            contentColor = colors.getValue("text-inverse"),
                        ),
                    ) {
                        Text(stringResource(R.string.dialog_confirm), style = ArtVennDesign.type("button"))
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterTab(group: FilterGroup, current: Boolean, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp)
            .background(colors.getValue(if (current) "background-elevated" else "background-page"))
            .selectable(current, role = Role.Tab, onClick = onClick)
            .padding(end = ArtVennDesign.spacing.getValue(3)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val red = colors.getValue("seal-red")
        if (current) Box(Modifier.size(3.dp, 18.dp).background(red, CircleShape)) else Spacer(Modifier.width(3.dp))
        Spacer(Modifier.width(ArtVennDesign.spacing.getValue(4)))
        Text(
            stringResource(group.label), modifier = Modifier.weight(1f), style = ArtVennDesign.type("body-small"),
            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            color = colors.getValue(if (current) "seal-red" else "text-secondary"),
        )
        if (group.selected.isNotEmpty()) {
            Text(group.selections.size.toString(), color = red, style = ArtVennDesign.type("caption"))
        }
    }
}

@Composable
private fun FilterChoices(
    group: FilterGroup,
    choices: List<String>,
    input: String,
    onChange: (String) -> Unit,
    loading: Boolean,
    failed: Boolean,
    retry: () -> Unit,
    modifier: Modifier,
) {
    val spacing = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    val label = stringResource(group.label)
    val limit = group.selected.size >= CatalogFilters.MAX_SELECTIONS
    val people = group.label == R.string.detail_fact_calligrapher || group.label == R.string.filter_text_author
    val canFind = people || choices.size > 18
    val query = input.trim()
    val unknown = stringResource(R.string.filter_unknown)
    val unsupplied = stringResource(R.string.filter_unsupplied)
    var original by remember { mutableStateOf(false) }
    val abbreviated = remember(choices) { choices.groupBy(group::short) }
    val hasNotes = choices.any { it != UNKNOWN && it != UNSUPPLIED && (it.length > 6 || group.short(it) != it) }
    val shown = remember(abbreviated, original, query, unknown, unsupplied) {
        val all = if (original) choices.associateWith { listOf(it) } else abbreviated
        all.filter { (label, tokens) ->
            val display = when (label) { UNKNOWN -> unknown; UNSUPPLIED -> unsupplied; else -> label }
            display.contains(query, ignoreCase = true) || tokens.any { it.contains(query, ignoreCase = true) }
        }.toList()
    }
    // Share one scrolling surface for the section title, query and choices so the
    // keyboard cannot squeeze the last grid down to zero on short displays. Stable
    // keys keep the input focused across a query change or a late options reply.
    LazyVerticalGrid(
        columns = GridCells.Fixed(if (people) 2 else 3),
        modifier = modifier.fillMaxHeight().padding(horizontal = spacing.getValue(4)).testTag("catalog-filter-options"),
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
        contentPadding = PaddingValues(bottom = spacing.getValue(4)),
    ) {
        item(key = 0, span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (group.label == R.string.filter_region) stringResource(R.string.filter_region_full) else label, style = ArtVennDesign.type("card-title"),
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                if (!group.title && hasNotes) {
                    TextButton(onClick = { original = !original }, modifier = Modifier.width(52.dp),
                        contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(if (original) R.string.filter_short else R.string.filter_original),
                            color = colors.getValue("text-secondary"), style = ArtVennDesign.type("label"))
                    }
                }
                if (group.selected.isNotEmpty()) {
                    TextButton(onClick = { group.update(emptyList()) }) { Text(stringResource(R.string.filter_clear)) }
                } else if (!group.title && !hasNotes) {
                    Text(stringResource(R.string.filter_multiple), style = ArtVennDesign.type("caption"),
                        color = colors.getValue("text-secondary"))
                }
            }
        }
        if (group.title || canFind) {
            item(key = 1, span = { GridItemSpan(maxLineSpan) }) {
                val hint = if (group.title) stringResource(R.string.filter_title) else stringResource(R.string.filter_find, label)
                FilterInput(hint, input, onChange)
            }
        }
        if (!group.title) {
            if (limit) {
                item(key = 2, span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        stringResource(R.string.filter_limit, CatalogFilters.MAX_SELECTIONS),
                        style = ArtVennDesign.type("caption"), color = colors.getValue("text-secondary"),
                    )
                }
            }
            if (failed || loading || shown.isEmpty()) {
                item(key = 3, span = { GridItemSpan(maxLineSpan) }) {
                    when {
                        failed -> ArtVennErrorLine(stringResource(R.string.filter_error), stringResource(R.string.retry), retry)
                        loading -> ArtVennLoadingLine(stringResource(R.string.loading))
                        else -> ArtVennEmptyLine(stringResource(if (query.isBlank()) R.string.filter_none else R.string.filter_no_match))
                    }
                }
            }
            items(
                shown, key = { it.first }, span = {
                    val name = it.first
                    GridItemSpan(if (original || (name.length > (if (people) 5 else 3) && name != UNKNOWN && name != UNSUPPLIED)) maxLineSpan else 1)
                },
            ) { (value, tokens) ->
                val remaining = tokens.filterNot { it in group.selected }
                val selection = when (remaining.size) {
                    0 -> ToggleableState.On
                    tokens.size -> ToggleableState.Off
                    else -> ToggleableState.Indeterminate
                }
                val selected = selection != ToggleableState.Off
                val fits = group.selected.size + remaining.size <= CatalogFilters.MAX_SELECTIONS
                val enabled = selected || fits
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 46.dp)
                        .clip(RoundedCornerShape(ArtVennDesign.radii.getValue("md")))
                        .background(colors.getValue(if (selected) "seal-red-muted" else "background-surface"))
                        .triStateToggleable(state = selection, enabled = enabled, role = Role.Checkbox) {
                            group.update(
                                if (remaining.isEmpty() || !fits) group.selected - tokens.toSet()
                                else group.selected + remaining,
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        displayName(value), modifier = Modifier.padding(horizontal = 5.dp, vertical = spacing.getValue(3))
                            .then(if (original) Modifier else Modifier.widthIn(max = 112.dp)),
                        textAlign = TextAlign.Center, style = ArtVennDesign.type("body-small"),
                        maxLines = if (original) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                        color = colors.getValue(if (enabled) "text-primary" else "text-disabled"),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    if (selected) {
                        val mark = Modifier.align(Alignment.BottomEnd).padding(3.dp).size(12.dp)
                        val red = colors.getValue("seal-red")
                        if (selection == ToggleableState.On) {
                            Icon(ArtVennSettingsIcons.Check, null, tint = red, modifier = mark)
                        } else {
                            Box(mark, contentAlignment = Alignment.Center) {
                                Box(Modifier.width(8.dp).height(2.dp).background(red, CircleShape))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterInput(hint: String, value: String, onChange: (String) -> Unit) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val focus = LocalFocusManager.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp)
            .background(colors.getValue("background-page"), RoundedCornerShape(ArtVennDesign.radii.getValue("md")))
            .padding(start = spacing.getValue(4), end = spacing.getValue(3)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(ArtVennIcons.Search, null, tint = colors.getValue("text-secondary"), modifier = Modifier.size(18.dp))
        BasicTextField(
            value = value,
            onValueChange = { if (it.length <= SearchQuery.MAX_LENGTH && '\u0000' !in it) onChange(it) },
            modifier = Modifier.weight(1f).padding(start = spacing.getValue(3)).semantics { contentDescription = hint },
            textStyle = ArtVennDesign.type("input").copy(color = colors.getValue("text-primary")),
            cursorBrush = SolidColor(colors.getValue("seal-red")),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(
                        hint, style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    inner()
                }
            },
        )
    }
}

@Composable
private fun SelectedFilters(groups: List<FilterGroup>) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    LazyRow(
        Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = spacing.getValue(5)),
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
    ) {
        for (group in groups) {
            items(group.selections.toList(), key = { "${group.label}:${it.first}" }) { (value, tokens) ->
                val field = stringResource(group.label)
                val name = if (group.title) value else displayName(value)
                val remove = stringResource(R.string.filter_remove, field, name)
                val label = when {
                    group.title -> "“$name”"
                    value == UNKNOWN || value == UNSUPPLIED -> "$field·$name"
                    else -> name
                }
                Row(
                    Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { group.update(group.selected - tokens.toSet()) }
                        .clearAndSetSemantics { contentDescription = remove }
                        .padding(vertical = spacing.getValue(2))
                        .background(colors.getValue("background-page"), RoundedCornerShape(ArtVennDesign.radii.getValue("md")))
                        .padding(horizontal = spacing.getValue(4), vertical = spacing.getValue(3)),
                    horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, modifier = Modifier.widthIn(max = 108.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = ArtVennDesign.type("body-small"))
                    Icon(ArtVennIcons.Close, null, modifier = Modifier.size(14.dp), tint = colors.getValue("text-secondary"))
                }
            }
        }
    }
}
