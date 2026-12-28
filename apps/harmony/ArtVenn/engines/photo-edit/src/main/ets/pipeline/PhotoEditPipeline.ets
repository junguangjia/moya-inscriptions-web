import {
  MediaCrop,
  StandardComponentOutcome,
  computeCrc32,
  computeSha256Hex
} from '@artvenn/core-model';
import {
  DEFAULT_PHOTO_EDIT_RECIPE,
  LightToneAdjustments,
  PhotoEditRecipe,
  PhotoLookPreset,
  hasPixelLevelEdits,
  isPerspectiveIdentity,
  sanitizeCropRect
} from '../model/PhotoEditRecipe';
import {
  HomographyMatrix3x3,
  IDENTITY_HOMOGRAPHY,
  applyHomography,
  buildEffectiveSourceQuad,
  solveUnitSquareToQuadHomography
} from './HomographyWarp';

export interface PhotoRgbaFrame {
  readonly width: number;
  readonly height: number;
  readonly rgba: Uint8Array;
  readonly sourceUri: string;
}

export interface StandardImageV1Result {
  readonly ok: boolean;
  readonly width: number;
  readonly height: number;
  readonly pngBytes: Uint8Array | undefined;
  readonly sha256: string;
  readonly standardOutcome: StandardComponentOutcome;
  readonly bakedPixelEdits: boolean;
  readonly errorMessage: string;
}

/** `standard-image-v1` bounded long-scroll / large-photo export constraints. */
export const STANDARD_IMAGE_V1_MAX_EDGE_PX: number = 2560;
export const STANDARD_IMAGE_V1_LONG_SCROLL_MAX_PIXELS: number = 4800000;
export const STANDARD_IMAGE_V1_DEFAULT_MAX_BYTES: number = 10485760;

function clampByte(v: number): number {
  return Math.max(0, Math.min(255, Math.round(v)));
}

function writeU32BE(buf: Uint8Array, offset: number, val: number): void {
  buf[offset] = (val >>> 24) & 0xff;
  buf[offset + 1] = (val >>> 16) & 0xff;
  buf[offset + 2] = (val >>> 8) & 0xff;
  buf[offset + 3] = val & 0xff;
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

function zlibStore(raw: Uint8Array): Uint8Array {
  const maxBlock = 65535;
  const blockCount = Math.max(1, Math.ceil(raw.length / maxBlock));
  const out = new Uint8Array(2 + raw.length + blockCount * 5 + 4);
  out[0] = 0x78;
  out[1] = 0x01;
  let pos = 2;
  let srcOff = 0;
  for (let b = 0; b < blockCount; b++) {
    const len = Math.min(maxBlock, raw.length - srcOff);
    out[pos++] = b === blockCount - 1 ? 0x01 : 0x00;
    out[pos++] = len & 0xff;
    out[pos++] = (len >>> 8) & 0xff;
    const nlen = (~len) & 0xffff;
    out[pos++] = nlen & 0xff;
    out[pos++] = (nlen >>> 8) & 0xff;
    if (len > 0) {
      out.set(raw.subarray(srcOff, srcOff + len), pos);
      pos += len;
      srcOff += len;
    }
  }
  writeU32BE(out, pos, computeAdler32(raw));
  return out;
}

/** Encodes RGBA frame to clean metadata-free 24-bit sRGB PNG bytes. */
export function encodePhotoFrameToCleanPng(frame: PhotoRgbaFrame): Uint8Array {
  const w = Math.max(1, Math.floor(frame.width));
  const h = Math.max(1, Math.floor(frame.height));
  const stride = w * 3 + 1;
  const scanlines = new Uint8Array(stride * h);
  for (let y = 0; y < h; y++) {
    const rowStart = y * stride;
    scanlines[rowStart] = 0;
    for (let x = 0; x < w; x++) {
      const si = (y * w + x) * 4;
      const di = rowStart + 1 + x * 3;
      if (si + 2 < frame.rgba.length) {
        scanlines[di] = frame.rgba[si];
        scanlines[di + 1] = frame.rgba[si + 1];
        scanlines[di + 2] = frame.rgba[si + 2];
      } else {
        scanlines[di] = 0xf4;
        scanlines[di + 1] = 0xf0;
        scanlines[di + 2] = 0xe6;
      }
    }
  }

  const sig = new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]);
  const ihdrPayload = new Uint8Array(13);
  writeU32BE(ihdrPayload, 0, w);
  writeU32BE(ihdrPayload, 4, h);
  ihdrPayload[8] = 8;
  ihdrPayload[9] = 2;
  const ihdr = buildPngChunk('IHDR', ihdrPayload);
  const srgb = buildPngChunk('sRGB', new Uint8Array([0]));
  const idat = buildPngChunk('IDAT', zlibStore(scanlines));
  const iend = buildPngChunk('IEND', new Uint8Array(0));

  const out = new Uint8Array(sig.length + ihdr.length + srgb.length + idat.length + iend.length);
  let off = 0;
  out.set(sig, off); off += sig.length;
  out.set(ihdr, off); off += ihdr.length;
  out.set(srgb, off); off += srgb.length;
  out.set(idat, off); off += idat.length;
  out.set(iend, off);
  return out;
}

