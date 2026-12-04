package com.artvenn.app.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.InterestDimension

// The interest card (M16): apps/web/features/authors/discover-interest-card.tsx and the card form
// of InterestChoices in apps/web/features/settings/discover-recommendations.tsx, with the styles
// of apps/web/features/authors/author-styles.css: .discover-interest-card (padding --yoyi-space-4,
// 1 px border-subtle, surface background, radius lg), fieldsets with margin --yoyi-space-2 0, the
// option buttons as .phase4-button (min-height 40 px, padding 8 x 12 px, radius 12 px) with
// margin 0 4 px 4 px 0, a pressed option ringed inside by 2 px of its text color, and the actions
// row wrapping with gap --yoyi-space-2.
private val ButtonMinHeight = 40.dp
private val ButtonTarget = 48.dp
private val PressedRing = 2.dp

/**
 * The full-width card after the sixth card: 想多看些什么？, the explanatory line, the options in the
 * groups 类别, 书体, 时代 (at most 12 chosen), 完成 (disabled until something is chosen), 跳过, and
 * 隐私政策, which opens [policyUrl] in the reader's browser (absent without a Web origin).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InterestCard(
    state: InterestCardState,
    policyUrl: String?,
    intents: DiscoverIntents,
    modifier: Modifier = Modifier,
) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    val label = stringResource(R.string.interest_card_label)
    val gap = ArtVennDesign.spacing.getValue(2)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.getValue("background-surface"), shape)
            .border(1.dp, colors.getValue("border-subtle"), shape)
            .padding(ArtVennDesign.spacing.getValue(4))
            .semantics {
                contentDescription = label
                isTraversalGroup = true
            },
    ) {
        Text(
            text = stringResource(R.string.interest_card_title),
            color = colors.getValue("text-primary"),
            style = ArtVennDesign.type("section-title"),
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.interest_card_text),
            color = colors.getValue("text-primary"),
            style = ArtVennDesign.type("body"),
            modifier = Modifier.padding(vertical = ArtVennDesign.spacing.getValue(3)),
        )
        for ((dimension, options) in state.groups) {
            Column(Modifier.fillMaxWidth().padding(vertical = gap)) {
                Text(
                    text = stringResource(dimension.legend),
                    color = colors.getValue("text-primary"),
                    style = ArtVennDesign.type("body"),
                    modifier = Modifier.padding(bottom = gap),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                    for (option in options) {
                        val selected = state.draft.isSelected(dimension, option.value)
                        InterestChoiceButton(
                            text = option.label,
                            enabled = state.draft.isEnabled(dimension, option.value),
                            pressed = selected,
                            onClick = { intents.toggleInterest(dimension, option.value) },
                        )
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
            InterestChoiceButton(
                text = stringResource(R.string.interest_done),
                enabled = state.draft.canComplete(onCard = true),
                pressed = null,
                onClick = intents::completeInterests,
            )
            InterestChoiceButton(text = stringResource(R.string.interest_skip), enabled = true, pressed = null, onClick = intents::skipInterests)
        }
        if (policyUrl != null) PolicyLink(policyUrl)
    }
}

internal val InterestDimension.legend: Int
    get() = when (this) {
        InterestDimension.CATEGORY -> R.string.interest_dimension_category
        InterestDimension.SCRIPT -> R.string.interest_dimension_script
        InterestDimension.ERA -> R.string.interest_dimension_era
    }

/**
 * A .phase4-button (the interest options and actions here and in Settings); [pressed] is null
 * for an action, else the option's `aria-pressed`.
 */
@Composable
internal fun InterestChoiceButton(text: String, enabled: Boolean, pressed: Boolean?, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    val content = colors.getValue(if (enabled) "text-primary" else "text-disabled")
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = ButtonTarget, minHeight = ButtonTarget)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(
                if (pressed == null) {
                    Modifier
                } else {
                    Modifier.semantics { toggleableState = if (pressed) ToggleableState.On else ToggleableState.Off }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = ButtonMinHeight)
                .background(colors.getValue("background-surface"), shape)
                .border(1.dp, colors.getValue("border-subtle"), shape)
                .then(if (pressed == true) Modifier.border(PressedRing, content, shape) else Modifier)
                .padding(horizontal = ArtVennDesign.spacing.getValue(4), vertical = ArtVennDesign.spacing.getValue(3)),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = text, color = content, style = ArtVennDesign.type("body"))
        }
    }
}

/** 隐私政策 (D26): the Web's policy page in the reader's browser. */
@Composable
private fun PolicyLink(url: String) {
    val uriHandler = LocalUriHandler.current
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = ButtonTarget)
            .clickable(role = Role.Button) { runCatching { uriHandler.openUri(url) } },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = stringResource(R.string.privacy_policy),
            color = ArtVennDesign.colors.getValue("text-primary"),
            style = ArtVennDesign.type("body").copy(textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Normal),
        )
    }
}
