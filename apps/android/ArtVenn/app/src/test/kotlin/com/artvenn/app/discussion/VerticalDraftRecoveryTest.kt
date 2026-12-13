package com.artvenn.app.discussion

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.artvenn.app.data.KeystoreCredentialCipher
import com.artvenn.app.messages.LocalInbox
import com.artvenn.app.messages.ReadingStamp
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VerticalDraftRecoveryTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val folder = TemporaryFolder()

    @Test fun aNewWriterRestoresVerticalTextFromEncryptedStorageAfterItsVisitIsDestroyed() {
        val source = FakeDiscussionSources().apply {
            identity.value = IdentityState("user-" + "a".repeat(32), null, IdentityStatus.CONFIRMED, 1, 1)
        }
        val target = DiscussionTarget(DiscussionTargetType.CATALOG, "synthetic-catalog")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = KeystoreCredentialCipher { key }
        fun sources(): Lazy<DiscussionSources> {
            val inbox = LocalInbox(
                folder.root, "synthetic", { "entry" }, { true }, { ReadingStamp(1, 1, 1) }, cipher, cipher,
            )
            return lazyOf(object : DiscussionSources by source {
                override val drafts = DiscussionDraftStore(inbox, scope)
            })
        }
        val mounted = mutableStateOf<Lazy<DiscussionSources>?>(sources())
        try {
            rule.setContent {
                ArtVennTheme(ArtVennAppearance.LIGHT) {
                    mounted.value?.let {
                        CompositionLocalProvider(LocalDiscussionSources provides it) {
                            Box(Modifier.size(300.dp, 320.dp)) {
                                val presentation = rememberFeedColophonPresentation(target, true, true, {}, null, {})
                                Box(Modifier.matchParentSize()) { presentation.writer() }
                            }
                        }
                    }
                }
            }
            fun open() {
                rule.waitUntil(5_000) {
                    rule.onAllNodesWithContentDescription("写题跋").fetchSemanticsNodes().any {
                        !it.config.contains(SemanticsProperties.Disabled)
                    }
                }
                rule.onNodeWithContentDescription("写题跋").performClick()
            }
            open()
            val sample = "竖排题跋 2026"
            rule.onNodeWithTag(COLOPHON_EDITOR_TAG).performTextInput(sample)
            rule.waitUntil(5_000) {
                folder.root.walk().any { it.isFile && it.extension.isEmpty() && it.length() > 0L }
            }
            rule.runOnIdle { mounted.value = null }
            rule.onNodeWithTag(COLOPHON_EDITOR_TAG).assertDoesNotExist()
            rule.runOnIdle { mounted.value = sources() }
            open()
            rule.onNodeWithTag(COLOPHON_EDITOR_TAG).assert(
                SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(sample)),
            )
            assertTrue(source.writes.isEmpty() && source.replyWrites.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
