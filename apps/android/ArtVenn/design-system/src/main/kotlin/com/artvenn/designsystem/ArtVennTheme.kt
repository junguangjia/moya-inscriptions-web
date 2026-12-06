package com.artvenn.designsystem

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.em

public enum class ArtVennAppearance { LIGHT, DARK, SYSTEM }

/** LIGHT and DARK are explicit; SYSTEM follows the system night mode. */
public fun resolveDarkTheme(appearance: ArtVennAppearance, systemDark: Boolean): Boolean =
    when (appearance) {
        ArtVennAppearance.LIGHT -> false
        ArtVennAppearance.DARK -> true
        ArtVennAppearance.SYSTEM -> systemDark
    }

private val LocalArtVennPalette = staticCompositionLocalOf { GeneratedAndroidTokens.light }
private val LocalArtVennDark = staticCompositionLocalOf { false }
internal val LocalArtVennReducedMotion = staticCompositionLocalOf { false }

// The single switch for real backdrop blur on the navigation glass (D8, ADR 0007). Turning
// it off (for example when blur misses the P2 frame budget on the device) selects the
// opaque token fallback everywhere.
internal val LocalArtVennGlassBlur = staticCompositionLocalOf { true }

public object ArtVennDesign {
    public val spacing: Map<Int, Dp> get() = GeneratedAndroidTokens.spacing
    public val radii: Map<String, Dp> get() = GeneratedAndroidTokens.radii
    public val breakpoints: Map<String, Dp> get() = GeneratedAndroidTokens.breakpoints
    public val containers: Map<String, Dp> get() = GeneratedAndroidTokens.containers
    public val durationMs: Map<String, Int> get() = GeneratedAndroidTokens.durations
    public val easing: Map<String, CubicBezierEasing> get() = GeneratedAndroidTokens.easings
    public val materialTiers: List<String> get() = GeneratedAndroidTokens.glassTiers
    public val blur: Map<String, Dp> get() = GeneratedAndroidTokens.blur
    public val opacity: Map<String, Float> get() = GeneratedAndroidTokens.opacity
    public val articleLineHeight: Map<String, Float> get() = GeneratedAndroidTokens.articleLineHeight
    public val typeNames: Set<String> get() = GeneratedAndroidTokens.typography.keys

    public val colors: Map<String, Color>
        @Composable get() = LocalArtVennPalette.current.colors

    /** Whether the resolved appearance is dark (selects the dark paper tile and palette). */
    public val isDark: Boolean
        @Composable get() = LocalArtVennDark.current

    /** True when the system animator duration scale is 0: motion completes without animating. */
    public val reducedMotion: Boolean
        @Composable get() = LocalArtVennReducedMotion.current

    internal val shadows: Map<String, AndroidShadowToken>
        @Composable get() = LocalArtVennPalette.current.shadows

    internal val glass: AndroidGlassTokens
        @Composable get() = LocalArtVennPalette.current.glass

    public val surfaces: Map<String, Color>
        @Composable get() = LocalArtVennPalette.current.surfaces

    public val glassColors: Map<String, Color>
        @Composable get() = LocalArtVennPalette.current.glass.colors

    public val opaqueGlassFallback: Color
        @Composable get() {
            val paper = surfaces["content"] ?: MaterialTheme.colorScheme.surface
            return glassColors["fallback-background"]?.compositeOver(paper) ?: paper
        }

    public fun type(name: String, editorial: Boolean = false, largeScreen: Boolean = false): TextStyle {
        val typeScale = GeneratedAndroidTokens.typography[name] ?: return TextStyle.Default
        return TextStyle(
            fontFamily = GeneratedAndroidTokens.fonts.getValue(if (editorial) "editorial" else "interface"),
            fontSize = if (largeScreen) typeScale.desktopSize else typeScale.mobileSize,
            fontWeight = typeScale.weight,
            lineHeight = typeScale.lineHeight.em,
            letterSpacing = typeScale.letterSpacing,
        )
    }
}

/**
 * Applies the generated tokens for [appearance]. SYSTEM follows the system night mode live
 * (through the configuration). [glassBlurAllowed] is the single switch for real backdrop
 * blur on the navigation glass. Pair with [ArtVennWindowAppearance.apply] before
 * `setContent` so the window background and system bars match before the first frame.
 */
@Composable
public fun ArtVennTheme(
    appearance: ArtVennAppearance = ArtVennAppearance.SYSTEM,
    glassBlurAllowed: Boolean = true,
    content: @Composable () -> Unit,
) {
    val dark = resolveDarkTheme(appearance, isSystemInDarkTheme())
    val reducedMotion = rememberReducedMotion()
    val palette = when {
        !dark -> GeneratedAndroidTokens.light
        appearance == ArtVennAppearance.SYSTEM -> GeneratedAndroidTokens.systemDark
        else -> GeneratedAndroidTokens.dark
    }
    val colors = palette.colors
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val colorScheme = base.copy(
        primary = colors["seal-red"] ?: base.primary,
        onPrimary = colors["text-inverse"] ?: base.onPrimary,
        primaryContainer = colors["seal-red-muted"] ?: base.primaryContainer,
        onPrimaryContainer = colors["text-primary"] ?: base.onPrimaryContainer,
        surface = palette.surfaces["paper"] ?: base.surface,
        onSurface = colors["text-primary"] ?: base.onSurface,
        surfaceVariant = colors["background-muted"] ?: base.surfaceVariant,
        onSurfaceVariant = colors["text-secondary"] ?: base.onSurfaceVariant,
        outline = colors["border-default"] ?: base.outline,
        outlineVariant = colors["border-subtle"] ?: base.outlineVariant,
        error = colors["error"] ?: base.error,
    )
    val typography = Typography(
        displayLarge = ArtVennDesign.type("display"),
        headlineLarge = ArtVennDesign.type("page-title"),
        titleLarge = ArtVennDesign.type("section-title"),
        titleMedium = ArtVennDesign.type("card-title"),
        bodyLarge = ArtVennDesign.type("body"),
        bodyMedium = ArtVennDesign.type("body-small"),
        bodySmall = ArtVennDesign.type("caption"),
        labelLarge = ArtVennDesign.type("label"),
    )
    val defaultShapes = Shapes()
    val shapes = Shapes(
        extraSmall = ArtVennDesign.radii["xs"]?.let { RoundedCornerShape(it) } ?: defaultShapes.extraSmall,
        small = ArtVennDesign.radii["sm"]?.let { RoundedCornerShape(it) } ?: defaultShapes.small,
        medium = ArtVennDesign.radii["md"]?.let { RoundedCornerShape(it) } ?: defaultShapes.medium,
        large = ArtVennDesign.radii["lg"]?.let { RoundedCornerShape(it) } ?: defaultShapes.large,
    )
    CompositionLocalProvider(
        LocalArtVennPalette provides palette,
        LocalArtVennDark provides dark,
        LocalArtVennReducedMotion provides reducedMotion,
        LocalArtVennGlassBlur provides glassBlurAllowed,
    ) {
        MaterialTheme(colorScheme = colorScheme, typography = typography, shapes = shapes, content = content)
    }
}
