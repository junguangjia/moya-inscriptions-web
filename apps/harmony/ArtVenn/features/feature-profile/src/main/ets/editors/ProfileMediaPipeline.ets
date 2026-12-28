import { PNG_MAX_BYTES, computeCrc32, sanitizePngForCommunityMedia } from '@artvenn/core-model';

export type ProfileTonePreset = 'original' | 'xuan_paper' | 'clear_ink' | 'warm_scroll';

export interface ProfileToneOption {
  readonly id: ProfileTonePreset;
  readonly label: string;
}

export const PROFILE_TONE_OPTIONS: ProfileToneOption[] = [
  { id: 'original', label: '原图' },
  { id: 'xuan_paper', label: '素宣' },
  { id: 'clear_ink', label: '清墨' },
  { id: 'warm_scroll', label: '暖宣' }
];

export interface ProfileImageAdjustments {
  readonly zoom: number; // 1.0 .. 4.0
  readonly panX: number; // -1.0 .. 1.0
  readonly panY: number; // -1.0 .. 1.0
  readonly rotationQuarterTurns: number; // 0 | 1 | 2 | 3
  readonly fineAngleDeg: number; // -45 .. 45
  readonly tonePreset: ProfileTonePreset;
  readonly exposure: number; // -1.0 .. 1.0
  readonly contrast: number; // -1.0 .. 1.0
}

export const DEFAULT_PROFILE_ADJUSTMENTS: ProfileImageAdjustments = {
  zoom: 1.0,
  panX: 0,
  panY: 0,
  rotationQuarterTurns: 0,
  fineAngleDeg: 0,
  tonePreset: 'original',
  exposure: 0,
  contrast: 0
};

export interface RgbaSourceBitmap {
  readonly width: number;
  readonly height: number;
  readonly rgba: Uint8Array;
  readonly sourceUri: string;
}

export interface CoverDimensionStep {
  readonly width: number;
  readonly height: number;
}

export const AVATAR_CANONICAL_SIZE_PX: number = 512;
export const MAX_COMMUNITY_MEDIA_BYTES: number = PNG_MAX_BYTES; // 4 MiB backend hard cap

/** Stepped 4:3 cover export dimensions from highest fidelity down to guaranteed-safe byte cap. */
export const COVER_STEPPED_DIMENSIONS: ReadonlyArray<CoverDimensionStep> = [
  { width: 1600, height: 1200 },
  { width: 1440, height: 1080 },
  { width: 1280, height: 960 },
  { width: 1024, height: 768 }
];

export const HEIC_UNSUPPORTED_COPY: string =
  '当前设备无法打开这张 HEIC 照片，请在相册中导出为 JPG 后再选择';

export function isUnsupportedHeicPathOrError(uri: string, errorMessage: string = ''): boolean {
  const lowerUri = uri.toLowerCase();
  const lowerErr = errorMessage.toLowerCase();
  return (
    lowerUri.endsWith('.heic') ||
    lowerUri.endsWith('.heif') ||
    lowerErr.includes('heic') ||
    lowerErr.includes('heif')
  );
}

function writeU32BE(buf: Uint8Array, offset: number, val: number): void {
  buf[offset] = (val >>> 24) & 0xFF;
  buf[offset + 1] = (val >>> 16) & 0xFF;
  buf[offset + 2] = (val >>> 8) & 0xFF;
  buf[offset + 3] = val & 0xFF;
}

function computeAdler32(data: Uint8Array): number {
  let a = 1;
  let b = 0;
  const MOD = 65521;
  for (let i = 0; i < data.length; i++) {
    a = (a + data[i]) % MOD;
    b = (b + a) % MOD;
  }
  return ((b << 16) | a) >>> 0;
}

function buildPngChunk(type: string, payload: Uint8Array): Uint8Array {
  const out = new Uint8Array(12 + payload.length);
  writeU32BE(out, 0, payload.length);
  for (let i = 0; i < 4; i++) {
    out[4 + i] = type.charCodeAt(i);
  }
  out.set(payload, 8);
  const crc = computeCrc32(out, 4, 4 + payload.length);
  writeU32BE(out, 8 + payload.length, crc);
  return out;
}

