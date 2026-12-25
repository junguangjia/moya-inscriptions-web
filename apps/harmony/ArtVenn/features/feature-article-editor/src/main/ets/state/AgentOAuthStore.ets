import {
  ArticleApprovalCandidate,
  ArticleApprovalResult,
  ArticleApprovalReview,
  ArticleAuthoringGrant,
  ArticleAuthoringScope,
  ArticleConsentReview,
  CreateArticleAuthoringGrantCommand,
  generateRequestUuid,
  isSafeExternalLinkUrl
} from '@artvenn/core-model';
import { ArticleAuthoringClient } from '@artvenn/core-network';

export type AgentOAuthViewMode = 'connections' | 'consent' | 'approval';

export function extractSafeOrigin(rawUrl: string): string {
  const trimmed = rawUrl.trim();
  if (!isSafeExternalLinkUrl(trimmed)) {
    return '';
  }
  const schemeEnd = trimmed.indexOf('://');
  if (schemeEnd < 0) {
    return '';
  }
  const scheme = trimmed.slice(0, schemeEnd).toLowerCase();
  const rest = trimmed.slice(schemeEnd + 3);
  let authorityEnd = rest.length;
  const slashIdx = rest.indexOf('/');
  const qIdx = rest.indexOf('?');
  const hIdx = rest.indexOf('#');
  if (slashIdx >= 0 && slashIdx < authorityEnd) {
    authorityEnd = slashIdx;
  }
  if (qIdx >= 0 && qIdx < authorityEnd) {
    authorityEnd = qIdx;
  }
  if (hIdx >= 0 && hIdx < authorityEnd) {
    authorityEnd = hIdx;
  }
  const authority = rest.slice(0, authorityEnd).toLowerCase();
  if (authority.length === 0) {
    return '';
  }
  return `${scheme}://${authority}`;
}

/**
 * Isolated AI Agent OAuth Consent, Candidate Approval & Connections Store (HD7 / HD10):
 * - Drives all 7 OAuth/delegation APIs under `/v1/community/article-authoring/{connections,consents,approvals}`.
 * - Keeps human review & approval native; exposes `ephemeralResumeUrl` strictly for
 *   completing external OAuth redirects in an origin-locked, zero-persistence ArkWeb sheet.
 */
@ObservedV2
export class AgentOAuthStore {
  @Trace viewMode: AgentOAuthViewMode = 'connections';
  @Trace loading: boolean = false;
  @Trace submitting: boolean = false;
  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  // Connections management
  @Trace connections: ArticleAuthoringGrant[] = [];

  // Consent flow
  @Trace activeConsentUid: string = '';
  @Trace consentReview: ArticleConsentReview | undefined = undefined;
  @Trace grantPublishScope: boolean = false;

  // Candidate approval flow
  @Trace approvalReview: ArticleApprovalReview | undefined = undefined;
  @Trace approvalResult: ArticleApprovalResult | undefined = undefined;

  // Ephemeral origin-locked ArkWeb OAuth handoff URL (cleared on close)
  @Trace ephemeralResumeUrl: string = '';
  @Trace allowedWebOrigins: string[] = [];

  private readonly client: ArticleAuthoringClient;
  private readonly baseTrustedOrigins: string[];

  constructor(client: ArticleAuthoringClient, trustedOrigins: ReadonlyArray<string> = []) {
    this.client = client;
    const origins: string[] = [];
    for (let i = 0; i < trustedOrigins.length; i++) {
      const origin = extractSafeOrigin(trustedOrigins[i]);
      if (origin.length > 0 && origins.indexOf(origin) < 0) {
        origins.push(origin);
      }
    }
    this.baseTrustedOrigins = origins;
  }

  reset(): void {
    this.viewMode = 'connections';
    this.loading = false;
    this.submitting = false;
    this.errorMessage = '';
    this.statusMessage = '';
    this.connections = [];
    this.activeConsentUid = '';
    this.consentReview = undefined;
    this.grantPublishScope = false;
    this.approvalReview = undefined;
    this.approvalResult = undefined;
    this.ephemeralResumeUrl = '';
    this.allowedWebOrigins = [];
  }

  private buildAllowedOrigins(resumeUrl: string): string[] {
    const origins: string[] = this.baseTrustedOrigins.slice();
    const resumeOrigin = extractSafeOrigin(resumeUrl);
    if (resumeOrigin.length > 0 && origins.indexOf(resumeOrigin) < 0) {
      origins.push(resumeOrigin);
    }
    if (this.consentReview !== undefined) {
      for (let i = 0; i < this.consentReview.redirectUris.length; i++) {
        const redirOrigin = extractSafeOrigin(this.consentReview.redirectUris[i]);
        if (redirOrigin.length > 0 && origins.indexOf(redirOrigin) < 0) {
          origins.push(redirOrigin);
        }
      }
    }
    return origins;
  }

