package com.artvenn.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign

// Shared parts of the account pages (apps/web/features/settings/settings-view.module.css,
// apps/web/features/authors/account-switcher.module.css and the ConfirmPanel of
// apps/web/features/publishing/ui/drafts/drafts-shared.tsx with drafts.module.css; 1 px = 1 dp).
// `.action`: min-height 44 px, padding 8 px 16 px, 1 px border-subtle, radius full, the surface
// background; `.primary`: full width, seal red with the surface color as text; disabled at 0.5.
// `.status`: body-small in text-secondary; `.error`: seal red, margin 12 px 0; `.help`: body-small
// in text-secondary. Touch targets grow to 48 dp.
internal val ActionMinHeight = 44.dp

/** An action's leading icon (`SettingsIcon`, 20 px), 8 px before its label. */
internal val ActionIcon = 20.dp
private val ActionTarget = 48.dp
private const val DISABLED_ALPHA = 0.5f

/**
 * A `.action` pill (or `.primary`, full width). [label] names it for TalkBack when [description] is
 * null; an [icon] leads the label in the label's color (decorative).
 */
@Composable
internal fun SettingsAction(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    color: String? = null,
    description: String? = null,
    focus: FocusRequester? = null,
    icon: ImageVector? = null,
) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    val focusTarget = if (focus != null) Modifier.focusRequester(focus).focusProperties { canFocus = true } else Modifier
    Box(
        modifier = modifier
            .then(if (primary) Modifier.fillMaxWidth() else Modifier)
            .defaultMinSize(minWidth = ActionTarget, minHeight = ActionTarget)
            .then(focusTarget)
            .settingsNoSwipe()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .then(if (primary) Modifier.fillMaxWidth() else Modifier)
                .defaultMinSize(minHeight = ActionMinHeight)
                .alpha(if (enabled) 1f else DISABLED_ALPHA)
                .background(colors.getValue(if (primary) "seal-red" else "background-surface"), shape)
                .then(if (primary) Modifier else Modifier.border(1.dp, colors.getValue("border-subtle"), shape))
                .padding(horizontal = ArtVennDesign.spacing.getValue(5), vertical = ArtVennDesign.spacing.getValue(3)),
            contentAlignment = Alignment.Center,
        ) {
            val content = colors.getValue(color ?: if (primary) "background-surface" else "text-primary")
            Row(
                horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(ActionIcon))
                Text(text = label, color = content, style = ArtVennDesign.type("body"), textAlign = TextAlign.Center)
            }
        }
    }
}

/** `.status` (`role=status`): announced politely. */
@Composable
internal fun SettingsStatus(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-secondary"),
        style = ArtVennDesign.type("body-small").copy(lineHeight = 1.6.em),
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** `.error` (`role=alert`): seal red, announced at once. */
@Composable
internal fun SettingsError(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("seal-red"),
        style = ArtVennDesign.type("body"),
        modifier = modifier
            .padding(vertical = ArtVennDesign.spacing.getValue(4))
            .semantics { liveRegion = LiveRegionMode.Assertive },
    )
}

/** `.help`: body-small in text-secondary. */
@Composable
internal fun SettingsHelp(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-secondary"),
        style = ArtVennDesign.type("body-small").copy(lineHeight = 1.6.em),
        modifier = modifier,
    )
}

/** An error line with its 重试 (the Web's `.error` and `.action` in a column). */
@Composable
internal fun SettingsRetry(message: String, onRetry: () -> Unit, enabled: Boolean = true) {
    Column(Modifier.fillMaxWidth()) {
        SettingsError(message)
        SettingsAction(stringResource(R.string.retry), enabled = enabled, onClick = onRetry)
    }
}

/**
 * The inline confirmation (`ConfirmPanel`, ruling 18): an alert dialog region with its title, its
 * text, 取消 (focused first) and the confirm label. While [busy] the confirm shows [busyLabel] and
 * both buttons do nothing, but stay focusable, as the Web's `aria-disabled` buttons.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConfirmPanel(
    title: String,
    description: String,
    confirmLabel: String,
    busyLabel: String,
    busy: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancelFocus.requestFocus() } }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = ArtVennDesign.spacing.getValue(4))
            .background(colors.getValue("background-page"), shape)
            .border(1.dp, colors.getValue("border-subtle"), shape)
            .padding(ArtVennDesign.spacing.getValue(5))
            .semantics { paneTitle = title },
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
    ) {
        Text(title, color = colors.getValue("text-primary"), style = ArtVennDesign.type("body").copy(fontWeight = FontWeight.SemiBold))
        Text(description, color = colors.getValue("text-secondary"), style = ArtVennDesign.type("body-small").copy(lineHeight = 1.6.em))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3))) {
            PanelButton(stringResource(R.string.settings_confirm_cancel), busy, onCancel, primary = false, focus = cancelFocus)
            PanelButton(if (busy) busyLabel else confirmLabel, busy, onConfirm, primary = true)
        }
    }
}

@Composable
private fun PanelButton(label: String, busy: Boolean, onClick: () -> Unit, primary: Boolean, focus: FocusRequester? = null) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    val focusTarget = if (focus != null) Modifier.focusRequester(focus).focusProperties { canFocus = true } else Modifier
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = ActionTarget, minHeight = ActionTarget)
            .then(focusTarget)
            .settingsNoSwipe()
            .clickable(role = Role.Button) { if (!busy) onClick() }
            .semantics { if (busy) disabled() },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = ActionMinHeight)
                .alpha(if (busy) DISABLED_ALPHA else 1f)
                .background(colors.getValue(if (primary) "seal-red" else "background-surface"), shape)
                .border(1.dp, colors.getValue(if (primary) "seal-red" else "border-subtle"), shape)
                .padding(horizontal = ArtVennDesign.spacing.getValue(5)),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = colors.getValue(if (primary) "text-inverse" else "text-primary"), style = ArtVennDesign.type("body"))
        }
    }
}

/**
 * The Web's `window.confirm` as a dialog (ruling 18): the Web's text with 取消 and 确定
 * (Android-only, D20).
 */
@Composable
internal fun SettingsConfirmDialog(text: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val colors = ArtVennDesign.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            SettingsAction(stringResource(R.string.dialog_confirm), enabled = true, onClick = onConfirm, color = "seal-red")
        },
        dismissButton = {
            SettingsAction(stringResource(R.string.dialog_cancel), enabled = true, onClick = onDismiss)
        },
        text = { Text(text, color = colors.getValue("text-primary"), style = ArtVennDesign.type("body")) },
        containerColor = colors.getValue("background-surface"),
        textContentColor = colors.getValue("text-primary"),
    )
}