/** Computes bounded target output dimensions handling both regular photos & ultra-tall scrolls. */
export function computeBoundedStandardDimensions(
  srcWidth: number,
  srcHeight: number,
  maxEdgePx: number = STANDARD_IMAGE_V1_MAX_EDGE_PX,
  maxPixels: number = STANDARD_IMAGE_V1_LONG_SCROLL_MAX_PIXELS
): ReadonlyArray<number> {
  if (!Number.isFinite(srcWidth) || !Number.isFinite(srcHeight) || srcWidth <= 0 || srcHeight <= 0) {
    return [1, 1];
  }
  let w = Math.max(1, Math.floor(srcWidth));
  let h = Math.max(1, Math.floor(srcHeight));
  const aspect = Math.max(w, h) / Math.min(w, h);
  if (aspect >= 3.0) {
    // Long scroll / stele rubbing: bound by total pixel budget so calligraphy stays legible!
    const currentPixels = w * h;
    if (currentPixels > maxPixels) {
      const scale = Math.sqrt(maxPixels / currentPixels);
      w = Math.max(1, Math.round(w * scale));
      h = Math.max(1, Math.round(h * scale));
    }
    return [w, h];
  }
  const longest = Math.max(w, h);
  if (longest > maxEdgePx) {
    const scale = maxEdgePx / longest;
    w = Math.max(1, Math.round(w * scale));
    h = Math.max(1, Math.round(h * scale));
  }
  return [w, h];
}

function applySevenLightControls(
  rIn: number,
  gIn: number,
  bIn: number,
  light: LightToneAdjustments
): number[] {
  // 1. Exposure (EV scale)
  const expGain = Math.pow(2.0, light.exposure * 1.1);
  let r = rIn * expGain;
  let g = gIn * expGain;
  let b = bIn * expGain;

  // 2. Brightness additive lift
  const brightShift = light.brightness * 42.0;
  r += brightShift;
  g += brightShift;
  b += brightShift;

  // 3. Highlights & 4. Shadows selective tonal curves by luminance
  const luma = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
  const clampedLuma = Math.max(0, Math.min(1, luma));
  const shadowWeight = (1.0 - clampedLuma) * (1.0 - clampedLuma);
  const highlightWeight = clampedLuma * clampedLuma;
  const toneShift = light.shadows * shadowWeight * 56.0 + light.highlights * highlightWeight * 56.0;
  r += toneShift;
  g += toneShift;
  b += toneShift;

  // 5. Brilliance (midtone clarity + subtle shadow open / highlight recovery)
  if (Math.abs(light.brilliance) > 1e-4) {
    const midWeight = 4.0 * clampedLuma * (1.0 - clampedLuma);
    const brillDelta = light.brilliance * midWeight * 34.0;
    r += brillDelta;
    g += brillDelta;
    b += brillDelta;
  }

  // 6. Contrast pivot around 128
  const contrastFactor = 1.0 + light.contrast * 0.65;
  r = (r - 128.0) * contrastFactor + 128.0;
  g = (g - 128.0) * contrastFactor + 128.0;
  b = (b - 128.0) * contrastFactor + 128.0;

  // 7. Black point floor compression
  if (Math.abs(light.blackPoint) > 1e-4) {
    const bp = light.blackPoint * 38.0;
    const denom = Math.max(32.0, 255.0 - bp);
    r = ((r - bp) / denom) * 255.0;
    g = ((g - bp) / denom) * 255.0;
    b = ((b - bp) / denom) * 255.0;
  }

  return [r, g, b];
}