/**
 * Wraps raw scanlines into a valid RFC 1950 zlib stream using uncompressed
 * DEFLATE blocks (BTYPE=00), producing 100% standard PNG IDAT bytes with zero
 * native C++ dependencies and passing `sanitizePngForCommunityMedia`.
 */
function zlibStoreCompress(raw: Uint8Array): Uint8Array {
  const maxBlock = 65535;
  const blockCount = Math.max(1, Math.ceil(raw.length / maxBlock));
  const outLen = 2 + raw.length + blockCount * 5 + 4;
  const out = new Uint8Array(outLen);
  // Zlib header: CMF=0x78 (deflate, 32K window), FLG=0x01 (check bits valid)
  out[0] = 0x78;
  out[1] = 0x01;
  let pos = 2;
  let srcOff = 0;
  for (let b = 0; b < blockCount; b++) {
    const remaining = raw.length - srcOff;
    const len = Math.min(maxBlock, remaining);
    const isFinal = b === blockCount - 1;
    out[pos++] = isFinal ? 0x01 : 0x00;
    out[pos++] = len & 0xFF;
    out[pos++] = (len >>> 8) & 0xFF;
    const nlen = (~len) & 0xFFFF;
    out[pos++] = nlen & 0xFF;
    out[pos++] = (nlen >>> 8) & 0xFF;
    if (len > 0) {
      out.set(raw.subarray(srcOff, srcOff + len), pos);
      pos += len;
      srcOff += len;
    }
  }
  writeU32BE(out, pos, computeAdler32(raw));
  return out;
}

export interface PngEncodeAttempt {
  readonly ok: boolean;
  readonly bytes: Uint8Array | undefined;
  readonly errorCode: string | undefined;
}

/**
 * Non-throwing pure ArkTS lossless PNG encoder (RGBA -> RGB 24-bit clean PNG).
 * Output contains ONLY `IHDR`, `sRGB`, single contiguous `IDAT`, and empty `IEND`
 * (zero EXIF/GPS/iCCP/tEXt metadata) and is validated through `sanitizePngForCommunityMedia`.
 */
export function tryEncodeRgbaToSanitizedPng(width: number, height: number, rgba: Uint8Array): PngEncodeAttempt {
  if (!Number.isFinite(width) || !Number.isFinite(height) || width <= 0 || height <= 0) {
    return { ok: false, bytes: undefined, errorCode: 'INVALID_DIMENSIONS' };
  }
  const safeW = Math.max(1, Math.min(8192, Math.floor(width)));
  const safeH = Math.max(1, Math.min(8192, Math.floor(height)));
  if (rgba.length < safeW * safeH * 4) {
    return { ok: false, bytes: undefined, errorCode: 'TRUNCATED_RGBA_BUFFER' };
  }
  const stride = safeW * 3 + 1;
  const scanlines = new Uint8Array(stride * safeH);

  for (let y = 0; y < safeH; y++) {
    const rowStart = y * stride;
    scanlines[rowStart] = 0; // Filter type 0 (None)
    for (let x = 0; x < safeW; x++) {
      const srcIdx = (y * safeW + x) * 4;
      const dstIdx = rowStart + 1 + x * 3;
      const a = rgba[srcIdx + 3];
      if (a >= 255) {
        scanlines[dstIdx] = rgba[srcIdx];
        scanlines[dstIdx + 1] = rgba[srcIdx + 1];
        scanlines[dstIdx + 2] = rgba[srcIdx + 2];
      } else {
        const alpha = a / 255.0;
        const inv = 1.0 - alpha;
        // Composite over Xuan paper #F4F0E6
        scanlines[dstIdx] = clampByte(rgba[srcIdx] * alpha + 244 * inv);
        scanlines[dstIdx + 1] = clampByte(rgba[srcIdx + 1] * alpha + 240 * inv);
        scanlines[dstIdx + 2] = clampByte(rgba[srcIdx + 2] * alpha + 230 * inv);
      }
    }
  }

  const sig = new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]);
  const ihdrPayload = new Uint8Array(13);
  writeU32BE(ihdrPayload, 0, safeW);
  writeU32BE(ihdrPayload, 4, safeH);
  ihdrPayload[8] = 8; // 8-bit depth
  ihdrPayload[9] = 2; // Truecolor RGB
  ihdrPayload[10] = 0; // Compression 0
  ihdrPayload[11] = 0; // Filter 0
  ihdrPayload[12] = 0; // Non-interlaced

  const ihdr = buildPngChunk('IHDR', ihdrPayload);
  const srgb = buildPngChunk('sRGB', new Uint8Array([0]));
  const idat = buildPngChunk('IDAT', zlibStoreCompress(scanlines));
  const iend = buildPngChunk('IEND', new Uint8Array(0));

  const totalLen = sig.length + ihdr.length + srgb.length + idat.length + iend.length;
  const combined = new Uint8Array(totalLen);
  let off = 0;
  combined.set(sig, off); off += sig.length;
  combined.set(ihdr, off); off += ihdr.length;
  combined.set(srgb, off); off += srgb.length;
  combined.set(idat, off); off += idat.length;
  combined.set(iend, off);

  const sanitized = sanitizePngForCommunityMedia(combined);
  if (!sanitized.ok || sanitized.sanitizedBytes === undefined) {
    return { ok: false, bytes: undefined, errorCode: sanitized.errorCode ?? 'UNKNOWN' };
  }
  return { ok: true, bytes: sanitized.sanitizedBytes, errorCode: undefined };
}

