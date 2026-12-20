package com.artvenn.app.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.media.KeepSwipesLocal
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.DiscoverInterestOption
import com.artvenn.model.InterestDimension
import com.artvenn.reading.InterestDraft

private val ButtonTarget = 48.dp

@Composable
internal fun InterestCard(
    state: InterestCardState,
    policyUrl: String?,
    intents: DiscoverIntents,
    modifier: Modifier = Modifier,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    val label = stringResource(R.string.interest_card_label)
    Column(
        modifier.fillMaxWidth()
            .background(colors.getValue("background-surface"), shape)
            .border(1.dp, colors.getValue("border-subtle"), shape)
            .padding(space.getValue(4))
            .semantics {
                contentDescription = label
                isTraversalGroup = true
            },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.interest_card_title),
                color = colors.getValue("text-primary"),
                style = ArtVennDesign.type("section-title"),
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            Box(
                Modifier.defaultMinSize(ButtonTarget, ButtonTarget)
                    .clickable(role = Role.Button, onClick = intents::skipInterests),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.interest_skip), color = colors.getValue("text-secondary"), style = ArtVennDesign.type("label"))
            }
        }
        Text(
            stringResource(R.string.interest_card_text),
            color = colors.getValue("text-secondary"),
            style = ArtVennDesign.type("metadata"),
            modifier = Modifier.padding(bottom = space.getValue(3)),
        )
        InterestControls(state.groups, state.draft, intents::toggleInterest, intents::completeInterests, policyUrl = policyUrl)
    }
}

/** Shared with Settings. Each group owns its horizontal scroll, leaving vertical movement to the page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InterestControls(
    groups: List<Pair<InterestDimension, List<DiscoverInterestOption>>>,
    draft: InterestDraft,
    onToggle: (InterestDimension, String) -> Unit,
    onDone: () -> Unit,
    onClear: (() -> Unit)? = null,
    policyUrl: String? = null,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val onCard = onClear == null
    val gap = space.getValue(2) + space.getValue(1)
    for ((dimension, options) in groups) key(dimension) {
        val label = stringResource(dimension.legend)
        Row(
            Modifier.fillMaxWidth().semantics { isTraversalGroup = true },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            Text(
                label, Modifier.widthIn(min = 34.dp),
                color = colors.getValue("text-tertiary"),
                style = ArtVennDesign.type("metadata").copy(fontWeight = FontWeight.SemiBold),
            )
            Row(
                Modifier.weight(1f).nestedScroll(KeepSwipesLocal).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                for (option in options) {
                    InterestButton(
                        option.label, enabled = draft.isEnabled(dimension, option.value),
                        pressed = draft.isSelected(dimension, option.value),
                    ) { onToggle(dimension, option.value) }
                }
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = space.getValue(2)), color = colors.getValue("border-subtle"))
    val meta = colors.getValue("text-tertiary")
    val style = ArtVennDesign.type("metadata")
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
            if (policyUrl != null) {
                PolicyLink(policyUrl)
                Text("·", color = meta, style = style)
            }
            Text(
                when {
                    draft.count > 0 -> stringResource(R.string.interest_selected_count, draft.count)
                    onCard -> stringResource(R.string.interest_limit, InterestDraft.MAX_SELECTED)
                    else -> stringResource(R.string.interest_unrestricted)
                },
                color = meta, style = style,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(space.getValue(3))) {
            if (onClear != null) InterestButton(stringResource(R.string.interest_clear), onClick = onClear)
            InterestButton(
                stringResource(R.string.interest_done), primary = true,
                enabled = draft.canComplete(onCard), onClick = onDone,
            )
        }
    }
}

private val InterestDimension.legend: Int
    get() = when (this) {
        InterestDimension.CATEGORY -> R.string.interest_dimension_category
        InterestDimension.SCRIPT -> R.string.interest_dimension_script
        InterestDimension.ERA -> R.string.interest_dimension_era
    }

/** Smaller visible pills retain a full 48 dp touch target. */
@Composable
private fun InterestButton(
    text: String,
    enabled: Boolean = true,
    pressed: Boolean? = null,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    val ink = when {
        !enabled -> "text-disabled"
        primary -> "text-inverse"
        pressed == true -> "seal-red"
        else -> "text-secondary"
    }
    val paper = when {
        primary && enabled -> "seal-red"
        pressed == true -> "seal-red-muted"
        pressed == null && !primary -> "background-surface"
        else -> "background-muted"
    }
    val border = when {
        pressed == true -> "seal-red"
        pressed == null && !primary -> "border-default"
        else -> null
    }
    Box(
        Modifier.defaultMinSize(ButtonTarget, ButtonTarget)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { if (pressed != null) toggleableState = if (pressed) ToggleableState.On else ToggleableState.Off },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.defaultMinSize(minHeight = if (pressed == null) 34.dp else 30.dp)
                .background(colors.getValue(paper), shape)
                .then(if (border != null) Modifier.border(1.dp, colors.getValue(border), shape) else Modifier)
                .padding(horizontal = ArtVennDesign.spacing.getValue(if (primary) 5 else 4)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text, color = colors.getValue(ink),
                style = ArtVennDesign.type("label").copy(fontWeight = if (primary || pressed == true) FontWeight.SemiBold else FontWeight.Medium),
            )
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
            color = ArtVennDesign.colors.getValue("text-tertiary"),
            style = ArtVennDesign.type("metadata").copy(textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Normal),
        )
    }
}
