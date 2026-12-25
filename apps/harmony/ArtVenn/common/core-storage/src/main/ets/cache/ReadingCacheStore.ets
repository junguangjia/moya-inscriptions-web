import { CatalogDetail, DiscoverItem } from '@artvenn/core-model';
import { KeyValueDriver } from '../storage/KeyValueDriver';

const KEY_DISCOVER_SNAPSHOT: string = 'artvenn.cache.discover_snapshot_v1';
const KEY_DISCOVER_PASSED: string = 'artvenn.cache.discover_passed_v1';
const MAX_PASSED_ORDINALS: number = 200;
const MAX_DETAIL_LRU_ENTRIES: number = 60;

export interface CachedDiscoverSnapshot {
  readonly items: ReadonlyArray<DiscoverItem>;
  readonly ordinals: ReadonlyArray<number>;
  readonly queue: string;
  readonly token: string;
  readonly rankingVersion: string;
  readonly hasMore: boolean;
  readonly savedAtMs: number;
}

/**
 * Cache-first cold-start storage for Discover snapshots, monotonic `passed`
 * ordinals, bounded LRU Catalog Detail records, and scroll anchor restoration.
 */
export class ReadingCacheStore {
  private readonly driver: KeyValueDriver;
  private readonly detailLru: Map<string, CatalogDetail> = new Map<string, CatalogDetail>();
  private readonly scrollAnchors: Map<string, number> = new Map<string, number>();

  constructor(driver: KeyValueDriver) {
    this.driver = driver;
  }

  readDiscoverSnapshot(): CachedDiscoverSnapshot | undefined {
    const raw = this.driver.getString(KEY_DISCOVER_SNAPSHOT);
    if (raw === undefined || raw.length === 0) {
      return undefined;
    }
    try {
      const parsed = JSON.parse(raw) as CachedDiscoverSnapshot;
      if (!Array.isArray(parsed.items)) {
        return undefined;
      }
      return parsed;
    } catch {
      return undefined;
    }
  }

  saveDiscoverSnapshot(snapshot: CachedDiscoverSnapshot): void {
    this.driver.putString(KEY_DISCOVER_SNAPSHOT, JSON.stringify(snapshot));
  }

  clearDiscoverSnapshot(): void {
    this.driver.deleteKey(KEY_DISCOVER_SNAPSHOT);
  }

  readPassedOrdinals(): number[] {
    const raw = this.driver.getString(KEY_DISCOVER_PASSED);
    if (raw === undefined || raw.length === 0) {
      return [];
    }
    try {
      const parsed = JSON.parse(raw) as Object;
      if (!Array.isArray(parsed)) {
        return [];
      }
      const out: number[] = [];
      for (let i = 0; i < parsed.length; i++) {
        const val: Object = parsed[i];
        if (typeof val === 'number' && Number.isInteger(val) && val > 0) {
          out.push(val);
        }
      }
      return out;
    } catch {
      return [];
    }
  }

  /**
   * Monotonically merges new passed ordinals in ascending order, deduplicating
   * and clamping to the backend's 200-entry prefix limit.
   */
  recordPassedOrdinals(incoming: ReadonlyArray<number>): number[] {
    const existing = this.readPassedOrdinals();
    const seen = new Set<number>();
    for (let i = 0; i < existing.length; i++) {
      seen.add(existing[i]);
    }
    for (let i = 0; i < incoming.length; i++) {
      const n = incoming[i];
      if (Number.isInteger(n) && n > 0) {
        seen.add(n);
      }
    }
    const merged: number[] = [];
    seen.forEach((n: number) => {
      merged.push(n);
    });
    merged.sort((a: number, b: number) => a - b);
    const bounded = merged.length > MAX_PASSED_ORDINALS
      ? merged.slice(merged.length - MAX_PASSED_ORDINALS)
      : merged;
    this.driver.putString(KEY_DISCOVER_PASSED, JSON.stringify(bounded));
    return bounded;
  }

  resetPassedOrdinals(): void {
    this.driver.deleteKey(KEY_DISCOVER_PASSED);
  }

  getCatalogDetail(catalogId: string): CatalogDetail | undefined {
    const hit = this.detailLru.get(catalogId);
    if (hit !== undefined) {
      // Refresh recency position in Map insertion order.
      this.detailLru.delete(catalogId);
      this.detailLru.set(catalogId, hit);
    }
    return hit;
  }

  putCatalogDetail(detail: CatalogDetail): void {
    if (this.detailLru.has(detail.id)) {
      this.detailLru.delete(detail.id);
    } else if (this.detailLru.size >= MAX_DETAIL_LRU_ENTRIES) {
      const oldestKey = this.detailLru.keys().next().value as string | undefined;
      if (oldestKey !== undefined) {
        this.detailLru.delete(oldestKey);
      }
    }
    this.detailLru.set(detail.id, detail);
  }

  detailCacheSize(): number {
    return this.detailLru.size;
  }

  saveScrollAnchor(destinationKey: string, offsetVp: number): void {
    const safeOffset = Number.isFinite(offsetVp) && offsetVp >= 0 ? offsetVp : 0;
    this.scrollAnchors.set(destinationKey, safeOffset);
  }

  readScrollAnchor(destinationKey: string): number {
    return this.scrollAnchors.get(destinationKey) ?? 0;
  }
}
