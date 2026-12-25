import {
  DecodeResult,
  JsonRecord,
  decodeFail,
  decodeOk,
  parseJsonRecord,
  readOptionalBoolean,
  readOptionalNumber,
  readOptionalString
} from './TolerantCodec';
import { decodeArticleDocumentRecord } from './TimelineEditorialDecoders';
import { decodeMediaItemList } from './PublishingDecoders';
import { isSafeExternalLinkUrl } from '../url/UrlBoundary';
import {
  ArticleApprovalChanges,
  ArticleApprovalResult,
  ArticleApprovalReview,
  ArticleAuthoringConnections,
  ArticleAuthoringGrant,
  ArticleAuthoringScope,
  ArticleConsentDecision,
  ArticleConsentDecisionKind,
  ArticleConsentReview,
  ArticleDraft,
  ArticleDraftDeletionResult,
  ArticleDraftPage,
  ArticleDraftStatus,
  ArticleDraftSummary,
  ArticleGrantEnvironment,
  ArticleGrantStatus,
  ArticleOwnMediaPage,
  ArticlePreview,
  ArticlePublicationStatus,
  ArticlePublishResult,
  ArticleValidationIssue,
  ArticleValidationIssueCode,
  ArticleValidationResult
} from '../models/ArticleAuthoringModels';

const DRAFT_STATUSES: ReadonlyArray<ArticleDraftStatus> = ['draft', 'pending', 'published', 'withdrawn'];
const VALIDATION_CODES: ReadonlyArray<ArticleValidationIssueCode> = [
  'media_unavailable',
  'media_not_ready',
  'catalog_unavailable',
  'title_required',
  'cover_unavailable',
  'unknown'
];

function asRec(v: Object | null | undefined): JsonRecord | undefined {
  if (v === undefined || v === null || typeof v !== 'object' || Array.isArray(v)) {
    return undefined;
  }
  return v as JsonRecord;
}

function asArr(v: Object | null | undefined): Object[] {
  return Array.isArray(v) ? (v as Object[]) : [];
}

function readNullableString(rec: JsonRecord, key: string): string | null {
  const v = rec[key];
  return typeof v === 'string' && v.length > 0 ? v : null;
}

function readNullableNumber(rec: JsonRecord, key: string): number | null {
  const v = rec[key];
  return typeof v === 'number' && Number.isFinite(v) ? v : null;
}

function parseDraftStatus(raw: string | undefined): ArticleDraftStatus {
  if (raw !== undefined) {
    for (let i = 0; i < DRAFT_STATUSES.length; i++) {
      if (DRAFT_STATUSES[i] === raw) {
        return DRAFT_STATUSES[i];
      }
    }
  }
  return 'draft';
}

function parseValidationCode(raw: string | undefined): ArticleValidationIssueCode {
  if (raw !== undefined) {
    for (let i = 0; i < VALIDATION_CODES.length; i++) {
      if (VALIDATION_CODES[i] === raw) {
        return VALIDATION_CODES[i];
      }
    }
  }
  return 'unknown';
}

function decodeScopes(raw: Object | null | undefined): ArticleAuthoringScope[] {
  const arr = asArr(raw);
  const out: ArticleAuthoringScope[] = [];
  for (let i = 0; i < arr.length; i++) {
    const val: Object = arr[i];
    if (val === 'artvenn:article:draft' || val === 'artvenn:article:publish') {
      out.push(val as ArticleAuthoringScope);
    }
  }
  return out;
}

function decodeDraftSummaryRec(rec: JsonRecord): ArticleDraftSummary | undefined {
  const id = readOptionalString(rec, 'id');
  const ownerId = readOptionalString(rec, 'ownerId');
  const version = readOptionalNumber(rec, 'version');
  const titleVal = rec['title'];
  const updatedAt = readOptionalString(rec, 'updatedAt');
  const fingerprint = readOptionalString(rec, 'fingerprint');
  if (
    id === undefined ||
    ownerId === undefined ||
    version === undefined ||
    typeof titleVal !== 'string' ||
    updatedAt === undefined ||
    fingerprint === undefined
  ) {
    return undefined;
  }
  return {
    id,
    ownerId,
    version,
    title: titleVal as string,
    coverRefId: readNullableString(rec, 'coverRefId'),
    status: parseDraftStatus(readOptionalString(rec, 'status')),
    publicVersion: readNullableNumber(rec, 'publicVersion'),
    updatedAt,
    fingerprint
  };
}

