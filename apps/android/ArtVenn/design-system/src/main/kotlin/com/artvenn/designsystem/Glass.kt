package com.artvenn.designsystem

import android.app.ActivityManager
import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.graphics.BlurMaskFilter
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeEffectDrawScope
import dev.chrisbanes.haze.HazeEffectFactory
import dev.chrisbanes.haze.HazeEffectRenderer
import dev.chrisbanes.haze.HazeEffectRuntimeDrawScope
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * How the regular Functional Glass of the navigation surfaces renders (D8, ADR 0007).
 * BLUR: real backdrop blur with the regular tint. FALLBACK: the opaque token fallback.
 * HIGH_CONTRAST: the Web's reduced-transparency / more-contrast treatment (elevated surface,
 * strong border, no highlight), which is opaque too.
 */
public enum class GlassMode { BLUR, FALLBACK, HIGH_CONTRAST }

/** The first API level with RenderEffect backdrop blur. */
public const val GLASS_BLUR_MIN_SDK: Int = Build.VERSION_CODES.S

/**
 * Real blur on API 31 and above unless the device is low-RAM, the high-contrast text setting
 * is on, or blur is switched off by the caller (the single switch for "blur misses P2");
 * otherwise the opaque fallback (M30).
 */
public fun resolveGlassMode(
    sdkInt: Int,
    lowRamDevice: Boolean,
    highContrastText: Boolean,
    blurAllowed: Boolean,
): GlassMode =
    when {
        highContrastText -> GlassMode.HIGH_CONTRAST
        sdkInt < GLASS_BLUR_MIN_SDK || lowRamDevice || !blurAllowed -> GlassMode.FALLBACK
        else -> GlassMode.BLUR
    }

/**
 * CSS `blur(σ)` takes the Gaussian standard deviation; Android's blur radius maps to
 * σ = 0.57735 r + 0.5 (Skia's convertRadiusToSigma), so r = (σ − 0.5) / 0.57735.
 */
public fun cssBlurToAndroidRadius(sigmaPx: Float): Float = max(0f, (sigmaPx - 0.5f) / 0.57735f)

/** The glass mode for this device and the theme's blur switch, following setting changes. */
@Composable
public fun rememberGlassMode(): GlassMode {
    val context = LocalContext.current
    val blurAllowed = LocalArtVennGlassBlur.current
    val lowRam = remember(context) {
        context.getSystemService(ActivityManager::class.java)?.isLowRamDevice ?: true
    }
    val highContrast = rememberHighContrastText(context)
    return resolveGlassMode(Build.VERSION.SDK_INT, lowRam, highContrast, blurAllowed)
}

// The pre-API 36 secure setting behind the high-contrast text switch.
private const val HIGH_TEXT_CONTRAST_SETTING = "high_text_contrast_enabled"

@Composable
private fun rememberHighContrastText(context: Context): Boolean {
    var enabled by remember(context) { mutableStateOf(readHighContrastText(context)) }
    DisposableEffect(context) {
        val update = { enabled = readHighContrastText(context) }
        val dispose = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            observeHighContrast(context, update)
        } else {
            observeSecureFlag(context.contentResolver, update)
        }
        onDispose { dispose() }
    }
    return enabled
}

private fun observeSecureFlag(resolver: ContentResolver, update: () -> Unit): () -> Unit {
    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = update()
    }
    val registered = runCatching {
        resolver.registerContentObserver(Settings.Secure.getUriFor(HIGH_TEXT_CONTRAST_SETTING), false, observer)
    }.isSuccess
    return { if (registered) resolver.unregisterContentObserver(observer) }
}

@RequiresApi(Build.VERSION_CODES.BAKLAVA)
private fun observeHighContrast(context: Context, update: () -> Unit): () -> Unit {
    val manager = context.getSystemService(AccessibilityManager::class.java) ?: return {}
    val listener = AccessibilityManager.HighContrastTextStateChangeListener { update() }
    manager.addHighContrastTextStateChangeListener(Executor { it.run() }, listener)
    return { manager.removeHighContrastTextStateChangeListener(listener) }
}

private fun readHighContrastText(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
        context.getSystemService(AccessibilityManager::class.java)?.isHighContrastTextEnabled ?: false
    } else {
        readSecureFlag(context.contentResolver)
    }

private fun readSecureFlag(resolver: ContentResolver): Boolean =
    runCatching { Settings.Secure.getInt(resolver, HIGH_TEXT_CONTRAST_SETTING, 0) == 1 }.getOrDefault(false)

/** The content behind the navigation glass, sampled for its backdrop blur. */
@Stable
public class GlassBackdrop internal constructor(internal val haze: HazeState)

@Composable
public fun rememberGlassBackdrop(): GlassBackdrop {
    val state = rememberHazeState()
    return remember(state) { GlassBackdrop(state) }
}

