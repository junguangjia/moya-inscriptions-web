import { WorkAuthorship, WorkVisibility } from './AuthProfileModels';
import { CommentMentionInput } from './CommunityInteractionModels';
import { normalizeLineBreaks } from '../validation/TextLimits';

export const PUBLISHING_DIRECT_UPLOAD_PART_BYTES: number = 8388608;
export const PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES: number = 1048576;
export const PUBLISHING_DIRECT_UPLOAD_MAX_PARTS: number = 512;
export const MEDIA_CROP_MINIMUM: number = 0.01;
export const MEDIA_FEED_CENTRE: number = 0.5;
export const WORK_ITEMS_CONFIGURABLE_MAXIMUM: number = 100;
export const WORK_ITEMS_HARD_MAXIMUM: number = 500;
export const X_UPLOAD_ATTEMPT_HEADER: string = 'x-upload-attempt';
export const PUBLISHING_DRAFT_CHANGED_CODE: string = 'draft_changed';
export const PUBLISHING_UPLOAD_ATTEMPT_CHANGED_CODE: string = 'upload_attempt_changed';

export type MediaItemKind = 'static' | 'live';
export type MediaQualityMode = 'standard' | 'original' | 'legacy';
export type MediaUploadQualityMode = 'standard' | 'original';
export type MediaItemState =
  | 'awaiting_upload'
  | 'processing'
  | 'ready'
  | 'failed'
  | 'cancelled'
  | 'purged'
  | 'unknown';
export type MediaComponentRole = 'still' | 'motion' | 'package';
export type MediaComponentState =
  | 'awaiting'
  | 'receiving'
  | 'received'
  | 'verified'
  | 'rejected'
  | 'cancelled'
  | 'unknown';
export type PublishingMediaMimeType =
  | 'image/jpeg'
  | 'image/png'
  | 'image/webp'
  | 'image/heic'
  | 'image/heif'
  | 'video/quicktime'
  | 'video/mp4';
export type MediaFailureCode =
  | 'unsupported_type'
  | 'decode_failed'
  | 'dimensions_exceeded'
  | 'duration_exceeded'
  | 'stream_layout_unsupported'
  | 'animated_image_unsupported'
  | 'pairing_mismatch'
  | 'size_mismatch'
  | 'processing_timeout'
  | 'processing_failed'
  | 'unknown';
export type MediaPairingMethod =
  | 'apple-content-identifier'
  | 'motion-photo-container'
  | 'none';
export type StandardComponentOutcome = 'optimized' | 'retained';
export type MediaProcessingProfile = 'standard-image-v1' | 'standard-live-v1';
export type PublishingDraftKind = 'new' | 'edit';
export type WorkSnapshotKind =
  | 'saved'
  | 'submitted'
  | 'published'
  | 'conflict'
  | 'restored'
  | 'legacy_draft'
  | 'unknown';
export type PublishingDeviceClass = 'phone' | 'tablet' | 'desktop';
export type PublishingSessionState =
  | 'active'
  | 'submitted'
  | 'discarded'
  | 'expired'
  | 'unknown';
export type MediaProcessingStageStatus =
  | 'waiting'
  | 'queued'
  | 'processing'
  | 'ready'
  | 'failed'
  | 'not_required'
  | 'unknown';

export type MediaRotation = 0 | 90 | 180 | 270;

export interface MediaCrop {
  readonly x: number;
  readonly y: number;
  readonly width: number;
  readonly height: number;
}

/**
 * Strict Backend `#341` publishing feed framing:
 * `{ fit: 'contain' }` MUST omit `y`; `{ fit: 'cover', y }` carries `y` in `[0, 1]`.
 */
export interface PublishingFeedFraming {
  readonly fit: 'contain' | 'cover';
  readonly y?: number;
}

export interface MediaEdit {
  readonly rotation: MediaRotation;
  readonly crop: MediaCrop | null;
  readonly feed?: PublishingFeedFraming;
}

export type WorkDraftItemOrigin = 'clipboard';

export interface WorkDraftItem {
  readonly key: string;
  readonly itemId: string | null;
  readonly kind: MediaItemKind;
  readonly qualityMode: MediaQualityMode;
  readonly edit: MediaEdit;
  readonly pendingLabel?: 'photo' | 'live';
  readonly origin?: WorkDraftItemOrigin;
}

