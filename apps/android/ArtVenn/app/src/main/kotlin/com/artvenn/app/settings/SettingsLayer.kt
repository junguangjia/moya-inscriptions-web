package com.artvenn.app.settings

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.article.ArticleEditorEntry
import com.artvenn.app.article.LocalArticleEditorAccess
import com.artvenn.app.data.AccountSettingsSources
import com.artvenn.app.data.LocalProfileMediaSources
import com.artvenn.app.data.ProfileMediaSources
import com.artvenn.app.data.SettingsSources
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.messages.LocalSupportSources
import com.artvenn.app.shell.SettingsChild
import com.artvenn.app.shell.SupportDestination
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.isArtVennTabletWindow
import com.artvenn.designsystem.MotionDuration
import com.artvenn.designsystem.MotionEasing
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.FactorAction

// The Settings frame (M07): apps/web/features/authors/author-dialog.tsx and
// apps/web/features/settings/settings-view.module.css (1 px = 1 dp). The header: min-height 60 px,
// padding 8 px (top, bottom) and 12 px (sides), a 1 px border-subtle rule below, the surface
// background, the 44 px back control (48 dp target here) and the centred title balanced by the
// control's width. The scroller: padding 24 px top, 16 px sides, 32 px bottom; content at most
// 560 px wide.
private val HeaderMinHeight = 60.dp
private val BackTarget = 44.dp
private val BackIcon = 24.dp
private val Rule = 1.dp
private val ContentMaxWidth = 560.dp

/** The Settings reads, as a lazy handle: nothing is built until Settings opens. */
val LocalSettingsSources = staticCompositionLocalOf<Lazy<SettingsSources>?> { null }

/**
 * The account part of Settings (A2b B28), as a lazy handle; null where no session exists (the
 * root then shows the device rows only).
 */
val LocalAccountSettingsSources = staticCompositionLocalOf<Lazy<AccountSettingsSources>?> { null }

internal const val SETTINGS_SCROLLER_TAG = "settings-scroller"

/** The test tag of the 外观 row, which the benchmark journeys use to switch the feed layout. */
internal const val SETTINGS_DISPLAY_TAG = "settings-display"

/** The test tag of a 首页布局 choice: `feed-layout-single` (书法模式) or `feed-layout-double` (正常模式). */
internal fun feedLayoutTag(layout: FeedLayout): String = "feed-layout-${layout.wireValue}"

/** The test tag of the page container (the right swipe's surface). */
internal const val SETTINGS_PAGE_TAG = "settings-page"

/** What the account pages ask of the shell. */
internal class AccountActions(
    val onSignIn: () -> Unit = {},
    val onAdd: () -> Unit = {},
    val onBeginFactor: (FactorAction, AuthChannel) -> Unit = { _, _ -> },
    val onSignOut: () -> Unit = {},
)

/** A `window.confirm` of Settings (ruling 18). */
private enum class Discard { CLOSE, SIGN_OUT, EDIT, LEAVE_EDITOR }

/**
 * The Settings layer of [layer] (M06, M07, A2b B28): its ViewModels live in the layer's own store,
 * so they survive rotation and are cleared when Settings closes. The header's 返回, the right
 * swipe and system or predictive back step to the parent page, then close Settings, except:
 * nothing moves while Settings is blocked (a write runs); Back from a factor flow cancels it
 * first; closing from the root with unsaved changes asks 更改尚未保存，放弃这些更改？. [top] is
 * false while the sign-in layer covers Settings, which then handles Back itself.
 */
