package com.artvenn.app.signin

import com.artvenn.app.waitWithMainLooper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.artvenn.app.data.AuthResult
import com.artvenn.app.data.VerifyReply
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.reading.account.SignInField
import com.artvenn.reading.account.SignInMethod
import com.artvenn.reading.account.SignInMode
import com.artvenn.reading.account.SignInStep
import com.artvenn.reading.account.VerifyAnswer
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The sign-in layer's IME actions and focus moves (sign-in spec 2.4, auth-flow.tsx:325-341 and
 * :910-962): Next moves to the next field, Done submits where the Web's Enter submits the form;
 * the avatar and reset-complete steps focus their h1; the 注册说明 view focuses its title and its
 * close returns focus to the 「注册说明」 button. Asserted on the semantics tree.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SignInFocusTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val sources = FakeSignInSources().apply {
        sendAnswer = AuthResult.Done(challengeAnswer(Instant.ofEpochMilli(System.currentTimeMillis() + 60_000).toString()))
    }

    private fun model(): SignInViewModel {
        lateinit var model: SignInViewModel
        rule.runOnUiThread { model = SignInViewModel(sources, addAccount = false) }
        rule.waitForIdle()
        return model
    }

    private fun screen(model: SignInViewModel) {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                val state by model.state.collectAsState()
                SignInScreen(state, model)
            }
        }
        rule.waitForIdle()
    }

    private fun onMain(block: () -> Unit) {
        rule.runOnUiThread(block)
        rule.waitForIdle()
    }

    private fun waitForStep(model: SignInViewModel, step: SignInStep) {
        rule.waitWithMainLooper(TIMEOUT_MS) { model.state.value.step == step }
        rule.waitForIdle()
    }

    /** A registration driven to its profile step. */
    private fun profileStep(): SignInViewModel {
        val model = model()
        screen(model)
        sources.verifyAnswer = AuthResult.Done(
            VerifyReply(VerifyAnswer("registration_required", false, SYNTHETIC_HANDOFF, "email", "r***@example.test"), null),
        )
        onMain {
            model.changeMode(SignInMode.REGISTER)
            model.updateIdentifier(SYNTHETIC_EMAIL)
            model.submit()
        }
        waitForStep(model, SignInStep.CODE)
        onMain {
            model.updateCode("123456")
            model.submit()
        }
        waitForStep(model, SignInStep.PASSWORD)
        onMain {
            model.updatePassword(SYNTHETIC_SECRET)
            model.updatePasswordConfirm(SYNTHETIC_SECRET)
            model.submit()
        }
        waitForStep(model, SignInStep.PROFILE)
        return model
    }

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    @Test
    fun passwordSignInNextMovesToThePasswordAndDoneSignsIn() {
        val model = model()
        screen(model)
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).assertIsFocused().performTextInput(SYNTHETIC_EMAIL)
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performImeAction()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).assertIsFocused()
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).assertIsNotFocused()
        assertTrue(sources.calls.none { it.startsWith("password") })
        rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).performTextInput(SYNTHETIC_SECRET)
        rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).performImeAction()
        rule.waitWithMainLooper(TIMEOUT_MS) { sources.calls.any { it.startsWith("password") } }
        assertEquals("password:email:$SYNTHETIC_EMAIL", sources.calls.first { it.startsWith("password") })
    }

    @Test
    fun codeSignInDoneOnTheIdentifierSendsTheCode() {
        val model = model()
        screen(model)
        onMain { model.changeMethod(SignInMethod.CODE) }
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).assertIsFocused().performTextInput(SYNTHETIC_EMAIL)
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performImeAction()
        waitForStep(model, SignInStep.CODE)
        assertEquals("send:sign_in", sources.calls.last { it.startsWith("send") })
        rule.onNodeWithTag(SIGNIN_CODE_TAG).assertIsFocused()
    }

    @Test
    fun anInvitationIdentifierNextMovesToTheInvitationAndDoneSends() {
        sources.capabilityAnswer = authCapabilities(registration = APPROVED.copy(invitationRequired = true))
        val model = model()
        screen(model)
        onMain { model.changeMode(SignInMode.REGISTER) }
        assertTrue(model.state.value.switches.invitationRequired)
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).assertIsFocused().performTextInput(SYNTHETIC_EMAIL)
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performImeAction()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_INVITATION_TAG).assertIsFocused()
        assertTrue(sources.calls.none { it.startsWith("send") })
        rule.onNodeWithTag(SIGNIN_INVITATION_TAG).performTextInput("A".repeat(22))
        rule.onNodeWithTag(SIGNIN_INVITATION_TAG).performImeAction()
        waitForStep(model, SignInStep.CODE)
        assertEquals("A".repeat(22), sources.lastInvitation)
    }

    @Test
    fun theProfileFieldsMoveOnAndTheStudioNameSubmits() {
        val model = profileStep()
        rule.onNodeWithTag(SIGNIN_NICKNAME_TAG).assertIsFocused().performTextInput("读者乙")
        rule.onNodeWithTag(SIGNIN_NICKNAME_TAG).performImeAction()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_STUDIO_NAME_TAG).assertIsFocused()
        // 名称 is the last text field: Done submits, and the missing agreement shows at its field.
        rule.onNodeWithTag(SIGNIN_STUDIO_NAME_TAG).performImeAction()
        rule.waitForIdle()
        assertEquals(SignInField.AGREEMENT, model.state.value.feedback?.field)
        rule.onNodeWithTag(SIGNIN_AGREE_TAG).performScrollTo().performClick()
        rule.onNodeWithTag(SIGNIN_STUDIO_NAME_TAG).performScrollTo().performTextInput("听雨")
        rule.onNodeWithTag(SIGNIN_STUDIO_NAME_TAG).performImeAction()
        rule.waitWithMainLooper(TIMEOUT_MS) { "register" in sources.calls }
        waitForStep(model, SignInStep.AVATAR)
    }

    @Test
    fun aCustomSuffixFollowsTheStudioNameAndSubmits() {
        val model = profileStep()
        onMain {
            model.updateDisplayName("读者乙")
            model.setAgreed(true)
        }
        rule.onNodeWithTag(SIGNIN_STUDIO_SELECT_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("其他").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_STUDIO_NAME_TAG).performScrollTo().performClick().performTextInput("听雨")
        rule.onNodeWithTag(SIGNIN_STUDIO_NAME_TAG).performImeAction()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_STUDIO_SUFFIX_TAG).assertIsFocused()
        assertTrue(sources.calls.none { it == "register" })
        rule.onNodeWithTag(SIGNIN_STUDIO_SUFFIX_TAG).performTextInput("山房")
        rule.onNodeWithTag(SIGNIN_STUDIO_SUFFIX_TAG).performImeAction()
        rule.waitWithMainLooper(TIMEOUT_MS) { "register" in sources.calls }
        assertEquals("山房", sources.lastRegistration?.second?.studioNameSuffix)
    }

    @Test
    fun thePasswordStepNextMovesToTheConfirmation() {
        val model = model()
        screen(model)
        sources.verifyAnswer = AuthResult.Done(
            VerifyReply(VerifyAnswer("registration_required", false, SYNTHETIC_HANDOFF, "email", "r***@example.test"), null),
        )
        onMain {
            model.changeMode(SignInMode.REGISTER)
            model.updateIdentifier(SYNTHETIC_EMAIL)
            model.submit()
        }
        waitForStep(model, SignInStep.CODE)
        onMain {
            model.updateCode("123456")
            model.submit()
        }
        waitForStep(model, SignInStep.PASSWORD)
        rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).assertIsFocused().performImeAction()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_PASSWORD_CONFIRM_TAG).assertIsFocused()
    }

    @Test
    fun theAvatarStepFocusesItsHeading() {
        val model = profileStep()
        onMain {
            model.updateDisplayName("读者乙")
            model.setAgreed(true)
            model.submit()
        }
        waitForStep(model, SignInStep.AVATAR)
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("设置头像").assert(isHeading).assertIsFocused()
    }

    @Test
    fun theResetCompleteStepFocusesItsHeading() {
        val model = model()
        screen(model)
        onMain {
            model.beginReset()
            model.updateIdentifier(SYNTHETIC_EMAIL)
            model.submit()
        }
        waitForStep(model, SignInStep.CODE)
        sources.verifyAnswer = AuthResult.Done(
            VerifyReply(VerifyAnswer("password_reset_required", false, SYNTHETIC_HANDOFF, "email", "r***@example.test"), null),
        )
        onMain {
            model.updateCode("123456")
            model.submit()
        }
        waitForStep(model, SignInStep.PASSWORD)
        onMain {
            model.updatePassword(SYNTHETIC_SECRET)
            model.updatePasswordConfirm(SYNTHETIC_SECRET)
            model.submit()
        }
        waitForStep(model, SignInStep.RESET_COMPLETE)
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("密码已重置").assert(isHeading).assertIsFocused()
    }

    @Test
    fun theAgreementViewFocusesItsTitleAndItsCloseReturnsToTheButton() {
        profileStep()
        rule.onNodeWithTag(SIGNIN_NICKNAME_TAG).assertIsFocused()
        rule.onNodeWithTag(SIGNIN_AGREEMENT_LINK_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("开发环境注册说明").assert(isHeading).assertIsFocused()
        rule.onNodeWithTag(SIGNIN_AGREEMENT_BACK_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("完善资料").assert(!isFocused())
        rule.onNodeWithTag(SIGNIN_AGREEMENT_LINK_TAG).assertIsFocused()
        rule.onNodeWithTag(SIGNIN_NICKNAME_TAG).assertIsNotFocused()
        // Again through the view's back icon: focus returns to the button once more.
        rule.onNodeWithTag(SIGNIN_AGREEMENT_LINK_TAG).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertIsFocused()
        rule.onNodeWithTag(SIGNIN_BACK_TAG).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_AGREEMENT_LINK_TAG).assertIsFocused()
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
