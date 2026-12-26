import {
  CommentMentionInput,
  DEFAULT_PUBLISHING_LIMITS,
  MediaClientPairing,
  MediaComponentDeclaration,
  MediaItemKind,
  MediaQualityMode,
  MediaUploadQualityMode,
  MentionCandidate,
  PUBLISHING_DRAFT_CHANGED_CODE,
  PublishingDeviceClass,
  PublishingDraft,
  PublishingDraftConflict,
  PublishingDraftSummary,
  PublishingHolder,
  PublishingLimits,
  PublishingMediaItem,
  PublishingMediaMimeType,
  PublishingReadiness,
  PublishingSession,
  PublishingSnapshot,
  WorkAuthorship,
  WorkAuthorshipKind,
  WorkDraftContent,
  WorkDraftItem,
  WorkDraftItemOrigin,
  WorkSubmissionReceipt,
  WorkVisibility,
  buildSubmissionContentFromDraft,
  generateRequestUuid,
  normalizeLineBreaks,
  validateMentionQuery,
  validateWorkBody,
  validateWorkTitle
} from '@artvenn/core-model';
import {
  CommunityInteractionClient,
  PublishingClient
} from '@artvenn/core-network';
import { PublishingRecoveryStore } from '@artvenn/core-storage';
import {
  DEFAULT_PHOTO_EDIT_RECIPE,
  PhotoEditRecipe,
  PhotoEditStore,
  PhotoRgbaFrame,
  buildAppleLivePhotoPairing,
  detectMotionPhotoContainer,
  exportStandardImageV1,
  hasPixelLevelEdits,
  toBackendMediaEdit
} from '@artvenn/photo-edit';
import { ResumableUploadCoordinator } from '../upload/ResumableUploadCoordinator';

export type ComposerUploadState = 'local' | 'uploading' | 'processing' | 'ready' | 'failed';

export interface ComposerPhotoEntry {
  readonly key: string;
  readonly itemId: string | null;
  readonly kind: MediaItemKind;
  readonly qualityMode: MediaQualityMode;
  readonly previewUri: string;
  readonly sourceFrame: PhotoRgbaFrame;
  readonly rawStillBytes: Uint8Array | undefined;
  readonly rawStillMime: PublishingMediaMimeType;
  readonly rawMotionBytes: Uint8Array | undefined;
  readonly rawMotionMime: PublishingMediaMimeType | undefined;
  readonly rawContainerBytes?: Uint8Array;
  readonly clientPairing: MediaClientPairing | undefined;
  readonly recipe: PhotoEditRecipe;
  readonly uploadState: ComposerUploadState;
  readonly uploadProgress: number; // 0..100
  readonly errorMessage: string;
  readonly serverItem: PublishingMediaItem | undefined;
  readonly origin: WorkDraftItemOrigin | undefined;
}

export const THREAD_MAX_STATIC_ITEMS: number = 3;

/**
 * Single-page Xuan-paper Work Composer controller (H4):
 * - Contextual entry (new, Thread participation, Timeline attachment, draft resume, edit work).
 * - Inline RTL photo strip with PhotoEdit studio, Standard vs Original quality mode,
 *   Motion Photo & Apple Live Photo import, 1 MiB resumable direct upload + lost-answer recovery.
 * - Draft save / snapshot history / conflict resolution (`device` vs `account`) / no-save session mode.
 * - Single seal-stamp confirmation with idempotent `submitWork` + lost-answer receipt recovery.
 */
@ObservedV2
export class ComposerStore {
  @Trace currentAccountId: string = '';
  @Trace limits: PublishingLimits = DEFAULT_PUBLISHING_LIMITS;
  @Trace directUploadAvailable: boolean = false;
  @Trace deviceClass: PublishingDeviceClass = 'phone';

  // Holder & contextual entry
  @Trace noSaveMode: boolean = false;
  @Trace activeDraftId: string = '';
  @Trace activeDraftRevision: number = 0;
  @Trace activeSession: PublishingSession | undefined = undefined;
  @Trace editWorkId: string = '';
  @Trace editBaseRevisionId: string | null = null;
  @Trace editDraftCreatedByUs: boolean = false;
  @Trace contextThreadId: string = '';
  @Trace contextThreadTitle: string = '';
  @Trace contextTimelineEntryId: string = '';
  @Trace contextTimelineEntryTitle: string = '';

  // Editable work fields
  @Trace titleInput: string = '';
  @Trace bodyInput: string = '';
  @Trace authorshipKind: WorkAuthorshipKind | 'none' = 'none';
  @Trace referenceTitleInput: string = '';
  @Trace originalAuthorInput: string = '';
  @Trace sourceNoteInput: string = '';
  @Trace visibility: WorkVisibility = 'public';
  @Trace photos: ComposerPhotoEntry[] = [];
  @Trace selectedPhotoKey: string = '';
  @Trace coverKey: string = '';
  @Trace attachedMentions: CommentMentionInput[] = [];

  // Mention search
  @Trace mentionQuery: string = '';
  @Trace mentionCandidates: MentionCandidate[] = [];

  // Drafts, history & conflicts
  @Trace drafts: PublishingDraftSummary[] = [];
  @Trace snapshots: PublishingSnapshot[] = [];
  @Trace activeConflict: PublishingDraftConflict | undefined = undefined;
  @Trace draftPickerOpen: boolean = false;
  @Trace historySheetOpen: boolean = false;
  @Trace conflictSheetOpen: boolean = false;

  // Sub-studios & seal-stamp confirmation
  @Trace photoEditOpen: boolean = false;
  @Trace sealConfirmOpen: boolean = false;
  @Trace sealStamped: boolean = false;
  @Trace readiness: PublishingReadiness | undefined = undefined;
  @Trace lastReceipt: WorkSubmissionReceipt | undefined = undefined;

  @Trace dirty: boolean = false;
  @Trace busy: boolean = false;
  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  readonly photoEditStore: PhotoEditStore = new PhotoEditStore();
  private pendingSubmissionRequestId: string | undefined = undefined;
  private itemKeyCounter: number = 0;
  private readonly publishClient: PublishingClient;
  private readonly interactionClient: CommunityInteractionClient;
  private readonly recoveryStore: PublishingRecoveryStore;
  private readonly uploader: ResumableUploadCoordinator;

  constructor(
    publishClient: PublishingClient,
    interactionClient: CommunityInteractionClient,
    recoveryStore: PublishingRecoveryStore
  ) {
    this.publishClient = publishClient;
    this.interactionClient = interactionClient;
    this.recoveryStore = recoveryStore;
    this.uploader = new ResumableUploadCoordinator(publishClient, recoveryStore);
  }

  private resetFields(): void {
    this.activeDraftId = '';
    this.activeDraftRevision = 0;
    this.activeSession = undefined;
    this.editWorkId = '';
    this.editBaseRevisionId = null;
    this.editDraftCreatedByUs = false;
    this.contextThreadId = '';
    this.contextThreadTitle = '';
    this.contextTimelineEntryId = '';
    this.contextTimelineEntryTitle = '';
    this.titleInput = '';
    this.bodyInput = '';
    this.authorshipKind = 'none';
    this.referenceTitleInput = '';
    this.originalAuthorInput = '';
    this.sourceNoteInput = '';
    this.visibility = 'public';
    this.photos = [];
    this.selectedPhotoKey = '';
    this.coverKey = '';
    this.attachedMentions = [];
    this.mentionQuery = '';
    this.mentionCandidates = [];
    this.activeConflict = undefined;
    this.draftPickerOpen = false;
    this.historySheetOpen = false;
    this.conflictSheetOpen = false;
    this.photoEditOpen = false;
    this.sealConfirmOpen = false;
    this.sealStamped = false;
    this.readiness = undefined;
    this.lastReceipt = undefined;
    this.pendingSubmissionRequestId = undefined;
    this.dirty = false;
    this.errorMessage = '';
    this.statusMessage = '';
  }