function decodeDraftRec(rec: JsonRecord): ArticleDraft | undefined {
  const summary = decodeDraftSummaryRec(rec);
  const doc = decodeArticleDocumentRecord(rec['document']);
  if (summary === undefined || doc === undefined) {
    return undefined;
  }
  return {
    id: summary.id,
    ownerId: summary.ownerId,
    version: summary.version,
    title: summary.title,
    coverRefId: summary.coverRefId,
    document: doc,
    status: summary.status,
    publicVersion: summary.publicVersion,
    updatedAt: summary.updatedAt,
    fingerprint: summary.fingerprint
  };
}

function decodeValidationRec(rec: JsonRecord): ArticleValidationResult | undefined {
  const id = readOptionalString(rec, 'id');
  const version = readOptionalNumber(rec, 'version');
  const fingerprint = readOptionalString(rec, 'fingerprint');
  const valid = readOptionalBoolean(rec, 'valid');
  if (id === undefined || version === undefined || fingerprint === undefined || valid === undefined) {
    return undefined;
  }
  const rawIssues = asArr(rec['issues']);
  const issues: ArticleValidationIssue[] = [];
  for (let i = 0; i < rawIssues.length; i++) {
    const iRec = asRec(rawIssues[i]);
    if (iRec === undefined) {
      continue;
    }
    const rawPath = asArr(iRec['path']);
    const path: string[] = [];
    for (let j = 0; j < rawPath.length; j++) {
      const seg: Object = rawPath[j];
      if (typeof seg === 'string' || typeof seg === 'number') {
        path.push(`${seg}`);
      }
    }
    issues.push({
      code: parseValidationCode(readOptionalString(iRec, 'code')),
      path
    });
  }
  return { id, version, fingerprint, valid, issues };
}

function decodeGrantRec(rec: JsonRecord): ArticleAuthoringGrant | undefined {
  const id = readOptionalString(rec, 'id');
  const ownerId = readOptionalString(rec, 'ownerId');
  const clientId = readOptionalString(rec, 'clientId');
  const issuer = readOptionalString(rec, 'issuer');
  const resource = readOptionalString(rec, 'resource');
  const generation = readOptionalNumber(rec, 'generation');
  const consentedAt = readOptionalString(rec, 'consentedAt');
  if (
    id === undefined ||
    ownerId === undefined ||
    clientId === undefined ||
    issuer === undefined ||
    resource === undefined ||
    generation === undefined ||
    consentedAt === undefined
  ) {
    return undefined;
  }
  const rawEnv = readOptionalString(rec, 'environment');
  const environment: ArticleGrantEnvironment = rawEnv === 'production' ? 'production' : 'development';
  const rawStatus = readOptionalString(rec, 'status');
  const status: ArticleGrantStatus = rawStatus === 'revoked' ? 'revoked' : 'authorized';
  return {
    id,
    ownerId,
    clientId,
    environment,
    issuer,
    resource,
    scopes: decodeScopes(rec['scopes']),
    generation,
    status,
    consentedAt,
    revokedAt: readNullableString(rec, 'revokedAt')
  };
}

export function decodeArticleDraftPage(rawJson: string): DecodeResult<ArticleDraftPage> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'articleDraftPage');
  }
  const rawItems = asArr(parsed.value['items']);
  const items: ArticleDraftSummary[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec !== undefined) {
      const s = decodeDraftSummaryRec(rec);
      if (s !== undefined) {
        items.push(s);
      }
    }
  }
  const page: ArticleDraftPage = {
    items,
    nextCursor: readNullableString(parsed.value, 'nextCursor')
  };
  return decodeOk(page);
}

