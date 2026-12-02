package com.artvenn.app.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.catalog.CatalogRowCard
import com.artvenn.app.catalog.PagingControl
import com.artvenn.app.discover.ListNearEndEffect
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.GlassMode
import com.artvenn.designsystem.rememberGlassMode
import com.artvenn.model.CatalogSearchItem
import com.artvenn.reading.CatalogSearchApi
import com.artvenn.reading.CatalogSearchState
import com.artvenn.reading.PagingRequestState
import com.artvenn.reading.SearchMatchLabel
import com.artvenn.reading.SearchQuery
import com.artvenn.reading.SearchStatus

// Search (M21) with apps/web/features/search/search-presentation.tsx and catalog-search.tsx and
// the phone styles of search.module.css (1 px = 1 dp). The content scrolls above the composer:
// padded max(--yoyi-space-6, safe top) and --yoyi-space-5 at the sides (the layer already pads the
// safe areas); the results group is at most 680 px wide and padded --yoyi-space-6 above and below.
private val GroupMaxWidth = 680.dp
private val StateMinHeight = 180.dp
private val StateIcon = 50.dp
private val StateTitleMin = 23f
private val StateTitleMax = 30f
private const val STATE_TITLE_VW = 0.05f

// The composer: at most 760 px wide, padded and spaced --yoyi-space-3. The pill is at least 56 px
// tall with 3 px inline padding, a 1 px border (border-subtle, border-strong while focused) and
// radius full; the input is at least 52 px tall at 17 px; the submit control is 44 px (a 48 dp
// target here) with a 23 px icon at the pill's start; the close control beside it is a 56 px
// circle with a 27 px icon.
private val ComposerMaxWidth = 760.dp
private val PillMinHeight = 56.dp
private val PillInlinePadding = 3.dp
private val InputMinHeight = 52.dp
private val InputFontSize = 17.sp
private val SubmitTarget = 48.dp
private val SubmitIcon = 23.dp
private val CloseSize = 56.dp
private val CloseIcon = 27.dp

// .retry: at least 44 px tall (a 48 dp target), padded --yoyi-space-2 x --yoyi-space-5, surface
// background, 1 px border-subtle, radius full, the body font.
private val RetryMinHeight = 48.dp

/** The test tag of the results list. */
internal const val SEARCH_RESULTS_TAG = "search-results"

/** The test tag of the keyword field. */
internal const val SEARCH_FIELD_TAG = "search-field"

/** The Search read, as a lazy handle: nothing is built until Search first opens. */
val LocalSearchSources = staticCompositionLocalOf<Lazy<CatalogSearchApi>?> { null }

/**
 * The Search layer (M06, M20, M21, M33). Its ViewModel lives in [owner], the shell's store, so
 * closing Search keeps the keyword and results for the next opening. Opening focuses the field
 * (the keyboard follows the focus); a submit hides the keyboard; a result opens Detail over
 * Search, and Back returns to the same results, scroll position and focused result. [top] is
 * false while a layer covers Search.
 */
@Composable
internal fun SearchLayer(top: Boolean, owner: ViewModelStoreOwner?, onAction: (ShellAction) -> Unit) {
    val sources = LocalSearchSources.current
    val model = sources?.let { searchViewModel(it, owner) }
    val state = model?.state?.collectAsStateWithLifecycle()?.value ?: CatalogSearchState()
    // The field owns its text (saved with the layer); every edit reaches the model, which cancels
    // a running request and shows the idle state. A layer restored after process death brings its
    // keyword back into a fresh model this way (idle, nothing sent).
    val field = rememberTextFieldState(state.keyword)
    LaunchedEffect(field, model) {
        if (model != null) snapshotFlow { field.text.toString() }.collect(model::edit)
    }

    val listState = rememberSaveable(saver = LazyListState.Saver) {
        val anchor = model?.anchor ?: ListAnchor()
        LazyListState(anchor.index, anchor.offset)
    }
    if (model != null) {
        DisposableEffect(model, listState) {
            onDispose { model.anchor = ListAnchor(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) }
        }
    }

    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val fieldFocus = remember { FocusRequester() }
    val resultFocus = remember { FocusRequester() }
    var fieldFocused by remember { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf(false) }
    var lastOpened by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(top) {
        when {
            // A layer above must not keep the keyboard of a field it covers.
            !top -> if (fieldFocused) focusManager.clearFocus()
            !opened -> {
                opened = true
                runCatching { fieldFocus.requestFocus() }
                keyboard?.show()
            }
            // Back from Detail: focus returns to the result that opened it (where focus can move).
            lastOpened != null -> runCatching { resultFocus.requestFocus() }
        }
    }

    ListNearEndEffect(
        state = listState,
        itemCount = state.items.size + 2,
        armed = top && state.status == SearchStatus.RESULTS && state.paging == PagingRequestState.IDLE,
        onNearEnd = { model?.loadNextPage() },
    )

    SearchScreen(
        state = state,
        field = field,
        listState = listState,
        fieldFocus = fieldFocus,
        resultFocus = resultFocus,
        lastOpened = lastOpened,
        onSubmit = {
            val keyword = field.text.toString()
            model?.edit(keyword)
            if (model?.submit() != null) listState.requestScrollToItem(0)
            // The Web blurs the field after any non-blank submit, which hides the keyboard.
            if (SearchQuery.submitted(keyword) != null) {
                focusManager.clearFocus()
                keyboard?.hide()
            }
        },
        onRetry = { if (model?.retry() != null) listState.requestScrollToItem(0) },
        onLoadNextPage = { model?.loadNextPage() },
        onOpenResult = { id ->
            focusManager.clearFocus()
            lastOpened = id
            onAction(ShellAction.OpenDetail(id))
        },
        onClose = { onAction(ShellAction.CloseLayer(ShellLayer.Search.identity)) },
        onFieldFocus = { fieldFocused = it },
    )
}