  async openNew(accountId: string, noSaveMode: boolean = false): Promise<void> {
    this.resetFields();
    this.currentAccountId = accountId;
    this.noSaveMode = noSaveMode;
    await this.loadCapabilitiesAndLimits();
  }

  async openForThread(accountId: string, threadId: string, threadTitle: string): Promise<void> {
    this.resetFields();
    this.currentAccountId = accountId;
    this.noSaveMode = false;
    this.contextThreadId = threadId;
    this.contextThreadTitle = threadTitle;
    await this.loadCapabilitiesAndLimits();
  }

  async openForTimelineEntry(accountId: string, entryId: string, entryTitle: string): Promise<void> {
    this.resetFields();
    this.currentAccountId = accountId;
    this.noSaveMode = false;
    this.contextTimelineEntryId = entryId;
    this.contextTimelineEntryTitle = entryTitle;
    await this.loadCapabilitiesAndLimits();
  }

  async loadCapabilitiesAndLimits(): Promise<void> {
    const limRes = await this.publishClient.readPublishingLimits();
    if (limRes.ok && limRes.data !== undefined) {
      this.limits = limRes.data;
    }
    const capRes = await this.publishClient.getPublishingDirectUploadCapabilities();
    if (capRes.ok && capRes.data !== undefined) {
      this.directUploadAvailable = capRes.data.available;
    }
  }

  // ---- Photo Selection, RTL Strip & PhotoEdit Studio ----

  private nextKey(): string {
    this.itemKeyCounter += 1;
    return `item_${Date.now().toString(36)}_${this.itemKeyCounter}`;
  }

  effectiveMaxItems(): number {
    if (this.contextThreadId.length > 0) {
      return Math.min(this.limits.maxItems, THREAD_MAX_STATIC_ITEMS);
    }
    return this.limits.maxItems;
  }

  addStaticPhoto(
    frame: PhotoRgbaFrame,
    rawBytes?: Uint8Array,
    mime: PublishingMediaMimeType = 'image/jpeg',
    origin?: WorkDraftItemOrigin
  ): ComposerPhotoEntry | undefined {
    const maxItems = this.effectiveMaxItems();
    if (this.photos.length >= maxItems) {
      this.errorMessage = this.contextThreadId.length > 0
        ? `参与话题最多附带 ${THREAD_MAX_STATIC_ITEMS} 张静态图片。`
        : `单件作品最多附带 ${maxItems} 张图片。`;
      return undefined;
    }

    // Auto-detect Google / HarmonyOS Motion Photo container unless restricted to static Thread
    let kind: MediaItemKind = 'static';
    let stillBytes = rawBytes;
    let motionBytes: Uint8Array | undefined = undefined;
    let motionMime: PublishingMediaMimeType | undefined = undefined;
    let containerBytes: Uint8Array | undefined = undefined;
    let pairing: MediaClientPairing | undefined = undefined;

    if (rawBytes !== undefined && mime === 'image/jpeg' && this.contextThreadId.length === 0) {
      const detected = detectMotionPhotoContainer(rawBytes);
      if (detected.isMotionPhoto && detected.motionBytes !== undefined && detected.pairing !== undefined) {
        kind = 'live';
        stillBytes = detected.stillBytes;
        motionBytes = detected.motionBytes;
        motionMime = 'video/mp4';
        containerBytes = rawBytes;
        pairing = detected.pairing;
      }
    }

    const key = this.nextKey();
    const entry: ComposerPhotoEntry = {
      key,
      itemId: null,
      kind,
      qualityMode: 'standard',
      previewUri: frame.sourceUri,
      sourceFrame: frame,
      rawStillBytes: stillBytes,
      rawStillMime: mime,
      rawMotionBytes: motionBytes,
      rawMotionMime: motionMime,
      rawContainerBytes: containerBytes,
      clientPairing: pairing,
      recipe: DEFAULT_PHOTO_EDIT_RECIPE,
      uploadState: 'local',
      uploadProgress: 0,
      errorMessage: '',
      serverItem: undefined,
      origin
    };

    const next = this.photos.slice();
    next.push(entry);
    this.photos = next;
    this.selectedPhotoKey = key;
    if (this.coverKey.length === 0) {
      this.coverKey = key;
    }
    this.dirty = true;
    this.errorMessage = '';
    return entry;
  }

  addAppleLivePhoto(
    frame: PhotoRgbaFrame,
    stillBytes: Uint8Array,
    stillMime: PublishingMediaMimeType,
    motionBytes: Uint8Array,
    motionMime: PublishingMediaMimeType,
    stillContentId: string,
    motionContentId: string,
    stillTimeMs: number = 0
  ): ComposerPhotoEntry | undefined {
    if (this.contextThreadId.length > 0) {
      this.errorMessage = '参与话题仅支持静态图片（最多 3 张）。';
      return undefined;
    }
    if (this.photos.length >= this.effectiveMaxItems()) {
      this.errorMessage = `单件作品最多附带 ${this.effectiveMaxItems()} 张图片。`;
      return undefined;
    }
    const pairRes = buildAppleLivePhotoPairing(stillContentId, motionContentId, motionMime, stillTimeMs);
    if (!pairRes.ok || pairRes.pairing === undefined) {
      this.errorMessage = pairRes.errorMessage;
      return undefined;
    }
    const key = this.nextKey();
    const entry: ComposerPhotoEntry = {
      key,
      itemId: null,
      kind: 'live',
      qualityMode: motionMime === 'video/quicktime' ? 'original' : 'standard',
      previewUri: frame.sourceUri,
      sourceFrame: frame,
      rawStillBytes: stillBytes,
      rawStillMime: stillMime,
      rawMotionBytes: motionBytes,
      rawMotionMime: motionMime,
      rawContainerBytes: undefined,
      clientPairing: pairRes.pairing,
      recipe: DEFAULT_PHOTO_EDIT_RECIPE,
      uploadState: 'local',
      uploadProgress: 0,
      errorMessage: '',
      serverItem: undefined,
      origin: undefined
    };
    const next = this.photos.slice();
    next.push(entry);
    this.photos = next;
    this.selectedPhotoKey = key;
    if (this.coverKey.length === 0) {
      this.coverKey = key;
    }
    this.dirty = true;
    this.errorMessage = '';
    return entry;
  }

  movePhoto(index: number, delta: number): void {
    const target = index + delta;
    if (index < 0 || index >= this.photos.length || target < 0 || target >= this.photos.length) {
      return;
    }
    const next = this.photos.slice();
    const moved = next[index];
    next[index] = next[target];
    next[target] = moved;
    this.photos = next;
    this.dirty = true;
  }

