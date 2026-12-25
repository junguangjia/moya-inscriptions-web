/**
 * Dual Backend domain text limit rules aligned byte-for-byte with
 * `packages/contracts/src/{schemas,auth-schemas,work-publishing-text}.ts`:
 * - Unicode code-point limits (surrogate-pair aware) for works, DMs, passwords,
 *   studio names, articles, mentions, and feedback.
 * - UTF-16 code-unit limits (never splitting surrogate pairs) for comments,
 *   inline comment image offsets, thread proposals, and catalog search.
 */
export interface TextDomainLimits {
  readonly workTitleMaxCodePoints: number;
  readonly workBodyMaxCodePoints: number;
  readonly commentMaxUtf16Units: number;
  readonly commentMaxImages: number;
  readonly threadTitleMinUtf16Units: number;
  readonly threadTitleMaxUtf16Units: number;
  readonly threadDescriptionMaxUtf16Units: number;
  readonly threadRawFactor: number;
  readonly dmMinCodePoints: number;
  readonly dmMaxCodePoints: number;
  readonly passwordMinCodePoints: number;
  readonly passwordMaxCodePoints: number;
  readonly studioNameLegacyMaxCodePoints: number;
  readonly studioNameBaseMaxCodePoints: number;
  readonly studioNameSuffixMaxCodePoints: number;
  readonly studioNameMaxCodePoints: number;
  readonly articleTitleMaxCodePoints: number;
  readonly articleBodyMaxCodePoints: number;
  readonly articleMaxBlocks: number;
  readonly articleMaxListDepth: number;
  readonly articleMaxImages: number;
  readonly articleMaxCatalogRefs: number;
  readonly articleMaxJsonBytes: number;
  readonly mentionQueryMinCodePoints: number;
  readonly mentionQueryMaxCodePoints: number;
  readonly mentionMaxCount: number;
  readonly catalogSearchMinUtf16Units: number;
  readonly catalogSearchMaxUtf16Units: number;
  readonly feedbackMaxCodePoints: number;
  readonly feedbackMaxImages: number;
}

export const TEXT_LIMITS: TextDomainLimits = {
  workTitleMaxCodePoints: 200,
  workBodyMaxCodePoints: 10000,
  commentMaxUtf16Units: 1000,
  commentMaxImages: 6,
  threadTitleMinUtf16Units: 1,
  threadTitleMaxUtf16Units: 120,
  threadDescriptionMaxUtf16Units: 2000,
  threadRawFactor: 4,
  dmMinCodePoints: 1,
  dmMaxCodePoints: 2000,
  passwordMinCodePoints: 6,
  passwordMaxCodePoints: 20,
  studioNameLegacyMaxCodePoints: 6,
  studioNameBaseMaxCodePoints: 5,
  studioNameSuffixMaxCodePoints: 2,
  studioNameMaxCodePoints: 7,
  articleTitleMaxCodePoints: 120,
  articleBodyMaxCodePoints: 40000,
  articleMaxBlocks: 400,
  articleMaxListDepth: 3,
  articleMaxImages: 60,
  articleMaxCatalogRefs: 30,
  articleMaxJsonBytes: 1048576,
  mentionQueryMinCodePoints: 2,
  mentionQueryMaxCodePoints: 40,
  mentionMaxCount: 20,
  catalogSearchMinUtf16Units: 1,
  catalogSearchMaxUtf16Units: 200,
  feedbackMaxCodePoints: 5000,
  feedbackMaxImages: 3
};

export interface TextValidationResult {
  readonly valid: boolean;
  readonly count: number;
  readonly normalized: string;
  readonly reason: string | undefined;
}

function okResult(count: number, normalized: string): TextValidationResult {
  return { valid: true, count, normalized, reason: undefined };
}

function failResult(count: number, normalized: string, reason: string): TextValidationResult {
  return { valid: false, count, normalized, reason };
}

function isHighSurrogate(codeUnit: number): boolean {
  return codeUnit >= 0xD800 && codeUnit <= 0xDBFF;
}

function isLowSurrogate(codeUnit: number): boolean {
  return codeUnit >= 0xDC00 && codeUnit <= 0xDFFF;
}

/** CRLF and lone CR normalize to LF (matches `normalizePublishingLineBreaks`). */
export function normalizeLineBreaks(raw: string): string {
  return raw.replace(/\r\n?/g, '\n');
}

/** True when `raw` contains NUL or any unpaired UTF-16 surrogate. */
export function hasNulOrLoneSurrogate(raw: string): boolean {
  for (let i = 0; i < raw.length; i++) {
    const code = raw.charCodeAt(i);
    if (code === 0x0000) {
      return true;
    }
    if (isHighSurrogate(code)) {
      if (i + 1 >= raw.length || !isLowSurrogate(raw.charCodeAt(i + 1))) {
        return true;
      }
      i += 1;
      continue;
    }
    if (isLowSurrogate(code)) {
      return true;
    }
  }
  return false;
}