function applyCalligraphicLook(
  rIn: number,
  gIn: number,
  bIn: number,
  look: PhotoLookPreset
): number[] {
  if (look === 'original') {
    return [rIn, gIn, bIn];
  }
  const luma = 0.299 * rIn + 0.587 * gIn + 0.114 * bIn;
  if (look === 'xuan_paper') {
    // Warm Xuan paper ground (#F4F0E6 tint) with crisp dark ink preserved
    return [rIn * 0.98 + 10, gIn * 0.96 + 7, bIn * 0.90 + 2];
  }
  if (look === 'clear_ink') {
    // High-clarity monochrome ink with warm rice-paper neutral tone
    const c = (luma - 128) * 1.18 + 128;
    return [c * 0.99, c * 0.98, c * 0.95];
  }
  if (look === 'wujin_rubbing') {
    // 乌金拓: rich deep obsidian-gold rubbing contrast
    const c = (luma - 115) * 1.48 + 102;
    return [c * 0.96, c * 0.95, c * 0.90];
  }
  if (look === 'chanyi_rubbing') {
    // 蝉翼拓: delicate translucent gossamer grey rubbing
    const c = (luma - 128) * 0.78 + 150;
    return [c * 0.98, c * 0.97, c * 0.95];
  }
  // 朱拓 (vermilion_rubbing): authentic seal-cinnabar #B34A32 rubbing on Xuan paper
  const inkDepth = Math.max(0, Math.min(1, 1.0 - luma / 255.0));
  const paperR = 244.0;
  const paperG = 240.0;
  const paperB = 230.0;
  const vermR = 179.0; // #B3
  const vermG = 74.0;  // #4A
  const vermB = 50.0;  // #32
  const t = Math.pow(inkDepth, 0.85);
  return [
    paperR * (1 - t) + vermR * t,
    paperG * (1 - t) + vermG * t,
    paperB * (1 - t) + vermB * t
  ];
}

function sampleBilinearRgba(frame: PhotoRgbaFrame, fx: number, fy: number): number[] {
  const x0 = Math.max(0, Math.min(frame.width - 1, Math.floor(fx)));
  const y0 = Math.max(0, Math.min(frame.height - 1, Math.floor(fy)));
  const x1 = Math.max(0, Math.min(frame.width - 1, x0 + 1));
  const y1 = Math.max(0, Math.min(frame.height - 1, y0 + 1));
  const tx = Math.max(0, Math.min(1, fx - x0));
  const ty = Math.max(0, Math.min(1, fy - y0));

  const i00 = (y0 * frame.width + x0) * 4;
  const i10 = (y0 * frame.width + x1) * 4;
  const i01 = (y1 * frame.width + x0) * 4;
  const i11 = (y1 * frame.width + x1) * 4;

  const w00 = (1 - tx) * (1 - ty);
  const w10 = tx * (1 - ty);
  const w01 = (1 - tx) * ty;
  const w11 = tx * ty;

  const sampleOverXuan = (idx: number, ch: number, paperCh: number): number => {
    const a = frame.rgba[idx + 3];
    if (a >= 255) {
      return frame.rgba[idx + ch];
    }
    const alpha = a / 255.0;
    return frame.rgba[idx + ch] * alpha + paperCh * (1.0 - alpha);
  };

  const r =
    sampleOverXuan(i00, 0, 244) * w00 +
    sampleOverXuan(i10, 0, 244) * w10 +
    sampleOverXuan(i01, 0, 244) * w01 +
    sampleOverXuan(i11, 0, 244) * w11;
  const g =
    sampleOverXuan(i00, 1, 240) * w00 +
    sampleOverXuan(i10, 1, 240) * w10 +
    sampleOverXuan(i01, 1, 240) * w01 +
    sampleOverXuan(i11, 1, 240) * w11;
  const b =
    sampleOverXuan(i00, 2, 230) * w00 +
    sampleOverXuan(i10, 2, 230) * w10 +
    sampleOverXuan(i01, 2, 230) * w01 +
    sampleOverXuan(i11, 2, 230) * w11;
  return [r, g, b];
}

/**
 * Renders an RGBA frame through the full native PhotoEdit pipeline:
 * 1. 90° quarter-turns + fine straighten angle
 * 2. 4-corner & keystone projective homography warp (`solveUnitSquareToQuadHomography`)
 * 3. Normalized crop region
 * 4. 7 light/tone controls
 * 5. 6 calligraphic paper & rubbing looks
 */
