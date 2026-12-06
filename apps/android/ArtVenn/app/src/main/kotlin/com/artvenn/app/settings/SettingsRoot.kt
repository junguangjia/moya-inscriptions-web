package com.artvenn.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.artvenn.app.R
import com.artvenn.app.discover.InterestChoiceButton
import com.artvenn.app.discover.legend
import com.artvenn.app.shell.SettingsChild
import com.artvenn.app.shell.SupportDestination
import com.artvenn.app.messages.title
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennSettingsIcons
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.InterestDraft
import com.artvenn.reading.ThemePreference

// The Settings root and its rows: apps/web/features/authors/profile-settings.tsx and
// apps/web/features/settings/discover-recommendations.tsx with the styles of
// apps/web/features/settings/settings-view.module.css (1 px = 1 dp). Groups: margin-bottom 20 px,
// the heading 13 px / 600 in text-secondary with 8 px below. A rows card: radius lg, the surface
// background, clipped. A row: min-height 60 px, padding 12 px, gap 12 px, a 1 px border-subtle
// rule between adjacent rows; the 20 px row icon in text-secondary and the 16 px chevron in
// text-tertiary. The editor (fieldsets margin 4 px 0, the legend as a group heading) sits in the
// card after 兴趣方向, flush with its edges as on the Web.
private val RowMinHeight = 60.dp
private val RowIconSize = 20.dp
private val Chevron = 16.dp
private val Rule = 1.dp
private const val DISABLED_ROW_ALPHA = 0.5f

/**
 * The root (M07, A2b B28): 偏好 with 外观 and its summary; 推荐 with the 个性化推荐 switch and
 * 兴趣方向 with its inline editor; with the account part ([account], absent where no session
 * exists) 隐私 (列表隐私, 已屏蔽账户) and 账户 (账号与安全, 切换账号, 编辑信息), for a guest too, followed by
 * the guest block unless the owner's profile is shown; 帮助与规则 with the two policy rows when a
 * Web origin is configured (D26). Ruling 20's rows (我的举报与申诉, 反馈与建议) are absent; 编辑信息
 * follows 切换账号 (B30). Every row but 外观 is disabled while the
 * account is pending, and every row while Settings is blocked.
 */
@Composable
internal fun SettingsRoot(
    state: SettingsUiState,
    intents: SettingsIntents,
    onOpenChild: (SettingsChild) -> Unit,
    openUrl: (String) -> Unit,
    account: AccountSettingsState? = null,
    onSignIn: () -> Unit = {},
    onRetryAccount: () -> Unit = {},
    onOpenSupport: ((SupportDestination) -> Unit)? = null,
    rowFocus: Map<SettingsChild, FocusRequester> = emptyMap(),
) {
    val preferences = state.preferences
    val blocked = account?.blocked == true
    SettingsGroup(stringResource(R.string.settings_group_preferences)) {
        RowsCard {
            val summary = stringResource(
                R.string.settings_display_summary,
                stringResource(preferences.theme.label),
                stringResource(preferences.effectiveFeedLayout.label),
            )
            SettingsRow(
                divided = false,
                onClick = { onOpenChild(SettingsChild.DISPLAY) },
                modifier = Modifier.testTag(SETTINGS_DISPLAY_TAG).then(
                    rowFocus[SettingsChild.DISPLAY]?.let { Modifier.focusRequester(it) } ?: Modifier,
                ),
                enabled = !blocked,
            ) {
                RowIcon(ArtVennSettingsIcons.Palette)
                RowText(stringResource(R.string.settings_display), summary)
                RowChevron()
            }
        }
    }
    SettingsGroup(stringResource(R.string.settings_group_recommendations)) {
        RowsCard {
            PersonalizationRow(preferences.discover.enabled, intents::setPersonalization)
            InterestsRow(open = state.editor != null, onToggle = intents::toggleInterestEditor)
            state.editor?.let { InterestEditor(it, intents) }
        }
    }
    if (account != null) AccountRows(
        account, onOpenChild, onSignIn, onRetryAccount,
        onReports = onOpenSupport?.let { open -> { open(SupportDestination.CASES) } },
        rowFocus = rowFocus,
    )
    val links = state.policyLinks
    if (links == null && onOpenSupport == null) return
    SettingsGroup(stringResource(R.string.settings_group_help)) {
        RowsCard {
            if (links != null) {
                SettingsRow(divided = false, onClick = { openUrl(links.terms) }) { RowLabel(stringResource(R.string.settings_terms)) }
                SettingsRow(divided = true, onClick = { openUrl(links.reporting) }) { RowLabel(stringResource(R.string.settings_reporting)) }
            }
            if (onOpenSupport != null) SettingsRow(
                divided = links != null, enabled = !blocked, onClick = { onOpenSupport(SupportDestination.FEEDBACK) },
            ) {
                RowText(stringResource(R.string.support_feedback), null)
                RowChevron()
            }
        }
    }
}

internal val ThemePreference.label: Int
    get() = when (this) {
        ThemePreference.SYSTEM -> R.string.theme_system
        ThemePreference.LIGHT -> R.string.theme_light
        ThemePreference.DARK -> R.string.theme_dark
    }

internal val FeedLayout.label: Int
    get() = when (this) {
        FeedLayout.SINGLE -> R.string.feed_layout_single
        FeedLayout.DOUBLE -> R.string.feed_layout_double
    }

/** `.group h3` / `legend`: 13 px, weight 600, text-secondary. */
@Composable
internal fun groupHeadingStyle(): TextStyle =
    ArtVennDesign.type("body").copy(
        fontSize = ArtVennDesign.type("label").fontSize,
        fontWeight = FontWeight.SemiBold,
        color = ArtVennDesign.colors.getValue("text-secondary"),
    )

