import {
  MediaClientPairing,
  PublishingMediaMimeType,
  computeSha256Hex
} from '@artvenn/core-model';

export interface MotionPhotoContainerDetection {
  readonly isMotionPhoto: boolean;
  readonly stillBytes: Uint8Array;
  readonly motionBytes: Uint8Array | undefined;
  readonly stillTimeMs: number | undefined;
  readonly pairing: MediaClientPairing | undefined;
}

export interface AppleLivePhotoPairingResult {
  readonly ok: boolean;
  readonly pairing: MediaClientPairing | undefined;
  readonly errorCode: string | undefined;
  readonly errorMessage: string;
}

function findAsciiSequence(haystack: Uint8Array, needle: string, startOffset: number = 0): number {
  const nLen = needle.length;
  if (nLen === 0 || haystack.length < nLen) {
    return -1;
  }
  const firstCode = needle.charCodeAt(0);
  const limit = haystack.length - nLen;
  for (let i = Math.max(0, startOffset); i <= limit; i++) {
    if (haystack[i] !== firstCode) {
      continue;
    }
    let match = true;
    for (let j = 1; j < nLen; j++) {
      if (haystack[i + j] !== needle.charCodeAt(j)) {
        match = false;
        break;
      }
    }
    if (match) {
      return i;
    }
  }
  return -1;
}

function parseOptionalIntAttr(bytes: Uint8Array, attrPrefix: string): number | undefined {
  const idx = findAsciiSequence(bytes, attrPrefix, 0);
  if (idx < 0) {
    return undefined;
  }
  let pos = idx + attrPrefix.length;
  let digits = '';
  while (pos < bytes.length && digits.length < 12) {
    const ch = bytes[pos];
    if (ch >= 48 && ch <= 57) {
      digits += String.fromCharCode(ch);
      pos += 1;
    } else {
      break;
    }
  }
  if (digits.length === 0) {
    return undefined;
  }
  const parsed = Number(digits);
  return Number.isFinite(parsed) && parsed >= 0 ? parsed : undefined;
}

/**
 * Inspects JPEG container bytes for Google / HarmonyOS Motion Photo metadata
 * (`MotionPhoto="1"` / `MicroVideo="1"`) and an embedded ISO-BMFF MP4 box
 * (`ftyp`) appended after the JPEG EOI (`FF D9`).
 */
export function detectMotionPhotoContainer(containerBytes: Uint8Array): MotionPhotoContainerDetection {
  if (containerBytes.length < 32 || containerBytes[0] !== 0xff || containerBytes[1] !== 0xd8) {
    return {
      isMotionPhoto: false,
      stillBytes: containerBytes,
      motionBytes: undefined,
      stillTimeMs: undefined,
      pairing: undefined
    };
  }
  const hasMotionTag =
    findAsciiSequence(containerBytes, 'MotionPhoto="1"') >= 0 ||
    findAsciiSequence(containerBytes, 'MicroVideo="1"') >= 0 ||
    findAsciiSequence(containerBytes, 'Camera:MotionPhoto') >= 0;
  if (!hasMotionTag) {
    return {
      isMotionPhoto: false,
      stillBytes: containerBytes,
      motionBytes: undefined,
      stillTimeMs: undefined,
      pairing: undefined
    };
  }

  // Locate JPEG EOI (`FF D9`) or explicit XMP MicroVideoOffset so `'ftyp'` inside EXIF/XMP text is never misidentified.
  let scanFrom = 16;
  const microVideoOffset = parseOptionalIntAttr(containerBytes, 'MicroVideoOffset="');
  if (microVideoOffset !== undefined && microVideoOffset >= 16 && microVideoOffset < containerBytes.length - 16) {
    const candidateStart = containerBytes.length - microVideoOffset;
    if (
      candidateStart >= 4 &&
      candidateStart + 8 <= containerBytes.length &&
      containerBytes[candidateStart + 4] === 0x66 && // 'f'
      containerBytes[candidateStart + 5] === 0x74 && // 't'
      containerBytes[candidateStart + 6] === 0x79 && // 'y'
      containerBytes[candidateStart + 7] === 0x70    // 'p'
    ) {
      scanFrom = candidateStart;
    }
  }
  if (scanFrom === 16) {
    let lastEoiAfterStart = -1;
    for (let i = 2; i + 1 < containerBytes.length; i++) {
      if (containerBytes[i] === 0xff && containerBytes[i + 1] === 0xd9) {
        // Keep advancing to the LAST EOI that still precedes an `ftyp` box so EXIF thumbnail EOIs before XMP are skipped!
        const nextFtyp = findAsciiSequence(containerBytes, 'ftyp', i + 2);
        if (nextFtyp < 0) {
          break;
        }
        if (nextFtyp >= i + 6) {
          lastEoiAfterStart = i + 2;
        }
      }
    }
    if (lastEoiAfterStart > 0) {
      scanFrom = lastEoiAfterStart;
    }
  }

  // Locate ISO-BMFF `ftyp` box (4-byte size prefix precedes ASCII `ftyp`)
  const ftypIdx = findAsciiSequence(containerBytes, 'ftyp', scanFrom);
  if (ftypIdx < 4) {
    return {
      isMotionPhoto: false,
      stillBytes: containerBytes,
      motionBytes: undefined,
      stillTimeMs: undefined,
      pairing: undefined
    };
  }
  const mp4Start = ftypIdx - 4;
  const stillBytes = containerBytes.slice(0, mp4Start);
  const motionBytes = containerBytes.slice(mp4Start);
  if (motionBytes.length < 16 || stillBytes.length < 4) {
    return {
      isMotionPhoto: false,
      stillBytes: containerBytes,
      motionBytes: undefined,
      stillTimeMs: undefined,
      pairing: undefined
    };
  }
  const presentationUs = parseOptionalIntAttr(containerBytes, 'MotionPhotoPresentationTimestampUs="')
    ?? parseOptionalIntAttr(containerBytes, 'MicroVideoPresentationTimestampUs="');
  const stillTimeMs = presentationUs !== undefined ? Math.min(60000, Math.floor(presentationUs / 1000)) : 0;

  return {
    isMotionPhoto: true,
    stillBytes,
    motionBytes,
    stillTimeMs,
    pairing: {
      method: 'motion-photo-container',
      stillTimeMs
    }
  };
}

