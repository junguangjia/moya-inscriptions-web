package com.artvenn.model

import java.net.URI
import java.net.URISyntaxException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private const val MAX_REPORTING_SAFE_INTEGER = 9_007_199_254_740_991L
private val REPORT_CASE_ID = Regex("^report-[0-9a-f]{32}$")
private val REPORT_DECISION_ID = Regex("^report-decision-[0-9a-f]{32}$")
private val REPORT_MESSAGE_ID = Regex("^report-message-[0-9a-f]{32}$")
private val REPORT_EVIDENCE_ID = Regex("^evidence-[0-9a-f]{32}$")
private const val REPORT_EVIDENCE_PREFIX = "/v1/community/reports/"
private val REPORT_EVIDENCE_ROUTE =
    Regex("^/v1/community/reports/report-[0-9a-f]{32}/evidence/evidence-[0-9a-f]{32}$")

public fun isReportCaseId(value: String): Boolean = REPORT_CASE_ID.matches(value)

public fun isReportingMessageId(value: String): Boolean = REPORT_MESSAGE_ID.matches(value)

@Serializable
public enum class CommunityReportTargetType {
    @SerialName("work") WORK,
    @SerialName("comment") COMMENT,
    @SerialName("user") USER,
    @SerialName("article") ARTICLE,
    @SerialName("thread") THREAD,
    @SerialName("catalog") CATALOG,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public enum class CommunityReportReason {
    @SerialName("illegal_harmful") ILLEGAL_HARMFUL,
    @SerialName("spam_scam") SPAM_SCAM,
    @SerialName("harassment") HARASSMENT,
    @SerialName("privacy") PRIVACY,
    @SerialName("impersonation") IMPERSONATION,
    @SerialName("copyright") COPYRIGHT,
    @SerialName("other") OTHER,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public enum class CommunityReportStatus {
    @SerialName("open") OPEN,
    @SerialName("reviewing") REVIEWING,
    @SerialName("resolved") RESOLVED,
    @SerialName("appealed") APPEALED,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public enum class CommunityReportKind {
    @SerialName("standard") STANDARD,
    @SerialName("quick_comment") QUICK_COMMENT,
    @SerialName("rights_notice") RIGHTS_NOTICE,
    @SerialName("moderation") MODERATION,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public enum class CommunityReportAction {
    @SerialName("retain") RETAIN,
    @SerialName("hide") HIDE,
    @SerialName("warn") WARN,
    @SerialName("restrict_comments") RESTRICT_COMMENTS,
    @SerialName("suspend") SUSPEND,
    @SerialName("approve") APPROVE,
    @SerialName("reject") REJECT,
    @SerialName("restore") RESTORE,
    @SerialName("delete_body") DELETE_BODY,
    @SerialName("remove_thread") REMOVE_THREAD,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public enum class CommunityReportAppealStatus {
    @SerialName("pending") PENDING,
    @SerialName("upheld") UPHELD,
    @SerialName("overturned") OVERTURNED,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public enum class CommunityReportMessageKind {
    @SerialName("notice") NOTICE,
    @SerialName("statement") STATEMENT,
    @SerialName("result") RESULT,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

/** A reported subject can outlive its public view. Unknown types have no native destination. */
@Serializable
public data class CommunityReportTarget(public val type: CommunityReportTargetType, public val id: String) {
    init {
        require(isPublicUserId(id))
    }

    override fun toString(): String = "CommunityReportTarget"
}

@Serializable
public data class CommunityReportDecision(
    public val id: String,
    public val action: CommunityReportAction,
    public val reason: String,
    public val createdAt: String,
    public val reversedAt: String?,
    public val reviewReason: String?,
) {
    init {
        require(REPORT_DECISION_ID.matches(id))
        requireReportingUtcDateTime(createdAt)
        reversedAt?.let(::requireReportingUtcDateTime)
    }

    override fun toString(): String = "CommunityReportDecision"
}

@Serializable
public data class CommunityReportAppeal(
    public val text: String,
    public val status: CommunityReportAppealStatus,
    public val createdAt: String,
) {
    init {
        requireReportingUtcDateTime(createdAt)
    }

    override fun toString(): String = "CommunityReportAppeal"
}

@Serializable
public data class CommunityReportMessage(
    public val id: String,
    public val kind: CommunityReportMessageKind,
    public val text: String,
    public val createdAt: String,
) {
    init {
        require(isReportingMessageId(id))
        requireReportingUtcDateTime(createdAt)
    }

    override fun toString(): String = "CommunityReportMessage"
}

/** Private metadata only. The Backend-relative route carries no authorization by itself. */
@Serializable
public data class CommunityReportEvidence(
    public val id: String,
    public val fileName: String,
    public val mimeType: String,
    public val size: Long,
    public val sensitive: Boolean,
    public val createdAt: String,
    public val downloadPath: String,
) {
    init {
        require(REPORT_EVIDENCE_ID.matches(id) && size in 1..MAX_REPORTING_SAFE_INTEGER)
        require(REPORT_EVIDENCE_ROUTE.matches(downloadPath) && downloadPath.endsWith("/${id}"))
        requireReportingUtcDateTime(createdAt)
    }

    override fun toString(): String = "CommunityReportEvidence"
}

/** The reporter's view. Staff-only snapshots, applicant contact and audit data are never modeled. */
@Serializable
public data class CommunityReport(
    public val id: String,
    public val target: CommunityReportTarget,
    public val canonicalPath: String,
    public val kind: CommunityReportKind,
    public val reason: CommunityReportReason?,
    public val description: String,
    public val status: CommunityReportStatus,
    public val urgent: Boolean,
    public val version: Long,
    public val createdAt: String,
    public val updatedAt: String,
    public val decision: CommunityReportDecision?,
    public val appeal: CommunityReportAppeal?,
    public val messages: List<CommunityReportMessage>,
    public val evidence: List<CommunityReportEvidence>,
) {
    init {
        require(version in 1..MAX_REPORTING_SAFE_INTEGER)
        requireCaseProjection(id, canonicalPath, evidence)
        requireReportingUtcDateTime(createdAt)
        requireReportingUtcDateTime(updatedAt)
    }

    override fun toString(): String = "CommunityReport"
}

@Serializable
public data class CommunityReportPage(
    public val items: List<CommunityReport>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Long,
) {
    init {
        requireReportingPage(total, page, pageSize)
    }

    override fun toString(): String = "CommunityReportPage"
}

/** The affected account's view. It is separate from the reporter's case and has no reporter fields. */
@Serializable
public data class CommunityReportingDecision(
    public val caseId: String,
    public val kind: CommunityReportKind,
    public val evidence: List<CommunityReportEvidence>,
    public val target: CommunityReportTarget,
    public val canonicalPath: String,
    public val decision: CommunityReportDecision,
    public val appeal: CommunityReportAppeal?,
    public val messages: List<CommunityReportMessage>,
) {
    init {
        requireCaseProjection(caseId, canonicalPath, evidence)
    }

    override fun toString(): String = "CommunityReportingDecision"
}

@Serializable
public data class CommunityReportingDecisionPage(
    public val items: List<CommunityReportingDecision>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Long,
) {
    init {
        requireReportingPage(total, page, pageSize)
    }

    override fun toString(): String = "CommunityReportingDecisionPage"
}

@Serializable
public data class CommunityReportingInboxItem(
    public val id: String,
    public val caseId: String,
    public val kind: CommunityReportMessageKind,
    public val text: String,
    public val createdAt: String,
    public val readAt: String?,
) {
    init {
        require(isReportingMessageId(id) && isReportCaseId(caseId))
        requireReportingUtcDateTime(createdAt)
        readAt?.let(::requireReportingUtcDateTime)
    }

    override fun toString(): String = "CommunityReportingInboxItem"
}

@Serializable
public data class CommunityReportingInbox(public val items: List<CommunityReportingInboxItem>) {
    override fun toString(): String = "CommunityReportingInbox"
}

@Serializable
public data class ReportingReadResult(public val read: Boolean) {
    init {
        require(read)
    }
}

private fun requireCaseProjection(
    caseId: String,
    canonicalPath: String,
    evidence: List<CommunityReportEvidence>,
) {
    require(isReportCaseId(caseId))
    requireReportNavigationPath(canonicalPath)
    require(evidence.all { it.downloadPath == "$REPORT_EVIDENCE_PREFIX$caseId/evidence/${it.id}" })
}

private fun requireReportNavigationPath(value: String) {
    require(value.startsWith('/') && !value.startsWith("//") && '\\' !in value)
    val uri = try {
        URI(value)
    } catch (_: URISyntaxException) {
        throw IllegalArgumentException("Malformed reporting destination")
    }
    require(!uri.isAbsolute && uri.rawAuthority == null)
}

private fun requireReportingPage(total: Long, page: Long, pageSize: Long) {
    require(total in 0..MAX_REPORTING_SAFE_INTEGER)
    require(page in 1..MAX_REPORTING_SAFE_INTEGER && pageSize in 1..MAX_REPORTING_SAFE_INTEGER)
}

private fun requireReportingUtcDateTime(value: String) {
    require(value.endsWith('Z'))
    requirePublishedOffsetDateTime(value)
}

public fun isPrivateReportEvidenceId(value: String): Boolean = REPORT_EVIDENCE_ID.matches(value)

/** Canonical identifier issued for a reporting decision. */
public fun isReportingDecisionId(value: String): Boolean = REPORT_DECISION_ID.matches(value)
