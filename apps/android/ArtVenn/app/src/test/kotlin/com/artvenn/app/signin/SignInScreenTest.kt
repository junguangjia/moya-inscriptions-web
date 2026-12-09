package com.artvenn.app.signin

import com.artvenn.app.waitWithMainLooper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import com.artvenn.app.data.AuthResult
import com.artvenn.app.data.CAPABILITIES
import com.artvenn.app.data.LocalSignInSources
import com.artvenn.app.data.SignInSources
import com.artvenn.app.data.VerifyReply
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.app.shell.Destination
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.HealthStatus
import com.artvenn.reading.account.AddAdmission
import com.artvenn.reading.account.AddRefusal
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.PasswordIdentifier
import com.artvenn.reading.account.SignInMethod
import com.artvenn.reading.account.SignInMode
import com.artvenn.reading.account.VerifyAnswer
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The sign-in layer's semantics tree for each step and state (A2b B01 to B08, B12, B34). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SignInScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val sources = FakeSignInSources().apply {
        sendAnswer = AuthResult.Done(challengeAnswer(Instant.ofEpochMilli(System.currentTimeMillis() + 60_000).toString()))
    }

    private var shell by mutableStateOf(ShellState())

    /** The shell with the sign-in layer open over [opener] on [signInSources]. */
    private fun open(
        addAccount: Boolean = false,
        opener: List<ShellLayer> = emptyList(),
        signInSources: Lazy<SignInSources> = lazyOf(sources),
    ) {
        shell = ShellState(destination = Destination.USER, layers = opener)
        shell = ShellReducer.reduce(shell, ShellAction.OpenSignIn(addAccount))
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalSignInSources provides signInSources) {
                    ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
                }
            }
        }
        rule.waitForIdle()
    }

    /** The screen alone on a model the test drives. */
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

    private fun model(addAccount: Boolean = false): SignInViewModel {
        lateinit var model: SignInViewModel
        rule.runOnUiThread { model = SignInViewModel(sources, addAccount) }
        rule.waitForIdle()
        return model
    }

    private fun hasContentType(type: ContentType) = SemanticsMatcher.expectValue(SemanticsProperties.ContentType, type)

    @Test
    fun theIdentifierStepShowsPasswordSignInWithTheWebCopy() {
        open()
        assertEquals(ShellLayer.SignIn(), shell.topLayer)
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("登录")
        rule.onNodeWithTag(SIGNIN_SUBTITLE_TAG).assertTextEquals("已有账户可直接登录。")
        rule.onNodeWithContentDescription("返回原页面").assertIsEnabled()
        rule.onNodeWithTag(channelTag(com.artvenn.reading.account.AuthChannel.EMAIL)).assertIsSelected()
        rule.onNodeWithTag(channelTag(com.artvenn.reading.account.AuthChannel.PHONE)).assertIsNotSelected().assertIsEnabled()
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).assert(hasContentType(ContentType.Username))
        rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).assert(hasContentType(ContentType.Password))
        assertTrue(rule.onAllNodesWithText("邮箱地址").fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithText("密码").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).assertIsEnabled().assert(hasText("登录"))
        rule.onNodeWithText("验证码登录").assertIsEnabled()
        rule.onNodeWithText("忘记密码").assertIsEnabled()
        rule.onNodeWithText("还没有账户？").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("去注册").assertIsEnabled()
        // The appeal link waits for A3 (ruling 20).
        rule.onAllNodesWithText("账号受限？提出申诉").assertCountEquals(0)
    }

    @Test
    fun theCapabilityLoadingAndErrorStatesOfferRetry() {
        val gate = CompletableDeferred<Unit>()
        sources.capabilityGate = gate
        sources.capabilityAnswer = null
        open()
        rule.onNodeWithText("正在获取登录方式…").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).assertIsNotEnabled()
        gate.complete(Unit)
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodesWithText("暂时无法获取登录方式。").fetchSemanticsNodes().isNotEmpty() }
        sources.capabilityGate = null
        sources.capabilityAnswer = authCapabilities()
        rule.onNodeWithText("重试").performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodesWithText("暂时无法获取登录方式。").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).assertIsEnabled()
    }

    @Test
    fun theDevelopmentEmailFirstResponseEnablesSignInThroughTheAppGraph() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val healthSocket = AtomicReference<InetSocketAddress>()
        val connectionHeaders = CopyOnWriteArrayList<String?>()
        server.createContext("/health") { exchange ->
            healthSocket.set(exchange.remoteAddress)
            connectionHeaders += exchange.requestHeaders.getFirst("Connection")?.lowercase()
            exchange.respondWithJson("""{"status":"ok"}""")
        }
        server.createContext(CAPABILITIES) { exchange ->
            connectionHeaders += exchange.requestHeaders.getFirst("Connection")?.lowercase()
            // Model an adb reverse connection whose backend socket closed while the app was idle.
            if (exchange.remoteAddress == healthSocket.get()) {
                exchange.close()
            } else {
                exchange.respondWithJson(DEVELOPMENT_EMAIL_FIRST_CAPABILITIES)
            }
        }
        server.start()
        try {
            val graph = AppGraph(
                rule.activity,
                NetworkConfig(backendOrigin = "http://127.0.0.1:${server.address.port}", allowCleartext = true),
            )
            assertEquals(HealthStatus.OK, runBlocking { graph.publicApi.read { it.health() } }.status)
            open(signInSources = graph.signInSourcesHandle)
            val primaryReady = rule.onAllNodes(hasTestTag(SIGNIN_PRIMARY_TAG) and isEnabled())
            val capabilityError = rule.onAllNodesWithText("暂时无法获取登录方式。")
            rule.waitUntil(TIMEOUT_MS) {
                primaryReady.fetchSemanticsNodes().isNotEmpty() || capabilityError.fetchSemanticsNodes().isNotEmpty()
            }
            capabilityError.assertCountEquals(0)
            rule.onNodeWithTag(channelTag(AuthChannel.EMAIL)).assertIsSelected().assertIsEnabled()
            rule.onNodeWithTag(channelTag(AuthChannel.PHONE)).assertIsNotEnabled()
            rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).assert(hasText("登录")).assertIsEnabled()
            assertEquals(listOf("close", "close"), connectionHeaders.toList())
        } finally {
            server.stop(0)
        }
    }

    private fun HttpExchange.respondWithJson(json: String) {
        val body = json.encodeToByteArray()
        responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        sendResponseHeaders(200, body.size.toLong())
        responseBody.use { it.write(body) }
    }

    @Test
    fun aClientCheckShowsAtItsFieldAndARefusalInTheFormBox() {
        sources.passwordAnswer = FakeSignInSources.refused(401, "AUTH_INVALID_CREDENTIALS")
        open()
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performTextInput("not-an-email")
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("请输入有效的邮箱地址。").performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithTag(SIGNIN_FORM_ERROR_TAG).assertCountEquals(0)
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        // Typing clears the field's error.
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performTextInput("@example.test")
        rule.waitForIdle()
        rule.onAllNodesWithText("请输入有效的邮箱地址。").assertCountEquals(0)
        rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).performTextInput(SYNTHETIC_SECRET)
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodesWithTag(SIGNIN_FORM_ERROR_TAG).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(SIGNIN_FORM_ERROR_TAG).assert(hasText("账号或密码不正确，请重试或找回密码。"))
        assertEquals(ShellLayer.SignIn(), shell.topLayer)
    }

    @Test
    fun aSuccessfulSignInStoresTheGrantAndPopsBackToTheOpener() {
        open(opener = listOf(ShellLayer.Settings()))
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performTextInput(SYNTHETIC_EMAIL)
        rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).performTextInput(SYNTHETIC_SECRET)
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).performScrollTo().performClick()
        rule.waitWithMainLooper(TIMEOUT_MS) { shell.topLayer == ShellLayer.Settings() }
        assertEquals("password:email:$SYNTHETIC_EMAIL", sources.calls[1])
        assertEquals(1, sources.completed.size)
    }

    @Test
    fun theBackIconIsDisabledWhileAStepOtherThanSendIsPending() {
        val gate = CompletableDeferred<Unit>()
        sources.callGate = gate
        open()
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performTextInput(SYNTHETIC_EMAIL)
        rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).performTextInput(SYNTHETIC_SECRET)
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).assert(hasText("正在登录…")).assertIsNotEnabled()
        rule.onNodeWithTag(SIGNIN_BACK_TAG).assertIsNotEnabled()
        rule.onNodeWithText("验证码登录").assertIsNotEnabled()
        // System back does nothing either.
        onMain { rule.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(ShellLayer.SignIn(), shell.topLayer)
        gate.complete(Unit)
        rule.waitWithMainLooper(TIMEOUT_MS) { shell.layers.isEmpty() }
    }

    @Test
    fun backLeavesWithoutChange() {
        open()
        rule.onNodeWithTag(SIGNIN_BACK_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(shell.layers.isEmpty())
        assertTrue(sources.completed.isEmpty())
    }

    @Test
    fun theCodeStepShowsTheTargetCountdownAndASanitizedCode() {
        open()
        rule.onNodeWithText("验证码登录").performScrollTo().performClick()
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).assert(hasContentType(ContentType.EmailAddress))
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performTextInput(SYNTHETIC_EMAIL)
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).assert(hasText("发送验证码")).performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodesWithTag(SIGNIN_CODE_TAG).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("填写验证码")
        rule.onNodeWithTag(SIGNIN_TARGET_TAG).assert(hasText("已发送至 r***@example.test"))
        rule.onNodeWithText("修改账号").assertIsEnabled()
        rule.onNodeWithTag(SIGNIN_CODE_TAG).assert(hasContentType(ContentType.SmsOtpCode))
        rule.onNodeWithTag(SIGNIN_RESEND_TAG).assertIsNotEnabled()
            .assert(hasText("秒后可重发", substring = true))
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).assertIsNotEnabled()
        rule.onNodeWithTag(SIGNIN_CODE_TAG).performTextInput("12a34")
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_CODE_TAG).assert(hasText("1234"))
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).assertIsNotEnabled()
        // Typed digits append one at a time; a multi-character insert is a paste, which replaces.
        rule.onNodeWithTag(SIGNIN_CODE_TAG).performTextInput("5")
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_CODE_TAG).performTextInput("6")
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_CODE_TAG).assert(hasText("123456"))
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).assertIsEnabled().assert(hasText("登录"))
        // No auto-submit after six digits.
        assertTrue(sources.calls.none { it == "verify" })
        // Select all and paste a code sharing the first digits: the pasted code replaces it whole.
        rule.onNodeWithTag(SIGNIN_CODE_TAG).performTextInputSelection(TextRange(0, 6))
        rule.onNodeWithTag(SIGNIN_CODE_TAG).performTextInput("129999")
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_CODE_TAG).assert(hasText("129999"))
    }

    @Test
    fun theProfileStepShowsTheStudioPreviewAndTheAgreementRule() {
        val model = model()
        sources.verifyAnswer = AuthResult.Done(
            VerifyReply(VerifyAnswer("registration_required", false, SYNTHETIC_HANDOFF, "email", "r***@example.test"), null),
        )
        screen(model)
        onMain {
            model.changeMode(SignInMode.REGISTER)
            model.updateIdentifier(SYNTHETIC_EMAIL)
            model.submit()
        }
        rule.waitWithMainLooper(TIMEOUT_MS) { model.state.value.step == com.artvenn.reading.account.SignInStep.CODE }
        onMain {
            model.updateCode("123456")
            model.submit()
        }
        rule.waitWithMainLooper(TIMEOUT_MS) { model.state.value.step == com.artvenn.reading.account.SignInStep.PASSWORD }
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("设置密码")
        rule.onNodeWithText("6–20 个字符，包含大写字母和数字。").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).assert(hasContentType(ContentType.NewPassword))
        onMain {
            model.updatePassword(SYNTHETIC_SECRET)
            model.updatePasswordConfirm(SYNTHETIC_SECRET)
            model.submit()
        }
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("完善资料")
        rule.onNodeWithTag(SIGNIN_NICKNAME_TAG).assert(hasContentType(ContentType.PersonFullName))
        // The 斋号 fields stay out of autofill (ruling 27).
        rule.onNodeWithTag(SIGNIN_STUDIO_NAME_TAG).assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDataType, ContentDataType.None))
        rule.onNodeWithTag(SIGNIN_STUDIO_NAME_TAG).performScrollTo().performTextInput("听雨")
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_STUDIO_PREVIEW_TAG).assertTextEquals("听雨斋")
        // A sixth code point is dropped once no composition is open.
        rule.onNodeWithTag(SIGNIN_STUDIO_NAME_TAG).performTextInput("山房书屋")
        rule.waitForIdle()
        assertEquals("听雨山房书", model.state.value.studioName)
        rule.onNodeWithTag(SIGNIN_NICKNAME_TAG).performScrollTo().performTextInput("读者乙")
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).performScrollTo().assert(hasText("创建账户")).assertIsNotEnabled()
        rule.onNodeWithTag(SIGNIN_AGREE_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).assertIsEnabled()
        rule.onNodeWithText("返回并重新验证").performScrollTo().assertIsEnabled()
        // 注册说明 opens the Development draft (ruling 26); 返回填写 returns.
        rule.onNodeWithTag(SIGNIN_AGREEMENT_LINK_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("开发环境注册说明")
        rule.onNodeWithText("这是开发环境草稿，不是已批准的用户协议或隐私政策。").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(SIGNIN_AGREEMENT_BACK_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("完善资料")
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).performScrollTo().performClick()
        rule.waitWithMainLooper(TIMEOUT_MS) { model.state.value.step == com.artvenn.reading.account.SignInStep.AVATAR }
        // The avatar step: the default preview with the new name's initial and 跳过 only (slice 9).
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("设置头像")
        rule.onNodeWithContentDescription("默认头像").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("读").assertExists()
        rule.onNodeWithTag(SIGNIN_SKIP_TAG).assert(hasText("跳过")).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(model.state.value.closed)
        rule.onAllNodesWithText("选择照片").assertCountEquals(0)
    }

    @Test
    fun aMissingAgreementAndABadPasswordShowAtTheirFields() {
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
        rule.waitWithMainLooper(TIMEOUT_MS) { model.state.value.step == com.artvenn.reading.account.SignInStep.CODE }
        onMain {
            model.updateCode("123456")
            model.submit()
        }
        rule.waitWithMainLooper(TIMEOUT_MS) { model.state.value.step == com.artvenn.reading.account.SignInStep.PASSWORD }
        onMain {
            model.updatePassword("abc")
            model.updatePasswordConfirm("abc")
            model.submit()
        }
        rule.onNodeWithText("密码需要 6–20 个字符，包含大写字母和数字。").performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithTag(SIGNIN_FORM_ERROR_TAG).assertCountEquals(0)
        onMain {
            model.updatePassword(SYNTHETIC_SECRET)
            model.updatePasswordConfirm(SYNTHETIC_SECRET)
            model.submit()
            model.updateDisplayName("读者乙")
            model.submit()
        }
        rule.onNodeWithText("请先阅读并勾选注册说明。").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun addModeShowsItsTitleAndTheLocalLimitRefusal() {
        sources.admission = AddAdmission.Refused(AddRefusal.LIMIT)
        open(addAccount = true, opener = listOf(ShellLayer.Settings()))
        assertEquals(ShellLayer.SignIn(addAccount = true), shell.topLayer)
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("添加账号")
        rule.onNodeWithTag(SIGNIN_SUBTITLE_TAG).assertTextEquals("登录后切换到这个账户，当前账户仍可在“切换账号”中切回。")
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performTextInput(SYNTHETIC_EMAIL)
        rule.onNodeWithTag(SIGNIN_PASSWORD_TAG).performTextInput(SYNTHETIC_SECRET)
        rule.onNodeWithTag(SIGNIN_PRIMARY_TAG).performScrollTo().performClick()
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodesWithTag(SIGNIN_FORM_ERROR_TAG).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(SIGNIN_FORM_ERROR_TAG).assert(hasText("这台设备最多同时登录 3 个账户。请先在“切换账号”中移除一个账户，再添加。"))
        assertTrue(sources.calls.none { it.startsWith("password") })
    }

    @Test
    fun aRecoveryActionReplacesThePrimary() {
        val model = model()
        sources.verifyAnswer = FakeSignInSources.refused(409, "AUTH_CODE_EXPIRED")
        screen(model)
        onMain {
            model.changeMethod(SignInMethod.CODE)
            model.updateIdentifier(SYNTHETIC_EMAIL)
            model.submit()
        }
        rule.waitWithMainLooper(TIMEOUT_MS) { model.state.value.step == com.artvenn.reading.account.SignInStep.CODE }
        onMain {
            model.updateCode("123456")
            model.submit()
        }
        rule.waitUntil(TIMEOUT_MS) { rule.onAllNodesWithTag(SIGNIN_RECOVERY_TAG).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(SIGNIN_RECOVERY_TAG).assert(hasText("重新验证"))
        rule.onAllNodesWithTag(SIGNIN_PRIMARY_TAG).assertCountEquals(0)
        rule.onAllNodesWithTag(SIGNIN_RESEND_TAG).assertCountEquals(0)
        rule.onNodeWithTag(SIGNIN_FORM_ERROR_TAG).assert(hasText("验证码已过期，请重新获取。"))
        rule.onNodeWithTag(SIGNIN_RECOVERY_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_TITLE_TAG).assertTextEquals("登录")
    }

    @Test
    fun handleOnlySignInAndThePasswordOnlyNotice() {
        sources.capabilityAnswer = authCapabilities(
            profile = com.artvenn.reading.account.AuthProfileKind.PASSWORD_ONLY,
            identifiers = setOf(PasswordIdentifier.HANDLE),
        )
        open()
        assertTrue(rule.onAllNodesWithText("账号").fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithText("验证码登录、注册、找回密码和联系方式绑定暂不可用。请使用已开通的账号和密码登录。").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(SIGNIN_SUBTITLE_TAG).assertTextEquals("内测阶段暂不开放注册，已有账户可直接登录。")
        rule.onAllNodesWithTag(channelTag(com.artvenn.reading.account.AuthChannel.EMAIL)).assertCountEquals(0)
        rule.onNodeWithText("验证码登录").assertIsNotEnabled()
        rule.onNodeWithText("去注册").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun thePhoneChannelShowsTheDialCodeAndItsHint() {
        open()
        rule.onNodeWithText("验证码登录").performScrollTo().performClick()
        rule.onNodeWithTag(channelTag(com.artvenn.reading.account.AuthChannel.PHONE)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("手机号").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("仅支持中国大陆手机号（+86）。").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).assert(hasContentType(ContentType.PhoneNumberNational))
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).performTextInput("+86 138 0013 8000")
        rule.waitForIdle()
        rule.onNodeWithTag(SIGNIN_IDENTIFIER_TAG).assert(hasText(" 138 0013 8000"))
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
        // Raw Development response from GET /v1/community/auth/capabilities. Registration is omitted.
        const val DEVELOPMENT_EMAIL_FIRST_CAPABILITIES =
            """{"profile":"email-first","password":{"available":true,"identifiers":["email"],"reason":null},"email":{"available":true,"reason":null},"phone":{"available":false,"reason":"Phone sign-in is turned off in this acceptance profile."},"developmentOnly":true}"""
    }
}
