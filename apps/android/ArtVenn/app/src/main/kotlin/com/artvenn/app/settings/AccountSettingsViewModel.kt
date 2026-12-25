package com.artvenn.app.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.AccountSettingsSources
import com.artvenn.app.data.AuthResult
import com.artvenn.app.data.CommandFailure
import com.artvenn.app.data.CommandMessage
import com.artvenn.app.data.FactorApplied
import com.artvenn.app.data.SecurityRead
import com.artvenn.app.shell.SettingsChild
import com.artvenn.model.AuthorPerson
import com.artvenn.model.AuthorProfile
import com.artvenn.model.ListPrivacy
import com.artvenn.reading.account.AccountRow
import com.artvenn.reading.account.AccountsListing
import com.artvenn.reading.account.AccountsView
import com.artvenn.reading.account.AuthAnswer
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.FactorAction
import com.artvenn.reading.account.FactorFlow
import com.artvenn.reading.account.FactorRules
import com.artvenn.reading.account.FactorStep
import com.artvenn.reading.account.FactorSuccess
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.account.ProofChoice
import com.artvenn.reading.account.ProofVerified
import com.artvenn.reading.account.RemoveResult
import com.artvenn.reading.account.ReplaceResult
import com.artvenn.reading.account.SecurityAccount
import com.artvenn.reading.account.SecurityChallengeResult
import com.artvenn.reading.account.SecurityKeys
import com.artvenn.reading.account.SecurityMessage
import com.artvenn.reading.account.SecurityOperation
import com.artvenn.reading.account.SecurityReasons
import com.artvenn.reading.account.SignInInputs
import com.artvenn.reading.account.SignOutAllDecision
import com.artvenn.reading.account.SignOutCurrentResult
import com.artvenn.reading.account.SwitchResult
import com.artvenn.reading.social.PrivacyDraft
import com.artvenn.reading.social.PrivacyList
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// The signed-in and guest Settings (A2b r7 B11 to B16, B27 to B29, B33), ported from
// apps/web/features/authors/profile-settings.tsx (the account state, 列表隐私, 已屏蔽账户, the
// blocked state and the account-scoped reset), apps/web/features/settings/product-settings-host.tsx
// (the owner's profile read), apps/web/features/authors/account-switcher.tsx (切换账号) and
// apps/web/features/auth/account-security.tsx (账号与安全). The rules live in core-reading
// (AccountsView, SignOutAllRules, PrivacyDraft, FactorRules, SecurityKeys, SecurityReasons).

/** Why the account cannot be shown: the session check went unanswered, or the profile read failed. */
enum class AccountProblem {
    /** 「账户状态暂时无法确认，请重试。」 */
    SESSION,

    /** 「账户资料暂时无法读取，请重试。」 */
    PROFILE,
}

/**
 * Where the account stands for Settings (B28). [owner] is the confirmed account's own profile:
 * only then do the private pages show their content; otherwise they show the guest block
 * (pending, the problem with 重试, or 登录后管理账户设置).
 */
@Immutable
data class AccountAccess(
    val accountId: String? = null,
    val pending: Boolean = false,
    val problem: AccountProblem? = null,
    val owner: AuthorProfile? = null,
) {
    val ownProfile: Boolean get() = owner != null
}

/** Which fallback a 已屏蔽账户 error uses when its failure has no Web message of its own. */
enum class BlocksErrorKind {
    /** The list read: 「屏蔽列表暂时无法读取。」 */
    READ,

    /** 解除屏蔽: 「解除失败，请重试。」 */
    UNBLOCK,

    /** 解除屏蔽 refused with 409: 「该账号已注销，屏蔽将继续有效」. */
    DELETED,
}

@Immutable
data class BlocksError(val kind: BlocksErrorKind, val failure: CommandFailure? = null)

/** 已屏蔽账户 (B27): the rows read so far, 20 per page. */
@Immutable
data class BlocksState(
    val items: List<AuthorPerson> = emptyList(),
    val total: Int = 0,
    val page: Long = 0,
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val error: BlocksError? = null,
) {
    /** 暂无已屏蔽账户. */
    val empty: Boolean get() = loaded && total == 0 && !loading

    /** 加载更多: more rows and no error. */
    val hasMore: Boolean get() = loaded && error == null && items.size < total
}

/** An unfinished-work line of 切换账号 (ruling 14), in the Web's order. */
enum class UnfinishedWork {
    /** 头像仍在保存 */
    AVATAR,

    /** 列表隐私有未保存的更改 */
    PRIVACY,
}

/** An inline confirmation of 切换账号 (ruling 18: the Web's panels and copy). */
sealed interface AccountConfirm {
    data class Switch(val row: AccountRow, val work: List<UnfinishedWork>) : AccountConfirm

    /** 添加账号, or 重新登录 on [row]; the panel sits under the 添加账号 row, as on the Web. */
    data class Add(val row: AccountRow?, val work: List<UnfinishedWork>) : AccountConfirm

    data class Remove(val row: AccountRow) : AccountConfirm

    data class SignOutAll(val work: List<UnfinishedWork>) : AccountConfirm
}

/** The error line of 切换账号. */
sealed interface AccountsError {
    /** 「「{name}」的登录已失效，需要重新登录。」 */
    data class Reauth(val name: String) : AccountsError

    /** 「这个账户已不在这台设备上。」 */
    data object NotFound : AccountsError

    /** 「暂时无法切换账户，请检查网络后重试。」 */
    data object SwitchFailed : AccountsError