  async removePhoto(key: string): Promise<void> {
    const found = this.photos.find(p => p.key === key);
    if (found !== undefined && found.itemId !== null && found.itemId.length > 0) {
      await this.publishClient.cancelMediaItem(found.itemId, generateRequestUuid());
    }
    const next = this.photos.filter(p => p.key !== key);
    this.photos = next;
    if (this.coverKey === key) {
      this.coverKey = next.length > 0 ? next[0].key : '';
    }
    if (this.selectedPhotoKey === key) {
      this.selectedPhotoKey = next.length > 0 ? next[0].key : '';
    }
    this.dirty = true;
  }

  setCoverPhoto(key: string): void {
    if (this.photos.some(p => p.key === key)) {
      this.coverKey = key;
      this.dirty = true;
    }
  }

  /** Allows switching between Standard & Original quality independent of direct upload availability. */
  setPhotoQualityMode(key: string, mode: MediaUploadQualityMode): void {
    const target = this.photos.find(p => p.key === key);
    if (target === undefined || target.qualityMode === 'legacy') {
      return;
    }
    if (mode === 'standard' && target.kind === 'live' && target.rawMotionMime === 'video/quicktime') {
      this.errorMessage = 'MOV 实况照片需保持「原图」模式上传。';
      return;
    }
    this.errorMessage = '';
    this.photos = this.photos.map((p: ComposerPhotoEntry): ComposerPhotoEntry => {
      if (p.key !== key) {
        return p;
      }
      return {
        key: p.key,
        itemId: null, // Re-register with the chosen quality mode before upload
        kind: p.kind,
        qualityMode: mode,
        previewUri: p.previewUri,
        sourceFrame: p.sourceFrame,
        rawStillBytes: p.rawStillBytes,
        rawStillMime: p.rawStillMime,
        rawMotionBytes: p.rawMotionBytes,
        rawMotionMime: p.rawMotionMime,
        rawContainerBytes: p.rawContainerBytes,
        clientPairing: p.clientPairing,
        recipe: p.recipe,
        uploadState: 'local',
        uploadProgress: 0,
        errorMessage: '',
        serverItem: undefined,
        origin: p.origin
      };
    });
    this.dirty = true;
  }

  openPhotoEditor(key: string, coverMode: boolean = false): void {
    const found = this.photos.find(p => p.key === key);
    if (found === undefined) {
      return;
    }
    this.selectedPhotoKey = key;
    this.photoEditStore.openForItem(key, found.sourceFrame, found.recipe, coverMode);
    this.photoEditOpen = true;
  }

  applyPhotoEditRecipe(key: string, recipe: PhotoEditRecipe): void {
    this.photos = this.photos.map((p: ComposerPhotoEntry): ComposerPhotoEntry => {
      if (p.key !== key) {
        return p;
      }
      const needsReupload = (hasPixelLevelEdits(recipe) || hasPixelLevelEdits(p.recipe)) && p.qualityMode === 'standard' && p.itemId !== null;
      return {
        key: p.key,
        itemId: needsReupload ? null : p.itemId,
        kind: p.kind,
        qualityMode: p.qualityMode,
        previewUri: p.previewUri,
        sourceFrame: p.sourceFrame,
        rawStillBytes: p.rawStillBytes,
        rawStillMime: p.rawStillMime,
        rawMotionBytes: p.rawMotionBytes,
        rawMotionMime: p.rawMotionMime,
        rawContainerBytes: p.rawContainerBytes,
        clientPairing: p.clientPairing,
        recipe,
        uploadState: needsReupload ? 'local' : p.uploadState,
        uploadProgress: needsReupload ? 0 : p.uploadProgress,
        errorMessage: '',
        serverItem: needsReupload ? undefined : p.serverItem,
        origin: p.origin
      };
    });
    this.photoEditOpen = false;
    this.dirty = true;
  }

  // ---- Mentions ----

  async searchMentions(rawQuery: string): Promise<void> {
    this.mentionQuery = rawQuery;
    const check = validateMentionQuery(rawQuery);
    if (!check.valid) {
      this.mentionCandidates = [];
      return;
    }
    const res = await this.interactionClient.lookupMentionPeople(check.normalized);
    this.mentionCandidates = res.ok && res.data !== undefined ? res.data.slice() : [];
  }

  insertMention(candidate: MentionCandidate): boolean {
    for (let i = 0; i < this.attachedMentions.length; i++) {
      if (this.attachedMentions[i].userId === candidate.id) {
        this.mentionCandidates = [];
        this.mentionQuery = '';
        return false;
      }
    }
    let base = this.bodyInput;
    if (this.mentionQuery.length > 0 && base.endsWith(`@${this.mentionQuery}`)) {
      base = base.slice(0, base.length - (this.mentionQuery.length + 1));
    } else if (base.endsWith('@')) {
      base = base.slice(0, base.length - 1);
    }
    const start = base.length;
    this.bodyInput = `${base}@${candidate.handle} `;
    const end = start + candidate.handle.length + 1;
    const next = this.attachedMentions.slice();
    next.push({ userId: candidate.id, handle: candidate.handle, start, end });
    this.attachedMentions = next;
    this.mentionCandidates = [];
    this.mentionQuery = '';
    this.dirty = true;
    return true;
  }

  private resolveValidatedBodyMentions(trimmedBody: string): CommentMentionInput[] {
    const resolved: CommentMentionInput[] = [];
    const seen: Set<string> = new Set<string>();
    let cursor = 0;
    for (let i = 0; i < this.attachedMentions.length && resolved.length < 20; i++) {
      const m = this.attachedMentions[i];
      if (seen.has(m.userId)) {
        continue;
      }
      const needle = `@${m.handle}`;
      const idx = trimmedBody.indexOf(needle, cursor);
      if (idx < 0) {
        continue;
      }
      seen.add(m.userId);
      resolved.push({ userId: m.userId, handle: m.handle, start: idx, end: idx + needle.length });
      cursor = idx + needle.length;
    }
    return resolved;
  }

  // ---- Draft Content Serialization & Holder Management ----

  private buildCurrentAuthorship(): WorkAuthorship | null {
    if (this.authorshipKind === 'none') {
      return null;
    }
    if (this.authorshipKind === 'original') {
      return {
        kind: 'original',
        referenceTitle: undefined,
        originalAuthor: undefined,
        sourceNote: undefined
      };
    }
    return {
      kind: this.authorshipKind,
      referenceTitle: this.referenceTitleInput.trim().length > 0 ? this.referenceTitleInput.trim() : undefined,
      originalAuthor: this.originalAuthorInput.trim().length > 0 ? this.originalAuthorInput.trim() : undefined,
      sourceNote: this.sourceNoteInput.trim().length > 0 ? this.sourceNoteInput.trim() : undefined
    };
  }

  buildDraftContent(): WorkDraftContent {
    const draftItems: WorkDraftItem[] = [];
    for (let i = 0; i < this.photos.length; i++) {
      const p = this.photos[i];
      const bakedPixels = p.qualityMode === 'standard' && hasPixelLevelEdits(p.recipe);
      const item: WorkDraftItem = {
        key: p.key,
        itemId: p.itemId,
        kind: p.kind,
        qualityMode: p.qualityMode,
        edit: toBackendMediaEdit(p.recipe, bakedPixels),
        pendingLabel: p.itemId === null ? (p.kind === 'live' ? 'live' : 'photo') : undefined,
        origin: p.origin
      };
      draftItems.push(item);
    }
    const trimmedBody = normalizeLineBreaks(this.bodyInput).trim();
    const mentions = this.resolveValidatedBodyMentions(trimmedBody);
    const coverEntry = this.photos.find(p => p.key === this.coverKey);
    const coverKey: string | null = coverEntry !== undefined ? coverEntry.key : (draftItems.length > 0 ? draftItems[0].key : null);
    const coverCrop = coverEntry !== undefined ? coverEntry.recipe.coverCrop : null;
    const content: WorkDraftContent = {
      mentions: mentions.length > 0 ? mentions : undefined,
      title: this.titleInput,
      body: this.bodyInput,
      authorship: this.buildCurrentAuthorship(),
      visibility: this.visibility,
      items: draftItems,
      coverKey,
      coverCrop,
      timelineEntryId: this.contextTimelineEntryId.length > 0 ? this.contextTimelineEntryId : undefined
    };
    return content;
  }

