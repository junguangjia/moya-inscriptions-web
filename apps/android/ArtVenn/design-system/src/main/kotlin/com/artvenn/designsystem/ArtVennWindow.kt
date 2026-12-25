package com.artvenn.designsystem

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsetsController
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

/** The current window, including a resized split or unfolded surface, owns the breakpoint. */
@Composable
public fun isArtVennTabletWindow(): Boolean {
    val width = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    // A wide landscape phone still uses the phone controls. An unfolded or
    // split display also needs enough current width to show the tablet controls.
    return LocalConfiguration.current.smallestScreenWidthDp >= 600 && width >= ArtVennDesign.breakpoints.getValue("tablet")
}

/**
 * What the activity needs so LIGHT, DARK and SYSTEM apply before the first frame, without a
 * flash of the other theme (M01, M08): call [apply] in `onCreate` with the stored preference
 * before `setContent`, and compose [ArtVennWindowEffect] inside the content so later changes
 * (a new preference, or the system night mode while SYSTEM is chosen) follow at once.
 */
public object ArtVennWindowAppearance {
    /** Resolves the appearance against a configuration's night mode. */
    public fun isDark(appearance: ArtVennAppearance, configuration: Configuration): Boolean =
        resolveDarkTheme(
            appearance,
            configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES,
        )

    /** The opaque paper window background (page token plus the paper texture tile). */
    @DrawableRes
    public fun paperBackground(dark: Boolean): Int =
        if (dark) R.drawable.artvenn_paper_dark else R.drawable.artvenn_paper_light

    /** Dark system bar icons on the light page, light icons on the dark page. */
    public fun systemBarsUseDarkIcons(dark: Boolean): Boolean = !dark

    /** Applies the window background and system bar icon contrast for [appearance]. */
    public fun apply(window: Window, appearance: ArtVennAppearance) {
        applyDark(window, isDark(appearance, window.context.resources.configuration))
    }

    /**
     * The per-app night mode matching [appearance], for [syncApplicationNightMode]. With it
     * the system starting window (and splash) on API 31+ already uses the chosen theme.
     */
    public fun applicationNightMode(appearance: ArtVennAppearance): Int =
        when (appearance) {
            ArtVennAppearance.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ArtVennAppearance.DARK -> UiModeManager.MODE_NIGHT_YES
            ArtVennAppearance.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
        }

    /**
     * Persists [appearance] as the app's night mode (API 31+) so the next cold start's
     * starting window matches it. Changing it updates the configuration of running
     * activities; call it when the stored preference changes, not on every frame.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    public fun syncApplicationNightMode(context: Context, appearance: ArtVennAppearance) {
        val manager = context.getSystemService(UiModeManager::class.java) ?: return
        manager.setApplicationNightMode(applicationNightMode(appearance))
    }

    internal fun applyDark(window: Window, dark: Boolean) {
        window.setBackgroundDrawableResource(paperBackground(dark))
        val darkIcons = systemBarsUseDarkIcons(dark)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (darkIcons) mask else 0, mask)
        } else {
            applyLegacyBars(window.decorView, darkIcons)
        }
    }

    @Suppress("DEPRECATION")
    private fun applyLegacyBars(decor: View, darkIcons: Boolean) {
        val mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        decor.systemUiVisibility =
            if (darkIcons) decor.systemUiVisibility or mask else decor.systemUiVisibility and mask.inv()
    }
}

/** Keeps the window background and system bars in step with the resolved appearance. */
@Composable
public fun ArtVennWindowEffect(appearance: ArtVennAppearance) {
    val view = LocalView.current
    val dark = resolveDarkTheme(appearance, isSystemInDarkTheme())
    if (!view.isInEditMode) {
        SideEffect {
            view.context.findActivity()?.window?.let { ArtVennWindowAppearance.applyDark(it, dark) }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