    /** 「暂时无法移除这个账户，请稍后重试。」 */
    data object RemoveFailed : AccountsError

    /** 「部分账户未能确认退出，请重试。」 */
    data object Partial : AccountsError

    /** 「退出未能确认，请重试。」: the store could not be read, so nothing was signed out. */
    data object SignOutUnconfirmed : AccountsError
}

/** 切换账号 (B11 to B15). [removed] is the status line 已移除「{name}」. */
@Immutable
data class AccountsPageState(
    val view: AccountsView? = null,
    val loading: Boolean = false,
    val unavailable: Boolean = false,
    val confirming: AccountConfirm? = null,
    val busy: Boolean = false,
    val departed: Boolean = false,
    val error: AccountsError? = null,
    val removed: String? = null,
    val checkingName: String? = null,
) {
    /** All row actions are disabled while a read, an operation or a confirmation is open. */
    val disabled: Boolean get() = busy || departed || loading || confirming != null
}

/** The error line of 账号与安全. */
sealed interface SecurityError {
    /** A flow message; [target] names the factor for 原{label}当前无法验证…. */
    data class Flow(val message: SecurityMessage, val target: AuthChannel? = null) : SecurityError

    /** 「当前账户已变化，请返回后再退出。」 (ruling 28). */
    data object SignOutMismatch : SecurityError

    /** 「退出未能确认，请重试。」 */
    data object SignOutFailed : SecurityError
}

/** The note in place of the factor rows. */
enum class SecurityNote {
    /** 「登录方式暂未开放，或当前没有可用会话。」 */
    NOT_OPEN,

    /** 「登录方式暂时无法读取，请重试。」 */
    THROWN,

    /** 「变更已确认，请重新读取账户信息。」 */
    CHANGE_REREAD,
}

@Immutable
data class SecuritySuccess(val success: FactorSuccess, val target: AuthChannel)

