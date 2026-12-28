import {
  CatalogDetail,
  CatalogMediaItem,
  ContentTimelineEntryRef,
  DiscoverTargetType,
  PublishedWorkItem,
  generateRequestUuid,
  isQaSyntheticId
} from '@artvenn/core-model';
import {
  CommunityAuthProfileClient,
  HttpCancellationToken,
  PublicApiClient,
  TimelineEditorialClient
} from '@artvenn/core-network';
import {
  DevicePreferencesStore,
  ReadingCacheStore
} from '@artvenn/core-storage';
import {
  ContainedFitBox,
  DEEP_ZOOM_ACTIVATION_SCALE,
  DeepZoomGrid,
  DeepZoomTileCoordinator,
  DeepZoomTileRect,
  MAX_ACTIVE_ZOOM_TILES,
  SelectedMediaRendition,
  ZOOM_BLOCK_SCALE_CAP,
  buildDeepZoomGrid,
  computeContainedFitBox,
  computeZoomNormalizedViewport,
  pickRenditionForSlot,
  selectVisibleZoomTiles
} from '@artvenn/core-media';
import {
  buildQaCatalogDetail,
  isQaEnabledForEnvironment
} from '@artvenn/feature-qa';

export type WorkPageSheetMode = 'none' | 'archive' | 'colophon';
export type TranscriptionOrientation = 'vertical' | 'horizontal';

export const ZOOM_PROMOTION_THRESHOLD: number = 1.15;
export const WORKPAGE_MIN_ZOOM: number = 1.0;
export const WORKPAGE_MAX_ZOOM: number = 8.0;

/**
 * 4-in-1 WorkPage state controller (HM06, H2 work reading & live social state, HP3/HP4):
 * - Unifies Catalog records (`GET /v1/catalog/{id}`) and Published Works (`GET /v1/community/works/{workId}`).
 * - Checks `ReadingCacheStore` LRU first so warm opens paint immediately (HP3).
 * - Promotes to full-resolution media ONLY when zoom scale > 1.15x (HP4).
 * - Drives live optimistic Like & Favorite with backend sync and rollback when signed in,
 *   and device-local favorites when signed out.
 */
@ObservedV2
export class WorkPageStateStore {
  @Trace targetType: DiscoverTargetType = 'catalog';
  @Trace catalogId: string = '';
  @Trace titleHint: string = '';
  @Trace detail: CatalogDetail | undefined = undefined;
  @Trace publishedWork: PublishedWorkItem | undefined = undefined;
  @Trace loading: boolean = false;
  @Trace errorMessage: string = '';
  @Trace currentMediaIndex: number = 0;
  @Trace zoomScale: number = 1.0;
  @Trace panOffsetX: number = 0;
  @Trace panOffsetY: number = 0;
  @Trace chromeVisible: boolean = true;
  @Trace sheetMode: WorkPageSheetMode = 'none';
  @Trace transcriptionMode: TranscriptionOrientation = 'vertical';

  // Live social state (synced with GET /v1/community/content/{type}/{id}/state when signed in)
  @Trace liked: boolean = false;
  @Trace favorited: boolean = false;
  @Trace likeCount: number = 0;
  @Trace favoriteCount: number = 0;
  @Trace commentCount: number = 0;
  @Trace inlineNotice: string = '';

  // H5 Timeline association & bounded 1024 px Deep-Zoom tiles
  @Trace contentTimelineEntry: ContentTimelineEntryRef | null = null;
  @Trace activeZoomGrid: DeepZoomGrid | undefined = undefined;
  @Trace visibleZoomTiles: DeepZoomTileRect[] = [];
  @Trace deepZoomActive: boolean = false;
  @Trace deepZoomLoading: boolean = false;
  @Trace deepZoomBrokenForSession: boolean = false;
  @Trace stageWidthVp: number = 390;
  @Trace stageHeightVp: number = 640;

  private readonly api: PublicApiClient;
  private readonly prefs: DevicePreferencesStore;
  private readonly cache: ReadingCacheStore;
  private communityClient: CommunityAuthProfileClient | undefined;
  private timelineEditorialClient: TimelineEditorialClient | undefined;
  private isSignedInProvider: () => boolean;
  private readonly zoomGridCache: Map<string, DeepZoomGrid> = new Map<string, DeepZoomGrid>();
  private readonly failedZoomManifestAtMs: Map<string, number> = new Map<string, number>();
  private readonly zoomCoordinator: DeepZoomTileCoordinator = new DeepZoomTileCoordinator();
  private zoomRequestToken: HttpCancellationToken | undefined = undefined;
  private zoomInflightKey: string = '';
  private zoomInflightPromise: Promise<boolean> | undefined = undefined;
  private openGeneration: number = 0;
  private likeInFlight: boolean = false;
  private favoriteInFlight: boolean = false;

