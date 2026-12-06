package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReportingDtosTest {
    @Test
    fun reporterAndAffectedViewsDecodeOnlyTheirPublishedFields() {
        val report = PublicApiDtoCodec.decodeCommunityReport(REPORT)
        assertEquals(CommunityReportStatus.REVIEWING, report.status)
        assertEquals(CommunityReportTargetType.WORK, report.target.type)
        assertEquals(CommunityReportReason.COPYRIGHT, report.reason)
        assertEquals(EVIDENCE_ID, report.evidence.single().id)
        assertNull(report.appeal)

        val affected = PublicApiDtoCodec.decodeCommunityReportingDecisionPage(
            """{"items":[$AFFECTED],"total":1,"page":2,"pageSize":20}""",
        ).items.single()
        assertEquals(CommunityReportAction.HIDE, affected.decision.action)
        assertEquals(CommunityReportAppealStatus.PENDING, affected.appeal?.status)
        assertNull(affected.decision.reversedAt)
        assertEquals(CommunityReportMessageKind.NOTICE, affected.messages.single().kind)

        val strings = listOf(report, report.target, report.evidence.single(), affected, affected.decision, affected.appeal)
        assertFalse(strings.any { it.toString().contains(PRIVATE_MARKER) })
    }

    @Test
    fun aFutureEnumRemainsUnknownAndNullInboxFieldsStayNullable() {
        assertEquals(
            CommunityReportStatus.UNKNOWN,
            PublicApiDtoCodec.decodeCommunityReport(REPORT.replace("reviewing", "future-review")).status,
        )
        val inbox = PublicApiDtoCodec.decodeCommunityReportingInbox(INBOX)
        assertNull(inbox.items.single().readAt)
        assertFalse(inbox.toString().contains(PRIVATE_MARKER))
        assertFalse(inbox.items.single().toString().contains(PRIVATE_MARKER))
        assertTrue(PublicApiDtoCodec.decodeReportingReadResult("""{"read":true}""").read)
        assertFailsWith<InvalidPublicApiPayload> { PublicApiDtoCodec.decodeReportingReadResult("""{"read":false}""") }
        assertFailsWith<InvalidPublicApiPayload> { PublicApiDtoCodec.decodeCommunityReportingInbox(INBOX.replace(""","readAt":null""", "")) }
    }

    @Test
    fun unsafeCanonicalOrEvidencePathsAndForeignEvidenceAreRefusedWithoutEcho() {
        val candidates = listOf(
            REPORT.replace(CANONICAL_PATH, "//synthetic.example.invalid"),
            REPORT.replace(EVIDENCE_PATH, "https://synthetic.example.invalid/evidence"),
            REPORT.replace(EVIDENCE_PATH, EVIDENCE_PATH.replace(CASE_ID, OTHER_CASE)),
        )
        for (candidate in candidates) {
            val failure = assertFailsWith<InvalidPublicApiPayload> { PublicApiDtoCodec.decodeCommunityReport(candidate) }
            assertEquals("Invalid Public API payload", failure.message)
        }
    }

    private companion object {
        const val CREATED = "2026-12-04T00:00:00.000Z"
        const val PRIVATE_MARKER = "合成私有正文"
        val CASE_ID = "report-${"a".repeat(32)}"
        val OTHER_CASE = "report-${"b".repeat(32)}"
        val EVIDENCE_ID = "evidence-${"c".repeat(32)}"
        val MESSAGE_ID = "report-message-${"d".repeat(32)}"
        val DECISION_ID = "report-decision-${"e".repeat(32)}"
        val WORK_ID = "work-${"f".repeat(32)}"
        val CANONICAL_PATH = "/?workId=$WORK_ID#detail"
        val EVIDENCE_PATH = "/v1/community/reports/$CASE_ID/evidence/$EVIDENCE_ID"
        val TARGET = """{"type":"work","id":"$WORK_ID"}"""
        val EVIDENCE = """{"id":"$EVIDENCE_ID","fileName":"$PRIVATE_MARKER.png","mimeType":"image/png","size":42,"sensitive":true,"createdAt":"$CREATED","downloadPath":"$EVIDENCE_PATH"}"""
        val MESSAGE = """{"id":"$MESSAGE_ID","kind":"notice","text":"$PRIVATE_MARKER","createdAt":"$CREATED"}"""
        val REPORT = """
            {"id":"$CASE_ID","target":$TARGET,"canonicalPath":"$CANONICAL_PATH","kind":"rights_notice","reason":"copyright",
             "description":"$PRIVATE_MARKER","status":"reviewing","urgent":true,"version":2,"createdAt":"$CREATED","updatedAt":"$CREATED",
             "decision":null,"appeal":null,"messages":[$MESSAGE],"evidence":[$EVIDENCE],"staffSnapshot":{"private":"ignored"}}
        """.trimIndent()
        val AFFECTED = """
            {"caseId":"$CASE_ID","kind":"rights_notice","target":$TARGET,"canonicalPath":"$CANONICAL_PATH","evidence":[$EVIDENCE],
             "decision":{"id":"$DECISION_ID","action":"hide","reason":"$PRIVATE_MARKER","createdAt":"$CREATED","reversedAt":null,"reviewReason":null},
             "appeal":{"text":"$PRIVATE_MARKER","status":"pending","createdAt":"$CREATED"},"messages":[$MESSAGE]}
        """.trimIndent()
        val INBOX = """{"items":[{"id":"$MESSAGE_ID","caseId":"$CASE_ID","kind":"notice","text":"$PRIVATE_MARKER","createdAt":"$CREATED","readAt":null}]}"""
    }
}
