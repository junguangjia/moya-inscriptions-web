package com.artvenn.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.authors.StudioPlaque
import com.artvenn.app.data.CommandFailure
import com.artvenn.app.data.CommandMessage
import com.artvenn.app.profile.ProfileMediaIcons
import com.artvenn.app.shell.SettingsChild
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennSettingsIcons
import com.artvenn.model.AuthorPerson
import com.artvenn.model.ListPrivacy
import com.artvenn.reading.social.PrivacyList
import com.artvenn.reading.social.PrivacyStatus

// The account rows of the root and the private pages 列表隐私 and 已屏蔽账户 (A2b B27 to B29):
// apps/web/features/authors/profile-settings.tsx with settings-view.module.css (1 px = 1 dp).
// The row icons are the Web's `pageIcons` (lock-keyhole, ban, shield-check, users-round), the guest
// row's shield-check and the privacy rows' `privacyIcons`.

internal const val PRIVACY_SAVE_TAG = "settings-privacy-save"

internal const val SETTINGS_EDIT_PROFILE_TAG = "settings-edit-profile"

internal fun privacySelectTag(list: PrivacyList): String = "settings-privacy-${list.name.lowercase()}"

/** The 隐私 and 账户 groups, then the guest block unless the owner's profile is shown (B28). */
@Composable
internal fun AccountRows(
    account: AccountSettingsState,
    onOpenChild: (SettingsChild) -> Unit,
    onSignIn: () -> Unit,
    onRetry: () -> Unit,
    onReports: (() -> Unit)? = null,
    rowFocus: Map<SettingsChild, FocusRequester> = emptyMap(),
) {
    val enabled = !account.blocked && !account.access.pending
    SettingsGroup(stringResource(R.string.settings_group_privacy)) {
        RowsCard {
            NavigationRow(
                child = SettingsChild.PRIVACY,
                icon = ArtVennSettingsIcons.LockKeyhole,
                label = stringResource(R.string.settings_privacy),
                summary = if (account.privacy.dirty) stringResource(R.string.settings_privacy_unsaved) else null,
                divided = false,
                enabled = enabled,
                onOpen = onOpenChild,
                focus = rowFocus[SettingsChild.PRIVACY],
            )
            NavigationRow(
                SettingsChild.BLOCKS,
                ArtVennSettingsIcons.Ban,
                stringResource(R.string.settings_blocks),
                null,
                divided = true,
                enabled = enabled,
                onOpen = onOpenChild,
                focus = rowFocus[SettingsChild.BLOCKS],
            )
        }
    }
    SettingsGroup(stringResource(R.string.settings_group_account)) {
        RowsCard {
            NavigationRow(
                SettingsChild.SECURITY,
                ArtVennSettingsIcons.ShieldCheck,
                stringResource(R.string.settings_security),
                stringResource(R.string.settings_security_summary),
                divided = false,
                enabled = enabled,
                onOpen = onOpenChild,
                focus = rowFocus[SettingsChild.SECURITY],
            )
            NavigationRow(
                SettingsChild.ACCOUNTS,
                ArtVennSettingsIcons.UsersRound,
                stringResource(R.string.settings_accounts),
                stringResource(R.string.settings_accounts_summary),
                divided = true,
                enabled = enabled,
                onOpen = onOpenChild,
                focus = rowFocus[SettingsChild.ACCOUNTS],
            )
            if (onReports != null) SettingsRow(divided = true, onClick = onReports, enabled = enabled) {
                RowIcon(ArtVennSettingsIcons.ShieldCheck)
                RowText(stringResource(R.string.support_cases), null)
                RowChevron()
            }
            NavigationRow(
                SettingsChild.EDIT_PROFILE,
                ProfileMediaIcons.userRoundPen(),
                stringResource(R.string.settings_edit_profile),
                null,
                divided = true,
                enabled = enabled,
                onOpen = onOpenChild,
                tag = SETTINGS_EDIT_PROFILE_TAG,
                focus = rowFocus[SettingsChild.EDIT_PROFILE],
            )
        }
    }
    if (!account.access.ownProfile) GuestBlock(account.access, onSignIn, onRetry)
}

@Composable
private fun NavigationRow(
    child: SettingsChild,
    icon: ImageVector,
    label: String,
    summary: String?,
    divided: Boolean,
    enabled: Boolean,
    onOpen: (SettingsChild) -> Unit,
    tag: String? = null,
    focus: FocusRequester? = null,
) {
    SettingsRow(
        divided = divided,
        onClick = { onOpen(child) },
        enabled = enabled,
        modifier = (if (tag != null) Modifier.testTag(tag) else Modifier)
            .then(focus?.let { Modifier.focusRequester(it) } ?: Modifier),
    ) {
        RowIcon(icon)
        RowText(label, summary)
        RowChevron()
    }
}

/**
 * The guest block (B28 Must Preserve): 正在读取账户设置… while the account is pending, the problem
 * with 重试, otherwise the row 登录后管理账户设置 that opens the sign-in layer (ruling 5).
 */
