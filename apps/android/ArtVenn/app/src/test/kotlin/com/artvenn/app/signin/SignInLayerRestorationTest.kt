package com.artvenn.app.signin

import com.artvenn.app.waitWithMainLooper
import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Parcel
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.artvenn.app.data.AuthResult
import com.artvenn.app.data.LocalSignInSources
import com.artvenn.app.shell.Destination
import com.artvenn.app.shell.LayerViewModelStores
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellRoute
import com.artvenn.app.shell.ShellViewModel
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.reading.account.SignInMethod
import com.artvenn.reading.account.SignInStep
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B34 through the real layer path: the sign-in layer in the shell of an activity, its ViewModel in
 * the [LayerViewModelStores] store of its identity. A configuration change (activity recreation)
 * keeps that ViewModel with its step and inputs; after process death (a fresh ViewModel store and
 * only the saved instance state) the shell restores the layer, which reopens at its first step
 * with no input, and nothing typed is in the saved state (ruling 9, criterion 4).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SignInLayerRestorationTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private val sources = FakeSignInSources().apply {
        sendAnswer = AuthResult.Done(challengeAnswer(Instant.ofEpochMilli(System.currentTimeMillis() + 60_000).toString()))
    }

    /** Sets the shell as each activity's content when it is created, as the product activity does. */
    private val host = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
            (activity as? ComponentActivity)?.let(::showShell)
        }

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    @Before
    fun register() {
        app.registerActivityLifecycleCallbacks(host)
    }

    @After
    fun unregister() {
        app.unregisterActivityLifecycleCallbacks(host)
    }

    private fun showShell(activity: ComponentActivity) {
        val shell = shellOf(activity)
        activity.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalSignInSources provides lazyOf(sources)) {
                    ShellRoute(shell)
                }
            }
        }
    }

    @Test
    fun theLayerKeepsItsStepAndInputAcrossRecreationAndStartsOverAfterProcessDeath() {
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.onActivity { activity ->
            shellOf(activity).dispatch(ShellAction.SelectDestination(Destination.USER))
            shellOf(activity).dispatch(ShellAction.OpenSignIn())
        }
        rule.waitForIdle()
        rule.onNodeWithText("验证码登录").performScrollTo().performClick()
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performTextInput(SYNTHETIC_EMAIL)
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { runCatching { rule.onNodeWithTag(SIGNIN_CODE_TAG).fetchSemanticsNode() }.isSuccess }
        rule.onNodeWithTag(SIGNIN_CODE_TAG).performTextInput(TYPED_CODE)
        rule.waitForIdle()
        val before = scenario.read(::signInModel)
        assertEquals(SignInStep.CODE, before.state.value.step)
        assertEquals(TYPED_CODE, before.state.value.code)

        // A configuration change: the activity is recreated and the layer store keeps the model.
        scenario.recreate()
        rule.waitForIdle()
        val kept = scenario.read(::signInModel)
        assertSame(before, kept)
        assertEquals(ShellLayer.SignIn(), scenario.read { shellOf(it).state.value.topLayer })
        val state = kept.state.value
        assertEquals(SignInStep.CODE, state.step)
        assertEquals(SignInMethod.CODE, state.method)
        assertEquals(SYNTHETIC_EMAIL, state.email)
        assertTrue(state.hasChallenge)
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("填写验证码")
        rule.onNodeWithTag(SIGNIN_TARGET_TAG).assert(hasText("已发送至 r***@example.test"))
        rule.onNodeWithTag(SIGNIN_CODE_TAG).assert(editableText(TYPED_CODE))

        // The reader leaves: the activity stops and saves its state, then the process dies. The
        // saved state holds the shell with the layer (its mode only) and nothing typed: searched in
        // its parcelled bytes, which include the composition's saveable values.
        scenario.moveToState(Lifecycle.State.CREATED)
        val last = scenario.read { activity ->
            Bundle().also { InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(activity, it) }
        }
        scenario.close()
        val parcelled = parcelledText(last)
        assertTrue(parcelled.contains("""{"destination":"user","layers":[{"type":"sign-in"}]}"""))
        // The composition's saveable values are in it too.
        assertTrue(parcelled.contains("SaveableStateRegistry"))
        assertFalse(parcelled.contains(SYNTHETIC_EMAIL))
        assertFalse(parcelled.contains(TYPED_CODE))

        // A new process: a fresh activity with a fresh ViewModel store and only the saved state.
        val restored = Robolectric.buildActivity(ComponentActivity::class.java).setup(last)
        try {
            val activity = restored.get()
            rule.waitWithMainLooper(TIMEOUT_MS) { shellOf(activity).state.value.topLayer == ShellLayer.SignIn() }
            rule.waitForIdle()
            val fresh = signInModel(activity)
            assertNotSame(before, fresh)
            val reopened = fresh.state.value
            assertEquals(SignInStep.IDENTIFIER, reopened.step)
            assertEquals(SignInMethod.PASSWORD, reopened.method)
            assertEquals("", reopened.email)
            assertEquals("", reopened.identifier)
            assertEquals("", reopened.code)
            assertEquals("", reopened.passwordText)
            assertFalse(reopened.hasChallenge)
            rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("登录")
            rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).assert(editableText(""))
            rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).assert(editableText(""))
        } finally {
            restored.pause().stop().destroy()
        }
    }

    private fun editableText(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(text))

    private companion object {
        const val TIMEOUT_MS = 5_000L

        /** A partial code (no auto-submit), distinctive enough to search the saved state for. */
        const val TYPED_CODE = "90817"

        val ShellFactory = viewModelFactory { initializer { ShellViewModel(createSavedStateHandle()) } }

        fun shellOf(activity: ComponentActivity): ShellViewModel = ViewModelProvider(activity, ShellFactory)[ShellViewModel::class.java]

        /** The sign-in layer's ViewModel, from the layer store of its identity (never created here). */
        fun signInModel(activity: ComponentActivity): SignInViewModel {
            val stores = ViewModelProvider(activity)[LayerViewModelStores::class.java]
            val identity = ShellLayer.SignIn().identity
            check(identity in stores.storeIdentities) { "The sign-in layer has no store" }
            return ViewModelProvider.create(stores.ownerFor(identity).viewModelStore, Absent)[SignInViewModel::class.java]
        }

        /** A saved state's parcelled bytes read as UTF-16 and as UTF-8, where a written string would show. */
        fun parcelledText(state: Bundle): String {
            val parcel = Parcel.obtain()
            try {
                parcel.writeBundle(state)
                val bytes = parcel.marshall()
                return String(bytes, Charsets.UTF_16LE) + String(bytes, Charsets.UTF_8)
            } finally {
                parcel.recycle()
            }
        }
    }
}

/** Reads from the activity on the main thread. */
private fun <T> ActivityScenario<ComponentActivity>.read(block: (ComponentActivity) -> T): T {
    var result: Result<T>? = null
    onActivity { result = runCatching { block(it) } }
    return checkNotNull(result).getOrThrow()
}

/** A factory that never creates: asking a store for a ViewModel it lacks fails instead. */
private object Absent : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T =
        throw IllegalStateException("${modelClass.simpleName} is not in the store")
}
