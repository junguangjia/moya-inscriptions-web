import {
  TimelineEntry,
  TimelineManifest
} from '@artvenn/core-model';
import { KeyValueDriver } from '../storage/KeyValueDriver';

/** 30-day TTL per amendment 2026-12-24-timeline-without-ceilings & #537. */
export const TIMELINE_PART_CACHE_TTL_MS: number = 30 * 24 * 60 * 60 * 1000;

const KEY_MANIFEST: string = 'artvenn.timeline.manifest_v1';
const KEY_PART_INDEX: string = 'artvenn.timeline.part_index_v1';
const KEY_PART_PREFIX: string = 'artvenn.timeline.part_v1.';

export interface CachedTimelineManifestRecord {
  readonly manifest: TimelineManifest;
  readonly etag: string | undefined;
  readonly savedAtMs: number;
}

export interface CachedTimelinePartRecord {
  readonly partId: string;
  readonly entries: ReadonlyArray<TimelineEntry>;
  readonly savedAtMs: number;
}

interface PartIndexEntry {
  readonly partId: string;
  readonly savedAtMs: number;
}

/**
 * Content-addressed 30-day device cache for Home Timeline manifest and parts (#537):
 * - Imposes ZERO row-count or byte ceilings (`2026-12-24-timeline-without-ceilings.md`).
 * - Stores public catalog/timeline parts independently of account sign-out/switching
 *   so Timeline opens instantaneously across sessions.
 * - Parts are immutable by 32-hex content-addressed `partId`; expired unreferenced
 *   parts past 30 days are pruned on manifest refresh.
 */
export class TimelinePartCacheStore {
  private readonly driver: KeyValueDriver;

  constructor(driver: KeyValueDriver) {
    this.driver = driver;
  }

  readManifest(nowMs: number = Date.now()): CachedTimelineManifestRecord | undefined {
    const raw = this.driver.getString(KEY_MANIFEST);
    if (raw === undefined || raw.length === 0) {
      return undefined;
    }
    try {
      const parsed = JSON.parse(raw) as CachedTimelineManifestRecord;
      if (
        parsed.manifest === undefined ||
        typeof parsed.manifest.version !== 'string' ||
        !Array.isArray(parsed.manifest.parts)
      ) {
        return undefined;
      }
      if (typeof parsed.savedAtMs === 'number' && nowMs - parsed.savedAtMs > TIMELINE_PART_CACHE_TTL_MS) {
        return undefined;
      }
      return parsed;
    } catch {
      return undefined;
    }
  }

  saveManifest(manifest: TimelineManifest, etag: string | undefined, nowMs: number = Date.now()): void {
    const record: CachedTimelineManifestRecord = {
      manifest,
      etag,
      savedAtMs: nowMs
    };
    this.driver.putString(KEY_MANIFEST, JSON.stringify(record));
  }

  readPart(partId: string, nowMs: number = Date.now()): CachedTimelinePartRecord | undefined {
    const raw = this.driver.getString(`${KEY_PART_PREFIX}${partId}`);
    if (raw === undefined || raw.length === 0) {
      return undefined;
    }
    try {
      const parsed = JSON.parse(raw) as CachedTimelinePartRecord;
      if (!Array.isArray(parsed.entries)) {
        return undefined;
      }
      if (typeof parsed.savedAtMs === 'number' && nowMs - parsed.savedAtMs > TIMELINE_PART_CACHE_TTL_MS) {
        this.driver.deleteKey(`${KEY_PART_PREFIX}${partId}`);
        return undefined;
      }
      return parsed;
    } catch {
      return undefined;
    }
  }

  savePart(partId: string, entries: ReadonlyArray<TimelineEntry>, nowMs: number = Date.now()): void {
    const record: CachedTimelinePartRecord = {
      partId,
      entries,
      savedAtMs: nowMs
    };
    this.driver.putString(`${KEY_PART_PREFIX}${partId}`, JSON.stringify(record));
    const idx = this.readPartIndex();
    const next: PartIndexEntry[] = [];
    for (let i = 0; i < idx.length; i++) {
      if (idx[i].partId !== partId) {
        next.push(idx[i]);
      }
    }
    next.push({ partId, savedAtMs: nowMs });
    this.driver.putString(KEY_PART_INDEX, JSON.stringify(next));
  }

  /**
   * Reassembles all cached entries matching `manifest.parts` in exact manifest order.
   * Returns `undefined` if any part is missing or expired (a reader swaps the whole
   * list in at once and never exposes a gapped middle).
   */
  assembleCompleteManifestEntries(
    manifest: TimelineManifest,
    nowMs: number = Date.now()
  ): TimelineEntry[] | undefined {
    const all: TimelineEntry[] = [];
    for (let i = 0; i < manifest.parts.length; i++) {
      const part = this.readPart(manifest.parts[i].id, nowMs);
      if (part === undefined) {
        return undefined;
      }
      for (let j = 0; j < part.entries.length; j++) {
        all.push(part.entries[j]);
      }
    }
    return all;
  }

  /** Returns cached first-part entries for early-beginning paint when available. */
  readFirstPartEntries(
    manifest: TimelineManifest,
    nowMs: number = Date.now()
  ): ReadonlyArray<TimelineEntry> | undefined {
    if (manifest.parts.length === 0) {
      return [];
    }
    const first = this.readPart(manifest.parts[0].id, nowMs);
    return first !== undefined ? first.entries : undefined;
  }

  /** Prunes cached parts not in `keepPartIds` whose age exceeds 30 days. */
  pruneExpiredParts(keepPartIds: ReadonlyArray<string>, nowMs: number = Date.now()): number {
    const keep = new Set<string>(keepPartIds);
    const idx = this.readPartIndex();
    const retained: PartIndexEntry[] = [];
    let removed = 0;
    for (let i = 0; i < idx.length; i++) {
      const entry = idx[i];
      const expired = nowMs - entry.savedAtMs > TIMELINE_PART_CACHE_TTL_MS;
      if (expired && !keep.has(entry.partId)) {
        this.driver.deleteKey(`${KEY_PART_PREFIX}${entry.partId}`);
        removed += 1;
      } else {
        retained.push(entry);
      }
    }
    this.driver.putString(KEY_PART_INDEX, JSON.stringify(retained));
    return removed;
  }

  /** Clears all cached timeline manifest and part records (used when leaving QA scenarios). */
  clearAll(): void {
    const idx = this.readPartIndex();
    for (let i = 0; i < idx.length; i++) {
      this.driver.deleteKey(`${KEY_PART_PREFIX}${idx[i].partId}`);
    }
    this.driver.deleteKey(KEY_PART_INDEX);
    this.driver.deleteKey(KEY_MANIFEST);
  }

  private readPartIndex(): PartIndexEntry[] {
    const raw = this.driver.getString(KEY_PART_INDEX);
    if (raw === undefined || raw.length === 0) {
      return [];
    }
    try {
      const parsed = JSON.parse(raw) as Object[];
      if (!Array.isArray(parsed)) {
        return [];
      }
      const out: PartIndexEntry[] = [];
      for (let i = 0; i < parsed.length; i++) {
        const row = parsed[i] as Record<string, Object>;
        if (typeof row['partId'] === 'string' && typeof row['savedAtMs'] === 'number') {
          out.push({ partId: row['partId'] as string, savedAtMs: row['savedAtMs'] as number });
        }
      }
      return out;
    } catch {
      return [];
    }
  }
}
