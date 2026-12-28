import { generateRequestUuid } from '@artvenn/core-model';
import { CommunityAuthProfileClient } from '@artvenn/core-network';
import {
  AVATAR_CANONICAL_SIZE_PX,
  DEFAULT_PROFILE_ADJUSTMENTS,
  HEIC_UNSUPPORTED_COPY,
  ProfileImageAdjustments,
  ProfileTonePreset,
  RgbaSourceBitmap,
  isUnsupportedHeicPathOrError,
  renderAdjustedRgba,
  tryEncodeRgbaToSanitizedPng
} from '../editors/ProfileMediaPipeline';

export type AvatarSavePhase =
  | 'idle'
  | 'exporting'
  | 'uploading'
  | 'waiting_network'
  | 'applying'
  | 'saved'
  | 'error';

/**
 * Full Avatar Editor store (HM09):
 * - 1:1 circular crop reticle, zoom (1x–4x), pan, 90° rotate, fine straighten,
 *   exposure/contrast, and 4 calligraphic paper/ink tone presets.
 * - Exports sanitized 512x512 px PNG (EXIF/GPS/iCCP/tEXt stripped).
 * - Preserves a stable `x-request-id` UUID across network drops and app resume
 *   so background avatar saves resume cleanly without duplicate uploads.
 */
@ObservedV2
export class AvatarEditorStore {
  @Trace sourceUri: string = '';
  @Trace bitmapRevision: number = 0;
  @Trace zoom: number = DEFAULT_PROFILE_ADJUSTMENTS.zoom;
  @Trace panX: number = DEFAULT_PROFILE_ADJUSTMENTS.panX;
  @Trace panY: number = DEFAULT_PROFILE_ADJUSTMENTS.panY;
  @Trace rotationQuarterTurns: number = 0;
  @Trace fineAngleDeg: number = 0;
  @Trace tonePreset: ProfileTonePreset = 'original';
  @Trace exposure: number = 0;
  @Trace contrast: number = 0;

  @Trace savePhase: AvatarSavePhase = 'idle';
  @Trace statusCopy: string = '';
  @Trace errorMessage: string = '';
  @Trace nextAvatarChangeAt: string = '';

  private sourceBitmap: RgbaSourceBitmap | undefined = undefined;
  private activeAccountId: string = '';
  private pendingAccountId: string = '';
  private pendingUploadRequestId: string | undefined = undefined;
  private pendingCommitRequestId: string | undefined = undefined;
  private pendingPngBytes: Uint8Array | undefined = undefined;
  private pendingUploadedMediaId: string | undefined = undefined;
  private saveInFlight: boolean = false;
  private accountGen: number = 0;

  private readonly client: CommunityAuthProfileClient;
  private readonly exportSizePx: number;

  constructor(client: CommunityAuthProfileClient, exportSizePx: number = AVATAR_CANONICAL_SIZE_PX) {
    this.client = client;
    this.exportSizePx = exportSizePx;
  }

  setActiveAccountId(accountId: string): void {
    this.activeAccountId = accountId;
  }

  resetForAccountChange(nextAccountId: string = ''): void {
    this.accountGen += 1;
    this.activeAccountId = nextAccountId;
    this.sourceBitmap = undefined;
    this.sourceUri = '';
    this.zoom = 1.0;
    this.panX = 0;
    this.panY = 0;
    this.rotationQuarterTurns = 0;
    this.fineAngleDeg = 0;
    this.tonePreset = 'original';
    this.exposure = 0;
    this.contrast = 0;
    this.clearPendingUpload();
    this.savePhase = 'idle';
    this.statusCopy = '';
    this.errorMessage = '';
    this.nextAvatarChangeAt = '';
    this.saveInFlight = false;
  }

  hasSelectedPhoto(): boolean {
    return this.sourceBitmap !== undefined;
  }

  getSourceBitmap(): RgbaSourceBitmap | undefined {
    return this.sourceBitmap;
  }

  selectSourceBitmap(bitmap: RgbaSourceBitmap): void {
    if (isUnsupportedHeicPathOrError(bitmap.sourceUri)) {
      this.errorMessage = HEIC_UNSUPPORTED_COPY;
      return;
    }
    this.sourceBitmap = bitmap;
    this.sourceUri = bitmap.sourceUri;
    this.bitmapRevision += 1;
    this.resetAdjustments();
    this.errorMessage = '';
    this.statusCopy = '';
  }

