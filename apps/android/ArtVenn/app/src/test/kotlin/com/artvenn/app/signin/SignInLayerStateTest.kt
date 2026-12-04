package com.artvenn.app.signin

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import com.artvenn.app.shell.Destination
import com.artvenn.app.shell.SettingsChild
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellState
import com.artvenn.app.shell.ShellStateCodec
import com.artvenn.app.shell.ShellViewModel
import com.artvenn.app.shell.ViewerOwner
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The sign-in layer in the shell (B01, B34, ruling 9, criterion 4): where it opens, what the saved
 * shell keeps of it (only the add-mode flag), and that nothing the reader typed reaches the saved
 * instance state. Recreation and process death through the real layer path are in
 * [SignInLayerRestorationTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SignInLayerStateTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theLayerOpensOverItsOpenersOnlyAndAddModeOnlyOverSettings() {
        val bare = ShellState(destination = Destination.USER)
        assertEquals(listOf(ShellLayer.SignIn()), ShellReducer.reduce(bare, ShellAction.OpenSignIn()).layers)
        assertSame(bare, ShellReducer.reduce(bare, ShellAction.OpenSignIn(addAccount = true)))
        val settings = ShellState(layers = listOf(ShellLayer.Settings(SettingsChild.DISPLAY)))
        assertEquals(ShellLayer.SignIn(addAccount = true), ShellReducer.reduce(settings, ShellAction.OpenSignIn(addAccount = true)).topLayer)
        val profile = ShellState(layers = listOf(ShellLayer.Profile("user-" + "c".repeat(32))))
        assertEquals(ShellLayer.SignIn(), ShellReducer.reduce(profile, ShellAction.OpenSignIn()).topLayer)
        val detail = ShellState(layers = listOf(ShellLayer.Detail("catalog-one")))
        assertEquals(ShellLayer.SignIn(), ShellReducer.reduce(detail, ShellAction.OpenSignIn()).topLayer)
        for (refused in listOf(
            ShellState(layers = listOf(ShellLayer.Search)),
            ShellState(layers = listOf(ShellLayer.Detail("catalog-one"), ShellLayer.Viewer(ViewerOwner.Detail("catalog-one"), "m"))),
            ShellState(layers = listOf(ShellLayer.SignIn())),
        )) {
            assertSame(refused, ShellReducer.reduce(refused, ShellAction.OpenSignIn()))
        }
        // Back and the layer's own close pop it back to the opener.
        val open = ShellReducer.reduce(profile, ShellAction.OpenSignIn())
        assertEquals(profile, ShellReducer.reduce(open, ShellAction.Back))
        assertEquals(profile, ShellReducer.reduce(open, ShellAction.CloseLayer("sign-in")))
    }

    @Test
    fun theSavedShellKeepsOnlyTheLayerAndItsMode() {
        val state = ShellState(layers = listOf(ShellLayer.Settings(), ShellLayer.SignIn(addAccount = true)))
        val saved = ShellStateCodec.encode(state)
        assertEquals("""{"layers":[{"type":"settings"},{"type":"sign-in","addAccount":true}]}""", saved)
        assertEquals(state, ShellStateCodec.decode(saved))
        val handle = SavedStateHandle(mapOf(ShellViewModel.KEY to saved))
        val model = ShellViewModel(handle, kotlinx.coroutines.Dispatchers.Unconfined)
        assertEquals(state, model.state.value)
    }

    @Test
    fun nothingTypedReachesTheSavedInstanceState() {
        val sources = FakeSignInSources()
        lateinit var model: SignInViewModel
        rule.runOnUiThread { model = SignInViewModel(sources, addAccount = false) }
        val registry = SaveableStateRegistry(restoredValues = null) { true }
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                    val state by model.state.collectAsState()
                    SignInScreen(state, model)
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performTextInput(SYNTHETIC_EMAIL)
        rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).performTextInput(SYNTHETIC_SECRET)
        rule.waitForIdle()
        assertEquals(SYNTHETIC_SECRET, model.state.value.passwordText)
        val saved = registry.performSave().toString()
        assertFalse(saved, saved.contains(SYNTHETIC_SECRET))
        assertFalse(saved, saved.contains(SYNTHETIC_EMAIL))
    }
}
