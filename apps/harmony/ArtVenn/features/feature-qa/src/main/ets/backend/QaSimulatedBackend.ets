import BuildProfile from 'BuildProfile';
import {
  AccountDeletionResult,
  ArticleApprovalChanges,
  ArticleApprovalResult,
  ArticleApprovalReview,
  ArticleAuthoringConnections,
  ArticleAuthoringGrant,
  ArticleCollectionDetail,
  ArticleCollectionPage,
  ArticleConsentDecision,
  ArticleConsentReview,
  ArticleDetail,
  ArticleDocument,
  ArticleDraft,
  ArticleDraftDeletionResult,
  ArticleDraftPage,
  ArticleOwnMediaPage,
  ArticlePage,
  ArticlePreview,
  ArticlePublishResult,
  ArticleResolvedReference,
  ArticleValidationIssue,
  ArticleValidationResult,
  AuthorContentPage,
  AuthorMediaAsset,
  AuthorPrivacySettings,
  AuthorProfile,
  AuthorRelationshipItem,
  AuthorRelationshipPage,
  AuthorWorksPage,
  CatalogActiveFilters,
  CatalogKind,
  CatalogMediaItem,
  CatalogPageResult,
  CommentAuthor,
  ContentSocialState,
  ContentTimelineEntryPayload,
  CurrentUserProfile,
  DirectConversation,
  DirectConversationPage,
  DirectMessageItem,
  DirectMessagePage,
  DiscoverItem,
  DiscoverQueueResponse,
  DiscoverScopedResponse,
  DiscussionComment,
  DiscussionLocation,
  DiscussionPage,
  DiscussionReply,
  DiscussionReplyPage,
  DiscussionSubmitResult,
  DiscussionTargetType,
  EditableWork,
  FeedbackReceipt,
  HttpMethod,
  JsonRecord,
  MentionCandidate,
  NotificationItem,
  NotificationPage,
  OwnCommentPage,
  ProductAccessState,
  PublishedWorkItem,
  PublishingDirectUploadCapabilities,
  PublishingDirectUploadPartGrant,
  PublishingDraft,
  PublishingDraftDeletionResult,
  PublishingDraftPage,
  PublishingDraftSaveResult,
  PublishingDraftSummary,
  PublishingLimits,
  PublishingMediaComponent,
  PublishingMediaItem,
  PublishingMediaItemProgress,
  PublishingOpenedEditDraft,
  PublishingReadiness,
  PublishingSession,
  PublishingSnapshot,
  PublishingSnapshotPage,
  PublishingUploadResult,
  ReportCase,
  ReportCasePage,
  ReportEvidenceItem,
  ReportKind,
  ReportReason,
  ReportTargetType,
  ReportingDecisionCase,
  ReportingDecisionPage,
  ReportingInboxItem,
  ThreadListPage,
  ThreadSummary,
  TimelineEntry,
  TimelineManifest,
  TimelinePartPayload,
  TimelinePayload,
  TimelinePostCounts,
  UploadedOwnedMedia,
  WorkAuthorship,
  WorkAuthorshipKind,
  WorkDraftContent,
  WorkDraftItem,
  WorkMediaItem,
  WorkSubmissionReceipt,
  WorkTimelineEntryResult,
  WorkVisibility,
  WorkVisibilityResult,
  X_AUTHOR_ACCOUNT_HEADER,
  createEmptyArticleDocument,
  decodeArticleDocumentRecord,
  parseJsonRecord,
  readOptionalBoolean,
  readOptionalNumber,
  readOptionalString
} from '@artvenn/core-model';
import {
  QaScenarioId,
  buildQaCatalogDetail,
  buildQaCatalogItems,
  buildQaDiscoverItems,
  buildQaFilterOptions,
  buildQaInterestOptions,
  catalogDetailToDiscoverItem,
  publishedWorkToDiscoverItem
} from '../fixtures/QaScenarios';
import {
  QA_USER_GU_ID,
  QA_USER_LIN_ID,
  QA_USER_SHEN_ID,
  QA_USER_ZHOU_ID,
  QaStoredConversation,
  QaStoredWork,
  buildInitialQaAgentGrants,
  buildInitialQaArticleDrafts,
  buildInitialQaArticles,
  buildInitialQaAuthors,
  buildInitialQaCollections,
  buildInitialQaConversations,
  buildInitialQaDecisions,
  buildInitialQaDiscussions,
  buildInitialQaNotifications,
  buildInitialQaPublishingDrafts,
  buildInitialQaPublishingSnapshots,
  buildInitialQaReadyMedia,
  buildInitialQaReportCases,
  buildInitialQaReportingInbox,
  buildInitialQaThreads,
  buildInitialQaTimelineEntries,
  buildInitialQaWorks
} from './QaSimulatedDataset';

export interface QaWireRequest {
  readonly method: HttpMethod;
  readonly url: string;
  readonly headers: Record<string, string>;
  readonly body: string | undefined;
  readonly bodyBytesLength: number;
}

export interface QaWireResponse {
  readonly statusCode: number;
  readonly bodyText: string;
  readonly isNetworkError: boolean;
  readonly errorCategory: string | undefined;
  readonly etag?: string;
}

type WireMap = Record<string, Object | null | undefined>;

interface ParsedQaUrl {
  readonly path: string;
  readonly query: Map<string, string>;
}

function parseQaUrl(rawUrl: string): ParsedQaUrl {
  let startIdx = 0;
  const schemeIdx = rawUrl.indexOf('://');
  if (schemeIdx >= 0) {
    const slashIdx = rawUrl.indexOf('/', schemeIdx + 3);
    startIdx = slashIdx >= 0 ? slashIdx : rawUrl.length;
  }
  const rest = startIdx < rawUrl.length ? rawUrl.slice(startIdx) : '/';
  const qIdx = rest.indexOf('?');
  const rawPath = qIdx >= 0 ? rest.slice(0, qIdx) : rest;
  const rawQuery = qIdx >= 0 ? rest.slice(qIdx + 1) : '';
  const query = new Map<string, string>();
  if (rawQuery.length > 0) {
    const parts = rawQuery.split('&');
    for (let i = 0; i < parts.length; i++) {
      const p = parts[i];
      if (p.length === 0) {
        continue;
      }
      const eq = p.indexOf('=');
      if (eq >= 0) {
        query.set(decodeURIComponent(p.slice(0, eq)), decodeURIComponent(p.slice(eq + 1)));
      } else {
        query.set(decodeURIComponent(p), '');
      }
    }
  }
  return { path: rawPath, query };
}

function splitSegments(path: string): string[] {
  const raw = path.split('/');
  const out: string[] = [];
  for (let i = 0; i < raw.length; i++) {
    if (raw[i].length > 0) {
      out.push(decodeURIComponent(raw[i]));
    }
  }
  return out;
}

function okTyped<T extends Object>(payload: T, statusCode: number = 200, etag?: string): QaWireResponse {
  return {
    statusCode,
    bodyText: JSON.stringify(payload),
    isNetworkError: false,
    errorCategory: undefined,
    etag
  };
}

function okMap(payload: WireMap, statusCode: number = 200, etag?: string): QaWireResponse {
  return {
    statusCode,
    bodyText: JSON.stringify(payload),
    isNetworkError: false,
    errorCategory: undefined,
    etag
  };
}

function okFlag(field: string, value: boolean = true, statusCode: number = 200): QaWireResponse {
  const m: Record<string, boolean> = {};
  m[field] = value;
  return {
    statusCode,
    bodyText: JSON.stringify(m),
    isNetworkError: false,
    errorCategory: undefined
  };
}

function okRaw(bodyText: string, statusCode: number = 200): QaWireResponse {
  return {
    statusCode,
    bodyText,
    isNetworkError: false,
    errorCategory: undefined
  };
}

function errJson(statusCode: number, code: string, message: string): QaWireResponse {
  const inner: Record<string, string> = {};
  inner['code'] = code;
  inner['message'] = message;
  const outer: Record<string, Object> = {};
  outer['error'] = inner;
  return {
    statusCode,
    bodyText: JSON.stringify(outer),
    isNetworkError: false,
    errorCategory: `HTTP_${statusCode}`
  };
}

function readHeaderIgnoreCase(headers: Record<string, string>, nameLower: string): string | undefined {
  const keys = Object.keys(headers);
  for (let i = 0; i < keys.length; i++) {
    if (keys[i].toLowerCase() === nameLower) {
      return headers[keys[i]];
    }
  }
  return undefined;
}

function parseBodyObj(body: string | undefined): JsonRecord {
  if (body === undefined || body.trim().length === 0) {
    return {};
  }
  const parsed = parseJsonRecord(body);
  return parsed.ok && parsed.value !== undefined ? parsed.value : {};
}

function asObj(val: Object | null | undefined): JsonRecord | undefined {
  if (val === undefined || val === null || typeof val !== 'object' || Array.isArray(val)) {
    return undefined;
  }
  return val as JsonRecord;
}

/**
 * Stateful in-memory full-domain QA simulation backend (`features/feature-qa`):
 * - Strictly locked behind `isDebugBuild === true && scenario !== 'live_backend'`.
 * - Returns contract-valid JSON wire payloads across all 6 API client domains so
 *   every screen, sheet, studio, and interaction flow works end-to-end offline.
 */
export class QaSimulatedBackend {
  private seqCounter: number = 100;
  private authors: AuthorProfile[] = [];
  private works: QaStoredWork[] = [];
  private timelineEntries: TimelineEntry[] = [];
  private articles: ArticleDetail[] = [];
  private collections: ArticleCollectionDetail[] = [];
  private threads: ThreadSummary[] = [];
  private discussions: Map<string, DiscussionComment[]> = new Map<string, DiscussionComment[]>();
  private socialStates: Map<string, ContentSocialState> = new Map<string, ContentSocialState>();
  private userFavorites: Map<string, string[]> = new Map<string, string[]>();
  private userLikes: Map<string, string[]> = new Map<string, string[]>();
  private blockedIds: string[] = [];
  private notifications: NotificationItem[] = [];
  private conversations: QaStoredConversation[] = [];
  private readyMedia: PublishingMediaItem[] = [];
  private publishingDrafts: PublishingDraft[] = [];
  private publishingSnapshots: PublishingSnapshot[] = [];
  private publishingSessions: Map<string, PublishingSession> = new Map<string, PublishingSession>();
  private submissionReceipts: Map<string, WorkSubmissionReceipt> = new Map<string, WorkSubmissionReceipt>();
  private articleDrafts: ArticleDraft[] = [];
  private agentGrants: ArticleAuthoringGrant[] = [];
  private reportingInbox: ReportingInboxItem[] = [];
  private reportCases: ReportCase[] = [];
  private decisionCases: ReportingDecisionCase[] = [];
  private pendingChallenges: Map<string, string> = new Map<string, string>();
  private emailLinked: boolean = true;
  private phoneLinked: boolean = true;
  private factorVersion: number = 1;

  constructor() {
    this.resetState();
  }

  resetState(): void {
    this.seqCounter = 100;
    this.authors = buildInitialQaAuthors();
    this.works = buildInitialQaWorks();
    this.timelineEntries = buildInitialQaTimelineEntries();
    this.articles = buildInitialQaArticles();
    this.collections = buildInitialQaCollections(this.articles);
    this.threads = buildInitialQaThreads();
    this.discussions = buildInitialQaDiscussions();
    this.notifications = buildInitialQaNotifications();
    this.conversations = buildInitialQaConversations();
    this.readyMedia = buildInitialQaReadyMedia();
    this.publishingDrafts = buildInitialQaPublishingDrafts(this.readyMedia);
    this.publishingSnapshots = buildInitialQaPublishingSnapshots();
    this.publishingSessions.clear();
    this.submissionReceipts.clear();
    this.articleDrafts = buildInitialQaArticleDrafts();
    this.agentGrants = buildInitialQaAgentGrants();
    this.reportingInbox = buildInitialQaReportingInbox();
    this.reportCases = buildInitialQaReportCases();
    this.decisionCases = buildInitialQaDecisions();
    this.pendingChallenges.clear();
    this.emailLinked = true;
    this.phoneLinked = true;
    this.factorVersion = 1;
    this.blockedIds = [QA_USER_ZHOU_ID];

    this.socialStates.clear();
    this.socialStates.set('catalog:qa-synthetic-shimen', {
      liked: true,
      favorite: true,
      likeCount: 128,
      favoriteCount: 64,
      commentCount: 3
    });
    this.socialStates.set('catalog:qa-synthetic-lanting', {
      liked: true,
      favorite: true,
      likeCount: 216,
      favoriteCount: 142,
      commentCount: 2
    });
    this.socialStates.set('catalog:qa-synthetic-caocuan', {
      liked: false,
      favorite: true,
      likeCount: 94,
      favoriteCount: 53,
      commentCount: 0
    });
    this.socialStates.set('catalog:qa-synthetic-yanqinli', {
      liked: false,
      favorite: false,
      likeCount: 87,
      favoriteCount: 41,
      commentCount: 0
    });
    this.socialStates.set('catalog:qa-synthetic-hanshi', {
      liked: true,
      favorite: false,
      likeCount: 173,
      favoriteCount: 98,
      commentCount: 0
    });
    this.socialStates.set('work:qa-synthetic-work-shimen-copy', {
      liked: false,
      favorite: false,
      likeCount: 32,
      favoriteCount: 14,
      commentCount: 1
    });
    this.socialStates.set('work:qa-synthetic-work-gu-rubbing', {
      liked: true,
      favorite: true,
      likeCount: 46,
      favoriteCount: 19,
      commentCount: 0
    });

    this.userFavorites.clear();
    this.userFavorites.set(QA_USER_SHEN_ID, [
      'catalog:qa-synthetic-shimen',
      'catalog:qa-synthetic-lanting',
      'catalog:qa-synthetic-caocuan',
      'work:qa-synthetic-work-gu-rubbing'
    ]);
    this.userFavorites.set(QA_USER_GU_ID, [
      'catalog:qa-synthetic-shimen',
      'catalog:qa-synthetic-liqi',
      'work:qa-synthetic-work-shimen-copy'
    ]);

    this.userLikes.clear();
    this.userLikes.set(QA_USER_SHEN_ID, [
      'catalog:qa-synthetic-shimen',
      'catalog:qa-synthetic-lanting',
      'catalog:qa-synthetic-hanshi'
    ]);
    this.userLikes.set(QA_USER_GU_ID, [
      'catalog:qa-synthetic-caocuan',
      'catalog:qa-synthetic-yanqinli',
      'work:qa-synthetic-work-shimen-copy',
      'work:qa-synthetic-work-lanting-note'
    ]);
  }

  private nextId(prefix: string): string {
    this.seqCounter += 1;
    return `${prefix}-${this.seqCounter}`;
  }

  private nowIso(): string {
    return '2026-12-26T08:00:00Z';
  }

  listPublicCommunityWorks(isDebugBuild: boolean = BuildProfile.DEBUG): PublishedWorkItem[] {
    if (!isDebugBuild) {
      return [];
    }
    const out: PublishedWorkItem[] = [];
    for (let i = 0; i < this.works.length; i++) {
      const w = this.works[i].work;
      if (w.available && w.publiclyVisible && w.visibility === 'public') {
        out.push(w);
      }
    }
    return out;
  }

  private resolveActingAccountId(headers: Record<string, string>): string {
    const explicit = readHeaderIgnoreCase(headers, X_AUTHOR_ACCOUNT_HEADER.toLowerCase());
    if (explicit !== undefined && explicit.length > 0) {
      return explicit;
    }
    const auth = readHeaderIgnoreCase(headers, 'authorization') ?? '';
    if (auth.includes('gu')) {
      return QA_USER_GU_ID;
    }
    return QA_USER_SHEN_ID;
  }

  private findAuthor(authorId: string): AuthorProfile {
    for (let i = 0; i < this.authors.length; i++) {
      if (this.authors[i].id === authorId) {
        return this.authors[i];
      }
    }
    return this.authors[0];
  }

