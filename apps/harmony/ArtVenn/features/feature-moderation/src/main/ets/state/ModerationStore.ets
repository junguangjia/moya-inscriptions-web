import {
  AppealCredential,
  CreateReportRequest,
  ReportCase,
  ReportTargetType,
  ReportingDecisionCase,
  ReportingInboxItem,
  SubmittableReportReason,
  generateRequestUuid
} from '@artvenn/core-model';
import { CommunityInteractionClient } from '@artvenn/core-network';

/**
 * Moderation, Reporting, Private Evidence, Reporting Inbox, and Decision Appeals
 * controller (H3). Automatically routes case/decision/evidence/inbox operations
 * through an active restricted `AppealCredential` when present.
 */
@ObservedV2
export class ModerationStore {
  @Trace reports: ReportCase[] = [];
  @Trace selectedReport: ReportCase | undefined = undefined;
  @Trace inboxItems: ReportingInboxItem[] = [];
  @Trace decisions: ReportingDecisionCase[] = [];
  @Trace loading: boolean = false;
  @Trace submitting: boolean = false;
  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  // Report submission sheet state
  @Trace reportTargetType: ReportTargetType = 'work';
  @Trace reportTargetId: string = '';
  @Trace reportReason: SubmittableReportReason = 'spam_scam';
  @Trace reportDescription: string = '';
  @Trace isRightsNotice: boolean = false;
  @Trace claimantName: string = '';
  @Trace claimantContact: string = '';
  @Trace rightsBasis: string = '';

  // Supplement / Statement / Appeal composer text
  @Trace followUpText: string = '';

  private readonly client: CommunityInteractionClient;
  private readonly appealProvider: () => AppealCredential | undefined;

  constructor(
    client: CommunityInteractionClient,
    appealProvider: () => AppealCredential | undefined = () => undefined
  ) {
    this.client = client;
    this.appealProvider = appealProvider;
  }

  private activeAppeal(): AppealCredential | undefined {
    const cred = this.appealProvider();
    if (cred !== undefined && cred.isExpired(Date.now())) {
      return undefined;
    }
    return cred;
  }

  prepareReport(targetType: ReportTargetType, targetId: string): void {
    this.reportTargetType = targetType;
    this.reportTargetId = targetId;
    this.reportReason = 'spam_scam';
    this.reportDescription = '';
    this.isRightsNotice = false;
    this.errorMessage = '';
    this.statusMessage = '';
  }

