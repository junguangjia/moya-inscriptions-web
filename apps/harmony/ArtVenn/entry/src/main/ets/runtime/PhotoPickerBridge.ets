import { photoAccessHelper } from '@kit.MediaLibraryKit';
import { fileIo } from '@kit.CoreFileKit';
import { image } from '@kit.ImageKit';
import { PublishingMediaMimeType } from '@artvenn/core-model';
import {
  HEIC_UNSUPPORTED_COPY,
  RgbaSourceBitmap,
  isUnsupportedHeicPathOrError
} from '@artvenn/feature-profile';
import { PhotoRgbaFrame } from '@artvenn/photo-edit';

export interface PickedPhotoResult {
  readonly ok: boolean;
  readonly cancelled: boolean;
  readonly bitmap: RgbaSourceBitmap | undefined;
  readonly uri: string;
  readonly errorMessage: string;
}

export interface PickedComposerPhotoItem {
  readonly uri: string;
  readonly frame: PhotoRgbaFrame;
  readonly rawBytes: Uint8Array | undefined;
  readonly mime: PublishingMediaMimeType;
}

export interface PickedComposerBatchResult {
  readonly cancelled: boolean;
  readonly items: ReadonlyArray<PickedComposerPhotoItem>;
  readonly errorMessage: string;
}

function resolveMime(detectedMime: string | undefined, uri: string): PublishingMediaMimeType {
  const mime = (detectedMime ?? '').toLowerCase();
  if (mime === 'image/png') return 'image/png';
  if (mime === 'image/webp') return 'image/webp';
  if (mime === 'image/heic') return 'image/heic';
  if (mime === 'image/heif') return 'image/heif';
  if (mime === 'image/jpeg' || mime === 'image/jpg') return 'image/jpeg';
  const lower = uri.toLowerCase();
  if (lower.endsWith('.png')) return 'image/png';
  if (lower.endsWith('.webp')) return 'image/webp';
  if (lower.endsWith('.heic')) return 'image/heic';
  if (lower.endsWith('.heif')) return 'image/heif';
  return 'image/jpeg';
}

async function readFullFileBytes(fd: number, totalSize: number): Promise<Uint8Array | undefined> {
  if (totalSize <= 0 || totalSize > 52428800) {
    return undefined;
  }
  const full = new Uint8Array(totalSize);
  const chunkSize = Math.min(totalSize, 1048576);
  const chunkBuf = new ArrayBuffer(chunkSize);
  let offset = 0;
  while (offset < totalSize) {
    const toRead = Math.min(chunkSize, totalSize - offset);
    const readLen = await fileIo.read(fd, chunkBuf, { offset, length: toRead });
    if (readLen <= 0) {
      break;
    }
    full.set(new Uint8Array(chunkBuf, 0, readLen), offset);
    offset += readLen;
  }
  return offset > 0 ? full.subarray(0, offset) : undefined;
}

/**
 * Multi-photo picker bridge for ArtVenn's native H4 Composer (`PhotoViewPicker`):
 * reads raw file bytes (enabling Original quality & Motion Photo container
 * detection) alongside a bounded RGBA preview frame via `@kit.ImageKit`.
 */
export async function pickMultiplePhotosForComposer(
  maxSelectNumber: number = 9,
  previewMaxEdgePx: number = 1280
): Promise<PickedComposerBatchResult> {
  let uris: string[] = [];
  try {
    const picker = new photoAccessHelper.PhotoViewPicker();
    const opts = new photoAccessHelper.PhotoSelectOptions();
    opts.MIMEType = photoAccessHelper.PhotoViewMIMETypes.IMAGE_TYPE;
    opts.maxSelectNumber = Math.max(1, Math.min(20, maxSelectNumber));
    const res = await picker.select(opts);
    if (res.photoUris.length === 0) {
      return { cancelled: true, items: [], errorMessage: '' };
    }
    uris = res.photoUris.slice();
  } catch {
    return { cancelled: false, items: [], errorMessage: '无法打开系统相册，请稍后重试。' };
  }

  const pickedItems: PickedComposerPhotoItem[] = [];
  let lastErr = '';
  for (let i = 0; i < uris.length; i++) {
    const uri = uris[i];
    let file: fileIo.File | undefined = undefined;
    let imgSource: image.ImageSource | undefined = undefined;
    let pixelMap: image.PixelMap | undefined = undefined;
    try {
      file = fileIo.openSync(uri, fileIo.OpenMode.READ_ONLY);
      const stat = fileIo.statSync(file.fd);
      const rawBytes = await readFullFileBytes(file.fd, stat.size);
      // Decode directly from the read ArrayBuffer when available (avoiding EOF fd seek bugs!);
      // when file exceeds 50 MiB, `file.fd` was never advanced so `createImageSource(file.fd)` starts at byte 0.
      if (rawBytes !== undefined) {
        const decodeBuf = rawBytes.byteOffset === 0 && rawBytes.byteLength === rawBytes.buffer.byteLength
          ? rawBytes.buffer
          : rawBytes.buffer.slice(rawBytes.byteOffset, rawBytes.byteOffset + rawBytes.byteLength);
        imgSource = image.createImageSource(decodeBuf);
      } else {
        imgSource = image.createImageSource(file.fd);
      }
      const info = await imgSource.getImageInfo();
      const srcW = Math.max(1, info.size.width);
      const srcH = Math.max(1, info.size.height);
      const scale = Math.min(1.0, previewMaxEdgePx / Math.max(srcW, srcH));
      pixelMap = await imgSource.createPixelMap({
        editable: false,
        desiredPixelFormat: image.PixelMapFormat.RGBA_8888,
        desiredSize: { width: Math.max(1, Math.round(srcW * scale)), height: Math.max(1, Math.round(srcH * scale)) }
      });
      const actualSize = pixelMap.getImageInfoSync().size;
      const w = Math.max(1, actualSize.width);
      const h = Math.max(1, actualSize.height);
      const buf = new ArrayBuffer(w * h * 4);
      pixelMap.readPixelsToBufferSync(buf);
      pickedItems.push({
        uri,
        frame: { width: w, height: h, rgba: new Uint8Array(buf), sourceUri: uri },
        rawBytes,
        mime: resolveMime(info.mimeType, uri)
      });
    } catch (err) {
      lastErr = isUnsupportedHeicPathOrError(uri, JSON.stringify(err))
        ? HEIC_UNSUPPORTED_COPY
        : '部分照片无法解码，已跳过。';
    } finally {
      if (pixelMap !== undefined) {
        try { pixelMap.release(); } catch { /* ignore */ }
      }
      if (imgSource !== undefined) {
        try { imgSource.release(); } catch { /* ignore */ }
      }
      if (file !== undefined) {
        try { fileIo.closeSync(file); } catch { /* ignore */ }
      }
    }
  }
  return { cancelled: false, items: pickedItems, errorMessage: pickedItems.length === 0 ? lastErr : '' };
}