  constructor(
    api: PublicApiClient,
    prefs: DevicePreferencesStore,
    cache: ReadingCacheStore,
    communityClient?: CommunityAuthProfileClient,
    isSignedInProvider: () => boolean = () => false,
    timelineEditorialClient?: TimelineEditorialClient
  ) {
    this.api = api;
    this.prefs = prefs;
    this.cache = cache;
    this.communityClient = communityClient;
    this.isSignedInProvider = isSignedInProvider;
    this.timelineEditorialClient = timelineEditorialClient;
  }

  attachCommunitySocial(
    communityClient: CommunityAuthProfileClient,
    isSignedInProvider: () => boolean
  ): void {
    this.communityClient = communityClient;
    this.isSignedInProvider = isSignedInProvider;
  }

  attachTimelineEditorial(client: TimelineEditorialClient): void {
    this.timelineEditorialClient = client;
  }

  updateStageMetrics(widthVp: number, heightVp: number): void {
    if (widthVp > 0 && heightVp > 0) {
      this.stageWidthVp = widthVp;
      this.stageHeightVp = heightVp;
      this.refreshDeepZoomViewport();
    }
  }

  contentKey(): string {
    return `${this.targetType}:${this.catalogId}`;
  }

  mediaList(): ReadonlyArray<CatalogMediaItem> {
    if (this.targetType === 'work' && this.publishedWork !== undefined) {
      const out: CatalogMediaItem[] = [];
      const wm = this.publishedWork.media;
      for (let i = 0; i < wm.length; i++) {
        out.push({
          id: wm[i].id,
          src: wm[i].src,
          alt: this.publishedWork.title,
          width: wm[i].width,
          height: wm[i].height,
          placeholderColor: wm[i].placeholderColor,
          renditions: wm[i].renditions,
          zoom: undefined,
          feed: wm[i].feed,
          live: wm[i].motionSrc !== undefined
        });
      }
      return out;
    }
    if (this.detail === undefined) {
      return [];
    }
    if (this.detail.media.length > 0) {
      return this.detail.media;
    }
    if (this.detail.representativeMedia !== undefined) {
      return [this.detail.representativeMedia];
    }
    return [];
  }

  private selectInitialMediaId(mediaId: string | undefined): void {
    if (mediaId === undefined || mediaId.length === 0) {
      return;
    }
    const list = this.mediaList();
    for (let i = 0; i < list.length; i++) {
      if (list[i].id === mediaId) {
        this.currentMediaIndex = i;
        return;
      }
    }
  }

  private resetStageState(
    type: DiscoverTargetType,
    id: string,
    titleHint: string,
    initialSheet: WorkPageSheetMode
  ): void {
    this.openGeneration += 1;
    this.likeInFlight = false;
    this.favoriteInFlight = false;
    this.targetType = type;
    this.catalogId = id;
    this.titleHint = titleHint;
    this.currentMediaIndex = 0;
    this.zoomScale = 1.0;
    this.panOffsetX = 0;
    this.panOffsetY = 0;
    this.chromeVisible = true;
    this.sheetMode = initialSheet;
    this.inlineNotice = '';
    this.errorMessage = '';
    this.liked = false;
    this.likeCount = 0;
    this.favoriteCount = 0;
    this.commentCount = 0;
    this.favorited = this.prefs.isGuestFavorite(`${type}:${id}`);
    this.contentTimelineEntry = null;
    this.resetDeepZoomState();
  }

  resetForAccountChange(): void {
    this.openGeneration += 1;
    this.likeInFlight = false;
    this.favoriteInFlight = false;
    this.detail = undefined;
    this.publishedWork = undefined;
    this.catalogId = '';
    this.titleHint = '';
    this.loading = false;
    this.errorMessage = '';
    this.liked = false;
    this.favorited = false;
    this.likeCount = 0;
    this.favoriteCount = 0;
    this.commentCount = 0;
    this.inlineNotice = '';
    this.contentTimelineEntry = null;
    this.sheetMode = 'none';
    this.zoomGridCache.clear();
    this.failedZoomManifestAtMs.clear();
    this.resetZoomAndDeepZoom();
  }

