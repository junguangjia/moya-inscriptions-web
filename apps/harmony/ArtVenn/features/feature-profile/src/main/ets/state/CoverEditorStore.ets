import { generateRequestUuid } from '@artvenn/core-model';
import { CommunityAuthProfileClient } from '@artvenn/core-network';
import {
  COVER_STEPPED_DIMENSIONS,
  CoverDimensionStep,
  HEIC_UNSUPPORTED_COPY,
  MAX_COMMUNITY_MEDIA_BYTES,
  ProfileImageAdjustments,
  ProfileTonePreset,
  RgbaSourceBitmap,
  exportSteppedCoverPng,
  isUnsupportedHeicPathOrError
} from '../editors/ProfileMediaPipeline';

export type CoverPreviewViewport = 'phone' | 'desktop';
export type CoverReceiptStep = 0 | 1 | 2 | 3 | 4;

export const COVER_DISPLAY_FALLBACK_TIMEOUT_MS: number = 15000;
export const COVER_DISPLAY_FALLBACK_COPY: string = '主页背景已保存，重新打开主页后显示';

/**
 * Full Profile Cover Editor store (HM09):
 * - 4:3 framing with zoom, pan, 90° rotate, straighten, exposure/contrast, tone presets.
 * - Dual live viewport preview (`手机预览` / `电脑预览`) + toggleable safe-area `参考线`.
 * - Stepped PNG export (`1600×1200 -> 1440×1080 -> 1280×960 -> 1024×768`) staying <= 4 MiB (`PNG_MAX_BYTES`).
 * - 4-step receipt progress (`1. 校验元数据 -> 2. 导出画布 -> 3. 上传背景图 -> 4. 应用至主页`).
 * - 15 s post-save display fallback notice + explicit `移除背景` (`mediaId: null`).
 */
@ObservedV2
export class CoverEditorStore {
  @Trace sourceUri: string = '';
  @Trace bitmapRevision: number = 0;
  @Trace zoom: number = 1.0;
  @Trace panX: number = 0;
  @Trace panY: number = 0;
  @Trace rotationQuarterTurns: number = 0;
  @Trace fineAngleDeg: number = 0;
  @Trace tonePreset: ProfileTonePreset = 'original';
  @Trace exposure: number = 0;
  @Trace contrast: number = 0;

  @Trace previewViewport: CoverPreviewViewport = 'phone';
  @Trace showGuides: boolean = true;
  @Trace receiptStep: CoverReceiptStep = 0;
  @Trace receiptLabel: string = '';
  @Trace saving: boolean = false;
  @Trace errorMessage: string = '';
  @Trace lastExportWidth: number = 0;
  @Trace lastExportHeight: number = 0;
  @Trace savedAtMs: number = 0;
  @Trace fallbackDisplayNotice: string = '';

  private sourceBitmap: RgbaSourceBitmap | undefined = undefined;
  private accountGen: number = 0;
  private readonly client: CommunityAuthProfileClient;
  private readonly steppedDimensions: ReadonlyArray<CoverDimensionStep>;
  private readonly maxBytes: number;

  constructor(
    client: CommunityAuthProfileClient,
    steppedDimensions: ReadonlyArray<CoverDimensionStep> = COVER_STEPPED_DIMENSIONS,
    maxBytes: number = MAX_COMMUNITY_MEDIA_BYTES
  ) {
    this.client = client;
    this.steppedDimensions = steppedDimensions;
    this.maxBytes = maxBytes;
  }

  resetForAccountChange(): void {
    this.accountGen += 1;
    this.sourceBitmap = undefined;
    this.sourceUri = '';
    this.resetAdjustments();
    this.previewViewport = 'phone';
    this.showGuides = true;
    this.receiptStep = 0;
    this.receiptLabel = '';
    this.saving = false;
    this.errorMessage = '';
    this.lastExportWidth = 0;
    this.lastExportHeight = 0;
    this.savedAtMs = 0;
    this.fallbackDisplayNotice = '';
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
    this.receiptStep = 0;
    this.receiptLabel = '';
  }

  reportPickerDecodeFailure(uri: string, rawError: string): void {
    this.errorMessage = isUnsupportedHeicPathOrError(uri, rawError)
      ? HEIC_UNSUPPORTED_COPY
      : '无法读取所选照片，请尝试其他 JPG 或 PNG 图片。';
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
  }

  rotate90(): void {
    this.rotationQuarterTurns = (this.rotationQuarterTurns + 1) % 4;
  }

  setZoom(next: number): void {
    this.zoom = Math.max(1.0, Math.min(4.0, Math.round(next * 100) / 100));
  }