export function renderEditedPhotoFrame(
  source: PhotoRgbaFrame,
  recipe: PhotoEditRecipe,
  targetOutWidth?: number,
  targetOutHeight?: number
): PhotoRgbaFrame {
  const quarter = recipe.rotationQuarterTurns % 4;
  const rotatedW = quarter === 1 || quarter === 3 ? source.height : source.width;
  const rotatedH = quarter === 1 || quarter === 3 ? source.width : source.height;
  const crop: MediaCrop = recipe.crop !== null ? sanitizeCropRect(recipe.crop) : { x: 0, y: 0, width: 1, height: 1 };

  const naturalOutW = Math.max(1, Math.round(rotatedW * crop.width));
  const naturalOutH = Math.max(1, Math.round(rotatedH * crop.height));
  const outW = targetOutWidth !== undefined ? Math.max(1, Math.floor(targetOutWidth)) : naturalOutW;
  const outH = targetOutHeight !== undefined ? Math.max(1, Math.floor(targetOutHeight)) : naturalOutH;

  const useHomography = !isPerspectiveIdentity(recipe.perspective);
  const homography: HomographyMatrix3x3 = useHomography
    ? solveUnitSquareToQuadHomography(buildEffectiveSourceQuad(recipe.perspective))
    : IDENTITY_HOMOGRAPHY;

  const angleRad = (-recipe.straightenDeg * Math.PI) / 180.0;
  const cosA = Math.cos(angleRad);
  const sinA = Math.sin(angleRad);
  const hasStraighten = Number.isFinite(recipe.straightenDeg) && Math.abs(recipe.straightenDeg) > 1e-4;
  const rotAspect = rotatedW / Math.max(1, rotatedH);

  const outRgba = new Uint8Array(outW * outH * 4);
  if (
    source.width <= 0 ||
    source.height <= 0 ||
    source.rgba.length < source.width * source.height * 4
  ) {
    for (let i = 0; i < outRgba.length; i += 4) {
      outRgba[i] = 244;
      outRgba[i + 1] = 240;
      outRgba[i + 2] = 230;
      outRgba[i + 3] = 255;
    }
    return { width: outW, height: outH, rgba: outRgba, sourceUri: source.sourceUri };
  }

  for (let y = 0; y < outH; y++) {
    const vCrop = crop.y + ((y + 0.5) / outH) * crop.height;
    for (let x = 0; x < outW; x++) {
      let u = crop.x + ((x + 0.5) / outW) * crop.width;
      let v = vCrop;

      if (hasStraighten) {
        // Aspect-corrected rotation so non-square photos rotate isotropically without shear
        const du = (u - 0.5) * rotAspect;
        const dv = v - 0.5;
        u = 0.5 + (du * cosA - dv * sinA) / rotAspect;
        v = 0.5 + du * sinA + dv * cosA;
      }

      if (useHomography) {
        const warped = applyHomography(homography, u, v);
        u = warped.x;
        v = warped.y;
      }

      // Inverse quarter-turn back to source frame coordinates
      let su = u;
      let sv = v;
      if (quarter === 1) {
        su = v;
        sv = 1.0 - u;
      } else if (quarter === 2) {
        su = 1.0 - u;
        sv = 1.0 - v;
      } else if (quarter === 3) {
        su = 1.0 - v;
        sv = u;
      }

      const fx = Math.max(0, Math.min(source.width - 1, su * (source.width - 1)));
      const fy = Math.max(0, Math.min(source.height - 1, sv * (source.height - 1)));
      const sampled = sampleBilinearRgba(source, fx, fy);
      const lit = applySevenLightControls(sampled[0], sampled[1], sampled[2], recipe.light);
      const styled = applyCalligraphicLook(lit[0], lit[1], lit[2], recipe.look);

      const dst = (y * outW + x) * 4;
      outRgba[dst] = clampByte(styled[0]);
      outRgba[dst + 1] = clampByte(styled[1]);
      outRgba[dst + 2] = clampByte(styled[2]);
      outRgba[dst + 3] = 255;
    }
  }
  return { width: outW, height: outH, rgba: outRgba, sourceUri: source.sourceUri };
}

/**
 * Produces a bounded `standard-image-v1` master payload respecting both the
 * long-scroll pixel ceiling and the Backend's `standardComponentMaxBytes`.
 * When the photo has zero pixel-level edits AND raw JPEG/PNG/WebP bytes are
 * already smaller than the optimized output, returns `retained` honestly.
 */
