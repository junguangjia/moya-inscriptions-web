package com.artvenn.app.appeal

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.app.data.PublicApiAccess
import com.artvenn.model.AppealSessionGrant
import com.artvenn.model.AuthChannel
import com.artvenn.model.AuthPasswordLoginRequest
import com.artvenn.model.AuthVerifyRequest
import com.artvenn.model.CommunityReportAppealRequest
import com.artvenn.model.CommunityReportEvidence
import com.artvenn.model.CommunityReportEvidenceUploadRequest
import com.artvenn.model.CommunityReportMaterialRequest
import com.artvenn.model.CommunityReportingDecision
import com.artvenn.model.PasswordIdentifier
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

internal val LocalRestrictedAppealSources = staticCompositionLocalOf<Lazy<RestrictedAppealSources>?> { null }

internal class RestrictedAppealSources(
    private val api: PublicApiAccess,
    private val io: CoroutineDispatcher,
    private val development: Boolean,
) {
    suspend fun capabilities() = withContext(io) {
        api.read { it.authCapabilities() }.also { check(development || !it.developmentOnly) }
    }

    suspend fun password(request: AuthPasswordLoginRequest) = withContext(io) {
        api.read { it.signInForAppeal(request) }
    }

    suspend fun challenge(channel: PasswordIdentifier, identifier: String, key: String) = withContext(io) {
        val wire = when (channel) {
            PasswordIdentifier.EMAIL -> AuthChannel.EMAIL
            PasswordIdentifier.PHONE -> AuthChannel.PHONE
            else -> error("No code channel")
        }
        api.read { it.createAppealSignInChallenge(wire, identifier, key) }
    }

    suspend fun verify(request: AuthVerifyRequest) = withContext(io) {
        api.read { it.verifyAppealSignInChallenge(request) }
    }

    suspend fun checkSession(grant: AppealSessionGrant) = withContext(io) {
        api.read { it.readOwnAppealSession(grant.credential) }.also {
            check(it.profile.id == grant.profile.id)
        }
    }

    suspend fun decisions(grant: AppealSessionGrant, page: Long) = withContext(io) {
        api.read { it.listOwnReportingDecisions(grant.credential, grant.profile.id, page) }
    }

    suspend fun appeal(grant: AppealSessionGrant, decision: CommunityReportingDecision, request: CommunityReportAppealRequest) =
        withContext(io) {
            api.read { it.appealReportingDecision(decision.decision.id, request, grant.credential, grant.profile.id) }
        }

    suspend fun statement(grant: AppealSessionGrant, decision: CommunityReportingDecision, request: CommunityReportMaterialRequest) =
        withContext(io) {
            api.read { it.submitRightsStatement(decision.caseId, request, grant.credential, grant.profile.id) }
        }

    suspend fun uploadEvidence(grant: AppealSessionGrant, caseId: String, request: CommunityReportEvidenceUploadRequest) =
        withContext(io) { api.read { it.uploadPrivateReportEvidence(caseId, request, grant.credential, grant.profile.id) } }

    suspend fun readEvidence(grant: AppealSessionGrant, caseId: String, item: CommunityReportEvidence) =
        withContext(io) { api.read { it.readPrivateReportEvidence(caseId, item, grant.credential, grant.profile.id) } }

    suspend fun stop(grant: AppealSessionGrant) = withContext(io) {
        api.read { it.signOutAppealSession(grant.credential) }
    }
}
