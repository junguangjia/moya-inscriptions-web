import {
  PublishedWorkItem,
  TimelineEntry,
  TimelineManifest
} from '@artvenn/core-model';
import { TimelineEditorialClient } from '@artvenn/core-network';
import { TimelinePartCacheStore } from '@artvenn/core-storage';
import {
  TimelineEra,
  TimelineEraInfo,
  TimelineIndex,
  TimelineRailCell,
  TimelineReignMatch,
  TimelineRow,
  TimelineYearBar,
  buildRailCells,
  buildTimelineIndex,
  buildTimelineRows,
  buildYearBars,
  closedTimelineEras,
  listedTimelineEras,
  lookupReign,
  parseTimelineYearInput,
  rowIndexForEra,
  rowIndexForYear,
  rowIndexInEra,
  timelineEraInfo,
  timelineEraOf,
  timelinePositionAt
} from '../model/TimelineDynastyModel';

/** Maximum bar year update rate: <= 2 Hz (500 ms minimum interval). */
export const BAR_YEAR_THROTTLE_MS: number = 500;

/**
 * H5 Timeline state store (`behavior-timeline-home-feed`, `behavior-timeline-card-deck`,
 * `behavior-timeline-deck-backdrop`, `behavior-timeline-entry-posts`,
 * `behavior-harmony-22-dynasty-timeline-and-year-sheet`):
 * - Opens immediately from 30-day content-addressed part cache (#537, zero row/size ceiling).
 * - Paints closed early eras from part 0, fetches only uncached parts, and swaps full list atomically.
 * - Falls back cleanly to `GET /v1/community/timeline` if manifest endpoint is unavailable.
 * - Throttles top-bar year label updates to <= 2 Hz (`500 ms`).
 * - Drives redesigned YearSheet, 9-degree mounted fan card deck, and entry post pagination.
 */
@ObservedV2
export class TimelineStore {
  @Trace entries: TimelineEntry[] = [];
  @Trace rows: TimelineRow[] = [];
  @Trace railCells: TimelineRailCell[] = [];
  @Trace listedEras: TimelineEraInfo[] = [];
  @Trace yearBars: TimelineYearBar[] = [];
  @Trace postCounts: Record<string, number> = {};

  @Trace loading: boolean = false;
  @Trace loadingRemainder: boolean = false;
  @Trace errorMessage: string = '';
  @Trace manifestVersion: string = '';
  @Trace usingCachedBaseline: boolean = false;

  // Bar position & pinned fading dynasty header (throttled <= 2 Hz)
  @Trace activeRowIndex: number = 0;
  @Trace pinnedEra: TimelineEra = '商';
  @Trace barYearLabel: string = '晚商';
  @Trace jumpRevision: number = 0;
  @Trace pendingJumpRowIndex: number = -1;

  // Redesigned YearSheet state
  @Trace yearSheetOpen: boolean = false;
  @Trace yearInputText: string = '';
  @Trace yearInputBce: boolean = false;
  @Trace yearJumpError: string = '';
  @Trace reignMatches: TimelineReignMatch[] = [];

  // Full-window 9-degree fan card deck & entry posts state
  @Trace deckOpen: boolean = false;
  @Trace deckEntries: TimelineEntry[] = [];
  @Trace deckIndex: number = 0;
  @Trace deckPostsEntryId: string = '';
  @Trace deckPosts: PublishedWorkItem[] = [];
  @Trace deckPostsTotal: number = 0;
  @Trace deckPostsPage: number = 1;
  @Trace deckPostsLoading: boolean = false;
  @Trace deckPostsError: string = '';

  private readonly client: TimelineEditorialClient;
  private readonly cache: TimelinePartCacheStore;
  private readonly expandedGroups: Set<string> = new Set<string>();
  private index: TimelineIndex = buildTimelineIndex([]);
  private activeClosedEras: Set<TimelineEra> | undefined = undefined;
  private lastBarUpdateMs: number = 0;
  private loadGeneration: number = 0;
  private deckPostsRequestGen: number = 0;

  constructor(client: TimelineEditorialClient, cache: TimelinePartCacheStore) {
    this.client = client;
    this.cache = cache;
  }

