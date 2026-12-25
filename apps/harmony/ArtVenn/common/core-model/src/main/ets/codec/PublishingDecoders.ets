import {
  DecodeResult,
  JsonRecord,
  decodeFail,
  decodeOk,
  parseJsonRecord,
  readEnumWithUnknown,
  readOptionalBoolean,
  readOptionalNumber,
  readOptionalString,
  readRequiredString
} from './TolerantCodec';
import { WorkAuthorship, WorkAuthorshipKind, WorkVisibility } from '../models/AuthProfileModels';
import { CommentMentionInput } from '../models/CommunityInteractionModels';
import {
  EditableWork,
  MediaComponentRole,
  MediaComponentState,
  MediaCrop,
  MediaEdit,
  MediaFailureCode,
  MediaItemKind,
  MediaItemState,
  MediaPresentation,
  MediaProcessingStageStatus,
  MediaQualityMode,
  MediaRotation,
  PublishingDeviceClass,
  PublishingDirectUploadCapabilities,
  PublishingDirectUploadPartGrant,
  PublishingDirectUploadState,
  PublishingDraft,
  PublishingDraftConflict,
  PublishingDraftDeletionResult,
  PublishingDraftKind,
  PublishingDraftPage,
  PublishingDraftSaveResult,
  PublishingDraftSummary,
  PublishingFeedFraming,
  PublishingLimits,
  PublishingMediaComponent,
  PublishingMediaItem,
  PublishingMediaItemProgress,
  PublishingMediaProcessingProgress,
  PublishingMediaSources,
  PublishingOpenedEditDraft,
  PublishingReadiness,
  PublishingSession,
  PublishingSessionState,
  PublishingSnapshot,
  PublishingSnapshotPage,
  PublishingUploadResult,
  WorkDraftContent,
  WorkDraftItem,
  WorkSnapshotKind,
  WorkSubmissionNotReady,
  WorkSubmissionReceipt,
  WorkSubmissionResult,
  WorkTimelineEntryResult,
  WorkVisibilityResult
} from '../models/PublishingModels';

const MEDIA_ITEM_KINDS: ReadonlyArray<MediaItemKind> = ['static', 'live'];
const MEDIA_QUALITY_MODES: ReadonlyArray<MediaQualityMode> = ['standard', 'original', 'legacy'];
const MEDIA_ITEM_STATES: ReadonlyArray<MediaItemState> = [
  'awaiting_upload', 'processing', 'ready', 'failed', 'cancelled', 'purged'
];
const MEDIA_COMPONENT_ROLES: ReadonlyArray<MediaComponentRole> = ['still', 'motion', 'package'];
const MEDIA_COMPONENT_STATES: ReadonlyArray<MediaComponentState> = [
  'awaiting', 'receiving', 'received', 'verified', 'rejected', 'cancelled'
];
const MEDIA_FAILURE_CODES: ReadonlyArray<MediaFailureCode> = [
  'unsupported_type', 'decode_failed', 'dimensions_exceeded', 'duration_exceeded',
  'stream_layout_unsupported', 'animated_image_unsupported', 'pairing_mismatch',
  'size_mismatch', 'processing_timeout', 'processing_failed'
];
const PROCESSING_STAGES: ReadonlyArray<MediaProcessingStageStatus> = [
  'waiting', 'queued', 'processing', 'ready', 'failed', 'not_required'
];
const DRAFT_KINDS: ReadonlyArray<PublishingDraftKind> = ['new', 'edit'];
const SNAPSHOT_KINDS: ReadonlyArray<WorkSnapshotKind> = [
  'saved', 'submitted', 'published', 'conflict', 'restored', 'legacy_draft'
];
const SESSION_STATES: ReadonlyArray<PublishingSessionState> = [
  'active', 'submitted', 'discarded', 'expired'
];
const WORK_VISIBILITIES: ReadonlyArray<WorkVisibility> = ['public', 'self'];
const AUTHORSHIP_KINDS: ReadonlyArray<WorkAuthorshipKind> = [
  'original', 'copy_practice', 'material_sharing'
];

function asRec(raw: Object | null | undefined): JsonRecord | undefined {
  if (raw === null || raw === undefined || typeof raw !== 'object' || Array.isArray(raw)) {
    return undefined;
  }
  return raw as JsonRecord;
}

function decodeDeviceClass(raw: Object | null | undefined): PublishingDeviceClass | null {
  if (raw === 'phone') {
    return 'phone';
  }
  if (raw === 'tablet') {
    return 'tablet';
  }
  if (raw === 'desktop') {
    return 'desktop';
  }
  return null;
}

