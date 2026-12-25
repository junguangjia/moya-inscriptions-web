/**
 * Strict 8-bit PNG ancillary-chunk whitelist sanitizer (HD8).
 *
 * Mirrors `services/backend-runtime/src/community/author-png.ts`:
 * - Signature `89 50 4E 47 0D 0A 1A 0A`, total `<= 4 MiB`
 * - `IHDR` strictly first chunk (`offset === 8`), `dataLength === 13`
 * - `1 <= width <= 8192`, `1 <= height <= 8192`, `width * height <= 16 MP`
 * - `bitDepth === 8`, `colorType === 2` (RGB) or `6` (RGBA),
 *   `compressionMethod === 0`, `filterMethod === 0`, `interlace === 0`
 * - At least one `IDAT` chunk and all `IDAT` chunks contiguous
 * - Only `sRGB`, `gAMA`, `pHYs`, `cHRM` ancillary chunks kept (all others stripped)
 * - `IEND` must have `dataLength === 0` and terminate the stream cleanly
 */
export const PNG_MAX_BYTES: number = 4 * 1024 * 1024;
export const PNG_MAX_PIXELS: number = 16 * 1024 * 1024;
export const PNG_MAX_DIMENSION: number = 8192;
export const PNG_ALLOWED_ANCILLARY_CHUNKS: ReadonlyArray<string> = [
  'sRGB',
  'gAMA',
  'pHYs',
  'cHRM'
];

export type PngSanitizeErrorCode =
  | 'INVALID_SIGNATURE'
  | 'TRUNCATED_CHUNK'
  | 'CRC_MISMATCH'
  | 'MISSING_IHDR'
  | 'MISSING_IDAT'
  | 'NON_CONTIGUOUS_IDAT'
  | 'MISSING_IEND'
  | 'INVALID_IEND'
  | 'UNSUPPORTED_COLOR_TYPE'
  | 'UNSUPPORTED_BIT_DEPTH'
  | 'UNSUPPORTED_ENCODING'
  | 'INTERLACED_NOT_ALLOWED'
  | 'DIMENSIONS_EXCEEDED'
  | 'SIZE_EXCEEDED'
  | 'FORBIDDEN_CRITICAL_CHUNK';

export interface PngSanitizeResult {
  readonly ok: boolean;
  readonly sanitizedBytes: Uint8Array | undefined;
  readonly width: number;
  readonly height: number;
  readonly colorType: number;
  readonly strippedChunks: string[];
  readonly errorCode: PngSanitizeErrorCode | undefined;
}

const PNG_SIGNATURE: ReadonlyArray<number> = [137, 80, 78, 71, 13, 10, 26, 10];
const ALLOWED_CRITICAL_CHUNKS: ReadonlyArray<string> = ['IHDR', 'IDAT', 'IEND'];

function buildCrcTable(): Uint32Array {
  const table = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) {
      c = (c & 1) !== 0 ? (0xEDB88320 ^ (c >>> 1)) : (c >>> 1);
    }
    table[n] = c >>> 0;
  }
  return table;
}

const CRC_TABLE: Uint32Array = buildCrcTable();

export function computeCrc32(bytes: Uint8Array, start: number, length: number): number {
  let crc = 0xFFFFFFFF;
  const end = start + length;
  for (let i = start; i < end; i++) {
    crc = CRC_TABLE[(crc ^ bytes[i]) & 0xFF] ^ (crc >>> 8);
  }
  return (crc ^ 0xFFFFFFFF) >>> 0;
}

function readUint32BE(bytes: Uint8Array, offset: number): number {
  return (
    ((bytes[offset] << 24) >>> 0) |
    (bytes[offset + 1] << 16) |
    (bytes[offset + 2] << 8) |
    bytes[offset + 3]
  ) >>> 0;
}

function readChunkType(bytes: Uint8Array, offset: number): string {
  return String.fromCharCode(
    bytes[offset],
    bytes[offset + 1],
    bytes[offset + 2],
    bytes[offset + 3]
  );
}

function isInList(value: string, list: ReadonlyArray<string>): boolean {
  for (let i = 0; i < list.length; i++) {
    if (list[i] === value) {
      return true;
    }
  }
  return false;
}

function failPng(
  errorCode: PngSanitizeErrorCode,
  width: number = 0,
  height: number = 0,
  colorType: number = 0,
  strippedChunks: string[] = []
): PngSanitizeResult {
  return {
    ok: false,
    sanitizedBytes: undefined,
    width,
    height,
    colorType,
    strippedChunks,
    errorCode
  };
}