  /** Synchronous warm-start hydration from 30-day device cache (zero network). */
  hydrateFromCache(nowMs: number = Date.now()): boolean {
    const cachedManifest = this.cache.readManifest(nowMs);
    if (cachedManifest === undefined) {
      return false;
    }
    const assembled = this.cache.assembleCompleteManifestEntries(cachedManifest.manifest, nowMs);
    if (assembled !== undefined && assembled.length > 0) {
      this.manifestVersion = cachedManifest.manifest.version;
      this.usingCachedBaseline = true;
      this.applyEntries(assembled, undefined);
      return true;
    }
    const firstPart = this.cache.readFirstPartEntries(cachedManifest.manifest, nowMs);
    if (firstPart !== undefined && firstPart.length > 0) {
      const closed = closedTimelineEras(cachedManifest.manifest);
      if (closed.size > 0) {
        const closedEntries = this.filterEntriesByClosedEras(firstPart, closed);
        if (closedEntries.length > 0) {
          this.manifestVersion = cachedManifest.manifest.version;
          this.usingCachedBaseline = true;
          this.applyEntries(closedEntries, closed);
          return true;
        }
      }
    }
    return false;
  }

  private filterEntriesByClosedEras(
    source: ReadonlyArray<TimelineEntry>,
    closed: Set<TimelineEra>
  ): TimelineEntry[] {
    const out: TimelineEntry[] = [];
    for (let i = 0; i < source.length; i++) {
      const e = source[i];
      if (closed.has(timelineEraOf(e.chapter, e.polity))) {
        out.push(e);
      }
    }
    return out;
  }

  private formatQuotedEtag(etagOrVersion: string): string {
    const trimmed = etagOrVersion.trim();
    if (trimmed.startsWith('"') || trimmed.startsWith('W/"')) {
      return trimmed;
    }
    return `"${trimmed}"`;
  }

  /**
   * Loads Timeline using #537 manifest + 30-day cached content-addressed parts,
   * falling back to `readTimeline` if manifest fails. Never enforces a row ceiling.
   */
  async loadTimeline(forceRefresh: boolean = false, nowMs: number = Date.now()): Promise<void> {
    const gen = ++this.loadGeneration;
    this.errorMessage = '';

    if (this.entries.length === 0) {
      this.hydrateFromCache(nowMs);
    }

    const cachedManifest = this.cache.readManifest(nowMs);
    const hasCompleteCache =
      cachedManifest !== undefined &&
      this.cache.assembleCompleteManifestEntries(cachedManifest.manifest, nowMs) !== undefined;

    if (this.entries.length === 0) {
      this.loading = true;
    }

    // Fetch viewer post counts in parallel without blocking timeline paint.
    this.refreshPostCounts();

    const ifNoneMatch = !forceRefresh && hasCompleteCache && cachedManifest !== undefined
      ? this.formatQuotedEtag(cachedManifest.etag ?? cachedManifest.manifest.version)
      : undefined;
    const manifestRes = await this.client.readTimelineManifest(ifNoneMatch);
    if (gen !== this.loadGeneration) {
      return;
    }

    if (manifestRes.ok && manifestRes.data !== undefined) {
      if (manifestRes.data.notModified && cachedManifest !== undefined) {
        const cachedFull = this.cache.assembleCompleteManifestEntries(cachedManifest.manifest, nowMs);
        if (cachedFull !== undefined) {
          this.manifestVersion = cachedManifest.manifest.version;
          this.usingCachedBaseline = false;
          this.applyEntries(cachedFull, undefined);
          this.loading = false;
          this.loadingRemainder = false;
          return;
        }
      }

      const manifest: TimelineManifest | undefined = manifestRes.data.payload;
      if (manifest !== undefined) {
        const resolvedEtag = this.formatQuotedEtag(manifestRes.data.etag ?? manifest.version);
        const ok = await this.loadManifestParts(manifest, resolvedEtag, gen, nowMs);
        if (gen !== this.loadGeneration) {
          return;
        }
        if (ok) {
          this.manifestVersion = manifest.version;
          this.usingCachedBaseline = false;
          this.loading = false;
          this.loadingRemainder = false;
          return;
        }
      }
    }

    // Fallback to full `GET /v1/community/timeline` endpoint.
    const fullRes = await this.client.readTimeline();
    if (gen !== this.loadGeneration) {
      return;
    }
    this.loading = false;
    this.loadingRemainder = false;
    if (fullRes.ok && fullRes.data !== undefined && fullRes.data.payload !== undefined) {
      this.usingCachedBaseline = false;
      this.applyEntries(fullRes.data.payload.entries.slice(), undefined);
      return;
    }
    if (this.entries.length === 0 || this.activeClosedEras !== undefined) {
      this.errorMessage = fullRes.errorMessage ?? manifestRes.errorMessage ?? '时间轴暂时无法载入，请稍后重试。';
    }
  }