function decodeMediaCrop(raw: Object | null | undefined): MediaCrop | null {
  const rec = asRec(raw);
  if (rec === undefined) {
    return null;
  }
  const x = readOptionalNumber(rec, 'x');
  const y = readOptionalNumber(rec, 'y');
  const width = readOptionalNumber(rec, 'width');
  const height = readOptionalNumber(rec, 'height');
  if (x === undefined || y === undefined || width === undefined || height === undefined) {
    return null;
  }
  return { x, y, width, height };
}

function decodeFeedFraming(raw: Object | null | undefined): PublishingFeedFraming | undefined {
  const rec = asRec(raw);
  if (rec === undefined) {
    return undefined;
  }
  const fit = readOptionalString(rec, 'fit');
  if (fit === 'contain') {
    return { fit: 'contain' };
  }
  if (fit === 'cover') {
    const y = readOptionalNumber(rec, 'y') ?? 0.5;
    return { fit: 'cover', y };
  }
  return undefined;
}

function decodeRotation(raw: Object | null | undefined): MediaRotation {
  if (raw === 90) {
    return 90;
  }
  if (raw === 180) {
    return 180;
  }
  if (raw === 270) {
    return 270;
  }
  return 0;
}

function decodeMediaEdit(raw: Object | null | undefined): MediaEdit {
  const rec = asRec(raw);
  if (rec === undefined) {
    return { rotation: 0, crop: null };
  }
  return {
    rotation: decodeRotation(rec['rotation']),
    crop: decodeMediaCrop(rec['crop']),
    feed: decodeFeedFraming(rec['feed'])
  };
}

function decodeWorkAuthorship(raw: Object | null | undefined): WorkAuthorship | null {
  const rec = asRec(raw);
  if (rec === undefined) {
    return null;
  }
  const kind = readEnumWithUnknown<WorkAuthorshipKind>(rec, 'kind', AUTHORSHIP_KINDS, 'unknown');
  if (kind === 'unknown') {
    return null;
  }
  return {
    kind,
    referenceTitle: readOptionalString(rec, 'referenceTitle'),
    originalAuthor: readOptionalString(rec, 'originalAuthor'),
    sourceNote: readOptionalString(rec, 'sourceNote')
  };
}

function decodeMentions(raw: Object | null | undefined): CommentMentionInput[] | undefined {
  if (!Array.isArray(raw)) {
    return undefined;
  }
  const out: CommentMentionInput[] = [];
  for (let i = 0; i < raw.length; i++) {
    const rec = asRec(raw[i]);
    if (rec === undefined) {
      continue;
    }
    const userId = readOptionalString(rec, 'userId');
    const handle = readOptionalString(rec, 'handle');
    const start = readOptionalNumber(rec, 'start');
    const end = readOptionalNumber(rec, 'end');
    if (userId !== undefined && handle !== undefined && start !== undefined && end !== undefined) {
      out.push({ userId, handle, start, end });
    }
  }
  return out;
}

function decodeWorkDraftItem(rec: JsonRecord): WorkDraftItem | undefined {
  const key = readOptionalString(rec, 'key');
  if (key === undefined) {
    return undefined;
  }
  const rawItemId = rec['itemId'];
  const itemId: string | null = typeof rawItemId === 'string' && rawItemId.length > 0 ? rawItemId : null;
  const rawPending = readOptionalString(rec, 'pendingLabel');
  const pendingLabel: 'photo' | 'live' | undefined =
    rawPending === 'photo' || rawPending === 'live' ? rawPending : undefined;
  const rawOrigin = readOptionalString(rec, 'origin');
  return {
    key,
    itemId,
    kind: readEnumWithUnknown<MediaItemKind>(rec, 'kind', MEDIA_ITEM_KINDS, 'static'),
    qualityMode: readEnumWithUnknown<MediaQualityMode>(rec, 'qualityMode', MEDIA_QUALITY_MODES, 'standard'),
    edit: decodeMediaEdit(rec['edit']),
    pendingLabel,
    origin: rawOrigin === 'clipboard' ? 'clipboard' : undefined
  };
}

function decodeWorkDraftContentRecord(rec: JsonRecord): WorkDraftContent {
  const items: WorkDraftItem[] = [];
  const rawItems = rec['items'];
  if (Array.isArray(rawItems)) {
    for (let i = 0; i < rawItems.length; i++) {
      const itemRec = asRec(rawItems[i]);
      if (itemRec !== undefined) {
        const parsed = decodeWorkDraftItem(itemRec);
        if (parsed !== undefined) {
          items.push(parsed);
        }
      }
    }
  }
  const rawCoverKey = rec['coverKey'];
  const coverKey: string | null = typeof rawCoverKey === 'string' && rawCoverKey.length > 0 ? rawCoverKey : null;
  return {
    mentions: decodeMentions(rec['mentions']),
    title: readOptionalString(rec, 'title') ?? '',
    body: readOptionalString(rec, 'body') ?? '',
    authorship: decodeWorkAuthorship(rec['authorship']),
    visibility: readEnumWithUnknown<WorkVisibility>(rec, 'visibility', WORK_VISIBILITIES, 'public'),
    items,
    coverKey,
    coverCrop: decodeMediaCrop(rec['coverCrop']),
    timelineEntryId: readOptionalString(rec, 'timelineEntryId')
  };
}

