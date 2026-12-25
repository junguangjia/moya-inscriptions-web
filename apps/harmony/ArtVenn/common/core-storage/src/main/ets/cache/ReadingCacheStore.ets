import { CatalogDetail, DiscoverItem } from '@artvenn/core-model';
import { KeyValueDriver } from '../storage/KeyValueDriver';

const KEY_DISCOVER_SNAPSHOT: string = 'artvenn.cache.discover_snapshot_v1';
const KEY_DISCOVER_PASSED: string = 'artvenn.cache.discover_passed_v2';
const MAX_PASSED_ORDINALS: number = 200;
const MAX_DETAIL_LRU_ENTRIES: number = 60;

export interface CachedDiscoverSnapshot {
  readonly items: ReadonlyArray<DiscoverItem>;
  readonly ordinals: ReadonlyArray<number>;
  readonly queue: string;
  readonly token: string | undefined;
  readonly rankingVersion: string;
  readonly hasMore: boolean;
  readonly savedAtMs: number;
}

/**
 * Monotonic Discover passed-progress state:
 * - `passedPrefix`: highest contiguous ordinal passed starting from 1 (0 if none).
 * - `passed`: sorted sparse ordinals strictly greater than `passedPrefix` (<= 200).
 */
export interface DiscoverPassedState {
  readonly passedPrefix: number;
  readonly passed: ReadonlyArray<number>;
}

/**
 * Cache-first cold-start storage for Discover snapshots, monotonic `passedPrefix` +
 * sparse `passed` ordinals, bounded LRU Catalog Detail records, and scroll anchors.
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

  readPassedState(): DiscoverPassedState {
    const raw = this.driver.getString(KEY_DISCOVER_PASSED);
    if (raw === undefined || raw.length === 0) {
      return { passedPrefix: 0, passed: [] };
    }
    try {
      const parsed = JSON.parse(raw) as Record<string, Object>;
      const rawPrefix = parsed['passedPrefix'];
      const passedPrefix = typeof rawPrefix === 'number' && Number.isInteger(rawPrefix) && rawPrefix >= 0
        ? rawPrefix
        : 0;
      const rawArr = parsed['passed'];
      const sparse: number[] = [];
      if (Array.isArray(rawArr)) {
        for (let i = 0; i < rawArr.length; i++) {
          const val: Object = rawArr[i];
          if (typeof val === 'number' && Number.isInteger(val) && val > passedPrefix) {
            sparse.push(val);
          }
        }
      }
      sparse.sort((a: number, b: number) => a - b);
      return { passedPrefix, passed: sparse.slice(0, MAX_PASSED_ORDINALS) };
    } catch {
      return { passedPrefix: 0, passed: [] };
    }
  }

  readPassedOrdinals(): number[] {
    return this.readPassedState().passed.slice();
  }

  /**
   * Monotonically records passed ordinals:
   * 1. Merges incoming ordinals > current `passedPrefix`.
   * 2. Advances `passedPrefix` across every contiguous `passedPrefix + 1` run.
   * 3. Retains sparse ordinals > `passedPrefix` up to the 200-entry backend bound.
   */
  recordPassedOrdinals(incoming: ReadonlyArray<number>): DiscoverPassedState {
    const current = this.readPassedState();
    let prefix = current.passedPrefix;
    const sparseSet = new Set<number>();
    for (let i = 0; i < current.passed.length; i++) {
      if (current.passed[i] > prefix) {
        sparseSet.add(current.passed[i]);
      }
    }
    for (let i = 0; i < incoming.length; i++) {
      const n = incoming[i];
      if (Number.isInteger(n) && n > prefix) {
        sparseSet.add(n);
      }
    }
    // Fold contiguous ordinals into monotonic `passedPrefix`.
    while (sparseSet.has(prefix + 1)) {
      sparseSet.delete(prefix + 1);
      prefix += 1;
    }

    const sparse: number[] = [];
    sparseSet.forEach((n: number) => {
      sparse.push(n);
    });
    sparse.sort((a: number, b: number) => a - b);
    // Per docs/community/discover-personal-feed-v1.md §4.7: if sparse exceeds 200,
    // fold oldest entries into `passedPrefix` so progress stays strictly monotonic.
    while (sparse.length > MAX_PASSED_ORDINALS) {
      const oldest = sparse.shift();
      if (oldest !== undefined && oldest > prefix) {
        prefix = oldest;
      }
    }

    const nextState: DiscoverPassedState = { passedPrefix: prefix, passed: sparse };
    this.driver.putString(KEY_DISCOVER_PASSED, JSON.stringify(nextState));
    return nextState;
  }

  resetPassedOrdinals(): void {
    this.driver.deleteKey(KEY_DISCOVER_PASSED);
  }

  getCatalogDetail(catalogId: string): CatalogDetail | undefined {
    const hit = this.detailLru.get(catalogId);
    if (hit !== undefined) {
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

  /** Clears account-scoped caches upon account switch or sign-out (HM07). */
  clearAllAccountScopedCaches(): void {
    this.clearDiscoverSnapshot();
    this.resetPassedOrdinals();
    this.detailLru.clear();
    this.scrollAnchors.clear();
  }
}