/** Counts Unicode scalar/code points (CJK Ext-B & emoji count as 1). */
export function countCodePoints(value: string): number {
  let count = 0;
  for (let i = 0; i < value.length; i++) {
    const unit = value.charCodeAt(i);
    if (isHighSurrogate(unit) && i + 1 < value.length && isLowSurrogate(value.charCodeAt(i + 1))) {
      i += 1;
    }
    count += 1;
  }
  return count;
}

/** Counts UTF-16 code units (JavaScript/ArkTS string.length). */
export function countUtf16CodeUnits(value: string): number {
  return value.length;
}

/** Returns false if offset is out of range or bisects a UTF-16 surrogate pair. */
export function isSafeUtf16Offset(value: string, offset: number): boolean {
  if (!Number.isInteger(offset) || offset < 0 || offset > value.length) {
    return false;
  }
  if (offset > 0 && offset < value.length) {
    const prev = value.charCodeAt(offset - 1);
    const curr = value.charCodeAt(offset);
    if (isHighSurrogate(prev) && isLowSurrogate(curr)) {
      return false;
    }
  }
  return true;
}

/**
 * Checks C0/C1 control characters and invisible format characters on normalized
 * text (after CRLF/CR -> LF):
 * - Always rejects NUL, lone surrogates, 0x0001..0x0008, 0x000B..0x001F, 0x007F..0x009F.
 * - Rejects `\t` (0x0009) unless `allowTab` is true (Thread rules forbid `\t`).
 * - Rejects `\n` (0x000A) unless `allowNewline` is true.
 * - Rejects ZWSP (U+200B), BiDi marks/overrides/isolates (U+200E/F, U+202A..E, U+2066..9),
 *   and line/paragraph separators (U+2028, U+2029).
 */
export function containsForbiddenControlChars(
  value: string,
  allowNewline: boolean = true,
  allowTab: boolean = false
): boolean {
  if (hasNulOrLoneSurrogate(value)) {
    return true;
  }
  for (let i = 0; i < value.length; i++) {
    const code = value.charCodeAt(i);
    if (code < 0x0020) {
      if (allowNewline && code === 0x000A) {
        continue;
      }
      if (allowTab && code === 0x0009) {
        continue;
      }
      return true;
    }
    if (code === 0x007F || (code >= 0x0080 && code <= 0x009F)) {
      return true;
    }
    if (
      code === 0x200B ||
      code === 0x200E ||
      code === 0x200F ||
      code === 0x2028 ||
      code === 0x2029 ||
      (code >= 0x202A && code <= 0x202E) ||
      (code >= 0x2066 && code <= 0x2069)
    ) {
      return true;
    }
  }
  return false;
}

function stripJoiners(value: string): string {
  return value.replace(/[\u200C\u200D]/g, '');
}

export function validateWorkTitle(raw: string): TextValidationResult {
  const value = normalizeLineBreaks(raw).trim();
  const count = countCodePoints(value);
  if (hasNulOrLoneSurrogate(raw)) {
    return failResult(count, value, 'INVALID_CHARACTERS');
  }
  if (count > TEXT_LIMITS.workTitleMaxCodePoints) {
    return failResult(count, value, 'WORK_TITLE_TOO_LONG');
  }
  if (value.includes('\n')) {
    return failResult(count, value, 'LINE_BREAK_NOT_ALLOWED');
  }
  return okResult(count, value);
}

export function validateWorkBody(raw: string): TextValidationResult {
  const value = normalizeLineBreaks(raw).trim();
  const count = countCodePoints(value);
  if (hasNulOrLoneSurrogate(raw)) {
    return failResult(count, value, 'INVALID_CHARACTERS');
  }
  if (count > TEXT_LIMITS.workBodyMaxCodePoints) {
    return failResult(count, value, 'WORK_BODY_TOO_LONG');
  }
  return okResult(count, value);
}

export function validateCommentBody(raw: string): TextValidationResult {
  const value = normalizeLineBreaks(raw);
  const count = countUtf16CodeUnits(value);
  if (hasNulOrLoneSurrogate(raw) || containsForbiddenControlChars(value, true, true)) {
    return failResult(count, value, 'FORBIDDEN_CONTROL_CHAR');
  }
  return count <= TEXT_LIMITS.commentMaxUtf16Units
    ? okResult(count, value)
    : failResult(count, value, 'COMMENT_TOO_LONG');
}