/** A `section.group` with its heading; [heading] marks it for TalkBack (an `h3`, not a legend). */
@Composable
internal fun SettingsGroup(title: String, heading: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = ArtVennDesign.spacing.getValue(6))) {
        Text(
            text = title,
            style = groupHeadingStyle(),
            modifier = Modifier
                .padding(bottom = ArtVennDesign.spacing.getValue(3))
                .then(if (heading) Modifier.semantics { heading() } else Modifier),
        )
        content()
    }
}

@Composable
internal fun RowsCard(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ArtVennDesign.colors.getValue("background-surface"), shape),
        content = content,
    )
}

/** The rule above a row that follows another row (`.row + .row`). */
internal fun Modifier.rowRule(divided: Boolean, rule: Color): Modifier =
    if (!divided) {
        this
    } else {
        drawBehind { drawLine(rule, Offset(0f, Rule.toPx() / 2f), Offset(size.width, Rule.toPx() / 2f), Rule.toPx()) }
    }

/** A `.row` button; a disabled row shows at half opacity (`.row:disabled`). */
@Composable
internal fun SettingsRow(
    divided: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .rowRule(divided, ArtVennDesign.colors.getValue("border-subtle"))
            .heightIn(min = RowMinHeight)
            .settingsNoSwipe()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else DISABLED_ROW_ALPHA)
            .padding(ArtVennDesign.spacing.getValue(4)),
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
internal fun RowLabel(text: String, modifier: Modifier = Modifier) {
    Text(text = text, color = ArtVennDesign.colors.getValue("text-primary"), style = ArtVennDesign.type("body"), modifier = modifier)
}

/** `.rowIcon`: the row's 20 dp icon in text-secondary (decorative: the label names the row). */
@Composable
internal fun RowIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, tint = ArtVennDesign.colors.getValue("text-secondary"), modifier = Modifier.size(RowIconSize))
}

/** The row's 16 dp chevron in text-tertiary. */
@Composable
internal fun RowChevron() {
    Icon(ArtVennSettingsIcons.ChevronRight, contentDescription = null, tint = ArtVennDesign.colors.getValue("text-tertiary"), modifier = Modifier.size(Chevron))
}

/** `.rowText`: the label and its `small` summary (14 px, line-height 1.6, text-secondary), gap 4 px. */
@Composable
internal fun RowScope.RowText(label: String, summary: String?) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
        RowLabel(label)
        if (summary != null) {
            Text(
                text = summary,
                color = ArtVennDesign.colors.getValue("text-secondary"),
                style = ArtVennDesign.type("body-small").copy(lineHeight = 1.6.em),
            )
        }
    }
}

/** 个性化推荐: the row is the switch (`<label class=row>` with `role=switch`). */
@Composable
private fun PersonalizationRow(enabled: Boolean, onChange: (Boolean) -> Unit) {
    val colors = ArtVennDesign.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .settingsNoSwipe()
            .toggleable(value = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(ArtVennDesign.spacing.getValue(4)),
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(stringResource(R.string.settings_personalization), summary = null)
        Switch(
            checked = enabled,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.getValue("background-surface"),
                checkedTrackColor = colors.getValue("seal-red"),
                checkedBorderColor = colors.getValue("seal-red"),
                uncheckedThumbColor = colors.getValue("text-secondary"),
                uncheckedTrackColor = colors.getValue("background-muted"),
                uncheckedBorderColor = colors.getValue("border-default"),
            ),
        )
    }
}

/** 兴趣方向: text only (no icon, no chevron), `aria-expanded` as TalkBack's expand and collapse. */
@Composable
private fun InterestsRow(open: Boolean, onToggle: () -> Unit) {
    SettingsRow(
        divided = true,
        onClick = onToggle,
        modifier = Modifier.semantics {
            if (open) {
                collapse { onToggle(); true }
            } else {
                expand { onToggle(); true }
            }
        },
    ) {
        RowLabel(stringResource(R.string.settings_interests))
    }
}

/**
 * The settings form of `InterestChoices`: 重试 alone when the options failed; otherwise the groups
 * of options (at most 12 chosen in all), 完成 (always enabled here) and 清空.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InterestEditor(editor: InterestEditorState, intents: SettingsIntents) {
    val gap = ArtVennDesign.spacing.getValue(2)
    if (editor.failed) {
        InterestButton(text = stringResource(R.string.retry), enabled = true, pressed = null, onClick = intents::retryInterestOptions)
        return
    }
    val draft: InterestDraft = editor.draft
    for ((dimension, options) in editor.groups) {
        Column(Modifier.fillMaxWidth().padding(vertical = gap)) {
            Text(
                text = stringResource(dimension.legend),
                style = groupHeadingStyle(),
                modifier = Modifier.padding(bottom = ArtVennDesign.spacing.getValue(3)),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                for (option in options) {
                    InterestButton(
                        text = option.label,
                        enabled = draft.isEnabled(dimension, option.value),
                        pressed = draft.isSelected(dimension, option.value),
                        onClick = { intents.toggleInterest(dimension, option.value) },
                    )
                }
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
        InterestButton(
            text = stringResource(R.string.interest_done),
            enabled = draft.canComplete(onCard = false),
            pressed = null,
            onClick = intents::completeInterests,
        )
        InterestButton(text = stringResource(R.string.interest_clear), enabled = true, pressed = null, onClick = intents::clearInterests)
    }
}

/** An `InterestChoiceButton` of the Settings editor, marked as a control for the right swipe. */
@Composable
private fun InterestButton(text: String, enabled: Boolean, pressed: Boolean?, onClick: () -> Unit) {
    Box(Modifier.settingsNoSwipe()) { InterestChoiceButton(text = text, enabled = enabled, pressed = pressed, onClick = onClick) }
}
