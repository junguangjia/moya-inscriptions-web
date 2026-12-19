package com.artvenn.app.messages

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.artvenn.app.R
import com.artvenn.model.CommunityReportAction
import com.artvenn.model.CommunityReportAppealStatus
import com.artvenn.model.CommunityReportDecision
import com.artvenn.model.CommunityReportKind
import com.artvenn.model.CommunityReportMessageKind
import com.artvenn.model.CommunityReportTargetType
import com.artvenn.model.CommunityReportingDecision

internal val CommunityReportTargetType.label: Int get() = when (this) {
    CommunityReportTargetType.WORK -> R.string.case_work
    CommunityReportTargetType.COMMENT -> R.string.case_comment
    CommunityReportTargetType.USER -> R.string.case_user
    CommunityReportTargetType.ARTICLE -> R.string.case_article
    CommunityReportTargetType.THREAD -> R.string.case_thread
    CommunityReportTargetType.CATALOG -> R.string.case_catalog
    CommunityReportTargetType.UNKNOWN -> R.string.case_unknown
}

internal val CommunityReportAction.label: Int get() = when (this) {
    CommunityReportAction.RETAIN -> R.string.case_retain
    CommunityReportAction.HIDE -> R.string.case_hide
    CommunityReportAction.WARN -> R.string.case_warn
    CommunityReportAction.RESTRICT_COMMENTS -> R.string.case_restrict_comments
    CommunityReportAction.SUSPEND -> R.string.case_suspend
    CommunityReportAction.APPROVE -> R.string.case_approve
    CommunityReportAction.REJECT -> R.string.case_reject
    CommunityReportAction.RESTORE -> R.string.case_restore
    CommunityReportAction.DELETE_BODY -> R.string.case_delete_body
    CommunityReportAction.REMOVE_THREAD -> R.string.case_remove_thread
    CommunityReportAction.UNKNOWN -> R.string.support_status_unknown
}

internal val CommunityReportAppealStatus.label: Int get() = when (this) {
    CommunityReportAppealStatus.PENDING -> R.string.case_pending
    CommunityReportAppealStatus.UPHELD -> R.string.case_upheld
    CommunityReportAppealStatus.OVERTURNED -> R.string.case_overturned
    CommunityReportAppealStatus.UNKNOWN -> R.string.support_status_unknown
}

internal fun CommunityReportDecision.correctionEffect(kind: CommunityReportKind): Int? {
    if (reversedAt == null) return null
    return when (action) {
        CommunityReportAction.REJECT -> R.string.case_rejection_reversed.takeIf { kind == CommunityReportKind.MODERATION }
        CommunityReportAction.DELETE_BODY -> R.string.case_deletion_reversed
        CommunityReportAction.REMOVE_THREAD -> R.string.case_removal_reversed
        else -> null
    }
}

private val resultPrefix = Regex("^(处理措施|举报已处理|复核结果)：([a-z_]+)。")

/** Only the server's leading result code is localized. Reasons and user statements are verbatim. */
internal fun resultCode(kind: CommunityReportMessageKind, text: String): Pair<IntRange, Int>? {
    if (kind != CommunityReportMessageKind.RESULT) return null
    val match = resultPrefix.find(text) ?: return null
    val code = match.groups[2] ?: return null
    val label = if (match.groupValues[1] == "复核结果") {
        when (code.value) {
            "uphold" -> R.string.case_upheld
            "overturn" -> R.string.case_overturned
            else -> return null
        }
    } else {
        CommunityReportAction.entries.firstOrNull {
            it != CommunityReportAction.UNKNOWN && it.name.lowercase() == code.value
        }?.label ?: return null
    }
    return code.range to label
}

@Composable
internal fun caseMessageText(kind: CommunityReportMessageKind, text: String): String {
    val (range, label) = resultCode(kind, text) ?: return text
    return text.replaceRange(range, stringResource(label))
}

/** Both normal and restricted sessions see the affected account's decision, never the reporter's case. */
@Composable
internal fun DecisionCard(item: CommunityReportingDecision, content: @Composable () -> Unit) {
    val decision = item.decision
    val action = stringResource(decision.action.label)
    val title = if (decision.reversedAt == null) action else stringResource(R.string.case_corrected_title, action)
    CommunityCaseCard(title) {
        val moderation = item.kind == CommunityReportKind.MODERATION
        if (moderation) CommunityFormNote(stringResource(R.string.case_moderation))
        SupportDetailText(decision.reason)
        val number = if (moderation) R.string.case_moderation_id else R.string.case_decision_id
        CommunityFormNote(stringResource(number, item.caseId, stringResource(item.target.type.label)))
        messageTime(decision.createdAt)?.let { CommunityFormNote(it) }
        decision.correctionEffect(item.kind)?.let { SupportDetailText(stringResource(it)) }
        decision.reviewReason?.takeIf(String::isNotBlank)?.let { SupportDetailText(stringResource(R.string.case_review, it)) }
        item.appeal?.let { SupportDetailText(stringResource(R.string.case_appeal, stringResource(it.status.label), it.text)) }
        content()
    }
}
