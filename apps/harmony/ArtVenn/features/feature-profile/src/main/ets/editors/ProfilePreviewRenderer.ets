import { image } from '@kit.ImageKit';
import {
  ProfileTonePreset,
  RgbaSourceBitmap
} from './ProfileMediaPipeline';

function clampByte(v: number): number {
  return Math.max(0, Math.min(255, Math.round(v)));
}

/** Downsamples a profile source bitmap once to a crisp bounded working resolution for real-time tone previews. */
export function downsampleProfileBitmap(source: RgbaSourceBitmap, maxEdgePx: number = 380): RgbaSourceBitmap {
  if (
    !Number.isFinite(source.width) ||
    !Number.isFinite(source.height) ||
    source.width <= 0 ||
    source.height <= 0 ||
    source.rgba.length < source.width * source.height * 4
  ) {
    return source;
  }
  const longest = Math.max(source.width, source.height);
  if (longest <= maxEdgePx) {
    return source;
  }
  const scale = maxEdgePx / longest;
  const outW = Math.max(1, Math.round(source.width * scale));
  const outH = Math.max(1, Math.round(source.height * scale));
  const out = new Uint8Array(outW * outH * 4);
  for (let y = 0; y < outH; y++) {
    const sy = Math.min(source.height - 1, Math.floor(((y + 0.5) / outH) * source.height));
    for (let x = 0; x < outW; x++) {
      const sx = Math.min(source.width - 1, Math.floor(((x + 0.5) / outW) * source.width));
      const si = (sy * source.width + sx) * 4;
      const di = (y * outW + x) * 4;
      out[di] = source.rgba[si];
      out[di + 1] = source.rgba[si + 1];
      out[di + 2] = source.rgba[si + 2];
      out[di + 3] = source.rgba[si + 3];
    }
  }
  return { width: outW, height: outH, rgba: out, sourceUri: source.sourceUri };
}

/**
 * Applies the exact `ProfileMediaPipeline` exposure, contrast, and calligraphic tone preset
 * onto `workingBitmap` and creates a GPU `PixelMap` (`RGBA_8888`) so Avatar/Cover editors
 * show true live WYSIWYG color grading while GPU gestures keep pan/pinch/rotate at 120fps.
 */
export function renderProfileColorGradedPixelMap(
  workingBitmap: RgbaSourceBitmap,
  exposure: number,
  contrast: number,
  tonePreset: ProfileTonePreset
): PixelMap | undefined {
  const w = Math.floor(workingBitmap.width);
  const h = Math.floor(workingBitmap.height);
  const byteLen = w * h * 4;
  if (w <= 0 || h <= 0 || workingBitmap.rgba.length < byteLen) {
    return undefined;
  }
  const safeExp = Number.isFinite(exposure) ? Math.max(-1.0, Math.min(1.0, exposure)) : 0;
  const safeCon = Number.isFinite(contrast) ? Math.max(-1.0, Math.min(1.0, contrast)) : 0;
  const expGain = Math.pow(2.0, safeExp * 0.8);
  const contrastFactor = 1.0 + safeCon * 0.55;

  const out = new Uint8Array(byteLen);
  for (let i = 0; i < byteLen; i += 4) {
    const a = workingBitmap.rgba[i + 3];
    let r = workingBitmap.rgba[i];
    let g = workingBitmap.rgba[i + 1];
    let b = workingBitmap.rgba[i + 2];
    if (a < 255) {
      const alpha = a / 255.0;
      const inv = 1.0 - alpha;
      r = r * alpha + 244 * inv;
      g = g * alpha + 240 * inv;
      b = b * alpha + 230 * inv;
    }

    r = (r * expGain - 128) * contrastFactor + 128;
    g = (g * expGain - 128) * contrastFactor + 128;
    b = (b * expGain - 128) * contrastFactor + 128;

    if (tonePreset === 'xuan_paper') {
      r = r * 0.96 + 10;
      g = g * 0.94 + 8;
      b = b * 0.88 + 4;
    } else if (tonePreset === 'clear_ink') {
      const luma = 0.299 * r + 0.587 * g + 0.114 * b;
      r = luma * 0.98;
      g = luma * 0.97;
      b = luma * 0.94;
    } else if (tonePreset === 'warm_scroll') {
      r = r * 1.04 + 6;
      g = g * 0.98 + 2;
      b = b * 0.86;
    }

    out[i] = clampByte(r);
    out[i + 1] = clampByte(g);
    out[i + 2] = clampByte(b);
    out[i + 3] = 255;
  }

  try {
    const opts: image.InitializationOptions = {
      size: { width: w, height: h },
      srcPixelFormat: image.PixelMapFormat.RGBA_8888,
      pixelFormat: image.PixelMapFormat.RGBA_8888,
      editable: false
    };
    return image.createPixelMapSync(out.buffer, opts);
  } catch {
    return undefined;
  }
}

export function releaseProfilePixelMapSafe(pm: PixelMap | undefined): void {
  if (pm === undefined) {
    return;
  }
  try {
    pm.release();
  } catch {
    // Ignore already-released native handles.
  }
}