export function validateCommentImageOffset(body: string, offset: number): boolean {
  if (offset < 0 || offset > TEXT_LIMITS.commentMaxUtf16Units) {
    return false;
  }
  return isSafeUtf16Offset(body, offset);
}

export function validateProposedThreadTitle(raw: string): TextValidationResult {
  const value = normalizeLineBreaks(raw).trim();
  const count = countUtf16CodeUnits(value);
  if (hasNulOrLoneSurrogate(raw) || containsForbiddenControlChars(value, true, false)) {
    return failResult(count, value, 'FORBIDDEN_CONTROL_CHAR');
  }
  if (
    count > TEXT_LIMITS.threadTitleMaxUtf16Units ||
    raw.length > TEXT_LIMITS.threadTitleMaxUtf16Units * TEXT_LIMITS.threadRawFactor
  ) {
    return failResult(count, value, 'THREAD_TITLE_TOO_LONG');
  }
  if (value.includes('\n')) {
    return failResult(count, value, 'LINE_BREAK_NOT_ALLOWED');
  }
  if (stripJoiners(value).length < TEXT_LIMITS.threadTitleMinUtf16Units) {
    return failResult(count, value, 'THREAD_TITLE_EMPTY');
  }
  return okResult(count, value);
}

export function validateProposedThreadDescription(raw: string): TextValidationResult {
  const value = normalizeLineBreaks(raw).trim();
  const count = countUtf16CodeUnits(value);
  if (hasNulOrLoneSurrogate(raw) || containsForbiddenControlChars(value, true, false)) {
    return failResult(count, value, 'FORBIDDEN_CONTROL_CHAR');
  }
  if (
    count > TEXT_LIMITS.threadDescriptionMaxUtf16Units ||
    raw.length > TEXT_LIMITS.threadDescriptionMaxUtf16Units * TEXT_LIMITS.threadRawFactor
  ) {
    return failResult(count, value, 'THREAD_DESCRIPTION_TOO_LONG');
  }
  return okResult(count, value);
}

export function validateDirectMessageBody(raw: string): TextValidationResult {
  const value = normalizeLineBreaks(raw).trim();
  const count = countCodePoints(value);
  if (hasNulOrLoneSurrogate(raw)) {
    return failResult(count, value, 'INVALID_CHARACTERS');
  }
  if (count < TEXT_LIMITS.dmMinCodePoints) {
    return failResult(count, value, 'DM_EMPTY');
  }
  if (count > TEXT_LIMITS.dmMaxCodePoints) {
    return failResult(count, value, 'DM_TOO_LONG');
  }
  return okResult(count, value);
}

/** 6–20 code points, ASCII uppercase + digit, no trim/normalize, no NUL or lone surrogate. */
export function validatePassword(password: string): TextValidationResult {
  const count = countCodePoints(password);
  if (hasNulOrLoneSurrogate(password)) {
    return failResult(count, password, 'INVALID_CHARACTERS');
  }
  if (count < TEXT_LIMITS.passwordMinCodePoints || count > TEXT_LIMITS.passwordMaxCodePoints) {
    return failResult(count, password, 'PASSWORD_LENGTH_OUT_OF_RANGE');
  }
  let hasUpper = false;
  let hasDigit = false;
  for (let i = 0; i < password.length; i++) {
    const code = password.charCodeAt(i);
    if (code >= 65 && code <= 90) {
      hasUpper = true;
    } else if (code >= 48 && code <= 57) {
      hasDigit = true;
    }
  }
  if (!hasUpper || !hasDigit) {
    return failResult(count, password, 'PASSWORD_COMPLEXITY_REQUIRED');
  }
  return okResult(count, password);
}

/** Legacy unpaired studio name: trimmed <= 6 code points, no NUL or lone surrogate. */
export function validateStudioName(studioName: string): TextValidationResult {
  const trimmed = studioName.trim();
  const count = countCodePoints(trimmed);
  if (hasNulOrLoneSurrogate(studioName)) {
    return failResult(count, trimmed, 'INVALID_CHARACTERS');
  }
  return count <= TEXT_LIMITS.studioNameLegacyMaxCodePoints
    ? okResult(count, trimmed)
    : failResult(count, trimmed, 'STUDIO_NAME_TOO_LONG');
}

/**
 * Paired studio name + suffix (`auth-schemas.ts` `studioNameInputSchema`):
 * - Both empty is valid (clearing studio name).
 * - Otherwise suffix is 1–2 code points, studioName ends with suffix, combined <= 7,
 *   and base (studioName without suffix) is trimmed and 1–5 code points.
 */