  async submitReport(): Promise<boolean> {
    if (this.reportTargetId.length === 0 || this.reportTargetType === 'unknown') {
      this.errorMessage = '举报对象无效。';
      return false;
    }
    this.submitting = true;
    this.errorMessage = '';
    let req: CreateReportRequest;
    if (this.isRightsNotice) {
      if (this.claimantName.trim().length === 0 || this.claimantContact.trim().length === 0 || this.rightsBasis.trim().length === 0) {
        this.submitting = false;
        this.errorMessage = '请完整填写权利人姓名、联系方式与权属依据。';
        return false;
      }
      req = {
        kind: 'rights_notice',
        targetType: this.reportTargetType,
        targetId: this.reportTargetId,
        claimantName: this.claimantName.trim(),
        contact: this.claimantContact.trim(),
        rightsBasis: this.rightsBasis.trim(),
        description: this.reportDescription.trim(),
        requestId: generateRequestUuid()
      };
    } else if (this.reportTargetType === 'comment') {
      req = {
        kind: 'quick_comment',
        commentId: this.reportTargetId,
        requestId: generateRequestUuid()
      };
    } else {
      req = {
        kind: 'standard',
        reason: this.reportReason,
        targetType: this.reportTargetType,
        targetId: this.reportTargetId,
        description: this.reportDescription.trim().length > 0 ? this.reportDescription.trim() : undefined,
        requestId: generateRequestUuid()
      };
    }

    const res = await this.client.createReport(req);
    this.submitting = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '举报提交失败，请重试。';
      return false;
    }
    this.selectedReport = res.data;
    const next = this.reports.slice();
    next.unshift(res.data);
    this.reports = next;
    this.statusMessage = '已收到举报并立案，可在「我的举报与申诉」查看进度。';
    return true;
  }

  async loadModerationOverview(): Promise<void> {
    this.loading = true;
    this.errorMessage = '';
    const appeal = this.activeAppeal();
    const inboxRes = await this.client.readReportingInbox(appeal);
    const decRes = await this.client.listOwnReportingDecisions(1, 20, appeal);
    if (appeal === undefined) {
      const repRes = await this.client.listOwnReports(1, 20);
      if (repRes.ok && repRes.data !== undefined) {
        this.reports = repRes.data.items.slice();
      }
    }
    this.loading = false;
    if (inboxRes.ok && inboxRes.data !== undefined) {
      this.inboxItems = inboxRes.data.slice();
    }
    if (decRes.ok && decRes.data !== undefined) {
      this.decisions = decRes.data.items.slice();
    }
  }

  async openReportCase(caseId: string): Promise<boolean> {
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.readOwnReport(caseId, this.activeAppeal());
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法载入案件详情。';
      return false;
    }
    this.selectedReport = res.data;
    return true;
  }

  async uploadEvidence(caseId: string, fileName: string, mimeType: string, contentBase64: string, sensitive: boolean = true): Promise<boolean> {
    this.submitting = true;
    this.errorMessage = '';
    const res = await this.client.uploadPrivateReportEvidence(caseId, {
      fileName,
      mimeType,
      contentBase64,
      sensitive,
      requestId: generateRequestUuid()
    }, this.activeAppeal());
    this.submitting = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '私密证据上传失败，请重试。';
      return false;
    }
    this.statusMessage = `已上传私密材料：${res.data.fileName}`;
    await this.openReportCase(caseId);
    return true;
  }

  async submitSupplement(caseId: string): Promise<boolean> {
    if (this.followUpText.trim().length === 0) {
      this.errorMessage = '请填写补充说明。';
      return false;
    }
    this.submitting = true;
    this.errorMessage = '';
    const res = await this.client.supplementOwnReport(caseId, this.followUpText.trim(), generateRequestUuid(), this.activeAppeal());
    this.submitting = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '补充材料提交失败。';
      return false;
    }
    this.selectedReport = res.data;
    this.followUpText = '';
    this.statusMessage = '已提交补充材料。';
    return true;
  }

  async submitCounterStatement(caseId: string): Promise<boolean> {
    if (this.followUpText.trim().length === 0) {
      this.errorMessage = '请填写声明说明。';
      return false;
    }
    this.submitting = true;
    this.errorMessage = '';
    const res = await this.client.submitRightsStatement(caseId, this.followUpText.trim(), generateRequestUuid(), this.activeAppeal());
    this.submitting = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '权属声明提交失败。';
      return false;
    }
    this.followUpText = '';
    this.statusMessage = '已提交权属反通知声明。';
    return true;
  }

  async submitDecisionAppeal(decisionId: string): Promise<boolean> {
    if (this.followUpText.trim().length === 0) {
      this.errorMessage = '请填写申诉理由。';
      return false;
    }
    this.submitting = true;
    this.errorMessage = '';
    const res = await this.client.appealReportingDecision(decisionId, this.followUpText.trim(), generateRequestUuid(), this.activeAppeal());
    this.submitting = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '申诉提交失败，请重试。';
      return false;
    }
    this.followUpText = '';
    this.statusMessage = '已提交申诉，复核结果将通过系统通知告知。';
    await this.loadModerationOverview();
    return true;
  }

  async markInboxItemRead(messageId: string): Promise<boolean> {
    const res = await this.client.markReportingMessageRead(messageId, this.activeAppeal());
    if (!res.ok) {
      return false;
    }
    const nowIso = new Date().toISOString();
    this.inboxItems = this.inboxItems.map((m: ReportingInboxItem): ReportingInboxItem => {
      if (m.id !== messageId) {
        return m;
      }
      const nextMsg: ReportingInboxItem = {
        id: m.id,
        caseId: m.caseId,
        kind: m.kind,
        text: m.text,
        createdAt: m.createdAt,
        readAt: nowIso
      };
      return nextMsg;
    });
    return true;
  }
}
