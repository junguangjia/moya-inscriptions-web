package com.artvenn.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennSettingsIcons
import com.artvenn.reading.account.AccountRow
import com.artvenn.reading.account.AccountRowState
import com.artvenn.reading.account.AccountsView

// 切换账号 (A2b B11 to B15): apps/web/features/authors/account-switcher.tsx with
// account-switcher.module.css and settings-view.module.css (1 px = 1 dp). The Web's cross-tab line
// 当前账户已变化，刷新页面后显示最新状态。 is dropped (ruling 14). The 添加账号 and 退出所有账号
// icons are not in the generated icon set.

internal const val ACCOUNTS_ADD_TAG = "settings-accounts-add"
internal const val ACCOUNTS_SIGN_OUT_ALL_TAG = "settings-accounts-sign-out-all"

/** The page, or its first read's loading and failure states. */
@Composable
internal fun AccountSwitcherPage(account: AccountSettingsState, intents: AccountSettingsIntents, onAdd: () -> Unit) {
    val page = account.accounts
    val view = page.view
    if (view == null) {
        if (page.unavailable && !page.loading) {
            SettingsRetry(stringResource(R.string.accounts_unavailable), intents::retryAccounts)
        } else {
            // A saved public label has no account actions until the full listing has returned.
            page.checkingName?.let { name ->
                SettingsGroup(stringResource(R.string.accounts_current)) {
                    RowsCard { RowLabel(name, Modifier.padding(ArtVennDesign.spacing.getValue(4))) }
                }
            }
            SettingsStatus(stringResource(R.string.accounts_loading))
        }
        return
    }
    val disabled = page.disabled
    val work = page.confirming
    SettingsGroup(stringResource(R.string.accounts_current)) {
        RowsCard { CurrentRow(view) }
    }
    SettingsGroup(stringResource(R.string.accounts_others)) {
        if (view.others.isEmpty()) {
            SettingsStatus(stringResource(R.string.accounts_none))
        } else {
            RowsCard {
                view.others.forEachIndexed { index, row ->
                    OtherRow(
                        row = row,
                        divided = index > 0,
                        disabled = disabled,
                        full = view.full,
                        page = page,
                        intents = intents,
                        onAdd = onAdd,
                    )
                }
            }
        }
        if (view.hasReauthRequired) {
            SettingsHelp(stringResource(R.string.accounts_reauth_help), Modifier.padding(top = ArtVennDesign.spacing.getValue(4)))
        }
    }
    Column(Modifier.fillMaxWidth().padding(bottom = ArtVennDesign.spacing.getValue(6))) {
        RowsCard {
            SettingsRow(
                divided = false,
                onClick = { if (intents.requestAdd(null)) onAdd() },
                enabled = !disabled && !view.full,
                modifier = Modifier.testTag(ACCOUNTS_ADD_TAG),
            ) {
                RowIcon(ArtVennSettingsIcons.UserRoundPlus)
                RowText(
                    stringResource(R.string.accounts_add),
                    stringResource(if (view.full) R.string.accounts_add_full else R.string.accounts_add_hint),
                )
                RowChevron()
            }
        }
        (work as? AccountConfirm.Add)?.let { confirm ->
            ConfirmPanel(
                title = stringResource(R.string.accounts_unfinished_title),
                description = stringResource(R.string.accounts_add_work, workText(confirm.work)),
                confirmLabel = stringResource(R.string.accounts_add_confirm),
                busyLabel = stringResource(R.string.accounts_adding),
                busy = page.busy,
                onCancel = intents::cancelConfirm,
                onConfirm = { if (intents.confirmAdd()) onAdd() },
            )
        }
        SettingsHelp(stringResource(R.string.accounts_help), Modifier.padding(top = ArtVennDesign.spacing.getValue(4)))
    }
    page.error?.let { SettingsError(accountsErrorText(it)) }
    val status = when {
        page.removed != null -> stringResource(R.string.accounts_removed, page.removed)
        page.loading -> stringResource(R.string.accounts_updating)
        else -> ""
    }
    SettingsStatus(status)
    if (view.held > 0) {
        SignOutAllButton(
            label = stringResource(if (page.busy && work is AccountConfirm.SignOutAll) R.string.accounts_signing_out else R.string.accounts_sign_out_all),
            enabled = !disabled,
            onClick = intents::requestSignOutAll,
        )
        (work as? AccountConfirm.SignOutAll)?.let { confirm ->
            val lead = if (confirm.work.isEmpty()) "" else stringResource(R.string.accounts_sign_out_all_work, workText(confirm.work))
            ConfirmPanel(
                title = stringResource(R.string.accounts_sign_out_all_title),
                description = lead + stringResource(R.string.accounts_sign_out_all_text),
                confirmLabel = stringResource(R.string.accounts_sign_out_all),
                busyLabel = stringResource(R.string.accounts_signing_out),
                busy = page.busy,
                onCancel = intents::cancelConfirm,
                onConfirm = intents::confirmSignOutAll,
            )
        }
    }
}

