import {
  CatalogDetail,
  CatalogMediaItem,
  isQaSyntheticId
} from '@artvenn/core-model';
import { PublicApiClient } from '@artvenn/core-network';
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
 * 4-in-1 WorkPage state controller (HM06 & HP3/HP4):
 * - Checks `ReadingCacheStore` LRU first so warm opens paint immediately (HP3).
 * - Promotes to full-resolution media ONLY when zoom scale > 1.15x (HP4).
 * - Manages chrome visibility, `图 n / total` index jumps, Content V1 archive
 *   sheet, vertical/horizontal transcription mode, and local guest favorites.
 */
@ObservedV2
export class WorkPageStateStore {
  @Trace catalogId: string = '';
  @Trace titleHint: string = '';
  @Trace detail: CatalogDetail | undefined = undefined;
  @Trace loading: boolean = false;
  @Trace errorMessage: string = '';
  @Trace currentMediaIndex: number = 0;
  @Trace zoomScale: number = 1.0;
  @Trace panOffsetX: number = 0;
  @Trace panOffsetY: number = 0;
  @Trace chromeVisible: boolean = true;
  @Trace sheetMode: WorkPageSheetMode = 'none';
  @Trace transcriptionMode: TranscriptionOrientation = 'vertical';
  @Trace favorited: boolean = false;
  @Trace inlineNotice: string = '';

  private readonly api: PublicApiClient;
  private readonly prefs: DevicePreferencesStore;
  private readonly cache: ReadingCacheStore;

  constructor(
    api: PublicApiClient,
    prefs: DevicePreferencesStore,
    cache: ReadingCacheStore
  ) {
    this.api = api;
    this.prefs = prefs;
    this.cache = cache;
  }

  contentKey(): string {
    return `catalog:${this.catalogId}`;
  }

  mediaList(): ReadonlyArray<CatalogMediaItem> {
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

  async openCatalog(
    catalogId: string,
    titleHint: string = '',
    initialSheet: WorkPageSheetMode = 'none',
    initialMediaId: string | undefined = undefined
  ): Promise<void> {
    this.catalogId = catalogId;
    this.titleHint = titleHint;
    this.currentMediaIndex = 0;
    this.zoomScale = 1.0;
    this.panOffsetX = 0;
    this.panOffsetY = 0;
    this.chromeVisible = true;
    this.sheetMode = initialSheet;
    this.inlineNotice = '';
    this.errorMessage = '';
    this.favorited = this.prefs.isGuestFavorite(`catalog:${catalogId}`);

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

  toggleGuestFavorite(): boolean {
    this.favorited = this.prefs.toggleGuestFavorite(this.contentKey());
    this.inlineNotice = this.favorited ? '已收藏到本机' : '已取消本机收藏';
    return this.favorited;
  }

  notifyGuestLikeRequiresSignIn(): void {
    this.inlineNotice = '登录后可以喜欢内容（H2 开放账号登录）';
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
