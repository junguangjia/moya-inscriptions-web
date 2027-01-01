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

export interface AppealContextResolution {
  readonly ok: boolean;
  readonly appeal: AppealCredential | undefined;
}

/**
 * Moderation, Reporting, Private Evidence, Reporting Inbox, and Decision Appeals
 * controller (H3). Enforces fail-closed `AppealCredential` isolation: when
 * `appealModeActive` is true and the 30-minute appeal credential expires,
 * operations fail closed instead of falling back to any normal SessionCredential.
 */
@ObservedV2
export class ModerationStore {
  @Trace appealModeActive: boolean = false;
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

  // Supplement / Statement / Per-decision appeal composer text
  @Trace followUpText: string = '';
  @Trace appealDraftRevision: number = 0;

  private overviewGen: number = 0;
  private accountGen: number = 0;
  private readonly appealDraftsByDecision: Map<string, string> = new Map<string, string>();
  private readonly client: CommunityInteractionClient;
  private readonly appealProvider: () => AppealCredential | undefined;

  constructor(
    client: CommunityInteractionClient,
    appealProvider: () => AppealCredential | undefined = () => undefined
  ) {
    this.client = client;
    this.appealProvider = appealProvider;
  }

  resetForAccountChange(): void {
    this.overviewGen += 1;
    this.accountGen += 1;
    this.appealModeActive = false;
    this.reports = [];
    this.selectedReport = undefined;
    this.inboxItems = [];
    this.decisions = [];
    this.loading = false;
    this.submitting = false;
    this.errorMessage = '';
    this.statusMessage = '';
    this.reportTargetType = 'work';
    this.reportTargetId = '';
    this.reportReason = 'spam_scam';
    this.reportDescription = '';
    this.isRightsNotice = false;
    this.claimantName = '';
    this.claimantContact = '';
    this.rightsBasis = '';
    this.followUpText = '';
    this.appealDraftsByDecision.clear();
    this.appealDraftRevision += 1;
  }

  enterAppealMode(): void {
    this.appealModeActive = true;
    this.errorMessage = '';
  }

  exitAppealMode(): void {
    this.appealModeActive = false;
    this.errorMessage = '';
  }

  getAppealDraft(decisionId: string): string {
    // Touch tracked revision so ArkUI V2 observers re-evaluate when drafts clear or update.
    if (this.appealDraftRevision < 0) {
      return '';
    }
    return this.appealDraftsByDecision.get(decisionId) ?? '';
  }

  setAppealDraft(decisionId: string, text: string): void {
    this.appealDraftsByDecision.set(decisionId, text);
    this.appealDraftRevision += 1;
  }

  private resolveAppealContext(): AppealContextResolution {
    const cred = this.appealProvider();
    if (this.appealModeActive) {
      if (cred === undefined || cred.isExpired(Date.now())) {
        this.errorMessage = '申诉专用会话已失效（限时 30 分钟），请重新登录申诉。';
        return { ok: false, appeal: undefined };
      }
      return { ok: true, appeal: cred };
    }
    if (cred !== undefined && !cred.isExpired(Date.now())) {
      return { ok: true, appeal: cred };
    }
    return { ok: true, appeal: undefined };
  }

  prepareReport(targetType: ReportTargetType, targetId: string): void {
    this.reportTargetType = targetType;
    this.reportTargetId = targetId;
    this.reportReason = 'spam_scam';
    this.reportDescription = '';
    this.isRightsNotice = false;
    this.claimantName = '';
    this.claimantContact = '';
    this.rightsBasis = '';
    this.errorMessage = '';
    this.statusMessage = '';
  }