/** Marks the content that the navigation glass blurs (the destination pager). */
public fun Modifier.glassBackdropSource(backdrop: GlassBackdrop): Modifier = hazeSource(backdrop.haze)

// ---------------------------------------------------------------------------
// Painting

@Immutable
internal class GlassLook(
    val background: Color,
    val border: Color,
    val highlight: AndroidHighlightToken?,
    val shadow: AndroidShadowToken?,
    val blur: Boolean,
)

/** Token values of the regular glass tier for [mode]. */
@Composable
internal fun glassLook(mode: GlassMode, border: Color? = null): GlassLook {
    val glass = ArtVennDesign.glass
    val colors = glass.colors
    val paper = ArtVennDesign.surfaces.getValue("content")
    return when (mode) {
        GlassMode.BLUR -> GlassLook(
            background = colors.getValue("regular-background"),
            border = border ?: colors.getValue("border"),
            highlight = glass.highlight,
            shadow = glass.shadow,
            blur = true,
        )
        GlassMode.FALLBACK -> GlassLook(
            background = colors.getValue("fallback-background").compositeOver(paper),
            border = border ?: colors.getValue("border"),
            highlight = glass.highlight,
            shadow = glass.shadow,
            blur = false,
        )
        GlassMode.HIGH_CONTRAST -> GlassLook(
            background = ArtVennDesign.surfaces.getValue("elevated"),
            border = colors.getValue("border-strong"),
            highlight = null,
            shadow = glass.shadow,
            blur = false,
        )
    }
}

/** The token shadow a functional-glass control casts: the glass shadow, or the dialog shadow. */
public enum class GlassShadow { GLASS, DIALOG }

/**
 * The regular Functional Glass of a control (`.yoyi-functional-glass` in
 * packages/ui/src/styles.css) resolved for a [GlassMode]: the tint, the border, the 135°
 * highlight and the shadow, all from tokens. BLUR paints the regular tint, FALLBACK the opaque
 * fallback over the paper, HIGH_CONTRAST the elevated surface with the strong border and no
 * highlight. Controls sit over the opaque page, so the surface samples no backdrop: the regular
 * tint over a flat page is what the blur would show (A1 keeps real blur to the bottom bar).
 */
@Immutable
public class FunctionalGlass internal constructor(internal val look: GlassLook)

/**
 * [FunctionalGlass] for [mode]. [border] replaces the glass border (a control's own border
 * color, as CSS modules override it) except in HIGH_CONTRAST, which keeps the strong border.
 */
@Composable
public fun functionalGlass(
    mode: GlassMode = rememberGlassMode(),
    border: Color? = null,
    shadow: GlassShadow = GlassShadow.GLASS,
): FunctionalGlass {
    val base = glassLook(mode, border)
    val cast = when (shadow) {
        GlassShadow.GLASS -> base.shadow
        GlassShadow.DIALOG -> ArtVennDesign.shadows["shadow-dialog"]
    }
    return FunctionalGlass(GlassLook(base.background, base.border, base.highlight, cast, blur = false))
}

/** Paints [glass] as a pill (radius = half the height), clipping the content to it. */
public fun Modifier.functionalGlassPill(glass: FunctionalGlass): Modifier =
    cssShadow(glass.look.shadow, FullPill).glassBody(glass.look, FullPill, backdrop = null, blurRadius = 0.dp)

/** A pill (radius = half height) inside a layer of [size]. */
internal fun interface GlassGeometry {
    fun bounds(size: Size, density: Density): RoundRect
}

internal val FullPill = GlassGeometry { size, _ ->
    RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.minDimension / 2f))
}

private class GeometryShape(private val geometry: GlassGeometry) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(geometry.bounds(size, density))
}

/**
 * The CSS box-shadow of the glass (and of other token shadows): drawn outside the shape
 * only, as CSS clips an outer shadow inside the border box. CSS blur radius B is 2σ.
 */
internal fun Modifier.cssShadow(shadow: AndroidShadowToken?, geometry: GlassGeometry, alpha: () -> Float = { 1f }): Modifier =
    if (shadow == null) {
        this
    } else {
        drawWithCache {
            val bounds = geometry.bounds(size, this)
            val clip = Path().apply { addRoundRect(bounds) }.asAndroidPath()
            val x = shadow.x.toPx()
            val y = shadow.y.toPx()
            val sigma = shadow.blur.toPx() / 2f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                if (sigma > 0.5f) maskFilter = BlurMaskFilter(cssBlurToAndroidRadius(sigma), BlurMaskFilter.Blur.NORMAL)
            }
            onDrawBehind {
                val opacity = alpha()
                if (opacity <= 0f) return@onDrawBehind
                paint.color = shadow.color.copy(alpha = shadow.color.alpha * opacity).toArgb()
                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas
                    native.save()
                    native.clipOutPath(clip)
                    native.translate(x, y)
                    native.drawRoundRect(
                        bounds.left, bounds.top, bounds.right, bounds.bottom,
                        bounds.topLeftCornerRadius.x, bounds.topLeftCornerRadius.y, paint,
                    )
                    native.restore()
                }
            }
        }
    }