  resetZoomAndDeepZoom(): void {
    this.zoomScale = 1.0;
    this.panOffsetX = 0;
    this.panOffsetY = 0;
    this.resetDeepZoomState();
  }

  private resetDeepZoomState(): void {
    if (this.zoomRequestToken !== undefined) {
      this.zoomRequestToken.cancel();
      this.zoomRequestToken = undefined;
    }
    this.zoomInflightKey = '';
    this.zoomInflightPromise = undefined;
    this.zoomCoordinator.cancelPending();
    this.activeZoomGrid = undefined;
    this.visibleZoomTiles = [];
    this.deepZoomActive = false;
    this.deepZoomLoading = false;
  }

  private async refreshContentTimelineEntry(type: DiscoverTargetType, id: string): Promise<void> {
    if (this.timelineEditorialClient === undefined) {
      return;
    }
    const res = await this.timelineEditorialClient.readContentTimelineEntry(type, id);
    if (res.ok && res.data !== undefined && this.catalogId === id && this.targetType === type) {
      this.contentTimelineEntry = res.data.entry;
    }
  }

  private currentMedia(): CatalogMediaItem | undefined {
    const list = this.mediaList();
    if (this.currentMediaIndex < 0 || this.currentMediaIndex >= list.length) {
      return undefined;
    }
    return list[this.currentMediaIndex];
  }

  /** Computes the exact `ImageFit.Contain` fitted box of the active media in the stage. */
  fittedMediaBox(): ContainedFitBox {
    const media = this.currentMedia();
    if (media === undefined) {
      return { fitWidth: this.stageWidthVp, fitHeight: this.stageHeightVp };
    }
    const w = media.zoom !== undefined ? media.zoom.width : media.width;
    const h = media.zoom !== undefined ? media.zoom.height : media.height;
    return computeContainedFitBox(w, h, this.stageWidthVp, this.stageHeightVp);
  }

  effectiveMaxZoom(): number {
    const media = this.currentMedia();
    if (this.targetType === 'catalog' && media !== undefined && media.zoom !== undefined && !this.deepZoomBrokenForSession) {
      return ZOOM_BLOCK_SCALE_CAP;
    }
    return WORKPAGE_MAX_ZOOM;
  }

  onDeepZoomTileLoaded(tile: DeepZoomTileRect): void {
    this.zoomCoordinator.markTileLoaded(tile);
    this.refreshDeepZoomViewport();
  }

  onDeepZoomTileFailed(tile: DeepZoomTileRect): void {
    const broken = this.zoomCoordinator.markTileFailed(tile);
    if (broken) {
      this.deepZoomBrokenForSession = true;
      this.zoomCoordinator.cancelPending();
      this.deepZoomActive = false;
      this.visibleZoomTiles = [];
      if (this.zoomScale > WORKPAGE_MAX_ZOOM) {
        this.zoomScale = WORKPAGE_MAX_ZOOM;
        this.updatePanOffset(this.panOffsetX, this.panOffsetY);
      }
    } else {
      this.refreshDeepZoomViewport();
    }
  }

  private refreshDeepZoomViewport(): void {
    if (
      this.targetType !== 'catalog' ||
      this.deepZoomBrokenForSession ||
      this.zoomCoordinator.isSessionBroken() ||
      this.zoomScale < DEEP_ZOOM_ACTIVATION_SCALE
    ) {
      if (this.deepZoomActive || this.visibleZoomTiles.length > 0 || this.zoomCoordinator.activeFetchCount() > 0) {
        this.zoomCoordinator.cancelPending();
      }
      this.deepZoomActive = false;
      this.visibleZoomTiles = [];
      return;
    }
    const media = this.currentMedia();
    if (media === undefined || media.zoom === undefined) {
      if (this.deepZoomActive || this.visibleZoomTiles.length > 0 || this.zoomCoordinator.activeFetchCount() > 0) {
        this.zoomCoordinator.cancelPending();
      }
      this.deepZoomActive = false;
      this.visibleZoomTiles = [];
      return;
    }
    const key = `${this.catalogId}:${media.id}`;
    const cachedGrid = this.zoomGridCache.get(key);
    if (cachedGrid !== undefined) {
      this.activeZoomGrid = cachedGrid;
      const fitBox = this.fittedMediaBox();
      const vp = computeZoomNormalizedViewport(
        this.zoomScale,
        this.panOffsetX,
        this.panOffsetY,
        this.stageWidthVp,
        this.stageHeightVp,
        fitBox.fitWidth,
        fitBox.fitHeight
      );
      const selected = selectVisibleZoomTiles(cachedGrid, vp, MAX_ACTIVE_ZOOM_TILES);
      this.visibleZoomTiles = this.zoomCoordinator.admitVisibleTiles(selected);
      this.deepZoomActive = this.visibleZoomTiles.length > 0;
      return;
    }
    this.ensureDeepZoomBlocksLoaded(this.catalogId, media.id);
  }

