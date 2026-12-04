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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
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
import com.artvenn.app.data.SettingsSources
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.SettingsChild
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.MotionDuration
import com.artvenn.designsystem.MotionEasing
import com.artvenn.reading.FeedLayout

// The Settings frame (M07): apps/web/features/authors/author-dialog.tsx and
// apps/web/features/settings/settings-view.module.css (1 px = 1 dp). The header: min-height 60 px,
// padding 8 px (top, bottom) and 12 px (sides), a 1 px border-subtle rule below, the surface
// background, the 44 px back control (48 dp target here) and the centred title balanced by the
// control's width. The scroller: padding 24 px top, 16 px sides, 32 px bottom; content at most
// 560 px wide.
private val HeaderMinHeight = 60.dp
private val BackTarget = 48.dp
private val BackIcon = 24.dp
private val Rule = 1.dp
private val ContentMaxWidth = 560.dp

/** The Settings reads, as a lazy handle: nothing is built until Settings opens. */
val LocalSettingsSources = staticCompositionLocalOf<Lazy<SettingsSources>?> { null }

internal const val SETTINGS_SCROLLER_TAG = "settings-scroller"

/** The test tag of the 外观 row, which the benchmark journeys use to switch the feed layout. */
internal const val SETTINGS_DISPLAY_TAG = "settings-display"

/** The test tag of a 首页布局 choice: `feed-layout-single` (书法模式) or `feed-layout-double` (正常模式). */
internal fun feedLayoutTag(layout: FeedLayout): String = "feed-layout-${layout.wireValue}"

/**
 * The Settings layer of [layer] (M06, M07): its ViewModel lives in the layer's own store, so it
 * survives rotation and is cleared when Settings closes. The header's 返回 and system or
 * predictive back step from a child view to the root, then close Settings (the shell reducer).
 */
@Composable
internal fun SettingsLayer(layer: ShellLayer.Settings, onAction: (ShellAction) -> Unit) {
    val sources = LocalSettingsSources.current
    val back = remember(onAction) { { onAction(ShellAction.Back) } }
    val openChild = remember(onAction) { { child: SettingsChild -> onAction(ShellAction.OpenSettingsChild(child)) } }
    if (sources == null) {
        SettingsScreen(layer.child, SettingsUiState(), NoSettingsIntents, back, openChild)
        return
    }
    val model = settingsViewModel(sources, LocalViewModelStoreOwner.current)
    val state by model.state.collectAsStateWithLifecycle()
    // The root's own state (the expanded editor) does not outlive a visit to a child view.
    LaunchedEffect(layer.child) { if (layer.child != null) model.collapseInterestEditor() }
    SettingsScreen(layer.child, state, model, back, openChild)
}

private object NoSettingsIntents : SettingsIntents

@Composable
private fun settingsViewModel(sources: Lazy<SettingsSources>, owner: ViewModelStoreOwner?): SettingsViewModel {
    val factory = remember(sources) { viewModelFactory { initializer { SettingsViewModel(sources.value) } } }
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
) {
    val title = when (child) {
        null -> stringResource(R.string.settings_title)
        SettingsChild.DISPLAY -> stringResource(R.string.settings_display)
        SettingsChild.ACCOUNTS -> stringResource(R.string.settings_accounts)
    }
    val pages = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize().background(ArtVennDesign.colors.getValue("background-page"))) {
        SettingsHeader(title, onBack)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(child) {
                pages.SaveableStateProvider(child?.name ?: ROOT_PAGE) {
                    SettingsPage(Modifier.pageEntrance(rememberPageMotion(child))) {
                        when (child) {
                            null -> SettingsRoot(state, intents, onOpenChild, openUrl)
                            SettingsChild.DISPLAY -> DisplaySettings(state.preferences, intents)
                            // 切换账号's page arrives with the signed-in Settings (A2b slice 6); until
                            // then only the reset after 添加账号 lands here, on its title.
                            SettingsChild.ACCOUNTS -> Unit
                        }
                    }
                }
            }
        }
    }
}

private const val ROOT_PAGE = "root"

// ---------------------------------------------------------------------------
// Page motion (profile-settings.tsx): only the incoming page animates, from 20 px on the right
// (a child) or on the left (back to the root), with opacity from 0, over the normal duration and
// the standard easing; the outgoing page leaves at once. The first page shows without motion, and
// reduced motion switches pages without animation.

internal enum class SettingsPageDirection { NONE, FORWARD, BACK }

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
        val direction = when {
            child == last.child -> SettingsPageDirection.NONE
            child != null -> SettingsPageDirection.FORWARD
            else -> SettingsPageDirection.BACK
        }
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
private fun SettingsHeader(title: String, onBack: () -> Unit) {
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
                .clickable(role = Role.Button, onClick = onBack)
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
        Column(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth(), content = content)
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