  async ensureHolder(): Promise<PublishingHolder | undefined> {
    if (this.noSaveMode) {
      if (this.activeSession === undefined) {
        const res = await this.publishClient.createPublishingSession(
          generateRequestUuid(),
          this.editWorkId.length > 0 ? this.editWorkId : null
        );
        if (!res.ok || res.data === undefined) {
          this.errorMessage = res.errorMessage ?? '无法建立临时上传会话。';
          return undefined;
        }
        this.activeSession = res.data;
      }
      return { sessionId: this.activeSession.id };
    }

    if (this.activeDraftId.length === 0) {
      const content = this.buildDraftContent();
      const createRes = await this.publishClient.createPublishingDraft(
        generateRequestUuid(),
        content,
        this.deviceClass
      );
      if (!createRes.ok || createRes.data === undefined) {
        this.errorMessage = createRes.errorMessage ?? '无法创建作品草稿。';
        return undefined;
      }
      this.activeDraftId = createRes.data.id;
      this.activeDraftRevision = createRes.data.revision;
    }
    return { draftId: this.activeDraftId };
  }

  async renewActiveSessionHeartbeat(): Promise<boolean> {
    if (this.activeSession === undefined) {
      return false;
    }
    const res = await this.publishClient.renewPublishingSession(this.activeSession.id);
    if (res.ok && res.data !== undefined) {
      this.activeSession = res.data;
      return true;
    }
    return false;
  }

  async discardActiveSession(): Promise<boolean> {
    if (this.activeSession === undefined) {
      return true;
    }
    const res = await this.publishClient.discardPublishingSession(this.activeSession.id, generateRequestUuid());
    if (res.ok && res.data === true) {
      this.activeSession = undefined;
      return true;
    }
    return false;
  }

  // ---- Uploading Media Components ----

  private updatePhotoEntry(key: string, updater: (prev: ComposerPhotoEntry) => ComposerPhotoEntry): void {
    this.photos = this.photos.map((p: ComposerPhotoEntry): ComposerPhotoEntry => (p.key === key ? updater(p) : p));
  }