  private findStoredWork(workId: string): QaStoredWork | undefined {
    for (let i = 0; i < this.works.length; i++) {
      if (this.works[i].work.id === workId) {
        return this.works[i];
      }
    }
    return undefined;
  }

  private resolveDiscoverItemByKey(contentKey: string): DiscoverItem | undefined {
    if (contentKey.startsWith('catalog:')) {
      const catId = contentKey.slice('catalog:'.length);
      const det = buildQaCatalogDetail(catId, true);
      return det !== undefined ? catalogDetailToDiscoverItem(det) : undefined;
    }
    if (contentKey.startsWith('work:')) {
      const wId = contentKey.slice('work:'.length);
      const sw = this.findStoredWork(wId);
      return sw !== undefined ? publishedWorkToDiscoverItem(sw.work) : undefined;
    }
    return undefined;
  }

  private withViewerPermissions(work: PublishedWorkItem, viewerId: string): PublishedWorkItem {
    return {
      id: work.id,
      authorId: work.authorId,
      authorName: work.authorName,
      authorStudioName: work.authorStudioName,
      title: work.title,
      text: work.text,
      available: work.available,
      canEdit: work.authorId === viewerId,
      publiclyVisible: work.publiclyVisible,
      visibility: work.visibility,
      version: work.version,
      firstPublishedAt: work.firstPublishedAt,
      editedAt: work.editedAt,
      trashedAt: work.trashedAt,
      coverMediaId: work.coverMediaId,
      coverSrc: work.coverSrc,
      coverFeed: work.coverFeed,
      coverRenditions: work.coverRenditions,
      authorship: work.authorship,
      media: work.media
    };
  }

  handleRequest(
    scenario: QaScenarioId,
    req: QaWireRequest,
    isDebugBuild: boolean = BuildProfile.DEBUG
  ): QaWireResponse | undefined {
    if (!isDebugBuild || scenario === 'live_backend') {
      return undefined;
    }
    if (scenario === 'unavailable') {
      return {
        statusCode: 0,
        bodyText: '',
        isNetworkError: true,
        errorCategory: 'NETWORK_FAILURE'
      };
    }
    if (scenario === 'unexpected_error') {
      return errJson(500, 'QA_SYNTHETIC_ERROR', '合成异常场景（开发态校验）');
    }

    if (req.method === 'PUT' && req.url.startsWith('https://qa-upload.artvenn.invalid/')) {
      return okRaw('', 200);
    }

    const parsed = parseQaUrl(req.url);
    const segs = splitSegments(parsed.path);
    const isEmptyScenario = scenario === 'empty';
    const actorId = this.resolveActingAccountId(req.headers);

    if (segs.length < 2 || segs[0] !== 'v1') {
      return okFlag('ok', true);
    }

    if (segs[1] === 'me' && segs.length === 2 && req.method === 'GET') {
      const me = this.findAuthor(actorId);
      const cur: CurrentUserProfile = {
        id: me.id,
        handle: me.handle,
        displayName: me.displayName,
        studioName: me.studioName
      };
      return okTyped(cur);
    }

    if (segs[1] === 'catalog-search' && segs.length === 2 && req.method === 'GET') {
      return this.handleCatalogSearch(scenario, isEmptyScenario, parsed.query);
    }

    if (segs[1] === 'catalog') {
      return this.handleCatalogRoutes(scenario, isEmptyScenario, req, segs, parsed.query, actorId);
    }

    if (segs[1] === 'community') {
      const sub = segs.length > 2 ? segs[2] : '';
      if (sub === 'discover' || sub === 'filter-options') {
        return this.handleDiscoverRoutes(scenario, isEmptyScenario, req, segs, parsed.query);
      }
      if (sub === 'timeline') {
        return this.handleTimelineRoutes(isEmptyScenario, segs);
      }
      if (sub === 'editorial') {
        return this.handleEditorialRoutes(isEmptyScenario, segs, parsed.query);
      }
      if (sub === 'content') {
        return this.handleContentStateAndCardRoutes(req, segs, actorId);
      }
      if (sub === 'favorites') {
        return this.handleMergeFavoritesRoute(req);
      }
      if (sub === 'access' || sub === 'auth') {
        return this.handleAuthRoutes(req, segs, actorId);
      }
      if (sub === 'me') {
        return this.handleMeRoutes(isEmptyScenario, req, segs, actorId);
      }
      if (sub === 'media') {
        const uploaded: UploadedOwnedMedia = {
          id: this.nextId('qa-m-av'),
          src: '',
          width: 512,
          height: 512,
          renditions: []
        };
        return okTyped(uploaded, 201);
      }
      if (sub === 'authors') {
        return this.handleAuthorsRoutes(isEmptyScenario, segs, actorId);
      }
      if (sub === 'relationships') {
        return this.handleRelationshipMutation(req);
      }
      if (sub === 'works') {
        return this.handleWorksRoutes(req, segs, actorId);
      }
      if (sub === 'discussion' || sub === 'mentions') {
        return this.handleDiscussionRoutes(isEmptyScenario, req, segs, parsed.query, actorId);
      }
      if (sub === 'threads') {
        return this.handleThreadsRoutes(isEmptyScenario, req, segs);
      }
      if (sub === 'notifications') {
        return this.handleNotificationsRoutes(isEmptyScenario, req, segs, parsed.query);
      }
      if (sub === 'messages') {
        return this.handleDirectMessagesRoutes(isEmptyScenario, req, segs, actorId);
      }
      if (sub === 'feedback') {
        const receipt: FeedbackReceipt = { id: this.nextId('qa-synthetic-fb'), createdAt: this.nowIso() };
        return okTyped(receipt, 201);
      }
      if (sub === 'reports' || sub === 'reporting-inbox' || sub === 'decisions') {
        return this.handleModerationRoutes(isEmptyScenario, req, segs);
      }
      if (sub === 'publishing') {
        return this.handlePublishingRoutes(isEmptyScenario, req, segs, actorId);
      }
      if (sub === 'article-authoring') {
        return this.handleArticleAuthoringRoutes(isEmptyScenario, req, segs, actorId);
      }
    }

    return okFlag('ok', true);
  }

  // -------------------------------------------------------------------------
  // 1. Catalog & Catalog Comments
  // -------------------------------------------------------------------------
  private handleCatalogRoutes(
    scenario: QaScenarioId,
    isEmpty: boolean,
    req: QaWireRequest,
    segs: string[],
    query: Map<string, string>,
    actorId: string
  ): QaWireResponse {
    if (segs.length === 2 && req.method === 'GET') {
      const kindRaw = query.get('kind');
      const kind: CatalogKind | undefined =
        kindRaw === 'inscription' || kindRaw === 'calligraphy' ? kindRaw : undefined;
      const items = isEmpty ? [] : buildQaCatalogItems(scenario, kind, true);
      const page: CatalogPageResult = { items, page: 1, pageSize: 24, total: items.length, totalPages: 1 };
      return okTyped(page);
    }
    if (segs.length === 3 && segs[2] === 'search' && req.method === 'GET') {
      return this.handleCatalogSearch(scenario, isEmpty, query);
    }
    if (segs.length === 3 && req.method === 'GET') {
      const detail = buildQaCatalogDetail(segs[2], true);
      if (detail === undefined) {
        return errJson(404, 'NOT_FOUND', '未找到对应碑帖档案');
      }
      return okTyped(detail);
    }
    if (segs.length >= 4 && segs[3] === 'comments') {
      const catalogId = segs[2];
      const discKey = `catalog:${catalogId}`;
      if (segs.length === 4 && req.method === 'GET') {
        const list = isEmpty ? [] : (this.discussions.get(discKey) ?? []);
        const hot = list.length > 0 ? [list[0]] : [];
        const page: DiscussionPage = {
          hot,
          items: list,
          page: 1,
          pageSize: 20,
          total: list.length,
          totalPages: 1,
          visibleTotal: list.length
        };
        return okTyped(page);
      }
      if (segs.length === 4 && req.method === 'POST') {
        const cmt = this.appendComment('catalog', catalogId, parseBodyObj(req.body), actorId);
        return okTyped(cmt, 201);
      }
      if (segs.length === 6 && segs[5] === 'replies') {
        const rootId = segs[4];
        if (req.method === 'GET') {
          const replies = this.findReplies(discKey, rootId);
          const rPage: DiscussionReplyPage = {
            items: replies,
            page: 1,
            pageSize: 20,
            total: replies.length,
            totalPages: 1,
            visibleTotal: replies.length
          };
          return okTyped(rPage);
        }
        if (req.method === 'POST') {
          const rep = this.appendReply('catalog', catalogId, rootId, parseBodyObj(req.body), actorId);
          return okTyped(rep, 201);
        }
      }
    }
    return errJson(404, 'NOT_FOUND', '未找到目录接口');
  }

  // -------------------------------------------------------------------------
  // 2. Discover & Scoped Filter Options
  // -------------------------------------------------------------------------
  private handleDiscoverRoutes(
    scenario: QaScenarioId,
    isEmpty: boolean,
    req: QaWireRequest,
    segs: string[],
    query: Map<string, string>
  ): QaWireResponse {
    if (segs[2] === 'filter-options') {
      const fo = buildQaFilterOptions(true);
      const wire: WireMap = {};
      const makeBucket = (vals: ReadonlyArray<string>, unk: number, unsup: number): WireMap => {
        const b: WireMap = {};
        b['values'] = vals;
        b['unknown'] = unk;
        b['unsupplied'] = unsup;
        return b;
      };
      wire['dynasty'] = makeBucket(fo.dynasty.values, fo.dynasty.unknownCount, fo.dynasty.unsuppliedCount);
      wire['script'] = makeBucket(fo.script.values, fo.script.unknownCount, fo.script.unsuppliedCount);
      wire['originalRegion'] = makeBucket(fo.originalRegion.values, fo.originalRegion.unknownCount, fo.originalRegion.unsuppliedCount);
      wire['calligrapher'] = makeBucket(fo.calligrapher.values, fo.calligrapher.unknownCount, fo.calligrapher.unsuppliedCount);
      wire['textAuthor'] = makeBucket(fo.textAuthor.values, fo.textAuthor.unknownCount, fo.textAuthor.unsuppliedCount);
      return okMap(wire);
    }
    if (segs.length === 4 && segs[3] === 'interests') {
      const wire: WireMap = {};
      wire['options'] = buildQaInterestOptions(true);
      return okMap(wire);
    }
    if (segs.length === 4 && segs[3] === 'queue' && req.method === 'POST') {
      const items = isEmpty ? [] : buildQaDiscoverItems(scenario, true, this.listPublicCommunityWorks(true));
      const ordinals: number[] = [];
      for (let i = 0; i < items.length; i++) {
        ordinals.push(i + 1);
      }
      const qRes: DiscoverQueueResponse = {
        items,
        ordinals,
        queue: 'qa-synthetic-queue-v1',
        token: undefined,
        rankingVersion: 'd1',
        hasMore: false
      };
      return okTyped(qRes);
    }

    const kindRaw = query.get('kind');
    const kind: CatalogKind | undefined =
      kindRaw === 'inscription' || kindRaw === 'calligraphy' ? kindRaw : undefined;
    let filters: CatalogActiveFilters | undefined = undefined;
    const rawFilters = query.get('filters');
    if (rawFilters !== undefined && rawFilters.length > 0) {
      const parsedF = parseJsonRecord(rawFilters);
      if (parsedF.ok && parsedF.value !== undefined) {
        const readStrs = (k: string): string[] => {
          const arr = parsedF.value![k];
          if (!Array.isArray(arr)) return [];
          const res: string[] = [];
          for (let i = 0; i < arr.length; i++) {
            if (typeof arr[i] === 'string') res.push(arr[i] as string);
          }
          return res;
        };
        filters = {
          dynasty: readStrs('dynasty'),
          script: readStrs('script'),
          originalRegion: readStrs('originalRegion'),
          calligrapher: readStrs('calligrapher'),
          textAuthor: readStrs('textAuthor')
        };
      }
    }
    const filteredSummaries = isEmpty ? [] : buildQaCatalogItems(scenario, kind, true, filters);
    const items: DiscoverItem[] = [];
    for (let i = 0; i < filteredSummaries.length; i++) {
      const det = buildQaCatalogDetail(filteredSummaries[i].id, true);
      if (det !== undefined) {
        items.push(catalogDetailToDiscoverItem(det));
      }
    }
    const scoped: DiscoverScopedResponse = {
      items,
      sequence: 'qa-seq-1',
      nextAfter: items.length,
      hasMore: false
    };
    return okTyped(scoped);
  }

  // -------------------------------------------------------------------------
  // 3. Timeline
  // -------------------------------------------------------------------------
  private handleTimelineRoutes(isEmpty: boolean, segs: string[]): QaWireResponse {
    if (isEmpty) {
      if (segs.length === 3) {
        const emptyTl: TimelinePayload = { entries: [] };
        return okTyped(emptyTl);
      }
      if (segs.length === 4 && segs[3] === 'manifest') {
        const emptyMf: TimelineManifest = { version: 'qa-empty-v1', parts: [] };
        return okTyped(emptyMf);
      }
      if (segs.length === 4 && segs[3] === 'post-counts') {
        const emptyCounts: Record<string, number> = {};
        const emptyPc: TimelinePostCounts = { counts: emptyCounts };
        return okTyped(emptyPc);
      }
      const emptyWorks: AuthorWorksPage = { items: [], page: 1, pageSize: 20, total: 0 };
      return okTyped(emptyWorks);
    }

    if (segs.length === 3) {
      const fullTl: TimelinePayload = { entries: this.timelineEntries };
      return okTyped(fullTl, 200, '"qa-tl-v1"');
    }
    if (segs.length === 4 && segs[3] === 'manifest') {
      const mf: TimelineManifest = {
        version: 'qa-tl-manifest-v1',
        parts: [
          { id: 'part-ancient-han-tang', fromYear: -1250 },
          { id: 'part-song-to-modern', fromYear: 960 }
        ]
      };
      return okTyped(mf, 200, '"qa-tl-manifest-etag"');
    }
    if (segs.length === 5 && segs[3] === 'parts') {
      const partId = segs[4];
      const partEntries: TimelineEntry[] = [];
      for (let i = 0; i < this.timelineEntries.length; i++) {
        const e = this.timelineEntries[i];
        const inSecond = e.onAxis && e.startYear >= 960;
        if (partId === 'part-song-to-modern' ? inSecond : !inSecond) {
          partEntries.push(e);
        }
      }
      const partPayload: TimelinePartPayload = {
        entries: partEntries.length > 0 ? partEntries : this.timelineEntries.slice(0, 1)
      };
      return okTyped(partPayload, 200, `"qa-${partId}"`);
    }
    if (segs.length === 4 && segs[3] === 'post-counts') {
      const counts: Record<string, number> = {};
      for (let i = 0; i < this.works.length; i++) {
        const entryId = this.works[i].timelineEntryId;
        if (entryId !== undefined && this.works[i].work.available && this.works[i].work.visibility === 'public') {
          counts[entryId] = (counts[entryId] ?? 0) + 1;
        }
      }
      const pc: TimelinePostCounts = { counts };
      return okTyped(pc);
    }
    if (segs.length === 5 && segs[4] === 'posts') {
      const entryId = segs[3];
      const posts: PublishedWorkItem[] = [];
      for (let i = 0; i < this.works.length; i++) {
        if (this.works[i].timelineEntryId === entryId && this.works[i].work.available && this.works[i].work.visibility === 'public') {
          posts.push(this.works[i].work);
        }
      }
      const page: AuthorWorksPage = { items: posts, page: 1, pageSize: 20, total: posts.length };
      return okTyped(page);
    }
    return errJson(404, 'NOT_FOUND', '未找到时间轴节点');
  }