@Composable
internal fun GuestBlock(access: AccountAccess, onSignIn: () -> Unit, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = ArtVennDesign.spacing.getValue(6))) {
        RowsCard {
            when {
                access.pending -> Box(Modifier.padding(ArtVennDesign.spacing.getValue(4))) {
                    SettingsStatus(stringResource(R.string.settings_account_pending))
                }
                access.problem != null -> Column(Modifier.padding(ArtVennDesign.spacing.getValue(4))) {
                    SettingsRetry(stringResource(access.problem.message), onRetry)
                }
                else -> SettingsRow(divided = false, onClick = onSignIn) {
                    RowIcon(ArtVennSettingsIcons.ShieldCheck)
                    RowText(stringResource(R.string.settings_guest_sign_in), null)
                    RowChevron()
                }
            }
        }
    }
}

internal val AccountProblem.message: Int
    get() = when (this) {
        AccountProblem.SESSION -> R.string.settings_account_session_error
        AccountProblem.PROFILE -> R.string.settings_account_profile_error
    }

/** The owner's problem line at the top of every page, with 重试. */
@Composable
internal fun OwnerProblem(access: AccountAccess, onRetry: () -> Unit) {
    val problem = access.problem ?: return
    if (!access.ownProfile) return
    Column(Modifier.fillMaxWidth().padding(bottom = ArtVennDesign.spacing.getValue(6))) {
        SettingsRetry(stringResource(problem.message), onRetry)
    }
}

/** A community failure as its Web copy; [fallback] when there is no answer to word. */
@Composable
internal fun commandText(failure: CommandFailure?, fallback: Int): String = when (failure?.kind) {
    CommandMessage.SIGN_IN_REQUIRED -> stringResource(R.string.command_sign_in)
    CommandMessage.UNCONFIRMED -> stringResource(R.string.command_unconfirmed)
    CommandMessage.NOT_FOUND -> stringResource(R.string.inscriptions_not_found)
    CommandMessage.CONFLICT -> failure.serverText ?: stringResource(R.string.inscriptions_conflict)
    CommandMessage.GENERIC -> stringResource(R.string.inscriptions_failed)
    CommandMessage.FALLBACK, null -> stringResource(fallback)
}

// ---------------------------------------------------------------------------------------------
// 列表隐私 (B29)

/**
 * Four selects (公开 / 仅自己可见), the help text, the error, 保存隐私设置 and the status line
 * (隐私设置已保存, or 更改尚未保存 while the draft differs). The selects are disabled while saving.
 */
@Composable
internal fun PrivacyPage(account: AccountSettingsState, intents: AccountSettingsIntents) {
    val privacy = account.privacy
    val saving = account.mutationBusy
    RowsCard {
        PrivacyList.entries.forEachIndexed { index, list ->
            PrivacyRow(list, privacy.value(list), divided = index > 0, enabled = !saving) { intents.choosePrivacy(list, it) }
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = ArtVennDesign.spacing.getValue(5)), verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4))) {
        SettingsHelp(stringResource(R.string.privacy_help))
        privacy.failure?.let { SettingsError(commandText(it as? CommandFailure, R.string.privacy_save_failed)) }
        SettingsAction(
            label = stringResource(if (saving) R.string.privacy_saving else R.string.privacy_save),
            enabled = !saving && privacy.dirty,
            onClick = intents::savePrivacy,
            primary = true,
            modifier = Modifier.testTag(PRIVACY_SAVE_TAG),
        )
        val status = when (privacy.status) {
            PrivacyStatus.SAVED -> stringResource(R.string.privacy_saved)
            PrivacyStatus.UNSAVED -> stringResource(R.string.privacy_unsaved)
            PrivacyStatus.NONE -> ""
        }
        SettingsStatus(status)
    }
}

private val PrivacyList.label: Int
    get() = when (this) {
        PrivacyList.FOLLOWING -> R.string.privacy_following
        PrivacyList.FOLLOWERS -> R.string.privacy_followers
        PrivacyList.FAVORITES -> R.string.privacy_favorites
        PrivacyList.LIKES -> R.string.privacy_likes
    }

// `privacyIcons` of profile-settings.tsx.
private val PrivacyList.icon: ImageVector
    get() = when (this) {
        PrivacyList.FOLLOWING -> ArtVennSettingsIcons.UserRoundPlus
        PrivacyList.FOLLOWERS -> ArtVennSettingsIcons.UsersRound
        PrivacyList.FAVORITES -> ArtVennSettingsIcons.Bookmark
        PrivacyList.LIKES -> ArtVennSettingsIcons.Heart
    }

private val ListPrivacy.label: Int
    get() = if (this == ListPrivacy.PUBLIC) R.string.privacy_public else R.string.privacy_private

// `.row select`: min-height 44 px, padding 8 px, 1 px border-subtle, radius md, the page background,
// at most half the row.
private val SelectMinHeight = 44.dp