function decodeMediaComponent(rec: JsonRecord): PublishingMediaComponent | undefined {
  const id = readOptionalString(rec, 'id');
  const byteSize = readOptionalNumber(rec, 'byteSize');
  const receivedBytes = readOptionalNumber(rec, 'receivedBytes');
  if (id === undefined || byteSize === undefined || receivedBytes === undefined) {
    return undefined;
  }
  return {
    id,
    role: readEnumWithUnknown<MediaComponentRole>(rec, 'role', MEDIA_COMPONENT_ROLES, 'still'),
    state: readEnumWithUnknown<MediaComponentState>(rec, 'state', MEDIA_COMPONENT_STATES, 'unknown'),
    byteSize,
    receivedBytes
  };
}

function decodeMediaPresentation(raw: Object | null | undefined): MediaPresentation | null {
  const rec = asRec(raw);
  if (rec === undefined) {
    return null;
  }
  const width = readOptionalNumber(rec, 'width');
  const height = readOptionalNumber(rec, 'height');
  if (width === undefined || height === undefined) {
    return null;
  }
  return {
    width,
    height,
    durationMs: readOptionalNumber(rec, 'durationMs'),
    hasAudio: readOptionalBoolean(rec, 'hasAudio')
  };
}

function decodeMediaSources(raw: Object | null | undefined): PublishingMediaSources | null {
  const rec = asRec(raw);
  if (rec === undefined) {
    return null;
  }
  const thumbSrc = readOptionalString(rec, 'thumbSrc');
  const displaySrc = readOptionalString(rec, 'displaySrc');
  if (thumbSrc === undefined || displaySrc === undefined) {
    return null;
  }
  return {
    thumbSrc,
    displaySrc,
    fullSrc: readOptionalString(rec, 'fullSrc'),
    motionSrc: readOptionalString(rec, 'motionSrc')
  };
}

function decodeMediaItemRecord(rec: JsonRecord): PublishingMediaItem | undefined {
  const id = readOptionalString(rec, 'id');
  if (id === undefined) {
    return undefined;
  }
  const components: PublishingMediaComponent[] = [];
  const rawComponents = rec['components'];
  if (Array.isArray(rawComponents)) {
    for (let i = 0; i < rawComponents.length; i++) {
      const cRec = asRec(rawComponents[i]);
      if (cRec !== undefined) {
        const parsed = decodeMediaComponent(cRec);
        if (parsed !== undefined) {
          components.push(parsed);
        }
      }
    }
  }
  const rawFailure = readOptionalString(rec, 'failureCode');
  const failureCode: MediaFailureCode | null = rawFailure !== undefined
    ? readEnumWithUnknown<MediaFailureCode>(rec, 'failureCode', MEDIA_FAILURE_CODES, 'unknown')
    : null;
  return {
    id,
    kind: readEnumWithUnknown<MediaItemKind>(rec, 'kind', MEDIA_ITEM_KINDS, 'static'),
    qualityMode: readEnumWithUnknown<MediaQualityMode>(rec, 'qualityMode', MEDIA_QUALITY_MODES, 'standard'),
    state: readEnumWithUnknown<MediaItemState>(rec, 'state', MEDIA_ITEM_STATES, 'unknown'),
    failureCode,
    components,
    presentation: decodeMediaPresentation(rec['presentation']),
    media: decodeMediaSources(rec['media'])
  };
}

export function decodeMediaItemList(raw: Object | null | undefined): PublishingMediaItem[] {
  const out: PublishingMediaItem[] = [];
  if (!Array.isArray(raw)) {
    return out;
  }
  for (let i = 0; i < raw.length; i++) {
    const rec = asRec(raw[i]);
    if (rec !== undefined) {
      const item = decodeMediaItemRecord(rec);
      if (item !== undefined) {
        out.push(item);
      }
    }
  }
  return out;
}

