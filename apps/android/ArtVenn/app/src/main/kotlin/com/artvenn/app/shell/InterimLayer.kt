package com.artvenn.app.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.artvenn.app.R
import com.artvenn.app.detail.DetailHeader
import com.artvenn.designsystem.ArtVennInterimState

/**
 * A layer whose content lands in a later slice of the increment: the Detail header with 返回 and
 * the neutral interim state (A1 ruling 1). Back and the layer rules already apply.
 */
@Composable
internal fun InterimLayer(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        DetailHeader(onBack)
        ArtVennInterimState(stringResource(R.string.interim_title), stringResource(R.string.interim_text))
    }
}