/** The unfinished-work lines joined with 「；」 (ruling 14). */
@Composable
private fun workText(work: List<UnfinishedWork>): String = work.map {
    stringResource(
        when (it) {
            UnfinishedWork.AVATAR -> R.string.work_avatar_saving
            UnfinishedWork.PRIVACY -> R.string.work_privacy_unsaved
        },
    )
}.joinToString(stringResource(R.string.work_separator))

@Composable
private fun accountsErrorText(error: AccountsError): String = when (error) {
    is AccountsError.Reauth -> stringResource(R.string.accounts_reauth_error, error.name)
    AccountsError.NotFound -> stringResource(R.string.accounts_not_found)
    AccountsError.SwitchFailed -> stringResource(R.string.accounts_switch_failed)
    AccountsError.RemoveFailed -> stringResource(R.string.accounts_remove_failed)
    AccountsError.Partial -> stringResource(R.string.accounts_partial)
    AccountsError.SignOutUnconfirmed -> stringResource(R.string.accounts_sign_out_unconfirmed)
}

/** 当前账户: the account with 当前, or 未登录 with its line. */
@Composable
private fun CurrentRow(view: AccountsView) {
    val colors = ArtVennDesign.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .padding(ArtVennDesign.spacing.getValue(4)),
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val current = view.current
        if (current == null) {
            RowText(stringResource(R.string.accounts_signed_out), stringResource(R.string.accounts_signed_out_hint))
            return@Row
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
            UserIdentity(current.displayName, current.studioName)
            HandleText(current.handle)
        }
        // `.badge`: padding 2 px 8 px, 1 px seal red, radius full, label size, weight 600.
        val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
        Text(
            stringResource(R.string.accounts_current_badge),
            color = colors.getValue("seal-red"),
            style = ArtVennDesign.type("label").copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier
                .border(1.dp, colors.getValue("seal-red"), shape)
                .padding(horizontal = ArtVennDesign.spacing.getValue(3), vertical = ArtVennDesign.spacing.getValue(1)),
        )
    }
}

internal fun switchTag(id: String): String = "settings-switch-$id"

internal fun removeTag(id: String): String = "settings-remove-$id"

internal fun reauthTag(id: String): String = "settings-reauth-$id"

