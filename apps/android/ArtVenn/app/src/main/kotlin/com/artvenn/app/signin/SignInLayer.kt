package com.artvenn.app.signin

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.appeal.LocalRestrictedAppealSources
import com.artvenn.app.appeal.RestrictedAppealLayer
import com.artvenn.app.data.LocalProfileMediaSources
import com.artvenn.app.data.LocalSignInSources
import com.artvenn.app.data.SignInSources
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.reading.account.AuthBuild

/**
 * The sign-in layer (A2b B01). Its ViewModel lives in the layer's own store: it survives rotation
 * and is cleared when the layer closes. Nothing of it is saved, so after process death the layer
 * reopens at its first step with no input kept (ruling 9). Success and 返回原页面 pop the layer
 * back to its opener, whose state the shell kept; the guest action is never resumed (ruling 5).
 * System and predictive back act as the back icon: nothing while a step other than send is
 * pending, and the agreement view closes first.
 */
@Composable
internal fun SignInLayer(layer: ShellLayer.SignIn, onAction: (ShellAction) -> Unit) {
    val sources = LocalSignInSources.current ?: remember { lazyOf(UnavailableSignInSources) }
    val owner = LocalViewModelStoreOwner.current
    val model = signInViewModel(sources, layer.addAccount, owner)
    val state by model.state.collectAsStateWithLifecycle()
    val profileSources = LocalProfileMediaSources.current
    val appeal = LocalRestrictedAppealSources.current
    var restricted by remember { mutableStateOf(false) }
    if (restricted && appeal != null) {
        RestrictedAppealLayer(appeal) { restricted = false }
        return
    }
    LaunchedEffect(state.closed) {
        if (state.closed) onAction(ShellAction.CloseLayer(layer.identity))
    }
    BackHandler(enabled = !state.closed) {
        when {
            state.agreementOpen -> model.closeAgreement()
            else -> model.returnToSource()
        }
    }
    // B06: the avatar step through the avatar editor, once the new account exists.
    val created = state.createdAccountId
    val avatarStep: (@Composable () -> Unit)? = if (profileSources != null && created != null) {
        {
            RegistrationAvatar(
                sources = profileSources,
                accountId = created,
                name = state.createdName,
                owner = owner,
                onChoosePhoto = { photo -> onAction(ShellAction.OpenAvatarEditor(photo)) },
                onComplete = model::completeAvatar,
            )
        }
    } else {
        null
    }
    val openAppeal: (() -> Unit)? = if (appeal == null || layer.addAccount) null else ({ restricted = true })
    SignInScreen(state, model, avatarStep, openAppeal)
}

@Composable
private fun signInViewModel(sources: Lazy<SignInSources>, addAccount: Boolean, owner: ViewModelStoreOwner?): SignInViewModel {
    val factory = remember(sources, addAccount) { viewModelFactory { initializer { SignInViewModel(sources.value, addAccount) } } }
    return if (owner != null) viewModel(viewModelStoreOwner = owner, factory = factory) else viewModel(factory = factory)
}

/** No sign-in sources (a surface without the graph): capabilities never load, nothing is sent. */
private val UnavailableSignInSources: SignInSources = object : SignInSources {
    override val build: AuthBuild = AuthBuild.RELEASE

    override suspend fun capabilities() = null

    override suspend fun sendChallenge(
        channel: com.artvenn.reading.account.AuthChannel,
        purpose: String,
        identifier: String,
        invitationCode: String?,
        key: String,
    ) = unavailable()

    override suspend fun verify(challengeId: String, code: String, continuation: String, key: String) = unavailable()

    override suspend fun passwordSignIn(
        channel: com.artvenn.reading.account.PasswordIdentifier,
        identifier: String,
        password: String,
        key: String,
    ) = unavailable()

    override suspend fun register(
        handoff: String,
        displayName: String,
        password: String,
        studio: com.artvenn.reading.account.StudioNameWrite,
        agreementVersion: String?,
        key: String,
    ) = unavailable()

    override suspend fun resetPassword(handoff: String, password: String, key: String) = unavailable()

    override suspend fun admitAddition() =
        com.artvenn.reading.account.AddAdmission.Refused(com.artvenn.reading.account.AddRefusal.STATE_UNAVAILABLE)

    override suspend fun completeSignIn(
        grant: com.artvenn.reading.account.SessionGrant,
        kind: com.artvenn.reading.account.SignInKind,
        uncounted: Set<String>,
    ) = com.artvenn.reading.account.SignInCompletion.StoreUnavailable

    private fun unavailable() = com.artvenn.app.data.AuthResult.Failed(com.artvenn.reading.account.AuthAnswer.Status(503))
}