/** The Search ViewModel in [owner] (the shell's store), created there on the first opening. */
@Composable
private fun searchViewModel(sources: Lazy<CatalogSearchApi>, owner: ViewModelStoreOwner?): SearchViewModel {
    val factory = remember(sources) { viewModelFactory { initializer { SearchViewModel(sources.value) } } }
    return if (owner == null) {
        viewModel(key = SEARCH_MODEL_KEY, factory = factory)
    } else {
        viewModel(viewModelStoreOwner = owner, key = SEARCH_MODEL_KEY, factory = factory)
    }
}

private const val SEARCH_MODEL_KEY = "search"

/** The stateless Search screen: the content above, the composer pinned below. */
@Composable
internal fun SearchScreen(
    state: CatalogSearchState,
    field: TextFieldState,
    listState: LazyListState,
    fieldFocus: FocusRequester,
    resultFocus: FocusRequester,
    lastOpened: String?,
    onSubmit: () -> Unit,
    onRetry: () -> Unit,
    onLoadNextPage: () -> Unit,
    onOpenResult: (String) -> Unit,
    onClose: () -> Unit,
    onFieldFocus: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (state.status == SearchStatus.RESULTS) {
                SearchResults(state, listState, resultFocus, lastOpened, onLoadNextPage, onOpenResult)
            } else {
                SearchStateBlock(state.status, onRetry)
            }
        }
        SearchComposer(field, fieldFocus, onSubmit, onClose, onFieldFocus)
    }
}

