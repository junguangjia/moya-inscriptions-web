import { TEXT_LIMITS, generateRequestUuid, validateFeedbackBody } from '@artvenn/core-model';
import { CommunityInteractionClient } from '@artvenn/core-network';

/**
 * Settings user feedback form controller (H3 `behavior-settings-feedback`):
 * - Supports optional private feedback image IDs + text body.
 * - Preserves `pendingSubmissionId` across transient network failures for
 *   idempotent retry without creating duplicate feedback tickets.
 */
@ObservedV2
export class FeedbackStore {
  @Trace messageInput: string = '';
  @Trace attachedImageIds: string[] = [];
  @Trace submitting: boolean = false;
  @Trace errorMessage: string = '';
  @Trace receiptId: string = '';
  @Trace statusMessage: string = '';

  private pendingSubmissionId: string | undefined = undefined;
  private readonly client: CommunityInteractionClient;

  constructor(client: CommunityInteractionClient) {
    this.client = client;
  }

  prepareOpen(): void {
    this.errorMessage = '';
    this.statusMessage = '';
    this.receiptId = '';
  }

  resetForAccountChange(): void {
    this.messageInput = '';
    this.attachedImageIds = [];
    this.submitting = false;
    this.errorMessage = '';
    this.receiptId = '';
    this.statusMessage = '';
    this.pendingSubmissionId = undefined;
  }

  addImageId(mediaId: string): void {
    if (mediaId.length === 0 || this.attachedImageIds.length >= TEXT_LIMITS.feedbackMaxImages) {
      return;
    }
    if (this.attachedImageIds.includes(mediaId)) {
      return;
    }
    const next = this.attachedImageIds.slice();
    next.push(mediaId);
    this.attachedImageIds = next;
  }

  removeImageId(index: number): void {
    if (index < 0 || index >= this.attachedImageIds.length) {
      return;
    }
    const next = this.attachedImageIds.slice();
    next.splice(index, 1);
    this.attachedImageIds = next;
  }

  getPendingSubmissionId(): string | undefined {
    return this.pendingSubmissionId;
  }

  async submit(): Promise<boolean> {
    if (this.submitting) {
      return false;
    }
    const check = validateFeedbackBody(this.messageInput);
    if (!check.valid) {
      this.errorMessage = '请填写反馈内容（不含非法控制字符）。';
      return false;
    }
    if (this.pendingSubmissionId === undefined) {
      this.pendingSubmissionId = generateRequestUuid();
    }
    this.submitting = true;
    this.errorMessage = '';
    try {
      const res = await this.client.submitFeedback({
        submissionId: this.pendingSubmissionId,
        message: check.normalized,
        imageIds: this.attachedImageIds.length > 0 ? this.attachedImageIds : undefined
      });
      if (!res.ok || res.data === undefined) {
        // Preserve pendingSubmissionId & draft text for idempotent retry!
        this.errorMessage = res.errorMessage ?? '反馈发送失败，已保留内容，请稍后重试。';
        return false;
      }
      this.receiptId = res.data.id;
      this.statusMessage = '已收到您的反馈，感谢协助完善由于艺。';
      this.messageInput = '';
      this.attachedImageIds = [];
      this.pendingSubmissionId = undefined;
      return true;
    } finally {
      this.submitting = false;
    }
  }
}
