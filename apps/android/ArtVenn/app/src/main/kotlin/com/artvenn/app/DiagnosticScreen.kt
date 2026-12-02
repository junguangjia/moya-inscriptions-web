package com.artvenn.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.PublicApiContract

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DiagnosticScreen() {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = ArtVennDesign.surfaces["content"] ?: MaterialTheme.colorScheme.surface,
        contentColor = ArtVennDesign.colors["text-primary"] ?: MaterialTheme.colorScheme.onSurface,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize()
                .safeDrawingPadding()
                .semantics { testTagsAsResourceId = true }
                .testTag("diagnostic-scroll"),
            contentPadding = PaddingValues(diagnosticSpacing(5)),
            verticalArrangement = Arrangement.spacedBy(diagnosticSpacing(5)),
        ) {
            item("build") {
                Column {
                    Text("ArtVenn", style = ArtVennDesign.type("page-title"))
                    Text(BuildConfig.BUILD_TYPE, style = ArtVennDesign.type("metadata"))
                    Text("Public API ${PublicApiContract.version}", style = ArtVennDesign.type("metadata"))
                }
            }
            for (appearance in listOf(ArtVennAppearance.LIGHT, ArtVennAppearance.DARK)) {
                item(appearance.name) {
                    ArtVennTheme(appearance) {
                        DiagnosticPalette(appearance)
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticPalette(appearance: ArtVennAppearance) {
    val colors = ArtVennDesign.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = ArtVennDesign.surfaces["paper"] ?: MaterialTheme.colorScheme.surface,
        contentColor = colors["text-primary"] ?: MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(diagnosticSpacing(5)),
            verticalArrangement = Arrangement.spacedBy(diagnosticSpacing(3)),
        ) {
            Text(appearance.name, style = ArtVennDesign.type("section-title"))
            for (name in listOf("background-page", "text-primary", "seal-red", "success", "warning", "error")) {
                colors[name]?.let { Swatch(name, it) }
            }
            Swatch("glass-fallback", ArtVennDesign.opaqueGlassFallback)
            for (name in ArtVennDesign.typeNames) {
                Text(name, style = ArtVennDesign.type(name, editorial = name == "display" || name == "body"))
            }
        }
    }
}

@Composable
private fun Swatch(name: String, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(diagnosticSpacing(3))) {
        Box(
            Modifier.size(diagnosticSpacing(7)).background(color)
                .border(diagnosticSpacing(1), ArtVennDesign.colors["border-subtle"] ?: MaterialTheme.colorScheme.outlineVariant),
        )
        Text(name, style = ArtVennDesign.type("caption"))
    }
}

private fun diagnosticSpacing(index: Int): Dp = ArtVennDesign.spacing[index] ?: Dp(0f)