function decodeConflictRecord(raw: Object | null | undefined): PublishingDraftConflict | null {
  const rec = asRec(raw);
  if (rec === undefined) {
    return null;
  }
  const id = readOptionalString(rec, 'id');
  const createdAt = readOptionalString(rec, 'createdAt');
  const devRec = asRec(rec['device']);
  const accRec = asRec(rec['account']);
  if (id === undefined || createdAt === undefined || devRec === undefined || accRec === undefined) {
    return null;
  }
  const devContentRec = asRec(devRec['content']);
  const accContentRec = asRec(accRec['content']);
  if (devContentRec === undefined || accContentRec === undefined) {
    return null;
  }
  return {
    id,
    device: {
      content: decodeWorkDraftContentRecord(devContentRec),
      baseRevision: readOptionalNumber(devRec, 'baseRevision') ?? 1,
      deviceClass: decodeDeviceClass(devRec['deviceClass']),
      savedAt: readOptionalString(devRec, 'savedAt') ?? createdAt
    },
    account: {
      content: decodeWorkDraftContentRecord(accContentRec),
      revision: readOptionalNumber(accRec, 'revision') ?? 1,
      deviceClass: decodeDeviceClass(accRec['deviceClass']),
      updatedAt: readOptionalString(accRec, 'updatedAt') ?? createdAt
    },
    createdAt
  };
}

function decodeDraftRecord(rec: JsonRecord): PublishingDraft | undefined {
  const id = readOptionalString(rec, 'id');
  const revision = readOptionalNumber(rec, 'revision');
  const contentRec = asRec(rec['content']);
  const createdAt = readOptionalString(rec, 'createdAt');
  const updatedAt = readOptionalString(rec, 'updatedAt');
  if (id === undefined || revision === undefined || contentRec === undefined || createdAt === undefined || updatedAt === undefined) {
    return undefined;
  }
  const rawWorkId = rec['workId'];
  const rawBaseRev = rec['baseRevisionId'];
  return {
    id,
    kind: readEnumWithUnknown<PublishingDraftKind>(rec, 'kind', DRAFT_KINDS, 'new'),
    workId: typeof rawWorkId === 'string' && rawWorkId.length > 0 ? rawWorkId : null,
    baseRevisionId: typeof rawBaseRev === 'string' && rawBaseRev.length > 0 ? rawBaseRev : null,
    revision,
    content: decodeWorkDraftContentRecord(contentRec),
    mediaItems: decodeMediaItemList(rec['mediaItems']),
    conflict: decodeConflictRecord(rec['conflict']),
    deviceClass: decodeDeviceClass(rec['deviceClass']),
    createdAt,
    updatedAt
  };
}

function decodeUploadResultRecord(rec: JsonRecord): PublishingUploadResult | undefined {
  const componentId = readOptionalString(rec, 'componentId');
  const sha256 = readOptionalString(rec, 'sha256');
  const receivedBytes = readOptionalNumber(rec, 'receivedBytes');
  const itemRec = asRec(rec['item']);
  if (componentId === undefined || sha256 === undefined || receivedBytes === undefined || itemRec === undefined) {
    return undefined;
  }
  const item = decodeMediaItemRecord(itemRec);
  if (item === undefined) {
    return undefined;
  }
  return { componentId, sha256, receivedBytes, item };
}

export function decodePublishingLimits(rawJson: string): DecodeResult<PublishingLimits> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingLimits>(root.failureCategory ?? 'INVALID_JSON');
  }
  const maxItems = readOptionalNumber(root.value, 'maxItems');
  const originalItemMaxBytes = readOptionalNumber(root.value, 'originalItemMaxBytes');
  const standardComponentMaxBytes = readOptionalNumber(root.value, 'standardComponentMaxBytes');
  const titleMax = readOptionalNumber(root.value, 'titleMax');
  const bodyMax = readOptionalNumber(root.value, 'bodyMax');
  if (
    maxItems === undefined ||
    originalItemMaxBytes === undefined ||
    standardComponentMaxBytes === undefined ||
    titleMax === undefined ||
    bodyMax === undefined
  ) {
    return decodeFail<PublishingLimits>('MISSING_REQUIRED_FIELD', 'maxItems');
  }
  return decodeOk<PublishingLimits>({
    maxItems,
    originalItemMaxBytes,
    standardComponentMaxBytes,
    titleMax,
    bodyMax
  });
}

export function decodePublishingDraftPage(rawJson: string): DecodeResult<PublishingDraftPage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingDraftPage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const items: PublishingDraftSummary[] = [];
  const rawItems = root.value['items'];
  if (Array.isArray(rawItems)) {
    for (let i = 0; i < rawItems.length; i++) {
      const rec = asRec(rawItems[i]);
      if (rec === undefined) {
        continue;
      }
      const id = readOptionalString(rec, 'id');
      const updatedAt = readOptionalString(rec, 'updatedAt');
      if (id === undefined || updatedAt === undefined) {
        continue;
      }
      const rawWorkId = rec['workId'];
      const rawCoverSrc = rec['coverSrc'];
      items.push({
        id,
        kind: readEnumWithUnknown<PublishingDraftKind>(rec, 'kind', DRAFT_KINDS, 'new'),
        workId: typeof rawWorkId === 'string' && rawWorkId.length > 0 ? rawWorkId : null,
        title: readOptionalString(rec, 'title') ?? '',
        excerpt: readOptionalString(rec, 'excerpt') ?? '',
        coverSrc: typeof rawCoverSrc === 'string' && rawCoverSrc.length > 0 ? rawCoverSrc : null,
        itemCount: readOptionalNumber(rec, 'itemCount') ?? 0,
        missingLocalCount: readOptionalNumber(rec, 'missingLocalCount') ?? 0,
        deviceClass: decodeDeviceClass(rec['deviceClass']),
        updatedAt
      });
    }
  }
  return decodeOk<PublishingDraftPage>({
    items,
    total: readOptionalNumber(root.value, 'total') ?? items.length,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? 20,
    totalPages: readOptionalNumber(root.value, 'totalPages') ?? 1
  });
}

