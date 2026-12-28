import { image } from '@kit.ImageKit';
import { PhotoRgbaFrame } from '../pipeline/PhotoEditPipeline';

/**
 * Converts a pure ArkTS `PhotoRgbaFrame` (RGBA_8888) into a GPU-displayable HarmonyOS
 * `PixelMap` using explicit `srcPixelFormat: RGBA_8888` (avoiding the BGRA_8888 default
 * channel swap!). Fails safely to `undefined` in headless Hypium unit-test hosts.
 */
export function rgbaFrameToPixelMap(frame: PhotoRgbaFrame): PixelMap | undefined {
  if (
    !Number.isFinite(frame.width) ||
    !Number.isFinite(frame.height) ||
    frame.width <= 0 ||
    frame.height <= 0
  ) {
    return undefined;
  }
  const w = Math.floor(frame.width);
  const h = Math.floor(frame.height);
  const byteLen = w * h * 4;
  if (frame.rgba.length < byteLen) {
    return undefined;
  }
  try {
    const tight = new Uint8Array(byteLen);
    tight.set(frame.rgba.subarray(0, byteLen));
    const opts: image.InitializationOptions = {
      size: { width: w, height: h },
      srcPixelFormat: image.PixelMapFormat.RGBA_8888,
      pixelFormat: image.PixelMapFormat.RGBA_8888,
      editable: false
    };
    return image.createPixelMapSync(tight.buffer, opts);
  } catch {
    return undefined;
  }
}

/** Safely releases a previously allocated `PixelMap` without throwing on double-release. */
export function releasePixelMapSafe(pm: PixelMap | undefined): void {
  if (pm === undefined) {
    return;
  }
  try {
    pm.release();
  } catch {
    // Ignore already-released native handles.
  }
}