  async uploadPhoto(key: string): Promise<boolean> {
    const entry = this.photos.find(p => p.key === key);
    if (entry === undefined) {
      return false;
    }
    if (entry.qualityMode === 'legacy') {
      return entry.itemId !== null;
    }
    const holder = await this.ensureHolder();
    if (holder === undefined) {
      return false;
    }

    this.updatePhotoEntry(key, (p: ComposerPhotoEntry): ComposerPhotoEntry => ({
      key: p.key,
      itemId: p.itemId,
      kind: p.kind,
      qualityMode: p.qualityMode,
      previewUri: p.previewUri,
      sourceFrame: p.sourceFrame,
      rawStillBytes: p.rawStillBytes,
      rawStillMime: p.rawStillMime,
      rawMotionBytes: p.rawMotionBytes,
      rawMotionMime: p.rawMotionMime,
      rawContainerBytes: p.rawContainerBytes,
      clientPairing: p.clientPairing,
      recipe: p.recipe,
      uploadState: 'uploading',
      uploadProgress: 5,
      errorMessage: '',
      serverItem: p.serverItem,
      origin: p.origin
    }));

    // Prepare still bytes according to Standard (`standard-image-v1`) vs Original mode
    let stillBytesToSend: Uint8Array;
    let stillMimeToSend: PublishingMediaMimeType = entry.rawStillMime;
    let stillOutcome: 'optimized' | 'retained' | undefined = undefined;

    if (entry.qualityMode === 'standard') {
      const stdRes = exportStandardImageV1(
        entry.sourceFrame,
        entry.recipe,
        entry.rawStillBytes,
        entry.rawStillMime,
        this.limits.standardComponentMaxBytes
      );
      if (!stdRes.ok || stdRes.pngBytes === undefined) {
        this.markPhotoFailed(key, stdRes.errorMessage);
        return false;
      }
      stillBytesToSend = stdRes.pngBytes;
      stillMimeToSend = stdRes.standardOutcome === 'retained' ? entry.rawStillMime : 'image/png';
      stillOutcome = stdRes.standardOutcome;
    } else {
      if (entry.rawStillBytes !== undefined && entry.rawStillBytes.byteLength > 0) {
        stillBytesToSend = entry.rawStillBytes;
      } else {
        const fallbackRes = exportStandardImageV1(entry.sourceFrame, DEFAULT_PHOTO_EDIT_RECIPE);
        if (!fallbackRes.ok || fallbackRes.pngBytes === undefined) {
          this.markPhotoFailed(key, '无法读取原图数据。');
          return false;
        }
        stillBytesToSend = fallbackRes.pngBytes;
        stillMimeToSend = 'image/png';
      }
      if (stillBytesToSend.byteLength > this.limits.originalItemMaxBytes) {
        this.markPhotoFailed(key, '原图文件超出服务器大小限制，请切换为标清模式。');
        return false;
      }
    }

    const isOriginalMotionContainer =
      entry.kind === 'live' &&
      entry.qualityMode === 'original' &&
      entry.clientPairing?.method === 'motion-photo-container' &&
      entry.rawContainerBytes !== undefined &&
      entry.rawContainerBytes.byteLength > 0;

    // Reuse an already-registered `awaiting_upload` server item & componentId on retry
    // so ResumableUploadCoordinator matches its saved checkpoint and skips uploaded parts!
    let serverItem: PublishingMediaItem;
    if (entry.itemId !== null && entry.serverItem !== undefined && entry.serverItem.state === 'awaiting_upload') {
      serverItem = entry.serverItem;
    } else {
      let declarations: MediaComponentDeclaration[];
      if (isOriginalMotionContainer && entry.rawContainerBytes !== undefined) {
        if (entry.rawContainerBytes.byteLength > this.limits.originalItemMaxBytes) {
          this.markPhotoFailed(key, '原图实况容器超出服务器大小限制，请切换为标清模式。');
          return false;
        }
        declarations = [
          {
            role: 'package',
            byteSize: entry.rawContainerBytes.byteLength,
            contentType: entry.rawStillMime
          }
        ];
      } else {
        declarations = [
          {
            role: 'still',
            byteSize: stillBytesToSend.byteLength,
            contentType: stillMimeToSend,
            standardOutcome: entry.qualityMode === 'standard' ? stillOutcome : undefined
          }
        ];
        if (entry.kind === 'live' && entry.rawMotionBytes !== undefined && entry.rawMotionMime !== undefined) {
          declarations.push({
            role: 'motion',
            byteSize: entry.rawMotionBytes.byteLength,
            contentType: entry.qualityMode === 'standard' ? 'video/mp4' : entry.rawMotionMime,
            standardOutcome: entry.qualityMode === 'standard' ? 'optimized' : undefined
          });
        }
      }

      const regRes = await this.publishClient.registerMediaItem({
        requestId: generateRequestUuid(),
        holder,
        kind: entry.kind,
        qualityMode: entry.qualityMode,
        processingProfile: entry.qualityMode === 'standard'
          ? (entry.kind === 'live' ? 'standard-live-v1' : 'standard-image-v1')
          : undefined,
        components: declarations,
        clientPairing: entry.clientPairing
      });
      if (!regRes.ok || regRes.data === undefined) {
        this.markPhotoFailed(key, regRes.errorMessage ?? '登记媒体失败。');
        return false;
      }
      serverItem = regRes.data;
    }

    if (isOriginalMotionContainer && entry.rawContainerBytes !== undefined) {
      const pkgComp = serverItem.components.find(c => c.role === 'package');
      if (pkgComp === undefined) {
        this.markPhotoFailed(key, '服务器未返回实况容器上传组件。');
        return false;
      }
      // Backend direct-upload eligibility strictly permits static Original `still` images only, never `package`.
      const pkgRes = await this.uploader.uploadComponentBytes(
        this.currentAccountId,
        key,
        serverItem.id,
        pkgComp.id,
        'package',
        entry.rawContainerBytes,
        false
      );
      if (!pkgRes.ok) {
        this.markPhotoFailed(key, pkgRes.errorMessage, serverItem.id, serverItem);
        return false;
      }
      const doneItem = pkgRes.item ?? serverItem;
      const doneState: ComposerUploadState = doneItem.state === 'ready' ? 'ready' : (doneItem.state === 'failed' ? 'failed' : 'processing');
      this.updatePhotoEntry(key, (p: ComposerPhotoEntry): ComposerPhotoEntry => ({
        key: p.key,
        itemId: doneItem.id,
        kind: p.kind,
        qualityMode: p.qualityMode,
        previewUri: p.previewUri,
        sourceFrame: p.sourceFrame,
        rawStillBytes: p.rawStillBytes,
        rawStillMime: p.rawStillMime,
        rawMotionBytes: p.rawMotionBytes,
        rawMotionMime: p.rawMotionMime,
        rawContainerBytes: p.rawContainerBytes,
        clientPairing: p.clientPairing,
        recipe: p.recipe,
        uploadState: doneState,
        uploadProgress: doneState === 'ready' ? 100 : 95,
        errorMessage: doneState === 'failed' ? '媒体处理失败，可点击重试。' : '',
        serverItem: doneItem,
        origin: p.origin
      }));
      return doneState !== 'failed';
    }

    const stillComp = serverItem.components.find(c => c.role === 'still');
    if (stillComp === undefined) {
      this.markPhotoFailed(key, '服务器未返回静图上传组件。');
      return false;
    }

    // Backend direct upload strictly requires: kind==='static' && qualityMode==='original' && role==='still' && image/*
    const eligibleForDirectMultipart =
      entry.kind === 'static' &&
      entry.qualityMode === 'original' &&
      stillMimeToSend.startsWith('image/');

    let latestServerItem = serverItem;
    if (stillComp.state !== 'verified' && stillComp.state !== 'received') {
      const stillOutcomeRes = await this.uploader.uploadComponentBytes(
        this.currentAccountId,
        key,
        serverItem.id,
        stillComp.id,
        'still',
        stillBytesToSend,
        eligibleForDirectMultipart,
        (evt) => {
          const pct = Math.min(90, Math.max(10, Math.round((evt.uploadedBytes / Math.max(1, evt.totalBytes)) * 90)));
          this.updatePhotoEntry(key, (p: ComposerPhotoEntry): ComposerPhotoEntry => ({
            key: p.key,
            itemId: serverItem.id,
            kind: p.kind,
            qualityMode: p.qualityMode,
            previewUri: p.previewUri,
            sourceFrame: p.sourceFrame,
            rawStillBytes: p.rawStillBytes,
            rawStillMime: p.rawStillMime,
            rawMotionBytes: p.rawMotionBytes,
            rawMotionMime: p.rawMotionMime,
            rawContainerBytes: p.rawContainerBytes,
            clientPairing: p.clientPairing,
            recipe: p.recipe,
            uploadState: 'uploading',
            uploadProgress: pct,
            errorMessage: '',
            serverItem: p.serverItem,
            origin: p.origin
          }));
        }
      );
      if (!stillOutcomeRes.ok) {
        this.markPhotoFailed(key, stillOutcomeRes.errorMessage, serverItem.id, serverItem);
        return false;
      }
      latestServerItem = stillOutcomeRes.item ?? serverItem;
    }

    // Upload motion component for paired Live Photos (never eligible for direct multipart upload)
    if (entry.kind === 'live' && entry.rawMotionBytes !== undefined) {
      const motionComp = serverItem.components.find(c => c.role === 'motion');
      if (motionComp !== undefined) {
        const motionRes = await this.uploader.uploadComponentBytes(
          this.currentAccountId,
          key,
          serverItem.id,
          motionComp.id,
          'motion',
          entry.rawMotionBytes,
          false
        );
        if (!motionRes.ok) {
          this.markPhotoFailed(key, motionRes.errorMessage, serverItem.id, latestServerItem);
          return false;
        }
        latestServerItem = motionRes.item ?? latestServerItem;
      }
    }

    const finalState: ComposerUploadState = latestServerItem.state === 'ready'
      ? 'ready'
      : (latestServerItem.state === 'failed' ? 'failed' : 'processing');

    this.updatePhotoEntry(key, (p: ComposerPhotoEntry): ComposerPhotoEntry => ({
      key: p.key,
      itemId: latestServerItem.id,
      kind: p.kind,
      qualityMode: p.qualityMode,
      previewUri: p.previewUri,
      sourceFrame: p.sourceFrame,
      rawStillBytes: p.rawStillBytes,
      rawStillMime: p.rawStillMime,
      rawMotionBytes: p.rawMotionBytes,
      rawMotionMime: p.rawMotionMime,
      rawContainerBytes: p.rawContainerBytes,
      clientPairing: p.clientPairing,
      recipe: p.recipe,
      uploadState: finalState,
      uploadProgress: finalState === 'ready' ? 100 : 95,
      errorMessage: finalState === 'failed' ? '媒体处理失败，可点击重试。' : '',
      serverItem: latestServerItem,
      origin: p.origin
    }));
    return finalState !== 'failed';
  }

  private markPhotoFailed(
    key: string,
    msg: string,
    itemId?: string,
    serverItem?: PublishingMediaItem
  ): void {
    this.updatePhotoEntry(key, (p: ComposerPhotoEntry): ComposerPhotoEntry => ({
      key: p.key,
      itemId: itemId ?? p.itemId,
      kind: p.kind,
      qualityMode: p.qualityMode,
      previewUri: p.previewUri,
      sourceFrame: p.sourceFrame,
      rawStillBytes: p.rawStillBytes,
      rawStillMime: p.rawStillMime,
      rawMotionBytes: p.rawMotionBytes,
      rawMotionMime: p.rawMotionMime,
      rawContainerBytes: p.rawContainerBytes,
      clientPairing: p.clientPairing,
      recipe: p.recipe,
      uploadState: 'failed',
      uploadProgress: 0,
      errorMessage: msg,
      serverItem: serverItem ?? p.serverItem,
      origin: p.origin
    }));
  }