/**
 * One of 其他账户: the name (a 需重新登录 row has none, so `@handle`), the small `@handle` with
 * ` · 需重新登录`, and 切换 or 重新登录 (disabled when three are held) beside 移除; its switch and
 * remove panels open inside the row. Below 360 dp the actions take the full width.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OtherRow(
    row: AccountRow,
    divided: Boolean,
    disabled: Boolean,
    full: Boolean,
    page: AccountsPageState,
    intents: AccountSettingsIntents,
    onAdd: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .rowRule(divided, colors.getValue("border-subtle")),
    ) {
        val narrow = maxWidth < NarrowWidth
        Column(Modifier.fillMaxWidth().padding(ArtVennDesign.spacing.getValue(4))) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
                verticalArrangement = Arrangement.Center,
            ) {
                Column(
                    Modifier.weight(1f).padding(vertical = ArtVennDesign.spacing.getValue(2)),
                    verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
                ) {
                    val displayName = row.displayName
                    if (displayName == null) {
                        Text(stringResource(R.string.settings_handle, row.handle), color = colors.getValue("text-primary"), style = ArtVennDesign.type("body"))
                    } else {
                        UserIdentity(displayName, row.studioName)
                    }
                    HandleText(row.handle) {
                        if (row.state == AccountRowState.REAUTH_REQUIRED) {
                            Text(stringResource(R.string.accounts_reauth_suffix), color = colors.getValue("seal-red"), style = ArtVennDesign.type("body-small"))
                        }
                    }
                }
                FlowRow(
                    modifier = if (narrow) Modifier.fillMaxWidth() else Modifier,
                    horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3), Alignment.End),
                ) {
                    if (row.state == AccountRowState.READY) {
                        SettingsAction(
                            stringResource(R.string.accounts_switch),
                            enabled = !disabled,
                            onClick = { intents.requestSwitch(row) },
                            description = stringResource(R.string.accounts_switch_label, row.name),
                            modifier = Modifier.testTag(switchTag(row.id)),
                        )
                    } else {
                        SettingsAction(
                            stringResource(R.string.accounts_reauth),
                            enabled = !disabled && !full,
                            onClick = { if (intents.requestAdd(row)) onAdd() },
                            description = stringResource(R.string.accounts_reauth_label, row.name),
                            modifier = Modifier.testTag(reauthTag(row.id)),
                        )
                    }
                    SettingsAction(
                        stringResource(R.string.accounts_remove),
                        enabled = !disabled,
                        onClick = { intents.requestRemove(row) },
                        description = stringResource(R.string.accounts_remove_label, row.name),
                        modifier = Modifier.testTag(removeTag(row.id)),
                    )
                }
            }
            when (val confirm = page.confirming) {
                is AccountConfirm.Switch -> if (confirm.row.id == row.id) {
                    ConfirmPanel(
                        title = stringResource(R.string.accounts_unfinished_title),
                        description = stringResource(R.string.accounts_switch_work, workText(confirm.work)),
                        confirmLabel = stringResource(R.string.accounts_switch_confirm),
                        busyLabel = stringResource(R.string.accounts_switching),
                        busy = page.busy,
                        onCancel = intents::cancelConfirm,
                        onConfirm = intents::confirmSwitch,
                    )
                }
                is AccountConfirm.Remove -> if (confirm.row.id == row.id) {
                    ConfirmPanel(
                        title = stringResource(R.string.accounts_remove_title, row.name),
                        description = stringResource(R.string.accounts_remove_text),
                        confirmLabel = stringResource(R.string.accounts_remove),
                        busyLabel = stringResource(R.string.accounts_removing),
                        busy = page.busy,
                        onCancel = intents::cancelConfirm,
                        onConfirm = intents::confirmRemove,
                    )
                }
                else -> Unit
            }
        }
    }
}

// account-switcher.module.css: below 360 px the actions take the full width.
private val NarrowWidth = 360.dp

/**
 * `.signOutAll`: full width, min-height 44 px, margin-top 24 px, padding 8 px 12 px, seal red, weight
 * 600, the log-out icon 8 px before the label.
 */
@Composable
private fun SignOutAllButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Row(
        modifier = Modifier
            .padding(top = ArtVennDesign.spacing.getValue(7))
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .settingsNoSwipe()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(ACCOUNTS_SIGN_OUT_ALL_TAG),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = ActionMinHeight)
                .alpha(if (enabled) 1f else 0.5f)
                .background(colors.getValue("background-surface"), shape)
                .border(1.dp, colors.getValue("border-subtle"), shape)
                .padding(horizontal = ArtVennDesign.spacing.getValue(4), vertical = ArtVennDesign.spacing.getValue(3)),
            horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3), Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ArtVennSettingsIcons.LogOut, contentDescription = null, tint = colors.getValue("seal-red"), modifier = Modifier.size(ActionIcon))
            Text(label, color = colors.getValue("seal-red"), style = ArtVennDesign.type("body").copy(fontWeight = FontWeight.SemiBold))
        }
    }
}
