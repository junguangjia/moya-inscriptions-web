package com.artvenn.reading.account

// Capabilities and the switches derived from them (A2b r7 B02, ruling 26):
// apps/web/features/auth/auth-flow.tsx:208-249 and :878-1009, packages/contracts/src/auth-schemas.ts.

/** `AuthCapabilities.profile`, with an explicit unknown case (D24). */
public enum class AuthProfileKind(public val wire: String?) {
    FULL_LOCAL("full-local"),
    EMAIL_FIRST("email-first"),
    PASSWORD_ONLY("password-only"),
    DISABLED("disabled"),
    UNKNOWN(null),
    ;

    public companion object {
        public fun fromWire(value: String?): AuthProfileKind = entries.firstOrNull { it.wire != null && it.wire == value } ?: UNKNOWN
    }
}

/** The `channel` of `passwordSignIn`. */
public enum class PasswordIdentifier(public val wire: String) { EMAIL("email"), PHONE("phone"), HANDLE("handle") }

public data class PasswordCapability(val available: Boolean, val identifiers: Set<PasswordIdentifier>)

/** Approved registration material (Production build only). */
public data class RegistrationAgreement(val version: String, val title: String, val body: String)

public data class RegistrationCapability(
    val available: Boolean,
    val agreement: RegistrationAgreement?,
    val invitationRequired: Boolean,
)

/** What `getAuthCapabilities` answered, as the sign-in layer uses it. */
public data class AuthCapabilities(
    val profile: AuthProfileKind,
    val password: PasswordCapability?,
    val emailAvailable: Boolean,
    val phoneAvailable: Boolean,
    val developmentOnly: Boolean,
    val registration: RegistrationCapability?,
) {
    public fun available(channel: AuthChannel): Boolean = if (channel == AuthChannel.EMAIL) emailAvailable else phoneAvailable
}

/** Ruling 26: the debug build mirrors the Web Development build, the release build the Production one. */
public enum class AuthBuild { DEVELOPMENT, RELEASE }

public enum class CapabilityState { LOADING, READY, ERROR }

public enum class SignInMode { SIGN_IN, REGISTER }

public enum class SignInMethod { PASSWORD, CODE }

public enum class SignInStep { IDENTIFIER, CODE, PASSWORD, PROFILE, AVATAR, RESET_COMPLETE }

/** Where the registration agreement comes from (ruling 26). */
public sealed interface AgreementSource {
    /** Debug: the hard-coded 开发环境注册说明 draft; no version is sent. */
    public data object DevelopmentDraft : AgreementSource

    /** Release: the supplied material; its version is sent as `agreementVersion`. */
    public data class Registration(val agreement: RegistrationAgreement) : AgreementSource

    /** None: 「注册说明暂时不可用，暂时无法创建账户。」 */
    public data object Unavailable : AgreementSource
}

/** The inputs of the derived switches. */
public data class SignInContext(
    val build: AuthBuild,
    val mode: SignInMode,
    val method: SignInMethod,
    val resetting: Boolean,
    val channel: AuthChannel,
    val capabilityState: CapabilityState,
    val capabilities: AuthCapabilities?,
    /** The identifier text the field shows. */
    val identifier: String,
    val addAccount: Boolean,
)

/** The switches of auth-flow.tsx:208-249. */
public data class SignInSwitches(
    val passwordOnly: Boolean,
    val passwordLogin: Boolean,
    val handleLogin: Boolean,
    val handleOnly: Boolean,
    val passwordIdentifier: PasswordIdentifier,
    val passwordAvailable: Boolean,
    val available: Boolean,
    val invitationRequired: Boolean,
    val agreement: AgreementSource,
    val registrationUnavailable: Boolean,
) {
    /** `agreementVersion` for `registerPublicAccount`: only with approved material. */
    public val agreementVersion: String? get() = (agreement as? AgreementSource.Registration)?.agreement?.version
}

/** The h1 of each step (auth-flow.tsx:878-897). */
public enum class SignInTitle { PROFILE, NEW_PASSWORD, SET_PASSWORD, CODE, AVATAR, RESET_COMPLETE, FIND_PASSWORD, REGISTER, ADD_ACCOUNT, SIGN_IN }

/** The identifier-step subtitle (auth-flow.tsx:998-1009). */
public enum class SignInSubtitle { ADD_ACCOUNT, REGISTRATION_CLOSED, INVITATION_ONLY, DEFAULT }

public object SignInCapabilityRules {
    /** A release build treats `developmentOnly: true` as a capability error, as the Web Production build. */
    public fun accept(capabilities: AuthCapabilities?, build: AuthBuild): AuthCapabilities? =
        capabilities?.takeUnless { build == AuthBuild.RELEASE && it.developmentOnly }

