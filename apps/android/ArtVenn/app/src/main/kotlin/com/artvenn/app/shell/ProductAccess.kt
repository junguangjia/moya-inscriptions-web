package com.artvenn.app.shell

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.artvenn.app.R
import com.artvenn.app.data.ProductAccessGate
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.ProductAccessState
import com.artvenn.reading.ProductAccessView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The notice's test tag (the Web's `data-product-access`). */
const val PRODUCT_ACCESS_NOTICE_TAG: String = "product-access-notice"

/** The product until a refusal creates the gate. */
private val ProductShown: StateFlow<ProductAccessView> = MutableStateFlow(ProductAccessView())

/**
 * The product, or the product access notice in its place (N16, r6 ruling 10), bound to the app's
 * gate. Until a read is refused with 401 or 403 there is no gate and nothing is asked (P5).
 */
@Composable
fun ProductAccessRoute(gates: StateFlow<ProductAccessGate?>, product: @Composable () -> Unit) {
    val gate by gates.collectAsStateWithLifecycle()
    val views = remember(gate) { gate?.view ?: ProductShown }
    val view by views.collectAsStateWithLifecycle()
    ProductAccessFrame(view, onRetry = { gate?.retry() }, product = product)
}

/**
 * Shows [product] while access is granted (always in public mode) and the notice otherwise, as
 * the Web renders the notice instead of the product: nothing of the product is composed or read
 * under a notice. Each reload ([ProductAccessView.reloads], a changed answer) rebuilds the product
 * from nothing, as the Web's full reload does: its composition state is dropped and its ViewModels
 * live in a store of that reload only (the shell's own state, like the Web's address, stays).
 */
@Composable
internal fun ProductAccessFrame(view: ProductAccessView, onRetry: () -> Unit, product: @Composable () -> Unit) {
    val stores: ProductViewModelStores = viewModel()
    val generation = view.reloads
    // After the previous product left composition, its ViewModels are cleared.
    LaunchedEffect(generation) { stores.retain(generation) }
    if (view.state == ProductAccessState.PUBLIC) {
        key(generation) {
            CompositionLocalProvider(LocalViewModelStoreOwner provides stores.ownerFor(generation)) {
                product()
            }
        }
    } else {
        ProductAccessNotice(view.state, onRetry)
    }
}

/** The ViewModel store of the product's current reload, kept across configuration changes by the activity. */
internal class ProductViewModelStores : ViewModel() {
    private val owners = HashMap<Int, ViewModelStoreOwner>()

    /** The store of the product as built for [generation]. */
    fun ownerFor(generation: Int): ViewModelStoreOwner = owners.getOrPut(generation) {
        val store = ViewModelStore()
        object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = store
        }
    }

    /** The store of the product shown now (tests read it), or null before the product composed. */
    internal val current: ViewModelStoreOwner? get() = owners.maxByOrNull { it.key }?.value

    /** Clears every store but [generation]'s. */
    fun retain(generation: Int) {
        val earlier = owners.keys - generation
        earlier.forEach { owners.remove(it)?.viewModelStore?.clear() }
    }

    override fun onCleared() {
        owners.values.forEach { it.viewModelStore.clear() }
        owners.clear()
    }
}

// apps/web/features/product-access/product-access-notice.module.css (1 px = 1 dp):
// .panel max-width 24rem, top margin 44 px (the sign-in flow's navigation row) + space-7;
// .logo 3.5rem wide; .action min-height 52 px; h1 1.75rem (the page-title size), weight 500,
// line height 1.35; .description 0.9375rem, line height 1.7; .brandName letter spacing 0.025em.
private val PanelMaxWidth = 384.dp
private val NavigationRowHeight = 44.dp
private val ActionMinHeight = 52.dp
private val BorderWidth = 1.dp
private const val TITLE_WEIGHT = 500
private const val TITLE_LINE_HEIGHT = 1.35f
private const val TEXT_LINE_HEIGHT = 1.7f
private val TextSize = 15.sp
private const val WORDMARK_TRACKING = 0.025f

// The brand mark is the launcher's adaptive icon foreground (generated from yoyi-logo.svg, the
// splash's mark): in its 108 dp viewport the logo's own box (viewBox 297 411 658 426) spans
// 60 x 38.84 dp from (24, 34.58). Shown 56 dp wide (.logo), the drawable is scaled by 56/60.
private const val MARK_SCALE = 56f / 60f
private val MarkSize = 56.dp
private val MarkHeight = (38.84f * MARK_SCALE).dp
private val MarkDrawable = (108f * MARK_SCALE).dp
private val MarkOffsetX = (-24f * MARK_SCALE).dp
private val MarkOffsetY = (-34.58f * MARK_SCALE).dp