  private async loadManifestParts(
    manifest: TimelineManifest,
    resolvedEtag: string,
    gen: number,
    nowMs: number
  ): Promise<boolean> {
    if (manifest.parts.length === 0) {
      this.cache.saveManifest(manifest, resolvedEtag, nowMs);
      this.applyEntries([], undefined);
      return true;
    }

    // Fast path: every part already cached within 30-day TTL!
    const completeCached = this.cache.assembleCompleteManifestEntries(manifest, nowMs);
    if (completeCached !== undefined) {
      this.cache.saveManifest(manifest, resolvedEtag, nowMs);
      this.applyEntries(completeCached, undefined);
      this.pruneUnreferencedParts(manifest, nowMs);
      return true;
    }

    const partData: Array<ReadonlyArray<TimelineEntry> | undefined> = [];
    for (let i = 0; i < manifest.parts.length; i++) {
      const cached = this.cache.readPart(manifest.parts[i].id, nowMs);
      partData.push(cached !== undefined ? cached.entries : undefined);
    }

    // Fetch part 0 first so closed early dynasties paint right away!
    if (partData[0] === undefined) {
      const p0Res = await this.client.readTimelinePart(manifest.parts[0].id);
      if (gen !== this.loadGeneration) {
        return false;
      }
      if (!p0Res.ok || p0Res.data?.payload === undefined) {
        return false;
      }
      partData[0] = p0Res.data.payload.entries;
      this.cache.savePart(manifest.parts[0].id, p0Res.data.payload.entries, nowMs);
    }

    // Paint ONLY closed early eras from part 0 (matching Web `timelineStartOf`) while remaining parts stream in.
    if (this.entries.length === 0 && partData[0] !== undefined) {
      const closed = closedTimelineEras(manifest);
      if (closed.size > 0) {
        const closedEntries = this.filterEntriesByClosedEras(partData[0], closed);
        if (closedEntries.length > 0) {
          this.applyEntries(closedEntries, closed);
          this.loading = false;
        }
      }
    }

    this.loadingRemainder = manifest.parts.length > 1;
    // Fetch remaining uncached parts without imposing any ceiling.
    for (let i = 1; i < manifest.parts.length; i++) {
      if (partData[i] !== undefined) {
        continue;
      }
      const pRes = await this.client.readTimelinePart(manifest.parts[i].id);
      if (gen !== this.loadGeneration) {
        return false;
      }
      if (!pRes.ok || pRes.data?.payload === undefined) {
        return false;
      }
      partData[i] = pRes.data.payload.entries;
      this.cache.savePart(manifest.parts[i].id, pRes.data.payload.entries, nowMs);
    }

    // Atomically persist new manifest and swap complete list ONLY once every part succeeded!
    const assembled: TimelineEntry[] = [];
    for (let i = 0; i < partData.length; i++) {
      const chunk = partData[i];
      if (chunk === undefined) {
        return false;
      }
      for (let j = 0; j < chunk.length; j++) {
        assembled.push(chunk[j]);
      }
    }
    this.cache.saveManifest(manifest, resolvedEtag, nowMs);
    this.applyEntries(assembled, undefined);
    this.pruneUnreferencedParts(manifest, nowMs);
    return true;
  }

  private pruneUnreferencedParts(manifest: TimelineManifest, nowMs: number): void {
    const keepIds: string[] = [];
    for (let i = 0; i < manifest.parts.length; i++) {
      keepIds.push(manifest.parts[i].id);
    }
    this.cache.pruneExpiredParts(keepIds, nowMs);
  }