  async ensureDeepZoomBlocksLoaded(catalogId: string, mediaId: string): Promise<boolean> {
    if (this.timelineEditorialClient === undefined || isQaSyntheticId(catalogId) || this.deepZoomBrokenForSession) {
      return false;
    }
    const key = `${catalogId}:${mediaId}`;
    if (this.zoomGridCache.has(key)) {
      this.refreshDeepZoomViewport();
      return true;
    }
    const failedAt = this.failedZoomManifestAtMs.get(key);
    if (failedAt !== undefined && Date.now() - failedAt < 30000) {
      return false;
    }
    if (this.zoomInflightPromise !== undefined && this.zoomInflightKey === key) {
      return this.zoomInflightPromise;
    }
    if (this.zoomRequestToken !== undefined) {
      this.zoomRequestToken.cancel();
    }
    const cancelSignal = new HttpCancellationToken();
    this.zoomRequestToken = cancelSignal;
    this.zoomInflightKey = key;
    this.deepZoomLoading = true;
    const task = this.executeDeepZoomLoad(catalogId, mediaId, key, cancelSignal);
    this.zoomInflightPromise = task;
    return task;
  }

  private async executeDeepZoomLoad(
    catalogId: string,
    mediaId: string,
    key: string,
    cancelSignal: HttpCancellationToken
  ): Promise<boolean> {
    const client = this.timelineEditorialClient;
    if (client === undefined) {
      if (this.zoomRequestToken === cancelSignal) {
        this.deepZoomLoading = false;
      }
      return false;
    }
    const res = await client.getCatalogMediaZoomBlocks(catalogId, mediaId, cancelSignal);
    const isCurrentToken = this.zoomRequestToken === cancelSignal;
    if (isCurrentToken) {
      this.zoomRequestToken = undefined;
      this.deepZoomLoading = false;
    }
    if (this.zoomInflightKey === key) {
      this.zoomInflightKey = '';
      this.zoomInflightPromise = undefined;
    }
    if (cancelSignal.isCancelled()) {
      return false;
    }
    if (!res.ok || res.data === undefined) {
      // Back off failed manifest fetches for 30s so 120Hz pinch/pan gestures never trigger an HTTP storm!
      this.failedZoomManifestAtMs.set(key, Date.now());
      return false;
    }
    this.failedZoomManifestAtMs.delete(key);
    const cfg = this.api.getConfig();
    const grid = buildDeepZoomGrid(res.data, cfg.backendOrigin, cfg.allowLoopbackHttp);
    if (this.zoomGridCache.size >= 16) {
      const oldest = this.zoomGridCache.keys().next();
      if (!oldest.done) {
        this.zoomGridCache.delete(oldest.value);
      }
    }
    this.zoomGridCache.set(key, grid);
    if (this.catalogId === catalogId && this.currentMedia()?.id === mediaId) {
      this.refreshDeepZoomViewport();
    }
    return true;
  }

  private async refreshSocialState(type: DiscoverTargetType, id: string): Promise<void> {
    if (this.communityClient === undefined) {
      return;
    }
    const res = await this.communityClient.readOwnContentState(type, id);
    if (res.ok && res.data !== undefined && this.catalogId === id && this.targetType === type) {
      this.liked = res.data.liked;
      this.likeCount = res.data.likeCount;
      this.favoriteCount = res.data.favoriteCount;
      this.commentCount = res.data.commentCount;
      if (this.isSignedInProvider()) {
        this.favorited = res.data.favorite;
      }
    }
  }

