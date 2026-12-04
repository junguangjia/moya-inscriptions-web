package com.artvenn.app.qa

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.artvenn.app.ArtVennApplication
import com.artvenn.app.PreferenceTheme
import com.artvenn.app.R
import com.artvenn.app.appearance
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennWindowAppearance
import com.artvenn.designsystem.paperBackground
import com.artvenn.reading.DevicePreferences

// A row is at least 48 dp tall (the hit-target minimum, motion-and-accessibility.md).
private val RowMinHeight = 48.dp

/**
 * The "由于艺 QA" launcher entry (A1 ruling 3; debug build only): the minimal scenario switcher.
 * Choose the Search scenario, then a Catalog scenario opens the harness ([QaShellActivity]) with
 * both; Back returns here to switch. The labels are the Web harness's.
 */
class QaLauncherActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = (application as ArtVennApplication).graph.preferenceStore
        val first = store.latest ?: DevicePreferences()
        ArtVennWindowAppearance.apply(window, first.theme.appearance)
        setContent {
            PreferenceTheme(store.preferences, first) {
                QaScenarioChooser(
                    onOpen = { catalog, search -> startActivity(QaShellActivity.intent(this, catalog, search)) },
                    onSignIn = { entry ->
                        startActivity(QaShellActivity.intent(this, QaCatalogScenario.entries.first(), QaSearchScenarioName.DEFAULT, entry))
                    },
                )
            }
        }
    }
}

/**
 * The Search scenario choice and the Catalog scenario rows that open the harness, then the
 * sign-in entries (A2b slice 4), which open the harness with the sign-in layer on top.
 */
@Composable
internal fun QaScenarioChooser(
    onSignIn: (QaSignInEntry) -> Unit = {},
    onOpen: (QaCatalogScenario, QaSearchScenarioName) -> Unit,
) {
    var search by rememberSaveable { mutableStateOf(QaSearchScenarioName.DEFAULT) }
    val spacing = ArtVennDesign.spacing
    Column(
        Modifier
            .fillMaxSize()
            .paperBackground(ArtVennDesign.isDark)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = spacing.getValue(5), vertical = spacing.getValue(6)),
    ) {
        Heading(stringResource(R.string.qa_launcher_label), "page-title")
        Heading(stringResource(R.string.qa_search_scenario), "section-title", Modifier.padding(top = spacing.getValue(6)))
        Column(Modifier.selectableGroup()) {
            QaSearchScenarioName.entries.forEach { option ->
                Row(stringResource(option.label), selected = option == search) {
                    Modifier.selectable(selected = option == search, role = Role.RadioButton) { search = option }
                }
            }
        }
        Heading(stringResource(R.string.qa_catalog_scenario), "section-title", Modifier.padding(top = spacing.getValue(6)))
        QaCatalogScenario.entries.forEach { option ->
            Row(stringResource(option.label), selected = false) {
                Modifier.clickable(role = Role.Button) { onOpen(option, search) }
            }
        }
        Heading(stringResource(R.string.qa_sign_in_section), "section-title", Modifier.padding(top = spacing.getValue(6)))
        QaSignInEntry.entries.forEach { entry ->
            Row(stringResource(entry.label), selected = false) {
                Modifier.clickable(role = Role.Button) { onSignIn(entry) }
            }
        }
    }
}

@Composable
private fun Heading(text: String, style: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-primary"),
        style = ArtVennDesign.type(style),
        modifier = modifier.semantics { heading() },
    )
}

@Composable
private fun Row(text: String, selected: Boolean, interaction: () -> Modifier) {
    val colors = ArtVennDesign.colors
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .then(interaction())
            .padding(vertical = ArtVennDesign.spacing.getValue(2)),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = text,
            color = colors.getValue(if (selected) "seal-red" else "text-primary"),
            style = ArtVennDesign.type("body").copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
        )
    }
}