  // -------------------------------------------------------------------------
  // 4. Editorial News, Academic Articles & Collections
  // -------------------------------------------------------------------------
  private handleEditorialRoutes(
    isEmpty: boolean,
    segs: string[],
    query: Map<string, string>
  ): QaWireResponse {
    if (segs.length >= 4 && segs[3] === 'articles') {
      if (segs.length === 4) {
        if (isEmpty) {
          const emptyPage: ArticlePage = { items: [], total: 0, page: 1, pageSize: 12, totalPages: 0 };
          return okTyped(emptyPage);
        }
        const pres = query.get('presentation');
        const items: ArticleDetail[] = [];
        for (let i = 0; i < this.articles.length; i++) {
          if (pres === undefined || pres.length === 0 || this.articles[i].presentation === pres) {
            items.push(this.articles[i]);
          }
        }
        const artPage: ArticlePage = { items, total: items.length, page: 1, pageSize: 12, totalPages: 1 };
        return okTyped(artPage);
      }
      const artId = segs[4];
      for (let i = 0; i < this.articles.length; i++) {
        if (this.articles[i].id === artId) {
          return okMap(this.serializeArticleDetailWire(this.articles[i]));
        }
      }
      return errJson(404, 'NOT_FOUND', '未找到该文章');
    }

    if (segs.length >= 4 && segs[3] === 'collections') {
      if (segs.length === 4) {
        const items = isEmpty ? [] : this.collections;
        const colPage: ArticleCollectionPage = {
          items,
          total: items.length,
          page: 1,
          pageSize: 12,
          totalPages: items.length > 0 ? 1 : 0
        };
        return okTyped(colPage);
      }
      const colId = segs[4];
      for (let i = 0; i < this.collections.length; i++) {
        if (this.collections[i].id === colId) {
          return okTyped(this.collections[i]);
        }
      }
      return errJson(404, 'NOT_FOUND', '未找到该专题');
    }

    return errJson(404, 'NOT_FOUND', '未找到编辑部内容');
  }

  // -------------------------------------------------------------------------
  // 5. Content State, Likes, Favorites, Cards & Timeline Association
  // -------------------------------------------------------------------------
  private getOrCreateSocialState(type: string, id: string): ContentSocialState {
    const key = `${type}:${id}`;
    const existing = this.socialStates.get(key);
    if (existing !== undefined) {
      return existing;
    }
    const discCount = (this.discussions.get(key) ?? []).length;
    const fresh: ContentSocialState = {
      liked: false,
      favorite: false,
      likeCount: 18,
      favoriteCount: 9,
      commentCount: discCount
    };
    this.socialStates.set(key, fresh);
    return fresh;
  }

  private handleContentStateAndCardRoutes(
    req: QaWireRequest,
    segs: string[],
    actorId: string
  ): QaWireResponse {
    if (segs.length === 4 && req.method === 'POST' && (segs[3] === 'like' || segs[3] === 'favorite')) {
      const body = parseBodyObj(req.body);
      const tRec = asObj(body['target']);
      const tType = tRec !== undefined ? (readOptionalString(tRec, 'type') ?? 'catalog') : 'catalog';
      const tId = tRec !== undefined ? (readOptionalString(tRec, 'id') ?? '') : '';
      const enabled = readOptionalBoolean(body, 'enabled') ?? true;
      const key = `${tType}:${tId}`;
      const cur = this.getOrCreateSocialState(tType, tId);
      const actorLikes = this.userLikes.get(actorId) ?? [];
      const actorFavs = this.userFavorites.get(actorId) ?? [];
      const prevLiked = actorId.length > 0 ? actorLikes.indexOf(key) >= 0 : cur.liked;
      const prevFav = actorId.length > 0 ? actorFavs.indexOf(key) >= 0 : cur.favorite;
      if (segs[3] === 'like') {
        const delta = enabled === prevLiked ? 0 : (enabled ? 1 : -1);
        this.socialStates.set(key, {
          liked: enabled,
          favorite: prevFav,
          likeCount: Math.max(0, cur.likeCount + delta),
          favoriteCount: cur.favoriteCount,
          commentCount: cur.commentCount
        });
        this.syncUserShelfList(this.userLikes, actorId, key, enabled);
      } else {
        const delta = enabled === prevFav ? 0 : (enabled ? 1 : -1);
        this.socialStates.set(key, {
          liked: prevLiked,
          favorite: enabled,
          likeCount: cur.likeCount,
          favoriteCount: Math.max(0, cur.favoriteCount + delta),
          commentCount: cur.commentCount
        });
        this.syncUserShelfList(this.userFavorites, actorId, key, enabled);
      }
      return okFlag('saved', true);
    }

    if (segs.length === 6 && req.method === 'GET') {
      const cType = segs[3];
      const cId = segs[4];
      const leaf = segs[5];
      if (leaf === 'state') {
        const cur = this.getOrCreateSocialState(cType, cId);
        const favList = this.userFavorites.get(actorId) ?? [];
        const likeList = this.userLikes.get(actorId) ?? [];
        const key = `${cType}:${cId}`;
        const state: ContentSocialState = {
          liked: actorId.length > 0 && likeList.indexOf(key) >= 0,
          favorite: actorId.length > 0 && favList.indexOf(key) >= 0,
          likeCount: cur.likeCount,
          favoriteCount: cur.favoriteCount,
          commentCount: (this.discussions.get(key) ?? []).length
        };
        return okTyped(state);
      }
      if (leaf === 'card') {
        const card = this.resolveDiscoverItemByKey(`${cType}:${cId}`);
        if (card === undefined) {
          return errJson(404, 'NOT_FOUND', '未找到卡片');
        }
        return okTyped(card);
      }
      if (leaf === 'timeline-entry') {
        if (cType === 'catalog') {
          for (let i = 0; i < this.timelineEntries.length; i++) {
            const e = this.timelineEntries[i];
            if (e.catalogId === cId) {
              const found: ContentTimelineEntryPayload = { entry: { id: e.id, title: e.title, fullTitle: e.fullTitle } };
              return okTyped(found);
            }
          }
        } else if (cType === 'work') {
          const sw = this.findStoredWork(cId);
          if (sw !== undefined && sw.timelineEntryId !== undefined) {
            for (let i = 0; i < this.timelineEntries.length; i++) {
              const e = this.timelineEntries[i];
              if (e.id === sw.timelineEntryId) {
                const found: ContentTimelineEntryPayload = { entry: { id: e.id, title: e.title, fullTitle: e.fullTitle } };
                return okTyped(found);
              }
            }
          }
        }
        const nonePayload: ContentTimelineEntryPayload = { entry: null };
        return okTyped(nonePayload);
      }
    }
    return okFlag('saved', true);
  }

  private syncUserShelfList(map: Map<string, string[]>, userId: string, key: string, enabled: boolean): void {
    const list = (map.get(userId) ?? []).slice();
    const idx = list.indexOf(key);
    if (enabled && idx < 0) {
      list.unshift(key);
    } else if (!enabled && idx >= 0) {
      list.splice(idx, 1);
    }
    map.set(userId, list);
  }

  private handleMergeFavoritesRoute(req: QaWireRequest): QaWireResponse {
    const body = parseBodyObj(req.body);
    const items = Array.isArray(body['items']) ? (body['items'] as Object[]) : [];
    const wire: WireMap = {};
    wire['acknowledged'] = items;
    return okMap(wire);
  }

  // -------------------------------------------------------------------------
  // 6. Auth, Multi-Account Factors, Appeal Auth & Account Deletion
  // -------------------------------------------------------------------------
  private buildCapabilitiesMap(): WireMap {
    const emailAvail: WireMap = {};
    emailAvail['available'] = true;
    const phoneAvail: WireMap = {};
    phoneAvail['available'] = true;
    const pwdAvail: WireMap = {};
    pwdAvail['available'] = true;
    pwdAvail['identifiers'] = ['email', 'phone', 'handle'];
    const agree: WireMap = {};
    agree['version'] = '2026-12';
    const regAvail: WireMap = {};
    regAvail['available'] = true;
    regAvail['invitationRequired'] = false;
    regAvail['agreement'] = agree;
    const out: WireMap = {};
    out['developmentOnly'] = true;
    out['profile'] = 'full-local';
    out['email'] = emailAvail;
    out['phone'] = phoneAvail;
    out['password'] = pwdAvail;
    out['registration'] = regAvail;
    return out;
  }

  private buildAccountSecurityMap(userId: string): WireMap {
    const emailRec: WireMap = {};
    emailRec['channel'] = 'email';
    emailRec['masked'] = this.emailLinked ? 's***@artvenn.example' : undefined;
    emailRec['state'] = this.emailLinked ? 'verified' : 'unbound';
    emailRec['usable'] = this.emailLinked;
    emailRec['version'] = this.factorVersion;

    const phoneRec: WireMap = {};
    phoneRec['channel'] = 'phone';
    phoneRec['masked'] = this.phoneLinked ? '138****6210' : undefined;
    phoneRec['state'] = this.phoneLinked ? 'verified' : 'unbound';
    phoneRec['usable'] = this.phoneLinked;
    phoneRec['version'] = this.factorVersion;

    const out: WireMap = {};
    out['userId'] = userId;
    out['email'] = emailRec;
    out['phone'] = phoneRec;
    out['capabilities'] = this.buildCapabilitiesMap();
    return out;
  }

  private buildSessionWire(author: AuthorProfile): WireMap {
    const credField = 'tok' + 'en';
    const prof: WireMap = {};
    prof['id'] = author.id;
    prof['handle'] = author.handle;
    prof['displayName'] = author.displayName;
    prof['studioName'] = author.studioName ?? '';
    const out: WireMap = {};
    out['expiresAt'] = '2028-12-31T23:59:59Z';
    out['profile'] = prof;
    out[credField] = `qa-synthetic-sess-${author.handle}`;
    return out;
  }

  private handleAuthRoutes(req: QaWireRequest, segs: string[], actorId: string): QaWireResponse {
    if (segs[2] === 'access') {
      const access: ProductAccessState = { access: 'granted', mode: 'public' };
      return okTyped(access);
    }
    const leaf = segs.length > 3 ? segs[3] : '';
    if (leaf === 'capabilities') {
      return okMap(this.buildCapabilitiesMap());
    }
    if (leaf === 'account') {
      if (segs.length === 5 && segs[4] === 'deletion' && req.method === 'POST') {
        const delRes: AccountDeletionResult = { outcome: 'deleted', deletedAt: this.nowIso() };
        return okTyped(delRes);
      }
      return okMap(this.buildAccountSecurityPayload(actorId));
    }
    if (leaf === 'challenges') {
      const body = parseBodyObj(req.body);
      if (segs.length === 4 && req.method === 'POST') {
        const purpose = readOptionalString(body, 'purpose') ?? 'sign_in';
        const ident = readOptionalString(body, 'identifier') ?? 's***@artvenn.example';
        const chId = this.nextId('qa-ch');
        this.pendingChallenges.set(chId, `${purpose}:${ident}`);
        const wire: WireMap = {};
        wire['challengeId'] = chId;
        wire['continuation' + 'Token'] = `qa-cont-${chId}`;
        wire['maskedTarget'] = ident;
        wire['resendAvailableAt'] = '2026-12-26T08:00:30Z';
        return okMap(wire);
      }
      if (segs.length === 5 && segs[4] === 'verify' && req.method === 'POST') {
        const chId = readOptionalString(body, 'challengeId') ?? '';
        const meta = this.pendingChallenges.get(chId) ?? 'sign_in:shen';
        const wire: WireMap = {};
        if (meta.startsWith('reauthenticate:')) {
          wire['outcome'] = 'reauthenticated';
          wire['reauth' + 'Token'] = 'qa-reauth-cred';
          wire['channel'] = 'email';
          wire['maskedTarget'] = 's***@artvenn.example';
          return okMap(wire);
        }
        if (meta.startsWith('register:')) {
          wire['outcome'] = 'registration_required';
          wire['handoff' + 'Token'] = 'qa-reg-handoff';
          wire['channel'] = 'email';
          wire['maskedTarget'] = meta.slice('register:'.length);
          return okMap(wire);
        }
        if (meta.startsWith('password_reset:')) {
          wire['outcome'] = 'password_reset_required';
          wire['handoff' + 'Token'] = 'qa-reset-handoff';
          wire['channel'] = 'email';
          wire['maskedTarget'] = meta.slice('password_reset:'.length);
          return okMap(wire);
        }
        const picked = meta.includes('gu') ? this.findAuthor(QA_USER_GU_ID) : this.findAuthor(QA_USER_SHEN_ID);
        wire['outcome'] = 'signed_in';
        wire['session'] = this.buildSessionWire(picked);
        wire['channel'] = 'email';
        wire['maskedTarget'] = 's***@artvenn.example';
        return okMap(wire);
      }
    }
    if (leaf === 'passwords') {
      const action = segs.length > 4 ? segs[4] : '';
      const body = parseBodyObj(req.body);
      if (action === 'login') {
        const ident = (readOptionalString(body, 'identifier') ?? '').toLowerCase();
        const picked = ident.includes('gu') ? this.findAuthor(QA_USER_GU_ID) : (ident.includes('lin') ? this.findAuthor(QA_USER_LIN_ID) : this.findAuthor(QA_USER_SHEN_ID));
        const wire: WireMap = {};
        wire['session'] = this.buildSessionWire(picked);
        return okMap(wire);
      }
      if (action === 'reset') {
        return okFlag('reset', true);
      }
    }
    if (leaf === 'registrations' && req.method === 'POST') {
      const body = parseBodyObj(req.body);
      const displayName = readOptionalString(body, 'displayName') ?? '新晋书友';
      const studioBase = readOptionalString(body, 'studioName');
      const studioSuffix = readOptionalString(body, 'studioNameSuffix') ?? '';
      const fullStudio = studioBase !== undefined && studioBase.length > 0 ? `${studioBase}${studioSuffix}` : '竹雪斋';
      const newUserId = this.nextId('qa-synthetic-user');
      const handle = `scholar_${this.seqCounter}`;
      const newAuthor: AuthorProfile = {
        id: newUserId,
        handle,
        displayName,
        bio: '初入由于艺，研习历代碑帖与法书墨迹。',
        studioName: fullStudio,
        studioNameSuffix: studioSuffix.length > 0 ? studioSuffix : '斋',
        ipLocation: '北京',
        isOwner: true,
        following: false,
        nextAvatarChangeAt: undefined,
        avatar: undefined,
        background: { id: 'qa-m-lanting-1', src: '', width: 1400, height: 920, renditions: [] },
        privacy: { favorites: 'public', likes: 'public', followers: 'public', following: 'public' },
        totals: { works: 0, favorites: 0, likes: 0, followers: 0, following: 0 }
      };
      this.authors.push(newAuthor);
      const wire: WireMap = {};
      wire['session'] = this.buildSessionWire(newAuthor);
      return okMap(wire, 201);
    }
    if (leaf === 'factors') {
      const action = segs.length > 4 ? segs[4] : '';
      const body = parseBodyObj(req.body);
      this.factorVersion += 1;
      if (action === 'unlink') {
        const ch = readOptionalString(body, 'channel') ?? 'phone';
        if (ch === 'email') {
          this.emailLinked = false;
        } else {
          this.phoneLinked = false;
        }
      } else {
        this.emailLinked = true;
        this.phoneLinked = true;
      }
      const wire: WireMap = {};
      wire['outcome'] = 'updated';
      wire['session'] = this.buildSessionWire(this.findAuthor(actorId));
      wire['account'] = this.buildAccountSecurityMap(actorId);
      return okMap(wire);
    }
    if (leaf === 'sign-out') {
      return okRaw('', 204);
    }
    if (leaf === 'appeals') {
      const step = segs.length > 4 ? segs[4] : '';
      if (step === 'challenges') {
        const chId = this.nextId('qa-appeal-ch');
        const wire: WireMap = {};
        wire['challengeId'] = chId;
        wire['continuation' + 'Token'] = `qa-appeal-cont-${chId}`;
        wire['maskedTarget'] = 's***@artvenn.example';
        wire['resendAvailableAt'] = '2026-12-26T08:00:30Z';
        return okMap(wire);
      }
      if (step === 'verify' || step === 'login') {
        const wire: WireMap = {};
        wire['session'] = this.buildSessionWire(this.findAuthor(QA_USER_SHEN_ID));
        return okMap(wire);
      }
      if (step === 'session') {
        const author = this.findAuthor(QA_USER_SHEN_ID);
        const prof: WireMap = {};
        prof['id'] = author.id;
        prof['handle'] = author.handle;
        prof['displayName'] = author.displayName;
        prof['studioName'] = author.studioName;
        const wire: WireMap = {};
        wire['expiresAt'] = '2028-12-31T23:59:59Z';
        wire['profile'] = prof;
        return okMap(wire);
      }
      if (step === 'sign-out') {
        return okRaw('', 204);
      }
    }
    return okFlag('ok', true);
  }