  setPan(nextX: number, nextY: number): void {
    const sx = Number.isFinite(nextX) ? nextX : 0;
    const sy = Number.isFinite(nextY) ? nextY : 0;
    this.panX = Math.max(-1.0, Math.min(1.0, sx));
    this.panY = Math.max(-1.0, Math.min(1.0, sy));
  }

  setFineAngleDeg(next: number): void {
    const safe = Number.isFinite(next) ? Math.round(next) : 0;
    this.fineAngleDeg = Math.max(-45, Math.min(45, safe));
  }

  setExposure(next: number): void {
    const safe = Number.isFinite(next) ? next : 0;
    this.exposure = Math.max(-1.0, Math.min(1.0, Math.round(safe * 100) / 100));
  }

  setContrast(next: number): void {
    const safe = Number.isFinite(next) ? next : 0;
    this.contrast = Math.max(-1.0, Math.min(1.0, Math.round(safe * 100) / 100));
  }

  setTonePreset(preset: ProfileTonePreset): void {
    this.tonePreset = preset;
  }

  toggleGuides(): void {
    this.showGuides = !this.showGuides;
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

  evaluateDisplayFallback(nowMs: number, coverRendered: boolean): void {
    if (coverRendered) {
      this.fallbackDisplayNotice = '';
      return;
    }
    if (this.savedAtMs > 0 && nowMs - this.savedAtMs >= COVER_DISPLAY_FALLBACK_TIMEOUT_MS) {
      this.fallbackDisplayNotice = COVER_DISPLAY_FALLBACK_COPY;
    }
  }

  async saveCover(): Promise<boolean> {
    if (this.saving) {
      return false;
    }
    if (this.sourceBitmap === undefined) {
      this.errorMessage = '请先从相册选择一张主页背景照片。';
      return false;
    }
    const gen = this.accountGen;
    const src = this.sourceBitmap;
    this.saving = true;
    this.errorMessage = '';
    this.fallbackDisplayNotice = '';
    try {
      // Step 1: Validate & strip metadata
      this.receiptStep = 1;
      this.receiptLabel = '1 / 4 校验构图与清理隐私元数据…';

      // Step 2: Stepped 4:3 PNG export (bounded strictly <= 4 MiB backend hard cap)
      this.receiptStep = 2;
      this.receiptLabel = '2 / 4 按 4:3 阶梯规格导出洁净画布…';
      const exported = exportSteppedCoverPng(src, this.currentAdjustments(), this.maxBytes, this.steppedDimensions);
      if (!exported.ok || exported.pngBytes === undefined) {
        this.errorMessage = exported.errorMessage;
        return false;
      }
      this.lastExportWidth = exported.width;
      this.lastExportHeight = exported.height;

      // Step 3: Upload owned PNG media
      this.receiptStep = 3;
      this.receiptLabel = '3 / 4 上传主页背景图…';
      const uploadRes = await this.client.uploadOwnedMedia(exported.pngBytes, generateRequestUuid());
      if (gen !== this.accountGen) {
        return false;
      }
      if (!uploadRes.ok || uploadRes.data === undefined) {
        this.errorMessage = uploadRes.errorMessage ?? '主页背景上传失败，请重试。';
        return false;
      }

      // Step 4: Bind to profile background
      this.receiptStep = 4;
      this.receiptLabel = '4 / 4 应用至个人主页…';
      const bindRes = await this.client.changeOwnBackground(uploadRes.data.id, generateRequestUuid());
      if (gen !== this.accountGen) {
        return false;
      }
      if (!bindRes.ok || bindRes.data !== true) {
        this.errorMessage = bindRes.errorMessage ?? '背景应用失败，请重试。';
        return false;
      }
      this.savedAtMs = Date.now();
      this.receiptLabel = `主页背景已保存（${exported.width} × ${exported.height}）`;
      return true;
    } catch {
      if (gen === this.accountGen) {
        this.errorMessage = '背景导出失败，请调整构图或更换照片后重试。';
      }
      return false;
    } finally {
      if (gen === this.accountGen) {
        this.saving = false;
      }
    }
  }

  async removeCover(): Promise<boolean> {
    if (this.saving) {
      return false;
    }
    const gen = this.accountGen;
    this.saving = true;
    this.errorMessage = '';
    try {
      const res = await this.client.changeOwnBackground(null, generateRequestUuid());
      if (gen !== this.accountGen) {
        return false;
      }
      if (!res.ok || res.data !== true) {
        this.errorMessage = res.errorMessage ?? '移除背景失败，请重试。';
        return false;
      }
      this.receiptStep = 0;
      this.receiptLabel = '已移除主页背景。';
      return true;
    } finally {
      if (gen === this.accountGen) {
        this.saving = false;
      }
    }
  }
}
