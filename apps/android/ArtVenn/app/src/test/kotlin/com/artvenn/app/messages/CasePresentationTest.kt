package com.artvenn.app.messages

import com.artvenn.app.R
import com.artvenn.model.CommunityReportAction
import com.artvenn.model.CommunityReportAppealStatus
import com.artvenn.model.CommunityReportDecision
import com.artvenn.model.CommunityReportKind
import com.artvenn.model.CommunityReportMessageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CasePresentationTest {
    @Test
    fun onlyKnownSystemResultsAreTranslatedAndTheReasonRemainsIntact() {
        val kind = CommunityReportMessageKind.RESULT
        val raw = "举报已处理：delete_body。合成理由，复核结果：overturn。"
        val (range, label) = checkNotNull(resultCode(kind, raw))
        assertEquals(R.string.case_delete_body, label)
        assertEquals("举报已处理：删除正文。合成理由，复核结果：overturn。", raw.replaceRange(range, "删除正文"))
        assertEquals(R.string.case_upheld, resultCode(kind, "复核结果：uphold。")?.second)
        assertEquals(R.string.case_overturned, resultCode(kind, "复核结果：overturn。")?.second)
        assertEquals(R.string.case_restrict_comments, resultCode(kind, "处理措施：restrict_comments。")?.second)
        assertNull(resultCode(CommunityReportMessageKind.STATEMENT, raw))
        assertNull(resultCode(CommunityReportMessageKind.NOTICE, raw))
        for (text in listOf("处理措施：future_action。", "复核结果：reject。", "引用$raw", "处理措施：hide")) {
            assertNull(resultCode(kind, text))
        }
    }

    @Test
    fun correctionEffectsAreSpecificToReversedActionsAndReviewType() {
        val time = "2026-12-01T01:02:03Z"
        val action = CommunityReportDecision("report-decision-" + "1".repeat(32), CommunityReportAction.REJECT,
            "合成原因", time, time, null)
        val moderation = CommunityReportKind.MODERATION
        assertNull(action.copy(reversedAt = null).correctionEffect(moderation))
        assertNull(action.correctionEffect(CommunityReportKind.STANDARD))
        assertEquals(R.string.case_rejection_reversed, action.correctionEffect(moderation))
        assertEquals(R.string.case_deletion_reversed, action.copy(action = CommunityReportAction.DELETE_BODY).correctionEffect(moderation))
        assertEquals(R.string.case_removal_reversed, action.copy(action = CommunityReportAction.REMOVE_THREAD).correctionEffect(moderation))
        assertEquals(R.string.case_pending, CommunityReportAppealStatus.PENDING.label)
        assertEquals(R.string.case_upheld, CommunityReportAppealStatus.UPHELD.label)
        assertEquals(R.string.case_overturned, CommunityReportAppealStatus.OVERTURNED.label)
        assertEquals(R.string.support_status_unknown, CommunityReportAppealStatus.UNKNOWN.label)
    }
}