export function decodeArticleDraft(rawJson: string): DecodeResult<ArticleDraft> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'articleDraft');
  }
  const draft = decodeDraftRec(parsed.value);
  if (draft === undefined) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'articleDraft');
  }
  return decodeOk(draft);
}

export function decodeArticleDraftDeletionResult(rawJson: string): DecodeResult<ArticleDraftDeletionResult> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'articleDraftDeletion');
  }
  const id = readOptionalString(parsed.value, 'id');
  const deleted = readOptionalBoolean(parsed.value, 'deleted');
  if (id === undefined || deleted !== true) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'deleted');
  }
  const res: ArticleDraftDeletionResult = {
    id,
    deleted: true,
    publicVersion: readNullableNumber(parsed.value, 'publicVersion')
  };
  return decodeOk(res);
}

export function decodeArticleValidationResult(rawJson: string): DecodeResult<ArticleValidationResult> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'articleValidation');
  }
  const val = decodeValidationRec(parsed.value);
  if (val === undefined) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'articleValidation');
  }
  return decodeOk(val);
}

export function decodeArticlePreview(rawJson: string): DecodeResult<ArticlePreview> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'articlePreview');
  }
  const dRec = asRec(parsed.value['draft']);
  const vRec = asRec(parsed.value['validation']);
  const draft = dRec !== undefined ? decodeDraftRec(dRec) : undefined;
  const validation = vRec !== undefined ? decodeValidationRec(vRec) : undefined;
  if (draft === undefined || validation === undefined) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'articlePreview');
  }
  const preview: ArticlePreview = { draft, validation };
  return decodeOk(preview);
}

export function decodeArticlePublishResult(rawJson: string): DecodeResult<ArticlePublishResult> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'articlePublish');
  }
  const requestId = readOptionalString(parsed.value, 'requestId');
  const rawStatus = readOptionalString(parsed.value, 'status');
  const dRec = asRec(parsed.value['draft']);
  const draft = dRec !== undefined ? decodeDraftRec(dRec) : undefined;
  if (requestId === undefined || (rawStatus !== 'pending' && rawStatus !== 'published') || draft === undefined) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'articlePublish');
  }
  const status: ArticlePublicationStatus = rawStatus;
  const result: ArticlePublishResult = { requestId, status, draft };
  return decodeOk(result);
}

export function decodeArticleOwnMediaPage(rawJson: string): DecodeResult<ArticleOwnMediaPage> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'articleOwnMedia');
  }
  const page: ArticleOwnMediaPage = {
    items: decodeMediaItemList(parsed.value['items']),
    nextCursor: readNullableString(parsed.value, 'nextCursor')
  };
  return decodeOk(page);
}

export function decodeArticleAuthoringConnections(rawJson: string): DecodeResult<ArticleAuthoringConnections> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'connections');
  }
  const rawItems = asArr(parsed.value['items']);
  const items: ArticleAuthoringGrant[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec !== undefined) {
      const g = decodeGrantRec(rec);
      if (g !== undefined) {
        items.push(g);
      }
    }
  }
  const result: ArticleAuthoringConnections = { items };
  return decodeOk(result);
}

export function decodeArticleConsentReview(rawJson: string): DecodeResult<ArticleConsentReview> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'consentReview');
  }
  const interactionUid = readOptionalString(parsed.value, 'interactionUid');
  const clientId = readOptionalString(parsed.value, 'clientId');
  const clientLabel = readOptionalString(parsed.value, 'clientLabel');
  const resource = readOptionalString(parsed.value, 'resource');
  const expiresAt = readOptionalString(parsed.value, 'expiresAt');
  const consentTicket = readOptionalString(parsed.value, 'consentTicket');
  if (
    interactionUid === undefined ||
    clientId === undefined ||
    clientLabel === undefined ||
    resource === undefined ||
    expiresAt === undefined ||
    consentTicket === undefined
  ) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'consentReview');
  }
  const rawUris = asArr(parsed.value['redirectUris']);
  const redirectUris: string[] = [];
  for (let i = 0; i < rawUris.length; i++) {
    const u: Object = rawUris[i];
    if (typeof u === 'string' && isSafeExternalLinkUrl(u as string)) {
      redirectUris.push(u as string);
    }
  }
  const review: ArticleConsentReview = {
    interactionUid,
    clientId,
    clientLabel,
    redirectUris,
    resource,
    scopes: decodeScopes(parsed.value['scopes']),
    expiresAt,
    consentTicket
  };
  return decodeOk(review);
}