  async refreshPhotoProgress(key: string): Promise<boolean> {
    const entry = this.photos.find(p => p.key === key);
    if (entry === undefined || entry.itemId === null) {
      return false;
    }
    const res = await this.publishClient.readMediaItemProgress(entry.itemId);
    if (!res.ok || res.data === undefined) {
      return false;
    }
    const item = res.data.item;
    const nextState: ComposerUploadState = item.state === 'ready'
      ? 'ready'
      : (item.state === 'failed' ? 'failed' : 'processing');
    this.updatePhotoEntry(key, (p: ComposerPhotoEntry): ComposerPhotoEntry => ({
      key: p.key,
      itemId: item.id,
      kind: p.kind,
      qualityMode: p.qualityMode,
      previewUri: p.previewUri,
      sourceFrame: p.sourceFrame,
      rawStillBytes: p.rawStillBytes,
      rawStillMime: p.rawStillMime,
      rawMotionBytes: p.rawMotionBytes,
      rawMotionMime: p.rawMotionMime,
      rawContainerBytes: p.rawContainerBytes,
      clientPairing: p.clientPairing,
      recipe: p.recipe,
      uploadState: nextState,
      uploadProgress: nextState === 'ready' ? 100 : 95,
      errorMessage: nextState === 'failed' ? '图片处理失败，请重试。' : '',
      serverItem: item,
      origin: p.origin
    }));
    return true;
  }

  async retryPhoto(key: string): Promise<boolean> {
    const entry = this.photos.find(p => p.key === key);
    if (entry === undefined) {
      return false;
    }
    if (entry.itemId !== null && entry.serverItem?.state === 'failed') {
      const retryRes = await this.publishClient.retryMediaItemProcessing(entry.itemId, generateRequestUuid());
      if (retryRes.ok && retryRes.data !== undefined) {
        const updatedItem = retryRes.data.item;
        const st: ComposerUploadState = updatedItem.state === 'ready' ? 'ready' : 'processing';
        this.updatePhotoEntry(key, (p: ComposerPhotoEntry): ComposerPhotoEntry => ({
          key: p.key,
          itemId: updatedItem.id,
          kind: p.kind,
          qualityMode: p.qualityMode,
          previewUri: p.previewUri,
          sourceFrame: p.sourceFrame,
          rawStillBytes: p.rawStillBytes,
          rawStillMime: p.rawStillMime,
          rawMotionBytes: p.rawMotionBytes,
          rawMotionMime: p.rawMotionMime,
          rawContainerBytes: p.rawContainerBytes,
          clientPairing: p.clientPairing,
          recipe: p.recipe,
          uploadState: st,
          uploadProgress: st === 'ready' ? 100 : 95,
          errorMessage: '',
          serverItem: updatedItem,
          origin: p.origin
        }));
        return true;
      }
    }
    return this.uploadPhoto(key);
  }

  // ---- Draft Lifecycle: Save, Snapshot, History, Conflict, Delete ----