@Composable
internal fun SettingsLayer(layer: ShellLayer.Settings, onAction: (ShellAction) -> Unit, top: Boolean = true) {
    val sources = LocalSettingsSources.current
    val accountSources = LocalAccountSettingsSources.current
    val profileSources = LocalProfileMediaSources.current
    val support = LocalSupportSources.current
    val owner = LocalViewModelStoreOwner.current
    val child = layer.child
    val model = sources?.let { settingsViewModel(it, owner) }
    val state = model?.state?.collectAsStateWithLifecycle()?.value ?: SettingsUiState()
    val accountModel = accountSources?.let { accountSettingsViewModel(it, owner) }
    val account = accountModel?.state?.collectAsStateWithLifecycle()?.value
    val editorModel = profileSources?.let { profileEditorViewModel(it, owner, accountModel) }
    val editor = editorModel?.state?.collectAsStateWithLifecycle()?.value
    var discard by remember { mutableStateOf<Discard?>(null) }
    // 编辑信息 with unsaved 列表隐私 asks first (profile-settings.tsx `requestEdit`).
    val openChild = remember(onAction, accountModel) {
        { next: SettingsChild ->
            if (next == SettingsChild.EDIT_PROFILE && accountModel?.state?.value?.dirty == true) {
                discard = Discard.EDIT
            } else {
                onAction(ShellAction.OpenSettingsChild(next))
            }
        }
    }
    // The editor opens on the owner's profile; leaving it drops its draft.
    val ownerProfile = account?.access?.owner
    LaunchedEffect(child, ownerProfile?.id) {
        if (child == SettingsChild.EDIT_PROFILE) ownerProfile?.let { editorModel?.open(it) } else editorModel?.close()
    }

    LaunchedEffect(child) {
        // The root's own state (the expanded editor) does not outlive a visit to a child view.
        if (child != null) model?.collapseInterestEditor()
        accountModel?.onPageShown(child)
    }
    // A factor page without a flow (cancelled, completed, or restored after process death) shows
    // 账号与安全, as the Web restores factor as security.
    val flowOpen = account?.security?.flow != null
    val securityBusy = account?.security?.busy == true
    LaunchedEffect(child, flowOpen, securityBusy) {
        if (child == SettingsChild.FACTOR && !flowOpen && !securityBusy) onAction(ShellAction.Back)
    }
    // The account changed: an account's private page returns to the root (the account-scoped reset).
    val rootRequested = account?.rootRequested == true
    LaunchedEffect(rootRequested) {
        if (!rootRequested) return@LaunchedEffect
        if (child != null && child != SettingsChild.DISPLAY && child != SettingsChild.ACCOUNTS) onAction(ShellAction.ShowSettingsRoot)
        accountModel.rootHandled()
    }

    val requestBack: () -> Unit = {
        val now = accountModel?.state?.value
        when {
            now?.blocked == true -> Unit
            child == SettingsChild.FACTOR -> if (accountModel?.cancelFlow() != false) onAction(ShellAction.Back)
            child == SettingsChild.EDIT_PROFILE && editorModel?.state?.value?.dirty == true -> discard = Discard.LEAVE_EDITOR
            child == null && now?.dirty == true -> discard = Discard.CLOSE
            else -> onAction(ShellAction.Back)
        }
    }
    BackHandler(enabled = top, onBack = requestBack)

    val actions = remember(onAction, accountModel) {
        AccountActions(
            onSignIn = { onAction(ShellAction.OpenSignIn()) },
            onAdd = { onAction(ShellAction.OpenSignIn(addAccount = true)) },
            onBeginFactor = { action, channel ->
                if (accountModel?.beginFactor(action, channel) == true) onAction(ShellAction.OpenSettingsChild(SettingsChild.FACTOR))
            },
            onSignOut = {
                if (accountModel?.state?.value?.dirty == true) discard = Discard.SIGN_OUT else accountModel?.signOut()
            },
        )
    }
    SettingsScreen(
        child = child,
        storageActive = top,
        onDrafts = if (account?.access?.ownProfile == true && com.artvenn.app.publishing.LocalPublishingSources.current != null) {
            { onAction(ShellAction.OpenPublishing()) }
        } else null,
        state = state,
        intents = model ?: NoSettingsIntents,
        onBack = requestBack,
        onOpenChild = openChild,
        account = account,
        accountIntents = accountModel ?: NoAccountIntents,
        accountActions = actions,
        editor = editor,
        editorIntents = editorModel ?: NoEditorIntents,
        onOpenSupport = support?.let { { target -> onAction(ShellAction.OpenSupport(target)) } },
        onArticleConnections = LocalArticleEditorAccess.current?.let {
            { onAction(ShellAction.OpenArticleAuthoring(ArticleEditorEntry.CONNECTIONS)) }
        },
    )
    when (discard) {
        Discard.CLOSE -> SettingsConfirmDialog(
            text = stringResource(R.string.settings_discard_changes),
            onDismiss = { discard = null },
            onConfirm = {
                discard = null
                onAction(ShellAction.Back)
            },
        )
        Discard.SIGN_OUT -> SettingsConfirmDialog(
            text = stringResource(R.string.settings_discard_and_sign_out),
            onDismiss = { discard = null },
            onConfirm = {
                discard = null
                accountModel?.signOut()
            },
        )
        Discard.EDIT -> SettingsConfirmDialog(
            text = stringResource(R.string.settings_discard_changes),
            onDismiss = { discard = null },
            onConfirm = {
                discard = null
                accountModel?.discardPrivacy()
                onAction(ShellAction.OpenSettingsChild(SettingsChild.EDIT_PROFILE))
            },
        )
        Discard.LEAVE_EDITOR -> SettingsConfirmDialog(
            text = stringResource(R.string.settings_discard_changes),
            onDismiss = { discard = null },
            onConfirm = {
                discard = null
                onAction(ShellAction.Back)
            },
        )
        null -> Unit
    }
}