  reportPickerDecodeFailure(uri: string, rawError: string): void {
    this.errorMessage = isUnsupportedHeicPathOrError(uri, rawError)
      ? HEIC_UNSUPPORTED_COPY
      : '无法读取所选照片，请尝试其他 JPG 或 PNG 图片。';
  }

  private invalidatePendingForEdit(): void {
    if (this.pendingPngBytes !== undefined || this.pendingUploadRequestId !== undefined) {
      this.clearPendingUpload();
      if (!this.saveInFlight) {
        this.savePhase = 'idle';
        this.statusCopy = '';
      }
    }
  }

  resetAdjustments(): void {
    this.zoom = 1.0;
    this.panX = 0;
    this.panY = 0;
    this.rotationQuarterTurns = 0;
    this.fineAngleDeg = 0;
    this.tonePreset = 'original';
    this.exposure = 0;
    this.contrast = 0;
    this.invalidatePendingForEdit();
  }

  rotate90(): void {
    this.rotationQuarterTurns = (this.rotationQuarterTurns + 1) % 4;
    this.invalidatePendingForEdit();
  }

  setZoom(next: number): void {
    const safe = Number.isFinite(next) ? next : 1.0;
    this.zoom = Math.max(1.0, Math.min(4.0, Math.round(safe * 100) / 100));
    this.invalidatePendingForEdit();
  }

  setPan(nextX: number, nextY: number): void {
    const sx = Number.isFinite(nextX) ? nextX : 0;
    const sy = Number.isFinite(nextY) ? nextY : 0;
    this.panX = Math.max(-1.0, Math.min(1.0, sx));
    this.panY = Math.max(-1.0, Math.min(1.0, sy));
    this.invalidatePendingForEdit();
  }

  setFineAngleDeg(next: number): void {
    const safe = Number.isFinite(next) ? Math.round(next) : 0;
    this.fineAngleDeg = Math.max(-45, Math.min(45, safe));
    this.invalidatePendingForEdit();
  }

  setExposure(next: number): void {
    const safe = Number.isFinite(next) ? next : 0;
    this.exposure = Math.max(-1.0, Math.min(1.0, Math.round(safe * 100) / 100));
    this.invalidatePendingForEdit();
  }

  setContrast(next: number): void {
    const safe = Number.isFinite(next) ? next : 0;
    this.contrast = Math.max(-1.0, Math.min(1.0, Math.round(safe * 100) / 100));
    this.invalidatePendingForEdit();
  }

  setTonePreset(preset: ProfileTonePreset): void {
    this.tonePreset = preset;
    this.invalidatePendingForEdit();
  }

  currentAdjustments(): ProfileImageAdjustments {
    return {
      zoom: this.zoom,
      panX: this.panX,
      panY: this.panY,
      rotationQuarterTurns: this.rotationQuarterTurns,
      fineAngleDeg: this.fineAngleDeg,
      tonePreset: this.tonePreset,
      exposure: this.exposure,
      contrast: this.contrast
    };
  }

  getPendingUploadRequestId(): string | undefined {
    return this.pendingUploadRequestId;
  }

  getPendingCommitRequestId(): string | undefined {
    return this.pendingCommitRequestId;
  }

  hasPendingResumableSave(currentAccountId?: string): boolean {
    if (this.pendingUploadRequestId === undefined || this.pendingPngBytes === undefined) {
      return false;
    }
    const effectiveAcct = currentAccountId ?? this.activeAccountId;
    if (this.pendingAccountId.length > 0 && effectiveAcct.length > 0 && this.pendingAccountId !== effectiveAcct) {
      return false;
    }
    return true;
  }

  isSaving(): boolean {
    return (
      this.saveInFlight ||
      this.savePhase === 'exporting' ||
      this.savePhase === 'uploading' ||
      this.savePhase === 'applying'
    );
  }

  private clearPendingUpload(): void {
    this.pendingAccountId = '';
    this.pendingUploadRequestId = undefined;
    this.pendingCommitRequestId = undefined;
    this.pendingPngBytes = undefined;
    this.pendingUploadedMediaId = undefined;
  }