  async submitReport(): Promise<boolean> {
    if (this.submitting) {
      return false;
    }
    if (this.reportTargetId.length === 0 || this.reportTargetType === 'unknown') {
      this.errorMessage = '举报对象无效。';
      return false;
    }
    const gen = this.accountGen;
    this.submitting = true;
    this.errorMessage = '';
    let req: CreateReportRequest;
    try {
      if (this.isRightsNotice) {
        if (
          this.claimantName.trim().length === 0 ||
          this.claimantContact.trim().length === 0 ||
          this.rightsBasis.trim().length === 0 ||
          this.reportDescription.trim().length === 0
        ) {
          this.errorMessage = '请完整填写权利人姓名、联系方式、权属依据与侵权详细说明。';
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
      if (gen !== this.accountGen) {
        return false;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '举报提交失败，请重试。';
        return false;
      }
      this.selectedReport = res.data;
      const next = this.reports.slice();
      next.unshift(res.data);
      this.reports = next;
      this.reportDescription = '';
      this.claimantName = '';
      this.claimantContact = '';
      this.rightsBasis = '';
      this.statusMessage = '已收到举报并立案，可在「我的举报与申诉」查看进度。';
      return true;
    } finally {
      if (gen === this.accountGen) {
        this.submitting = false;
      }
    }
  }

  async loadModerationOverview(): Promise<void> {
    const ctx = this.resolveAppealContext();
    if (!ctx.ok) {
      return;
    }
    const gen = ++this.overviewGen;
    this.loading = true;
    this.errorMessage = '';
    this.statusMessage = '';
    const appeal = ctx.appeal;
    try {
      const inboxRes = await this.client.readReportingInbox(appeal);
      const decRes = await this.client.listOwnReportingDecisions(1, 20, appeal);
      let repErr: string | undefined = undefined;
      if (appeal === undefined && !this.appealModeActive) {
        const repRes = await this.client.listOwnReports(1, 20);
        if (gen !== this.overviewGen) {
          return;
        }
        if (repRes.ok && repRes.data !== undefined) {
          this.reports = repRes.data.items.slice();
        } else {
          repErr = repRes.errorMessage ?? '无法载入举报记录。';
        }
      }
      if (gen !== this.overviewGen) {
        return;
      }
      if (inboxRes.ok && inboxRes.data !== undefined) {
        this.inboxItems = inboxRes.data.slice();
      }
      if (decRes.ok && decRes.data !== undefined) {
        this.decisions = decRes.data.items.slice();
      }
      if (!inboxRes.ok) {
        this.errorMessage = inboxRes.errorMessage ?? '无法载入系统处置通知。';
      } else if (!decRes.ok) {
        this.errorMessage = decRes.errorMessage ?? '无法载入处理决定列表。';
      } else if (repErr !== undefined) {
        this.errorMessage = repErr;
      }
    } finally {
      if (gen === this.overviewGen) {
        this.loading = false;
      }
    }
  }

  async openReportCase(caseId: string): Promise<boolean> {
    const ctx = this.resolveAppealContext();
    if (!ctx.ok) {
      return false;
    }
    const gen = this.overviewGen;
    this.loading = true;
    this.errorMessage = '';
    try {
      const res = await this.client.readOwnReport(caseId, ctx.appeal);
      if (gen !== this.overviewGen) {
        return false;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '无法载入案件详情。';
        return false;
      }
      this.selectedReport = res.data;
      return true;
    } finally {
      if (gen === this.overviewGen) {
        this.loading = false;
      }
    }
  }

  closeSelectedReport(): void {
    this.selectedReport = undefined;
    this.followUpText = '';
  }

  async uploadEvidence(caseId: string, fileName: string, mimeType: string, contentBase64: string, sensitive: boolean = true): Promise<boolean> {
    if (this.submitting) {
      return false;
    }
    const ctx = this.resolveAppealContext();
    if (!ctx.ok) {
      return false;
    }
    const gen = this.accountGen;
    this.submitting = true;
    this.errorMessage = '';
    try {
      const res = await this.client.uploadPrivateReportEvidence(caseId, {
        fileName,
        mimeType,
        contentBase64,
        sensitive,
        requestId: generateRequestUuid()
      }, ctx.appeal);
      if (gen !== this.accountGen) {
        return false;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '私密证据上传失败，请重试。';
        return false;
      }
      this.statusMessage = `已上传私密材料：${res.data.fileName}`;
      await this.openReportCase(caseId);
      return true;
    } finally {
      if (gen === this.accountGen) {
        this.submitting = false;
      }
    }
  }

  async submitSupplement(caseId: string): Promise<boolean> {
    if (this.submitting) {
      return false;
    }
    if (this.appealModeActive) {
      this.errorMessage = '申诉专用会话不支持向他人举报案件补充材料。';
      return false;
    }
    if (this.followUpText.trim().length === 0) {
      this.errorMessage = '请填写补充说明。';
      return false;
    }
    const gen = this.accountGen;
    this.submitting = true;
    this.errorMessage = '';
    try {
      const res = await this.client.supplementOwnReport(caseId, this.followUpText.trim(), generateRequestUuid());
      if (gen !== this.accountGen) {
        return false;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '补充材料提交失败。';
        return false;
      }
      this.selectedReport = res.data;
      this.followUpText = '';
      this.statusMessage = '已提交补充材料。';
      return true;
    } finally {
      if (gen === this.accountGen) {
        this.submitting = false;
      }
    }
  }

  async submitCounterStatement(caseId: string): Promise<boolean> {
    if (this.submitting) {
      return false;
    }
    const ctx = this.resolveAppealContext();
    if (!ctx.ok) {
      return false;
    }
    if (this.followUpText.trim().length === 0) {
      this.errorMessage = '请填写声明说明。';
      return false;
    }
    const gen = this.accountGen;
    this.submitting = true;
    this.errorMessage = '';
    try {
      const res = await this.client.submitRightsStatement(caseId, this.followUpText.trim(), generateRequestUuid(), ctx.appeal);
      if (gen !== this.accountGen) {
        return false;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '权属声明提交失败。';
        return false;
      }
      this.followUpText = '';
      this.statusMessage = '已提交权属反通知声明。';
      return true;
    } finally {
      if (gen === this.accountGen) {
        this.submitting = false;
      }
    }
  }

  async submitDecisionAppeal(decisionId: string): Promise<boolean> {
    if (this.submitting) {
      return false;
    }
    const ctx = this.resolveAppealContext();
    if (!ctx.ok) {
      return false;
    }
    const perDecision = this.getAppealDraft(decisionId).trim();
    const appealText = perDecision.length > 0 ? perDecision : this.followUpText.trim();
    if (appealText.length === 0) {
      this.errorMessage = '请填写申诉理由。';
      return false;
    }
    const gen = this.accountGen;
    this.submitting = true;
    this.errorMessage = '';
    try {
      const res = await this.client.appealReportingDecision(decisionId, appealText, generateRequestUuid(), ctx.appeal);
      if (gen !== this.accountGen) {
        return false;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '申诉提交失败，请重试。';
        return false;
      }
      this.appealDraftsByDecision.delete(decisionId);
      this.appealDraftRevision += 1;
      this.followUpText = '';
      this.statusMessage = '已提交申诉，复核结果将通过系统通知告知。';
      await this.loadModerationOverview();
      return true;
    } finally {
      if (gen === this.accountGen) {
        this.submitting = false;
      }
    }
  }

  async markInboxItemRead(messageId: string): Promise<boolean> {
    const ctx = this.resolveAppealContext();
    if (!ctx.ok) {
      return false;
    }
    const gen = this.accountGen;
    const res = await this.client.markReportingMessageRead(messageId, ctx.appeal);
    if (gen !== this.accountGen || !res.ok) {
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