export function validateStudioNamePair(studioName: string, studioNameSuffix: string): TextValidationResult {
  const name = studioName.trim();
  const suffix = studioNameSuffix.trim();
  const count = countCodePoints(name);
  if (hasNulOrLoneSurrogate(studioName) || hasNulOrLoneSurrogate(studioNameSuffix)) {
    return failResult(count, name, 'INVALID_CHARACTERS');
  }
  if (name === '' && suffix === '') {
    return okResult(0, '');
  }
  const suffixCount = countCodePoints(suffix);
  if (suffixCount < 1 || suffixCount > TEXT_LIMITS.studioNameSuffixMaxCodePoints) {
    return failResult(count, name, 'STUDIO_SUFFIX_INVALID');
  }
  if (count > TEXT_LIMITS.studioNameMaxCodePoints || !name.endsWith(suffix)) {
    return failResult(count, name, 'STUDIO_NAME_PAIR_INVALID');
  }
  const base = name.slice(0, name.length - suffix.length);
  const baseCount = countCodePoints(base);
  if (base !== base.trim() || baseCount < 1 || baseCount > TEXT_LIMITS.studioNameBaseMaxCodePoints) {
    return failResult(count, name, 'STUDIO_NAME_BASE_INVALID');
  }
  return okResult(count, name);
}

export function validateArticleTitle(raw: string): TextValidationResult {
  const value = normalizeLineBreaks(raw).trim();
  const count = countCodePoints(value);
  if (hasNulOrLoneSurrogate(raw)) {
    return failResult(count, value, 'INVALID_CHARACTERS');
  }
  return count <= TEXT_LIMITS.articleTitleMaxCodePoints
    ? okResult(count, value)
    : failResult(count, value, 'ARTICLE_TITLE_TOO_LONG');
}

export function validateArticleBody(raw: string): TextValidationResult {
  const value = normalizeLineBreaks(raw);
  const count = countCodePoints(value);
  if (hasNulOrLoneSurrogate(raw)) {
    return failResult(count, value, 'INVALID_CHARACTERS');
  }
  return count <= TEXT_LIMITS.articleBodyMaxCodePoints
    ? okResult(count, value)
    : failResult(count, value, 'ARTICLE_BODY_TOO_LONG');
}

export function validateCatalogSearchQuery(raw: string): TextValidationResult {
  const trimmed = raw.trim();
  const count = countUtf16CodeUnits(trimmed);
  if (hasNulOrLoneSurrogate(raw)) {
    return failResult(count, trimmed, 'INVALID_CHARACTERS');
  }
  // Mirror packages/contracts/src/schemas.ts: reject C0 (except \t, \n, \r) and C1 control chars.
  for (let i = 0; i < raw.length; i++) {
    const code = raw.charCodeAt(i);
    if ((code <= 0x1F && code !== 0x09 && code !== 0x0A && code !== 0x0D) || (code >= 0x7F && code <= 0x9F)) {
      return failResult(count, trimmed, 'FORBIDDEN_CONTROL_CHAR');
    }
  }
  if (count < TEXT_LIMITS.catalogSearchMinUtf16Units) {
    return failResult(count, trimmed, 'SEARCH_QUERY_EMPTY');
  }
  if (count > TEXT_LIMITS.catalogSearchMaxUtf16Units) {
    return failResult(count, trimmed, 'SEARCH_QUERY_TOO_LONG');
  }
  return okResult(count, trimmed);
}

/** 2–40 Unicode code points after trimming, with no control characters. */
export function validateMentionQuery(raw: string): TextValidationResult {
  const trimmed = raw.trim();
  const count = countCodePoints(trimmed);
  if (hasNulOrLoneSurrogate(raw) || containsForbiddenControlChars(trimmed, false, false)) {
    return failResult(count, trimmed, 'FORBIDDEN_CONTROL_CHAR');
  }
  if (count < TEXT_LIMITS.mentionQueryMinCodePoints) {
    return failResult(count, trimmed, 'MENTION_QUERY_TOO_SHORT');
  }
  if (count > TEXT_LIMITS.mentionQueryMaxCodePoints) {
    return failResult(count, trimmed, 'MENTION_QUERY_TOO_LONG');
  }
  return okResult(count, trimmed);
}

export function validateFeedbackBody(raw: string): TextValidationResult {
  const value = normalizeLineBreaks(raw).trim();
  const count = countCodePoints(value);
  if (hasNulOrLoneSurrogate(raw)) {
    return failResult(count, value, 'INVALID_CHARACTERS');
  }
  if (count === 0) {
    return failResult(count, value, 'FEEDBACK_EMPTY');
  }
  return count <= TEXT_LIMITS.feedbackMaxCodePoints
    ? okResult(count, value)
    : failResult(count, value, 'FEEDBACK_TOO_LONG');
}
