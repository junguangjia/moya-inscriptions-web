package com.artvenn.app.signin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import kotlinx.coroutines.flow.drop

// The sign-in layer's controls: apps/web/features/auth/auth-flow.module.css and the shared
// Button and Input (packages/ui/src/styles.css), 1 px = 1 dp. Inputs are capsules at least 52 dp
// tall with 12 x 16 padding on the muted background and a transparent border that turns the
// error color when invalid, 16 sp text; the code input is 60 dp with 20 sp spaced figures; the
// primary button is a full-width 52 dp capsule (seal red, inverse text, 16 sp); quiet buttons are
// at least 44 dp; the form error is a 12 dp padded box with a 7% error tint and the error icon.
internal val InputMinHeight = 52.dp
internal val CodeInputMinHeight = 60.dp
internal val ActionMinHeight = 52.dp
internal val QuietMinHeight = 44.dp
private val BorderWidth = 1.dp
private val PhonePrefixPadding = 72.dp
private const val DISABLED_ALPHA = 0.72f
private const val ERROR_TINT = 0.07f
private const val CODE_TRACKING = 0.18f
internal val LabelSize = 15.sp
internal val SmallSize = 13.sp
internal val NoticeSize = 14.sp
private val CodeSize = 20.sp
private val ErrorIconSize = 18.dp

/** How a field may be filled by autofill (ruling 27); [NONE] keeps it out of autofill. */
internal enum class Autofill { USERNAME, PASSWORD, NEW_PASSWORD, ONE_TIME_CODE, EMAIL, PHONE, PERSON_NAME, NONE }

/** The kind of keyboard and text a field takes. */
internal enum class FieldKind { TEXT, EMAIL, PHONE, NUMBER, PASSWORD }

/**
 * One capsule input on a [TextFieldState] held in plain memory (`remember`, never
 * `rememberTextFieldState`): no input is saved (ruling 9, B34). Each edit passes through [accept]
 * (the previous accepted text, the edited text, and whether an IME composition is open) and the
 * accepted text reaches [onValue]; the field follows [value] whenever the ViewModel changes it.
 * A filter that must see each edit's own change ranges (the code field) is an [inputTransformation]
 * instead: it runs on every user edit before the text reaches [accept].
 *
 * The IME action: with [next], Next moves focus to that field (the platform's default move when
 * it cannot take focus); otherwise [onIme] runs (Done submits where the Web's Enter submits the
 * form); with neither, the platform's default action runs. A handler never swallows the action.
 */