/** Draft-only content (may carry optional `timelineEntryId` before submission). */
export interface WorkDraftContent {
  readonly mentions?: ReadonlyArray<CommentMentionInput>;
  readonly title: string;
  readonly body: string;
  readonly authorship: WorkAuthorship | null;
  readonly visibility: WorkVisibility;
  readonly items: ReadonlyArray<WorkDraftItem>;
  readonly coverKey: string | null;
  readonly coverCrop: MediaCrop | null;
  readonly timelineEntryId?: string;
}

/**
 * Strict submission content sent inside `WorkSubmissionCommand.content`.
 * `timelineEntryId` is strictly forbidden here and belongs on the top-level command.
 */
export interface WorkSubmissionContent {
  readonly mentions?: ReadonlyArray<CommentMentionInput>;
  readonly title: string;
  readonly body: string;
  readonly authorship: WorkAuthorship | null;
  readonly visibility: WorkVisibility;
  readonly items: ReadonlyArray<WorkDraftItem>;
  readonly coverKey: string | null;
  readonly coverCrop: MediaCrop | null;
}

export interface PublishingMediaComponent {
  readonly id: string;
  readonly role: MediaComponentRole;
  readonly state: MediaComponentState;
  readonly byteSize: number;
  readonly receivedBytes: number;
}

export interface MediaPresentation {
  readonly width: number;
  readonly height: number;
  readonly durationMs?: number;
  readonly hasAudio?: boolean;
}

export interface PublishingMediaSources {
  readonly thumbSrc: string;
  readonly displaySrc: string;
  readonly fullSrc?: string;
  readonly motionSrc?: string;
}

export interface PublishingMediaItem {
  readonly id: string;
  readonly kind: MediaItemKind;
  readonly qualityMode: MediaQualityMode;
  readonly state: MediaItemState;
  readonly failureCode: MediaFailureCode | null;
  readonly components: ReadonlyArray<PublishingMediaComponent>;
  readonly presentation: MediaPresentation | null;
  readonly media: PublishingMediaSources | null;
}

export interface PublishingMediaProcessingProgress {
  readonly previewStatus: MediaProcessingStageStatus;
  readonly highResolutionStatus: MediaProcessingStageStatus;
  readonly completedRenditions: number;
}

export interface PublishingMediaItemProgress {
  readonly item: PublishingMediaItem;
  readonly processing: PublishingMediaProcessingProgress;
}

export interface PublishingUploadResult {
  readonly componentId: string;
  readonly sha256: string;
  readonly receivedBytes: number;
  readonly item: PublishingMediaItem;
}

export interface PublishingDirectUploadCapabilities {
  readonly available: boolean;
  readonly preferredPartBytes?: number;
}

export interface StartPublishingDirectUploadCommand {
  readonly requestId: string;
  readonly preferredPartBytes?: number;
  readonly byteSize: number;
  readonly sha256: string;
}

export interface SignPublishingDirectUploadPartCommand {
  readonly taskId: string;
  readonly partNumber: number;
}

export interface CompletePublishingDirectUploadCommand {
  readonly taskId: string;
}

export interface PublishingDirectUploadPartGrant {
  readonly url: string;
  readonly expiresAt: string;
}

export type PublishingDirectUploadStatus = 'open' | 'finalizing' | 'committed' | 'unknown';

export interface PublishingDirectUploadState {
  readonly status: PublishingDirectUploadStatus;
  readonly taskId?: string;
  readonly partBytes?: number;
  readonly partCount?: number;
  readonly receivedParts?: ReadonlyArray<number>;
  readonly result?: PublishingUploadResult;
}

export interface PublishingHolder {
  readonly draftId?: string;
  readonly sessionId?: string;
}

export interface MediaComponentDeclaration {
  readonly role: MediaComponentRole;
  readonly byteSize: number;
  readonly contentType: PublishingMediaMimeType;
  readonly standardOutcome?: StandardComponentOutcome;
}

export interface MediaClientPairing {
  readonly method: MediaPairingMethod;
  readonly identifierSha256?: string;
  readonly stillTimeMs?: number;
}

