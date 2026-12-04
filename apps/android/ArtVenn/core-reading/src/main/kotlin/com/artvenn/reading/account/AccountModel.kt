package com.artvenn.reading.account

// A2b r7 rulings 1, 3, 6 and 7 and the Web's account names
// (apps/web/features/authors/account-switcher.tsx, apps/web/lib/public-api/community-accounts-view.ts).
// These are this package's own types: the slice 3 brief keeps shared contract types out of the
// parallel parts, so the app maps its DTOs onto them.

/** The two contact channels of sign-in and of 账号与安全 (`email` / `phone` on the wire). */
public enum class AuthChannel(public val wire: String) {
    EMAIL("email"),
    PHONE("phone"),
    ;

    /** The other channel: link and unlink prove with it when it is usable. */
    public val other: AuthChannel get() = if (this == EMAIL) PHONE else EMAIL

    public companion object {
        public fun fromWire(value: String?): AuthChannel? = entries.firstOrNull { it.wire == value }
    }
}

/**
 * The public profile of a held account (`PublicUserProfile`). It is kept beside the encrypted
 * payload, readable without the cipher, so the first frame can show it (criterion 5).
 */
public data class AccountProfile(
    val id: String,
    val handle: String,
    val displayName: String,
    val studioName: String? = null,
) {
    /** Whether the identifiers have the contract's shape (`^user-[0-9a-f]{32}$`, the handle rule). */
    public val isWellFormed: Boolean
        get() = AccountIdentifiers.isAccountId(id) && AccountIdentifiers.isHandle(handle) &&
            displayName.isNotEmpty() && displayName.length <= 40
}

/** Identifier shapes the account rules check (`packages/contracts/src/schemas.ts`). */
public object AccountIdentifiers {
    private val ACCOUNT_ID = Regex("^user-[0-9a-f]{32}$")
    private val HANDLE = Regex("^[a-z][a-z0-9-]{2,31}$")

    public fun isAccountId(value: String?): Boolean = value != null && ACCOUNT_ID.matches(value)

    public fun isHandle(value: String?): Boolean = value != null && HANDLE.matches(value)
}

/**
 * A session credential (`session.token` and `session.expiresAt`). It lives only in memory while
 * in use and, sealed, in the credential store (criterion 4). [toString] never prints it, and
 * [hashCode] does not depend on it, so it cannot leak through logs, cache keys or saved state.
 * `expiresAt` is stored but never decides validity (ruling 2).
 */
public class SessionCredential(public val value: String, public val expiresAt: String) {
    /** The contract's grammar `^[A-Za-z0-9_-]{43}$`. */
    public val isWellFormed: Boolean get() = isWellFormed(value)

    override fun equals(other: Any?): Boolean =
        other is SessionCredential && other.value == value && other.expiresAt == expiresAt

    override fun hashCode(): Int = expiresAt.hashCode()

    override fun toString(): String = "SessionCredential(redacted)"

    public companion object {
        private val GRAMMAR = Regex("^[A-Za-z0-9_-]{43}$")

        public fun isWellFormed(value: String?): Boolean = value != null && GRAMMAR.matches(value)
    }
}

/** A granted session: the credential and the profile it signs in. */
public class SessionGrant(public val credential: SessionCredential, public val profile: AccountProfile) {
    override fun toString(): String = "SessionGrant(account=${profile.id})"
}

/** A row of 其他账户. `REAUTH_REQUIRED`: still held, but the Backend no longer accepts it (需重新登录). */
public enum class AccountRowState { READY, REAUTH_REQUIRED }

/**
 * Another held account as 切换账号 shows it. A 需重新登录 row has no display name, as on the Web,
 * so its name is `@handle`.
 */
public data class AccountRow(
    val id: String,
    val handle: String,
    val displayName: String?,
    val studioName: String?,
    val state: AccountRowState,
) {
    /** `nameOf`: the display name, else `@handle`. */
    public val name: String get() = displayName ?: "@$handle"

    public companion object {
        public fun ready(profile: AccountProfile): AccountRow =
            AccountRow(profile.id, profile.handle, profile.displayName, profile.studioName, AccountRowState.READY)

        public fun reauthRequired(id: String, handle: String): AccountRow =
            AccountRow(id, handle, null, null, AccountRowState.REAUTH_REQUIRED)
    }
}

/** An account still held after a sign-out, named without its credential (`CommunityAccountHeld`). */
public data class HeldAccountName(val id: String, val handle: String)

/** What 切换账号 lists: the current account (or none) and the others, most recently left first. */
public data class AccountsView(val current: AccountProfile?, val others: List<AccountRow>) {
    /** `held`: the current account plus the ready others. 需重新登录 rows do not count (B11). */
    public val held: Int get() = (if (current == null) 0 else 1) + others.count { it.state == AccountRowState.READY }

    /** At the limit: 添加账号 and 重新登录 are disabled (B11, B12). */
    public val full: Boolean get() = held >= LIMIT

    /** Whether any row needs the 需重新登录 help line. */
    public val hasReauthRequired: Boolean get() = others.any { it.state == AccountRowState.REAUTH_REQUIRED }

    /** A switch target refused at switch time becomes 需重新登录 (account-switcher.tsx `switchTo`). */
    public fun withReauthRequired(accountId: String): AccountsView =
        copy(others = others.map { if (it.id == accountId) it.copy(state = AccountRowState.REAUTH_REQUIRED) else it })

    /** A removed row leaves the list. */
    public fun without(accountId: String): AccountsView = copy(others = others.filterNot { it.id == accountId })

    public companion object {
        /** At most three accepted accounts on the device, the current one included. */
        public const val LIMIT: Int = 3

        /**
         * `remainingAfterSignOut`: what a partial 退出所有账号 leaves, from its own result: the
         * current account unless it was cleared, and the accounts still held as this page showed
         * them. A kept current account is never listed as another account.
         */
        public fun remainingAfterSignOut(
            shown: AccountsView?,
            currentCleared: Boolean,
            remaining: List<HeldAccountName>,
        ): AccountsView {
            val current = if (currentCleared) null else shown?.current
            val others = remaining.filter { it.id != current?.id }.map { held ->
                shown?.others?.firstOrNull { it.id == held.id }
                    ?: shown?.current?.takeIf { it.id == held.id }?.let { AccountRow.ready(it) }
                    ?: AccountRow(held.id, held.handle, null, null, AccountRowState.READY)
            }
            return AccountsView(current, others)
        }
    }
}