function encodeUtf8Bytes(input: string): Uint8Array {
  const bytes: number[] = [];
  for (let i = 0; i < input.length; i++) {
    let cp = input.charCodeAt(i);
    if (cp >= 0xd800 && cp <= 0xdbff && i + 1 < input.length) {
      const low = input.charCodeAt(i + 1);
      if (low >= 0xdc00 && low <= 0xdfff) {
        cp = ((cp - 0xd800) << 10) + (low - 0xdc00) + 0x10000;
        i += 1;
      }
    }
    if (cp < 0x80) {
      bytes.push(cp);
    } else if (cp < 0x800) {
      bytes.push(0xc0 | (cp >> 6), 0x80 | (cp & 0x3f));
    } else if (cp < 0x10000) {
      bytes.push(0xe0 | (cp >> 12), 0x80 | ((cp >> 6) & 0x3f), 0x80 | (cp & 0x3f));
    } else {
      bytes.push(
        0xf0 | (cp >> 18),
        0x80 | ((cp >> 12) & 0x3f),
        0x80 | ((cp >> 6) & 0x3f),
        0x80 | (cp & 0x3f)
      );
    }
  }
  return new Uint8Array(bytes);
}

/**
 * Validates paired Apple Live Photo (`still` + `motion`) sharing a non-empty
 * content identifier, computing the canonical lowercase SHA-256 hex digest
 * required by `mediaClientPairingSchema` (`apple-content-identifier`).
 */
export function buildAppleLivePhotoPairing(
  stillContentId: string,
  motionContentId: string,
  motionContentType: PublishingMediaMimeType,
  stillTimeMs: number = 0
): AppleLivePhotoPairingResult {
  const a = stillContentId.trim();
  const b = motionContentId.trim();
  if (a.length === 0 || b.length === 0 || a !== b) {
    return {
      ok: false,
      pairing: undefined,
      errorCode: 'pairing_mismatch',
      errorMessage: '实况照片的静图与动态视频标识不匹配，请重新选择成对的实况照片。'
    };
  }
  if (motionContentType !== 'video/quicktime' && motionContentType !== 'video/mp4') {
    return {
      ok: false,
      pairing: undefined,
      errorCode: 'unsupported_type',
      errorMessage: '实况视频格式不受支持，仅支持 MOV 或 MP4。'
    };
  }
  const digest = computeSha256Hex(encodeUtf8Bytes(a));
  return {
    ok: true,
    pairing: {
      method: 'apple-content-identifier',
      identifierSha256: digest,
      stillTimeMs: Math.max(0, Math.min(60000, Math.round(stillTimeMs)))
    },
    errorCode: undefined,
    errorMessage: ''
  };
}
