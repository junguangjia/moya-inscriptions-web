package com.artvenn.app.messages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennSettingsIcons

/** Reporting-specific controls use the Web's neutral rectangle even for submission. */
@Composable
internal fun CommunityFormButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
    Box(
        modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clip(shape)
            .background(colors.getValue("background-surface"))
            .border(1.dp, colors.getValue("border-subtle"), shape)
            .clickable(enabled = enabled, role = if (selected == null) Role.Button else Role.Tab, onClick = onClick)
            .then(if (selected != null) Modifier.semantics { this.selected = selected } else Modifier)
            .padding(horizontal = spacing.getValue(3), vertical = spacing.getValue(2)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, color = colors.getValue(if (enabled) "text-primary" else "text-disabled"),
            style = ArtVennDesign.type("body").copy(fontWeight = if (selected == true) FontWeight.SemiBold else FontWeight.Normal),
        )
    }
}

@Composable
internal fun <T> CommunityFormSelect(
    label: String,
    placeholder: String,
    current: T?,
    options: List<Pair<T, String>>,
    enabled: Boolean,
    onSelect: (T) -> Unit,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
    val value = options.firstOrNull { it.first == current }?.second ?: placeholder
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
        Text(label, style = ArtVennDesign.type("body"), color = colors.getValue("text-primary"))
        Box(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).clip(shape)
                    .background(colors.getValue("background-surface"))
                    .border(1.dp, colors.getValue("border-subtle"), shape)
                    .clickable(enabled = enabled, role = Role.Button) { open = true }
                    .semantics { contentDescription = label }
                    .padding(horizontal = spacing.getValue(3)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(value, Modifier.weight(1f), style = ArtVennDesign.type("body"),
                    color = colors.getValue(if (enabled) "text-primary" else "text-disabled"))
                Icon(ArtVennSettingsIcons.ChevronRight, null, Modifier.size(20.dp).rotate(if (open) -90f else 90f),
                    tint = colors.getValue("text-secondary"))
            }
            DropdownMenu(expanded = open && enabled, onDismissRequest = { open = false }, containerColor = colors.getValue("background-surface")) {
                options.forEach { (choice, title) ->
                    DropdownMenuItem(
                        text = { Text(title, style = ArtVennDesign.type("body"), color = colors.getValue("text-primary")) },
                        onClick = { open = false; onSelect(choice) },
                        modifier = Modifier.semantics { selected = choice == current },
                    )
                }
            }
        }
    }
}

@Composable
internal fun CommunityCaseCard(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    Column(
        Modifier.fillMaxWidth().border(1.dp, colors.getValue("border-subtle"),
            RoundedCornerShape(ArtVennDesign.radii.getValue("md"))).padding(spacing.getValue(4)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
    ) {
        if (title != null) Text(title, Modifier.semantics { heading() },
            style = ArtVennDesign.type("list-title"), color = colors.getValue("text-primary"))
        content()
    }
}

@Composable
internal fun CommunityFormNote(text: String) {
    Text(text, style = ArtVennDesign.type("metadata"), color = ArtVennDesign.colors.getValue("text-secondary"))
}