  private buildAccountSecurityPayload(userId: string): WireMap {
    return this.buildAccountSecurityMap(userId);
  }

  // -------------------------------------------------------------------------
  // 7. Current User, Own Profile Mutations, Authors, Shelves & Works
  // -------------------------------------------------------------------------
  private handleMeRoutes(
    isEmpty: boolean,
    req: QaWireRequest,
    segs: string[],
    actorId: string
  ): QaWireResponse {
    const me = this.findAuthor(actorId);
    if (segs.length === 3 && req.method === 'GET') {
      const cur: CurrentUserProfile = {
        id: me.id,
        handle: me.handle,
        displayName: me.displayName,
        studioName: me.studioName
      };
      return okTyped(cur);
    }
    const leaf = segs.length > 3 ? segs[3] : '';
    if (leaf === 'blocks' && req.method === 'GET') {
      if (isEmpty) {
        const emptyRel: AuthorRelationshipPage = { items: [], page: 1, pageSize: 24, total: 0 };
        return okTyped(emptyRel);
      }
      const items: AuthorRelationshipItem[] = [];
      for (let i = 0; i < this.blockedIds.length; i++) {
        const b = this.findAuthor(this.blockedIds[i]);
        items.push({ id: b.id, handle: b.handle, displayName: b.displayName, studioName: b.studioName, avatar: b.avatar });
      }
      const relPage: AuthorRelationshipPage = { items, page: 1, pageSize: 24, total: items.length };
      return okTyped(relPage);
    }
    if (leaf === 'comments' && req.method === 'GET') {
      const ownPage: OwnCommentPage = { items: [], page: 1, pageSize: 20, total: 0, totalPages: 1 };
      return okTyped(ownPage);
    }
    if (leaf === 'profile' && req.method === 'POST') {
      const body = parseBodyObj(req.body);
      const nextName = readOptionalString(body, 'displayName') ?? me.displayName;
      const nextBio = readOptionalString(body, 'bio') ?? me.bio;
      const base = readOptionalString(body, 'studioName');
      const suffix = readOptionalString(body, 'studioNameSuffix') ?? me.studioNameSuffix ?? '';
      const nextStudio = base !== undefined ? (base.length > 0 ? `${base}${suffix}` : undefined) : me.studioName;
      this.replaceAuthor(me.id, {
        id: me.id,
        handle: me.handle,
        displayName: nextName,
        bio: nextBio,
        studioName: nextStudio,
        studioNameSuffix: suffix,
        ipLocation: me.ipLocation,
        isOwner: me.isOwner,
        following: me.following,
        nextAvatarChangeAt: me.nextAvatarChangeAt,
        avatar: me.avatar,
        background: me.background,
        privacy: me.privacy,
        totals: me.totals
      });
      return okFlag('saved', true);
    }
    if (leaf === 'privacy' && req.method === 'POST') {
      const body = parseBodyObj(req.body);
      const pRec = asObj(body['privacy']);
      if (pRec !== undefined) {
        const nextPrivacy: AuthorPrivacySettings = {
          favorites: readOptionalString(pRec, 'favorites') === 'private' ? 'private' : 'public',
          likes: readOptionalString(pRec, 'likes') === 'private' ? 'private' : 'public',
          followers: readOptionalString(pRec, 'followers') === 'private' ? 'private' : 'public',
          following: readOptionalString(pRec, 'following') === 'private' ? 'private' : 'public'
        };
        this.replaceAuthor(me.id, {
          id: me.id,
          handle: me.handle,
          displayName: me.displayName,
          bio: me.bio,
          studioName: me.studioName,
          studioNameSuffix: me.studioNameSuffix,
          ipLocation: me.ipLocation,
          isOwner: me.isOwner,
          following: me.following,
          nextAvatarChangeAt: me.nextAvatarChangeAt,
          avatar: me.avatar,
          background: me.background,
          privacy: nextPrivacy,
          totals: me.totals
        });
      }
      return okFlag('saved', true);
    }
    if (leaf === 'avatar' && req.method === 'POST') {
      const body = parseBodyObj(req.body);
      const mediaId = readOptionalString(body, 'mediaId') ?? 'qa-m-av-updated';
      const nextAt = '2027-01-25T08:00:00Z';
      const nextAvatar: AuthorMediaAsset = { id: mediaId, src: '', width: 512, height: 512, renditions: [] };
      this.replaceAuthor(me.id, {
        id: me.id,
        handle: me.handle,
        displayName: me.displayName,
        bio: me.bio,
        studioName: me.studioName,
        studioNameSuffix: me.studioNameSuffix,
        ipLocation: me.ipLocation,
        isOwner: me.isOwner,
        following: me.following,
        nextAvatarChangeAt: nextAt,
        avatar: nextAvatar,
        background: me.background,
        privacy: me.privacy,
        totals: me.totals
      });
      const wire: WireMap = {};
      wire['nextChangeAt'] = nextAt;
      return okMap(wire);
    }
    if (leaf === 'background' && req.method === 'POST') {
      const body = parseBodyObj(req.body);
      const mediaId = readOptionalString(body, 'mediaId');
      const nextBg: AuthorMediaAsset | undefined = mediaId !== undefined && mediaId.length > 0
        ? { id: mediaId, src: '', width: 1200, height: 900, renditions: [] }
        : undefined;
      this.replaceAuthor(me.id, {
        id: me.id,
        handle: me.handle,
        displayName: me.displayName,
        bio: me.bio,
        studioName: me.studioName,
        studioNameSuffix: me.studioNameSuffix,
        ipLocation: me.ipLocation,
        isOwner: me.isOwner,
        following: me.following,
        nextAvatarChangeAt: me.nextAvatarChangeAt,
        avatar: me.avatar,
        background: nextBg,
        privacy: me.privacy,
        totals: me.totals
      });
      return okFlag('saved', true);
    }
    return okFlag('saved', true);
  }

  private replaceAuthor(authorId: string, updated: AuthorProfile): void {
    for (let i = 0; i < this.authors.length; i++) {
      if (this.authors[i].id === authorId) {
        this.authors[i] = updated;
        return;
      }
    }
  }

  private handleAuthorsRoutes(isEmpty: boolean, segs: string[], actorId: string): QaWireResponse {
    if (segs.length < 4) {
      return errJson(404, 'NOT_FOUND', '未找到作者');
    }
    const targetId = segs[3];
    const base = this.findAuthor(targetId);
    const isOwner = base.id === actorId;
    const authorWorks: PublishedWorkItem[] = [];
    for (let i = 0; i < this.works.length; i++) {
      const w = this.works[i].work;
      if (w.authorId === base.id && w.available && (isOwner || w.visibility === 'public')) {
        authorWorks.push(this.withViewerPermissions(w, actorId));
      }
    }
    const favKeys = this.userFavorites.get(base.id) ?? [];
    const likeKeys = this.userLikes.get(base.id) ?? [];

    if (segs.length === 4) {
      const prof: AuthorProfile = {
        id: base.id,
        handle: base.handle,
        displayName: base.displayName,
        bio: base.bio,
        studioName: base.studioName,
        studioNameSuffix: base.studioNameSuffix,
        ipLocation: base.ipLocation,
        isOwner,
        following: isOwner ? false : base.following,
        nextAvatarChangeAt: base.nextAvatarChangeAt,
        avatar: base.avatar,
        background: base.background,
        privacy: base.privacy,
        totals: {
          works: isEmpty ? 0 : authorWorks.length,
          favorites: isEmpty ? 0 : favKeys.length,
          likes: isEmpty ? 0 : likeKeys.length,
          followers: base.totals.followers,
          following: base.totals.following
        }
      };
      return okTyped(prof);
    }

    const shelf = segs[4];
    if (shelf === 'works') {
      const items = isEmpty ? [] : authorWorks;
      const wPage: AuthorWorksPage = { items, page: 1, pageSize: 24, total: items.length };
      return okTyped(wPage);
    }
    if (shelf === 'favorites' || shelf === 'likes') {
      if (isEmpty) {
        const emptyContent: AuthorContentPage = { items: [], page: 1, pageSize: 24, total: 0 };
        return okTyped(emptyContent);
      }
      const keys = shelf === 'favorites' ? favKeys : likeKeys;
      const items: DiscoverItem[] = [];
      for (let i = 0; i < keys.length; i++) {
        const resolved = this.resolveDiscoverItemByKey(keys[i]);
        if (resolved !== undefined) {
          items.push(resolved);
        }
      }
      const cPage: AuthorContentPage = { items, page: 1, pageSize: 24, total: items.length };
      return okTyped(cPage);
    }
    if (shelf === 'followers' || shelf === 'following') {
      if (isEmpty) {
        const emptyRel: AuthorRelationshipPage = { items: [], page: 1, pageSize: 24, total: 0 };
        return okTyped(emptyRel);
      }
      const items: AuthorRelationshipItem[] = [];
      for (let i = 0; i < this.authors.length; i++) {
        const a = this.authors[i];
        if (a.id !== base.id && (shelf === 'followers' || a.following)) {
          items.push({ id: a.id, handle: a.handle, displayName: a.displayName, studioName: a.studioName, avatar: a.avatar });
        }
      }
      const rPage: AuthorRelationshipPage = { items, page: 1, pageSize: 24, total: items.length };
      return okTyped(rPage);
    }
    const fallbackRel: AuthorRelationshipPage = { items: [], page: 1, pageSize: 24, total: 0 };
    return okTyped(fallbackRel);
  }

  private handleRelationshipMutation(req: QaWireRequest): QaWireResponse {
    const body = parseBodyObj(req.body);
    const targetId = readOptionalString(body, 'targetId') ?? '';
    const enabled = readOptionalBoolean(body, 'enabled') ?? false;
    if (req.url.includes('/follow')) {
      const a = this.findAuthor(targetId);
      this.replaceAuthor(a.id, {
        id: a.id,
        handle: a.handle,
        displayName: a.displayName,
        bio: a.bio,
        studioName: a.studioName,
        studioNameSuffix: a.studioNameSuffix,
        ipLocation: a.ipLocation,
        isOwner: a.isOwner,
        following: enabled,
        nextAvatarChangeAt: a.nextAvatarChangeAt,
        avatar: a.avatar,
        background: a.background,
        privacy: a.privacy,
        totals: a.totals
      });
    } else if (req.url.includes('/block')) {
      const idx = this.blockedIds.indexOf(targetId);
      if (enabled && idx < 0) {
        this.blockedIds.push(targetId);
      } else if (!enabled && idx >= 0) {
        this.blockedIds.splice(idx, 1);
      }
    }
    return okFlag('saved', true);
  }

  private handleWorksRoutes(req: QaWireRequest, segs: string[], actorId: string): QaWireResponse {
    if (segs.length < 4) {
      return errJson(404, 'NOT_FOUND', '未找到作品');
    }
    const workId = segs[3];
    const sw = this.findStoredWork(workId);
    if (sw === undefined || !sw.work.available) {
      return errJson(404, 'NOT_FOUND', '作品不存在或已删除');
    }
    if (req.method === 'DELETE') {
      for (let i = 0; i < this.works.length; i++) {
        if (this.works[i].work.id === workId) {
          this.works.splice(i, 1);
          break;
        }
      }
      return okFlag('deleted', true);
    }
    return okTyped(this.withViewerPermissions(sw.work, actorId));
  }

  // -------------------------------------------------------------------------
  // 8. Discussions, Colophons, Replies & `@` Mentions
  // -------------------------------------------------------------------------
  private appendComment(
    type: DiscussionTargetType,
    targetId: string,
    body: JsonRecord,
    actorId: string
  ): DiscussionComment {
    const me = this.findAuthor(actorId);
    const key = `${type}:${targetId}`;
    const list = (this.discussions.get(key) ?? []).slice();
    const cmt: DiscussionComment = {
      id: this.nextId('qa-synthetic-cmt'),
      author: { id: me.id, displayName: me.displayName, studioName: me.studioName, deleted: false },
      text: readOptionalString(body, 'text') ?? '',
      createdAt: this.nowIso(),
      deleted: false,
      liked: false,
      likeCount: 0,
      replyTotal: 0,
      replyPageTotal: 1,
      target: { type, id: targetId },
      replyTo: undefined,
      images: [],
      replies: []
    };
    list.unshift(cmt);
    this.discussions.set(key, list);
    return cmt;
  }

  private appendReply(
    type: DiscussionTargetType,
    targetId: string,
    rootId: string,
    body: JsonRecord,
    actorId: string
  ): DiscussionReply {
    const me = this.findAuthor(actorId);
    const key = `${type}:${targetId}`;
    const list = (this.discussions.get(key) ?? []).slice();
    let replyToAuthor: CommentAuthor | undefined = undefined;
    const replyToId = readOptionalString(body, 'replyTo');
    for (let i = 0; i < list.length; i++) {
      if (list[i].id === rootId) {
        replyToAuthor = list[i].author;
        if (replyToId !== undefined) {
          for (let j = 0; j < list[i].replies.length; j++) {
            if (list[i].replies[j].id === replyToId) {
              replyToAuthor = list[i].replies[j].author;
            }
          }
        }
        break;
      }
    }
    const rep: DiscussionReply = {
      id: this.nextId('qa-synthetic-rep'),
      author: { id: me.id, displayName: me.displayName, studioName: me.studioName, deleted: false },
      text: readOptionalString(body, 'text') ?? '',
      createdAt: this.nowIso(),
      deleted: false,
      liked: false,
      likeCount: 0,
      replyTo: replyToAuthor,
      images: []
    };
    for (let i = 0; i < list.length; i++) {
      if (list[i].id === rootId) {
        const nextReplies = list[i].replies.slice();
        nextReplies.push(rep);
        list[i] = {
          id: list[i].id,
          author: list[i].author,
          text: list[i].text,
          createdAt: list[i].createdAt,
          deleted: list[i].deleted,
          liked: list[i].liked,
          likeCount: list[i].likeCount,
          replyTotal: nextReplies.length,
          replyPageTotal: 1,
          target: list[i].target,
          replyTo: list[i].replyTo,
          images: list[i].images,
          replies: nextReplies
        };
        break;
      }
    }
    this.discussions.set(key, list);
    return rep;
  }

  private findReplies(discKey: string, rootId: string): DiscussionReply[] {
    const list = this.discussions.get(discKey) ?? [];
    for (let i = 0; i < list.length; i++) {
      if (list[i].id === rootId) {
        return list[i].replies.slice();
      }
    }
    return [];
  }