export function exportStandardImageV1(
  source: PhotoRgbaFrame,
  recipe: PhotoEditRecipe,
  rawSourceBytes?: Uint8Array,
  rawContentType?: string,
  maxBytes: number = STANDARD_IMAGE_V1_DEFAULT_MAX_BYTES
): StandardImageV1Result {
  const needsBake = hasPixelLevelEdits(recipe);
  const retainableType =
    rawContentType === 'image/jpeg' || rawContentType === 'image/png' || rawContentType === 'image/webp';
  if (!needsBake && rawSourceBytes !== undefined && retainableType && rawSourceBytes.byteLength > 0 && rawSourceBytes.byteLength <= Math.min(maxBytes, 350000)) {
    return {
      ok: true,
      width: source.width,
      height: source.height,
      pngBytes: rawSourceBytes,
      sha256: computeSha256Hex(rawSourceBytes),
      standardOutcome: 'retained',
      bakedPixelEdits: false,
      errorMessage: ''
    };
  }

  if (
    !Number.isFinite(source.width) ||
    !Number.isFinite(source.height) ||
    source.width <= 0 ||
    source.height <= 0 ||
    source.rgba.length < source.width * source.height * 4
  ) {
    return {
      ok: false,
      width: 0,
      height: 0,
      pngBytes: undefined,
      sha256: '',
      standardOutcome: 'optimized',
      bakedPixelEdits: needsBake,
      errorMessage: '照片本地像素未就绪，请重新从相册选择照片后再尝试像素编辑或重新上传。'
    };
  }

  // When `!needsBake`, leave quarter-turn rotation & crop exclusively to Backend `MediaEdit`
  // so photos are NEVER rotated or cropped twice! When `needsBake` is true, compute bounded
  // dimensions from the post-rotation, post-crop natural aspect ratio to avoid stretching.
  let naturalW = source.width;
  let naturalH = source.height;
  if (needsBake) {
    const quarter = recipe.rotationQuarterTurns % 4;
    const rotatedW = quarter === 1 || quarter === 3 ? source.height : source.width;
    const rotatedH = quarter === 1 || quarter === 3 ? source.width : source.height;
    const crop: MediaCrop = recipe.crop !== null ? sanitizeCropRect(recipe.crop) : { x: 0, y: 0, width: 1, height: 1 };
    naturalW = Math.max(1, Math.round(rotatedW * crop.width));
    naturalH = Math.max(1, Math.round(rotatedH * crop.height));
  }
  const renderRecipe: PhotoEditRecipe = needsBake ? recipe : DEFAULT_PHOTO_EDIT_RECIPE;

  const dims = computeBoundedStandardDimensions(naturalW, naturalH);
  let targetW = dims[0];
  let targetH = dims[1];

  // Step down cleanly if raw RGB PNG scanlines exceed `maxBytes`
  for (let attempt = 0; attempt < 5; attempt++) {
    const rendered = renderEditedPhotoFrame(source, renderRecipe, targetW, targetH);
    const pngBytes = encodePhotoFrameToCleanPng(rendered);
    if (pngBytes.byteLength <= maxBytes) {
      return {
        ok: true,
        width: rendered.width,
        height: rendered.height,
        pngBytes,
        sha256: computeSha256Hex(pngBytes),
        standardOutcome: 'optimized',
        bakedPixelEdits: needsBake,
        errorMessage: ''
      };
    }
    targetW = Math.max(64, Math.floor(targetW * 0.75));
    targetH = Math.max(64, Math.floor(targetH * 0.75));
  }

  return {
    ok: false,
    width: 0,
    height: 0,
    pngBytes: undefined,
    sha256: '',
    standardOutcome: 'optimized',
    bakedPixelEdits: needsBake,
    errorMessage: '标清处理后图片体积仍超出上限，请裁剪或更换较小的照片。'
  };
}

/** Deterministic Xuan calligraphy sample bitmap for offline previews & Hypium tests. */
export function buildSampleCalligraphyFrame(width: number = 64, height: number = 96): PhotoRgbaFrame {
  const rgba = new Uint8Array(width * height * 4);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const idx = (y * width + x) * 4;
      // Draw a dark ink stroke column down the center on Xuan paper ground #F4F0E6
      const isInkStroke = x >= Math.floor(width * 0.42) && x <= Math.floor(width * 0.58) && y >= Math.floor(height * 0.15) && y <= Math.floor(height * 0.85);
      if (isInkStroke) {
        rgba[idx] = 39;
        rgba[idx + 1] = 36;
        rgba[idx + 2] = 31;
      } else {
        rgba[idx] = 244;
        rgba[idx + 1] = 240;
        rgba[idx + 2] = 230;
      }
      rgba[idx + 3] = 255;
    }
  }
  return { width, height, rgba, sourceUri: 'memory://sample-scroll' };
}