  async loadDrafts(page: number = 1): Promise<boolean> {
    const res = await this.publishClient.listPublishingDrafts(page, 20);
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法载入草稿箱。';
      return false;
    }
    this.drafts = res.data.items.slice();
    return true;
  }

  private hydratePhotosFromServerContent(
    content: WorkDraftContent,
    mediaItems: ReadonlyArray<PublishingMediaItem>
  ): void {
    const byId: Map<string, PublishingMediaItem> = new Map<string, PublishingMediaItem>();
    for (let i = 0; i < mediaItems.length; i++) {
      byId.set(mediaItems[i].id, mediaItems[i]);
    }
    const hydrated: ComposerPhotoEntry[] = [];
    for (let i = 0; i < content.items.length; i++) {
      const it = content.items[i];
      const serverItem = it.itemId !== null ? byId.get(it.itemId) : undefined;
      const rotationTurns = (it.edit.rotation === 90 ? 1 : (it.edit.rotation === 180 ? 2 : (it.edit.rotation === 270 ? 3 : 0))) as 0 | 1 | 2 | 3;
      const isCover = content.coverKey === it.key;
      const recipe: PhotoEditRecipe = {
        rotationQuarterTurns: rotationTurns,
        straightenDeg: 0,
        crop: it.edit.crop,
        aspectPreset: 'free',
        perspective: DEFAULT_PHOTO_EDIT_RECIPE.perspective,
        light: DEFAULT_PHOTO_EDIT_RECIPE.light,
        look: 'original',
        feedFraming: it.edit.feed,
        coverCrop: isCover ? content.coverCrop : null
      };
      const st: ComposerUploadState = serverItem !== undefined
        ? (serverItem.state === 'ready' ? 'ready' : (serverItem.state === 'failed' ? 'failed' : 'processing'))
        : (it.itemId !== null ? 'ready' : 'local');
      const w = serverItem?.presentation?.width ?? 64;
      const h = serverItem?.presentation?.height ?? 64;
      hydrated.push({
        key: it.key,
        itemId: it.itemId,
        kind: it.kind,
        qualityMode: it.qualityMode,
        previewUri: serverItem?.media?.thumbSrc ?? serverItem?.media?.displaySrc ?? '',
        sourceFrame: { width: w, height: h, rgba: new Uint8Array(4), sourceUri: serverItem?.media?.thumbSrc ?? '' },
        rawStillBytes: undefined,
        rawStillMime: 'image/jpeg',
        rawMotionBytes: undefined,
        rawMotionMime: undefined,
        rawContainerBytes: undefined,
        clientPairing: undefined,
        recipe,
        uploadState: st,
        uploadProgress: st === 'ready' ? 100 : (st === 'processing' ? 95 : 0),
        errorMessage: st === 'failed' ? '媒体处理失败，请重试或移除。' : '',
        serverItem,
        origin: it.origin
      });
    }
    this.photos = hydrated;
    this.selectedPhotoKey = hydrated.length > 0 ? hydrated[0].key : '';
  }

  private hydrateFromDraft(draft: PublishingDraft): void {
    this.activeDraftId = draft.id;
    this.activeDraftRevision = draft.revision;
    this.editWorkId = draft.workId ?? '';
    this.editBaseRevisionId = draft.baseRevisionId;
    this.titleInput = draft.content.title;
    this.bodyInput = draft.content.body;
    this.visibility = draft.content.visibility;
    this.contextTimelineEntryId = draft.content.timelineEntryId ?? '';
    this.coverKey = draft.content.coverKey ?? '';
    this.attachedMentions = draft.content.mentions !== undefined ? draft.content.mentions.slice() : [];
    if (draft.content.authorship === null) {
      this.authorshipKind = 'none';
      this.referenceTitleInput = '';
      this.originalAuthorInput = '';
      this.sourceNoteInput = '';
    } else {
      this.authorshipKind = draft.content.authorship.kind;
      this.referenceTitleInput = draft.content.authorship.referenceTitle ?? '';
      this.originalAuthorInput = draft.content.authorship.originalAuthor ?? '';
      this.sourceNoteInput = draft.content.authorship.sourceNote ?? '';
    }
    this.hydratePhotosFromServerContent(draft.content, draft.mediaItems);
    this.activeConflict = draft.conflict ?? undefined;
    if (this.activeConflict !== undefined) {
      this.conflictSheetOpen = true;
    }
    this.dirty = false;
  }

  async openDraft(accountId: string, draftId: string): Promise<boolean> {
    this.currentAccountId = accountId;
    this.busy = true;
    const res = await this.publishClient.readPublishingDraft(draftId);
    this.busy = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法打开草稿。';
      return false;
    }
    this.hydrateFromDraft(res.data);
    this.draftPickerOpen = false;
    return true;
  }

  async saveDraft(createSnapshotNow: boolean = false): Promise<boolean> {
    if (this.noSaveMode) {
      this.statusMessage = '当前为无草稿快速发布模式。';
      return false;
    }
    const content = this.buildDraftContent();
    this.busy = true;
    this.errorMessage = '';

    if (this.activeDraftId.length === 0) {
      const createRes = await this.publishClient.createPublishingDraft(
        generateRequestUuid(),
        content,
        this.deviceClass
      );
      this.busy = false;
      if (!createRes.ok || createRes.data === undefined) {
        this.errorMessage = createRes.errorMessage ?? '保存草稿失败。';
        return false;
      }
      this.activeDraftId = createRes.data.id;
      this.activeDraftRevision = createRes.data.revision;
      this.dirty = false;
      this.statusMessage = '已保存至草稿箱。';
      this.persistLocalComposerRecovery();
      return true;
    }

    const res = createSnapshotNow
      ? await this.publishClient.savePublishingDraftNow(this.activeDraftId, this.activeDraftRevision, content, this.deviceClass)
      : await this.publishClient.savePublishingDraft(this.activeDraftId, this.activeDraftRevision, content, this.deviceClass);
    this.busy = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '保存草稿失败。';
      return false;
    }
    if (res.data.status === 'conflict') {
      this.activeDraftRevision = res.data.draft.revision;
      this.activeConflict = res.data.conflict ?? res.data.draft.conflict ?? undefined;
      this.conflictSheetOpen = true;
      this.statusMessage = '检测到其他设备较新草稿，请选择保留版本。';
      return false;
    }
    this.activeDraftRevision = res.data.draft.revision;
    this.activeConflict = undefined;
    this.dirty = false;
    this.statusMessage = createSnapshotNow ? '已创建历史快照。' : '草稿已保存。';
    this.persistLocalComposerRecovery();
    return true;
  }

  async resolveConflict(choice: 'device' | 'account'): Promise<boolean> {
    if (this.activeDraftId.length === 0 || this.activeConflict === undefined) {
      return false;
    }
    this.busy = true;
    const res = await this.publishClient.resolvePublishingConflict(
      this.activeDraftId,
      generateRequestUuid(),
      this.activeConflict.id,
      choice
    );
    this.busy = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '解决草稿冲突失败。';
      return false;
    }
    this.hydrateFromDraft(res.data);
    this.conflictSheetOpen = false;
    this.statusMessage = choice === 'device' ? '已保留本机版本。' : '已采用云端版本。';
    return true;
  }

  async loadDraftHistory(): Promise<boolean> {
    if (this.activeDraftId.length === 0) {
      return false;
    }
    const res = await this.publishClient.readPublishingDraftHistory(this.activeDraftId, 1, 20);
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法载入草稿历史。';
      return false;
    }
    this.snapshots = res.data.items.slice();
    return true;
  }

  async restoreSnapshot(snapshotId: string): Promise<boolean> {
    if (this.activeDraftId.length === 0) {
      return false;
    }
    this.busy = true;
    const res = await this.publishClient.restorePublishingSnapshot(
      this.activeDraftId,
      generateRequestUuid(),
      snapshotId
    );
    this.busy = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '恢复历史快照失败。';
      return false;
    }
    this.hydrateFromDraft(res.data);
    this.historySheetOpen = false;
    this.statusMessage = '已恢复至所选历史快照。';
    return true;
  }

  async deleteDraft(draftId: string, expectedRevision?: number): Promise<boolean> {
    const res = await this.publishClient.deletePublishingDraft(
      draftId,
      generateRequestUuid(),
      expectedRevision
    );
    if (!res.ok || res.data === undefined) {
      if (res.statusCode === 409 || res.errorMessage?.includes(PUBLISHING_DRAFT_CHANGED_CODE)) {
        this.errorMessage = '该草稿已在其他设备更新或存在未解决冲突，请重新打开核对后再删除。';
      } else {
        this.errorMessage = res.errorMessage ?? '删除草稿失败。';
      }
      return false;
    }
    if (this.activeDraftId === draftId) {
      this.activeDraftId = '';
      this.activeDraftRevision = 0;
    }
    this.drafts = this.drafts.filter(d => d.id !== draftId);
    this.statusMessage = '草稿已删除。';
    return true;
  }

  // ---- Readiness, Seal-Stamp Confirmation & Idempotent Submission ----

  async prepareSubmissionConfirmation(): Promise<boolean> {
    this.errorMessage = '';
    const titleCheck = validateWorkTitle(this.titleInput);
    if (!titleCheck.valid || titleCheck.normalized.length === 0) {
      this.errorMessage = titleCheck.reason === 'LINE_BREAK_NOT_ALLOWED'
        ? '作品标题必须为单行，请去除换行符。'
        : '请填写作品标题（最多 200 字）。';
      return false;
    }
    const bodyCheck = validateWorkBody(this.bodyInput);
    if (!bodyCheck.valid) {
      this.errorMessage = '作品正文超长或包含不支持的字符。';
      return false;
    }
    if (this.photos.length === 0) {
      this.errorMessage = '请至少选择一张作品图片。';
      return false;
    }
    if (this.contextThreadId.length > 0 && this.photos.length > THREAD_MAX_STATIC_ITEMS) {
      this.errorMessage = `参与话题最多附带 ${THREAD_MAX_STATIC_ITEMS} 张静态图片。`;
      return false;
    }

    const holder = await this.ensureHolder();
    if (holder === undefined) {
      return false;
    }

    // Upload any still-local photos first
    for (let i = 0; i < this.photos.length; i++) {
      if (this.photos[i].itemId === null || this.photos[i].uploadState === 'local') {
        const upOk = await this.uploadPhoto(this.photos[i].key);
        if (!upOk) {
          this.errorMessage = '有图片尚未上传成功，请重试后再发布。';
          return false;
        }
      }
    }

    const draftContent = this.buildDraftContent();
    const readyRes = holder.draftId !== undefined
      ? await this.publishClient.checkPublishingDraftReadiness(holder.draftId, draftContent)
      : await this.publishClient.checkPublishingSessionReadiness(holder.sessionId ?? '', draftContent);

    if (!readyRes.ok || readyRes.data === undefined) {
      this.errorMessage = readyRes.errorMessage ?? '无法校验作品就绪状态。';
      return false;
    }
    this.readiness = readyRes.data;
    if (!readyRes.data.ready) {
      this.errorMessage = readyRes.data.failedItemKeys.length > 0
        ? '部分图片处理失败，请重试或移除后再发布。'
        : '部分图片仍在云端生成高清版本，请稍候片刻再发布。';
      return false;
    }

    this.sealStamped = false;
    this.sealConfirmOpen = true;
    return true;
  }

  /**
   * Executes idempotent work submission (`POST /v1/community/publishing/submissions`)
   * with persistent `pendingSubmissionRequestId` so uncertain network errors can
   * recover the exact receipt via `readWorkSubmissionReceipt` without duplicate works.
   */
  async confirmAndStampPublish(): Promise<boolean> {
    const holder = await this.ensureHolder();
    if (holder === undefined) {
      return false;
    }
    if (this.pendingSubmissionRequestId === undefined) {
      this.pendingSubmissionRequestId = generateRequestUuid();
      this.persistLocalComposerRecovery();
    }

    const draftContent = this.buildDraftContent();
    const submissionContent = buildSubmissionContentFromDraft(draftContent);
    this.busy = true;
    this.errorMessage = '';
    const res = await this.publishClient.submitWork({
      requestId: this.pendingSubmissionRequestId,
      holder,
      content: submissionContent,
      baseRevisionId: this.editBaseRevisionId,
      threadId: this.editWorkId.length === 0 && this.contextThreadId.length > 0 ? this.contextThreadId : undefined,
      timelineEntryId: this.editWorkId.length === 0 && this.contextTimelineEntryId.length > 0 ? this.contextTimelineEntryId : undefined
    });
    this.busy = false;

    if (!res.ok || res.data === undefined) {
      if (res.isNetworkError) {
        // Attempt immediate lost-answer receipt recovery before surfacing uncertain state!
        const recovered = await this.recoverLostSubmissionReceipt();
        if (recovered) {
          return true;
        }
        this.errorMessage = '网络波动，未收到发布回执。已保留本次提交标识，请点击「核对发布状态」避免重复发布。';
      } else {
        this.errorMessage = res.errorMessage ?? '发布失败，请检查内容后重试。';
      }
      return false;
    }

    if (res.data.state === 'not_ready') {
      this.sealConfirmOpen = false;
      this.errorMessage = '仍有图片尚未就绪，请等待处理完成后再落款发布。';
      return false;
    }

    this.lastReceipt = res.data.receipt;
    this.sealStamped = true;
    this.pendingSubmissionRequestId = undefined;
    this.dirty = false;
    this.recoveryStore.clearComposerRecovery(this.currentAccountId);
    this.statusMessage = '已落款用印，作品发布成功。';
    return true;
  }

  async recoverLostSubmissionReceipt(): Promise<boolean> {
    if (this.pendingSubmissionRequestId === undefined || this.pendingSubmissionRequestId.length === 0) {
      return false;
    }
    const recRes = await this.publishClient.readWorkSubmissionReceipt(this.pendingSubmissionRequestId);
    if (recRes.ok && recRes.data !== undefined && recRes.data.state === 'confirmed') {
      this.lastReceipt = recRes.data;
      this.sealStamped = true;
      this.pendingSubmissionRequestId = undefined;
      this.dirty = false;
      this.recoveryStore.clearComposerRecovery(this.currentAccountId);
      this.statusMessage = '已找回发布回执，作品已成功发布。';
      return true;
    }
    return false;
  }

  hasPendingLostSubmission(): boolean {
    return this.pendingSubmissionRequestId !== undefined && this.pendingSubmissionRequestId.length > 0;
  }

  // ---- Authored Work Edit, Visibility, Timeline Entry & Permanent Delete ----

  async openForEditingWork(accountId: string, workId: string, useDraft: boolean = true): Promise<boolean> {
    await this.openNew(accountId, !useDraft);
    this.busy = true;
    if (useDraft) {
      const opened = await this.publishClient.openWorkEditDraft(workId, generateRequestUuid(), this.deviceClass);
      this.busy = false;
      if (!opened.ok || opened.data === undefined) {
        this.errorMessage = opened.errorMessage ?? '无法打开作品编辑草稿。';
        return false;
      }
      this.hydrateFromDraft(opened.data.draft);
      this.editDraftCreatedByUs = opened.data.created;
      return true;
    }

    const editable = await this.publishClient.readEditableWork(workId);
    this.busy = false;
    if (!editable.ok || editable.data === undefined) {
      this.errorMessage = editable.errorMessage ?? '无法载入可编辑作品。';
      return false;
    }
    this.editWorkId = editable.data.workId;
    this.editBaseRevisionId = editable.data.revisionId;
    this.titleInput = editable.data.content.title;
    this.bodyInput = editable.data.content.body;
    this.visibility = editable.data.visibility;
    this.coverKey = editable.data.content.coverKey ?? '';
    this.attachedMentions = editable.data.content.mentions !== undefined ? editable.data.content.mentions.slice() : [];
    if (editable.data.content.authorship === null) {
      this.authorshipKind = 'none';
      this.referenceTitleInput = '';
      this.originalAuthorInput = '';
      this.sourceNoteInput = '';
    } else {
      this.authorshipKind = editable.data.content.authorship.kind;
      this.referenceTitleInput = editable.data.content.authorship.referenceTitle ?? '';
      this.originalAuthorInput = editable.data.content.authorship.originalAuthor ?? '';
      this.sourceNoteInput = editable.data.content.authorship.sourceNote ?? '';
    }
    this.hydratePhotosFromServerContent(editable.data.content, editable.data.mediaItems);
    this.dirty = false;
    return true;
  }

  /**
   * When leaving an untouched edit draft, ONLY deletes that draft if THIS
   * client created it (`editDraftCreatedByUs === true`) — never removes an
   * existing edit draft created on another device!
   */
  async leaveComposerCleanly(): Promise<void> {
    if (!this.dirty && this.editDraftCreatedByUs && this.activeDraftId.length > 0) {
      await this.deleteDraft(this.activeDraftId, this.activeDraftRevision);
    }
    if (this.noSaveMode && this.activeSession !== undefined) {
      await this.discardActiveSession();
    }
  }

  async changeWorkVisibility(workId: string, visibility: WorkVisibility): Promise<boolean> {
    const res = await this.publishClient.setWorkVisibility(workId, generateRequestUuid(), visibility);
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '切换可见范围失败。';
      return false;
    }
    this.visibility = res.data.visibility;
    this.statusMessage = res.data.visibility === 'public' ? '已设为公开可见。' : '已设为仅自己可见。';
    return true;
  }

  async changeWorkTimelineEntry(workId: string, entryId: string | null): Promise<boolean> {
    const res = await this.publishClient.setWorkTimelineEntry(workId, generateRequestUuid(), entryId);
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '更新作品时间轴关联失败。';
      return false;
    }
    this.contextTimelineEntryId = res.data.entryId ?? '';
    this.statusMessage = res.data.entryId !== null ? '已关联至时间轴节点。' : '已移出时间轴节点。';
    return true;
  }

  async permanentlyDeleteWork(workId: string): Promise<boolean> {
    const res = await this.publishClient.deleteOwnWorkPermanently(workId, generateRequestUuid());
    if (!res.ok || res.data !== true) {
      this.errorMessage = res.errorMessage ?? '永久删除作品失败。';
      return false;
    }
    this.statusMessage = '作品已永久删除。';
    return true;
  }

  private persistLocalComposerRecovery(): void {
    if (this.currentAccountId.length === 0) {
      return;
    }
    this.recoveryStore.saveComposerRecovery({
      accountId: this.currentAccountId,
      draftId: this.activeDraftId.length > 0 ? this.activeDraftId : undefined,
      sessionId: this.activeSession?.id,
      editWorkId: this.editWorkId.length > 0 ? this.editWorkId : undefined,
      editDraftCreatedByUs: this.editDraftCreatedByUs,
      threadId: this.contextThreadId.length > 0 ? this.contextThreadId : undefined,
      timelineEntryId: this.contextTimelineEntryId.length > 0 ? this.contextTimelineEntryId : undefined,
      pendingSubmissionRequestId: this.pendingSubmissionRequestId,
      title: this.titleInput,
      body: this.bodyInput,
      updatedAtMs: Date.now()
    });
  }
}