    public fun derive(context: SignInContext): SignInSwitches {
        val capabilities = context.capabilities
        val passwordRule = capabilities?.password
        val passwordOnly = capabilities?.profile == AuthProfileKind.PASSWORD_ONLY
        val passwordLogin = context.mode == SignInMode.SIGN_IN && context.method == SignInMethod.PASSWORD && !context.resetting
        val handleLogin = passwordLogin && passwordRule?.identifiers?.contains(PasswordIdentifier.HANDLE) == true &&
            (passwordOnly || context.channel == AuthChannel.EMAIL)
        val handleOnly = handleLogin && passwordRule?.identifiers?.contains(PasswordIdentifier.EMAIL) != true
        val passwordIdentifier = when {
            handleLogin -> if (handleOnly || '@' !in context.identifier) PasswordIdentifier.HANDLE else PasswordIdentifier.EMAIL
            context.channel == AuthChannel.EMAIL -> PasswordIdentifier.EMAIL
            else -> PasswordIdentifier.PHONE
        }
        val passwordAvailable = if (passwordRule == null) {
            capabilities?.available(context.channel) == true
        } else {
            passwordRule.available && passwordIdentifier in passwordRule.identifiers
        }
        val available = context.capabilityState == CapabilityState.READY &&
            if (passwordLogin) passwordAvailable else capabilities?.available(context.channel) == true
        val invitationRequired = context.mode == SignInMode.REGISTER && !context.resetting &&
            capabilities?.registration?.invitationRequired == true
        val registration = capabilities?.registration
        val agreement = when {
            context.build == AuthBuild.DEVELOPMENT -> AgreementSource.DevelopmentDraft
            registration?.available == true && registration.agreement != null -> AgreementSource.Registration(registration.agreement)
            else -> AgreementSource.Unavailable
        }
        val registrationUnavailable = context.mode == SignInMode.REGISTER && !context.resetting &&
            agreement == AgreementSource.Unavailable
        return SignInSwitches(
            passwordOnly, passwordLogin, handleLogin, handleOnly, passwordIdentifier, passwordAvailable,
            available, invitationRequired, agreement, registrationUnavailable,
        )
    }

    /** A channel pill is enabled when nothing locks it, capabilities are ready and the channel is available. */
    public fun channelEnabled(context: SignInContext, channel: AuthChannel, locked: Boolean): Boolean =
        !locked && context.capabilityState == CapabilityState.READY && context.capabilities?.available(channel) == true

    /** Channel pills are hidden in password-only mode. */
    public fun showsChannels(switches: SignInSwitches): Boolean = !switches.passwordOnly

    public fun title(step: SignInStep, mode: SignInMode, resetting: Boolean, addAccount: Boolean): SignInTitle = when (step) {
        SignInStep.PROFILE -> SignInTitle.PROFILE
        SignInStep.PASSWORD -> if (resetting) SignInTitle.NEW_PASSWORD else SignInTitle.SET_PASSWORD
        SignInStep.CODE -> SignInTitle.CODE
        SignInStep.AVATAR -> SignInTitle.AVATAR
        SignInStep.RESET_COMPLETE -> SignInTitle.RESET_COMPLETE
        SignInStep.IDENTIFIER -> when {
            resetting -> SignInTitle.FIND_PASSWORD
            mode == SignInMode.REGISTER -> SignInTitle.REGISTER
            addAccount -> SignInTitle.ADD_ACCOUNT
            else -> SignInTitle.SIGN_IN
        }
    }

    /** The sign-in subtitle on the identifier step when not resetting; null elsewhere. */
    public fun subtitle(context: SignInContext, step: SignInStep): SignInSubtitle? {
        if (context.mode != SignInMode.SIGN_IN || context.resetting || step != SignInStep.IDENTIFIER) return null
        val registration = context.capabilities?.registration
        return when {
            context.addAccount -> SignInSubtitle.ADD_ACCOUNT
            context.capabilities?.profile == AuthProfileKind.PASSWORD_ONLY || registration?.available == false ->
                SignInSubtitle.REGISTRATION_CLOSED
            registration?.invitationRequired == true -> SignInSubtitle.INVITATION_ONLY
            else -> SignInSubtitle.DEFAULT
        }
    }

    /** `createSignInChallenge.purpose` of the sign-in layer. */
    public fun purpose(mode: SignInMode, resetting: Boolean): String = when {
        resetting -> "password_reset"
        mode == SignInMode.REGISTER -> "register"
        else -> "sign_in"
    }
}