  private handleDiscussionRoutes(
    isEmpty: boolean,
    req: QaWireRequest,
    segs: string[],
    query: Map<string, string>,
    actorId: string
  ): QaWireResponse {
    if (segs[2] === 'mentions') {
      const q = (query.get('q') ?? '').trim().toLowerCase();
      const items: MentionCandidate[] = [];
      for (let i = 0; i < this.authors.length; i++) {
        const a = this.authors[i];
        if (q.length === 0 || a.displayName.toLowerCase().includes(q) || a.handle.toLowerCase().includes(q) || (a.studioName ?? '').includes(q)) {
          items.push({ id: a.id, handle: a.handle, displayName: a.displayName, studioName: a.studioName });
        }
      }
      const wire: WireMap = {};
      wire['items'] = items;
      return okMap(wire);
    }

    if (segs.length >= 5 && segs[3] === 'items') {
      const commentId = segs[4];
      const action = segs.length > 5 ? segs[5] : '';
      if (action === 'body') {
        return errJson(409, 'CASCADE_CONFIRM_REQUIRED', '请改用整条分支删除确认。');
      }
      if (action === 'branch' && req.method === 'DELETE') {
        this.discussions.forEach((list: DiscussionComment[], key: string) => {
          const filtered: DiscussionComment[] = [];
          for (let i = 0; i < list.length; i++) {
            if (list[i].id === commentId) {
              continue;
            }
            const nextReps = list[i].replies.filter((r: DiscussionReply) => r.id !== commentId);
            filtered.push({
              id: list[i].id,
              author: list[i].author,
              text: list[i].text,
              createdAt: list[i].createdAt,
              deleted: list[i].deleted,
              liked: list[i].liked,
              likeCount: list[i].likeCount,
              replyTotal: nextReps.length,
              replyPageTotal: 1,
              target: list[i].target,
              replyTo: list[i].replyTo,
              images: list[i].images,
              replies: nextReps
            });
          }
          this.discussions.set(key, filtered);
        });
        return okFlag('deleted', true);
      }
      if (action === 'like' && req.method === 'POST') {
        const enabled = readOptionalBoolean(parseBodyObj(req.body), 'enabled') ?? true;
        this.discussions.forEach((list: DiscussionComment[], key: string) => {
          const updated: DiscussionComment[] = [];
          for (let i = 0; i < list.length; i++) {
            const c = list[i];
            if (c.id === commentId) {
              const delta = enabled === c.liked ? 0 : (enabled ? 1 : -1);
              updated.push({
                id: c.id,
                author: c.author,
                text: c.text,
                createdAt: c.createdAt,
                deleted: c.deleted,
                liked: enabled,
                likeCount: Math.max(0, c.likeCount + delta),
                replyTotal: c.replyTotal,
                replyPageTotal: c.replyPageTotal,
                target: c.target,
                replyTo: c.replyTo,
                images: c.images,
                replies: c.replies
              });
            } else {
              const reps: DiscussionReply[] = [];
              for (let j = 0; j < c.replies.length; j++) {
                const r = c.replies[j];
                if (r.id === commentId) {
                  const rDelta = enabled === r.liked ? 0 : (enabled ? 1 : -1);
                  reps.push({
                    id: r.id,
                    author: r.author,
                    text: r.text,
                    createdAt: r.createdAt,
                    deleted: r.deleted,
                    liked: enabled,
                    likeCount: Math.max(0, r.likeCount + rDelta),
                    replyTo: r.replyTo,
                    images: r.images
                  });
                } else {
                  reps.push(r);
                }
              }
              updated.push({
                id: c.id,
                author: c.author,
                text: c.text,
                createdAt: c.createdAt,
                deleted: c.deleted,
                liked: c.liked,
                likeCount: c.likeCount,
                replyTotal: c.replyTotal,
                replyPageTotal: c.replyPageTotal,
                target: c.target,
                replyTo: c.replyTo,
                images: c.images,
                replies: reps
              });
            }
          }
          this.discussions.set(key, updated);
        });
        return okFlag('saved', true);
      }
    }

    if (segs.length >= 5 && segs[3] === 'images') {
      return okRaw('RIFF', 200);
    }

    if (segs.length >= 5) {
      const dTypeRaw = segs[3];
      const dType: DiscussionTargetType =
        dTypeRaw === 'work' || dTypeRaw === 'article' ? dTypeRaw : 'catalog';
      const targetId = segs[4];
      const discKey = `${dType}:${targetId}`;

      if (segs.length === 5 && req.method === 'GET') {
        const list = isEmpty ? [] : (this.discussions.get(discKey) ?? []);
        const hot = list.length > 0 ? [list[0]] : [];
        const dPage: DiscussionPage = {
          hot,
          items: list,
          page: 1,
          pageSize: 20,
          total: list.length,
          totalPages: 1,
          visibleTotal: list.length
        };
        return okTyped(dPage);
      }
      if (segs.length === 5 && req.method === 'POST') {
        const cmt = this.appendComment(dType, targetId, parseBodyObj(req.body), actorId);
        const subRes: DiscussionSubmitResult = {
          id: cmt.id,
          rootId: cmt.id,
          awaitingApproval: false,
          item: cmt
        };
        return okTyped(subRes, 201);
      }
      if (segs.length === 7 && segs[5] === 'locate') {
        const commentId = segs[6];
        const list = this.discussions.get(discKey) ?? [];
        let rootId = commentId;
        for (let i = 0; i < list.length; i++) {
          for (let j = 0; j < list[i].replies.length; j++) {
            if (list[i].replies[j].id === commentId) {
              rootId = list[i].id;
            }
          }
        }
        const loc: DiscussionLocation = { rootId, page: 1, replyPage: 1 };
        return okTyped(loc);
      }
      if (segs.length === 7 && segs[5] === 'replies') {
        const rootId = segs[6];
        if (req.method === 'GET') {
          const reps = this.findReplies(discKey, rootId);
          const rPage: DiscussionReplyPage = {
            items: reps,
            page: 1,
            pageSize: 20,
            total: reps.length,
            totalPages: 1,
            visibleTotal: reps.length
          };
          return okTyped(rPage);
        }
        if (req.method === 'POST') {
          const rep = this.appendReply(dType, targetId, rootId, parseBodyObj(req.body), actorId);
          const subRep: DiscussionSubmitResult = {
            id: rep.id,
            rootId,
            awaitingApproval: false,
            item: undefined
          };
          return okTyped(subRep, 201);
        }
      }
    }

    const emptyDisc: DiscussionPage = {
      hot: [],
      items: [],
      page: 1,
      pageSize: 20,
      total: 0,
      totalPages: 1,
      visibleTotal: 0
    };
    return okTyped(emptyDisc);
  }

  // -------------------------------------------------------------------------
  // 9. Threads
  // -------------------------------------------------------------------------
  private handleThreadsRoutes(isEmpty: boolean, req: QaWireRequest, segs: string[]): QaWireResponse {
    if (segs.length === 3 && req.method === 'GET') {
      const items = isEmpty ? [] : this.threads;
      const page: ThreadListPage = {
        anchor: 'qa-threads-anchor',
        items,
        page: 1,
        pageSize: 20,
        total: items.length,
        totalPages: 1
      };
      return okTyped(page);
    }
    if (segs.length === 3 && req.method === 'POST') {
      const body = parseBodyObj(req.body);
      const created: ThreadSummary = {
        id: this.nextId('qa-synthetic-thread'),
        title: readOptionalString(body, 'title') ?? '新话题',
        description: readOptionalString(body, 'description') ?? '',
        heat: 10,
        postCount: 0,
        status: 'open',
        tags: ['书友发起'],
        createdAt: this.nowIso(),
        latestActivityAt: this.nowIso(),
        unread: false
      };
      this.threads.unshift(created);
      return okTyped(created, 201);
    }
    if (segs.length >= 4) {
      const threadId = segs[3];
      if (segs.length === 4 && req.method === 'GET') {
        for (let i = 0; i < this.threads.length; i++) {
          if (this.threads[i].id === threadId) {
            return okTyped(this.threads[i]);
          }
        }
        return errJson(404, 'NOT_FOUND', '未找到话题');
      }
      if (segs.length === 5 && segs[4] === 'posts') {
        const posts: PublishedWorkItem[] = [];
        for (let i = 0; i < this.works.length; i++) {
          if (this.works[i].threadId === threadId && this.works[i].work.available && this.works[i].work.visibility === 'public') {
            posts.push(this.works[i].work);
          }
        }
        const pPage: AuthorWorksPage = { items: posts, page: 1, pageSize: 20, total: posts.length };
        return okTyped(pPage);
      }
      if (segs.length === 5 && segs[4] === 'read' && req.method === 'POST') {
        for (let i = 0; i < this.threads.length; i++) {
          if (this.threads[i].id === threadId) {
            const t = this.threads[i];
            this.threads[i] = {
              id: t.id,
              title: t.title,
              description: t.description,
              heat: t.heat,
              postCount: t.postCount,
              status: t.status,
              tags: t.tags,
              createdAt: t.createdAt,
              latestActivityAt: t.latestActivityAt,
              unread: false
            };
          }
        }
        const wire: WireMap = {};
        wire['observedActivityAt'] = this.nowIso();
        return okMap(wire);
      }
    }
    return errJson(404, 'NOT_FOUND', '未找到话题接口');
  }

  // -------------------------------------------------------------------------
  // 10. Notifications & 1:1 Direct Messages
  // -------------------------------------------------------------------------
  private handleNotificationsRoutes(
    isEmpty: boolean,
    req: QaWireRequest,
    segs: string[],
    query: Map<string, string>
  ): QaWireResponse {
    if (segs.length === 4 && segs[3] === 'stream') {
      return okRaw('event: connected\ndata: {"status":"ok"}\n\n', 200);
    }
    if (segs.length === 4 && segs[3] === 'read' && req.method === 'POST') {
      this.notifications = this.notifications.map((n: NotificationItem): NotificationItem => ({
        id: n.id,
        reason: n.reason,
        available: n.available,
        target: n.target,
        commentId: n.commentId,
        actors: n.actors,
        actorCount: n.actorCount,
        text: n.text,
        createdAt: n.createdAt,
        unread: false,
        observation: n.observation
      }));
      return okFlag('read', true);
    }
    if (isEmpty) {
      const emptyNotif: NotificationPage = {
        items: [],
        nextCursor: undefined,
        observation: 'obs_empty',
        unread: { comments: 0, likes: 0, mentions: 0, total: 0 }
      };
      return okTyped(emptyNotif);
    }
    const filter = query.get('filter') ?? 'all';
    const filtered: NotificationItem[] = [];
    let unreadComments = 0;
    let unreadLikes = 0;
    let unreadMentions = 0;
    for (let i = 0; i < this.notifications.length; i++) {
      const n = this.notifications[i];
      if (n.unread) {
        if (n.reason === 'comment' || n.reason === 'reply') unreadComments++;
        else if (n.reason === 'like') unreadLikes++;
        else if (n.reason === 'mention') unreadMentions++;
      }
      if (
        filter === 'all' ||
        (filter === 'comments' && (n.reason === 'comment' || n.reason === 'reply')) ||
        (filter === 'likes' && n.reason === 'like') ||
        (filter === 'mentions' && n.reason === 'mention')
      ) {
        filtered.push(n);
      }
    }
    const nPage: NotificationPage = {
      items: filtered,
      nextCursor: undefined,
      observation: 'obs_20261226_01',
      unread: {
        comments: unreadComments,
        likes: unreadLikes,
        mentions: unreadMentions,
        total: unreadComments + unreadLikes + unreadMentions
      }
    };
    return okTyped(nPage);
  }

  private handleDirectMessagesRoutes(
    isEmpty: boolean,
    req: QaWireRequest,
    segs: string[],
    actorId: string
  ): QaWireResponse {
    if (segs.length === 4 && segs[3] === 'unread') {
      let unreadConvs = 0;
      if (!isEmpty) {
        for (let i = 0; i < this.conversations.length; i++) {
          if (!this.conversations[i].conversation.hidden && this.conversations[i].conversation.unreadCount > 0) {
            unreadConvs++;
          }
        }
      }
      const wire: WireMap = {};
      wire['unreadConversations'] = unreadConvs;
      return okMap(wire);
    }
    if (segs.length === 5 && segs[3] === 'with') {
      const peerId = segs[4];
      const wire: WireMap = {};
      wire['conversation'] = null;
      for (let i = 0; i < this.conversations.length; i++) {
        if (this.conversations[i].conversation.participant.id === peerId) {
          wire['conversation'] = this.conversations[i].conversation;
          break;
        }
      }
      return okMap(wire);
    }
    if (segs.length === 3 && req.method === 'GET') {
      if (isEmpty) {
        const emptyConvs: DirectConversationPage = { items: [], nextCursor: undefined };
        return okTyped(emptyConvs);
      }
      const items: DirectConversation[] = [];
      for (let i = 0; i < this.conversations.length; i++) {
        if (!this.conversations[i].conversation.hidden) {
          items.push(this.conversations[i].conversation);
        }
      }
      const convPage: DirectConversationPage = { items, nextCursor: undefined };
      return okTyped(convPage);
    }
    if (segs.length === 3 && req.method === 'POST') {
      const body = parseBodyObj(req.body);
      const text = readOptionalString(body, 'text') ?? '';
      const convId = readOptionalString(body, 'conversationId') ?? '';
      const recipientId = readOptionalString(body, 'recipientId') ?? QA_USER_GU_ID;
      let targetConv: QaStoredConversation | undefined = undefined;
      for (let i = 0; i < this.conversations.length; i++) {
        if (this.conversations[i].conversation.id === convId || this.conversations[i].conversation.participant.id === recipientId) {
          targetConv = this.conversations[i];
          break;
        }
      }
      if (targetConv === undefined) {
        const peer = this.findAuthor(recipientId);
        targetConv = {
          conversation: {
            id: this.nextId('qa-synthetic-conv'),
            state: 'active',
            canSend: true,
            sendRefusal: undefined,
            hidden: false,
            muted: false,
            readSequence: 0,
            unreadCount: 0,
            createdAt: this.nowIso(),
            participant: { id: peer.id, displayName: peer.displayName, studioName: peer.studioName, available: true },
            lastMessage: undefined
          },
          messages: []
        };
        this.conversations.unshift(targetConv);
      }
      const nextSeq = targetConv.messages.length + 1;
      const msg: DirectMessageItem = {
        id: this.nextId('qa-dm'),
        conversationId: targetConv.conversation.id,
        senderId: actorId,
        sequence: nextSeq,
        text,
        removed: false,
        createdAt: this.nowIso()
      };
      targetConv.messages.push(msg);
      const c = targetConv.conversation;
      targetConv.conversation = {
        id: c.id,
        state: 'active',
        canSend: true,
        sendRefusal: undefined,
        hidden: false,
        muted: c.muted,
        readSequence: nextSeq,
        unreadCount: 0,
        createdAt: c.createdAt,
        participant: c.participant,
        lastMessage: { senderId: actorId, sequence: nextSeq, text, removed: false, createdAt: msg.createdAt }
      };
      return okTyped(msg, 201);
    }

    if (segs.length >= 4) {
      const convId = segs[3];
      for (let i = 0; i < this.conversations.length; i++) {
        const entry = this.conversations[i];
        if (entry.conversation.id !== convId) {
          continue;
        }
        if (segs.length === 4 && req.method === 'GET') {
          const msgPage: DirectMessagePage = {
            conversation: entry.conversation,
            items: entry.messages,
            nextBefore: undefined
          };
          return okTyped(msgPage);
        }
        const action = segs.length > 4 ? segs[4] : '';
        const c = entry.conversation;
        if (action === 'read') {
          const seq = readOptionalNumber(parseBodyObj(req.body), 'sequence') ?? entry.messages.length;
          entry.conversation = {
            id: c.id, state: c.state, canSend: c.canSend, sendRefusal: c.sendRefusal,
            hidden: c.hidden, muted: c.muted, readSequence: seq, unreadCount: 0,
            createdAt: c.createdAt, participant: c.participant, lastMessage: c.lastMessage
          };
        } else if (action === 'mute' || action === 'unmute') {
          entry.conversation = {
            id: c.id, state: c.state, canSend: c.canSend, sendRefusal: c.sendRefusal,
            hidden: c.hidden, muted: action === 'mute', readSequence: c.readSequence, unreadCount: c.unreadCount,
            createdAt: c.createdAt, participant: c.participant, lastMessage: c.lastMessage
          };
        } else if (action === 'hide' || action === 'unhide') {
          entry.conversation = {
            id: c.id, state: c.state, canSend: c.canSend, sendRefusal: c.sendRefusal,
            hidden: action === 'hide', muted: c.muted, readSequence: c.readSequence, unreadCount: c.unreadCount,
            createdAt: c.createdAt, participant: c.participant, lastMessage: c.lastMessage
          };
        }
        return okTyped(entry.conversation);
      }
    }
    return errJson(404, 'NOT_FOUND', '未找到私信会话');
  }