export function sanitizePngForCommunityMedia(input: Uint8Array): PngSanitizeResult {
  if (input.length < 8) {
    return failPng('INVALID_SIGNATURE');
  }
  for (let i = 0; i < 8; i++) {
    if (input[i] !== PNG_SIGNATURE[i]) {
      return failPng('INVALID_SIGNATURE');
    }
  }

  let offset = 8;
  let width = 0;
  let height = 0;
  let colorType = 0;
  let sawIhdr = false;
  let idatCount = 0;
  let dataEnded = false;
  let sawIend = false;
  const keptRanges: number[][] = [];
  const strippedChunks: string[] = [];
  let outputLength = 8;

  while (offset < input.length) {
    if (offset + 12 > input.length) {
      return failPng('TRUNCATED_CHUNK', width, height, colorType, strippedChunks);
    }
    const dataLength = readUint32BE(input, offset);
    const chunkTotalLength = 12 + dataLength;
    if (dataLength > 0x7FFFFFFF || offset + chunkTotalLength > input.length) {
      return failPng('TRUNCATED_CHUNK', width, height, colorType, strippedChunks);
    }

    const typeOffset = offset + 4;
    const dataOffset = offset + 8;
    const crcOffset = dataOffset + dataLength;
    const expectedCrc = readUint32BE(input, crcOffset);
    const actualCrc = computeCrc32(input, typeOffset, 4 + dataLength);
    if (expectedCrc !== actualCrc) {
      return failPng('CRC_MISMATCH', width, height, colorType, strippedChunks);
    }

    const chunkType = readChunkType(input, typeOffset);
    const isCritical = (input[typeOffset] & 0x20) === 0;

    if (offset === 8 && chunkType !== 'IHDR') {
      return failPng('MISSING_IHDR', width, height, colorType, strippedChunks);
    }

    if (chunkType === 'IHDR') {
      if (offset !== 8 || dataLength !== 13 || sawIhdr) {
        return failPng('MISSING_IHDR', width, height, colorType, strippedChunks);
      }
      width = readUint32BE(input, dataOffset);
      height = readUint32BE(input, dataOffset + 4);
      const bitDepth = input[dataOffset + 8];
      colorType = input[dataOffset + 9];
      const compressionMethod = input[dataOffset + 10];
      const filterMethod = input[dataOffset + 11];
      const interlace = input[dataOffset + 12];

      if (
        width === 0 ||
        height === 0 ||
        width > PNG_MAX_DIMENSION ||
        height > PNG_MAX_DIMENSION ||
        width * height > PNG_MAX_PIXELS
      ) {
        return failPng('DIMENSIONS_EXCEEDED', width, height, colorType, strippedChunks);
      }
      if (bitDepth !== 8) {
        return failPng('UNSUPPORTED_BIT_DEPTH', width, height, colorType, strippedChunks);
      }
      if (colorType !== 2 && colorType !== 6) {
        return failPng('UNSUPPORTED_COLOR_TYPE', width, height, colorType, strippedChunks);
      }
      if (compressionMethod !== 0 || filterMethod !== 0) {
        return failPng('UNSUPPORTED_ENCODING', width, height, colorType, strippedChunks);
      }
      if (interlace !== 0) {
        return failPng('INTERLACED_NOT_ALLOWED', width, height, colorType, strippedChunks);
      }
      sawIhdr = true;
      keptRanges.push([offset, offset + chunkTotalLength]);
      outputLength += chunkTotalLength;
    } else if (chunkType === 'IDAT') {
      if (dataEnded) {
        return failPng('NON_CONTIGUOUS_IDAT', width, height, colorType, strippedChunks);
      }
      idatCount += 1;
      keptRanges.push([offset, offset + chunkTotalLength]);
      outputLength += chunkTotalLength;
    } else if (chunkType === 'IEND') {
      if (dataLength !== 0 || offset + chunkTotalLength !== input.length) {
        return failPng('INVALID_IEND', width, height, colorType, strippedChunks);
      }
      if (idatCount === 0) {
        return failPng('MISSING_IDAT', width, height, colorType, strippedChunks);
      }
      keptRanges.push([offset, offset + chunkTotalLength]);
      outputLength += chunkTotalLength;
      sawIend = true;
      offset += chunkTotalLength;
      break;
    } else if (isCritical) {
      if (!isInList(chunkType, ALLOWED_CRITICAL_CHUNKS)) {
        return failPng('FORBIDDEN_CRITICAL_CHUNK', width, height, colorType, strippedChunks);
      }
    } else if (isInList(chunkType, PNG_ALLOWED_ANCILLARY_CHUNKS)) {
      if (idatCount > 0) {
        dataEnded = true;
      }
      keptRanges.push([offset, offset + chunkTotalLength]);
      outputLength += chunkTotalLength;
    } else {
      strippedChunks.push(chunkType);
    }

    offset += chunkTotalLength;
  }

  if (!sawIhdr) {
    return failPng('MISSING_IHDR', width, height, colorType, strippedChunks);
  }
  if (idatCount === 0) {
    return failPng('MISSING_IDAT', width, height, colorType, strippedChunks);
  }
  if (!sawIend) {
    return failPng('MISSING_IEND', width, height, colorType, strippedChunks);
  }
  if (outputLength > PNG_MAX_BYTES) {
    return failPng('SIZE_EXCEEDED', width, height, colorType, strippedChunks);
  }

  const out = new Uint8Array(outputLength);
  for (let i = 0; i < 8; i++) {
    out[i] = PNG_SIGNATURE[i];
  }
  let writePos = 8;
  for (let i = 0; i < keptRanges.length; i++) {
    const start = keptRanges[i][0];
    const end = keptRanges[i][1];
    out.set(input.subarray(start, end), writePos);
    writePos += end - start;
  }

  return {
    ok: true,
    sanitizedBytes: out,
    width,
    height,
    colorType,
    strippedChunks,
    errorCode: undefined
  };
}