  async openCatalog(
    catalogId: string,
    titleHint: string = '',
    initialSheet: WorkPageSheetMode = 'none',
    initialMediaId: string | undefined = undefined
  ): Promise<void> {
    this.publishedWork = undefined;
    this.resetStageState('catalog', catalogId, titleHint, initialSheet);
    const gen = this.openGeneration;

    if (isQaSyntheticId(catalogId) && isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      const qaDetail = buildQaCatalogDetail(catalogId);
      if (qaDetail !== undefined) {
        this.detail = qaDetail;
        this.selectInitialMediaId(initialMediaId);
        this.loading = false;
        this.refreshContentTimelineEntry('catalog', catalogId);
        await this.refreshSocialState('catalog', catalogId);
        return;
      }
    }

    // HP3: check bounded LRU cache first for instant first-frame open.
    const cached = this.cache.getCatalogDetail(catalogId);
    if (cached !== undefined) {
      this.detail = cached;
      this.selectInitialMediaId(initialMediaId);
      this.loading = false;
      this.refreshSocialState('catalog', catalogId);
      this.refreshContentTimelineEntry('catalog', catalogId);
      return;
    }

    this.detail = undefined;
    this.loading = true;
    const res = await this.api.getCatalogById(catalogId);
    if (gen !== this.openGeneration) {
      return;
    }
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '作品档案暂时无法载入，请重试。';
      return;
    }
    this.detail = res.data;
    this.selectInitialMediaId(initialMediaId);
    this.cache.putCatalogDetail(res.data);
    this.refreshContentTimelineEntry('catalog', catalogId);
    await this.refreshSocialState('catalog', catalogId);
  }

  /** Opens a published community work (`GET /v1/community/works/{workId}`). */
  async openWork(
    workId: string,
    titleHint: string = '',
    initialSheet: WorkPageSheetMode = 'none'
  ): Promise<void> {
    this.detail = undefined;
    this.publishedWork = undefined;
    this.resetStageState('work', workId, titleHint, initialSheet);
    const gen = this.openGeneration;

    if (this.communityClient === undefined) {
      this.errorMessage = '作品读取服务未就绪。';
      return;
    }
    this.loading = true;
    const res = await this.communityClient.readExistingWork(workId);
    if (gen !== this.openGeneration) {
      return;
    }
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '作品暂时无法载入，请重试。';
      return;
    }
    this.publishedWork = res.data;
    this.titleHint = res.data.title;
    this.refreshContentTimelineEntry('work', workId);
    await this.refreshSocialState('work', workId);
  }

  toggleChrome(): void {
    this.chromeVisible = !this.chromeVisible;
  }

  jumpToMedia(index: number): void {
    const count = this.mediaList().length;
    if (count === 0) {
      this.currentMediaIndex = 0;
      return;
    }
    this.currentMediaIndex = Math.max(0, Math.min(count - 1, Math.floor(index)));
    this.zoomScale = 1.0;
    this.panOffsetX = 0;
    this.panOffsetY = 0;
    this.resetDeepZoomState();
  }

  updateZoomScale(nextScale: number): void {
    const safeScale = Number.isFinite(nextScale) ? nextScale : WORKPAGE_MIN_ZOOM;
    const clamped = Math.max(WORKPAGE_MIN_ZOOM, Math.min(this.effectiveMaxZoom(), safeScale));
    this.zoomScale = Math.round(clamped * 100) / 100;
    if (this.zoomScale <= 1.05) {
      this.panOffsetX = 0;
      this.panOffsetY = 0;
      this.refreshDeepZoomViewport();
    } else {
      // Re-clamp existing pan offset against the new zoom bounds so pinching out never strands the artwork off-screen!
      this.updatePanOffset(this.panOffsetX, this.panOffsetY);
    }
  }

  updatePanOffset(nextX: number, nextY: number): void {
    if (this.zoomScale <= 1.05) {
      this.panOffsetX = 0;
      this.panOffsetY = 0;
      return;
    }
    const safeX = Number.isFinite(nextX) ? nextX : 0;
    const safeY = Number.isFinite(nextY) ? nextY : 0;
    const fitBox = this.fittedMediaBox();
    const maxOffsetX = Math.max(0, Math.round((fitBox.fitWidth * this.zoomScale - this.stageWidthVp) / 2));
    const maxOffsetY = Math.max(0, Math.round((fitBox.fitHeight * this.zoomScale - this.stageHeightVp) / 2));
    this.panOffsetX = Math.max(-maxOffsetX, Math.min(maxOffsetX, Math.round(safeX)));
    this.panOffsetY = Math.max(-maxOffsetY, Math.min(maxOffsetY, Math.round(safeY)));
    this.refreshDeepZoomViewport();
  }

  toggleDoubleTapZoom(): void {
    this.zoomScale = this.zoomScale > 1.2 ? 1.0 : 2.5;
    this.panOffsetX = 0;
    this.panOffsetY = 0;
    this.refreshDeepZoomViewport();
  }

  /** HP4: promotes to `viewer_zoom` (full) ONLY when zoom exceeds 1.15x. */
  selectMediaRendition(media: CatalogMediaItem, viewportWidthPx: number): SelectedMediaRendition | null {
    const cfg = this.api.getConfig();
    const purpose = this.zoomScale > ZOOM_PROMOTION_THRESHOLD ? 'viewer_zoom' : 'viewer_fit';
    return pickRenditionForSlot(
      media,
      viewportWidthPx,
      purpose,
      false,
      cfg.backendOrigin,
      cfg.allowLoopbackHttp
    );
  }

  /** Tap-immediate optimistic Like with backend sync & rollback when signed in. */
  async toggleLike(): Promise<boolean> {
    if (!this.isSignedInProvider() || this.communityClient === undefined) {
      this.inlineNotice = '登录后可以喜欢内容';
      return false;
    }
    if (this.likeInFlight) {
      return false;
    }
    const gen = this.openGeneration;
    const prevLiked = this.liked;
    const prevCount = this.likeCount;
    const nextLiked = !prevLiked;
    this.likeInFlight = true;
    this.liked = nextLiked;
    this.likeCount = Math.max(0, prevCount + (nextLiked ? 1 : -1));
    this.inlineNotice = nextLiked ? '已喜欢' : '已取消喜欢';

    try {
      const res = await this.communityClient.setContentLike(
        { type: this.targetType, id: this.catalogId },
        nextLiked,
        generateRequestUuid()
      );
      if (gen !== this.openGeneration) {
        return res.ok;
      }
      if (!res.ok) {
        this.liked = prevLiked;
        this.likeCount = prevCount;
        this.inlineNotice = res.errorMessage ?? '喜欢操作失败，已恢复原状态。';
        return false;
      }
      return true;
    } finally {
      if (gen === this.openGeneration) {
        this.likeInFlight = false;
      }
    }
  }

  /** Live backend favorite when signed in; on-device guest favorite when signed out. */
  async toggleFavorite(): Promise<boolean> {
    if (!this.isSignedInProvider() || this.communityClient === undefined) {
      return this.toggleGuestFavorite();
    }
    if (this.favoriteInFlight) {
      return false;
    }
    const gen = this.openGeneration;
    const prevFav = this.favorited;
    const prevCount = this.favoriteCount;
    const nextFav = !prevFav;
    this.favoriteInFlight = true;
    this.favorited = nextFav;
    this.favoriteCount = Math.max(0, prevCount + (nextFav ? 1 : -1));
    this.inlineNotice = nextFav ? '已收藏到账户' : '已取消收藏';

    try {
      const res = await this.communityClient.setContentFavorite(
        { type: this.targetType, id: this.catalogId },
        nextFav,
        generateRequestUuid()
      );
      if (gen !== this.openGeneration) {
        return res.ok;
      }
      if (!res.ok) {
        this.favorited = prevFav;
        this.favoriteCount = prevCount;
        this.inlineNotice = res.errorMessage ?? '收藏操作失败，已恢复原状态。';
        return false;
      }
      return true;
    } finally {
      if (gen === this.openGeneration) {
        this.favoriteInFlight = false;
      }
    }
  }

  toggleGuestFavorite(): boolean {
    this.favorited = this.prefs.toggleGuestFavorite(this.contentKey());
    this.inlineNotice = this.favorited ? '已收藏到本机' : '已取消本机收藏';
    return this.favorited;
  }

  notifyGuestLikeRequiresSignIn(): void {
    this.inlineNotice = '登录后可以喜欢内容';
  }

  openSheet(mode: WorkPageSheetMode): void {
    this.sheetMode = mode;
  }

  closeSheet(): void {
    this.sheetMode = 'none';
  }

  toggleTranscriptionOrientation(): void {
    this.transcriptionMode = this.transcriptionMode === 'vertical' ? 'horizontal' : 'vertical';
  }
}
