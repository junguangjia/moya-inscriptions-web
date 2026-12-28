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
  resolveLookStrength,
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
  look: PhotoLookPreset,
  strength: number = 1.0
): number[] {
  const s = Math.max(0, Math.min(1, Number.isFinite(strength) ? strength : 1.0));
  if (look === 'original' || s <= 1e-4) {
    return [rIn, gIn, bIn];
  }
  const luma = 0.299 * rIn + 0.587 * gIn + 0.114 * bIn;
  let outR = rIn;
  let outG = gIn;
  let outB = bIn;
  if (look === 'xuan_paper') {
    // Warm Xuan paper ground (#F4F0E6 tint) with crisp dark ink preserved
    outR = rIn * 0.98 + 10;
    outG = gIn * 0.96 + 7;
    outB = bIn * 0.90 + 2;
  } else if (look === 'clear_ink') {
    // High-clarity monochrome ink with warm rice-paper neutral tone
    const c = (luma - 128) * 1.18 + 128;
    outR = c * 0.99;
    outG = c * 0.98;
    outB = c * 0.95;
  } else if (look === 'wujin_rubbing') {
    // 乌金拓: rich deep obsidian-gold rubbing contrast
    const c = (luma - 115) * 1.48 + 102;
    outR = c * 0.96;
    outG = c * 0.95;
    outB = c * 0.90;
  } else if (look === 'chanyi_rubbing') {
    // 蝉翼拓: delicate translucent gossamer grey rubbing
    const c = (luma - 128) * 0.78 + 150;
    outR = c * 0.98;
    outG = c * 0.97;
    outB = c * 0.95;
  } else {
    // 朱拓 (vermilion_rubbing): authentic seal-cinnabar #B34A32 rubbing on Xuan paper
    const inkDepth = Math.max(0, Math.min(1, 1.0 - luma / 255.0));
    const paperR = 244.0;
    const paperG = 240.0;
    const paperB = 230.0;
    const vermR = 179.0; // #B3
    const vermG = 74.0;  // #4A
    const vermB = 50.0;  // #32
    const t = Math.pow(inkDepth, 0.85);
    outR = paperR * (1 - t) + vermR * t;
    outG = paperG * (1 - t) + vermG * t;
    outB = paperB * (1 - t) + vermB * t;
  }
  if (s >= 0.999) {
    return [outR, outG, outB];
  }
  return [
    rIn + (outR - rIn) * s,
    gIn + (outG - gIn) * s,
    bIn + (outB - bIn) * s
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
      const styled = applyCalligraphicLook(lit[0], lit[1], lit[2], recipe.look, resolveLookStrength(recipe));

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

/**
 * Fast downsampler creating a crisp bounded working frame for interactive live previews
 * and miniature look-strip thumbnails without touching the full-resolution source RGBA.
 */
export function downsamplePhotoFrame(source: PhotoRgbaFrame, maxEdgePx: number = 420): PhotoRgbaFrame {
  if (
    !Number.isFinite(source.width) ||
    !Number.isFinite(source.height) ||
    source.width <= 0 ||
    source.height <= 0 ||
    source.rgba.length < source.width * source.height * 4
  ) {
    return source;
  }
  const safeMax = Math.max(16, Math.floor(maxEdgePx));
  const longest = Math.max(source.width, source.height);
  if (longest <= safeMax) {
    return source;
  }
  const scale = safeMax / longest;
  const outW = Math.max(1, Math.round(source.width * scale));
  const outH = Math.max(1, Math.round(source.height * scale));
  const out = new Uint8Array(outW * outH * 4);
  for (let y = 0; y < outH; y++) {
    const fy = ((y + 0.5) / outH) * source.height - 0.5;
    for (let x = 0; x < outW; x++) {
      const fx = ((x + 0.5) / outW) * source.width - 0.5;
      const sampled = sampleBilinearRgba(source, fx, fy);
      const dst = (y * outW + x) * 4;
      out[dst] = clampByte(sampled[0]);
      out[dst + 1] = clampByte(sampled[1]);
      out[dst + 2] = clampByte(sampled[2]);
      out[dst + 3] = 255;
    }
  }
  return { width: outW, height: outH, rgba: out, sourceUri: source.sourceUri };
}

/**
 * Fast color-only pass (7 light channels + calligraphic look + strength) without
 * crop/rotation/homography — ideal for real-time thumbnail strips and uncropped stages.
 */
export function renderPreviewColorOnly(
  source: PhotoRgbaFrame,
  light: LightToneAdjustments,
  look: PhotoLookPreset,
  lookStrength: number = 1.0
): PhotoRgbaFrame {
  const w = Math.max(1, Math.floor(source.width));
  const h = Math.max(1, Math.floor(source.height));
  const out = new Uint8Array(w * h * 4);
  if (source.rgba.length < w * h * 4) {
    return { width: w, height: h, rgba: out, sourceUri: source.sourceUri };
  }
  const total = w * h * 4;
  for (let i = 0; i < total; i += 4) {
    const a = source.rgba[i + 3];
    let r = source.rgba[i];
    let g = source.rgba[i + 1];
    let b = source.rgba[i + 2];
    if (a < 255) {
      const alpha = a / 255.0;
      const inv = 1.0 - alpha;
      r = r * alpha + 244 * inv;
      g = g * alpha + 240 * inv;
      b = b * alpha + 230 * inv;
    }
    const lit = applySevenLightControls(r, g, b, light);
    const styled = applyCalligraphicLook(lit[0], lit[1], lit[2], look, lookStrength);
    out[i] = clampByte(styled[0]);
    out[i + 1] = clampByte(styled[1]);
    out[i + 2] = clampByte(styled[2]);
    out[i + 3] = 255;
  }
  return { width: w, height: h, rgba: out, sourceUri: source.sourceUri };
}

/**
 * Estimates a genuine horizon/column straightening correction angle in `[-12°, +12°]`
 * by accumulating a weighted Sobel edge-orientation histogram folded modulo 90° on a
 * downsampled frame. Returns `0` for already-straight or low-contrast images.
 */
export function estimateAutoStraightenAngle(frame: PhotoRgbaFrame): number {
  if (
    !Number.isFinite(frame.width) ||
    !Number.isFinite(frame.height) ||
    frame.width < 8 ||
    frame.height < 8 ||
    frame.rgba.length < frame.width * frame.height * 4
  ) {
    return 0;
  }
  const small = downsamplePhotoFrame(frame, 96);
  const w = small.width;
  const h = small.height;
  const luma = new Float32Array(w * h);
  for (let i = 0; i < w * h; i++) {
    const idx = i * 4;
    luma[i] = 0.299 * small.rgba[idx] + 0.587 * small.rgba[idx + 1] + 0.114 * small.rgba[idx + 2];
  }

  // Histogram over [-15°, +15°] at 0.5° resolution (61 bins)
  const bins = new Float64Array(61);
  let totalWeight = 0;
  for (let y = 1; y < h - 1; y++) {
    for (let x = 1; x < w - 1; x++) {
      const gx =
        -luma[(y - 1) * w + (x - 1)] + luma[(y - 1) * w + (x + 1)] -
        2 * luma[y * w + (x - 1)] + 2 * luma[y * w + (x + 1)] -
        luma[(y + 1) * w + (x - 1)] + luma[(y + 1) * w + (x + 1)];
      const gy =
        -luma[(y - 1) * w + (x - 1)] - 2 * luma[(y - 1) * w + x] - luma[(y - 1) * w + (x + 1)] +
        luma[(y + 1) * w + (x - 1)] + 2 * luma[(y + 1) * w + x] + luma[(y + 1) * w + (x + 1)];
      const mag = Math.hypot(gx, gy);
      if (mag < 28) {
        continue;
      }
      // Edge tangent angle relative to nearest horizontal or vertical axis
      let deg = (Math.atan2(gy, gx) * 180.0) / Math.PI;
      while (deg > 45) deg -= 90;
      while (deg < -45) deg += 90;
      if (Math.abs(deg) <= 15.0) {
        const bin = Math.max(0, Math.min(60, Math.round((deg + 15.0) * 2.0)));
        bins[bin] += mag;
        totalWeight += mag;
      }
    }
  }
  if (totalWeight < 100) {
    return 0;
  }
  let bestBin = 30;
  let bestScore = -1;
  for (let b = 1; b < 60; b++) {
    const smoothed = bins[b - 1] * 0.25 + bins[b] * 0.5 + bins[b + 1] * 0.25;
    if (smoothed > bestScore) {
      bestScore = smoothed;
      bestBin = b;
    }
  }
  const detectedTilt = bestBin * 0.5 - 15.0;
  if (Math.abs(detectedTilt) < 0.6) {
    return 0;
  }
  const correction = Math.max(-12, Math.min(12, Math.round(-detectedTilt * 2) / 2));
  return correction;
}

/** Deterministic Xuan calligraphy sample bitmap for offline previews & Hypium tests. */
export function buildSampleCalligraphyFrame(width: number = 64, height: number = 96): PhotoRgbaFrame {
  const w = Math.max(8, Math.floor(width));
  const h = Math.max(8, Math.floor(height));
  const rgba = new Uint8Array(w * h * 4);
  for (let y = 0; y < h; y++) {
    const ny = y / Math.max(1, h - 1);
    for (let x = 0; x < w; x++) {
      const nx = x / Math.max(1, w - 1);
      const idx = (y * w + x) * 4;
      // Warm Xuan paper with subtle silk mounting border and fiber texture
      const inSilkBorder = nx < 0.06 || nx > 0.94 || ny < 0.05 || ny > 0.95;
      const fiber = (((x * 19 + y * 37) % 13) - 6) * 0.65;
      let r = inSilkBorder ? 210 : 244 + fiber;
      let g = inSilkBorder ? 198 : 239 + fiber;
      let b = inSilkBorder ? 176 : 228 + fiber;

      // Subtle ruled vertical guide lines on larger frames
      if (!inSilkBorder && w >= 120) {
        const colDist1 = Math.abs(nx - 0.30);
        const colDist2 = Math.abs(nx - 0.50);
        const colDist3 = Math.abs(nx - 0.70);
        if (colDist1 < 0.004 || colDist2 < 0.004 || colDist3 < 0.004) {
          r -= 16;
          g -= 16;
          b -= 18;
        }
      }

      // Expressive ink stroke columns (always keeping center pixel dark ink for rubbing tests!)
      const inCenterMainStroke =
        nx >= 0.42 && nx <= 0.58 && ny >= 0.15 && ny <= 0.85 &&
        (w < 120 ||
          Math.abs(nx - (0.50 + Math.sin(ny * 14.0) * 0.025)) < 0.048 ||
          (ny > 0.24 && ny < 0.29 && nx > 0.39 && nx < 0.61) ||
          (ny > 0.47 && ny < 0.53 && nx > 0.40 && nx < 0.60) ||
          (ny > 0.70 && ny < 0.75 && nx > 0.41 && nx < 0.62));
      const inRightCol =
        w >= 120 &&
        ny >= 0.16 && ny <= 0.78 &&
        (Math.abs(nx - (0.76 + Math.cos(ny * 11.0) * 0.02)) < 0.032 ||
          (Math.abs(((ny * 5) % 1) - 0.5) < 0.12 && nx >= 0.70 && nx <= 0.83));
      const inLeftCol =
        w >= 120 &&
        ny >= 0.22 && ny <= 0.66 &&
        (Math.abs(nx - (0.24 + Math.sin(ny * 10.0) * 0.018)) < 0.028 ||
          (Math.abs(((ny * 4) % 1) - 0.5) < 0.12 && nx >= 0.19 && nx <= 0.30));

      // Lower-left vermilion seal stamp
      const inSeal = w >= 120 && nx >= 0.14 && nx <= 0.23 && ny >= 0.76 && ny <= 0.85;
      if (inSeal) {
        const inner = nx > 0.152 && nx < 0.218 && ny > 0.772 && ny < 0.838 && (((x + y) % 5) === 0);
        r = inner ? 244 : 179;
        g = inner ? 240 : 74;
        b = inner ? 230 : 50;
      } else if (inCenterMainStroke || inRightCol || inLeftCol) {
        r = 39;
        g = 36;
        b = 31;
      }

      rgba[idx] = clampByte(r);
      rgba[idx + 1] = clampByte(g);
      rgba[idx + 2] = clampByte(b);
      rgba[idx + 3] = 255;
    }
  }
  return { width: w, height: h, rgba, sourceUri: 'memory://sample-scroll' };
}