/**
 * The notice (product-access-notice.tsx): the brand, the title and one line, and the way forward.
 * Closed beta shows 网站施工中 without its 登录 action (A2a has no sign-in, ruling 10); unavailable
 * shows 暂时无法访问 with 重试.
 */
@Composable
internal fun ProductAccessNotice(state: ProductAccessState, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val unavailable = state == ProductAccessState.UNAVAILABLE
    val title = stringResource(if (unavailable) R.string.access_unavailable_title else R.string.access_closed_beta_title)
    val text = stringResource(if (unavailable) R.string.access_unavailable_text else R.string.access_closed_beta_text)
    Box(
        modifier
            .fillMaxSize()
            .background(colors.getValue("background-page"))
            .testTag(PRODUCT_ACCESS_NOTICE_TAG)
            .semantics { paneTitle = title },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(start = spacing.getValue(5), end = spacing.getValue(5), top = spacing.getValue(5), bottom = spacing.getValue(9)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier
                    .widthIn(max = PanelMaxWidth)
                    .fillMaxWidth()
                    .padding(top = NavigationRowHeight + spacing.getValue(7)),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.getValue(4)),
                    modifier = Modifier.padding(bottom = spacing.getValue(6)),
                ) {
                    BrandMark()
                    Wordmark()
                }
                Text(
                    text = title,
                    color = colors.getValue("text-primary"),
                    style = ArtVennDesign.type("page-title", editorial = true).copy(
                        fontWeight = FontWeight(TITLE_WEIGHT),
                        lineHeight = TITLE_LINE_HEIGHT.em,
                        letterSpacing = 0.em,
                    ),
                    modifier = Modifier
                        .padding(bottom = spacing.getValue(4))
                        .semantics { heading() },
                )
                Text(
                    text = text,
                    color = colors.getValue("text-secondary"),
                    style = ArtVennDesign.type("body").copy(fontSize = TextSize, lineHeight = TEXT_LINE_HEIGHT.em),
                )
                if (unavailable) {
                    Spacer(Modifier.height(spacing.getValue(7)))
                    NoticeAction(stringResource(R.string.retry), onRetry)
                }
            }
        }
    }
}

/** The logo (aria-hidden on the Web): decoration only. Shared with the sign-in layer's brand row. */
@Composable
internal fun BrandMark() {
    Box(Modifier.size(MarkSize, MarkHeight).clipToBounds()) {
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .offset(MarkOffsetX, MarkOffsetY)
                .requiredSize(MarkDrawable),
        )
    }
}

/**
 * The 由于艺 wordmark (`.yoyi-wordmark`, brand.css): wordmark ink on the wordmark surface, radius
 * 0.2em, padding 0.05em 0.15em, engraved by the recess highlight (Compose draws one text shadow,
 * so the recess shadow is left out).
 */
@Composable
internal fun Wordmark() {
    val colors = ArtVennDesign.colors
    val style = ArtVennDesign.type("body", editorial = true)
    val em = style.fontSize.value
    Text(
        text = stringResource(R.string.access_wordmark),
        style = style.copy(
            color = colors.getValue("brand-wordmark-ink"),
            letterSpacing = WORDMARK_TRACKING.em,
            lineHeight = 1.em,
            shadow = Shadow(colors.getValue("brand-recess-highlight"), Offset(0.7f, 0.7f)),
        ),
        modifier = Modifier
            .background(colors.getValue("brand-wordmark-surface"), RoundedCornerShape((0.2f * em).dp))
            .padding(horizontal = (0.15f * em).dp, vertical = (0.05f * em).dp),
    )
}

/**
 * The notice's action (`Button` secondary, size lg, with `.action`): full width, at least 52 dp
 * tall, a pill in the surface color with the default border, the label in the button type at 1rem.
 */
@Composable
private fun NoticeAction(label: String, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = ActionMinHeight)
            .clip(shape)
            .background(colors.getValue("background-surface"), shape)
            .border(BorderWidth, colors.getValue("border-default"), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = ArtVennDesign.spacing.getValue(7)),
    ) {
        Text(
            text = label,
            color = colors.getValue("text-primary"),
            style = ArtVennDesign.type("button").copy(fontSize = ArtVennDesign.type("body").fontSize),
            textAlign = TextAlign.Center,
        )
    }
}