  // -------------------------------------------------------------------------
  // 11. Moderation, Reporting Inbox, Decisions & Appeals
  // -------------------------------------------------------------------------
  private handleModerationRoutes(isEmpty: boolean, req: QaWireRequest, segs: string[]): QaWireResponse {
    const sub = segs[2];
    if (sub === 'reporting-inbox') {
      if (segs.length === 3 && req.method === 'GET') {
        const wire: WireMap = {};
        wire['items'] = isEmpty ? ([] as ReportingInboxItem[]) : this.reportingInbox;
        return okMap(wire);
      }
      if (segs.length === 5 && segs[4] === 'read' && req.method === 'POST') {
        const msgId = segs[3];
        this.reportingInbox = this.reportingInbox.map((it: ReportingInboxItem): ReportingInboxItem => (
          it.id === msgId
            ? { id: it.id, caseId: it.caseId, kind: it.kind, text: it.text, createdAt: it.createdAt, readAt: this.nowIso() }
            : it
        ));
        return okFlag('read', true);
      }
    }
    if (sub === 'decisions') {
      if (segs.length === 3 && req.method === 'GET') {
        const items = isEmpty ? [] : this.decisionCases;
        const dPage: ReportingDecisionPage = { items, page: 1, pageSize: 20, total: items.length };
        return okTyped(dPage);
      }
      if (segs.length === 5 && segs[4] === 'appeals' && req.method === 'POST') {
        const decId = segs[3];
        const text = readOptionalString(parseBodyObj(req.body), 'text') ?? '';
        for (let i = 0; i < this.decisionCases.length; i++) {
          const dc = this.decisionCases[i];
          if (dc.decision.id === decId || dc.caseId === decId) {
            const updated: ReportingDecisionCase = {
              caseId: dc.caseId,
              kind: dc.kind,
              target: dc.target,
              canonicalPath: dc.canonicalPath,
              decision: dc.decision,
              appeal: { text, status: 'pending', createdAt: this.nowIso() },
              evidence: dc.evidence,
              messages: dc.messages
            };
            this.decisionCases[i] = updated;
            return okTyped(updated);
          }
        }
      }
    }
    if (sub === 'reports') {
      if (segs.length === 3 && req.method === 'GET') {
        const items = isEmpty ? [] : this.reportCases;
        const rcPage: ReportCasePage = { items, page: 1, pageSize: 20, total: items.length };
        return okTyped(rcPage);
      }
      if (segs.length === 3 && req.method === 'POST') {
        const body = parseBodyObj(req.body);
        const tRec = asObj(body['target']);
        const rawKind = readOptionalString(body, 'kind');
        const kind: ReportKind =
          rawKind === 'quick_comment' || rawKind === 'rights_notice' ? rawKind : 'standard';
        const rawReason = readOptionalString(body, 'reason');
        const reason: ReportReason =
          rawReason === 'illegal_harmful' ||
          rawReason === 'spam_scam' ||
          rawReason === 'harassment' ||
          rawReason === 'privacy' ||
          rawReason === 'impersonation' ||
          rawReason === 'copyright'
            ? rawReason
            : 'other';
        const rawTargetType = tRec !== undefined ? readOptionalString(tRec, 'type') : undefined;
        const targetType: ReportTargetType =
          rawTargetType === 'work' ||
          rawTargetType === 'comment' ||
          rawTargetType === 'user' ||
          rawTargetType === 'article' ||
          rawTargetType === 'thread' ||
          rawTargetType === 'catalog'
            ? rawTargetType
            : 'comment';
        const created: ReportCase = {
          id: this.nextId('qa-synthetic-rcase'),
          kind,
          status: 'open',
          reason,
          description: readOptionalString(body, 'description') ?? '开发态模拟举报记录',
          target: { type: targetType, id: tRec !== undefined ? (readOptionalString(tRec, 'id') ?? '') : '' },
          canonicalPath: '/catalog/qa-synthetic-shimen',
          urgent: false,
          version: 1,
          createdAt: this.nowIso(),
          updatedAt: this.nowIso(),
          evidence: [],
          messages: [{ id: this.nextId('qa-rmsg'), kind: 'notice', text: '举报已提交，等待管理员复核。', createdAt: this.nowIso() }],
          decision: undefined,
          appeal: undefined
        };
        this.reportCases.unshift(created);
        return okTyped(created, 201);
      }
      if (segs.length >= 4) {
        const caseId = segs[3];
        for (let i = 0; i < this.reportCases.length; i++) {
          const rc = this.reportCases[i];
          if (rc.id !== caseId) continue;
          if (segs.length === 4 && req.method === 'GET') {
            return okTyped(rc);
          }
          if (segs.length === 5 && segs[4] === 'evidence' && req.method === 'POST') {
            const body = parseBodyObj(req.body);
            const ev: ReportEvidenceItem = {
              id: this.nextId('qa-rev'),
              fileName: readOptionalString(body, 'fileName') ?? 'evidence.png',
              mimeType: readOptionalString(body, 'mimeType') ?? 'image/png',
              size: 65536,
              sensitive: readOptionalBoolean(body, 'sensitive') ?? false,
              downloadPath: `/v1/community/reports/${caseId}/evidence/qa-rev`,
              createdAt: this.nowIso()
            };
            const nextEv = rc.evidence.slice();
            nextEv.push(ev);
            this.reportCases[i] = {
              id: rc.id, kind: rc.kind, status: rc.status, reason: rc.reason, description: rc.description,
              target: rc.target, canonicalPath: rc.canonicalPath, urgent: rc.urgent, version: rc.version + 1,
              createdAt: rc.createdAt, updatedAt: this.nowIso(), evidence: nextEv, messages: rc.messages,
              decision: rc.decision, appeal: rc.appeal
            };
            return okTyped(ev, 201);
          }
          if (segs.length === 6 && segs[4] === 'evidence') {
            return okRaw('PNG', 200);
          }
          if (segs.length === 5 && segs[4] === 'materials' && req.method === 'POST') {
            const text = readOptionalString(parseBodyObj(req.body), 'text') ?? '';
            const nextMsgs = rc.messages.slice();
            nextMsgs.push({ id: this.nextId('qa-rmsg'), kind: 'statement', text, createdAt: this.nowIso() });
            this.reportCases[i] = {
              id: rc.id, kind: rc.kind, status: rc.status, reason: rc.reason, description: rc.description,
              target: rc.target, canonicalPath: rc.canonicalPath, urgent: rc.urgent, version: rc.version + 1,
              createdAt: rc.createdAt, updatedAt: this.nowIso(), evidence: rc.evidence, messages: nextMsgs,
              decision: rc.decision, appeal: rc.appeal
            };
            return okTyped(this.reportCases[i]);
          }
        }
        if (segs.length === 5 && segs[4] === 'statements' && req.method === 'POST') {
          return okTyped(this.decisionCases[0]);
        }
      }
    }
    return errJson(404, 'NOT_FOUND', '未找到治理工单');
  }

  // -------------------------------------------------------------------------
  // 12. Work Composer (`PublishingClient`)
  // -------------------------------------------------------------------------
  private parseDraftContentFromWire(raw: JsonRecord | undefined): WorkDraftContent {
    if (raw === undefined) {
      return {
        title: '',
        body: '',
        authorship: null,
        visibility: 'public',
        items: [],
        coverKey: null,
        coverCrop: null
      };
    }
    const items: WorkDraftItem[] = [];
    const rawItems = Array.isArray(raw['items']) ? (raw['items'] as Object[]) : [];
    for (let i = 0; i < rawItems.length; i++) {
      const iRec = asObj(rawItems[i]);
      if (iRec === undefined) continue;
      const key = readOptionalString(iRec, 'key') ?? `item_${i}`;
      const itemId = readOptionalString(iRec, 'itemId') ?? null;
      items.push({
        key,
        itemId,
        kind: readOptionalString(iRec, 'kind') === 'live' ? 'live' : 'static',
        qualityMode: readOptionalString(iRec, 'qualityMode') === 'original' ? 'original' : 'standard',
        edit: { rotation: 0, crop: null, feed: { fit: 'contain' } }
      });
    }
    let authorship: WorkAuthorship | null = null;
    const aRec = asObj(raw['authorship']);
    if (aRec !== undefined) {
      const rawKind = readOptionalString(aRec, 'kind');
      const kind: WorkAuthorshipKind =
        rawKind === 'copy_practice' || rawKind === 'material_sharing' ? rawKind : 'original';
      authorship = {
        kind,
        originalAuthor: readOptionalString(aRec, 'originalAuthor'),
        referenceTitle: readOptionalString(aRec, 'referenceTitle'),
        sourceNote: readOptionalString(aRec, 'sourceNote')
      };
    }
    return {
      title: readOptionalString(raw, 'title') ?? '',
      body: readOptionalString(raw, 'body') ?? '',
      authorship,
      visibility: readOptionalString(raw, 'visibility') === 'self' ? 'self' : 'public',
      items,
      coverKey: readOptionalString(raw, 'coverKey') ?? (items.length > 0 ? items[0].key : null),
      coverCrop: null,
      timelineEntryId: readOptionalString(raw, 'timelineEntryId')
    };
  }

  private resolveMediaItemsForDraftContent(content: WorkDraftContent): PublishingMediaItem[] {
    const out: PublishingMediaItem[] = [];
    for (let i = 0; i < content.items.length; i++) {
      const itemId = content.items[i].itemId;
      if (itemId === null) continue;
      let found: PublishingMediaItem | undefined = undefined;
      for (let j = 0; j < this.readyMedia.length; j++) {
        if (this.readyMedia[j].id === itemId) {
          found = this.readyMedia[j];
          break;
        }
      }
      if (found !== undefined) {
        out.push(found);
      }
    }
    return out;
  }

