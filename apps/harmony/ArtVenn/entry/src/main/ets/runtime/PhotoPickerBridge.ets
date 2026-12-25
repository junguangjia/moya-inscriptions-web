import { photoAccessHelper } from '@kit.MediaLibraryKit';
import { fileIo } from '@kit.CoreFileKit';
import { image } from '@kit.ImageKit';
import {
  HEIC_UNSUPPORTED_COPY,
  RgbaSourceBitmap,
  isUnsupportedHeicPathOrError
} from '@artvenn/feature-profile';

export interface PickedPhotoResult {
  readonly ok: boolean;
  readonly cancelled: boolean;
  readonly bitmap: RgbaSourceBitmap | undefined;
  readonly uri: string;
  readonly errorMessage: string;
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