@Composable
internal fun AuthInput(
    value: String,
    onValue: (String) -> Unit,
    label: String,
    tag: String,
    kind: FieldKind,
    autofill: Autofill,
    enabled: Boolean,
    invalid: Boolean,
    errorText: String?,
    focus: FocusRequester,
    imeAction: ImeAction,
    onIme: (() -> Unit)?,
    modifier: Modifier = Modifier,
    next: FocusRequester? = null,
    placeholder: String? = null,
    prefix: String? = null,
    code: Boolean = false,
    selectAll: Int = 0,
    accept: (previous: String, text: String, composing: Boolean) -> String = { _, text, _ -> text },
    inputTransformation: InputTransformation? = null,
) {
    val colors = ArtVennDesign.colors
    val field = remember { TextFieldState(value) }
    val latestValue by rememberUpdatedState(value)
    val latestAccept by rememberUpdatedState(accept)
    val latestOnValue by rememberUpdatedState(onValue)
    LaunchedEffect(value) {
        if (field.text.toString() != value && field.composition == null) field.setTextAndPlaceCursorAtEnd(value)
    }
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() to (field.composition != null) }
            .drop(1)
            .collect { (text, composing) ->
                val accepted = latestAccept(latestValue, text, composing)
                if (accepted != text) field.setTextAndPlaceCursorAtEnd(accepted)
                if (accepted != latestValue) latestOnValue(accepted)
            }
    }
    LaunchedEffect(selectAll) {
        if (selectAll > 0) field.edit { selection = TextRange(0, length) }
    }
    val latestOnIme by rememberUpdatedState(onIme)
    val latestNext by rememberUpdatedState(next)
    val keyboardAction = remember {
        KeyboardActionHandler { performDefaultAction ->
            val target = latestNext
            val ime = latestOnIme
            when {
                target != null -> if (!target.tryFocus()) performDefaultAction()
                ime != null -> ime()
                else -> performDefaultAction()
            }
        }
    }
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    val textStyle = ArtVennDesign.type("input").copy(
        color = colors.getValue(if (enabled) "text-primary" else "text-disabled"),
        fontSize = if (code) CodeSize else ArtVennDesign.type("input").fontSize,
        letterSpacing = if (code) CODE_TRACKING.em else 0.em,
        fontFeatureSettings = if (code) "tnum" else null,
    )
    val keyboardOptions = KeyboardOptions(
        capitalization = KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = when (kind) {
            FieldKind.TEXT -> KeyboardType.Text
            FieldKind.EMAIL -> KeyboardType.Email
            FieldKind.PHONE -> KeyboardType.Phone
            FieldKind.NUMBER -> KeyboardType.Number
            FieldKind.PASSWORD -> KeyboardType.Password
        },
        imeAction = imeAction,
    )
    val fieldModifier = modifier
        .fillMaxWidth()
        .focusRequester(focus)
        .testTag(tag)
        .semantics {
            contentDescription = label
            when (autofill) {
                Autofill.USERNAME -> contentType = ContentType.Username
                Autofill.PASSWORD -> contentType = ContentType.Password
                Autofill.NEW_PASSWORD -> contentType = ContentType.NewPassword
                Autofill.ONE_TIME_CODE -> contentType = ContentType.SmsOtpCode
                Autofill.EMAIL -> contentType = ContentType.EmailAddress
                Autofill.PHONE -> contentType = ContentType.PhoneNumberNational
                Autofill.PERSON_NAME -> contentType = ContentType.PersonFullName
                Autofill.NONE -> contentDataType = ContentDataType.None
            }
            if (invalid && errorText != null) error(errorText)
        }
    val decorator = TextFieldDecorator { inner ->
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (code) CodeInputMinHeight else InputMinHeight)
                .clip(shape)
                .background(colors.getValue("background-muted"), shape)
                .border(BorderWidth, if (invalid) colors.getValue("error") else Color.Transparent, shape),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (prefix != null) {
                // The dial code sits 16 dp from the start, outside the editable text (aria-hidden).
                Text(
                    text = prefix,
                    style = ArtVennDesign.type("input").copy(color = colors.getValue("text-secondary")),
                    modifier = Modifier
                        .padding(start = ArtVennDesign.spacing.getValue(5))
                        .clearAndSetSemantics { },
                )
            }
            Box(
                Modifier.padding(
                    start = if (prefix != null) PhonePrefixPadding else ArtVennDesign.spacing.getValue(5),
                    end = ArtVennDesign.spacing.getValue(5),
                    top = ArtVennDesign.spacing.getValue(4),
                    bottom = ArtVennDesign.spacing.getValue(4),
                ),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (field.text.isEmpty() && placeholder != null) {
                    // The code placeholder keeps 16 sp and normal spacing.
                    Text(text = placeholder, style = ArtVennDesign.type("input").copy(color = colors.getValue("text-tertiary")))
                }
                inner()
            }
        }
    }
    if (kind == FieldKind.PASSWORD) {
        BasicSecureTextField(
            state = field,
            enabled = enabled,
            inputTransformation = inputTransformation,
            textStyle = textStyle,
            cursorBrush = SolidColor(colors.getValue("seal-red")),
            keyboardOptions = keyboardOptions,
            onKeyboardAction = keyboardAction,
            modifier = fieldModifier,
            decorator = decorator,
        )
    } else {
        BasicTextField(
            state = field,
            enabled = enabled,
            inputTransformation = inputTransformation,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = textStyle,
            cursorBrush = SolidColor(colors.getValue("seal-red")),
            keyboardOptions = keyboardOptions,
            onKeyboardAction = keyboardAction,
            modifier = fieldModifier,
            decorator = decorator,
        )
    }
}

