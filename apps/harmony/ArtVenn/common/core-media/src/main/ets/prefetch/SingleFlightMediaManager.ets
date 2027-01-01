import { SelectedMediaRendition } from '../rendition/MediaRenditionPicker';

export const MAX_CONCURRENT_PREFETCH_LANES: number = 3;
const MAX_WARM_CACHE_ENTRIES: number = 180;

export interface MediaFetchResult {
  readonly cacheKey: string;
  readonly resolvedUrl: string;
  readonly fromCache: boolean;
  readonly isFullOriginal: boolean;
}

export interface MediaRequestObserver {
  onNetworkRequest(rendition: SelectedMediaRendition): void;
}

/**
 * HP4-compliant single-flight media request registry & warm-cache tracker:
 * - Guarantees 1 request per visible slot on first view.
 * - Guarantees 0 requests on warm revisit (keyed by query/fragment-free `cacheKey`).
 * - Coalesces concurrent requests for the same `cacheKey`.
 * - Bounds speculative prefetch lanes to 3 concurrent slots with cancellation.
 */
export class SingleFlightMediaManager {
  private readonly warmCache: Map<string, string> = new Map<string, string>();
  private readonly inflight: Map<string, Promise<MediaFetchResult>> = new Map<string, Promise<MediaFetchResult>>();
  private readonly activePrefetchSlots: Map<string, number> = new Map<string, number>();
  private prefetchReservationSeq: number = 0;
  private readonly observer: MediaRequestObserver | undefined;
  private networkRequestCount: number = 0;
  private fullOriginalRequestCount: number = 0;

  constructor(observer?: MediaRequestObserver) {
    this.observer = observer;
  }

  getNetworkRequestCount(): number {
    return this.networkRequestCount;
  }

  getFullOriginalRequestCount(): number {
    return this.fullOriginalRequestCount;
  }

  isWarmCached(cacheKey: string): boolean {
    return this.warmCache.has(cacheKey);
  }

  async requestSlot(
    rendition: SelectedMediaRendition,
    fetcher: (url: string) => Promise<boolean>
  ): Promise<MediaFetchResult> {
    const cachedUrl = this.warmCache.get(rendition.cacheKey);
    if (cachedUrl !== undefined) {
      // Refresh LRU recency.
      this.warmCache.delete(rendition.cacheKey);
      this.warmCache.set(rendition.cacheKey, cachedUrl);
      return {
        cacheKey: rendition.cacheKey,
        resolvedUrl: cachedUrl,
        fromCache: true,
        isFullOriginal: rendition.isFullOriginal
      };
    }

    const existing = this.inflight.get(rendition.cacheKey);
    if (existing !== undefined) {
      return existing;
    }

    this.networkRequestCount += 1;
    if (rendition.isFullOriginal) {
      this.fullOriginalRequestCount += 1;
    }
    if (this.observer !== undefined) {
      this.observer.onNetworkRequest(rendition);
    }

    const flight = this.executeFetch(rendition, fetcher);
    this.inflight.set(rendition.cacheKey, flight);
    try {
      return await flight;
    } finally {
      this.inflight.delete(rendition.cacheKey);
    }
  }

  async prefetchIfCapacity(
    slotId: string,
    rendition: SelectedMediaRendition,
    fetcher: (url: string) => Promise<boolean>
  ): Promise<boolean> {
    if (this.warmCache.has(rendition.cacheKey) || this.inflight.has(rendition.cacheKey)) {
      return false;
    }
    if (this.activePrefetchSlots.size >= MAX_CONCURRENT_PREFETCH_LANES) {
      return false;
    }
    this.prefetchReservationSeq += 1;
    const reservationId = this.prefetchReservationSeq;
    this.activePrefetchSlots.set(slotId, reservationId);
    try {
      await this.requestSlot(rendition, fetcher);
      return true;
    } finally {
      if (this.activePrefetchSlots.get(slotId) === reservationId) {
        this.activePrefetchSlots.delete(slotId);
      }
    }
  }

  cancelPrefetch(slotId: string): void {
    this.activePrefetchSlots.delete(slotId);
  }

  clearCache(): void {
    this.warmCache.clear();
  }

  private async executeFetch(
    rendition: SelectedMediaRendition,
    fetcher: (url: string) => Promise<boolean>
  ): Promise<MediaFetchResult> {
    const ok = await fetcher(rendition.resolvedUrl);
    if (ok) {
      if (this.warmCache.size >= MAX_WARM_CACHE_ENTRIES) {
        const oldest = this.warmCache.keys().next().value as string | undefined;
        if (oldest !== undefined) {
          this.warmCache.delete(oldest);
        }
      }
      this.warmCache.set(rendition.cacheKey, rendition.resolvedUrl);
    }
    return {
      cacheKey: rendition.cacheKey,
      resolvedUrl: rendition.resolvedUrl,
      fromCache: false,
      isFullOriginal: rendition.isFullOriginal
    };
  }
}