export interface RegisterMediaItemCommand {
  readonly requestId: string;
  readonly holder: PublishingHolder;
  readonly purpose?: 'content' | 'feedback' | 'comment';
  readonly kind: MediaItemKind;
  readonly qualityMode: MediaUploadQualityMode;
  readonly processingProfile?: MediaProcessingProfile;
  readonly components: ReadonlyArray<MediaComponentDeclaration>;
  readonly clientPairing?: MediaClientPairing;
}

export interface ResetMediaComponentCommand {
  readonly requestId: string;
  readonly expectedAttempt?: string;
}

export interface PublishingDraftConflictDeviceSide {
  readonly content: WorkDraftContent;
  readonly baseRevision: number;
  readonly deviceClass: PublishingDeviceClass | null;
  readonly savedAt: string;
}

export interface PublishingDraftConflictAccountSide {
  readonly content: WorkDraftContent;
  readonly revision: number;
  readonly deviceClass: PublishingDeviceClass | null;
  readonly updatedAt: string;
}

export interface PublishingDraftConflict {
  readonly id: string;
  readonly device: PublishingDraftConflictDeviceSide;
  readonly account: PublishingDraftConflictAccountSide;
  readonly createdAt: string;
}

export interface PublishingDraft {
  readonly id: string;
  readonly kind: PublishingDraftKind;
  readonly workId: string | null;
  readonly baseRevisionId: string | null;
  readonly revision: number;
  readonly content: WorkDraftContent;
  readonly mediaItems: ReadonlyArray<PublishingMediaItem>;
  readonly conflict: PublishingDraftConflict | null;
  readonly deviceClass: PublishingDeviceClass | null;
  readonly createdAt: string;
  readonly updatedAt: string;
}

export interface PublishingOpenedEditDraft {
  readonly draft: PublishingDraft;
  readonly created: boolean;
}

export interface PublishingDraftSummary {
  readonly id: string;
  readonly kind: PublishingDraftKind;
  readonly workId: string | null;
  readonly title: string;
  readonly excerpt: string;
  readonly coverSrc: string | null;
  readonly itemCount: number;
  readonly missingLocalCount: number;
  readonly deviceClass: PublishingDeviceClass | null;
  readonly updatedAt: string;
}

export interface PublishingDraftPage {
  readonly items: ReadonlyArray<PublishingDraftSummary>;
  readonly total: number;
  readonly page: number;
  readonly pageSize: number;
  readonly totalPages: number;
}

export interface PublishingDraftSaveResult {
  readonly status: 'saved' | 'conflict';
  readonly draft: PublishingDraft;
  readonly conflict?: PublishingDraftConflict;
}

export interface PublishingDraftDeletionResult {
  readonly deleted: boolean;
  readonly snapshots: number;
  readonly conflictCopies: number;
  readonly mediaItems: number;
}

export interface PublishingSnapshot {
  readonly id: string;
  readonly kind: WorkSnapshotKind;
  readonly draftId: string | null;
  readonly workId: string | null;
  readonly sourceRevision: number | null;
  readonly pinned: boolean;
  readonly createdAt: string;
  readonly content: WorkDraftContent;
}

export interface PublishingSnapshotPage {
  readonly items: ReadonlyArray<PublishingSnapshot>;
  readonly total: number;
  readonly page: number;
  readonly pageSize: number;
  readonly totalPages: number;
}

export interface PublishingSession {
  readonly id: string;
  readonly state: PublishingSessionState;
  readonly workId: string | null;
  readonly leaseExpiresAt: string;
  readonly createdAt: string;
}

export interface WorkSubmissionCommand {
  readonly requestId: string;
  readonly holder: PublishingHolder;
  readonly content: WorkSubmissionContent;
  readonly baseRevisionId: string | null;
  readonly threadId?: string;
  readonly timelineEntryId?: string;
}

export interface WorkSubmissionReceipt {
  readonly state: 'confirmed';
  readonly requestId: string;
  readonly workId: string;
  readonly revisionId: string;
  readonly visibility: WorkVisibility;
  readonly submittedAt: string;
}

export interface WorkSubmissionNotReady {
  readonly state: 'not_ready';
  readonly itemKeys: ReadonlyArray<string>;
}

export interface WorkSubmissionResult {
  readonly state: 'confirmed' | 'not_ready';
  readonly receipt?: WorkSubmissionReceipt;
  readonly notReady?: WorkSubmissionNotReady;
}

