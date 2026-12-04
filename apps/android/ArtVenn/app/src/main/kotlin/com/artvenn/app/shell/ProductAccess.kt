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
import com.artvenn.app.data.SessionReset
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.signin.SignInLayer
import com.artvenn.model.ProductAccess
import com.artvenn.model.ProductAccessStanding
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.IdentityChecks
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.SignOutCurrentResult
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import kotlinx.coroutines.launch
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.ProductAccessState
import com.artvenn.reading.ProductAccessView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The notice's test tag (the Web's `data-product-access`). */
const val PRODUCT_ACCESS_NOTICE_TAG: String = "product-access-notice"

/** The product until a refusal creates the gate. */
private val ProductShown: StateFlow<ProductAccessView> = MutableStateFlow(ProductAccessView())
private val NoAnswer: StateFlow<ProductAccess?> = MutableStateFlow(null)
private val NoResets: StateFlow<SessionReset?> = MutableStateFlow(null)
private val GuestIdentity: StateFlow<IdentityState> = MutableStateFlow(IdentityChecks.initial(null, null))

/** What the access notices need of the session (A2b B17): the current account and its sign-out. */
interface AccessSession {
    val identity: StateFlow<IdentityState>

    /** The asserted sign-out of the current account (ruling 7). */
    suspend fun signOut(assertedAccountId: String?): SignOutCurrentResult
}

/** The app's [AccessSession] on its session transport, created when a notice first needs it. */
fun AccessSession(graph: AppGraph): AccessSession = object : AccessSession {
    override val identity: StateFlow<IdentityState> get() = graph.sessionTransportHandle.value.identity

    override suspend fun signOut(assertedAccountId: String?): SignOutCurrentResult =
        graph.sessionTransportHandle.value.signOutCurrent(assertedAccountId)
}

/** The 退出登录 of the `restricted` notice (product-access-actions.tsx `ProductAccessSignOut`). */
enum class AccessSignOut {
    IDLE,
    BUSY,

    /** 退出未能确认，请重试。 */
    FAILED,

    /** 当前账户已变化，请返回后再退出。 (ruling 28: an assertion mismatch) */
    MISMATCH,
}

/**
 * The closed-beta notice's session parts (B17): [restricted] shows the account line (when the
 * held account was named: [account], its stored or last confirmed profile, kept through a
 * re-check) and 退出登录; otherwise 登录 shows.
 */
@Immutable
data class AccessNoticeSession(
    val restricted: Boolean = false,
    val account: AccountProfile? = null,
    val signOut: AccessSignOut = AccessSignOut.IDLE,
)

/**
 * The product, or the product access notice in its place (N16, r6 ruling 10, A2b B17), bound to
 * the app's gate. Until a read is refused with 401 or 403 there is no gate and nothing is asked
 * (P5). Each session reset ([resets], ruling 4) rebuilds the product from nothing, as a reload
 * does. With a session, `restricted` offers 退出登录 (asserted, then the access is asked again)
 * and `sign_in_required` offers 登录, whose sign-in layer opens over the notice ([shell]).
 */
