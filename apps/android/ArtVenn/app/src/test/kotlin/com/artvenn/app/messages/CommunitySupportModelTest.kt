package com.artvenn.app.messages

import androidx.lifecycle.viewModelScope
import com.artvenn.model.AuthAccountDeletionRequest
import com.artvenn.model.AuthChallengeRequest
import com.artvenn.model.AuthVerifyRequest
import com.artvenn.model.CommunityReport
import com.artvenn.model.CommunityReportAppealRequest
import com.artvenn.model.CommunityReportEvidence
import com.artvenn.model.CommunityReportEvidenceMimeType
import com.artvenn.model.CommunityReportEvidenceUploadRequest
import com.artvenn.model.CommunityReportKind
import com.artvenn.model.CommunityReportMaterialRequest
import com.artvenn.model.CommunityReportReason
import com.artvenn.model.CommunityReportStatus
import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.CommunityReportTargetType
import com.artvenn.model.CreateCommunityReportRequest
import com.artvenn.model.SubmitFeedbackRequest
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CommunitySupportModelTest {
    @Test
    fun retryingPrivateEvidenceKeepsTheAcceptedRightsComplaint() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val sources = ReportSources()
        val model = CommunitySupportModel(sources)
        try {
            val actor = checkNotNull(model.state.value.actor)
            model.chooseReason(actor, CommunityReportReason.COPYRIGHT)
            model.edit(actor, 0, "合成投诉说明", 10_000)
            val claim = ReportClaim("合成权利人", "contact@example.test", "合成权属依据")
            val evidence = CommunityReportEvidenceUploadRequest.fromBytes(
                "example.pdf", CommunityReportEvidenceMimeType.PDF, "%PDF-1.4".toByteArray(),
                "123e4567-e89b-42d3-a456-426614174000",
            )
            model.submitReport(actor, 0, sources.target, claim, evidence)
            runCurrent()
            assertEquals(CommunityReportKind.RIGHTS_NOTICE, sources.creations.single().kind)
            assertEquals(sources.caseId, model.state.value.reportReceiptId)
            assertTrue(model.state.value.failed)
            assertFalse(model.state.value.uncertain)

            model.submitReport(actor, 0, sources.target, claim, evidence)
            runCurrent()
            assertEquals(1, sources.creations.size)
            assertEquals(listOf(sources.caseId to evidence.requestId, sources.caseId to evidence.requestId), sources.uploads)
            assertTrue(model.state.value.sent)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }
}

private class ReportSources : SupportSources {
    override val identity = MutableStateFlow(
        IdentityState("user-" + "a".repeat(32), null, IdentityStatus.CONFIRMED, 1, 1),
    )
    val target = CommunityReportTarget(CommunityReportTargetType.WORK, "work-" + "b".repeat(32))
    val caseId = "report-" + "c".repeat(32)
    val creations = mutableListOf<CreateCommunityReportRequest>()
    val uploads = mutableListOf<Pair<String, String>>()
    private val time = "2026-12-06T00:00:00Z"

    override suspend fun createReport(actor: MessageActor, command: CreateCommunityReportRequest): CommunityReport {
        creations += command
        return CommunityReport(
            caseId, target, "/?workId=" + target.id + "#detail", command.kind, CommunityReportReason.COPYRIGHT,
            "合成投诉说明", CommunityReportStatus.OPEN, false, 1, time, time,
            null, null, emptyList(), emptyList(),
        )
    }

    override suspend fun uploadEvidence(
        actor: MessageActor,
        caseId: String,
        request: CommunityReportEvidenceUploadRequest,
    ): CommunityReportEvidence {
        uploads += caseId to request.requestId
        if (uploads.size == 1) error("Synthetic transfer interruption")
        val id = "evidence-" + "d".repeat(32)
        return CommunityReportEvidence(id, request.fileName, request.mimeType.wire, request.size.toLong(), true, time,
            "/v1/community/reports/" + caseId + "/evidence/" + id)
    }

    override suspend fun reports(actor: MessageActor, page: Long) = unused()
    override suspend fun decisions(actor: MessageActor, page: Long) = unused()
    override suspend fun notices(actor: MessageActor) = unused()
    override suspend fun report(actor: MessageActor, id: String) = unused()
    override suspend fun markNotice(actor: MessageActor, id: String) = unused()
    override suspend fun feedback(actor: MessageActor, command: SubmitFeedbackRequest) = unused()
    override suspend fun readEvidence(actor: MessageActor, caseId: String, evidence: CommunityReportEvidence) = unused()
    override suspend fun supplement(actor: MessageActor, id: String, command: CommunityReportMaterialRequest) = unused()
    override suspend fun statement(actor: MessageActor, id: String, command: CommunityReportMaterialRequest) = unused()
    override suspend fun appeal(actor: MessageActor, id: String, command: CommunityReportAppealRequest) = unused()
    override suspend fun deletionSecurity(actor: MessageActor) = unused()
    override suspend fun deletionChallenge(actor: MessageActor, request: AuthChallengeRequest) = unused()
    override suspend fun deletionVerify(actor: MessageActor, request: AuthVerifyRequest) = unused()
    override suspend fun prepareDeletion(actor: MessageActor, request: AuthAccountDeletionRequest) = unused()
    private fun unused(): Nothing = error("Unexpected source call")
}