export interface PublishingReadiness {
  readonly ready: boolean;
  readonly pendingItemKeys: ReadonlyArray<string>;
  readonly failedItemKeys: ReadonlyArray<string>;
  readonly editKeys: Record<string, string>;
}

export interface EditableWork {
  readonly workId: string;
  readonly revisionId: string;
  readonly content: WorkDraftContent;
  readonly mediaItems: ReadonlyArray<PublishingMediaItem>;
  readonly visibility: WorkVisibility;
  readonly firstPublishedAt: string | null;
  readonly editedAt: string | null;
  readonly draftId: string | null;
  readonly version: number;
}

export interface WorkVisibilityResult {
  readonly workId: string;
  readonly visibility: WorkVisibility;
}

export interface WorkTimelineEntryResult {
  readonly workId: string;
  readonly entryId: string | null;
  readonly version: number;
}

export interface PublishingLimits {
  readonly maxItems: number;
  readonly originalItemMaxBytes: number;
  readonly standardComponentMaxBytes: number;
  readonly titleMax: number;
  readonly bodyMax: number;
}

export const DEFAULT_PUBLISHING_LIMITS: PublishingLimits = {
  maxItems: 20,
  originalItemMaxBytes: 52428800,
  standardComponentMaxBytes: 10485760,
  titleMax: 200,
  bodyMax: 10000
};

/**
 * Enforces the Backend `#341` `MediaEdit.feed` canonicalization rule:
 * - Uncropped item (`crop === null`): default is `contain`, so `contain` MUST be omitted.
 * - Cropped item (`crop !== null`): default is centred `cover` (`y === 0.5`), so centred `cover` MUST be omitted.
 */
export function canonicalizeMediaEditFeed(
  crop: MediaCrop | null,
  explicitFeed: PublishingFeedFraming | undefined
): PublishingFeedFraming | undefined {
  if (explicitFeed === undefined) {
    return undefined;
  }
  if (crop === null && explicitFeed.fit === 'contain') {
    return undefined;
  }
  if (
    crop !== null &&
    explicitFeed.fit === 'cover' &&
    Math.abs((explicitFeed.y ?? MEDIA_FEED_CENTRE) - MEDIA_FEED_CENTRE) < 1e-6
  ) {
    return undefined;
  }
  if (explicitFeed.fit === 'cover') {
    const clampedY = Math.max(0, Math.min(1, explicitFeed.y ?? MEDIA_FEED_CENTRE));
    return { fit: 'cover', y: clampedY };
  }
  return { fit: 'contain' };
}

/**
 * Converts a `WorkDraftContent` or `WorkSubmissionContent` into a strict
 * `WorkSubmissionContent` by normalizing title/body, canonicalizing item
 * `feed` framing, and omitting draft-only `timelineEntryId`.
 */
export function buildSubmissionContentFromDraft(
  draft: WorkDraftContent | WorkSubmissionContent
): WorkSubmissionContent {
  const normalizedItems: WorkDraftItem[] = [];
  for (let i = 0; i < draft.items.length; i++) {
    const item = draft.items[i];
    const canonicalFeed = canonicalizeMediaEditFeed(item.edit.crop, item.edit.feed);
    const edit: MediaEdit = canonicalFeed !== undefined
      ? { rotation: item.edit.rotation, crop: item.edit.crop, feed: canonicalFeed }
      : { rotation: item.edit.rotation, crop: item.edit.crop };
    const nextItem: WorkDraftItem = {
      key: item.key,
      itemId: item.itemId,
      kind: item.kind,
      qualityMode: item.qualityMode,
      edit,
      pendingLabel: item.itemId === null ? item.pendingLabel : undefined,
      origin: item.origin
    };
    normalizedItems.push(nextItem);
  }
  return {
    mentions: draft.mentions !== undefined && draft.mentions.length > 0 ? draft.mentions : undefined,
    title: normalizeLineBreaks(draft.title).trim(),
    body: normalizeLineBreaks(draft.body).trim(),
    authorship: draft.authorship,
    visibility: draft.visibility === 'self' ? 'self' : 'public',
    items: normalizedItems,
    coverKey: draft.coverKey,
    coverCrop: draft.coverKey !== null ? draft.coverCrop : null
  };
}

