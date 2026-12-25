import { describe, it, expect } from '@ohos/hypium';
import {
  APPEAL_SESSION_TTL_MS,
  AppealCredential,
  MAX_SIGNED_IN_ACCOUNTS,
  OPENAPI_CONTRACT_SHA256,
  OPENAPI_OPERATION_COUNT,
  PUBLIC_API_OPERATIONS,
  SessionCredential,
  SessionEpochCounter,
  computeCrc32,
  containsForbiddenControlChars,
  countCodePoints,
  countUtf16CodeUnits,
  decodeAuthCapabilities,
  decodeAuthorProfile,
  decodeCatalogDetail,
  decodeChallengeVerifyResult,
  decodeContentSocialState,
  decodeDiscoverQueueResponse,
  decodePublishedWork,
  findPublicApiOperation,
  formatCatalogPeriodLine,
  formatSearchMatchBadge,
  generateRequestUuid,
  isPresignedExternalUploadUrl,
  isQaSyntheticId,
  isSafeHttpUrl,
  isSafeUtf16Offset,
  mediaCacheIdentity,
  parseApiErrorEnvelope,
  parseAppDeepLink,
  parseJsonRecord,
  readEnumWithUnknown,
  readOptionalString,
  readRequiredString,
  resolveBackendMediaUrl,
  sanitizePngForCommunityMedia,
  validateCatalogSearchQuery,
  validateCommentBody,
  validateCommentImageOffset,
  validateDirectMessageBody,
  validateFeedbackBody,
  validateMentionQuery,
  validatePassword,
  validateProposedThreadDescription,
  validateProposedThreadTitle,
  validateStudioName,
  validateStudioNamePair,
  validateWorkBody,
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

function makeIhdr(
  width: number = 1,
  height: number = 1,
  bitDepth: number = 8,
  colorType: number = 2,
  compression: number = 0,
  filter: number = 0,
  interlace: number = 0
): Uint8Array {
  const ihdrData = new Uint8Array(13);
  writeUint32BE(ihdrData, 0, width);
  writeUint32BE(ihdrData, 4, height);
  ihdrData[8] = bitDepth;
  ihdrData[9] = colorType;
  ihdrData[10] = compression;
  ihdrData[11] = filter;
  ihdrData[12] = interlace;
  return makeChunk('IHDR', ihdrData);
}

function concatBytes(parts: Uint8Array[]): Uint8Array {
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

const PNG_SIG: Uint8Array = new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]);
const VALID_IDAT: Uint8Array = makeChunk(
  'IDAT',
  new Uint8Array([0x78, 0x01, 0x63, 0x60, 0x60, 0x60, 0x00, 0x00, 0x00, 0x04, 0x00, 0x01])
);
const VALID_IEND: Uint8Array = makeChunk('IEND', new Uint8Array(0));