export function decodePublishingDraft(rawJson: string): DecodeResult<PublishingDraft> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingDraft>(root.failureCategory ?? 'INVALID_JSON');
  }
  const draft = decodeDraftRecord(root.value);
  if (draft === undefined) {
    return decodeFail<PublishingDraft>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<PublishingDraft>(draft);
}

export function decodePublishingOpenedEditDraft(rawJson: string): DecodeResult<PublishingOpenedEditDraft> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingOpenedEditDraft>(root.failureCategory ?? 'INVALID_JSON');
  }
  const draftRec = asRec(root.value['draft']);
  const created = readOptionalBoolean(root.value, 'created');
  if (draftRec === undefined || created === undefined) {
    return decodeFail<PublishingOpenedEditDraft>('MISSING_REQUIRED_FIELD', 'draft');
  }
  const draft = decodeDraftRecord(draftRec);
  if (draft === undefined) {
    return decodeFail<PublishingOpenedEditDraft>('MISSING_REQUIRED_FIELD', 'draft.id');
  }
  return decodeOk<PublishingOpenedEditDraft>({ draft, created });
}

export function decodePublishingDraftSaveResult(rawJson: string): DecodeResult<PublishingDraftSaveResult> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingDraftSaveResult>(root.failureCategory ?? 'INVALID_JSON');
  }
  const status = readOptionalString(root.value, 'status');
  const draftRec = asRec(root.value['draft']);
  if ((status !== 'saved' && status !== 'conflict') || draftRec === undefined) {
    return decodeFail<PublishingDraftSaveResult>('MISSING_REQUIRED_FIELD', 'status');
  }
  const draft = decodeDraftRecord(draftRec);
  if (draft === undefined) {
    return decodeFail<PublishingDraftSaveResult>('MISSING_REQUIRED_FIELD', 'draft');
  }
  const conflict = status === 'conflict' ? (decodeConflictRecord(root.value['conflict']) ?? draft.conflict ?? undefined) : undefined;
  return decodeOk<PublishingDraftSaveResult>({ status, draft, conflict });
}

export function decodePublishingDraftDeletionResult(rawJson: string): DecodeResult<PublishingDraftDeletionResult> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingDraftDeletionResult>(root.failureCategory ?? 'INVALID_JSON');
  }
  if (readOptionalBoolean(root.value, 'deleted') !== true) {
    return decodeFail<PublishingDraftDeletionResult>('MISSING_REQUIRED_FIELD', 'deleted');
  }
  return decodeOk<PublishingDraftDeletionResult>({
    deleted: true,
    snapshots: readOptionalNumber(root.value, 'snapshots') ?? 0,
    conflictCopies: readOptionalNumber(root.value, 'conflictCopies') ?? 0,
    mediaItems: readOptionalNumber(root.value, 'mediaItems') ?? 0
  });
}

export function decodePublishingSnapshotPage(rawJson: string): DecodeResult<PublishingSnapshotPage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingSnapshotPage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const items: PublishingSnapshot[] = [];
  const rawItems = root.value['items'];
  if (Array.isArray(rawItems)) {
    for (let i = 0; i < rawItems.length; i++) {
      const rec = asRec(rawItems[i]);
      if (rec === undefined) {
        continue;
      }
      const id = readOptionalString(rec, 'id');
      const createdAt = readOptionalString(rec, 'createdAt');
      const contentRec = asRec(rec['content']);
      if (id === undefined || createdAt === undefined || contentRec === undefined) {
        continue;
      }
      const rawDraftId = rec['draftId'];
      const rawWorkId = rec['workId'];
      const rawSourceRev = rec['sourceRevision'];
      items.push({
        id,
        kind: readEnumWithUnknown<WorkSnapshotKind>(rec, 'kind', SNAPSHOT_KINDS, 'unknown'),
        draftId: typeof rawDraftId === 'string' && rawDraftId.length > 0 ? rawDraftId : null,
        workId: typeof rawWorkId === 'string' && rawWorkId.length > 0 ? rawWorkId : null,
        sourceRevision: typeof rawSourceRev === 'number' ? rawSourceRev : null,
        pinned: readOptionalBoolean(rec, 'pinned') ?? false,
        createdAt,
        content: decodeWorkDraftContentRecord(contentRec)
      });
    }
  }
  return decodeOk<PublishingSnapshotPage>({
    items,
    total: readOptionalNumber(root.value, 'total') ?? items.length,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? 20,
    totalPages: readOptionalNumber(root.value, 'totalPages') ?? 1
  });
}