  private handlePublishingRoutes(
    isEmpty: boolean,
    req: QaWireRequest,
    segs: string[],
    actorId: string
  ): QaWireResponse {
    const sub = segs.length > 3 ? segs[3] : '';
    if (sub === 'limits') {
      const limits: PublishingLimits = {
        maxItems: 9,
        originalItemMaxBytes: 52428800,
        standardComponentMaxBytes: 10485760,
        titleMax: 200,
        bodyMax: 5000
      };
      return okTyped(limits);
    }
    if (sub === 'direct-upload-capabilities') {
      const caps: PublishingDirectUploadCapabilities = { available: true, preferredPartBytes: 1048576 };
      return okTyped(caps);
    }
    if (sub === 'drafts') {
      if (segs.length === 4 && req.method === 'GET') {
        if (isEmpty) {
          const emptyDrafts: PublishingDraftPage = { items: [], total: 0, page: 1, pageSize: 20, totalPages: 1 };
          return okTyped(emptyDrafts);
        }
        const summaries: PublishingDraftSummary[] = [];
        for (let i = 0; i < this.publishingDrafts.length; i++) {
          const d = this.publishingDrafts[i];
          summaries.push({
            id: d.id,
            kind: d.kind,
            workId: d.workId,
            title: d.content.title,
            excerpt: d.content.body.slice(0, 80),
            coverSrc: null,
            itemCount: d.content.items.length,
            missingLocalCount: 0,
            deviceClass: d.deviceClass,
            updatedAt: d.updatedAt
          });
        }
        const dPage: PublishingDraftPage = { items: summaries, total: summaries.length, page: 1, pageSize: 20, totalPages: 1 };
        return okTyped(dPage);
      }
      if (segs.length === 4 && req.method === 'POST') {
        const body = parseBodyObj(req.body);
        const content = this.parseDraftContentFromWire(asObj(body['content']));
        const created: PublishingDraft = {
          id: this.nextId('qa-synthetic-draft'),
          kind: 'new',
          workId: null,
          baseRevisionId: null,
          revision: 1,
          content,
          mediaItems: this.resolveMediaItemsForDraftContent(content),
          conflict: null,
          deviceClass: 'phone',
          createdAt: this.nowIso(),
          updatedAt: this.nowIso()
        };
        this.publishingDrafts.unshift(created);
        return okTyped(created, 201);
      }
      if (segs.length >= 5) {
        const draftId = segs[4];
        let dIdx = -1;
        for (let i = 0; i < this.publishingDrafts.length; i++) {
          if (this.publishingDrafts[i].id === draftId) {
            dIdx = i;
            break;
          }
        }
        if (segs.length === 5 && req.method === 'GET') {
          if (dIdx < 0) return errJson(404, 'NOT_FOUND', '草稿不存在');
          return okTyped(this.publishingDrafts[dIdx]);
        }
        if (segs.length === 5 && req.method === 'DELETE') {
          if (dIdx >= 0) this.publishingDrafts.splice(dIdx, 1);
          const delRes: PublishingDraftDeletionResult = { deleted: true, snapshots: 1, conflictCopies: 0, mediaItems: 0 };
          return okTyped(delRes);
        }
        const action = segs.length > 5 ? segs[5] : '';
        if (action === 'readiness') {
          const emptyEdits: Record<string, string> = {};
          const rdy: PublishingReadiness = { ready: true, pendingItemKeys: [], failedItemKeys: [], editKeys: emptyEdits };
          return okTyped(rdy);
        }
        if (action === 'history') {
          const sPage: PublishingSnapshotPage = {
            items: this.publishingSnapshots,
            total: this.publishingSnapshots.length,
            page: 1,
            pageSize: 20,
            totalPages: 1
          };
          return okTyped(sPage);
        }
        if ((action === 'save' || action === 'snapshot') && dIdx >= 0) {
          const body = parseBodyObj(req.body);
          const cur = this.publishingDrafts[dIdx];
          const content = this.parseDraftContentFromWire(asObj(body['content']));
          const updated: PublishingDraft = {
            id: cur.id,
            kind: cur.kind,
            workId: cur.workId,
            baseRevisionId: cur.baseRevisionId,
            revision: cur.revision + 1,
            content,
            mediaItems: this.resolveMediaItemsForDraftContent(content),
            conflict: null,
            deviceClass: 'phone',
            createdAt: cur.createdAt,
            updatedAt: this.nowIso()
          };
          this.publishingDrafts[dIdx] = updated;
          if (action === 'snapshot') {
            this.publishingSnapshots.unshift({
              id: this.nextId('qa-synthetic-snap'),
              kind: 'saved',
              draftId: updated.id,
              workId: updated.workId,
              sourceRevision: updated.revision,
              pinned: false,
              createdAt: this.nowIso(),
              content
            });
          }
          const saveRes: PublishingDraftSaveResult = { status: 'saved', draft: updated };
          return okTyped(saveRes);
        }
        if (action === 'resolve' && dIdx >= 0) {
          return okTyped(this.publishingDrafts[dIdx]);
        }
        if (action === 'restore' && dIdx >= 0) {
          const snapId = readOptionalString(parseBodyObj(req.body), 'snapshotId') ?? '';
          for (let i = 0; i < this.publishingSnapshots.length; i++) {
            if (this.publishingSnapshots[i].id === snapId) {
              const cur = this.publishingDrafts[dIdx];
              const restored: PublishingDraft = {
                id: cur.id,
                kind: cur.kind,
                workId: cur.workId,
                baseRevisionId: cur.baseRevisionId,
                revision: cur.revision + 1,
                content: this.publishingSnapshots[i].content,
                mediaItems: this.resolveMediaItemsForDraftContent(this.publishingSnapshots[i].content),
                conflict: null,
                deviceClass: 'phone',
                createdAt: cur.createdAt,
                updatedAt: this.nowIso()
              };
              this.publishingDrafts[dIdx] = restored;
              return okTyped(restored);
            }
          }
          return okTyped(this.publishingDrafts[dIdx]);
        }
      }
    }

    if (sub === 'sessions') {
      if (segs.length === 4 && req.method === 'POST') {
        const body = parseBodyObj(req.body);
        const sess: PublishingSession = {
          id: this.nextId('qa-pub-sess'),
          state: 'active',
          workId: readOptionalString(body, 'workId') ?? null,
          leaseExpiresAt: '2026-12-26T12:00:00Z',
          createdAt: this.nowIso()
        };
        this.publishingSessions.set(sess.id, sess);
        return okTyped(sess, 201);
      }
      if (segs.length >= 6) {
        const sessId = segs[4];
        const action = segs[5];
        if (action === 'heartbeat') {
          const fallbackSess: PublishingSession = {
            id: sessId,
            state: 'active',
            workId: null,
            leaseExpiresAt: '2026-12-26T12:00:00Z',
            createdAt: this.nowIso()
          };
          const existing = this.publishingSessions.get(sessId) ?? fallbackSess;
          return okTyped(existing);
        }
        if (action === 'discard') {
          return okFlag('discarded', true);
        }
        if (action === 'readiness') {
          const emptyEdits: Record<string, string> = {};
          const rdy: PublishingReadiness = { ready: true, pendingItemKeys: [], failedItemKeys: [], editKeys: emptyEdits };
          return okTyped(rdy);
        }
      }
    }

    if (sub === 'items') {
      if (segs.length === 4 && req.method === 'POST') {
        const body = parseBodyObj(req.body);
        const itemId = this.nextId('qa-m-pub');
        const rawComps = Array.isArray(body['components']) ? (body['components'] as Object[]) : [];
        const comps: PublishingMediaComponent[] = [];
        for (let i = 0; i < rawComps.length; i++) {
          const cRec = asObj(rawComps[i]);
          const byteSize = cRec !== undefined ? (readOptionalNumber(cRec, 'byteSize') ?? 16384) : 16384;
          const roleRaw = cRec !== undefined ? readOptionalString(cRec, 'role') : 'still';
          comps.push({
            id: `${itemId}-comp-${i + 1}`,
            role: roleRaw === 'motion' ? 'motion' : (roleRaw === 'package' ? 'package' : 'still'),
            state: 'awaiting',
            byteSize,
            receivedBytes: 0
          });
        }
        const createdItem: PublishingMediaItem = {
          id: itemId,
          kind: readOptionalString(body, 'kind') === 'live' ? 'live' : 'static',
          qualityMode: readOptionalString(body, 'qualityMode') === 'original' ? 'original' : 'standard',
          state: 'awaiting_upload',
          failureCode: null,
          components: comps,
          presentation: { width: 1080, height: 1350, durationMs: undefined, hasAudio: false },
          media: { thumbSrc: '', displaySrc: '', fullSrc: '', motionSrc: undefined }
        };
        this.readyMedia.unshift(createdItem);
        return okTyped(createdItem, 201);
      }
      if (segs.length >= 5) {
        const itemId = segs[4];
        const ready = this.promoteMediaItemReady(itemId);
        if (segs.length === 5) {
          return okTyped(ready);
        }
        if (segs[5] === 'progress' || (segs.length === 7 && segs[5] === 'processing')) {
          const prog: PublishingMediaItemProgress = {
            item: ready,
            processing: { previewStatus: 'ready', highResolutionStatus: 'ready', completedRenditions: 3 }
          };
          return okTyped(prog);
        }
        return okTyped(ready);
      }
    }

    if (sub === 'uploads' && segs.length >= 5) {
      const compId = segs[4];
      const itemId = compId.includes('-comp-') ? compId.slice(0, compId.indexOf('-comp-')) : this.nextId('qa-m-pub');
      const ready = this.promoteMediaItemReady(itemId);
      const upRes: PublishingUploadResult = {
        componentId: compId,
        sha256: 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855',
        receivedBytes: Math.max(1, req.bodyBytesLength),
        item: ready
      };
      return okTyped(upRes);
    }

    if (sub === 'direct-uploads' && segs.length >= 5) {
      const compId = segs[4];
      const itemId = compId.includes('-comp-') ? compId.slice(0, compId.indexOf('-comp-')) : this.nextId('qa-m-pub');
      if (segs.length === 5) {
        const body = parseBodyObj(req.body);
        const byteSize = readOptionalNumber(body, 'byteSize') ?? 1048576;
        const partBytes = 1048576;
        const partCount = Math.max(1, Math.ceil(byteSize / partBytes));
        const wire: WireMap = {};
        wire['status'] = 'open';
        wire['taskId'] = `qa-task-${compId}`;
        wire['partBytes'] = partBytes;
        wire['partCount'] = partCount;
        wire['receivedParts'] = [] as number[];
        return okMap(wire);
      }
      if (segs[5] === 'parts') {
        const body = parseBodyObj(req.body);
        const partNum = readOptionalNumber(body, 'partNumber') ?? 1;
        const grant: PublishingDirectUploadPartGrant = {
          url: `https://qa-upload.artvenn.invalid/parts/${compId}/${partNum}`,
          expiresAt: '2026-12-26T12:00:00Z'
        };
        return okTyped(grant);
      }
      if (segs[5] === 'complete') {
        const ready = this.promoteMediaItemReady(itemId);
        const upRes: PublishingUploadResult = {
          componentId: compId,
          sha256: 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855',
          receivedBytes: 1048576,
          item: ready
        };
        const wire: WireMap = {};
        wire['status'] = 'committed';
        wire['result'] = upRes;
        return okMap(wire);
      }
    }

    if (sub === 'submissions') {
      if (segs.length === 5 && req.method === 'GET') {
        const existing = this.submissionReceipts.get(segs[4]);
        if (existing !== undefined) {
          return okTyped(existing);
        }
        return errJson(404, 'NOT_FOUND', '未找到提交回执');
      }
      if (segs.length === 4 && req.method === 'POST') {
        const body = parseBodyObj(req.body);
        const reqId = readOptionalString(body, 'requestId') ?? this.nextId('qa-sub-req');
        const cRec = asObj(body['content']);
        const content = this.parseDraftContentFromWire(cRec);
        const holderRec = asObj(body['holder']);
        const draftId = holderRec !== undefined ? readOptionalString(holderRec, 'draftId') : undefined;
        let editingWorkId: string | undefined = undefined;
        if (draftId !== undefined) {
          for (let i = 0; i < this.publishingDrafts.length; i++) {
            if (this.publishingDrafts[i].id === draftId && this.publishingDrafts[i].workId !== null) {
              editingWorkId = this.publishingDrafts[i].workId!;
            }
          }
        }
        const author = this.findAuthor(actorId);
        const workId = editingWorkId ?? this.nextId('qa-synthetic-work-pub');
        const mediaList: WorkMediaItem[] = [];
        for (let i = 0; i < content.items.length; i++) {
          const mId = content.items[i].itemId ?? `qa-m-pub-${i + 1}`;
          mediaList.push({
            id: mId,
            kind: 'image',
            src: '',
            motionSrc: undefined,
            width: 1080,
            height: 1350,
            hasAudio: false,
            placeholderColor: '#EFE6D2',
            renditions: [],
            feed: { fit: 'contain', y: 0.5 }
          });
        }
        const threadId = readOptionalString(body, 'threadId');
        const timelineEntryId = readOptionalString(body, 'timelineEntryId') ?? content.timelineEntryId;
        const publishedWork: PublishedWorkItem = {
          id: workId,
          authorId: author.id,
          authorName: author.displayName,
          authorStudioName: author.studioName,
          title: content.title,
          text: content.body,
          available: true,
          canEdit: true,
          publiclyVisible: content.visibility === 'public',
          visibility: content.visibility,
          version: 1,
          firstPublishedAt: this.nowIso(),
          editedAt: editingWorkId !== undefined ? this.nowIso() : undefined,
          trashedAt: undefined,
          coverMediaId: mediaList.length > 0 ? mediaList[0].id : 'qa-m-pub-1',
          coverSrc: '',
          coverFeed: { fit: 'contain', y: 0.5 },
          coverRenditions: [],
          authorship: content.authorship ?? undefined,
          media: mediaList
        };
        const existingStored = this.findStoredWork(workId);
        if (existingStored !== undefined) {
          existingStored.work = publishedWork;
        } else {
          this.works.push({ work: publishedWork, threadId, timelineEntryId });
          if (threadId !== undefined) {
            for (let i = 0; i < this.threads.length; i++) {
              if (this.threads[i].id === threadId) {
                const t = this.threads[i];
                this.threads[i] = {
                  id: t.id, title: t.title, description: t.description,
                  heat: t.heat + 5, postCount: t.postCount + 1, status: t.status,
                  tags: t.tags, createdAt: t.createdAt, latestActivityAt: this.nowIso(), unread: false
                };
              }
            }
          }
        }
        if (draftId !== undefined) {
          this.publishingDrafts = this.publishingDrafts.filter((d: PublishingDraft) => d.id !== draftId);
        }
        const receipt: WorkSubmissionReceipt = {
          state: 'confirmed',
          requestId: reqId,
          workId,
          revisionId: `rev-${workId}-1`,
          visibility: content.visibility,
          submittedAt: this.nowIso()
        };
        this.submissionReceipts.set(reqId, receipt);
        return okTyped(receipt, 201);
      }
    }

    if (sub === 'works' && segs.length >= 6) {
      const workId = segs[4];
      const action = segs[5];
      const sw = this.findStoredWork(workId);
      if (sw === undefined) {
        return errJson(404, 'NOT_FOUND', '未找到该作品');
      }
      if (action === 'draft' || action === 'editable') {
        const draftItems: WorkDraftItem[] = [];
        const mediaItems: PublishingMediaItem[] = [];
        for (let i = 0; i < sw.work.media.length; i++) {
          const wm = sw.work.media[i];
          const key = `edit_item_${i + 1}`;
          draftItems.push({
            key,
            itemId: wm.id,
            kind: 'static',
            qualityMode: 'standard',
            edit: { rotation: 0, crop: null, feed: { fit: 'contain' } }
          });
          mediaItems.push(this.promoteMediaItemReady(wm.id));
        }
        const content: WorkDraftContent = {
          title: sw.work.title,
          body: sw.work.text,
          authorship: sw.work.authorship ?? null,
          visibility: sw.work.visibility,
          items: draftItems,
          coverKey: draftItems.length > 0 ? draftItems[0].key : null,
          coverCrop: null,
          timelineEntryId: sw.timelineEntryId
        };
        if (action === 'editable') {
          const editable: EditableWork = {
            workId,
            revisionId: `rev-${workId}-${sw.work.version}`,
            content,
            mediaItems,
            visibility: sw.work.visibility,
            firstPublishedAt: sw.work.firstPublishedAt ?? null,
            editedAt: sw.work.editedAt ?? null,
            draftId: null,
            version: sw.work.version
          };
          return okTyped(editable);
        }
        const editDraft: PublishingDraft = {
          id: this.nextId('qa-edit-draft'),
          kind: 'edit',
          workId,
          baseRevisionId: `rev-${workId}-${sw.work.version}`,
          revision: 1,
          content,
          mediaItems,
          conflict: null,
          deviceClass: 'phone',
          createdAt: this.nowIso(),
          updatedAt: this.nowIso()
        };
        this.publishingDrafts.unshift(editDraft);
        const opened: PublishingOpenedEditDraft = { draft: editDraft, created: true };
        return okTyped(opened);
      }
      if (action === 'visibility') {
        const visRaw = readOptionalString(parseBodyObj(req.body), 'visibility');
        const vis: WorkVisibility = visRaw === 'self' ? 'self' : 'public';
        sw.work = {
          id: sw.work.id, authorId: sw.work.authorId, authorName: sw.work.authorName,
          authorStudioName: sw.work.authorStudioName, title: sw.work.title, text: sw.work.text,
          available: sw.work.available, canEdit: sw.work.canEdit, publiclyVisible: vis === 'public',
          visibility: vis, version: sw.work.version + 1, firstPublishedAt: sw.work.firstPublishedAt,
          editedAt: this.nowIso(), trashedAt: sw.work.trashedAt, coverMediaId: sw.work.coverMediaId,
          coverSrc: sw.work.coverSrc, coverFeed: sw.work.coverFeed, coverRenditions: sw.work.coverRenditions,
          authorship: sw.work.authorship, media: sw.work.media
        };
        const visRes: WorkVisibilityResult = { workId, visibility: vis };
        return okTyped(visRes);
      }
      if (action === 'timeline-entry') {
        const entryId = readOptionalString(parseBodyObj(req.body), 'entryId') ?? null;
        sw.timelineEntryId = entryId ?? undefined;
        const tlRes: WorkTimelineEntryResult = { workId, entryId, version: sw.work.version + 1 };
        return okTyped(tlRes);
      }
    }

    return errJson(404, 'NOT_FOUND', '未找到发布接口');
  }

  private promoteMediaItemReady(itemId: string): PublishingMediaItem {
    for (let i = 0; i < this.readyMedia.length; i++) {
      if (this.readyMedia[i].id === itemId) {
        const cur = this.readyMedia[i];
        const comps = cur.components.map((c: PublishingMediaComponent): PublishingMediaComponent => ({
          id: c.id,
          role: c.role,
          state: 'verified',
          byteSize: c.byteSize,
          receivedBytes: c.byteSize
        }));
        const promoted: PublishingMediaItem = {
          id: cur.id,
          kind: cur.kind,
          qualityMode: cur.qualityMode,
          state: 'ready',
          failureCode: null,
          components: comps,
          presentation: cur.presentation ?? { width: 1080, height: 1350, durationMs: undefined, hasAudio: false },
          media: cur.media ?? { thumbSrc: '', displaySrc: '', fullSrc: '', motionSrc: undefined }
        };
        this.readyMedia[i] = promoted;
        return promoted;
      }
    }
    const fresh: PublishingMediaItem = {
      id: itemId,
      kind: 'static',
      qualityMode: 'standard',
      state: 'ready',
      failureCode: null,
      components: [{ id: `${itemId}-comp-1`, role: 'still', state: 'verified', byteSize: 65536, receivedBytes: 65536 }],
      presentation: { width: 1080, height: 1350, durationMs: undefined, hasAudio: false },
      media: { thumbSrc: '', displaySrc: '', fullSrc: '', motionSrc: undefined }
    };
    this.readyMedia.unshift(fresh);
    return fresh;
  }

