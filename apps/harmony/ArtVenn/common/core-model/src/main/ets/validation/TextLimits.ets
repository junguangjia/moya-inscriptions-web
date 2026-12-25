/**
 * Dual Backend domain text limit rules:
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
  readonly dmMinCodePoints: number;
  readonly dmMaxCodePoints: number;
  readonly passwordMinCodePoints: number;
  readonly passwordMaxCodePoints: number;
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
  dmMinCodePoints: 1,
  dmMaxCodePoints: 2000,
  passwordMinCodePoints: 6,
  passwordMaxCodePoints: 20,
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
  readonly reason: string | undefined;
}

function okResult(count: number): TextValidationResult {
  return { valid: true, count, reason: undefined };
}

function failResult(count: number, reason: string): TextValidationResult {
  return { valid: false, count, reason };
}

function isHighSurrogate(codeUnit: number): boolean {
  return codeUnit >= 0xD800 && codeUnit <= 0xDBFF;
}

function isLowSurrogate(codeUnit: number): boolean {
  return codeUnit >= 0xDC00 && codeUnit <= 0xDFFF;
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
 * Detects NUL, lone surrogates, disallowed C0/C1 control chars, ZWSP, and BiDi
 * override/isolate controls (required by Thread proposal & safe text rules).
 */
export function containsForbiddenControlChars(value: string, allowNewline: boolean = true): boolean {
  for (let i = 0; i < value.length; i++) {
    const code = value.charCodeAt(i);
    if (code === 0x0000) {
      return true;
    }
    if (isHighSurrogate(code)) {
      if (i + 1 >= value.length || !isLowSurrogate(value.charCodeAt(i + 1))) {
        return true;
      }
      i += 1;
      continue;
    }
    if (isLowSurrogate(code)) {
      return true;
    }
    if (code < 0x0020) {
      if (allowNewline && (code === 0x000A || code === 0x0009)) {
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
      (code >= 0x202A && code <= 0x202E) ||
      (code >= 0x2066 && code <= 0x2069)
    ) {
      return true;
    }
  }
  return false;
}

export function validateWorkTitle(title: string): TextValidationResult {
  const count = countCodePoints(title);
  return count <= TEXT_LIMITS.workTitleMaxCodePoints
    ? okResult(count)
    : failResult(count, 'WORK_TITLE_TOO_LONG');
}

export function validateWorkBody(body: string): TextValidationResult {
  const count = countCodePoints(body);
  return count <= TEXT_LIMITS.workBodyMaxCodePoints
    ? okResult(count)
    : failResult(count, 'WORK_BODY_TOO_LONG');
}

export function validateCommentBody(body: string): TextValidationResult {
  const count = countUtf16CodeUnits(body);
  if (containsForbiddenControlChars(body, true)) {
    return failResult(count, 'FORBIDDEN_CONTROL_CHAR');
  }
  return count <= TEXT_LIMITS.commentMaxUtf16Units
    ? okResult(count)
    : failResult(count, 'COMMENT_TOO_LONG');
}

export function validateCommentImageOffset(body: string, offset: number): boolean {
  if (offset < 0 || offset > TEXT_LIMITS.commentMaxUtf16Units) {
    return false;
  }
  return isSafeUtf16Offset(body, offset);
}

export function validateProposedThreadTitle(title: string): TextValidationResult {
  const trimmed = title.trim();
  const count = countUtf16CodeUnits(trimmed);
  if (containsForbiddenControlChars(trimmed, false)) {
    return failResult(count, 'FORBIDDEN_CONTROL_CHAR');
  }
  if (count < TEXT_LIMITS.threadTitleMinUtf16Units) {
    return failResult(count, 'THREAD_TITLE_EMPTY');
  }
  if (count > TEXT_LIMITS.threadTitleMaxUtf16Units) {
    return failResult(count, 'THREAD_TITLE_TOO_LONG');
  }
  return okResult(count);
}

export function validateProposedThreadDescription(description: string): TextValidationResult {
  const count = countUtf16CodeUnits(description);
  if (containsForbiddenControlChars(description, true)) {
    return failResult(count, 'FORBIDDEN_CONTROL_CHAR');
  }
  if (count > TEXT_LIMITS.threadDescriptionMaxUtf16Units) {
    return failResult(count, 'THREAD_DESCRIPTION_TOO_LONG');
  }
  return okResult(count);
}

export function validateDirectMessageBody(body: string): TextValidationResult {
  const trimmed = body.trim();
  const count = countCodePoints(trimmed);
  if (count < TEXT_LIMITS.dmMinCodePoints) {
    return failResult(count, 'DM_EMPTY');
  }
  if (count > TEXT_LIMITS.dmMaxCodePoints) {
    return failResult(count, 'DM_TOO_LONG');
  }
  return okResult(count);
}

export function validatePassword(password: string): TextValidationResult {
  const count = countCodePoints(password);
  if (count < TEXT_LIMITS.passwordMinCodePoints || count > TEXT_LIMITS.passwordMaxCodePoints) {
    return failResult(count, 'PASSWORD_LENGTH_OUT_OF_RANGE');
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
    return failResult(count, 'PASSWORD_COMPLEXITY_REQUIRED');
  }
  return okResult(count);
}

export function validateStudioName(studioName: string): TextValidationResult {
  const trimmed = studioName.trim();
  const count = countCodePoints(trimmed);
  return count <= TEXT_LIMITS.studioNameMaxCodePoints
    ? okResult(count)
    : failResult(count, 'STUDIO_NAME_TOO_LONG');
}

export function validateArticleTitle(title: string): TextValidationResult {
  const count = countCodePoints(title.trim());
  return count <= TEXT_LIMITS.articleTitleMaxCodePoints
    ? okResult(count)
    : failResult(count, 'ARTICLE_TITLE_TOO_LONG');
}

export function validateArticleBody(text: string): TextValidationResult {
  const count = countCodePoints(text);
  return count <= TEXT_LIMITS.articleBodyMaxCodePoints
    ? okResult(count)
    : failResult(count, 'ARTICLE_BODY_TOO_LONG');
}

export function validateCatalogSearchQuery(query: string): TextValidationResult {
  const trimmed = query.trim();
  const count = countUtf16CodeUnits(trimmed);
  if (count < TEXT_LIMITS.catalogSearchMinUtf16Units) {
    return failResult(count, 'SEARCH_QUERY_EMPTY');
  }
  if (count > TEXT_LIMITS.catalogSearchMaxUtf16Units) {
    return failResult(count, 'SEARCH_QUERY_TOO_LONG');
  }
  return okResult(count);
}

export function validateMentionQuery(query: string): TextValidationResult {
  const count = countCodePoints(query);
  if (count < TEXT_LIMITS.mentionQueryMinCodePoints) {
    return failResult(count, 'MENTION_QUERY_TOO_SHORT');
  }
  if (count > TEXT_LIMITS.mentionQueryMaxCodePoints) {
    return failResult(count, 'MENTION_QUERY_TOO_LONG');
  }
  return okResult(count);
}
