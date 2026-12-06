package com.artvenn.app.signin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.account.StudioNames

// The 斋号 pair (apps/web/features/authors/studio-name-field.tsx): 名称 (5 code points), the 称谓
// choice (斋 堂 室 房 庐 其他) and, for 其他, 自定义称谓 (2 code points). Both limits apply only
// after IME composition ends (ruling 27): while composing the raw text is kept. The hint and the
// 显示为 preview follow. The choices are the contract's suffix values, shown as they are sent.
private val SuffixMinWidth = 88.dp

@Composable
internal fun StudioNameField(
    name: String,
    suffix: String,
    enabled: Boolean,
    invalid: Boolean,
    error: String?,
    focus: FocusRequester,
    onChange: (name: String, suffix: String) -> Unit,
    onSubmit: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    // The select's 其他 and the custom draft are the Web field's component state (memory only).
    var custom by remember { mutableStateOf(StudioNames.isCustomSuffix(suffix)) }
    var customDraft by remember { mutableStateOf(if (StudioNames.isCustomSuffix(suffix)) suffix else "") }
    val nameLabel = stringResource(R.string.studio_name)
    // 名称 moves on to 自定义称谓 when it is shown; the last text field submits, as the Web's
    // Enter submits the profile form.
    val customFocus = remember { FocusRequester() }
    Column(verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3))) {
        Row(horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
            Text(
                text = stringResource(R.string.studio_legend),
                style = ArtVennDesign.type("body").copy(fontSize = LabelSize, fontWeight = FontWeight(500)),
                color = colors.getValue("text-primary"),
            )
            Text(
                text = stringResource(R.string.studio_optional),
                style = ArtVennDesign.type("body").copy(fontSize = SmallSize),
                color = colors.getValue("text-tertiary"),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4))) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
                Text(text = nameLabel, style = ArtVennDesign.type("body").copy(fontSize = SmallSize), color = colors.getValue("text-secondary"))
                AuthInput(
                    value = name,
                    onValue = { value -> onChange(value, suffix) },
                    accept = { _, text, composing -> if (composing) text else StudioNames.limitName(text) },
                    label = nameLabel,
                    tag = SIGNIN_STUDIO_NAME_TAG,
                    kind = FieldKind.TEXT,
                    autofill = Autofill.NONE,
                    enabled = enabled,
                    invalid = invalid,
                    errorText = error,
                    focus = focus,
                    imeAction = if (custom) ImeAction.Next else ImeAction.Done,
                    onIme = onSubmit.takeIf { !custom },
                    next = customFocus.takeIf { custom },
                    placeholder = stringResource(R.string.studio_name_placeholder),
                )
            }
            SuffixSelect(
                selected = if (custom) null else suffix,
                enabled = enabled,
                onSelect = { choice ->
                    custom = choice == null
                    onChange(name, choice ?: customDraft)
                },
            )
        }
        if (custom) {
            val customLabel = stringResource(R.string.studio_custom_suffix)
            Text(text = customLabel, style = ArtVennDesign.type("body").copy(fontSize = SmallSize), color = colors.getValue("text-secondary"))
            AuthInput(
                value = suffix,
                onValue = { value ->
                    customDraft = value
                    onChange(name, value)
                },
                accept = { _, text, composing -> if (composing) text else StudioNames.limitSuffix(text) },
                label = customLabel,
                tag = SIGNIN_STUDIO_SUFFIX_TAG,
                kind = FieldKind.TEXT,
                autofill = Autofill.NONE,
                enabled = enabled,
                invalid = invalid,
                errorText = error,
                focus = customFocus,
                imeAction = ImeAction.Done,
                onIme = onSubmit,
                placeholder = stringResource(R.string.studio_custom_placeholder),
            )
        }
        HintText(stringResource(R.string.studio_hint))
        StudioNames.preview(name, suffix)?.let { preview ->
            Row(horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3))) {
                Text(text = stringResource(R.string.studio_preview), style = ArtVennDesign.type("body").copy(fontSize = SmallSize), color = colors.getValue("text-tertiary"))
                Text(
                    text = preview,
                    style = ArtVennDesign.type("body", editorial = true),
                    color = colors.getValue("text-primary"),
                    modifier = Modifier.testTag(SIGNIN_STUDIO_PREVIEW_TAG),
                )
            }
        }
        if (error != null) FieldError(error)
    }
}

/** The 称谓 select: the listed suffixes and 其他 ([onSelect] null). */
@Composable
private fun SuffixSelect(selected: String?, enabled: Boolean, onSelect: (String?) -> Unit) {
    val colors = ArtVennDesign.colors
    val label = stringResource(R.string.studio_suffix)
    val other = stringResource(R.string.studio_suffix_other)
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Column(verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
        Text(text = label, style = ArtVennDesign.type("body").copy(fontSize = SmallSize), color = colors.getValue("text-secondary"))
        Box {
            Box(
                Modifier
                    .widthIn(min = SuffixMinWidth)
                    .defaultMinSize(minHeight = InputMinHeight)
                    .clip(shape)
                    .background(colors.getValue("background-muted"), shape)
                    .clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                    .testTag(SIGNIN_STUDIO_SELECT_TAG)
                    .semantics { contentDescription = label }
                    .padding(horizontal = ArtVennDesign.spacing.getValue(5), vertical = ArtVennDesign.spacing.getValue(4)),
            ) {
                Text(
                    text = selected ?: other,
                    style = ArtVennDesign.type("input"),
                    color = colors.getValue(if (enabled) "text-primary" else "text-disabled"),
                )
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                (StudioNames.SUFFIXES.map { it to it } + (other to null)).forEach { (text, value) ->
                    DropdownMenuItem(
                        text = { Text(text, style = ArtVennDesign.type("body")) },
                        onClick = {
                            open = false
                            onSelect(value)
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 0.dp),
                    )
                }
            }
        }
    }
}

internal const val SIGNIN_STUDIO_NAME_TAG = "signin-studio-name"
internal const val SIGNIN_STUDIO_SUFFIX_TAG = "signin-studio-suffix"
internal const val SIGNIN_STUDIO_SELECT_TAG = "signin-studio-select"
internal const val SIGNIN_STUDIO_PREVIEW_TAG = "signin-studio-preview"