const SHA256_K: ReadonlyArray<number> = [
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
];

function rotr32(x: number, n: number): number {
  return ((x >>> n) | (x << (32 - n))) >>> 0;
}

function toHex8(v: number): string {
  const s = (v >>> 0).toString(16);
  return '00000000'.slice(s.length) + s;
}

/**
 * Pure ArkTS RFC 6234 SHA-256 hex digest (lowercase 64-hex string).
 * Deterministic across device runtime and headless Hypium tests.
 */
export function computeSha256Hex(bytes: Uint8Array): string {
  const bitLenHi = Math.floor((bytes.length * 8) / 0x100000000);
  const bitLenLo = (bytes.length * 8) >>> 0;
  const paddedLen = Math.ceil((bytes.length + 9) / 64) * 64;
  const buf = new Uint8Array(paddedLen);
  buf.set(bytes, 0);
  buf[bytes.length] = 0x80;
  buf[paddedLen - 8] = (bitLenHi >>> 24) & 0xff;
  buf[paddedLen - 7] = (bitLenHi >>> 16) & 0xff;
  buf[paddedLen - 6] = (bitLenHi >>> 8) & 0xff;
  buf[paddedLen - 5] = bitLenHi & 0xff;
  buf[paddedLen - 4] = (bitLenLo >>> 24) & 0xff;
  buf[paddedLen - 3] = (bitLenLo >>> 16) & 0xff;
  buf[paddedLen - 2] = (bitLenLo >>> 8) & 0xff;
  buf[paddedLen - 1] = bitLenLo & 0xff;

  let h0 = 0x6a09e667;
  let h1 = 0xbb67ae85;
  let h2 = 0x3c6ef372;
  let h3 = 0xa54ff53a;
  let h4 = 0x510e527f;
  let h5 = 0x9b05688c;
  let h6 = 0x1f83d9ab;
  let h7 = 0x5be0cd19;
  const w = new Uint32Array(64);

  for (let offset = 0; offset < paddedLen; offset += 64) {
    for (let i = 0; i < 16; i++) {
      const idx = offset + i * 4;
      w[i] = ((buf[idx] << 24) | (buf[idx + 1] << 16) | (buf[idx + 2] << 8) | buf[idx + 3]) >>> 0;
    }
    for (let i = 16; i < 64; i++) {
      const s0 = (rotr32(w[i - 15], 7) ^ rotr32(w[i - 15], 18) ^ (w[i - 15] >>> 3)) >>> 0;
      const s1 = (rotr32(w[i - 2], 17) ^ rotr32(w[i - 2], 19) ^ (w[i - 2] >>> 10)) >>> 0;
      w[i] = (w[i - 16] + s0 + w[i - 7] + s1) >>> 0;
    }

    let a = h0;
    let b = h1;
    let c = h2;
    let d = h3;
    let e = h4;
    let f = h5;
    let g = h6;
    let h = h7;

    for (let i = 0; i < 64; i++) {
      const S1 = (rotr32(e, 6) ^ rotr32(e, 11) ^ rotr32(e, 25)) >>> 0;
      const ch = ((e & f) ^ ((~e) & g)) >>> 0;
      const temp1 = (h + S1 + ch + SHA256_K[i] + w[i]) >>> 0;
      const S0 = (rotr32(a, 2) ^ rotr32(a, 13) ^ rotr32(a, 22)) >>> 0;
      const maj = ((a & b) ^ (a & c) ^ (b & c)) >>> 0;
      const temp2 = (S0 + maj) >>> 0;

      h = g;
      g = f;
      f = e;
      e = (d + temp1) >>> 0;
      d = c;
      c = b;
      b = a;
      a = (temp1 + temp2) >>> 0;
    }

    h0 = (h0 + a) >>> 0;
    h1 = (h1 + b) >>> 0;
    h2 = (h2 + c) >>> 0;
    h3 = (h3 + d) >>> 0;
    h4 = (h4 + e) >>> 0;
    h5 = (h5 + f) >>> 0;
    h6 = (h6 + g) >>> 0;
    h7 = (h7 + h) >>> 0;
  }

  return toHex8(h0) + toHex8(h1) + toHex8(h2) + toHex8(h3) + toHex8(h4) + toHex8(h5) + toHex8(h6) + toHex8(h7);
}