/** Requests focus on this target; false when it is not attached or cannot take focus. */
internal fun FocusRequester.tryFocus(): Boolean = runCatching { requestFocus(FocusDirection.Enter) }.getOrDefault(false)

/** A field: its 15 sp label, the input, an optional hint and its error (13 sp, error color). */
@Composable
internal fun AuthField(
    label: String,
    error: String?,
    hint: String? = null,
    content: @Composable () -> Unit,
) {
    val colors = ArtVennDesign.colors
    Column(verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3))) {
        Text(
            text = label,
            style = ArtVennDesign.type("body").copy(fontSize = LabelSize, fontWeight = FontWeight(500)),
            color = colors.getValue("text-primary"),
        )
        content()
        if (hint != null) HintText(hint)
        if (error != null) FieldError(error)
    }
}

@Composable
internal fun HintText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = ArtVennDesign.type("body").copy(fontSize = SmallSize, lineHeight = 1.65.em),
        color = ArtVennDesign.colors.getValue("text-tertiary"),
        modifier = modifier,
    )
}

/** A field's error (`role=alert`): announced when it appears. */
@Composable
internal fun FieldError(text: String) {
    Text(
        text = text,
        style = ArtVennDesign.type("body").copy(fontSize = SmallSize, lineHeight = 1.65.em),
        color = ArtVennDesign.colors.getValue("error"),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
    )
}

/** The form error (`.error`): the tinted box with the error icon, announced when it appears. */
@Composable
internal fun FormError(text: String) {
    val colors = ArtVennDesign.colors
    val error = colors.getValue("error")
    val tint = error.copy(alpha = ERROR_TINT).compositeOver(colors.getValue("background-page"))
    Row(
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(ArtVennDesign.radii.getValue("lg")))
            .background(tint)
            .padding(ArtVennDesign.spacing.getValue(4))
            .testTag(SIGNIN_FORM_ERROR_TAG)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive },
    ) {
        Icon(ArtVennIcons.Error, contentDescription = null, tint = error, modifier = Modifier.padding(top = 2.dp).size(ErrorIconSize))
        Text(text = text, style = ArtVennDesign.type("body").copy(fontSize = NoticeSize, lineHeight = 1.65.em), color = error)
    }
}

/** The primary action (`.primary`, Button primary). Disabled: the disabled text color at 72%. */
@Composable
internal fun PrimaryAction(label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = ActionMinHeight)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .clip(shape)
            .background(colors.getValue("seal-red"), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = ArtVennDesign.spacing.getValue(7)),
    ) {
        Text(
            text = label,
            color = colors.getValue(if (enabled) "text-inverse" else "text-disabled"),
            style = ArtVennDesign.type("button").copy(fontSize = ArtVennDesign.type("body").fontSize),
            textAlign = TextAlign.Center,
        )
    }
}

/** A quiet button (Button quiet): at least 44 dp, transparent, in [color] (text primary by default). */
@Composable
internal fun QuietAction(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: String = "text-primary",
    textStyle: TextStyle = ArtVennDesign.type("button"),
    horizontalPadding: Dp = ArtVennDesign.spacing.getValue(3),
    focus: FocusRequester? = null,
) {
    val colors = ArtVennDesign.colors
    // A focus target (the Web returns focus to it): focusable in touch mode too, as a Web button is.
    val focusTarget = if (focus != null) Modifier.focusRequester(focus).focusProperties { canFocus = true } else Modifier
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minHeight = QuietMinHeight)
            .clip(RoundedCornerShape(ArtVennDesign.radii.getValue("full")))
            .then(focusTarget)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = horizontalPadding),
    ) {
        Text(
            text = label,
            color = colors.getValue(if (enabled) color else "text-disabled"),
            style = textStyle,
        )
    }
}

internal const val SIGNIN_FORM_ERROR_TAG = "signin-form-error"