/** A `label.row` with its select: the menu offers 公开 and 仅自己可见. */
@Composable
private fun PrivacyRow(list: PrivacyList, value: ListPrivacy, divided: Boolean, enabled: Boolean, onChoose: (ListPrivacy) -> Unit) {
    val colors = ArtVennDesign.colors
    val label = stringResource(list.label)
    val shown = stringResource(value.label)
    var open by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .rowRule(divided, colors.getValue("border-subtle"))
            .heightIn(min = 60.dp)
            .padding(ArtVennDesign.spacing.getValue(4)),
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // `.rowLabel`: the list's icon and its name, gap 8 px.
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowIcon(list.icon)
            Text(label, color = colors.getValue("text-primary"), style = ArtVennDesign.type("body"))
        }
        Box {
            val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
            Box(
                modifier = Modifier
                    .widthIn(max = 200.dp)
                    .defaultMinSize(minHeight = SelectMinHeight)
                    .alpha(if (enabled) 1f else 0.5f)
                    .background(colors.getValue("background-page"), shape)
                    .border(1.dp, colors.getValue("border-subtle"), shape)
                    .settingsNoSwipe()
                    .clickable(enabled = enabled) { open = true }
                    .semantics {
                        role = Role.DropdownList
                        contentDescription = label
                        stateDescription = shown
                    }
                    .testTag(privacySelectTag(list))
                    .padding(ArtVennDesign.spacing.getValue(3)),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(shown, color = colors.getValue("text-primary"), style = ArtVennDesign.type("body"))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = colors.getValue("background-surface")) {
                for (option in listOf(ListPrivacy.PUBLIC, ListPrivacy.PRIVATE)) {
                    DropdownMenuItem(
                        text = { Text(stringResource(option.label), color = colors.getValue("text-primary"), style = ArtVennDesign.type("body")) },
                        onClick = {
                            open = false
                            onChoose(option)
                        },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 已屏蔽账户 (B27)

internal fun unblockTag(id: String): String = "settings-unblock-$id"

/**
 * The help line, the rows (the name with its studio plaque and @handle, 解除屏蔽; no avatar, as
 * on the Web), 暂无已屏蔽账户, 正在读取屏蔽列表…, the error with 重试, and 加载更多.
 */
@Composable
internal fun BlocksPage(account: AccountSettingsState, intents: AccountSettingsIntents) {
    val blocks = account.blocks
    val busy = account.mutationBusy
    SettingsHelp(stringResource(R.string.blocks_help), Modifier.padding(bottom = ArtVennDesign.spacing.getValue(5)))
    if (blocks.loaded && blocks.items.isNotEmpty()) {
        RowsCard {
            blocks.items.forEachIndexed { index, person ->
                BlockedRow(person, divided = index > 0, enabled = !busy && !blocks.loading) { intents.unblock(person.id) }
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = ArtVennDesign.spacing.getValue(4)), verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3))) {
        if (blocks.empty) SettingsStatus(stringResource(R.string.blocks_empty))
        if (blocks.loading) SettingsStatus(stringResource(R.string.blocks_loading))
        blocks.error?.let { error ->
            val message = when (error.kind) {
                BlocksErrorKind.DELETED -> stringResource(R.string.blocks_deleted)
                BlocksErrorKind.UNBLOCK -> commandText(error.failure, R.string.blocks_unblock_failed)
                BlocksErrorKind.READ -> commandText(error.failure, R.string.blocks_read_failed)
            }
            SettingsRetry(message, intents::retryBlocks, enabled = !blocks.loading && !busy)
        }
        if (blocks.hasMore) {
            SettingsAction(stringResource(R.string.inscriptions_load_more), enabled = !busy && !blocks.loading, onClick = intents::loadMoreBlocks)
        }
    }
}

@Composable
private fun BlockedRow(person: AuthorPerson, divided: Boolean, enabled: Boolean, onUnblock: () -> Unit) {
    val colors = ArtVennDesign.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .rowRule(divided, colors.getValue("border-subtle"))
            .heightIn(min = 60.dp)
            .padding(ArtVennDesign.spacing.getValue(4)),
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
            UserIdentity(person.displayName, person.studioName)
            HandleText(person.handle)
        }
        SettingsAction(stringResource(R.string.blocks_unblock), enabled = enabled, onClick = onUnblock, modifier = Modifier.testTag(unblockTag(person.id)))
    }
}

/** `UserIdentity`: the name, then the studio plaque. */
@Composable
internal fun UserIdentity(name: String, studioName: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
        Text(name, color = ArtVennDesign.colors.getValue("text-primary"), style = ArtVennDesign.type("body").copy(fontWeight = FontWeight.Normal))
        StudioPlaque(studioName)
    }
}

/** `<small>@{handle}</small>`. */
@Composable
internal fun HandleText(handle: String, suffix: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.settings_handle, handle),
            color = ArtVennDesign.colors.getValue("text-secondary"),
            style = ArtVennDesign.type("body-small"),
        )
        suffix?.invoke()
    }
}