export function decodePublishingReadiness(rawJson: string): DecodeResult<PublishingReadiness> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingReadiness>(root.failureCategory ?? 'INVALID_JSON');
  }
  const ready = readOptionalBoolean(root.value, 'ready');
  if (ready === undefined) {
    return decodeFail<PublishingReadiness>('MISSING_REQUIRED_FIELD', 'ready');
  }
  const pendingItemKeys: string[] = [];
  const rawPending = root.value['pendingItemKeys'];
  if (Array.isArray(rawPending)) {
    for (let i = 0; i < rawPending.length; i++) {
      if (typeof rawPending[i] === 'string') {
        pendingItemKeys.push(rawPending[i] as string);
      }
    }
  }
  const failedItemKeys: string[] = [];
  const rawFailed = root.value['failedItemKeys'];
  if (Array.isArray(rawFailed)) {
    for (let i = 0; i < rawFailed.length; i++) {
      if (typeof rawFailed[i] === 'string') {
        failedItemKeys.push(rawFailed[i] as string);
      }
    }
  }
  const editKeys: Record<string, string> = {};
  const rawEditKeys = asRec(root.value['editKeys']);
  if (rawEditKeys !== undefined) {
    const keys = Object.keys(rawEditKeys);
    for (let i = 0; i < keys.length; i++) {
      const k = keys[i];
      const v = rawEditKeys[k];
      if (typeof v === 'string') {
        editKeys[k] = v;
      }
    }
  }
  return decodeOk<PublishingReadiness>({ ready, pendingItemKeys, failedItemKeys, editKeys });
}

export function decodePublishingSession(rawJson: string): DecodeResult<PublishingSession> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingSession>(root.failureCategory ?? 'INVALID_JSON');
  }
  const idRes = readRequiredString(root.value, 'id');
  const leaseRes = readRequiredString(root.value, 'leaseExpiresAt');
  const createdRes = readRequiredString(root.value, 'createdAt');
  if (!idRes.ok || !leaseRes.ok || !createdRes.ok || idRes.value === undefined || leaseRes.value === undefined || createdRes.value === undefined) {
    return decodeFail<PublishingSession>('MISSING_REQUIRED_FIELD', 'id');
  }
  const rawWorkId = root.value['workId'];
  return decodeOk<PublishingSession>({
    id: idRes.value,
    state: readEnumWithUnknown<PublishingSessionState>(root.value, 'state', SESSION_STATES, 'unknown'),
    workId: typeof rawWorkId === 'string' && rawWorkId.length > 0 ? rawWorkId : null,
    leaseExpiresAt: leaseRes.value,
    createdAt: createdRes.value
  });
}

export function decodeDiscardedResult(rawJson: string): DecodeResult<boolean> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<boolean>(root.failureCategory ?? 'INVALID_JSON');
  }
  const discarded = readOptionalBoolean(root.value, 'discarded');
  if (discarded !== true) {
    return decodeFail<boolean>('MISSING_REQUIRED_FIELD', 'discarded');
  }
  return decodeOk<boolean>(true);
}

export function decodePublishingMediaItem(rawJson: string): DecodeResult<PublishingMediaItem> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingMediaItem>(root.failureCategory ?? 'INVALID_JSON');
  }
  const item = decodeMediaItemRecord(root.value);
  if (item === undefined) {
    return decodeFail<PublishingMediaItem>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<PublishingMediaItem>(item);
}

export function decodePublishingMediaItemProgress(rawJson: string): DecodeResult<PublishingMediaItemProgress> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingMediaItemProgress>(root.failureCategory ?? 'INVALID_JSON');
  }
  const itemRec = asRec(root.value['item']);
  const procRec = asRec(root.value['processing']);
  if (itemRec === undefined || procRec === undefined) {
    return decodeFail<PublishingMediaItemProgress>('MISSING_REQUIRED_FIELD', 'item');
  }
  const item = decodeMediaItemRecord(itemRec);
  if (item === undefined) {
    return decodeFail<PublishingMediaItemProgress>('MISSING_REQUIRED_FIELD', 'item.id');
  }
  const processing: PublishingMediaProcessingProgress = {
    previewStatus: readEnumWithUnknown<MediaProcessingStageStatus>(procRec, 'previewStatus', PROCESSING_STAGES, 'unknown'),
    highResolutionStatus: readEnumWithUnknown<MediaProcessingStageStatus>(procRec, 'highResolutionStatus', PROCESSING_STAGES, 'unknown'),
    completedRenditions: readOptionalNumber(procRec, 'completedRenditions') ?? 0
  };
  return decodeOk<PublishingMediaItemProgress>({ item, processing });
}