export function encodeRgbaToSanitizedPng(width: number, height: number, rgba: Uint8Array): Uint8Array {
  const res = tryEncodeRgbaToSanitizedPng(width, height, rgba);
  if (!res.ok || res.bytes === undefined) {
    throw new Error(`PNG_EXPORT_FAILED:${res.errorCode ?? 'UNKNOWN'}`);
  }
  return res.bytes;
}

function clampByte(v: number): number {
  return Math.max(0, Math.min(255, Math.round(v)));
}

/**
 * Resamples an RGBA source bitmap with crop zoom, pan, 90°+fine rotation,
 * exposure, contrast, and calligraphic tone preset into target `(outW, outH)`.
 */
export function renderAdjustedRgba(
  source: RgbaSourceBitmap,
  outW: number,
  outH: number,
  adj: ProfileImageAdjustments
): Uint8Array {
  const safeOutW = Number.isFinite(outW) && outW > 0 ? Math.floor(outW) : 1;
  const safeOutH = Number.isFinite(outH) && outH > 0 ? Math.floor(outH) : 1;
  const out = new Uint8Array(safeOutW * safeOutH * 4);
  if (
    !Number.isFinite(source.width) ||
    !Number.isFinite(source.height) ||
    source.width <= 0 ||
    source.height <= 0 ||
    source.rgba.length < source.width * source.height * 4
  ) {
    for (let i = 0; i < out.length; i += 4) {
      out[i] = 244;
      out[i + 1] = 240;
      out[i + 2] = 230;
      out[i + 3] = 255;
    }
    return out;
  }

  const safeZoom = Number.isFinite(adj.zoom) ? Math.max(1.0, Math.min(4.0, adj.zoom)) : 1.0;
  const safePanX = Number.isFinite(adj.panX) ? Math.max(-1.0, Math.min(1.0, adj.panX)) : 0;
  const safePanY = Number.isFinite(adj.panY) ? Math.max(-1.0, Math.min(1.0, adj.panY)) : 0;
  const safeQuarter = Number.isFinite(adj.rotationQuarterTurns)
    ? ((Math.round(adj.rotationQuarterTurns) % 4) + 4) % 4
    : 0;
  const safeFine = Number.isFinite(adj.fineAngleDeg) ? Math.max(-45, Math.min(45, adj.fineAngleDeg)) : 0;
  const safeExposure = Number.isFinite(adj.exposure) ? Math.max(-1.0, Math.min(1.0, adj.exposure)) : 0;
  const safeContrast = Number.isFinite(adj.contrast) ? Math.max(-1.0, Math.min(1.0, adj.contrast)) : 0;

  // Isotropic cover-fit scaling accounting for arbitrary clockwise rotation angle `thetaRad`
  // so 90° non-square images never stretch and corners stay inside the source frame.
  const thetaRad = ((safeQuarter * 90 + safeFine) * Math.PI) / 180.0;
  const absCos = Math.abs(Math.cos(thetaRad));
  const absSin = Math.abs(Math.sin(thetaRad));
  const baseScale = Math.max(
    (safeOutW * absCos + safeOutH * absSin) / source.width,
    (safeOutW * absSin + safeOutH * absCos) / source.height
  );
  const effScale = Math.max(1e-6, baseScale * safeZoom);
  const cosInv = Math.cos(-thetaRad);
  const sinInv = Math.sin(-thetaRad);
  const halfOutW = safeOutW * 0.5;
  const halfOutH = safeOutH * 0.5;
  const panPxX = safePanX * safeOutW * 0.35;
  const panPxY = safePanY * safeOutH * 0.35;
  const halfSrcW = source.width * 0.5;
  const halfSrcH = source.height * 0.5;

  const expGain = Math.pow(2, safeExposure * 0.8);
  const contrastFactor = 1.0 + safeContrast * 0.55;

  for (let y = 0; y < safeOutH; y++) {
    const dy = (y + 0.5) - halfOutH - panPxY;
    const uy = dy / effScale;
    for (let x = 0; x < safeOutW; x++) {
      const dx = (x + 0.5) - halfOutW - panPxX;
      const ux = dx / effScale;
      const sx = Math.max(0, Math.min(source.width - 1, Math.floor(halfSrcW + ux * cosInv - uy * sinInv)));
      const sy = Math.max(0, Math.min(source.height - 1, Math.floor(halfSrcH + ux * sinInv + uy * cosInv)));
      const srcIdx = (sy * source.width + sx) * 4;

      const a = source.rgba[srcIdx + 3];
      let r = source.rgba[srcIdx];
      let g = source.rgba[srcIdx + 1];
      let b = source.rgba[srcIdx + 2];
      if (a < 255) {
        const alpha = a / 255.0;
        const inv = 1.0 - alpha;
        r = r * alpha + 244 * inv;
        g = g * alpha + 240 * inv;
        b = b * alpha + 230 * inv;
      }

      // Exposure & contrast
      r = (r * expGain - 128) * contrastFactor + 128;
      g = (g * expGain - 128) * contrastFactor + 128;
      b = (b * expGain - 128) * contrastFactor + 128;

      // Calligraphic paper/ink tone presets
      if (adj.tonePreset === 'xuan_paper') {
        r = r * 0.96 + 10;
        g = g * 0.94 + 8;
        b = b * 0.88 + 4;
      } else if (adj.tonePreset === 'clear_ink') {
        const luma = 0.299 * r + 0.587 * g + 0.114 * b;
        r = luma * 0.98;
        g = luma * 0.97;
        b = luma * 0.94;
      } else if (adj.tonePreset === 'warm_scroll') {
        r = r * 1.04 + 6;
        g = g * 0.98 + 2;
        b = b * 0.86;
      }

      const dstIdx = (y * safeOutW + x) * 4;
      out[dstIdx] = clampByte(r);
      out[dstIdx + 1] = clampByte(g);
      out[dstIdx + 2] = clampByte(b);
      out[dstIdx + 3] = 255;
    }
  }
  return out;
}