export function decodeArticleConsentDecision(rawJson: string): DecodeResult<ArticleConsentDecision> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'consentDecision');
  }
  const rawDecision = readOptionalString(parsed.value, 'decision');
  const resumeUrl = readOptionalString(parsed.value, 'resumeUrl');
  if ((rawDecision !== 'approve' && rawDecision !== 'deny') || resumeUrl === undefined || !isSafeExternalLinkUrl(resumeUrl)) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'consentDecision');
  }
  const decision: ArticleConsentDecisionKind = rawDecision;
  const result: ArticleConsentDecision = { decision, resumeUrl };
  return decodeOk(result);
}

export function decodeArticleApprovalReview(rawJson: string): DecodeResult<ArticleApprovalReview> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'approvalReview');
  }
  const prevRec = asRec(parsed.value['preview']);
  const connRec = asRec(parsed.value['connection']);
  const chgRec = asRec(parsed.value['changes']);
  const reviewTicket = readOptionalString(parsed.value, 'reviewTicket');
  if (prevRec === undefined || connRec === undefined || chgRec === undefined || reviewTicket === undefined) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'approvalReview');
  }
  const dRec = asRec(prevRec['draft']);
  const vRec = asRec(prevRec['validation']);
  const draft = dRec !== undefined ? decodeDraftRec(dRec) : undefined;
  const validation = vRec !== undefined ? decodeValidationRec(vRec) : undefined;
  const connection = decodeGrantRec(connRec);
  if (draft === undefined || validation === undefined || connection === undefined) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'approvalReview');
  }
  const preview: ArticlePreview = { draft, validation };
  const changes: ArticleApprovalChanges = {
    titleChanged: readOptionalBoolean(chgRec, 'titleChanged') ?? false,
    coverChanged: readOptionalBoolean(chgRec, 'coverChanged') ?? false,
    referencesChanged: readOptionalBoolean(chgRec, 'referencesChanged') ?? false,
    galleriesChanged: readOptionalBoolean(chgRec, 'galleriesChanged') ?? false,
    addedBlocks: readOptionalNumber(chgRec, 'addedBlocks') ?? 0,
    removedBlocks: readOptionalNumber(chgRec, 'removedBlocks') ?? 0,
    changedBlocks: readOptionalNumber(chgRec, 'changedBlocks') ?? 0
  };
  const result: ArticleApprovalReview = {
    preview,
    connection,
    publishedVersion: readNullableNumber(parsed.value, 'publishedVersion'),
    changes,
    reviewTicket
  };
  return decodeOk(result);
}

export function decodeArticleApprovalResult(rawJson: string): DecodeResult<ArticleApprovalResult> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'approvalResult');
  }
  const id = readOptionalString(parsed.value, 'id');
  const connectionId = readOptionalString(parsed.value, 'connectionId');
  const articleId = readOptionalString(parsed.value, 'articleId');
  const expectedVersion = readOptionalNumber(parsed.value, 'expectedVersion');
  const fingerprint = readOptionalString(parsed.value, 'fingerprint');
  const generation = readOptionalNumber(parsed.value, 'generation');
  const expiresAt = readOptionalString(parsed.value, 'expiresAt');
  if (
    id === undefined ||
    connectionId === undefined ||
    articleId === undefined ||
    expectedVersion === undefined ||
    fingerprint === undefined ||
    generation === undefined ||
    expiresAt === undefined
  ) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'approvalResult');
  }
  const res: ArticleApprovalResult = {
    id,
    connectionId,
    articleId,
    expectedVersion,
    fingerprint,
    generation,
    expiresAt,
    consumedAt: readNullableString(parsed.value, 'consumedAt')
  };
  return decodeOk(res);
}