  /** Origin-lock guard for the ephemeral ArkWeb `onLoadIntercept` hook (HD7). */
  isAllowedEphemeralNavigation(rawUrl: string): boolean {
    const trimmed = rawUrl.trim();
    if (trimmed === 'about:blank') {
      return true;
    }
    const origin = extractSafeOrigin(trimmed);
    if (origin.length === 0) {
      return false;
    }
    return this.allowedWebOrigins.indexOf(origin) >= 0;
  }

  reportBlockedNavigation(): void {
    this.errorMessage = '已拦截非授信来源跳转，以保护账号安全。';
  }

  async loadConnections(): Promise<void> {
    this.viewMode = 'connections';
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.listOwnArticleAgentConnections();
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法读取已授权的写作协作连接。';
      return;
    }
    this.connections = res.data.items.slice();
  }

  async revokeConnection(grant: ArticleAuthoringGrant): Promise<boolean> {
    this.submitting = true;
    this.errorMessage = '';
    const res = await this.client.revokeOwnArticleAgentConnection(grant.id, {
      requestId: generateRequestUuid(),
      expectedGeneration: grant.generation
    });
    this.submitting = false;
    if (!res.ok) {
      this.errorMessage = res.errorMessage ?? '撤销连接失败，请重试。';
      return false;
    }
    this.statusMessage = '已撤销该协作客户端授权。';
    await this.loadConnections();
    return true;
  }

  async openConsentReview(uid: string): Promise<boolean> {
    this.viewMode = 'consent';
    this.activeConsentUid = uid;
    this.consentReview = undefined;
    this.ephemeralResumeUrl = '';
    this.loading = true;
    this.errorMessage = '';
    this.statusMessage = '';
    const res = await this.client.reviewOwnArticleAgentConsent(uid);
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '授权请求已过期或不可用。';
      return false;
    }
    this.consentReview = res.data;
    this.grantPublishScope = res.data.scopes.indexOf('artvenn:article:publish') >= 0;
    return true;
  }

  async submitConsentDecision(approve: boolean): Promise<boolean> {
    if (this.consentReview === undefined) {
      return false;
    }
    const scopes: ArticleAuthoringScope[] = ['artvenn:article:draft'];
    if (approve && this.grantPublishScope && this.consentReview.scopes.indexOf('artvenn:article:publish') >= 0) {
      scopes.push('artvenn:article:publish');
    }
    this.submitting = true;
    this.errorMessage = '';
    const cmd: CreateArticleAuthoringGrantCommand = {
      requestId: generateRequestUuid(),
      interactionUid: this.consentReview.interactionUid,
      consentTicket: this.consentReview.consentTicket,
      scopes
    };
    const res = approve
      ? await this.client.approveOwnArticleAgentConsent(this.consentReview.interactionUid, cmd)
      : await this.client.denyOwnArticleAgentConsent(this.consentReview.interactionUid, cmd);
    this.submitting = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '提交授权决定失败。';
      return false;
    }
    this.statusMessage = res.data.decision === 'approve' ? '已批准授权，正在完成安全回调。' : '已拒绝此次授权请求。';
    if (isSafeExternalLinkUrl(res.data.resumeUrl)) {
      this.allowedWebOrigins = this.buildAllowedOrigins(res.data.resumeUrl);
      this.ephemeralResumeUrl = res.data.resumeUrl;
    }
    return true;
  }

  closeEphemeralWeb(): void {
    this.ephemeralResumeUrl = '';
    this.allowedWebOrigins = [];
  }

  async openCandidateApprovalReview(candidate: ArticleApprovalCandidate): Promise<boolean> {
    this.viewMode = 'approval';
    this.approvalReview = undefined;
    this.approvalResult = undefined;
    this.loading = true;
    this.errorMessage = '';
    this.statusMessage = '';
    const res = await this.client.reviewOwnArticleAgentCandidate(candidate);
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法读取待批准文章候选版本。';
      return false;
    }
    this.approvalReview = res.data;
    return true;
  }

  async approveActiveCandidate(): Promise<boolean> {
    const rev = this.approvalReview;
    if (rev === undefined) {
      return false;
    }
    this.submitting = true;
    this.errorMessage = '';
    const res = await this.client.approveOwnArticleAgentCandidate({
      requestId: generateRequestUuid(),
      connectionId: rev.connection.id,
      articleId: rev.preview.draft.id,
      expectedVersion: rev.preview.draft.version,
      fingerprint: rev.preview.draft.fingerprint,
      reviewTicket: rev.reviewTicket
    });
    this.submitting = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '批准候选版本失败。';
      return false;
    }
    this.approvalResult = res.data;
    this.statusMessage = `已批准版本 v${res.data.expectedVersion}，授权凭证已生效。`;
    return true;
  }
}