/** Synthesizes an artistic Xuan-paper calligraphy sample canvas when user edits before picking a file or in tests. */
export function buildXuanSampleBitmap(width: number = 64, height: number = 48): RgbaSourceBitmap {
  const w = Math.max(8, Math.floor(width));
  const h = Math.max(8, Math.floor(height));
  const rgba = new Uint8Array(w * h * 4);
  for (let y = 0; y < h; y++) {
    const ny = y / Math.max(1, h - 1);
    for (let x = 0; x < w; x++) {
      const nx = x / Math.max(1, w - 1);
      const idx = (y * w + x) * 4;
      const shade = Math.round(((x + y) / (w + h)) * 26);
      const fiber = (((x * 17 + y * 31) % 9) - 4) * 0.7;
      let r = 244 - shade + fiber;
      let g = 240 - shade + fiber;
      let b = 230 - shade + fiber;

      // On larger preview canvases, render delicate ink mountain/brush strokes and a cinnabar corner seal
      if (w >= 120) {
        const ridge = 0.56 + Math.sin(nx * 5.2) * 0.11 + Math.cos(nx * 11.4) * 0.04;
        if (ny > ridge) {
          const depth = Math.min(1, (ny - ridge) * 3.8);
          r = r * (1 - depth * 0.78) + 34 * (depth * 0.78);
          g = g * (1 - depth * 0.78) + 31 * (depth * 0.78);
          b = b * (1 - depth * 0.78) + 27 * (depth * 0.78);
        }
        const inStroke =
          ny > 0.18 && ny < 0.52 &&
          (Math.abs(nx - (0.68 + Math.sin(ny * 12) * 0.015)) < 0.018 ||
            Math.abs(nx - (0.78 + Math.cos(ny * 10) * 0.014)) < 0.016);
        if (inStroke) {
          r = 42;
          g = 38;
          b = 33;
        }
        const inSeal = nx > 0.62 && nx < 0.665 && ny > 0.44 && ny < 0.51;
        if (inSeal) {
          r = 179;
          g = 74;
          b = 50;
        }
      }

      rgba[idx] = clampByte(r);
      rgba[idx + 1] = clampByte(g);
      rgba[idx + 2] = clampByte(b);
      rgba[idx + 3] = 255;
    }
  }
  return { width: w, height: h, rgba, sourceUri: 'memory://xuan-sample' };
}