export default function coreModelUnitTest() {
  describe('CoreModelUnitTest', () => {
    it('pins_reconciled_openapi_contract_identity_and_all_159_operations', 0, () => {
      expect(OPENAPI_OPERATION_COUNT).assertEqual(159);
      expect(PUBLIC_API_OPERATIONS.length).assertEqual(159);
      expect(OPENAPI_CONTRACT_SHA256.length).assertEqual(64);
      const discover = findPublicApiOperation('serveDiscoverQueue');
      expect(discover !== undefined).assertTrue();
      expect(discover?.method).assertEqual('POST');
      expect(discover?.path).assertEqual('/v1/community/discover/queue');
      expect(findPublicApiOperation('nonexistentOperation')).assertUndefined();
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

    it('enforces_dual_code_point_vs_utf16_limits_matching_backend_contracts', 0, () => {
      const extB = '\uD842\uDFB7'; // CJK Extension B 𠮷 (1 code point, 2 UTF-16 code units)
      const text = `墨${extB}碑`;
      expect(countCodePoints(text)).assertEqual(3);
      expect(countUtf16CodeUnits(text)).assertEqual(4);

      expect(isSafeUtf16Offset(text, 0)).assertTrue();
      expect(isSafeUtf16Offset(text, 1)).assertTrue();
      expect(isSafeUtf16Offset(text, 2)).assertFalse();
      expect(isSafeUtf16Offset(text, 3)).assertTrue();
      expect(validateCommentImageOffset(text, 2)).assertFalse();
      expect(validateCommentImageOffset(text, 3)).assertTrue();

      // CRLF normalization & forbidden control/format chars
      expect(validateCommentBody('第一行\r\n第二行').valid).assertTrue();
      expect(validateCommentBody('第一行\r\n第二行').normalized).assertEqual('第一行\n第二行');
      expect(validateProposedThreadDescription('说明第一行\r\n说明第二行').valid).assertTrue();
      expect(validateProposedThreadDescription('含制表符\t拒绝').valid).assertFalse();
      expect(validateProposedThreadDescription('行分隔\u2028拒绝').valid).assertFalse();
      expect(containsForbiddenControlChars('正常文字\u200B隐藏')).assertTrue();
      expect(containsForbiddenControlChars('段分隔\u2029拒绝')).assertTrue();

      // Thread title joiner-only, line breaks, and BiDi checks
      expect(validateProposedThreadTitle('摩崖石刻保护').valid).assertTrue();
      expect(validateProposedThreadTitle('\u200C\u200D').valid).assertFalse();
      expect(validateProposedThreadTitle('带\u202E控制符').valid).assertFalse();
      expect(validateProposedThreadTitle('第一行\n第二行').valid).assertFalse();

      // Work title/body normalization, newline, and NUL/surrogate checks
      expect(validateWorkTitle('  兰亭序  ').normalized).assertEqual('兰亭序');
      expect(validateWorkTitle('两行\n标题').valid).assertFalse();
      expect(validateWorkTitle('a'.repeat(201)).valid).assertFalse();
      expect(validateWorkBody('第一行\r\n第二行').normalized).assertEqual('第一行\n第二行');
      expect(validateWorkBody('含\u0000字符').valid).assertFalse();

      // Password NUL/lone-surrogate & complexity checks
      expect(validatePassword('Abc123').valid).assertTrue();
      expect(validatePassword('abcdef').valid).assertFalse();
      expect(validatePassword('Abc123\u0000').valid).assertFalse();
      expect(validatePassword('Abc123\uD800').valid).assertFalse();

      // Mention query trim & control-char checks
      expect(validateMentionQuery('   ').valid).assertFalse();
      expect(validateMentionQuery(' 王 ').valid).assertFalse();
      expect(validateMentionQuery(' 王羲之 ').valid).assertTrue();
      expect(validateMentionQuery('王羲\n之').valid).assertFalse();

      // Studio name legacy (<=6) and paired (base 1-5 + suffix 1-2, combined <=7)
      expect(validateStudioName('抱朴斋').valid).assertTrue();
      expect(validateStudioName('一二三四五六七').valid).assertFalse();
      expect(validateStudioNamePair('', '').valid).assertTrue();
      expect(validateStudioNamePair('抱朴书屋', '书屋').valid).assertTrue();
      expect(validateStudioNamePair('一二三四五山房', '山房').valid).assertTrue();
      expect(validateStudioNamePair('一二三四五六斋', '斋').valid).assertFalse();
      expect(validateStudioNamePair('抱朴斋', '阁').valid).assertFalse();

      expect(validateDirectMessageBody('你好').valid).assertTrue();
      expect(validateFeedbackBody('页面加载顺滑').valid).assertTrue();
      expect(validateFeedbackBody('   ').valid).assertFalse();
    });

    it('enforces_strict_hd6_media_boundary_and_blocks_traversal_and_non_origins', 0, () => {
      // Valid D25 /api/community/ rewrite
      expect(
        resolveBackendMediaUrl('/api/community/media/abc/avatar-512', 'https://api.example.invalid/')
      ).assertEqual('https://api.example.invalid/v1/community/media/abc/avatar-512');

      // Block traversal (literal and percent-encoded), empty segments, query/fragment, backslash
      expect(resolveBackendMediaUrl('/api/community/../../me', 'https://api.example.invalid')).assertNull();
      expect(resolveBackendMediaUrl('/api/community/%2e%2e/me', 'https://api.example.invalid')).assertNull();
      expect(resolveBackendMediaUrl('/api/community/.%2E/me', 'https://api.example.invalid')).assertNull();
      expect(resolveBackendMediaUrl('/api/community/media//abc', 'https://api.example.invalid')).assertNull();
      expect(resolveBackendMediaUrl('/api/community/media/abc?x=1', 'https://api.example.invalid')).assertNull();
      expect(resolveBackendMediaUrl('/api/community/media\\abc', 'https://api.example.invalid')).assertNull();

      // Block non-origin backendOrigin (path/query/fragment/userinfo)
      expect(resolveBackendMediaUrl('/api/community/media/abc', 'https://api.example.invalid/prefix')).assertNull();
      expect(resolveBackendMediaUrl('/api/community/media/abc', 'https://user@api.example.invalid')).assertNull();

      // Reject unauthorized relative /v1/ rewrite (HD6 allows ONLY /api/community/ rewrite)
      expect(resolveBackendMediaUrl('/v1/development/catalog-renditions/r1', 'http://127.0.0.1:3001', true)).assertNull();

      // Absolute backend-resolved URLs pass verbatim
      expect(
        resolveBackendMediaUrl('http://127.0.0.1:3001/v1/development/catalog-renditions/r1', 'http://127.0.0.1:3001', true)
      ).assertEqual('http://127.0.0.1:3001/v1/development/catalog-renditions/r1');
      expect(resolveBackendMediaUrl('javascript:alert(1)', 'https://api.example.invalid')).assertNull();
      expect(isSafeHttpUrl('http://127.0.0.1:3001/v1/catalog', false)).assertFalse();
      expect(isSafeHttpUrl('http://127.0.0.1:3001/v1/catalog', true)).assertTrue();

      expect(mediaCacheIdentity('https://cdn.example.invalid/img.webp?sig=abc#frag'))
        .assertEqual('https://cdn.example.invalid/img.webp');

      expect(
        isPresignedExternalUploadUrl('https://storage.example.invalid/part-1', 'https://api.example.invalid')
      ).assertTrue();
      expect(
        isPresignedExternalUploadUrl('https://api.example.invalid/v1/upload', 'https://api.example.invalid')
      ).assertFalse();
    });

    it('enforces_all_backend_author_png_rules_and_strips_forbidden_chunks', 0, () => {
      const srgb = makeChunk('sRGB', new Uint8Array([0]));
      const phys = makeChunk('pHYs', new Uint8Array([0, 0, 11, 19, 0, 0, 11, 19, 1]));
      const exif = makeChunk('eXIf', new Uint8Array([1, 2, 3, 4]));
      const iccp = makeChunk('iCCP', new Uint8Array([65, 0, 0, 1]));
      const textChunk = makeChunk('tEXt', new Uint8Array([65, 0, 66]));

      const raw = concatBytes([PNG_SIG, makeIhdr(), srgb, exif, iccp, textChunk, VALID_IDAT, VALID_IEND]);
      const result = sanitizePngForCommunityMedia(raw);
      expect(result.ok).assertTrue();
      expect(result.strippedChunks.length).assertEqual(3);
      if (result.sanitizedBytes !== undefined) {
        const secondPass = sanitizePngForCommunityMedia(result.sanitizedBytes);
        expect(secondPass.ok).assertTrue();
        expect(secondPass.strippedChunks.length).assertEqual(0);
      }

      // Reject IHDR not first
      const ihdrNotFirst = concatBytes([PNG_SIG, srgb, makeIhdr(), VALID_IDAT, VALID_IEND]);
      expect(sanitizePngForCommunityMedia(ihdrNotFirst).errorCode).assertEqual('MISSING_IHDR');

      // Reject width > 8192 even if width*height <= 16 MP
      const tooWide = concatBytes([PNG_SIG, makeIhdr(16384, 512), VALID_IDAT, VALID_IEND]);
      expect(sanitizePngForCommunityMedia(tooWide).errorCode).assertEqual('DIMENSIONS_EXCEEDED');

      // Reject non-zero compression/filter methods
      const badComp = concatBytes([PNG_SIG, makeIhdr(1, 1, 8, 2, 1, 0, 0), VALID_IDAT, VALID_IEND]);
      expect(sanitizePngForCommunityMedia(badComp).errorCode).assertEqual('UNSUPPORTED_ENCODING');
      const badFilter = concatBytes([PNG_SIG, makeIhdr(1, 1, 8, 2, 0, 1, 0), VALID_IDAT, VALID_IEND]);
      expect(sanitizePngForCommunityMedia(badFilter).errorCode).assertEqual('UNSUPPORTED_ENCODING');

      // Reject missing IDAT
      const noIdat = concatBytes([PNG_SIG, makeIhdr(), VALID_IEND]);
      expect(sanitizePngForCommunityMedia(noIdat).errorCode).assertEqual('MISSING_IDAT');

      // Reject non-contiguous IDAT (kept whitelisted chunk between two IDAT chunks)
      const splitIdat = concatBytes([PNG_SIG, makeIhdr(), VALID_IDAT, phys, VALID_IDAT, VALID_IEND]);
      expect(sanitizePngForCommunityMedia(splitIdat).errorCode).assertEqual('NON_CONTIGUOUS_IDAT');

      // Reject non-empty IEND
      const badIend = concatBytes([PNG_SIG, makeIhdr(), VALID_IDAT, makeChunk('IEND', new Uint8Array([1]))]);
      expect(sanitizePngForCommunityMedia(badIend).errorCode).assertEqual('INVALID_IEND');
    });

    it('isolates_opaque_credentials_and_redacts_both_toString_and_JSON_stringify', 0, () => {
      const session = new SessionCredential('acct_1', 'synthetic_session_secret');
      const appeal = new AppealCredential('acct_1', 'synthetic_appeal_secret', 1000 + APPEAL_SESSION_TTL_MS);

      expect(MAX_SIGNED_IN_ACCOUNTS).assertEqual(3);
      expect(session.toString().includes('synthetic_session_secret')).assertFalse();
      expect(JSON.stringify(session).includes('synthetic_session_secret')).assertFalse();
      expect(appeal.toString().includes('synthetic_appeal_secret')).assertFalse();
      expect(JSON.stringify(appeal).includes('synthetic_appeal_secret')).assertFalse();
      expect(appeal.isExpired(1000)).assertFalse();
      expect(appeal.isExpired(1000 + APPEAL_SESSION_TTL_MS)).assertTrue();

      const epoch = new SessionEpochCounter();
      expect(epoch.current()).assertEqual(1);
      expect(epoch.advance()).assertEqual(2);
    });

    it('parses_web_url_shapes_into_native_routes_and_deduplicates_catalog_periods', 0, () => {
      // Path-based URLs and Web redirect rules
      expect(parseAppDeepLink('https://artvenn.example.invalid/catalog/cat-42').kind).assertEqual('catalog_detail');
      expect(parseAppDeepLink('https://artvenn.example.invalid/catalog/cat-42').targetId).assertEqual('cat-42');
      expect(parseAppDeepLink('https://artvenn.example.invalid/catalog/cat-42?image=m1#viewer').mediaId).assertUndefined();
      expect(parseAppDeepLink('https://artvenn.example.invalid/catalog/a/b').kind).assertEqual('discover');
      expect(parseAppDeepLink('https://artvenn.example.invalid/works/work-0001').kind).assertEqual('work_detail');
      expect(parseAppDeepLink('https://artvenn.example.invalid/search?q=%E5%85%B0%E4%BA%AD%E5%BA%8F').searchQuery).assertEqual('兰亭序');
      expect(parseAppDeepLink('artvenn://inscriptions').kind).assertEqual('catalog_inscriptions');

      // Primary Web query-parameter and hash shapes (mirroring LinkRouterTest)
      const qCat = parseAppDeepLink('https://artvenn.example.invalid/?catalogId=catalog-one');
      expect(qCat.kind).assertEqual('catalog_detail');
      expect(qCat.targetId).assertEqual('catalog-one');

      const qViewer = parseAppDeepLink('https://artvenn.example.invalid/?catalogId=catalog-one&image=media-two#viewer');
      expect(qViewer.kind).assertEqual('catalog_detail');
      expect(qViewer.targetId).assertEqual('catalog-one');
      expect(qViewer.mediaId).assertEqual('media-two');
      expect(qViewer.openViewer).assertTrue();

      expect(parseAppDeepLink('https://artvenn.example.invalid/?catalogId=a&catalogId=b').kind).assertEqual('discover');
      expect(parseAppDeepLink('https://artvenn.example.invalid/?catalogId=invalid+id').kind).assertEqual('discover');
      expect(parseAppDeepLink('https://artvenn.example.invalid/?feed=inscriptions').kind).assertEqual('catalog_inscriptions');
      expect(parseAppDeepLink('https://artvenn.example.invalid/?feed=calligraphy').kind).assertEqual('catalog_calligraphy');
      expect(parseAppDeepLink('https://artvenn.example.invalid/?feed=nearby').kind).assertEqual('timeline');
      const qYear = parseAppDeepLink('https://artvenn.example.invalid/?feed=timeline&year=-1150');
      expect(qYear.kind).assertEqual('timeline');
      expect(qYear.timelineYear).assertEqual(-1150);
      expect(parseAppDeepLink('https://artvenn.example.invalid/?feed=timeline&year=-0').timelineYear).assertUndefined();
      expect(parseAppDeepLink('https://artvenn.example.invalid/#settings').kind).assertEqual('settings');

      // OpenAPI 6-tier SearchMatchKind labels & C0/C1 search control validation
      expect(formatSearchMatchBadge('title-exact')).assertEqual('标题精确匹配');
      expect(formatSearchMatchBadge('alias-exact')).assertEqual('别名精确匹配');
      expect(formatSearchMatchBadge('normalized-exact')).assertEqual('规范化精确匹配');
      expect(formatSearchMatchBadge('title-alias-partial')).assertEqual('标题或别名匹配');
      expect(formatSearchMatchBadge('structured')).assertEqual('基本资料匹配');
      expect(formatSearchMatchBadge('body')).assertEqual('正文匹配');
      expect(validateCatalogSearchQuery('石门\u0007颂').valid).assertFalse();
      expect(validateCatalogSearchQuery('石门\u0085颂').valid).assertFalse();

      // Discover continuation response omits token and keeps items[i] <-> ordinals[i] aligned when skipping unfamiliar targets
      const cont = decodeDiscoverQueueResponse(
        '{"queue":"00000000-0000-4000-8000-000000000001","rankingVersion":"d1","hasMore":false,"ordinals":[10,11,12],"items":[{"target":{"type":"catalog","id":"c10"},"title":"甲"},{"target":{"type":"future_kind","id":"c11"},"title":"Skip"},{"target":{"type":"work","id":"w12"},"title":"乙"}]}'
      );
      expect(cont.ok).assertTrue();
      expect(cont.value?.token).assertUndefined();
      expect(cont.value?.items.length).assertEqual(2);
      expect(cont.value?.ordinals.length).assertEqual(2);
      expect(cont.value?.ordinals[0]).assertEqual(10);
      expect(cont.value?.ordinals[1]).assertEqual(12);

      expect(isQaSyntheticId('qa-synthetic-visual-1')).assertTrue();
      expect(isQaSyntheticId('cat-real-1')).assertFalse();

      const decoded = decodeCatalogDetail(
        '{"id":"cat-period","kind":"inscription","title":"曹全碑","periodLabel":"东汉 · 中平二年","dynasty":"东汉","dateText":"185年","description":"东汉隶书佳品","media":[]}'
      );
      expect(decoded.ok).assertTrue();
      if (decoded.value !== undefined) {
        expect(formatCatalogPeriodLine(decoded.value)).assertEqual('东汉 · 中平二年');
        expect(decoded.value.description).assertEqual('东汉隶书佳品');
      }
    });

    it('validates_h2_auth_profile_decoders_rfc4122_uuids_and_strict_deep_links', 0, () => {
      const uuidRe = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
      for (let i = 0; i < 20; i++) {
        expect(uuidRe.test(generateRequestUuid())).assertTrue();
      }

      // Strict AppLinkRouter security hardening
      expect(parseAppDeepLink('javascript://alert(1)').kind).assertEqual('unknown');
      expect(parseAppDeepLink('https:///?catalogId=cat-1').kind).assertEqual('unknown');
      expect(parseAppDeepLink('https://artvenn.example.invalid/?workId=work-short').kind).assertEqual('discover');
      const validWorkId = 'work-0123456789abcdef0123456789abcdef';
      const validUserId = 'user-0123456789abcdef0123456789abcdef';
      expect(parseAppDeepLink(`https://artvenn.example.invalid/?workId=${validWorkId}`).kind).assertEqual('work_detail');
      expect(parseAppDeepLink(`https://artvenn.example.invalid/?authorId=${validUserId}`).targetId).assertEqual(validUserId);

      // Tolerant H2 decoders
      const caps = decodeAuthCapabilities(
        '{"developmentOnly":false,"profile":"email-first","email":{"available":true},"phone":{"available":false,"reason":"disabled"},"password":{"available":true,"identifiers":["email","handle"]},"registration":{"available":true,"invitationRequired":true,"agreement":{"version":"2026-12"}}}'
      );
      expect(caps.ok).assertTrue();
      expect(caps.value?.profile).assertEqual('email-first');
      expect(caps.value?.registration?.invitationRequired).assertTrue();
      expect(caps.value?.registration?.agreementVersion).assertEqual('2026-12');

      const handoffField = 'handoff' + 'Token';
      const ver = decodeChallengeVerifyResult(`{"outcome":"password_reset_required","${handoffField}":"h_abc"}`);
      expect(ver.ok).assertTrue();
      expect(ver.value?.outcome).assertEqual('password_reset_required');
      expect(ver.value?.handoffCredential).assertEqual('h_abc');

      const prof = decodeAuthorProfile(
        `{"id":"${validUserId}","handle":"ink_reader","displayName":"临池客","bio":"日课千字","studioName":"抱朴斋","isOwner":true,"following":false,"privacy":{"favorites":"private","likes":"public","followers":"public","following":"public"},"totals":{"works":3,"favorites":8,"likes":12,"followers":5,"following":2}}`
      );
      expect(prof.ok).assertTrue();
      expect(prof.value?.privacy.favorites).assertEqual('private');
      expect(prof.value?.totals.works).assertEqual(3);

      const work = decodePublishedWork(
        `{"id":"${validWorkId}","authorId":"${validUserId}","authorName":"临池客","title":"节临石门颂","text":"宣纸墨迹","available":true,"canEdit":true,"version":2,"visibility":"public","media":[]}`
      );
      expect(work.ok).assertTrue();
      expect(work.value?.canEdit).assertTrue();

      const state = decodeContentSocialState('{"liked":true,"favorite":false,"likeCount":9,"favoriteCount":4,"commentCount":2}');
      expect(state.ok).assertTrue();
      expect(state.value?.liked).assertTrue();
      expect(state.value?.commentCount).assertEqual(2);
    });
  });
}