private object NoSettingsIntents : SettingsIntents

private object NoEditorIntents : ProfileEditorIntents

@Composable
private fun profileEditorViewModel(
    sources: Lazy<ProfileMediaSources>,
    owner: ViewModelStoreOwner?,
    account: AccountSettingsViewModel?,
): ProfileEditorViewModel {
    val factory = remember(sources, account) {
        viewModelFactory { initializer { ProfileEditorViewModel(sources.value, onSaved = { account?.refreshOwner() }) } }
    }
    return if (owner != null) viewModel(viewModelStoreOwner = owner, factory = factory) else viewModel(factory = factory)
}

private object NoAccountIntents : AccountSettingsIntents

@Composable
private fun settingsViewModel(sources: Lazy<SettingsSources>, owner: ViewModelStoreOwner?): SettingsViewModel {
    val factory = remember(sources) { viewModelFactory { initializer { SettingsViewModel(sources.value) } } }
    return if (owner != null) viewModel(viewModelStoreOwner = owner, factory = factory) else viewModel(factory = factory)
}

@Composable
private fun accountSettingsViewModel(sources: Lazy<AccountSettingsSources>, owner: ViewModelStoreOwner?): AccountSettingsViewModel {
    val factory = remember(sources) { viewModelFactory { initializer { AccountSettingsViewModel(sources.value) } } }
    return if (owner != null) viewModel(viewModelStoreOwner = owner, factory = factory) else viewModel(factory = factory)
}

/**
 * The stateless Settings screen: the header with the page title and 返回, and the page of
 * [child] (the root when null). Each page keeps its scroll position while another is shown, so
 * returning from a child restores the root where it was; a child opens where it was last left.
 */
