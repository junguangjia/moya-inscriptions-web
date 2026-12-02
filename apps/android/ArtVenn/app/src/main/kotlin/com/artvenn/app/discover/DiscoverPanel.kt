package com.artvenn.app.discover

import androidx.activity.compose.ReportDrawn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennLoadingLine

/**
 * The 发现 feed's slot in the Home pager (M11 to M17). [active] is true while 发现 is the
 * selected feed of the visible 首页 with no layer above. This slice renders the loading line;
 * the Discover slice fills the panel, and moves [ReportDrawn] to the frame that first shows
 * cached cards or the loading state (M01).
 */
@Composable
fun DiscoverPanel(active: Boolean, contentPadding: PaddingValues, modifier: Modifier = Modifier) {
    ReportDrawn()
    Box(modifier.fillMaxSize().padding(contentPadding)) {
        ArtVennLoadingLine(stringResource(R.string.loading))
    }
}