/**
 * Native HarmonyOS system photo picker + `@kit.ImageKit` RGBA pixel decoder.
 * Decodes picked photo to a bounded RGBA bitmap for Avatar/Cover editing and
 * surfaces the exact canonical HEIC fallback message when HEIC decode fails.
 */
export async function pickSinglePhotoAsRgba(maxEdgePx: number = 1024): Promise<PickedPhotoResult> {
  let selectedUri = '';
  try {
    const picker = new photoAccessHelper.PhotoViewPicker();
    const opts = new photoAccessHelper.PhotoSelectOptions();
    opts.MIMEType = photoAccessHelper.PhotoViewMIMETypes.IMAGE_TYPE;
    opts.maxSelectNumber = 1;
    const result = await picker.select(opts);
    if (result.photoUris.length === 0) {
      return { ok: false, cancelled: true, bitmap: undefined, uri: '', errorMessage: '' };
    }
    selectedUri = result.photoUris[0];
  } catch {
    return {
      ok: false,
      cancelled: false,
      bitmap: undefined,
      uri: '',
      errorMessage: '无法打开系统相册，请稍后重试。'
    };
  }

  let openedFile: fileIo.File | undefined = undefined;
  let imgSource: image.ImageSource | undefined = undefined;
  let pixelMap: image.PixelMap | undefined = undefined;
  try {
    openedFile = fileIo.openSync(selectedUri, fileIo.OpenMode.READ_ONLY);
    imgSource = image.createImageSource(openedFile.fd);
    const info = await imgSource.getImageInfo();
    const srcW = Math.max(1, info.size.width);
    const srcH = Math.max(1, info.size.height);
    const scale = Math.min(1.0, maxEdgePx / Math.max(srcW, srcH));
    const targetW = Math.max(1, Math.round(srcW * scale));
    const targetH = Math.max(1, Math.round(srcH * scale));

    const decodeOpts: image.DecodingOptions = {
      editable: false,
      desiredPixelFormat: image.PixelMapFormat.RGBA_8888,
      desiredSize: { width: targetW, height: targetH }
    };
    pixelMap = await imgSource.createPixelMap(decodeOpts);
    const actualSize = pixelMap.getImageInfoSync().size;
    const decodedW = Math.max(1, actualSize.width);
    const decodedH = Math.max(1, actualSize.height);
    const byteLen = decodedW * decodedH * 4;
    const buf = new ArrayBuffer(byteLen);
    pixelMap.readPixelsToBufferSync(buf);
    const rgba = new Uint8Array(buf);
    return {
      ok: true,
      cancelled: false,
      bitmap: {
        width: decodedW,
        height: decodedH,
        rgba,
        sourceUri: selectedUri
      },
      uri: selectedUri,
      errorMessage: ''
    };
  } catch (err) {
    const errMsg = JSON.stringify(err);
    const copy = isUnsupportedHeicPathOrError(selectedUri, errMsg)
      ? HEIC_UNSUPPORTED_COPY
      : '无法解码所选照片，请尝试其他 JPG 或 PNG 图片。';
    return { ok: false, cancelled: false, bitmap: undefined, uri: selectedUri, errorMessage: copy };
  } finally {
    if (pixelMap !== undefined) {
      try {
        pixelMap.release();
      } catch {
        // Ignore release errors.
      }
    }
    if (imgSource !== undefined) {
      try {
        imgSource.release();
      } catch {
        // Ignore release errors.
      }
    }
    if (openedFile !== undefined) {
      try {
        fileIo.closeSync(openedFile);
      } catch {
        // Ignore close errors.
      }
    }
  }
}
