import { describe, it, expect } from '@ohos/hypium';
import {
  APPEAL_SESSION_TTL_MS,
  AppealCredential,
  MAX_SIGNED_IN_ACCOUNTS,
  OPENAPI_CONTRACT_SHA256,
  OPENAPI_OPERATION_COUNT,
  SessionCredential,
  SessionEpochCounter,
  computeCrc32,
  containsForbiddenControlChars,
  countCodePoints,
  countUtf16CodeUnits,
  isPresignedExternalUploadUrl,
  isSafeHttpUrl,
  isSafeUtf16Offset,
  parseApiErrorEnvelope,
  parseJsonRecord,
  readEnumWithUnknown,
  readOptionalString,
  readRequiredString,
  resolveBackendMediaUrl,
  sanitizePngForCommunityMedia,
  validateCommentBody,
  validateCommentImageOffset,
  validateDirectMessageBody,
  validateMentionQuery,
  validatePassword,
  validateProposedThreadTitle,
  validateStudioName,
  validateWorkTitle
} from '../../Index';

function writeUint32BE(buf: Uint8Array, offset: number, value: number): void {
  buf[offset] = (value >>> 24) & 0xFF;
  buf[offset + 1] = (value >>> 16) & 0xFF;
  buf[offset + 2] = (value >>> 8) & 0xFF;
  buf[offset + 3] = value & 0xFF;
}

function makeChunk(type: string, data: Uint8Array): Uint8Array {
  const chunk = new Uint8Array(12 + data.length);
  writeUint32BE(chunk, 0, data.length);
  for (let i = 0; i < 4; i++) {
    chunk[4 + i] = type.charCodeAt(i);
  }
  chunk.set(data, 8);
  const crc = computeCrc32(chunk, 4, 4 + data.length);
  writeUint32BE(chunk, 8 + data.length, crc);
  return chunk;
}

function buildSyntheticPng(extraChunks: Uint8Array[]): Uint8Array {
  const sig = new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]);
  const ihdrData = new Uint8Array(13);
  writeUint32BE(ihdrData, 0, 1);
  writeUint32BE(ihdrData, 4, 1);
  ihdrData[8] = 8; // 8-bit
  ihdrData[9] = 2; // RGB
  ihdrData[10] = 0;
  ihdrData[11] = 0;
  ihdrData[12] = 0; // non-interlaced
  const ihdr = makeChunk('IHDR', ihdrData);
  const idat = makeChunk('IDAT', new Uint8Array([0x78, 0x01, 0x63, 0x60, 0x60, 0x60, 0x00, 0x00, 0x00, 0x04, 0x00, 0x01]));
  const iend = makeChunk('IEND', new Uint8Array(0));

  const parts: Uint8Array[] = [sig, ihdr];
  for (let i = 0; i < extraChunks.length; i++) {
    parts.push(extraChunks[i]);
  }
  parts.push(idat, iend);

  let total = 0;
  for (let i = 0; i < parts.length; i++) {
    total += parts[i].length;
  }
  const out = new Uint8Array(total);
  let pos = 0;
  for (let i = 0; i < parts.length; i++) {
    out.set(parts[i], pos);
    pos += parts[i].length;
  }
  return out;
}

