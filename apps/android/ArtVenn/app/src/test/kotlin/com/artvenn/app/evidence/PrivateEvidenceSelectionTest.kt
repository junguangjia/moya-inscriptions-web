package com.artvenn.app.evidence

import com.artvenn.model.CommunityReportEvidenceMimeType
import com.artvenn.model.CommunityReportEvidenceUploadRequest
import com.artvenn.reading.account.IdentityChecks
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateEvidenceSelectionTest {
    private val confirmed = IdentityState("user-a", null, IdentityStatus.CONFIRMED, 6, 3)
    private val caseId = "report-a"

    @Test
    fun documentResultWaitsForSameAccountToConfirmAfterReturningFromThePicker() {
        val owner = checkNotNull(confirmed.evidenceSelectionOwner(caseId))
        val selection = PrivateEvidenceSelection(owner)
        assertTrue(selection.begin())

        val checking = IdentityChecks.begin(confirmed).first
        assertFalse(checking.canWrite)
        assertEquals(owner, checking.evidenceSelectionOwner(caseId))
        assertTrue(selection.delivered(checking.evidenceSelectionOwner(caseId), hasDocument = true))
        assertTrue(selection.loading)
        assertFalse(selection.canRead(checking.evidenceSelectionOwner(caseId), ready = checking.canWrite))
        assertNull(selection.draft)

        val draft = CommunityReportEvidenceUploadRequest.fromBytes(
            "synthetic.png", CommunityReportEvidenceMimeType.PNG,
            byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a),
            "10000000-0000-4000-8000-000000000001",
        )
        assertTrue(selection.canRead(confirmed.evidenceSelectionOwner(caseId), ready = confirmed.canWrite))
        selection.finish(confirmed.evidenceSelectionOwner(caseId), draft)
        assertSame(draft, selection.draft)
        assertFalse(selection.loading)
        assertFalse(selection.failed)
        val unavailable = confirmed.copy(status = IdentityStatus.UNAVAILABLE)
        assertEquals(owner, unavailable.evidenceSelectionOwner(caseId))
        assertFalse(unavailable.canWrite)
        assertSame(draft, selection.draft)
    }

    @Test
    fun lateResultCannotBecomeADraftForAnAccountRevisionOrCaseThatDidNotLaunchIt() {
        val owner = checkNotNull(confirmed.evidenceSelectionOwner(caseId))
        for (newOwner in listOf(
            confirmed.copy(accountId = "user-b").evidenceSelectionOwner(caseId),
            confirmed.copy(revision = 7).evidenceSelectionOwner(caseId),
            confirmed.evidenceSelectionOwner("report-b"),
            null,
        )) {
            val selection = PrivateEvidenceSelection(owner)
            assertTrue(selection.begin())
            assertFalse(selection.delivered(newOwner, hasDocument = true))
            assertFalse(selection.choosing)
            assertFalse(selection.loading)
            assertNull(selection.draft)
        }
    }
}