/** 找到 N 条资料, then each result's match label over its row card, then the paging control. */
@Composable
private fun SearchResults(
    state: CatalogSearchState,
    listState: LazyListState,
    resultFocus: FocusRequester,
    lastOpened: String?,
    onLoadNextPage: () -> Unit,
    onOpenResult: (String) -> Unit,
) {
    val colors = ArtVennDesign.colors
    val group = Modifier.widthIn(max = GroupMaxWidth).fillMaxWidth()
    val side = ArtVennDesign.spacing.getValue(5)
    val block = ArtVennDesign.spacing.getValue(6)
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().testTag(SEARCH_RESULTS_TAG),
        // The content's top padding plus the group's padding-block.
        contentPadding = PaddingValues(start = side, end = side, top = block + block, bottom = block),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item(key = STATUS_KEY, contentType = STATUS_KEY) {
            // <p role="status"> with the default paragraph margins (1em).
            Text(
                text = stringResource(R.string.search_results_count, state.page?.total ?: 0L),
                color = colors.getValue("text-primary"),
                style = ArtVennDesign.type("body"),
                modifier = group
                    .padding(vertical = ArtVennDesign.spacing.getValue(5))
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        itemsIndexed(state.items, key = { _, item -> "result:${item.id}" }, contentType = { _, _ -> RESULT_TYPE }) { index, item ->
            SearchResult(
                item = item,
                onOpen = { onOpenResult(item.id) },
                openModifier = if (item.id == lastOpened) Modifier.focusRequester(resultFocus) else Modifier,
                modifier = group.padding(top = if (index == 0) 0.dp else side),
            )
        }
        item(key = FOOTER_KEY, contentType = FOOTER_KEY) {
            PagingControl(state.paging, onLoadNextPage, modifier = group)
        }
    }
}

private const val STATUS_KEY = "status"
private const val FOOTER_KEY = "footer"
private const val RESULT_TYPE = "result"

/** One result: its match label (none for an unfamiliar match kind, D24) over the row card. */
@Composable
private fun SearchResult(item: CatalogSearchItem, onOpen: () -> Unit, modifier: Modifier, openModifier: Modifier) {
    Column(modifier) {
        SearchMatchLabel.of(item.matchKind)?.let { label ->
            Text(
                text = stringResource(label.text),
                color = ArtVennDesign.colors.getValue("text-secondary"),
                style = ArtVennDesign.type("caption"),
                modifier = Modifier.padding(bottom = ArtVennDesign.spacing.getValue(2)),
            )
        }
        CatalogRowCard(item, onOpen, openModifier = openModifier)
    }
}

/** The Web's `matchLabels`. */
private val SearchMatchLabel.text: Int
    get() = when (this) {
        SearchMatchLabel.TITLE_EXACT -> R.string.search_match_title_exact
        SearchMatchLabel.ALIAS_EXACT -> R.string.search_match_alias_exact
        SearchMatchLabel.NORMALIZED_EXACT -> R.string.search_match_normalized_exact
        SearchMatchLabel.TITLE_ALIAS_PARTIAL -> R.string.search_match_title_alias_partial
        SearchMatchLabel.STRUCTURED -> R.string.search_match_structured
        SearchMatchLabel.BODY -> R.string.search_match_body
    }

/**
 * The non-results states (`.empty`): the icon, the heading and the text, centred in the content
 * area; a status, or an alert for the invalid query and the failure, which offers 重试.
 */
@Composable
private fun SearchStateBlock(status: SearchStatus, onRetry: () -> Unit) {
    val colors = ArtVennDesign.colors
    val (icon, title, text) = when (status) {
        SearchStatus.IDLE -> Triple(ArtVennIcons.Search, R.string.search_idle_title, R.string.search_idle_text)
        SearchStatus.LOADING -> Triple(ArtVennIcons.Search, R.string.search_loading_title, null)
        SearchStatus.EMPTY -> Triple(EmptyGlyph, R.string.search_empty_title, R.string.search_empty_text)
        SearchStatus.INVALID_QUERY -> Triple(ArtVennIcons.Search, R.string.search_invalid_title, R.string.search_invalid_text)
        SearchStatus.ERROR, SearchStatus.RESULTS -> Triple(ArtVennIcons.Error, R.string.search_error_title, R.string.search_error_text)
    }
    val alert = status == SearchStatus.ERROR || status == SearchStatus.INVALID_QUERY
    // clamp(23px, 5vw, 30px) of the window width.
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp().value }
    val titleSize = (windowWidth * STATE_TITLE_VW).coerceIn(StateTitleMin, StateTitleMax).sp
    val top = ArtVennDesign.spacing.getValue(6)
    val side = ArtVennDesign.spacing.getValue(5)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val minHeight = (maxHeight - top).coerceAtLeast(StateMinHeight)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = side, end = side, top = top),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = minHeight)
                    .semantics { liveRegion = if (alert) LiveRegionMode.Assertive else LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3), Alignment.CenterVertically),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.getValue("text-secondary"),
                    modifier = Modifier.padding(bottom = ArtVennDesign.spacing.getValue(4)).size(StateIcon),
                )
                Text(
                    text = stringResource(title),
                    color = colors.getValue("text-primary"),
                    style = ArtVennDesign.type("body").copy(fontSize = titleSize, fontWeight = FontWeight.Medium, lineHeight = 1.3.em),
                    textAlign = TextAlign.Center,
                )
                if (text != null) {
                    Text(
                        text = stringResource(text),
                        color = colors.getValue("text-secondary"),
                        style = ArtVennDesign.type("body").copy(lineHeight = 1.6.em),
                        textAlign = TextAlign.Center,
                    )
                }
                if (status == SearchStatus.ERROR) RetryButton(onRetry)
            }
        }
    }
}

@Composable
private fun RetryButton(onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = RetryMinHeight)
            .clip(CircleShape)
            .background(colors.getValue("background-surface"))
            .border(1.dp, colors.getValue("border-subtle"), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = ArtVennDesign.spacing.getValue(5), vertical = ArtVennDesign.spacing.getValue(2)),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = stringResource(R.string.retry), color = colors.getValue("text-primary"), style = ArtVennDesign.type("body"))
    }
}