export default function coreModelUnitTest() {
  describe('CoreModelUnitTest', () => {
    it('pins_reconciled_openapi_contract_identity', 0, () => {
      expect(OPENAPI_OPERATION_COUNT).assertEqual(157);
      expect(OPENAPI_CONTRACT_SHA256.length).assertEqual(64);
    });

    it('decodes_json_tolerantly_under_hd5_without_leaking_payloads', 0, () => {
      const parsed = parseJsonRecord('{"id":"cat_1","extraField":42,"optional":null,"kind":"future_kind"}');
      expect(parsed.ok).assertTrue();
      if (parsed.value !== undefined) {
        expect(readRequiredString(parsed.value, 'id').value).assertEqual('cat_1');
        expect(readOptionalString(parsed.value, 'optional')).assertUndefined();
        const kind = readEnumWithUnknown<string>(parsed.value, 'kind', ['catalog', 'work', 'unknown'], 'unknown');
        expect(kind).assertEqual('unknown');
      }

      const invalid = parseJsonRecord('{secret-broken');
      expect(invalid.ok).assertFalse();
      expect(invalid.failureCategory).assertEqual('INVALID_JSON');

      const envelope = parseApiErrorEnvelope('{"error":{"code":"AUTH_STALE_VERSION","message":"stale","requestId":"req_1"}}');
      expect(envelope.ok).assertTrue();
      expect(envelope.value?.code).assertEqual('AUTH_STALE_VERSION');
    });

    it('enforces_dual_code_point_vs_utf16_limits_and_protects_surrogate_pairs', 0, () => {
      const extB = '\uD842\uDFB7'; // CJK Extension B character 𠮷 (1 code point, 2 UTF-16 code units)
      const text = `墨${extB}碑`;
      expect(countCodePoints(text)).assertEqual(3);
      expect(countUtf16CodeUnits(text)).assertEqual(4);

      expect(isSafeUtf16Offset(text, 0)).assertTrue();
      expect(isSafeUtf16Offset(text, 1)).assertTrue();
      expect(isSafeUtf16Offset(text, 2)).assertFalse(); // splits surrogate pair!
      expect(isSafeUtf16Offset(text, 3)).assertTrue();
      expect(validateCommentImageOffset(text, 2)).assertFalse();
      expect(validateCommentImageOffset(text, 3)).assertTrue();

      expect(containsForbiddenControlChars('正常文字\u200B隐藏')).assertTrue();
      expect(containsForbiddenControlChars('正常文字\n换行', true)).assertFalse();
      expect(containsForbiddenControlChars('单行\n非法', false)).assertTrue();

      expect(validateProposedThreadTitle('摩崖石刻保护').valid).assertTrue();
      expect(validateProposedThreadTitle('带\u202E控制符').valid).assertFalse();
      expect(validateWorkTitle('a'.repeat(201)).valid).assertFalse();
      expect(validateCommentBody('a'.repeat(1001)).valid).assertFalse();
      expect(validateDirectMessageBody('你好').valid).assertTrue();
      expect(validatePassword('Abc123').valid).assertTrue();
      expect(validatePassword('abcdef').valid).assertFalse();
      expect(validateStudioName('抱朴斋').valid).assertTrue();
      expect(validateStudioName('一二三四五六七八').valid).assertFalse();
      expect(validateMentionQuery('王').valid).assertFalse();
      expect(validateMentionQuery('王羲之').valid).assertTrue();
    });

    it('maps_d25_same_origin_media_paths_and_isolates_presigned_uploads', 0, () => {
      expect(
        resolveBackendMediaUrl('/api/community/media/abc/display', 'https://api.example.invalid/')
      ).assertEqual('https://api.example.invalid/v1/community/media/abc/display');

      expect(
        resolveBackendMediaUrl('/v1/development/catalog-renditions/r1', 'http://127.0.0.1:3001', true)
      ).assertEqual('http://127.0.0.1:3001/v1/development/catalog-renditions/r1');

      expect(
        resolveBackendMediaUrl('javascript:alert(1)', 'https://api.example.invalid')
      ).assertNull();

      expect(isSafeHttpUrl('http://127.0.0.1:3001/v1/catalog', false)).assertFalse();
      expect(isSafeHttpUrl('http://127.0.0.1:3001/v1/catalog', true)).assertTrue();

      expect(
        isPresignedExternalUploadUrl('https://storage.example.invalid/part-1', 'https://api.example.invalid')
      ).assertTrue();
      expect(
        isPresignedExternalUploadUrl('https://api.example.invalid/v1/upload', 'https://api.example.invalid')
      ).assertFalse();
    });

    it('strips_forbidden_png_ancillary_chunks_while_keeping_whitelisted_chunks', 0, () => {
      const srgb = makeChunk('sRGB', new Uint8Array([0]));
      const exif = makeChunk('eXIf', new Uint8Array([1, 2, 3, 4]));
      const iccp = makeChunk('iCCP', new Uint8Array([65, 0, 0, 1]));
      const textChunk = makeChunk('tEXt', new Uint8Array([65, 0, 66]));

      const raw = buildSyntheticPng([srgb, exif, iccp, textChunk]);
      const result = sanitizePngForCommunityMedia(raw);
      expect(result.ok).assertTrue();
      expect(result.width).assertEqual(1);
      expect(result.height).assertEqual(1);
      expect(result.colorType).assertEqual(2);
      expect(result.strippedChunks.length).assertEqual(3);
      expect(result.strippedChunks[0]).assertEqual('eXIf');
      expect(result.strippedChunks[1]).assertEqual('iCCP');
      expect(result.strippedChunks[2]).assertEqual('tEXt');

      // Re-sanitizing the output must strip 0 chunks and pass CRC validation.
      if (result.sanitizedBytes !== undefined) {
        const secondPass = sanitizePngForCommunityMedia(result.sanitizedBytes);
        expect(secondPass.ok).assertTrue();
        expect(secondPass.strippedChunks.length).assertEqual(0);
      }
    });

    it('isolates_opaque_credentials_and_redacts_string_output', 0, () => {
      const session = new SessionCredential('acct_1', 'synthetic_session_secret');
      const appeal = new AppealCredential('acct_1', 'synthetic_appeal_secret', 1000 + APPEAL_SESSION_TTL_MS);

      expect(MAX_SIGNED_IN_ACCOUNTS).assertEqual(3);
      expect(session.toString().includes('synthetic_session_secret')).assertFalse();
      expect(appeal.toString().includes('synthetic_appeal_secret')).assertFalse();
      expect(appeal.isExpired(1000)).assertFalse();
      expect(appeal.isExpired(1000 + APPEAL_SESSION_TTL_MS)).assertTrue();

      const epoch = new SessionEpochCounter();
      expect(epoch.current()).assertEqual(1);
      expect(epoch.advance()).assertEqual(2);
    });
  });
}