  async refreshPostCounts(): Promise<void> {
    const res = await this.client.readTimelinePostCounts();
    if (res.ok && res.data !== undefined) {
      this.postCounts = res.data.counts;
    }
  }

  postCountFor(entryId: string): number {
    const val = this.postCounts[entryId];
    return typeof val === 'number' && val > 0 ? val : 0;
  }

  private applyEntries(nextEntries: TimelineEntry[], closed: Set<TimelineEra> | undefined): void {
    this.entries = nextEntries;
    this.activeClosedEras = closed;
    this.index = buildTimelineIndex(nextEntries);
    this.rebuildRows();
    this.listedEras = listedTimelineEras(this.index, closed);
    this.yearBars = buildYearBars(this.index);
    if (this.rows.length > 0) {
      this.updateVisibleRow(Math.min(this.activeRowIndex, this.rows.length - 1), Date.now(), true);
    }
  }

  private rebuildRows(): void {
    this.rows = buildTimelineRows(this.index, this.expandedGroups, this.activeClosedEras);
    this.railCells = buildRailCells(this.index, this.rows, this.activeClosedEras);
  }

  toggleGroupExpanded(groupKey: string): void {
    if (this.expandedGroups.has(groupKey)) {
      this.expandedGroups.delete(groupKey);
    } else {
      this.expandedGroups.add(groupKey);
    }
    this.rebuildRows();
  }

  /**
   * Updates active pinned dynasty & top-bar year indicator, throttled to <= 2 Hz (500 ms)
   * unless `force === true` (used on explicit jump or initial paint).
   */
  updateVisibleRow(rowIndex: number, nowMs: number = Date.now(), force: boolean = false): void {
    if (rowIndex < 0 || rowIndex >= this.rows.length) {
      return;
    }
    this.activeRowIndex = rowIndex;
    if (!force && nowMs - this.lastBarUpdateMs < BAR_YEAR_THROTTLE_MS) {
      return;
    }
    this.lastBarUpdateMs = nowMs;
    const pos = timelinePositionAt(this.rows, rowIndex);
    if (pos !== null) {
      this.pinnedEra = pos.era;
      this.barYearLabel = pos.label;
    }
  }

  pinnedEraInfo(): TimelineEraInfo {
    return timelineEraInfo(this.pinnedEra);
  }

  // ---------------------------------------------------------------------------
  // YearSheet & Rail Navigation
  // ---------------------------------------------------------------------------

  openYearSheet(): void {
    this.yearInputText = '';
    this.yearJumpError = '';
    this.reignMatches = [];
    this.yearSheetOpen = true;
  }

  closeYearSheet(): void {
    this.yearSheetOpen = false;
  }

  updateYearInput(text: string): void {
    this.yearInputText = text;
    this.yearJumpError = '';
    this.reignMatches = lookupReign(this.index, text);
  }

  toggleYearBce(): void {
    this.yearInputBce = !this.yearInputBce;
    this.yearJumpError = '';
  }

  jumpToRowIndex(rowIdx: number): number {
    const safeIdx = Math.max(0, Math.min(Math.max(0, this.rows.length - 1), rowIdx));
    this.pendingJumpRowIndex = safeIdx;
    this.jumpRevision += 1;
    this.updateVisibleRow(safeIdx, Date.now(), true);
    return safeIdx;
  }

  jumpToEra(era: TimelineEra): number {
    const target = rowIndexForEra(this.rows, era);
    this.yearSheetOpen = false;
    this.yearInputText = '';
    this.yearJumpError = '';
    this.reignMatches = [];
    return this.jumpToRowIndex(target);
  }

  jumpToReign(match: TimelineReignMatch): number {
    const target = rowIndexInEra(this.rows, match.era, match.year);
    this.yearSheetOpen = false;
    this.yearInputText = '';
    this.yearJumpError = '';
    this.reignMatches = [];
    return this.jumpToRowIndex(target);
  }

  submitYearJump(): number {
    const parsed = parseTimelineYearInput(this.yearInputText, this.yearInputBce);
    if (parsed === null) {
      if (this.reignMatches.length > 0) {
        return this.jumpToReign(this.reignMatches[0]);
      }
      this.yearJumpError = '请输入有效年份（如 353、前219）或年号（如 永和、贞观）。';
      return -1;
    }
    const target = rowIndexForYear(this.rows, parsed);
    this.yearSheetOpen = false;
    this.yearInputText = '';
    this.yearJumpError = '';
    this.reignMatches = [];
    return this.jumpToRowIndex(target);
  }