export interface SteppedCoverExportResult {
  readonly ok: boolean;
  readonly pngBytes: Uint8Array | undefined;
  readonly width: number;
  readonly height: number;
  readonly stepIndex: number;
  readonly errorMessage: string;
}

/**
 * Exports a 4:3 profile cover PNG using stepped dimensions until sanitized bytes
 * satisfy `min(maxBytes, PNG_MAX_BYTES)` (4 MiB backend hard cap). Steps cleanly
 * down on `SIZE_EXCEEDED` without throwing uncaught exceptions.
 */
export function exportSteppedCoverPng(
  source: RgbaSourceBitmap,
  adj: ProfileImageAdjustments,
  maxBytes: number = MAX_COMMUNITY_MEDIA_BYTES,
  steps: ReadonlyArray<CoverDimensionStep> = COVER_STEPPED_DIMENSIONS
): SteppedCoverExportResult {
  const effectiveCap = Math.min(maxBytes, PNG_MAX_BYTES);
  for (let i = 0; i < steps.length; i++) {
    const step = steps[i];
    // Fast lower-bound guard: stored-zlib 24-bit RGB scanlines are always > width * height * 3 bytes.
    if (step.width * step.height * 3 + step.height + 64 > effectiveCap) {
      continue;
    }
    const rgba = renderAdjustedRgba(source, step.width, step.height, adj);
    const attempt = tryEncodeRgbaToSanitizedPng(step.width, step.height, rgba);
    if (attempt.ok && attempt.bytes !== undefined && attempt.bytes.length <= effectiveCap) {
      return {
        ok: true,
        pngBytes: attempt.bytes,
        width: step.width,
        height: step.height,
        stepIndex: i,
        errorMessage: ''
      };
    }
  }
  return {
    ok: false,
    pngBytes: undefined,
    width: 0,
    height: 0,
    stepIndex: steps.length - 1,
    errorMessage: '图片体积超出限制，请裁剪或更换较小的照片后重试。'
  };
}