export function decodePublishingUploadResult(rawJson: string): DecodeResult<PublishingUploadResult> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingUploadResult>(root.failureCategory ?? 'INVALID_JSON');
  }
  const parsed = decodeUploadResultRecord(root.value);
  if (parsed === undefined) {
    return decodeFail<PublishingUploadResult>('MISSING_REQUIRED_FIELD', 'componentId');
  }
  return decodeOk<PublishingUploadResult>(parsed);
}

export function decodePublishingDirectUploadCapabilities(rawJson: string): DecodeResult<PublishingDirectUploadCapabilities> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingDirectUploadCapabilities>(root.failureCategory ?? 'INVALID_JSON');
  }
  const available = readOptionalBoolean(root.value, 'available');
  if (available === undefined) {
    return decodeFail<PublishingDirectUploadCapabilities>('MISSING_REQUIRED_FIELD', 'available');
  }
  return decodeOk<PublishingDirectUploadCapabilities>({
    available,
    preferredPartBytes: readOptionalNumber(root.value, 'preferredPartBytes')
  });
}

export function decodePublishingDirectUploadPartGrant(rawJson: string): DecodeResult<PublishingDirectUploadPartGrant> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingDirectUploadPartGrant>(root.failureCategory ?? 'INVALID_JSON');
  }
  const urlRes = readRequiredString(root.value, 'url');
  const expRes = readRequiredString(root.value, 'expiresAt');
  if (!urlRes.ok || !expRes.ok || urlRes.value === undefined || expRes.value === undefined) {
    return decodeFail<PublishingDirectUploadPartGrant>('MISSING_REQUIRED_FIELD', 'url');
  }
  return decodeOk<PublishingDirectUploadPartGrant>({ url: urlRes.value, expiresAt: expRes.value });
}

export function decodePublishingDirectUploadState(rawJson: string): DecodeResult<PublishingDirectUploadState> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishingDirectUploadState>(root.failureCategory ?? 'INVALID_JSON');
  }
  const status = readOptionalString(root.value, 'status');
  if (status === 'open') {
    const taskId = readOptionalString(root.value, 'taskId');
    const partBytes = readOptionalNumber(root.value, 'partBytes');
    const partCount = readOptionalNumber(root.value, 'partCount');
    if (taskId === undefined || partBytes === undefined || partCount === undefined) {
      return decodeFail<PublishingDirectUploadState>('MISSING_REQUIRED_FIELD', 'taskId');
    }
    const receivedParts: number[] = [];
    const rawParts = root.value['receivedParts'];
    if (Array.isArray(rawParts)) {
      for (let i = 0; i < rawParts.length; i++) {
        if (typeof rawParts[i] === 'number') {
          receivedParts.push(rawParts[i] as number);
        }
      }
    }
    return decodeOk<PublishingDirectUploadState>({ status: 'open', taskId, partBytes, partCount, receivedParts });
  }
  if (status === 'finalizing') {
    const taskId = readOptionalString(root.value, 'taskId');
    if (taskId === undefined) {
      return decodeFail<PublishingDirectUploadState>('MISSING_REQUIRED_FIELD', 'taskId');
    }
    return decodeOk<PublishingDirectUploadState>({ status: 'finalizing', taskId });
  }
  if (status === 'committed') {
    const resRec = asRec(root.value['result']);
    if (resRec === undefined) {
      return decodeFail<PublishingDirectUploadState>('MISSING_REQUIRED_FIELD', 'result');
    }
    const parsed = decodeUploadResultRecord(resRec);
    if (parsed === undefined) {
      return decodeFail<PublishingDirectUploadState>('MISSING_REQUIRED_FIELD', 'result.componentId');
    }
    return decodeOk<PublishingDirectUploadState>({ status: 'committed', result: parsed });
  }
  return decodeFail<PublishingDirectUploadState>('MISSING_REQUIRED_FIELD', 'status');
}

function decodeSubmissionReceiptRecord(rec: JsonRecord): WorkSubmissionReceipt | undefined {
  const state = readOptionalString(rec, 'state');
  const requestId = readOptionalString(rec, 'requestId');
  const workId = readOptionalString(rec, 'workId');
  const revisionId = readOptionalString(rec, 'revisionId');
  const submittedAt = readOptionalString(rec, 'submittedAt');
  if (state !== 'confirmed' || requestId === undefined || workId === undefined || revisionId === undefined || submittedAt === undefined) {
    return undefined;
  }
  return {
    state: 'confirmed',
    requestId,
    workId,
    revisionId,
    visibility: readEnumWithUnknown<WorkVisibility>(rec, 'visibility', WORK_VISIBILITIES, 'public'),
    submittedAt
  };
}