  // ---------------------------------------------------------------------------
  // Full-Window 9-Degree Mounted Fan Card Deck & Entry Posts
  // ---------------------------------------------------------------------------

  openCardDeckForEntry(entryId: string): boolean {
    // Build deck ordered along timeline entries (preserving chronological reading).
    const ordered: TimelineEntry[] = [];
    let targetIdx = -1;
    for (let i = 0; i < this.rows.length; i++) {
      const row = this.rows[i];
      if (row.kind === 'entry' && row.entry !== undefined) {
        if (row.entry.id === entryId) {
          targetIdx = ordered.length;
        }
        ordered.push(row.entry);
      } else if (row.kind === 'group' && row.groupEntries !== undefined) {
        for (let j = 0; j < row.groupEntries.length; j++) {
          if (row.groupEntries[j].id === entryId) {
            targetIdx = ordered.length;
          }
          ordered.push(row.groupEntries[j]);
        }
      }
    }
    if (ordered.length === 0 || targetIdx < 0) {
      return false;
    }
    this.deckEntries = ordered;
    this.deckIndex = targetIdx;
    this.deckOpen = true;
    this.loadDeckEntryPosts(ordered[targetIdx].id, true);
    return true;
  }

  closeCardDeck(): void {
    this.deckOpen = false;
    this.deckPostsRequestGen += 1;
  }

  selectDeckIndex(nextIdx: number): void {
    if (this.deckEntries.length === 0) {
      return;
    }
    const clamped = Math.max(0, Math.min(this.deckEntries.length - 1, nextIdx));
    const entryId = this.deckEntries[clamped].id;
    if (clamped === this.deckIndex && this.deckPostsEntryId === entryId && this.deckPosts.length > 0) {
      return;
    }
    this.deckIndex = clamped;
    this.loadDeckEntryPosts(entryId, true);
  }

  activeDeckEntry(): TimelineEntry | undefined {
    if (this.deckIndex < 0 || this.deckIndex >= this.deckEntries.length) {
      return undefined;
    }
    return this.deckEntries[this.deckIndex];
  }

  hasMoreDeckPosts(): boolean {
    return this.deckPosts.length < this.deckPostsTotal;
  }

  async loadDeckEntryPosts(entryId: string, reset: boolean): Promise<void> {
    const reqGen = ++this.deckPostsRequestGen;
    const isTargetChange = this.deckPostsEntryId !== entryId;
    const effectiveReset = reset || isTargetChange;
    const nextPage = effectiveReset ? 1 : this.deckPostsPage + 1;
    this.deckPostsEntryId = entryId;
    if (effectiveReset) {
      this.deckPosts = [];
      this.deckPostsTotal = 0;
      this.deckPostsPage = 1;
    }
    this.deckPostsLoading = true;
    this.deckPostsError = '';
    const res = await this.client.readTimelineEntryPosts(entryId, nextPage, 20);
    if (reqGen !== this.deckPostsRequestGen) {
      return;
    }
    this.deckPostsLoading = false;
    if (!res.ok || res.data === undefined) {
      this.deckPostsError = res.errorMessage ?? '节点帖子暂时无法载入。';
      return;
    }
    this.deckPostsEntryId = entryId;
    this.deckPostsPage = res.data.page;
    this.deckPostsTotal = res.data.total;
    if (effectiveReset) {
      this.deckPosts = res.data.items.slice();
    } else {
      const seen = new Set<string>();
      const merged: PublishedWorkItem[] = [];
      for (let i = 0; i < this.deckPosts.length; i++) {
        const item = this.deckPosts[i];
        if (!seen.has(item.id)) {
          seen.add(item.id);
          merged.push(item);
        }
      }
      for (let i = 0; i < res.data.items.length; i++) {
        const item = res.data.items[i];
        if (!seen.has(item.id)) {
          seen.add(item.id);
          merged.push(item);
        }
      }
      this.deckPosts = merged;
    }
  }
}