/**
 * The composer pinned at the bottom (above the keyboard: the layer pads the IME inset): the pill
 * with 提交搜索 and the keyword field, and 关闭搜索 beside it. No clear control (Owner r3). The IME
 * action is 搜索; the IME action and 提交搜索 both submit.
 */
@Composable
private fun SearchComposer(
    field: TextFieldState,
    fieldFocus: FocusRequester,
    onSubmit: () -> Unit,
    onClose: () -> Unit,
    onFieldFocus: (Boolean) -> Unit,
) {
    val colors = ArtVennDesign.colors
    val glass = composerGlass(rememberGlassMode())
    val gap = ArtVennDesign.spacing.getValue(3)
    var focused by remember { mutableStateOf(false) }
    val fieldLabel = stringResource(R.string.search_field_label)
    val submitLabel = stringResource(R.string.search_submit)
    val closeLabel = stringResource(R.string.search_close)
    val textStyle = ArtVennDesign.type("input").copy(fontSize = InputFontSize, color = colors.getValue("text-primary"))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier.widthIn(max = ComposerMaxWidth).fillMaxWidth().padding(gap),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = PillMinHeight)
                    .background(glass.background, CircleShape)
                    .border(1.dp, if (focused) glass.focusBorder else glass.border, CircleShape)
                    .padding(horizontal = PillInlinePadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(SubmitTarget)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onSubmit)
                        .semantics { contentDescription = submitLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(ArtVennIcons.Search, contentDescription = null, tint = colors.getValue("text-primary"), modifier = Modifier.size(SubmitIcon))
                }
                BasicTextField(
                    state = field,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = textStyle,
                    cursorBrush = SolidColor(colors.getValue("text-primary")),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Search,
                    ),
                    onKeyboardAction = { onSubmit() },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = InputMinHeight)
                        .focusRequester(fieldFocus)
                        .onFocusChanged {
                            focused = it.isFocused
                            onFieldFocus(it.isFocused)
                        }
                        .semantics { contentDescription = fieldLabel }
                        .testTag(SEARCH_FIELD_TAG),
                    decorator = { inner ->
                        Box(Modifier.fillMaxWidth().heightIn(min = InputMinHeight), contentAlignment = Alignment.CenterStart) {
                            if (field.text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.search_placeholder),
                                    color = colors.getValue("text-secondary"),
                                    style = textStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
            }
            Box(
                modifier = Modifier
                    .size(CloseSize)
                    .clip(CircleShape)
                    .background(glass.background)
                    .border(1.dp, glass.border, CircleShape)
                    .clickable(role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = closeLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(CloseGlyph, contentDescription = null, tint = colors.getValue("text-primary"), modifier = Modifier.size(CloseIcon))
            }
        }
    }
}

/** The composer's functional glass over the opaque page: the regular tint, or the opaque tiers. */
private class ComposerGlass(val background: Color, val border: Color, val focusBorder: Color)

@Composable
private fun composerGlass(mode: GlassMode): ComposerGlass {
    val colors = ArtVennDesign.colors
    return when (mode) {
        GlassMode.BLUR -> ComposerGlass(ArtVennDesign.glassColors.getValue("regular-background"), colors.getValue("border-subtle"), colors.getValue("border-strong"))
        GlassMode.FALLBACK -> ComposerGlass(ArtVennDesign.opaqueGlassFallback, colors.getValue("border-subtle"), colors.getValue("border-strong"))
        GlassMode.HIGH_CONTRAST -> ComposerGlass(ArtVennDesign.surfaces.getValue("elevated"), colors.getValue("border-strong"), colors.getValue("border-strong"))
    }
}

// packages/ui/src/assets/icons/close.svg: one stroke, width 1.8, round caps.
private val CloseGlyph: ImageVector by lazy {
    ImageVector.Builder(name = "close", defaultWidth = CloseIcon, defaultHeight = CloseIcon, viewportWidth = 24f, viewportHeight = 24f)
        .apply {
            addPath(
                pathData = addPathNodes("m5.5 5.5 13 13m0-13-13 13"),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
            )
        }
        .build()
}

// packages/ui/src/assets/icons/empty.svg: one stroke, width 1.6, round caps and joins.
private val EmptyGlyph: ImageVector by lazy {
    ImageVector.Builder(name = "empty", defaultWidth = StateIcon, defaultHeight = StateIcon, viewportWidth = 24f, viewportHeight = 24f)
        .apply {
            addPath(
                pathData = addPathNodes("M5 5.5h14v13H5v-13Zm3 4h8M8 13h5"),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        .build()
}
