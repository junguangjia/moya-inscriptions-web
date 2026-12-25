package com.artvenn.app.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.artvenn.app.R
import com.artvenn.app.publishing.IllustratedChoice
import com.artvenn.app.publishing.PublishingPhoneFrame
import com.artvenn.app.publishing.PublishingPrint
import com.artvenn.designsystem.ArtVennDesign

/** A temporary choice over the current tab. The selected editor replaces it. */
@Composable
internal fun DiscussionCreateScreen(onBack: () -> Unit, onTopic: () -> Unit, onArticle: (() -> Unit)?) {
    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(ArtVennDesign.colors.getValue("background-page"))
                .testTag("discussion-create").windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            PublishingPhoneFrame(
                title = stringResource(R.string.discussion_create),
                backLabel = stringResource(R.string.publishing_back),
                onBack = onBack,
            ) {
                DiscussionChoices(onTopic, onArticle)
            }
        }
    }
}

@Composable
private fun DiscussionChoices(onTopic: () -> Unit, onArticle: (() -> Unit)?) {
    val space = ArtVennDesign.spacing
    val compact = LocalConfiguration.current.screenHeightDp <= 450
    Box(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = space.getValue(5))
            .padding(top = space.getValue(if (compact) 4 else 7), bottom = space.getValue(if (compact) 4 else 11)),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.widthIn(max = if (onArticle == null) 214.dp else 440.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(space.getValue(4)),
        ) {
            IllustratedChoice(
                PublishingPrint.THREAD, stringResource(R.string.discussion_tab_threads), Modifier.weight(1f), onTopic,
                label = stringResource(R.string.thread_proposal_action), compact = compact, large = true,
            )
            if (onArticle != null) IllustratedChoice(
                PublishingPrint.ARTICLE, stringResource(R.string.discussion_tab_topics), Modifier.weight(1f), onArticle,
                label = stringResource(R.string.article_editor_create), compact = compact, large = true,
            )
        }
    }
}