/** 账号与安全 (B16, B33): the factor rows, the open flow and its inputs, 退出登录. */
@Immutable
data class SecurityPageState(
    val loading: Boolean = false,
    val account: SecurityAccount? = null,
    val note: SecurityNote? = null,
    val flow: FactorFlow? = null,
    val identifier: String = "",
    val code: String = "",
    val error: SecurityError? = null,
    val busy: Boolean = false,
    val departed: Boolean = false,
    val success: SecuritySuccess? = null,
    val restartRequired: Boolean = false,
    val nowMillis: Long = 0,
) {
    /** The open flow's cooldown in whole seconds (`Math.ceil`), 0 when none runs. */
    val remainingSeconds: Int
        get() {
            val until = flow?.resendAtMillis ?: return 0
            val left = until - nowMillis
            return if (left <= 0) 0 else ((left + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND).toInt()
        }

    /** The primary button is enabled (account-security.tsx). */
    val canSubmit: Boolean
        get() {
            val open = flow ?: return false
            if (busy || restartRequired) return false
            return when {
                open.step == FactorStep.IDENTIFIER -> jsTrim(identifier).isNotEmpty() && remainingSeconds == 0
                FactorRules.canRetryUnlink(open, restartRequired) -> true
                else -> FactorRules.canSubmitCode(open, code, restartRequired)
            }
        }

    private companion object {
        const val MILLIS_PER_SECOND = 1000L
    }
}

/** The whole account part of Settings. */
@Immutable
data class AccountSettingsState(
    val access: AccountAccess = AccountAccess(),
    val privacy: PrivacyDraft = PrivacyDraft.open(null, null),
    val blocks: BlocksState = BlocksState(),
    val accounts: AccountsPageState = AccountsPageState(),
    val security: SecurityPageState = SecurityPageState(),
    /** A privacy or unblock write is running. */
    val mutationBusy: Boolean = false,
    val avatarSaving: Boolean = false,
    /** The account changed while an account's private page was shown: Settings returns to its root. */
    val rootRequested: Boolean = false,
) {
    /** While blocked, rows are disabled and Back, the swipe and closing are refused (B28). */
    val blocked: Boolean
        get() = mutationBusy || security.busy || security.departed || accounts.busy || accounts.departed

    /** Leaving Settings from the root asks first (更改尚未保存，放弃这些更改？). */
    val dirty: Boolean get() = privacy.dirty

    /** What switching away would interrupt or lose (ruling 14). */
    val unfinishedWork: List<UnfinishedWork>
        get() = buildList {
            if (avatarSaving) add(UnfinishedWork.AVATAR)
            if (privacy.dirty) add(UnfinishedWork.PRIVACY)
        }
}

/** What the account pages ask of their ViewModel. */
interface AccountSettingsIntents {
    fun retryAccount() {}

    fun onPageShown(page: SettingsChild?) {}

    fun rootHandled() {}

    fun choosePrivacy(list: PrivacyList, value: ListPrivacy) {}

    fun savePrivacy() {}

    fun retryBlocks() {}

    fun loadMoreBlocks() {}

    fun unblock(targetId: String) {}

    fun retryAccounts() {}

    fun requestSwitch(row: AccountRow) {}

    fun confirmSwitch() {}

    /** 添加账号 or 重新登录: true when the sign-in layer opens now (no unfinished work). */
    fun requestAdd(row: AccountRow?): Boolean = false

    /** 仍然添加: true when the sign-in layer opens now. */
    fun confirmAdd(): Boolean = false

    fun requestRemove(row: AccountRow) {}

    fun confirmRemove() {}

    fun requestSignOutAll() {}

    fun confirmSignOutAll() {}

    fun cancelConfirm() {}

    fun retrySecurity() {}

    /** 绑定, 换绑 or 解除: true when the flow opened (its page then shows). */
    fun beginFactor(action: FactorAction, target: AuthChannel): Boolean = false

    fun updateCode(value: String) {}

    fun updateIdentifier(value: String) {}

    fun submitFactor() {}

    fun resendCode() {}

    fun editIdentifier() {}

    /** 取消 or Back while idle: false while an operation runs. */
    fun cancelFlow(): Boolean = false

    fun restartFlow() {}

    fun signOut() {}

    /** 编辑信息 after 更改尚未保存，放弃这些更改？: the 列表隐私 draft returns to the saved values. */
    fun discardPrivacy() {}

    /** The profile was edited: the owner's profile is read again, the page staying as it is. */
    fun refreshOwner() {}
}

/**
 * The account part of the Settings layer. Its state is account-scoped: when the current account
 * changes, the privacy draft, the blocks, the security page and the busy flags reset, and an
 * answer for the previous account is dropped (account and run counters, as on the Web). [scope]
 * replaces `viewModelScope` in tests; [clock] is the wall clock the resend cooldowns compare
 * with (`resendAvailableAt` is a server time).
 */
class AccountSettingsViewModel(
    private val sources: AccountSettingsSources,
    scope: CoroutineScope? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel(), AccountSettingsIntents {
    private val work: CoroutineScope = scope ?: viewModelScope
    private val mutable = MutableStateFlow(AccountSettingsState())
    val state: StateFlow<AccountSettingsState> = mutable.asStateFlow()

    private val current: AccountSettingsState get() = mutable.value
    private var identitySeen = false
    private var shownPage: SettingsChild? = null
    private var profileJob: Job? = null
    private var blocksRun = 0
    private var blocksPending = false
    private var mutationRun = 0
    private var accountReads = 0
    private var securityGeneration = 0
    private var tickJob: Job? = null
    private val proofResendAt = HashMap<AuthChannel, Long>()
    private val keys = SecurityKeys(sources::newKey)

    init {
        work.launch { sources.identity.collect(::onIdentity) }
        work.launch { sources.avatarSaving.collect { saving -> mutable.update { it.copy(avatarSaving = saving) } } }
    }

    // -----------------------------------------------------------------------------------------
    // The account (B28)

    private fun onIdentity(identity: IdentityState) {
        val id = identity.accountId
        val before = current.access.accountId
        if (identitySeen && id != before) {
            accountChanged(leaving = before)
            updateAccounts { it.copy(checkingName = null) }
        }
        identitySeen = true
        when {
            id == null -> {
                profileJob?.cancel()
                mutable.update { it.copy(access = AccountAccess()) }
            }
            identity.status == IdentityStatus.CHECKING -> mutable.update { state ->
                val keep = state.access.takeIf { it.accountId == id }
                state.copy(
                    access = AccountAccess(
                        accountId = id,
                        pending = true,
                        problem = keep?.problem?.takeIf { it == AccountProblem.PROFILE },
                        owner = keep?.owner,
                    ),
                )
            }
            identity.status == IdentityStatus.UNAVAILABLE -> mutable.update { state ->
                val keep = state.access.takeIf { it.accountId == id }
                state.copy(access = AccountAccess(id, pending = false, problem = AccountProblem.SESSION, owner = keep?.owner))
            }
            identity.status == IdentityStatus.CONFIRMED -> {
                val owner = current.access.owner?.takeIf { it.id == id }
                if (owner != null) {
                    mutable.update { it.copy(access = AccountAccess(id, pending = false, problem = null, owner = owner)) }
                } else {
                    readProfile(id)
                }
            }
            else -> Unit
        }
    }

    /**
     * The account-scoped reset (profile-settings.tsx `[owner]` effect). An account that leaves
     * takes Settings back to the root from its private pages; a guest who signed in from the guest
     * block stays on the page, as the Web's auth return restores it.
     */
    private fun accountChanged(leaving: String?) {
        profileJob?.cancel()
        blocksRun++
        mutationRun++
        securityGeneration++
        blocksPending = false
        tickJob?.cancel()
        proofResendAt.clear()
        keys.clear()
        val private = leaving != null && shownPage in PRIVATE_PAGES
        mutable.update {
            it.copy(
                access = AccountAccess(),
                privacy = PrivacyDraft.open(null, null),
                blocks = BlocksState(),
                security = SecurityPageState(),
                mutationBusy = false,
                rootRequested = it.rootRequested || private,
            )
        }
    }

    private fun readProfile(accountId: String) {
        profileJob?.cancel()
        mutable.update { it.copy(access = AccountAccess(accountId, pending = true, problem = null, owner = null)) }
        profileJob = work.launch {
            val profile = try {
                sources.ownProfile(accountId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (current.access.accountId != accountId) return@launch
            if (profile == null || profile.id != accountId || !profile.isOwner) {
                mutable.update { it.copy(access = AccountAccess(accountId, pending = false, problem = AccountProblem.PROFILE)) }
                return@launch
            }
            mutable.update { state ->
                state.copy(
                    access = AccountAccess(accountId, pending = false, problem = null, owner = profile),
                    privacy = if (state.privacy.accountId == accountId) state.privacy else PrivacyDraft.open(accountId, profile.privacy),
                )
            }
            ensurePageLoads(null)
        }
    }

    /** 重试: the session first when it was unanswered, then the profile. */
    override fun retryAccount() {
        val access = current.access
        val id = access.accountId ?: return
        when (access.problem) {
            AccountProblem.SESSION -> work.launch { sources.checkIdentity() }
            AccountProblem.PROFILE -> readProfile(id)
            null -> Unit
        }
    }

    override fun rootHandled() {
        mutable.update { it.copy(rootRequested = false) }
    }

    /** A page came on screen (each page's work starts when it first shows, as the Web mounts it). */
    override fun onPageShown(page: SettingsChild?) {
        val last = shownPage
        if (page == last) return
        shownPage = page
        val inSecurity = page == SettingsChild.SECURITY || page == SettingsChild.FACTOR
        val wasSecurity = last == SettingsChild.SECURITY || last == SettingsChild.FACTOR
        if (wasSecurity && !inSecurity) resetSecurity()
        if (page == SettingsChild.ACCOUNTS) {
            val publicName = sources.identity.value.let { identity ->
                identity.profile?.takeIf { it.id == identity.accountId }?.displayName
            }
            mutable.update { it.copy(accounts = AccountsPageState(checkingName = publicName)) }
            loadAccounts()
        }
        ensurePageLoads(last)
    }

    /** The lazy loads of the page shown, once the owner is known. */
    private fun ensurePageLoads(last: SettingsChild?) {
        val state = current
        if (state.access.owner == null) return
        when (shownPage) {
            SettingsChild.BLOCKS -> if (!state.blocks.loaded && state.blocks.error == null && !blocksPending) loadBlocks(1)
            SettingsChild.SECURITY, SettingsChild.FACTOR -> {
                val fresh = state.security.account == null && state.security.note == null && !state.security.loading
                val entered = last != SettingsChild.SECURITY && last != SettingsChild.FACTOR
                if (fresh || (entered && last != null)) loadSecurity()
            }
            else -> Unit
        }
    }

    override fun discardPrivacy() {
        mutable.update { state -> if (state.mutationBusy) state else state.copy(privacy = PrivacyDraft.open(state.access.accountId, state.privacy.saved)) }
    }

    override fun refreshOwner() {
        val access = current.access
        val id = access.accountId ?: return
        if (access.owner == null) return
        work.launch {
            val profile = try {
                sources.ownProfile(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
            if (profile.id != id || !profile.isOwner) return@launch
            mutable.update { state ->
                if (state.access.accountId != id || state.access.owner == null) state else state.copy(access = state.access.copy(owner = profile))
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // 列表隐私 (B29)

    override fun choosePrivacy(list: PrivacyList, value: ListPrivacy) {
        // A change clears the saved notice (setNotice("")); the error stays until the next save.
        mutable.update { it.copy(privacy = it.privacy.choose(list, value).copy(savedNotice = false)) }
    }

    override fun savePrivacy() {
        val state = current
        if (state.mutationBusy || state.access.owner == null) return
        val (draft, ticket) = state.privacy.beginSave() ?: return
        val run = ++mutationRun
        mutable.update { it.copy(privacy = draft, mutationBusy = true) }
        work.launch {
            val cause = try {
                sources.savePrivacy(ticket.privacy)
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failure as? CommandFailure ?: CommandFailure(CommandMessage.FALLBACK, null)
            }
            if (run != mutationRun || !current.privacy.accepts(ticket)) return@launch
            mutable.update { state ->
                state.copy(
                    privacy = state.privacy.completed(ticket, cause),
                    mutationBusy = false,
                    access = if (cause == null) state.access.copy(owner = state.access.owner?.copy(privacy = ticket.privacy)) else state.access,
                )
            }
            if (cause == null) sources.bumpRevision()
        }
    }

    // -----------------------------------------------------------------------------------------
    // 已屏蔽账户 (B27)

    override fun retryBlocks() {
        if (current.mutationBusy) return
        loadBlocks(1)
    }

    override fun loadMoreBlocks() {
        val blocks = current.blocks
        if (current.mutationBusy || !blocks.hasMore) return
        loadBlocks(blocks.page + 1)
    }

    private fun loadBlocks(page: Long) {
        if (blocksPending || current.access.owner == null) return
        work.launch { fetchBlocks(page) }
    }

    /** One page; page 1 replaces the list, a later page appends without duplicates. One load at a time. */
    private suspend fun fetchBlocks(page: Long) {
        val owner = current.access.owner?.id ?: return
        if (blocksPending) return
        val run = ++blocksRun
        blocksPending = true
        mutable.update { it.copy(blocks = it.blocks.copy(loading = true, error = null)) }
        try {
            val result = sources.blocks(page)
            if (run != blocksRun || current.access.owner?.id != owner) return
            mutable.update { state ->
                val old = state.blocks
                val items = if (page == 1L) result.items else old.items + result.items.filter { person -> old.items.none { it.id == person.id } }
                state.copy(blocks = old.copy(items = items, total = result.total, page = result.page, loaded = true))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (run != blocksRun || current.access.owner?.id != owner) return
            val command = failure as? CommandFailure ?: CommandFailure(CommandMessage.FALLBACK, null)
            mutable.update { it.copy(blocks = it.blocks.copy(error = BlocksError(BlocksErrorKind.READ, command))) }
        } finally {
            if (run == blocksRun) {
                blocksPending = false
                mutable.update { it.copy(blocks = it.blocks.copy(loading = false)) }
            }
        }
    }

    /**
     * 解除屏蔽, without confirmation. Success removes the row, bumps the revision and reads page 1
     * again; any failure reads page 1 again first, then shows its copy (409: the account was
     * deleted and its block stays).
     */
    override fun unblock(targetId: String) {
        val state = current
        if (state.mutationBusy || blocksPending || state.access.owner == null) return
        val owner = state.access.owner.id
        val run = ++mutationRun
        val valid = { run == mutationRun && current.access.owner?.id == owner }
        mutable.update { it.copy(mutationBusy = true, blocks = it.blocks.copy(error = null)) }
        work.launch {
            try {
                sources.unblock(targetId)
                if (!valid()) return@launch
                mutable.update { s ->
                    s.copy(blocks = s.blocks.copy(items = s.blocks.items.filterNot { it.id == targetId }, total = maxOf(0, s.blocks.total - 1)))
                }
                sources.bumpRevision()
                fetchBlocks(1)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!valid()) return@launch
                fetchBlocks(1)
                if (!valid()) return@launch
                val command = failure as? CommandFailure ?: CommandFailure(CommandMessage.FALLBACK, null)
                val error = if (command.status == 409) BlocksError(BlocksErrorKind.DELETED) else BlocksError(BlocksErrorKind.UNBLOCK, command)
                mutable.update { it.copy(blocks = it.blocks.copy(error = error)) }
            } finally {
                if (valid()) mutable.update { it.copy(mutationBusy = false) }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // 切换账号 (B11 to B15)

    override fun retryAccounts() = loadAccounts()

    /** Every held credential is checked (ruling 2); a later read in flight shows 正在更新账户…. */
    private fun loadAccounts() {
        val run = ++accountReads
        updateAccounts { it.copy(loading = true) }
        work.launch {
            try {
                when (val listing = sources.listAccounts()) {
                    is AccountsListing.Listed -> if (run == accountReads) updateAccounts { it.copy(view = listing.view, unavailable = false) }
                    is AccountsListing.Unavailable -> if (run == accountReads) updateAccounts { it.copy(unavailable = true) }
                }
            } finally {
                if (run == accountReads) updateAccounts { it.copy(loading = false, checkingName = null) }
            }
        }
    }

    override fun requestSwitch(row: AccountRow) {
        val accounts = current.accounts
        if (accounts.busy || accounts.departed) return
        val work = current.unfinishedWork
        if (work.isNotEmpty()) {
            updateAccounts { it.copy(confirming = AccountConfirm.Switch(row, work)) }
            return
        }
        switchTo(row)
    }

    override fun confirmSwitch() {
        val confirm = current.accounts.confirming as? AccountConfirm.Switch ?: return
        switchTo(confirm.row)
    }

    /** The target check, then the swap; the session reset (ruling 4) then rebuilds the product. */
    private fun switchTo(row: AccountRow) {
        if (!beginAccounts()) return
        work.launch {
            var departed = false
            try {
                when (sources.switchTo(row.id)) {
                    is SwitchResult.Switched -> departed = true
                    SwitchResult.ReauthRequired -> updateAccounts {
                        it.copy(view = it.view?.withReauthRequired(row.id), error = AccountsError.Reauth(row.name))
                    }
                    SwitchResult.NotFound -> {
                        updateAccounts { it.copy(error = AccountsError.NotFound) }
                        loadAccounts()
                    }
                    SwitchResult.Unavailable -> updateAccounts { it.copy(error = AccountsError.SwitchFailed) }
                }
            } finally {
                endAccounts(departed)
            }
        }
    }

    override fun requestAdd(row: AccountRow?): Boolean {
        val accounts = current.accounts
        if (accounts.busy || accounts.departed) return false
        val work = current.unfinishedWork
        if (work.isNotEmpty()) {
            updateAccounts { it.copy(confirming = AccountConfirm.Add(row, work)) }
            return false
        }
        updateAccounts { it.copy(confirming = null) }
        return true
    }

    override fun confirmAdd(): Boolean {
        val accounts = current.accounts
        if (accounts.confirming !is AccountConfirm.Add || accounts.busy || accounts.departed) return false
        updateAccounts { it.copy(confirming = null) }
        return true
    }

    override fun requestRemove(row: AccountRow) {
        if (current.accounts.disabled) return
        updateAccounts { it.copy(confirming = AccountConfirm.Remove(row)) }
    }

    /** An asserted sign-out of that credential (ruling 7); no reset, the current account is unchanged. */
    override fun confirmRemove() {
        val confirm = current.accounts.confirming as? AccountConfirm.Remove ?: return
        if (!beginAccounts()) return
        val row = confirm.row
        work.launch {
            try {
                when (sources.remove(row.id)) {
                    RemoveResult.REMOVED -> updateAccounts { it.copy(view = it.view?.without(row.id), removed = row.name) }
                    RemoveResult.NOT_FOUND -> {
                        updateAccounts { it.copy(view = it.view?.without(row.id), removed = row.name) }
                        loadAccounts()
                    }
                    RemoveResult.FAILED -> updateAccounts { it.copy(error = AccountsError.RemoveFailed) }
                }
            } finally {
                endAccounts(departed = false)
            }
        }
    }

    override fun requestSignOutAll() {
        if (current.accounts.disabled) return
        updateAccounts { it.copy(confirming = AccountConfirm.SignOutAll(current.unfinishedWork)) }
    }

    /**
     * Every credential, each asserted (ruling 7). Full success, or a partial one that ended the
     * current account, resets signed out (with the one-time notice naming the rest); otherwise the
     * page stays with the partial copy and what is still held.
     */
    override fun confirmSignOutAll() {
        if (current.accounts.confirming !is AccountConfirm.SignOutAll) return
        val shown = current.accounts.view ?: return
        if (!beginAccounts()) return
        work.launch {
            var departed = false
            try {
                when (val decision = sources.signOutAll(shown)) {
                    null -> updateAccounts { it.copy(error = AccountsError.SignOutUnconfirmed) }
                    is SignOutAllDecision.ResetSignedOut -> departed = true
                    is SignOutAllDecision.Stay -> updateAccounts { it.copy(view = decision.view, error = AccountsError.Partial) }
                }
            } finally {
                endAccounts(departed)
            }
        }
    }

    override fun cancelConfirm() {
        if (current.accounts.busy) return
        updateAccounts { it.copy(confirming = null) }
    }

    private fun beginAccounts(): Boolean {
        val accounts = current.accounts
        if (accounts.busy || accounts.departed) return false
        updateAccounts { it.copy(busy = true, error = null, removed = null) }
        return true
    }

    /** The operation ended; once the session changed everything stays disabled until the reset. */
    private fun endAccounts(departed: Boolean) {
        updateAccounts {
            if (departed) it.copy(departed = true) else it.copy(busy = false, confirming = null)
        }
    }

    private inline fun updateAccounts(crossinline change: (AccountsPageState) -> AccountsPageState) {
        mutable.update { it.copy(accounts = change(it.accounts)) }
    }

    // -----------------------------------------------------------------------------------------
    // 账号与安全 (B16, B33)

    private inline fun updateSecurity(crossinline change: (SecurityPageState) -> SecurityPageState) {
        mutable.update { it.copy(security = change(it.security)) }
    }

    /** Leaving the security pages ends the page as the Web unmounts it. */
    private fun resetSecurity() {
        securityGeneration++
        tickJob?.cancel()
        keys.clear()
        proofResendAt.clear()
        updateSecurity { SecurityPageState() }
    }

    override fun retrySecurity() = loadSecurity()

    private fun loadSecurity() {
        val owner = current.access.owner?.id ?: return
        if (current.security.busy) return
        val generation = ++securityGeneration
        updateSecurity { it.copy(loading = true, account = null, note = null, error = null, success = null) }
        work.launch {
            val read = sources.accountSecurity()
            if (generation != securityGeneration || current.access.owner?.id != owner) return@launch
            updateSecurity {
                when (read) {
                    is SecurityRead.Account ->
                        if (FactorRules.matches(read.account, owner)) {
                            it.copy(loading = false, account = read.account)
                        } else {
                            it.copy(loading = false, note = SecurityNote.NOT_OPEN)
                        }
                    SecurityRead.NotOpen -> it.copy(loading = false, note = SecurityNote.NOT_OPEN)
                    SecurityRead.Thrown -> it.copy(loading = false, note = SecurityNote.THROWN)
                }
            }
        }
    }

    /** The account this page shows, when it matches the owner. */
    private fun shownAccount(): SecurityAccount? {
        val owner = current.access.owner?.id ?: return null
        return current.security.account?.takeIf { FactorRules.matches(it, owner) }
    }

    override fun beginFactor(action: FactorAction, target: AuthChannel): Boolean {
        val security = current.security
        if (security.busy || security.departed) return false
        val account = shownAccount() ?: return false
        val choice = FactorRules.proofFor(action, target, account)
        if (choice !is ProofChoice.Proof) {
            val message = (choice as ProofChoice.Refused).message
            updateSecurity { it.copy(error = SecurityError.Flow(message, target)) }
            return false
        }
        val (flow, _) = FactorRules.begin(action, target, account, proofResendAt[choice.channel] ?: 0L)
        flow ?: return false
        keys.clear()
        updateSecurity {
            it.copy(flow = flow, success = null, error = null, restartRequired = false, code = "", identifier = "", nowMillis = clock())
        }
        tick()
        if (FactorRules.sendsProofAtBegin(flow, clock())) sendProof(flow)
        return true
    }

    override fun updateCode(value: String) {
        if (current.security.busy) return
        updateSecurity { it.copy(code = SignInInputs.code(value)) }
    }

    override fun updateIdentifier(value: String) {
        val flow = current.security.flow ?: return
        if (current.security.busy) return
        val limit = if (flow.target == AuthChannel.EMAIL) EMAIL_MAX else PHONE_MAX
        updateSecurity { it.copy(identifier = value.take(limit)) }
    }

    override fun submitFactor() {
        val security = current.security
        val flow = security.flow ?: return
        if (security.busy || security.restartRequired || !security.canSubmit) return
        when {
            flow.step == FactorStep.IDENTIFIER -> sendFactor(flow, security.identifier)
            FactorRules.canRetryUnlink(flow, security.restartRequired) -> run { valid -> unlink(flow, valid) }
            flow.step == FactorStep.PROOF -> {
                val code = security.code
                run { valid -> verifyProof(flow, code, valid) }
            }
            else -> {
                val code = security.code
                run { valid -> complete(flow, code, valid) }
            }
        }
    }

    override fun resendCode() {
        val security = current.security
        val flow = security.flow ?: return
        if (security.busy || security.restartRequired || security.remainingSeconds > 0) return
        when (flow.step) {
            FactorStep.PROOF -> sendProof(flow)
            FactorStep.FACTOR -> sendFactor(flow, security.identifier)
            FactorStep.IDENTIFIER -> Unit
        }
    }

    /** 修改{target}: back to the identifier step, keeping the cooldown. */
    override fun editIdentifier() {
        val security = current.security
        val flow = security.flow ?: return
        if (security.busy || flow.step != FactorStep.FACTOR) return
        securityGeneration++
        updateSecurity { it.copy(flow = FactorRules.editIdentifier(flow), code = "", error = null) }
    }

    override fun cancelFlow(): Boolean {
        if (current.security.busy) return false
        securityGeneration++
        keys.clear()
        tickJob?.cancel()
        updateSecurity { it.copy(flow = null, code = "", identifier = "", error = null, restartRequired = false) }
        return true
    }

    /** 返回并重新验证: the flow ends and the account is read again. */
    override fun restartFlow() {
        if (cancelFlow()) loadSecurity()
    }

    /** 退出登录 (B16): asserted with the account this page shows; success resets signed out. */
    override fun signOut() {
        val security = current.security
        if (security.busy || security.loading || shownAccount() == null) return
        val owner = current.access.owner?.id ?: return
        run { valid ->
            val result = sources.signOutCurrent(owner)
            if (!valid()) return@run
            when (result) {
                SignOutCurrentResult.SIGNED_OUT -> updateSecurity { it.copy(departed = true) }
                SignOutCurrentResult.MISMATCH -> updateSecurity { it.copy(error = SecurityError.SignOutMismatch) }
                SignOutCurrentResult.FAILED -> updateSecurity { it.copy(error = SecurityError.SignOutFailed) }
            }
        }
    }

    /**
     * One synchronous gate and one generation cover each operation (including proof then unlink);
     * a late answer after a cancel or an account change is dropped. A thrown request shows
     * 「网络暂时不可用，请稍后重试。」.
     */
    private fun run(operation: suspend (valid: () -> Boolean) -> Unit) {
        val security = current.security
        val owner = current.access.owner?.id
        if (security.busy || security.departed || owner == null || shownAccount() == null) return
        val generation = ++securityGeneration
        val valid = { generation == securityGeneration && current.access.owner?.id == owner }
        updateSecurity { it.copy(busy = true, error = null) }
        work.launch {
            try {
                operation(valid)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (valid()) updateSecurity { it.copy(error = SecurityError.Flow(SecurityMessage.NETWORK)) }
            } finally {
                if (valid()) updateSecurity { it.copy(busy = it.departed) }
            }
        }
    }

    private fun sendProof(flow: FactorFlow) {
        if ((proofResendAt[flow.proof] ?: 0L) > clock()) return
        run { valid ->
            val result = sources.sendProof(flow.proof, sources.newKey())
            if (valid()) readChallenge(result, flow, FactorStep.PROOF)
        }
    }

    private fun sendFactor(flow: FactorFlow, identifier: String) {
        if (flow.resendAtMillis > clock()) return
        val reauth = flow.reauth ?: return
        val value = jsTrim(identifier)
        if (value.isEmpty()) return
        run { valid ->
            val result = sources.sendFactor(flow.action == FactorAction.REPLACE, flow.target, value, reauth, sources.newKey())
            if (valid()) readChallenge(result, flow, FactorStep.FACTOR)
        }
    }

    private fun readChallenge(result: AuthResult<com.artvenn.reading.account.ChallengeAnswer>, flow: FactorFlow, step: FactorStep) {
        when (val read = FactorRules.challenge(flow, step, result.answer(), (result as? AuthResult.Done)?.value, clock())) {
            is SecurityChallengeResult.Accepted -> {
                if (step == FactorStep.PROOF) proofResendAt[flow.proof] = read.flow.resendAtMillis
                updateSecurity { it.copy(flow = read.flow, code = "", nowMillis = clock()) }
                tick()
            }
            is SecurityChallengeResult.Failed -> showFailure(read.failure.message, read.failure.restartRequired)
        }
    }

    private suspend fun verifyProof(flow: FactorFlow, code: String, valid: () -> Boolean) {
        val challenge = flow.challenge ?: return
        val result = sources.verifyProof(challenge.challengeId, code, challenge.continuation, sources.newKey())
        if (!valid()) return
        val reply = (result as? AuthResult.Done)?.value
        when (val verified = FactorRules.proofVerified(flow, result.answer(), reply?.outcome, reply?.reauth)) {
            is ProofVerified.Unlink -> {
                updateSecurity { it.copy(flow = verified.flow) }
                unlink(verified.flow, valid)
            }
            is ProofVerified.Identifier -> {
                updateSecurity { it.copy(flow = verified.flow, code = "") }
                tick()
            }
            is ProofVerified.Failed -> showFailure(verified.failure.message, verified.failure.restartRequired)
        }
    }

    /** `unlinkAuthFactor`; an uncertain answer keeps the key and the proof for the exact retry (ruling 25). */
    private suspend fun unlink(flow: FactorFlow, valid: () -> Boolean) {
        val reauth = flow.reauth ?: return
        val payload = listOf("unlink", flow.target.wire, flow.expectedVersion.toString(), reauth.value).joinToString("\u0000")
        val key = keys.keyFor(SecurityOperation.UNLINK_FACTOR, payload)
        val result = sources.unlinkFactor(flow.target, reauth, flow.expectedVersion, key)
        val answer = result.factorAnswer()
        keys.settle(SecurityOperation.UNLINK_FACTOR, answer)
        if (!valid()) return
        if (result is AuthResult.Done) {
            applyFactor(result.value, flow, valid)
        } else {
            updateSecurity { it.copy(flow = FactorRules.unlinkAnswered(flow, answer)) }
            showFailure(answer)
        }
    }

    /** `completeAuthFactor`; an uncertain answer keeps the key and payload for the exact retry (ruling 25). */
    private suspend fun complete(flow: FactorFlow, code: String, valid: () -> Boolean) {
        val challenge = flow.challenge ?: return
        val reauth = flow.reauth ?: return
        val payload = listOf(challenge.challengeId, code, challenge.continuation, reauth.value, flow.expectedVersion.toString())
            .joinToString("\u0000")
        val key = keys.keyFor(SecurityOperation.COMPLETE_FACTOR, payload)
        val result = sources.completeFactor(challenge.challengeId, code, challenge.continuation, reauth, flow.expectedVersion, key)
        val answer = result.factorAnswer()
        keys.settle(SecurityOperation.COMPLETE_FACTOR, answer)
        if (!valid()) return
        if (result is AuthResult.Done) applyFactor(result.value, flow, valid) else showFailure(answer)
    }

    /**
     * `applyAccount` after the writer stored the new session (ruling 25): the answer's account
     * when it matches, else one read; then the flow closes with its success line, or with
     * 变更已确认，请重新读取账户信息。 when the account cannot be read back. When the new session
     * could not be stored the reader must sign in again: 请重新登录。 with 返回并重新验证, and an
     * identity check applies ruling 3 to the revoked credential.
     */
    private suspend fun applyFactor(applied: FactorApplied, completed: FactorFlow, valid: () -> Boolean) {
        when (applied.replaced) {
            ReplaceResult.NOT_CURRENT -> return
            ReplaceResult.STORE_UNAVAILABLE -> {
                showFailure(SecurityMessage.UNAUTHENTICATED, restartRequired = true)
                work.launch { sources.checkIdentity() }
                return
            }
            ReplaceResult.REPLACED -> Unit
        }
        keys.clear()
        val owner = current.access.owner?.id ?: return
        var account = applied.account?.takeIf { FactorRules.matches(it, owner) }
        if (account == null) {
            val read = sources.accountSecurity()
            if (!valid()) return
            account = (read as? SecurityRead.Account)?.account?.takeIf { FactorRules.matches(it, owner) }
        }
        if (!valid()) return
        val confirmed = account
        tickJob?.cancel()
        updateSecurity {
            it.copy(
                account = confirmed,
                note = if (confirmed == null) SecurityNote.CHANGE_REREAD else it.note,
                flow = null,
                code = "",
                identifier = "",
                restartRequired = false,
                success = if (confirmed != null) SecuritySuccess(FactorRules.success(completed.action), completed.target) else null,
            )
        }
    }

    private fun showFailure(answer: AuthAnswer) {
        val failure = SecurityReasons.failure(answer)
        showFailure(failure.message, failure.restartRequired)
    }

    private fun showFailure(message: SecurityMessage, restartRequired: Boolean) {
        updateSecurity { it.copy(error = SecurityError.Flow(message), restartRequired = it.restartRequired || restartRequired) }
    }

    /** The countdown ticks each second while a cooldown runs. */
    private fun tick() {
        updateSecurity { it.copy(nowMillis = clock()) }
        val running = current.security.flow?.resendAtMillis?.let { it > clock() } == true
        if (!running || tickJob?.isActive == true) return
        tickJob = work.launch {
            while (true) {
                delay(TICK_MILLIS)
                val now = clock()
                updateSecurity { it.copy(nowMillis = now) }
                val until = current.security.flow?.resendAtMillis ?: break
                if (until <= now) break
            }
        }
    }

    private companion object {
        const val TICK_MILLIS = 1000L

        // account-security.tsx: the new contact's maxLength (email 254, phone 24).
        const val EMAIL_MAX = 254
        const val PHONE_MAX = 24

        /** An account's private pages: the guest block replaces them for anyone else. */
        val PRIVATE_PAGES = setOf(SettingsChild.PRIVACY, SettingsChild.BLOCKS, SettingsChild.SECURITY, SettingsChild.FACTOR, SettingsChild.EDIT_PROFILE)
    }
}

/** A result's answer for the rules: a done call or an unusable body is a 200. */
private fun <T> AuthResult<T>.answer(): AuthAnswer = when (this) {
    is AuthResult.Done -> AuthAnswer.Status(OK)
    is AuthResult.Failed -> answer
    AuthResult.Unusable -> AuthAnswer.Status(OK)
}

/**
 * A factor command's answer. A success body the client cannot use leaves the new session unstored,
 * so it counts as uncertain (an unmapped 5xx): the key is kept for the exact retry (ruling 25) and
 * 请求失败，请稍后重试。 shows.
 */
private fun <T> AuthResult<T>.factorAnswer(): AuthAnswer = when (this) {
    is AuthResult.Done -> AuthAnswer.Status(OK)
    is AuthResult.Failed -> answer
    AuthResult.Unusable -> AuthAnswer.Status(UNUSABLE_BODY)
}

private const val OK = 200
private const val UNUSABLE_BODY = 502

/** JavaScript `String.prototype.trim` (account-security.tsx trims the new contact). */
internal fun jsTrim(value: String): String = value.trim { c -> c in '\u0009'..'\u000D' || c in JS_TRIM_EXTRA_WHITESPACE }

/**
 * The rest of the JavaScript WhiteSpace and LineTerminator set, written as escapes so no invisible character
 * (U+FEFF especially, which lint flags as ByteOrderMark) appears raw in source.
 */
private val JS_TRIM_EXTRA_WHITESPACE: Set<Char> = buildSet {
    add('\u0020')
    add('\u00A0')
    add('\u1680')
    for (c in '\u2000'..'\u200A') add(c)
    add('\u2028')
    add('\u2029')
    add('\u202F')
    add('\u205F')
    add('\u3000')
    add('\uFEFF')
}