  /**
   * Exports sanitized 512px PNG and executes resumable two-step save:
   * 1. `POST /v1/community/media` (stable `x-request-id` UUID)
   * 2. `POST /v1/community/me/avatar` (stable `requestId` UUID across retries)
   */
  async saveAvatar(): Promise<boolean> {
    if (this.saveInFlight) {
      return false;
    }
    this.errorMessage = '';
    if (this.pendingPngBytes === undefined) {
      if (this.sourceBitmap === undefined) {
        this.savePhase = 'error';
        this.errorMessage = '请先从相册选择一张头像照片。';
        return false;
      }
      this.savePhase = 'exporting';
      this.statusCopy = '正在保存头像，回到应用后会继续。';
      const rgba = renderAdjustedRgba(this.sourceBitmap, this.exportSizePx, this.exportSizePx, this.currentAdjustments());
      const encoded = tryEncodeRgbaToSanitizedPng(this.exportSizePx, this.exportSizePx, rgba);
      if (!encoded.ok || encoded.bytes === undefined) {
        this.savePhase = 'error';
        this.errorMessage = '头像导出校验失败，请重试。';
        return false;
      }
      this.pendingAccountId = this.activeAccountId;
      this.pendingPngBytes = encoded.bytes;
      this.pendingUploadRequestId = generateRequestUuid();
      this.pendingCommitRequestId = generateRequestUuid();
    }

    return this.resumePendingSave(this.activeAccountId);
  }

  async resumePendingSave(currentAccountId?: string): Promise<boolean> {
    if (this.saveInFlight || this.pendingPngBytes === undefined || this.pendingUploadRequestId === undefined) {
      return false;
    }
    const effectiveAcct = currentAccountId ?? this.activeAccountId;
    if (this.pendingAccountId.length > 0 && effectiveAcct.length > 0 && this.pendingAccountId !== effectiveAcct) {
      this.clearPendingUpload();
      this.savePhase = 'idle';
      this.statusCopy = '';
      return false;
    }
    const gen = this.accountGen;
    this.saveInFlight = true;
    this.errorMessage = '';
    try {
      if (this.pendingUploadedMediaId === undefined) {
        this.savePhase = 'uploading';
        this.statusCopy = '正在保存头像，回到应用后会继续。';
        const uploadRes = await this.client.uploadOwnedMedia(this.pendingPngBytes, this.pendingUploadRequestId);
        if (gen !== this.accountGen) {
          return false;
        }
        if (uploadRes.isNetworkError) {
          // Keep exact `pendingUploadRequestId` & bytes for idempotent auto-resume!
          this.savePhase = 'waiting_network';
          this.statusCopy = '头像保存等待网络恢复，回到应用后会自动继续。';
          return false;
        }
        if (!uploadRes.ok || uploadRes.data === undefined) {
          this.savePhase = 'error';
          this.errorMessage = uploadRes.errorMessage ?? '头像上传失败，请重试。';
          return false;
        }
        this.pendingUploadedMediaId = uploadRes.data.id;
      }

      if (this.pendingCommitRequestId === undefined) {
        this.pendingCommitRequestId = generateRequestUuid();
      }
      this.savePhase = 'applying';
      const commitRes = await this.client.changeOwnAvatar(this.pendingUploadedMediaId, this.pendingCommitRequestId);
      if (gen !== this.accountGen) {
        return false;
      }
      if (commitRes.isNetworkError) {
        this.savePhase = 'waiting_network';
        this.statusCopy = '头像保存等待网络恢复，回到应用后会自动继续。';
        return false;
      }
      if (!commitRes.ok || commitRes.data === undefined) {
        this.savePhase = 'error';
        this.errorMessage = commitRes.errorMessage ?? '头像更新未能完成，请重试。';
        return false;
      }

      this.nextAvatarChangeAt = commitRes.data;
      this.savePhase = 'saved';
      this.statusCopy = '头像已更新。';
      this.clearPendingUpload();
      return true;
    } finally {
      if (gen === this.accountGen) {
        this.saveInFlight = false;
      }
    }
  }
}