@Composable
fun ProductAccessRoute(
    gates: StateFlow<ProductAccessGate?>,
    resets: StateFlow<SessionReset?> = NoResets,
    session: AccessSession? = null,
    shell: ShellViewModel? = null,
    product: @Composable () -> Unit,
) {
    val gate by gates.collectAsStateWithLifecycle()
    val views = remember(gate) { gate?.view ?: ProductShown }
    val view by views.collectAsStateWithLifecycle()
    val answers = remember(gate) { gate?.answer ?: NoAnswer }
    val answer by answers.collectAsStateWithLifecycle()
    val reset by resets.collectAsStateWithLifecycle()
    val noticeShown = view.state != ProductAccessState.PUBLIC
    // The session is read only once a notice needs it (nothing more at launch, P5).
    val identities = remember(session, noticeShown) { if (noticeShown) session?.identity ?: GuestIdentity else GuestIdentity }
    val identity by identities.collectAsStateWithLifecycle()
    val shellStates = remember(shell) { shell?.state ?: MutableStateFlow(ShellState()) }
    val shellState by shellStates.collectAsStateWithLifecycle()
    var signOut by remember { mutableStateOf(AccessSignOut.IDLE) }
    val coroutines = rememberCoroutineScope()
    val restricted = answer?.access == ProductAccessStanding.RESTRICTED && identity.accountId != null
    LaunchedEffect(restricted) { if (!restricted) signOut = AccessSignOut.IDLE }
    // The held account as last named (ruling 2 keeps its profile through a re-check or an
    // unanswered one): the account line and the sign-out's assertion (ruling 7). Null only when
    // the account was never named.
    val named = namedAccount(identity)
    val notice = AccessNoticeSession(
        restricted = restricted,
        account = named,
        signOut = signOut,
    )
    ProductAccessFrame(
        view = view,
        onRetry = { gate?.retry() },
        resets = reset?.generation ?: 0,
        notice = notice,
        onSignIn = { shell?.dispatch(ShellAction.OpenSignInFromNotice) },
        onSignOut = {
            if (signOut != AccessSignOut.BUSY && session != null) {
                signOut = AccessSignOut.BUSY
                val asserted = named?.id
                coroutines.launch {
                    signOut = when (session.signOut(asserted)) {
                        SignOutCurrentResult.SIGNED_OUT -> AccessSignOut.IDLE
                        SignOutCurrentResult.MISMATCH -> AccessSignOut.MISMATCH
                        SignOutCurrentResult.FAILED -> AccessSignOut.FAILED
                    }
                }
            }
        },
        overNotice = (shellState.topLayer as? ShellLayer.SignIn)?.let { layer ->
            { SignInLayer(layer, onAction = { action -> shell?.dispatch(action) }) }
        },
        product = product,
    )
}

/**
 * The held current account's profile as last named: the stored public profile before the first
 * check, then the last confirmed one, kept while a check runs or goes unanswered (ruling 2). Null
 * for a guest and for an account that was never named (ruling 7's only unasserted notice case).
 */
internal fun namedAccount(identity: IdentityState): AccountProfile? {
    val accountId = identity.accountId ?: return null
    return identity.profile?.takeIf { it.id == accountId }
}

/**
 * Shows [product] while access is granted (always in public mode) and the notice otherwise, as
 * the Web renders the notice instead of the product: nothing of the product is composed or read
 * under a notice. Each reload ([ProductAccessView.reloads], a changed answer) rebuilds the product
 * from nothing, as the Web's full reload does: its composition state is dropped and its ViewModels
 * live in a store of that reload only (the shell's own state, like the Web's address, stays).
 */
@Composable
internal fun ProductAccessFrame(
    view: ProductAccessView,
    onRetry: () -> Unit,
    resets: Int = 0,
    notice: AccessNoticeSession = AccessNoticeSession(),
    onSignIn: () -> Unit = {},
    onSignOut: () -> Unit = {},
    overNotice: (@Composable () -> Unit)? = null,
    product: @Composable () -> Unit,
) {
    val stores: ProductViewModelStores = viewModel()
    // Access reloads and session resets each rebuild the product (both only grow).
    val generation = view.reloads + resets
    // After the previous product left composition, its ViewModels are cleared.
    LaunchedEffect(generation) { stores.retain(generation) }
    if (view.state == ProductAccessState.PUBLIC) {
        key(generation) {
            CompositionLocalProvider(LocalViewModelStoreOwner provides stores.ownerFor(generation)) {
                product()
            }
        }
    } else {
        Box(Modifier.fillMaxSize()) {
            ProductAccessNotice(view.state, onRetry, notice = notice, onSignIn = onSignIn, onSignOut = onSignOut)
            if (overNotice != null) {
                // The sign-in layer over the notice keeps its ViewModels in this generation's store.
                CompositionLocalProvider(LocalViewModelStoreOwner provides stores.ownerFor(generation)) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(ArtVennDesign.colors.getValue("background-page"))
                            .windowInsetsPadding(WindowInsets.safeDrawing),
                    ) { overNotice() }
                }
            }
        }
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