@Composable
internal fun SettingsScreen(
    child: SettingsChild?,
    state: SettingsUiState,
    intents: SettingsIntents,
    onBack: () -> Unit,
    onOpenChild: (SettingsChild) -> Unit,
    openUrl: (String) -> Unit = rememberBrowserOpener(),
    account: AccountSettingsState? = null,
    accountIntents: AccountSettingsIntents = NoAccountIntents,
    accountActions: AccountActions = AccountActions(),
    editor: ProfileEditorState? = null,
    editorIntents: ProfileEditorIntents = NoEditorIntents,
    onOpenSupport: ((SupportDestination) -> Unit)? = null,
    onArticleConnections: (() -> Unit)? = null,
    onDrafts: (() -> Unit)? = null,
    storageActive: Boolean = true,
) {
    val title = when (child) {
        null -> stringResource(R.string.settings_title)
        SettingsChild.STORAGE -> stringResource(R.string.space_title)
        SettingsChild.DISPLAY -> stringResource(R.string.settings_display)
        SettingsChild.ACCOUNTS -> stringResource(R.string.settings_accounts)
        SettingsChild.PRIVACY -> stringResource(R.string.settings_privacy)
        SettingsChild.BLOCKS -> stringResource(R.string.settings_blocks)
        SettingsChild.SECURITY -> stringResource(R.string.settings_security)
        SettingsChild.FACTOR -> factorTitle(account?.security?.flow)
        SettingsChild.EDIT_PROFILE -> stringResource(R.string.profile_editor_title)
    }
    val pages = rememberSaveableStateHolder()
    val rowFocus = remember { SettingsChild.entries.associateWith { FocusRequester() } }
    var returningTo by rememberSaveable { mutableStateOf<SettingsChild?>(null) }
    LaunchedEffect(child) {
        if (child == null) {
            returningTo?.let { row ->
                // The root's clickable nodes attach as its retained page returns to the screen.
                withFrameNanos { }
                runCatching { rowFocus.getValue(row).requestFocus() }
            }
            returningTo = null
        }
    }
    val blocked = account?.blocked == true
    val guard = remember { SettingsSwipeGuard() }
    val swipe = rememberSettingsSwipeBack(enabled = !blocked, guard = guard, onBack = onBack)
    CompositionLocalProvider(LocalSettingsSwipeGuard provides guard) {
        Column(Modifier.fillMaxSize().background(ArtVennDesign.colors.getValue("background-page"))) {
            SettingsHeader(title, onBack, enabled = !blocked)
            Box(Modifier.weight(1f).fillMaxWidth().then(swipe).testTag(SETTINGS_PAGE_TAG)) {
                key(child) {
                    pages.SaveableStateProvider(child?.name ?: ROOT_PAGE) {
                        SettingsPage(Modifier.pageEntrance(rememberPageMotion(child))) {
                            if (account != null) OwnerProblem(account.access, accountIntents::retryAccount)
                            when (child) {
                                null -> SettingsRoot(
                                    state = state,
                                    intents = intents,
                                    onOpenChild = { next -> returningTo = next; onOpenChild(next) },
                                    openUrl = openUrl,
                                    account = account,
                                    onSignIn = accountActions.onSignIn,
                                    onRetryAccount = accountIntents::retryAccount,
                                    onOpenSupport = onOpenSupport,
                                    rowFocus = rowFocus,
                                )
                                SettingsChild.STORAGE -> StoragePage(onDrafts, storageActive)
                                SettingsChild.DISPLAY -> DisplaySettings(state.preferences, intents)
                                SettingsChild.ACCOUNTS -> if (account != null) AccountSwitcherPage(account, accountIntents, accountActions.onAdd)
                                SettingsChild.PRIVACY -> PrivatePage(account, accountActions, accountIntents) { PrivacyPage(it, accountIntents) }
                                SettingsChild.BLOCKS -> PrivatePage(account, accountActions, accountIntents) { BlocksPage(it, accountIntents) }
                                SettingsChild.EDIT_PROFILE -> PrivatePage(account, accountActions, accountIntents) {
                                    if (editor != null) ProfileEditorPage(editor, editorIntents)
                                }
                                SettingsChild.SECURITY, SettingsChild.FACTOR -> PrivatePage(account, accountActions, accountIntents) {
                                    if (child == SettingsChild.FACTOR && it.security.flow != null) {
                                        FactorPage(it, accountIntents)
                                    } else {
                                        SecurityOverview(
                                            it, accountIntents, accountActions.onBeginFactor, accountActions.onSignOut,
                                            onDelete = onOpenSupport?.let { open -> { open(SupportDestination.DELETE_ACCOUNT) } },
                                            onArticleConnections = onArticleConnections,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** An account's private page: its content for the owner, otherwise the guest block. */
@Composable
private fun PrivatePage(
    account: AccountSettingsState?,
    actions: AccountActions,
    intents: AccountSettingsIntents,
    content: @Composable (AccountSettingsState) -> Unit,
) {
    account ?: return
    if (account.access.ownProfile) content(account) else GuestBlock(account.access, actions.onSignIn, intents::retryAccount)
}

private const val ROOT_PAGE = "root"

// ---------------------------------------------------------------------------
// Page motion (profile-settings.tsx): only the incoming page animates, from 20 px on the right
// (forward) or on the left (back), with opacity from 0, over the normal duration and the standard
// easing; the outgoing page leaves at once. The first page shows without motion, and reduced
// motion switches pages without animation. The direction follows the navigation depth, as the
// Web's `navigationDepth` (root 0, a child 1, the factor flow 2) and its `show(page, back)`: a
// shallower page is back (the factor flow's 返回, 取消, completion and restart to 账号与安全, a
// child's 返回 or the account-scoped reset to the root), a deeper or sibling page is forward.

internal enum class SettingsPageDirection { NONE, FORWARD, BACK }

/** The Web's `navigationDepth` of [child], along the parent pages: 0 for the root, 2 for the factor flow, 1 otherwise. */
internal fun settingsPageDepth(child: SettingsChild?): Int = generateSequence(child) { it.parent }.count()

/** The direction of the move from [from] to [to]. */
internal fun settingsPageDirection(from: SettingsChild?, to: SettingsChild?): SettingsPageDirection = when {
    from == to -> SettingsPageDirection.NONE
    settingsPageDepth(to) < settingsPageDepth(from) -> SettingsPageDirection.BACK
    else -> SettingsPageDirection.FORWARD
}

/** How an incoming page enters: its starting offset, the duration and the easing. */
internal data class SettingsPageEntrance(val offset: Dp, val durationMillis: Int, val easing: Easing)

// The Web's ±20 px start offset (profile-settings.tsx page animation).
private val PageEntranceOffset = 20.dp

/** The entrance of a page reached in [direction], or null when it shows at once. */
internal fun settingsPageEntrance(direction: SettingsPageDirection, reducedMotion: Boolean): SettingsPageEntrance? =
    when {
        reducedMotion || direction == SettingsPageDirection.NONE -> null
        else -> SettingsPageEntrance(
            offset = if (direction == SettingsPageDirection.FORWARD) PageEntranceOffset else -PageEntranceOffset,
            durationMillis = MotionDuration.NORMAL.millis,
            easing = MotionEasing.STANDARD.easing,
        )
    }

private class LastPage(var child: SettingsChild?)

/** The entrance of the page on screen and its progress (0 at the start, 1 when settled). */
@Stable
private class PageMotion(val entrance: SettingsPageEntrance?, val progress: Animatable<Float, AnimationVector1D>)

@Composable
private fun rememberPageMotion(child: SettingsChild?): PageMotion {
    val reduced = ArtVennDesign.reducedMotion
    val last = remember { LastPage(child) }
    val motion = remember(child) {
        val direction = settingsPageDirection(last.child, child)
        last.child = child
        val entrance = settingsPageEntrance(direction, reduced)
        PageMotion(entrance, Animatable(if (entrance == null) 1f else 0f))
    }
    LaunchedEffect(motion) {
        val entrance = motion.entrance ?: return@LaunchedEffect
        motion.progress.animateTo(1f, tween(entrance.durationMillis, easing = entrance.easing))
    }
    return motion
}

private fun Modifier.pageEntrance(motion: PageMotion): Modifier {
    val entrance = motion.entrance ?: return this
    return graphicsLayer {
        val value = motion.progress.value
        alpha = value
        translationX = (1f - value) * entrance.offset.toPx()
    }
}

// ---------------------------------------------------------------------------
// Frame

@Composable
private fun SettingsHeader(title: String, onBack: () -> Unit, enabled: Boolean = true) {
    val colors = ArtVennDesign.colors
    val rule = colors.getValue("border-subtle")
    val backLabel = stringResource(R.string.settings_back)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HeaderMinHeight)
            .background(colors.getValue("background-surface"))
            .drawBehind {
                val y = size.height - Rule.toPx() / 2f
                drawLine(rule, Offset(0f, y), Offset(size.width, y), Rule.toPx())
            }
            .padding(horizontal = ArtVennDesign.spacing.getValue(4), vertical = ArtVennDesign.spacing.getValue(3)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(BackTarget)
                .clip(CircleShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onBack)
                .semantics { contentDescription = backLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(ArtVennIcons.Back, contentDescription = null, tint = colors.getValue("text-primary"), modifier = Modifier.size(BackIcon))
        }
        Text(
            text = title,
            color = colors.getValue("text-primary"),
            style = ArtVennDesign.type("section-title"),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .weight(1f)
                .padding(end = BackTarget)
                .semantics { heading() },
        )
    }
}

/** The page scroller with its padding, the content centred at most 560 dp wide. */
@Composable
private fun SettingsPage(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val width = if (isArtVennTabletWindow()) ArtVennDesign.containers.getValue("content") else ContentMaxWidth
    Box(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag(SETTINGS_SCROLLER_TAG)
            .padding(
                start = ArtVennDesign.spacing.getValue(5),
                end = ArtVennDesign.spacing.getValue(5),
                top = ArtVennDesign.spacing.getValue(7),
                bottom = ArtVennDesign.spacing.getValue(8),
            ),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = width).fillMaxWidth(), content = content)
    }
}

/** The system browser on [url] (D26): a plain VIEW intent, no WebView or Custom Tabs. */
@Composable
internal fun rememberBrowserOpener(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) { { url: String -> openInBrowser(context, url) } }
}

internal fun openInBrowser(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // No browser on the device: the row does nothing.
    }
}
