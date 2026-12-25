import {
  CatalogDetail,
  CatalogMediaItem,
  DiscoverTargetType,
  PublishedWorkItem,
  generateRequestUuid,
  isQaSyntheticId
} from '@artvenn/core-model';
import {
  CommunityAuthProfileClient,
  PublicApiClient
} from '@artvenn/core-network';
import {
  DevicePreferencesStore,
  ReadingCacheStore
} from '@artvenn/core-storage';
import {
  SelectedMediaRendition,
  pickRenditionForSlot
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

  private readonly api: PublicApiClient;
  private readonly prefs: DevicePreferencesStore;
  private readonly cache: ReadingCacheStore;
  private communityClient: CommunityAuthProfileClient | undefined;
  private isSignedInProvider: () => boolean;

  constructor(
    api: PublicApiClient,
    prefs: DevicePreferencesStore,
    cache: ReadingCacheStore,
    communityClient?: CommunityAuthProfileClient,
    isSignedInProvider: () => boolean = () => false
  ) {
    this.api = api;
    this.prefs = prefs;
    this.cache = cache;
    this.communityClient = communityClient;
    this.isSignedInProvider = isSignedInProvider;
  }

  attachCommunitySocial(
    communityClient: CommunityAuthProfileClient,
    isSignedInProvider: () => boolean
  ): void {
    this.communityClient = communityClient;
    this.isSignedInProvider = isSignedInProvider;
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
  }

  private async refreshSocialState(type: DiscoverTargetType, id: string): Promise<void> {
    if (this.communityClient === undefined || isQaSyntheticId(id)) {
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

    if (isQaSyntheticId(catalogId) && isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      const qaDetail = buildQaCatalogDetail(catalogId);
      if (qaDetail !== undefined) {
        this.detail = qaDetail;
        this.selectInitialMediaId(initialMediaId);
        this.loading = false;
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
      return;
    }

    this.detail = undefined;
    this.loading = true;
    const res = await this.api.getCatalogById(catalogId);
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '作品档案暂时无法载入，请重试。';
      return;
    }
    this.detail = res.data;
    this.selectInitialMediaId(initialMediaId);
    this.cache.putCatalogDetail(res.data);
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

    if (this.communityClient === undefined) {
      this.errorMessage = '作品读取服务未就绪。';
      return;
    }
    this.loading = true;
    const res = await this.communityClient.readExistingWork(workId);
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '作品暂时无法载入，请重试。';
      return;
    }
    this.publishedWork = res.data;
    this.titleHint = res.data.title;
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
  }

  updateZoomScale(nextScale: number): void {
    const clamped = Math.max(WORKPAGE_MIN_ZOOM, Math.min(WORKPAGE_MAX_ZOOM, nextScale));
    this.zoomScale = Math.round(clamped * 100) / 100;
    if (this.zoomScale <= 1.05) {
      this.panOffsetX = 0;
      this.panOffsetY = 0;
    }
  }

  updatePanOffset(nextX: number, nextY: number): void {
    if (this.zoomScale <= 1.05) {
      this.panOffsetX = 0;
      this.panOffsetY = 0;
      return;
    }
    const maxOffset = Math.round((this.zoomScale - 1.0) * 260);
    this.panOffsetX = Math.max(-maxOffset, Math.min(maxOffset, Math.round(nextX)));
    this.panOffsetY = Math.max(-maxOffset, Math.min(maxOffset, Math.round(nextY)));
  }

  toggleDoubleTapZoom(): void {
    this.zoomScale = this.zoomScale > 1.2 ? 1.0 : 2.5;
    this.panOffsetX = 0;
    this.panOffsetY = 0;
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
    const prevLiked = this.liked;
    const prevCount = this.likeCount;
    const nextLiked = !prevLiked;
    this.liked = nextLiked;
    this.likeCount = Math.max(0, prevCount + (nextLiked ? 1 : -1));
    this.inlineNotice = nextLiked ? '已喜欢' : '已取消喜欢';

    const res = await this.communityClient.setContentLike(
      { type: this.targetType, id: this.catalogId },
      nextLiked,
      generateRequestUuid()
    );
    if (!res.ok) {
      this.liked = prevLiked;
      this.likeCount = prevCount;
      this.inlineNotice = res.errorMessage ?? '喜欢操作失败，已恢复原状态。';
      return false;
    }
    return true;
  }

  /** Live backend favorite when signed in; on-device guest favorite when signed out. */
  async toggleFavorite(): Promise<boolean> {
    if (!this.isSignedInProvider() || this.communityClient === undefined || isQaSyntheticId(this.catalogId)) {
      return this.toggleGuestFavorite();
    }
    const prevFav = this.favorited;
    const prevCount = this.favoriteCount;
    const nextFav = !prevFav;
    this.favorited = nextFav;
    this.favoriteCount = Math.max(0, prevCount + (nextFav ? 1 : -1));
    this.inlineNotice = nextFav ? '已收藏到账户' : '已取消收藏';

    const res = await this.communityClient.setContentFavorite(
      { type: this.targetType, id: this.catalogId },
      nextFav,
      generateRequestUuid()
    );
    if (!res.ok) {
      this.favorited = prevFav;
      this.favoriteCount = prevCount;
      this.inlineNotice = res.errorMessage ?? '收藏操作失败，已恢复原状态。';
      return false;
    }
    return true;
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