/**
 * The glass body: clipped to [geometry] (a layer property, so a morphing geometry changes
 * no layout), with the backdrop blur when [look] asks for it, the tint, the 135° highlight
 * and the 1 px border.
 */
internal fun Modifier.glassBody(
    look: GlassLook,
    geometry: GlassGeometry,
    backdrop: GlassBackdrop?,
    blurRadius: Dp,
    geometryKey: () -> Float = { 0f },
): Modifier {
    val clipped = graphicsLayer {
        geometryKey()
        shape = GeometryShape(geometry)
        clip = true
    }
    val blurred = if (look.blur && backdrop != null && Build.VERSION.SDK_INT >= GLASS_BLUR_MIN_SDK) {
        clipped.hazeEffect(
            ArtVennBlurFactory,
            HazeInput.Sources(backdrop.haze),
            GlassBlurStyle(blurRadius, GeneratedAndroidTokens.glassSaturation ?: 1f),
        )
    } else {
        clipped
    }
    return blurred.drawBehind {
        geometryKey()
        val bounds = geometry.bounds(size, this)
        drawRect(look.background)
        look.highlight?.let { drawCssGradient(it, bounds) }
        val stroke = 1.dp.toPx()
        val inset = stroke / 2f
        val radius = max(0f, bounds.topLeftCornerRadius.x - inset)
        drawRoundRect(
            color = look.border,
            topLeft = Offset(bounds.left + inset, bounds.top + inset),
            size = Size(bounds.width - stroke, bounds.height - stroke),
            cornerRadius = CornerRadius(radius),
            style = Stroke(width = stroke),
        )
    }
}

/** CSS `linear-gradient(<angle>deg, stops)` over [bounds]. */
private fun DrawScope.drawCssGradient(token: AndroidHighlightToken, bounds: RoundRect) {
    val radians = Math.toRadians(token.angle.toDouble())
    val dx = sin(radians).toFloat()
    val dy = -cos(radians).toFloat()
    val length = abs(bounds.width * dx) + abs(bounds.height * dy)
    val center = Offset(bounds.left + bounds.width / 2f, bounds.top + bounds.height / 2f)
    val half = Offset(dx * length / 2f, dy * length / 2f)
    drawRoundRect(
        brush = Brush.linearGradient(
            colorStops = token.stops.toTypedArray(),
            start = center - half,
            end = center + half,
        ),
        topLeft = Offset(bounds.left, bounds.top),
        size = Size(bounds.width, bounds.height),
        cornerRadius = bounds.topLeftCornerRadius,
    )
}

// ---------------------------------------------------------------------------
// Backdrop blur on Haze's capture: a renderer that draws the sampled backdrop through a
// RenderEffect (CSS blur(20px) saturate(1.16) of the regular tier).

@Immutable
internal data class GlassBlurStyle(val radius: Dp, val saturation: Float)

private object ArtVennBlurFactory : HazeEffectFactory<GlassBlurStyle> {
    override fun createRenderer(): HazeEffectRenderer<GlassBlurStyle> = ArtVennBlurRenderer()
}

private class ArtVennBlurRenderer : HazeEffectRenderer<GlassBlurStyle> {
    private var layer: GraphicsLayer? = null
    private var graphics: GraphicsContext? = null
    private var applied: Pair<GlassBlurStyle, Float>? = null

    override fun HazeEffectDrawScope.draw(style: GlassBlurStyle) {
        val runtime = this as? HazeEffectRuntimeDrawScope
        if (runtime == null || Build.VERSION.SDK_INT < GLASS_BLUR_MIN_SDK) {
            drawInput()
            return
        }
        val context = runtime.requireGraphicsContext()
        val target = layer ?: context.createGraphicsLayer().also {
            layer = it
            graphics = context
        }
        val key = style to density
        if (applied != key) {
            target.renderEffect = blurEffect(style.radius.toPx(), style.saturation)
            applied = key
        }
        target.record {
            val recording = this
            with(runtime) { recording.drawInput() }
        }
        drawLayer(target)
    }

    override fun dispose() {
        layer?.let { graphics?.releaseGraphicsLayer(it) }
        layer = null
        graphics = null
        applied = null
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun blurEffect(sigmaPx: Float, saturation: Float): androidx.compose.ui.graphics.RenderEffect {
    val radius = cssBlurToAndroidRadius(sigmaPx)
    val blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
    val matrix = android.graphics.ColorMatrix().apply { setSaturation(saturation) }
    return RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix), blur).asComposeRenderEffect()
}