// .account: 0.875rem, line height 1.6, the name (strong) 600; .error the same size.
private val AccountSize = 14.sp
private const val ACCOUNT_LINE_HEIGHT = 1.6f
private const val ACCOUNT_NAME_WEIGHT = 600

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
 * Closed beta shows 网站施工中 with 登录 (`sign_in_required`), or, for a held account that is not
 * admitted (`restricted`, A2b B17), with the 当前账号 line (when the account was named) and
 * 退出登录 only; unavailable shows 暂时无法访问 with 重试.
 */
@Composable
internal fun ProductAccessNotice(
    state: ProductAccessState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    notice: AccessNoticeSession = AccessNoticeSession(),
    onSignIn: () -> Unit = {},
    onSignOut: () -> Unit = {},
) {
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
                val account = notice.account
                if (!unavailable && notice.restricted && account != null) AccountLine(account)
                Spacer(Modifier.height(spacing.getValue(7)))
                when {
                    unavailable -> NoticeAction(stringResource(R.string.retry), onRetry)
                    notice.restricted -> {
                        val error = when (notice.signOut) {
                            AccessSignOut.FAILED -> stringResource(R.string.access_sign_out_failed)
                            AccessSignOut.MISMATCH -> stringResource(R.string.access_sign_out_mismatch)
                            else -> null
                        }
                        if (error != null) {
                            Text(
                                text = error,
                                color = colors.getValue("error"),
                                style = ArtVennDesign.type("body-small").copy(fontSize = AccountSize, lineHeight = ACCOUNT_LINE_HEIGHT.em),
                                modifier = Modifier
                                    .padding(bottom = spacing.getValue(4))
                                    .semantics { liveRegion = LiveRegionMode.Assertive },
                            )
                        }
                        NoticeAction(
                            label = stringResource(R.string.access_sign_out),
                            onClick = onSignOut,
                            enabled = notice.signOut != AccessSignOut.BUSY,
                        )
                    }
                    else -> NoticeAction(stringResource(R.string.access_sign_in), onSignIn, primary = true)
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
 * 「当前账号：<strong>{displayName}</strong>（@{handle}）」 (`.account`): label-size text in
 * text-secondary on background-muted, radius lg, padded space-4 by space-5, the name 600 in
 * text-primary.
 */
@Composable
private fun AccountLine(account: AccountProfile) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val prefix = stringResource(R.string.access_account_prefix)
    val handle = stringResource(R.string.access_account_handle, account.handle)
    val primary = colors.getValue("text-primary")
    val text = remember(prefix, handle, account.displayName, primary) {
        buildAnnotatedString {
            append(prefix)
            withStyle(SpanStyle(color = primary, fontWeight = FontWeight(ACCOUNT_NAME_WEIGHT))) { append(account.displayName) }
            append(handle)
        }
    }
    Text(
        text = text,
        color = colors.getValue("text-secondary"),
        style = ArtVennDesign.type("body-small").copy(fontSize = AccountSize, lineHeight = ACCOUNT_LINE_HEIGHT.em),
        modifier = Modifier
            .padding(top = spacing.getValue(5))
            .fillMaxWidth()
            .background(colors.getValue("background-muted"), RoundedCornerShape(ArtVennDesign.radii.getValue("lg")))
            .padding(horizontal = spacing.getValue(5), vertical = spacing.getValue(4)),
    )
}

/**
 * The notice's action (`Button` size lg with `.action`): full width, at least 52 dp tall, a pill,
 * the label in the button type at 1rem. Secondary (重试, 退出登录): the surface color with the default
 * border; primary (登录): seal-red with the inverse text. Disabled while busy.
 */
@Composable
private fun NoticeAction(label: String, onClick: () -> Unit, primary: Boolean = false, enabled: Boolean = true) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = ActionMinHeight)
            .clip(shape)
            .background(colors.getValue(if (primary) "seal-red" else "background-surface"), shape)
            .border(BorderWidth, if (primary) Color.Transparent else colors.getValue("border-default"), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = ArtVennDesign.spacing.getValue(7)),
    ) {
        Text(
            text = label,
            color = colors.getValue(if (primary) "text-inverse" else "text-primary"),
            style = ArtVennDesign.type("button").copy(fontSize = ArtVennDesign.type("body").fontSize),
            textAlign = TextAlign.Center,
        )
    }
}
