package com.artvenn.app.publishing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons

/** Shared by the phone publishing screens, following Web's PhoneScreen slots. */
@Composable
internal fun PublishingPhoneFrame(
    title: String,
    backLabel: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    caption: String? = null,
    action: (@Composable () -> Unit)? = null,
    line: Boolean = false,
    footer: (@Composable () -> Unit)? = null,
    backEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(modifier.fillMaxSize().background(colors.getValue("background-page"))) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = space.getValue(2), end = space.getValue(4)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space.getValue(2)),
        ) {
            PublishingPhoneIcon(ArtVennIcons.Back, backLabel, onBack, enabled = backEnabled)
            Column(Modifier.weight(1f)) {
                Text(
                    title, Modifier.semantics { heading() },
                    color = colors.getValue("text-primary"),
                    style = ArtVennDesign.type("input").copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (caption != null) {
                    Text(
                        caption, color = colors.getValue("text-secondary"), style = ArtVennDesign.type("caption"),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (action == null) Spacer(Modifier.width(48.dp)) else action()
        }
        if (line) PublishingRule()
        Column(Modifier.fillMaxWidth().weight(1f), content = content)
        footer?.invoke()
    }
}

@Composable
internal fun PublishingPhoneIcon(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = ArtVennDesign.colors
    Box(
        modifier.size(48.dp).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, null, Modifier.size(24.dp),
            tint = colors.getValue(if (enabled) "text-primary" else "text-tertiary"),
        )
    }
}

internal enum class PublishingActionStyle { TEXT, LINK, OUTLINE, MUTED_TILE, SEAL }

@Composable
internal fun PublishingPhoneAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: PublishingActionStyle = PublishingActionStyle.TEXT,
) {
    val colors = ArtVennDesign.colors
    val shape = when (style) {
        PublishingActionStyle.OUTLINE, PublishingActionStyle.SEAL -> CircleShape
        else -> RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    }
    val space = ArtVennDesign.spacing
    val fill = when (style) {
        PublishingActionStyle.SEAL -> colors.getValue(if (enabled) "seal-red" else "background-muted")
        PublishingActionStyle.MUTED_TILE -> colors.getValue("background-muted")
        else -> null
    }
    val foreground = when {
        !enabled -> colors.getValue("text-tertiary")
        style == PublishingActionStyle.SEAL -> colors.getValue("text-inverse")
        style == PublishingActionStyle.LINK -> colors.getValue("text-secondary")
        else -> colors.getValue("text-primary")
    }
    Box(
        modifier.heightIn(min = 48.dp).clip(shape)
            .then(if (fill == null) Modifier else Modifier.background(fill))
            .then(if (style == PublishingActionStyle.OUTLINE) Modifier.border(1.dp, colors.getValue("border-subtle"), shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick, role = Role.Button)
            .padding(horizontal = space.getValue(if (style == PublishingActionStyle.TEXT || style == PublishingActionStyle.LINK) 3 else 5),
                vertical = space.getValue(2)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, color = foreground,
            style = ArtVennDesign.type(if (style == PublishingActionStyle.LINK) "body" else "input").copy(
                fontWeight = if (style == PublishingActionStyle.LINK) FontWeight.Normal else FontWeight.SemiBold,
            ),
            textDecoration = if (style == PublishingActionStyle.LINK) TextDecoration.Underline else null,
        )
    }
}

@Composable
internal fun PublishingRule() {
    Spacer(
        Modifier.fillMaxWidth().height(1.dp).background(ArtVennDesign.colors.getValue("border-subtle")),
    )
}

@Composable
internal fun PublishingCaption(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = ArtVennDesign.colors.getValue("text-secondary"), style = ArtVennDesign.type("caption"))
}

@Composable
internal fun PublishingSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val radius = ArtVennDesign.radii.getValue("lg")
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Spacer(Modifier.matchParentSize().pointerInput(onDismiss) { detectTapGestures { onDismiss() } })
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = radius, topEnd = radius))
                    .background(colors.getValue("background-page"))
                    .navigationBarsPadding().padding(space.getValue(5)),
            ) {
                Text(
                    title, Modifier.padding(horizontal = space.getValue(3)).semantics { heading() },
                    color = colors.getValue("text-primary"), style = ArtVennDesign.type("card-title"),
                )
                Spacer(Modifier.height(space.getValue(3)))
                content()
            }
        }
    }
}