export function decodeWorkSubmissionReceipt(rawJson: string): DecodeResult<WorkSubmissionReceipt> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<WorkSubmissionReceipt>(root.failureCategory ?? 'INVALID_JSON');
  }
  const receipt = decodeSubmissionReceiptRecord(root.value);
  if (receipt === undefined) {
    return decodeFail<WorkSubmissionReceipt>('MISSING_REQUIRED_FIELD', 'workId');
  }
  return decodeOk<WorkSubmissionReceipt>(receipt);
}

export function decodeWorkSubmissionResult(rawJson: string): DecodeResult<WorkSubmissionResult> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<WorkSubmissionResult>(root.failureCategory ?? 'INVALID_JSON');
  }
  const state = readOptionalString(root.value, 'state');
  if (state === 'confirmed') {
    const receipt = decodeSubmissionReceiptRecord(root.value);
    if (receipt === undefined) {
      return decodeFail<WorkSubmissionResult>('MISSING_REQUIRED_FIELD', 'workId');
    }
    return decodeOk<WorkSubmissionResult>({ state: 'confirmed', receipt });
  }
  if (state === 'not_ready') {
    const itemKeys: string[] = [];
    const rawKeys = root.value['itemKeys'];
    if (Array.isArray(rawKeys)) {
      for (let i = 0; i < rawKeys.length; i++) {
        if (typeof rawKeys[i] === 'string') {
          itemKeys.push(rawKeys[i] as string);
        }
      }
    }
    const notReady: WorkSubmissionNotReady = { state: 'not_ready', itemKeys };
    return decodeOk<WorkSubmissionResult>({ state: 'not_ready', notReady });
  }
  return decodeFail<WorkSubmissionResult>('MISSING_REQUIRED_FIELD', 'state');
}

export function decodeEditableWork(rawJson: string): DecodeResult<EditableWork> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<EditableWork>(root.failureCategory ?? 'INVALID_JSON');
  }
  const workId = readOptionalString(root.value, 'workId');
  const revisionId = readOptionalString(root.value, 'revisionId');
  const contentRec = asRec(root.value['content']);
  if (workId === undefined || revisionId === undefined || contentRec === undefined) {
    return decodeFail<EditableWork>('MISSING_REQUIRED_FIELD', 'workId');
  }
  const rawFirst = root.value['firstPublishedAt'];
  const rawEdited = root.value['editedAt'];
  const rawDraftId = root.value['draftId'];
  return decodeOk<EditableWork>({
    workId,
    revisionId,
    content: decodeWorkDraftContentRecord(contentRec),
    mediaItems: decodeMediaItemList(root.value['mediaItems']),
    visibility: readEnumWithUnknown<WorkVisibility>(root.value, 'visibility', WORK_VISIBILITIES, 'public'),
    firstPublishedAt: typeof rawFirst === 'string' && rawFirst.length > 0 ? rawFirst : null,
    editedAt: typeof rawEdited === 'string' && rawEdited.length > 0 ? rawEdited : null,
    draftId: typeof rawDraftId === 'string' && rawDraftId.length > 0 ? rawDraftId : null,
    version: readOptionalNumber(root.value, 'version') ?? 0
  });
}

export function decodeWorkVisibilityResult(rawJson: string): DecodeResult<WorkVisibilityResult> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<WorkVisibilityResult>(root.failureCategory ?? 'INVALID_JSON');
  }
  const workId = readOptionalString(root.value, 'workId');
  if (workId === undefined) {
    return decodeFail<WorkVisibilityResult>('MISSING_REQUIRED_FIELD', 'workId');
  }
  return decodeOk<WorkVisibilityResult>({
    workId,
    visibility: readEnumWithUnknown<WorkVisibility>(root.value, 'visibility', WORK_VISIBILITIES, 'public')
  });
}

export function decodeWorkTimelineEntryResult(rawJson: string): DecodeResult<WorkTimelineEntryResult> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<WorkTimelineEntryResult>(root.failureCategory ?? 'INVALID_JSON');
  }
  const workId = readOptionalString(root.value, 'workId');
  if (workId === undefined) {
    return decodeFail<WorkTimelineEntryResult>('MISSING_REQUIRED_FIELD', 'workId');
  }
  const rawEntryId = root.value['entryId'];
  return decodeOk<WorkTimelineEntryResult>({
    workId,
    entryId: typeof rawEntryId === 'string' && rawEntryId.length > 0 ? rawEntryId : null,
    version: readOptionalNumber(root.value, 'version') ?? 0
  });
}