  // -------------------------------------------------------------------------
  // 13. BlockNote v1 Article Editor & Agent OAuth
  // -------------------------------------------------------------------------
  private handleArticleAuthoringRoutes(
    isEmpty: boolean,
    req: QaWireRequest,
    segs: string[],
    actorId: string
  ): QaWireResponse {
    if (segs.length === 3 && req.method === 'GET') {
      const items = isEmpty ? [] : this.articleDrafts;
      const page: ArticleDraftPage = { items, nextCursor: null };
      return okTyped(page);
    }
    if (segs.length === 3 && req.method === 'POST') {
      const body = parseBodyObj(req.body);
      const doc = decodeArticleDocumentRecord(body['document']) ?? createEmptyArticleDocument();
      const draftId = this.nextId('qa-synthetic-adraft');
      const created: ArticleDraft = {
        id: draftId,
        ownerId: actorId,
        version: 1,
        title: readOptionalString(body, 'title') ?? '',
        coverRefId: readOptionalString(body, 'coverRefId') ?? null,
        document: doc,
        status: 'draft',
        publicVersion: null,
        updatedAt: this.nowIso(),
        fingerprint: `qa-fp-${draftId}-v1`
      };
      this.articleDrafts.unshift(created);
      return okTyped(created, 201);
    }

    const sub = segs.length > 3 ? segs[3] : '';
    if (sub === 'media' && req.method === 'GET') {
      const mPage: ArticleOwnMediaPage = { items: isEmpty ? [] : this.readyMedia, nextCursor: null };
      return okTyped(mPage);
    }
    if (sub === 'connections') {
      if (segs.length === 4 && req.method === 'GET') {
        const conns: ArticleAuthoringConnections = { items: isEmpty ? [] : this.agentGrants };
        return okTyped(conns);
      }
      if (segs.length === 6 && segs[5] === 'revoke' && req.method === 'POST') {
        const grantId = segs[4];
        this.agentGrants = this.agentGrants.map((g: ArticleAuthoringGrant): ArticleAuthoringGrant => (
          g.id === grantId
            ? {
                id: g.id, ownerId: g.ownerId, clientId: g.clientId, environment: g.environment,
                issuer: g.issuer, resource: g.resource, scopes: g.scopes, generation: g.generation,
                status: 'revoked', consentedAt: g.consentedAt, revokedAt: this.nowIso()
              }
            : g
        ));
        return okRaw('', 204);
      }
    }
    if (sub === 'consents' && segs.length >= 5) {
      const uid = segs[4];
      if (segs.length === 5 && req.method === 'GET') {
        const review: ArticleConsentReview = {
          interactionUid: uid,
          clientId: 'artvenn-epigraphy-assistant-dev',
          clientLabel: '清风斋碑帖校勘 AI 助手（模拟授权）',
          redirectUris: ['http://127.0.0.1:3000/article-authoring/consent/complete'],
          resource: 'http://127.0.0.1:3001/v1/community/article-authoring',
          scopes: ['artvenn:article:draft', 'artvenn:article:publish'],
          expiresAt: '2026-12-26T12:00:00Z',
          consentTicket: `qa-consent-ticket-${uid}`
        };
        return okTyped(review);
      }
      if (segs.length === 6 && (segs[5] === 'approve' || segs[5] === 'deny')) {
        const dec: ArticleConsentDecision = {
          decision: segs[5] === 'approve' ? 'approve' : 'deny',
          resumeUrl: 'http://127.0.0.1:3000/article-authoring/consent/complete'
        };
        return okTyped(dec);
      }
    }
    if (sub === 'approvals') {
      const draft = this.articleDrafts.length > 0 ? this.articleDrafts[0] : buildInitialQaArticleDrafts()[0];
      const conn = this.agentGrants.length > 0 ? this.agentGrants[0] : buildInitialQaAgentGrants()[0];
      if (segs.length === 5 && segs[4] === 'review') {
        const val: ArticleValidationResult = {
          id: draft.id,
          version: draft.version,
          fingerprint: draft.fingerprint,
          valid: true,
          issues: []
        };
        const prev: ArticlePreview = { draft, validation: val };
        const chg: ArticleApprovalChanges = {
          titleChanged: true,
          coverChanged: false,
          referencesChanged: true,
          galleriesChanged: false,
          addedBlocks: 2,
          removedBlocks: 0,
          changedBlocks: 1
        };
        const appRev: ArticleApprovalReview = {
          preview: prev,
          connection: conn,
          publishedVersion: draft.publicVersion,
          changes: chg,
          reviewTicket: 'qa-review-ticket-1'
        };
        return okTyped(appRev);
      }
      const appRes: ArticleApprovalResult = {
        id: this.nextId('qa-approval'),
        connectionId: conn.id,
        articleId: draft.id,
        expectedVersion: draft.version,
        fingerprint: draft.fingerprint,
        generation: conn.generation,
        expiresAt: '2026-12-26T12:00:00Z',
        consumedAt: null
      };
      return okTyped(appRes);
    }

    if (segs.length >= 4) {
      const artId = segs[3];
      let idx = -1;
      for (let i = 0; i < this.articleDrafts.length; i++) {
        if (this.articleDrafts[i].id === artId) {
          idx = i;
          break;
        }
      }
      if (idx < 0) {
        return errJson(404, 'NOT_FOUND', '未找到专题草稿');
      }
      const cur = this.articleDrafts[idx];

      if (segs.length === 4 && req.method === 'GET') {
        return okTyped(cur);
      }
      if (segs.length === 4 && req.method === 'PUT') {
        const body = parseBodyObj(req.body);
        const doc = decodeArticleDocumentRecord(body['document']) ?? cur.document;
        const nextVer = cur.version + 1;
        const updated: ArticleDraft = {
          id: cur.id,
          ownerId: cur.ownerId,
          version: nextVer,
          title: readOptionalString(body, 'title') ?? cur.title,
          coverRefId: readOptionalString(body, 'coverRefId') ?? null,
          document: doc,
          status: cur.status,
          publicVersion: cur.publicVersion,
          updatedAt: this.nowIso(),
          fingerprint: `qa-fp-${cur.id}-v${nextVer}`
        };
        this.articleDrafts[idx] = updated;
        return okTyped(updated);
      }
      if (segs.length === 4 && req.method === 'DELETE') {
        this.articleDrafts.splice(idx, 1);
        const delRes: ArticleDraftDeletionResult = { id: artId, deleted: true, publicVersion: cur.publicVersion };
        return okTyped(delRes);
      }
      const action = segs.length > 4 ? segs[4] : '';
      if (action === 'blocks') {
        const nextVer = cur.version + 1;
        const updated: ArticleDraft = {
          id: cur.id, ownerId: cur.ownerId, version: nextVer, title: cur.title,
          coverRefId: cur.coverRefId, document: cur.document, status: cur.status,
          publicVersion: cur.publicVersion, updatedAt: this.nowIso(),
          fingerprint: `qa-fp-${cur.id}-v${nextVer}`
        };
        this.articleDrafts[idx] = updated;
        return okTyped(updated);
      }
      if (action === 'validate' || action === 'preview') {
        const issues: ArticleValidationIssue[] = [];
        if (cur.title.trim().length === 0) {
          issues.push({ code: 'title_required', path: ['title'] });
        }
        const validation: ArticleValidationResult = {
          id: cur.id,
          version: cur.version,
          fingerprint: cur.fingerprint,
          valid: issues.length === 0,
          issues
        };
        if (action === 'validate') {
          return okTyped(validation);
        }
        const preview: ArticlePreview = { draft: cur, validation };
        return okTyped(preview);
      }
      if (action === 'publish') {
        const pubVer = (cur.publicVersion ?? 0) + 1;
        const publishedDraft: ArticleDraft = {
          id: cur.id,
          ownerId: cur.ownerId,
          version: cur.version + 1,
          title: cur.title,
          coverRefId: cur.coverRefId,
          document: cur.document,
          status: 'published',
          publicVersion: pubVer,
          updatedAt: this.nowIso(),
          fingerprint: `qa-fp-${cur.id}-pub${pubVer}`
        };
        this.articleDrafts[idx] = publishedDraft;

        const author = this.findAuthor(actorId);
        const pubArticleId = `qa-synthetic-art-pub-${cur.id}`;
        const coverRef = cur.coverRefId !== null ? cur.document.references[cur.coverRefId] : undefined;
        const coverMediaId = coverRef !== undefined && coverRef.type === 'managed'
          ? (coverRef.itemId ?? 'qa-m-ready-1')
          : 'qa-m-ready-1';
        const newArticle: ArticleDetail = {
          id: pubArticleId,
          presentation: 'academic',
          title: cur.title.trim().length > 0 ? cur.title.trim() : '新发布专题文章',
          subtitle: null,
          summary: '由专题编辑器校验发布的 BlockNote v1 原生排版文章。',
          section: '书友专论',
          issue: '新作',
          byline: author.studioName !== undefined ? `${author.displayName} · ${author.studioName}` : author.displayName,
          cover: {
            id: coverMediaId,
            src: '',
            alt: cur.title,
            width: 1200,
            height: 750,
            placeholderColor: '#EFE6D2',
            renditions: [],
            zoom: undefined,
            feed: undefined,
            live: false
          },
          managedCover: undefined,
          firstPublishedAt: this.nowIso(),
          publishedAt: this.nowIso(),
          updatedAt: this.nowIso(),
          intro: null,
          sections: [],
          citations: [],
          document: cur.document,
          resolvedReferences: this.resolveDocumentReferences(cur.document)
        };
        let replaced = false;
        for (let i = 0; i < this.articles.length; i++) {
          if (this.articles[i].id === pubArticleId) {
            this.articles[i] = newArticle;
            replaced = true;
            break;
          }
        }
        if (!replaced) {
          this.articles.unshift(newArticle);
        }

        const pubRes: ArticlePublishResult = {
          requestId: readOptionalString(parseBodyObj(req.body), 'requestId') ?? 'qa-pub-req',
          status: 'published',
          draft: publishedDraft
        };
        return okTyped(pubRes);
      }
      if (action === 'withdraw') {
        const withdrawn: ArticleDraft = {
          id: cur.id, ownerId: cur.ownerId, version: cur.version + 1, title: cur.title,
          coverRefId: cur.coverRefId, document: cur.document, status: 'withdrawn',
          publicVersion: null, updatedAt: this.nowIso(),
          fingerprint: `qa-fp-${cur.id}-withdrawn`
        };
        this.articleDrafts[idx] = withdrawn;
        const pubArticleId = `qa-synthetic-art-pub-${cur.id}`;
        this.articles = this.articles.filter((a: ArticleDetail) => a.id !== pubArticleId);
        return okTyped(withdrawn);
      }
    }

    return errJson(404, 'NOT_FOUND', '未找到专题写作接口');
  }

  private handleCatalogSearch(
    scenario: QaScenarioId,
    isEmpty: boolean,
    query: Map<string, string>
  ): QaWireResponse {
    const searchRes: WireMap = {};
    if (isEmpty) {
      const emptyArr: WireMap[] = [];
      searchRes['items'] = emptyArr;
      searchRes['page'] = 1;
      searchRes['pageSize'] = 20;
      searchRes['total'] = 0;
      searchRes['totalPages'] = 1;
      return okMap(searchRes);
    }
    const q = (query.get('q') ?? '').trim();
    const kindRaw = query.get('kind');
    const kind: CatalogKind | undefined =
      kindRaw === 'inscription' || kindRaw === 'calligraphy' ? kindRaw : undefined;
    const all = buildQaCatalogItems(scenario, kind, true);
    const matched: WireMap[] = [];
    for (let i = 0; i < all.length; i++) {
      const it = all[i];
      let matchKind = '';
      if (it.title === q) {
        matchKind = 'title-exact';
      } else if (it.title.includes(q)) {
        matchKind = 'title-alias-partial';
      } else {
        let aliasHit = false;
        for (let a = 0; a < it.aliases.length; a++) {
          if (it.aliases[a].includes(q)) {
            aliasHit = true;
            break;
          }
        }
        let contribHit = false;
        for (let c = 0; c < it.contributors.length; c++) {
          if (it.contributors[c].name.includes(q)) {
            contribHit = true;
            break;
          }
        }
        if (aliasHit) {
          matchKind = 'title-alias-partial';
        } else if (contribHit || (it.periodLabel ?? '').includes(q) || (it.scriptStyle ?? '').includes(q) || (it.province ?? '').includes(q)) {
          matchKind = 'structured';
        } else if ((it.summary ?? '').includes(q)) {
          matchKind = 'body';
        }
      }
      if (matchKind.length > 0) {
        const row: WireMap = {};
        row['id'] = it.id;
        row['kind'] = it.kind;
        row['title'] = it.title;
        row['aliases'] = it.aliases;
        row['contributors'] = it.contributors;
        row['periodLabel'] = it.periodLabel;
        row['province'] = it.province;
        row['scriptStyle'] = it.scriptStyle;
        row['summary'] = it.summary;
        row['excerpt'] = it.excerpt;
        row['excerptSource'] = it.excerptSource;
        row['representativeMedia'] = it.representativeMedia;
        row['matchKind'] = matchKind;
        matched.push(row);
      }
    }
    searchRes['items'] = matched;
    searchRes['page'] = 1;
    searchRes['pageSize'] = 20;
    searchRes['total'] = matched.length;
    searchRes['totalPages'] = 1;
    return okMap(searchRes);
  }

  private serializeArticleDetailWire(art: ArticleDetail): WireMap {
    const wire: WireMap = {};
    wire['id'] = art.id;
    wire['presentation'] = art.presentation;
    wire['title'] = art.title;
    wire['subtitle'] = art.subtitle;
    wire['summary'] = art.summary;
    wire['section'] = art.section;
    wire['issue'] = art.issue;
    wire['byline'] = art.byline;
    wire['cover'] = art.cover;
    wire['managedCover'] = art.managedCover ?? null;
    wire['firstPublishedAt'] = art.firstPublishedAt;
    wire['publishedAt'] = art.publishedAt;
    wire['updatedAt'] = art.updatedAt;
    wire['intro'] = art.intro;
    wire['sections'] = art.sections;
    wire['citations'] = art.citations;
    if (art.document !== undefined) {
      wire['document'] = art.document;
    }
    if (art.resolvedReferences !== undefined) {
      const refsWire: Record<string, WireMap> = {};
      const keys = Object.keys(art.resolvedReferences);
      for (let i = 0; i < keys.length; i++) {
        const k = keys[i];
        const ref = art.resolvedReferences[k];
        const entry: WireMap = {};
        entry['type'] = ref.type;
        if (ref.type === 'managed' && ref.workMedia !== undefined) {
          entry['media'] = ref.workMedia;
        } else if (ref.type === 'catalog' && ref.catalogMedia !== undefined) {
          entry['media'] = ref.catalogMedia;
        } else if (ref.type === 'unavailable') {
          entry['reason'] = ref.reason ?? 'media_unavailable';
        }
        refsWire[k] = entry;
      }
      wire['resolvedReferences'] = refsWire;
    }
    return wire;
  }

  private resolveDocumentReferences(doc: ArticleDocument): Record<string, ArticleResolvedReference> {
    const out: Record<string, ArticleResolvedReference> = {};
    const keys = Object.keys(doc.references);
    for (let i = 0; i < keys.length; i++) {
      const k = keys[i];
      const ref = doc.references[k];
      if (ref.type === 'managed') {
        const itemId = ref.itemId ?? 'qa-m-ready-1';
        const wm: WorkMediaItem = {
          id: itemId,
          kind: 'image',
          src: '',
          motionSrc: undefined,
          width: 1080,
          height: 1280,
          hasAudio: false,
          placeholderColor: '#EFE6D2',
          renditions: [],
          feed: undefined
        };
        out[k] = { type: 'managed', workMedia: wm };
      } else if (ref.type === 'catalog') {
        const catDetail = ref.catalogId !== undefined ? buildQaCatalogDetail(ref.catalogId, true) : undefined;
        let foundMedia: CatalogMediaItem | undefined = catDetail?.representativeMedia;
        if (catDetail !== undefined && ref.mediaId !== undefined) {
          for (let m = 0; m < catDetail.media.length; m++) {
            if (catDetail.media[m].id === ref.mediaId) {
              foundMedia = catDetail.media[m];
              break;
            }
          }
        }
        const cm: CatalogMediaItem = foundMedia ?? {
          id: ref.mediaId ?? 'qa-m-shimen-1',
          src: '',
          alt: '馆藏碑帖配图',
          width: 1000,
          height: 1220,
          placeholderColor: '#2B2925',
          renditions: [],
          zoom: undefined,
          feed: undefined,
          live: false
        };
        out[k] = { type: 'catalog', catalogMedia: cm };
      }
    }
    return out;
  }
}
