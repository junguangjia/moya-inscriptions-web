package com.artvenn.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import com.artvenn.model.PublicApiContract

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DiagnosticScreen() {
    Surface(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .semantics { testTagsAsResourceId = true }
                .testTag("diagnostic-scroll"),
        ) {
            item("build") {
                Column {
                    Text("ArtVenn", style = MaterialTheme.typography.headlineLarge)
                    Text(BuildConfig.BUILD_TYPE)
                    Text("Public API " + PublicApiContract.version)
                }
            }
        }
    }
}
