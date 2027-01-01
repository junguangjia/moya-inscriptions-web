import {
  CalligraphySubCategory,
  CatalogActiveFilters,
  CatalogFilterOptions,
  CatalogKind,
  CatalogSearchItem,
  CatalogSummaryItem,
  EMPTY_ACTIVE_FILTERS,
  MAX_ACTIVE_FILTER_SELECTIONS,
  countActiveFilterSelections,
  validateCatalogSearchQuery
} from '@artvenn/core-model';
import {
  HttpCancellationToken,
  PublicApiClient
} from '@artvenn/core-network';
import {
  QaScenarioId,
  buildQaCatalogItems,
  buildQaFilterOptions,
  isQaEnabledForEnvironment
} from '@artvenn/feature-qa';

export type CatalogTabMode = 'inscription' | 'calligraphy';
export type CatalogDisplayMode = 'stele_wall' | 'two_column';
export type CatalogFilterDimension =
  | 'dynasty'
  | 'script'
  | 'originalRegion'
  | 'calligrapher'
  | 'textAuthor';

@ObservedV2
export class CatalogBrowseStore {
  @Trace activeTab: CatalogTabMode = 'inscription';
  @Trace calligraphySub: CalligraphySubCategory = 'all';
  @Trace displayMode: CatalogDisplayMode = 'stele_wall';

  // Per-tab independent datasets so the 2-page horizontal Swiper (`碑刻` <-> `书帖`)
  // renders live content on both sides during interactive drag without flash.
  @Trace inscriptionItems: CatalogSummaryItem[] = [];
  @Trace calligraphyItems: CatalogSummaryItem[] = [];
  @Trace inscriptionLoading: boolean = false;
  @Trace calligraphyLoading: boolean = false;
  @Trace inscriptionHasMore: boolean = false;
  @Trace calligraphyHasMore: boolean = false;
  @Trace inscriptionError: string = '';
  @Trace calligraphyError: string = '';

  // Active-tab mirrors kept in sync for backward-compatible callers and unit tests.
  @Trace items: CatalogSummaryItem[] = [];
  @Trace loading: boolean = false;
  @Trace loadingMore: boolean = false;
  @Trace hasMore: boolean = false;
  @Trace errorMessage: string = '';

  // Title-bar Search state (HM05)
  @Trace searchOpen: boolean = false;
  @Trace searchInput: string = '';
  @Trace submittedQuery: string = '';
  @Trace searchResults: CatalogSearchItem[] = [];
  @Trace searching: boolean = false;
  @Trace searchError: string = '';

  // Single-page Word-Cell Filter state (HM05)
  @Trace filterSheetOpen: boolean = false;
  @Trace filterOptions: CatalogFilterOptions | undefined = undefined;
  @Trace filterOptionsError: string = '';
  @Trace filterOptionsLoading: boolean = false;
  @Trace activeFilters: CatalogActiveFilters = EMPTY_ACTIVE_FILTERS;
  @Trace qaScenario: QaScenarioId = 'live_backend';

  private filterOptionsKind: CatalogTabMode | undefined = undefined;
  private filterOptionsLoadGen: number = 0;

  private inscriptionPage: number = 1;
  private calligraphyPage: number = 1;
  private inscriptionLoadingMore: boolean = false;
  private calligraphyLoadingMore: boolean = false;
  private inscriptionDiscoverSequence: string | undefined = undefined;
  private calligraphyDiscoverSequence: string | undefined = undefined;
  private inscriptionDiscoverNextAfter: number = 0;
  private calligraphyDiscoverNextAfter: number = 0;
  private inscriptionLoadedSignature: string = '';
  private calligraphyLoadedSignature: string = '';
  private inscriptionInflightSignature: string = '';
  private calligraphyInflightSignature: string = '';
  private inscriptionLoadGen: number = 0;
  private calligraphyLoadGen: number = 0;
  private activeSearchToken: HttpCancellationToken | undefined = undefined;
  private readonly api: PublicApiClient;

  constructor(api: PublicApiClient) {
    this.api = api;
  }

  private nextLoadGen(tab: CatalogTabMode): number {
    if (tab === 'calligraphy') {
      this.calligraphyLoadGen += 1;
      return this.calligraphyLoadGen;
    }
    this.inscriptionLoadGen += 1;
    return this.inscriptionLoadGen;
  }

  private currentLoadGen(tab: CatalogTabMode): number {
    return tab === 'calligraphy' ? this.calligraphyLoadGen : this.inscriptionLoadGen;
  }

  setQaScenario(scenario: QaScenarioId): void {
    if (!isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      this.qaScenario = 'live_backend';
      return;
    }
    this.qaScenario = scenario;
    this.inscriptionLoadedSignature = '';
    this.calligraphyLoadedSignature = '';
  }

  private mergeUniqueCatalogItems(
    existing: ReadonlyArray<CatalogSummaryItem>,
    incoming: ReadonlyArray<CatalogSummaryItem>
  ): CatalogSummaryItem[] {
    const out = existing.slice();
    const seen = new Set<string>();
    for (let i = 0; i < existing.length; i++) {
      seen.add(existing[i].id);
    }
    for (let i = 0; i < incoming.length; i++) {
      if (!seen.has(incoming[i].id)) {
        seen.add(incoming[i].id);
        out.push(incoming[i]);
      }
    }
    return out;
  }

  activeFilterCount(): number {
    return countActiveFilterSelections(this.activeFilters);
  }

  itemsForTab(tab: CatalogTabMode): CatalogSummaryItem[] {
    return tab === 'calligraphy' ? this.calligraphyItems : this.inscriptionItems;
  }

  isLoadingTab(tab: CatalogTabMode): boolean {
    return tab === 'calligraphy' ? this.calligraphyLoading : this.inscriptionLoading;
  }

  errorForTab(tab: CatalogTabMode): string {
    return tab === 'calligraphy' ? this.calligraphyError : this.inscriptionError;
  }

  private buildLoadSignature(tab: CatalogTabMode): string {
    const f = this.activeFilters;
    const regionPart = tab === 'inscription' ? f.originalRegion.join(',') : '';
    const subPart = tab === 'calligraphy' ? this.calligraphySub : 'all';
    return `${this.qaScenario}|${subPart}|${f.dynasty.join(',')}|${f.script.join(',')}|${regionPart}|${f.calligrapher.join(',')}|${f.textAuthor.join(',')}`;
  }

  private syncActiveTabMirrors(): void {
    if (this.activeTab === 'calligraphy') {
      this.items = this.calligraphyItems;
      this.loading = this.calligraphyLoading;
      this.loadingMore = this.calligraphyLoadingMore;
      this.hasMore = this.calligraphyHasMore;
      this.errorMessage = this.calligraphyError;
    } else {
      this.items = this.inscriptionItems;
      this.loading = this.inscriptionLoading;
      this.loadingMore = this.inscriptionLoadingMore;
      this.hasMore = this.inscriptionHasMore;
      this.errorMessage = this.inscriptionError;
    }
  }

  selectTab(tab: CatalogTabMode): void {
    if (this.activeTab === tab) {
      if (this.itemsForTab(tab).length === 0 && !this.isLoadingTab(tab)) {
        this.loadTab(tab, true);
      }
      return;
    }
    this.activeTab = tab;
    // Only `inscription` accepts nonempty `originalRegion` in OpenAPI InscriptionFilters.
    if (tab === 'calligraphy' && this.activeFilters.originalRegion.length > 0) {
      this.activeFilters = {
        dynasty: this.activeFilters.dynasty,
        script: this.activeFilters.script,
        originalRegion: [],
        calligrapher: this.activeFilters.calligrapher,
        textAuthor: this.activeFilters.textAuthor
      };
    }
    this.syncActiveTabMirrors();
    const expectedSig = this.buildLoadSignature(tab);
    const loadedSig = tab === 'calligraphy' ? this.calligraphyLoadedSignature : this.inscriptionLoadedSignature;
    const inflightSig = tab === 'calligraphy' ? this.calligraphyInflightSignature : this.inscriptionInflightSignature;
    if (loadedSig !== expectedSig && !(this.isLoadingTab(tab) && inflightSig === expectedSig)) {
      this.loadTab(tab, true);
    }
  }

  selectCalligraphySub(sub: CalligraphySubCategory): void {
    this.calligraphySub = sub;
    // Honest ink/rubbing sub-category state: never infer from title or image (HM05).
    this.loadTab('calligraphy', true);
  }

  toggleDisplayMode(): void {
    this.displayMode = this.displayMode === 'stele_wall' ? 'two_column' : 'stele_wall';
  }

  updateSearchInput(nextText: string): void {
    this.searchInput = nextText;
    this.searchError = '';
    // Immediately cancel in-flight search on any input change (HM05).
    if (this.activeSearchToken !== undefined) {
      this.activeSearchToken.cancel();
      this.activeSearchToken = undefined;
    }
    if (nextText.trim().length === 0) {
      this.submittedQuery = '';
      this.searchResults = [];
      this.searching = false;
    }
  }

  closeSearch(): void {
    if (this.activeSearchToken !== undefined) {
      this.activeSearchToken.cancel();
      this.activeSearchToken = undefined;
    }
    this.searchOpen = false;
    this.searching = false;
  }

  async submitSearch(): Promise<void> {
    const check = validateCatalogSearchQuery(this.searchInput);
    if (!check.valid) {
      this.searchError = '请输入 1–200 字的检索词。';
      return;
    }
    if (this.activeSearchToken !== undefined) {
      this.activeSearchToken.cancel();
    }
    const cancelCtrl = new HttpCancellationToken();
    this.activeSearchToken = cancelCtrl;
    this.searching = true;
    this.searchError = '';
    this.submittedQuery = check.normalized;

    if (this.qaScenario !== 'live_backend' && isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      const qaItems = buildQaCatalogItems(this.qaScenario);
      const matched: CatalogSearchItem[] = [];
      for (let i = 0; i < qaItems.length; i++) {
        const it = qaItems[i];
        let hasAlias = false;
        for (let j = 0; j < it.aliases.length; j++) {
          if (it.aliases[j].includes(check.normalized)) {
            hasAlias = true;
            break;
          }
        }
        let hasContributor = false;
        for (let j = 0; j < it.contributors.length; j++) {
          if (it.contributors[j].name.includes(check.normalized)) {
            hasContributor = true;
            break;
          }
        }
        if (it.title === check.normalized) {
          matched.push({ summary: it, matchKind: 'title-exact' });
        } else if (it.title.includes(check.normalized) || hasAlias) {
          matched.push({ summary: it, matchKind: 'title-alias-partial' });
        } else if (
          hasContributor ||
          (it.periodLabel !== undefined && it.periodLabel.includes(check.normalized)) ||
          (it.scriptStyle !== undefined && it.scriptStyle.includes(check.normalized)) ||
          (it.province !== undefined && it.province.includes(check.normalized))
        ) {
          matched.push({ summary: it, matchKind: 'structured' });
        } else if (it.summary !== undefined && it.summary.includes(check.normalized)) {
          matched.push({ summary: it, matchKind: 'body' });
        }
      }
      this.searchResults = matched;
      this.searching = false;
      return;
    }

    // Search spans both inscriptions and calligraphy so users find any work regardless of active tab.
    const res = await this.api.searchCatalog(check.normalized, undefined, 1, 24, cancelCtrl);
    if (cancelCtrl.isCancelled() || res.cancelled) {
      return;
    }
    this.searching = false;
    if (!res.ok || res.data === undefined) {
      this.searchError = res.errorMessage ?? '检索暂时不可用，请重试。';
      return;
    }
    this.searchResults = res.data.items.slice();
  }

  async loadFilterOptions(): Promise<void> {
    const kind: 'inscription' | 'calligraphy' = this.activeTab === 'calligraphy' ? 'calligraphy' : 'inscription';
    if (this.qaScenario !== 'live_backend' && isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      this.filterOptions = buildQaFilterOptions();
      this.filterOptionsKind = kind;
      this.filterOptionsError = '';
      this.filterOptionsLoading = false;
      return;
    }
    if (this.filterOptionsKind !== kind) {
      this.filterOptions = undefined;
    }
    const gen = ++this.filterOptionsLoadGen;
    this.filterOptionsLoading = true;
    this.filterOptionsError = '';
    const res = await this.api.readFilterOptions(kind);
    if (gen !== this.filterOptionsLoadGen) {
      return;
    }
    this.filterOptionsLoading = false;
    if (res.ok && res.data !== undefined) {
      this.filterOptions = res.data;
      this.filterOptionsKind = kind;
    } else {
      this.filterOptionsError = res.errorMessage ?? '筛选项暂时无法载入，请重试。';
    }
  }

  applyCommittedFilters(next: CatalogActiveFilters): void {
    this.activeFilters = {
      dynasty: next.dynasty.slice(),
      script: next.script.slice(),
      originalRegion: next.originalRegion.slice(),
      calligrapher: next.calligrapher.slice(),
      textAuthor: next.textAuthor.slice()
    };
  }

  toggleFilterValue(dimension: CatalogFilterDimension, value: string): void {
    const nextDynasty = this.activeFilters.dynasty.slice();
    const nextScript = this.activeFilters.script.slice();
    const nextRegion = this.activeFilters.originalRegion.slice();
    const nextCalligrapher = this.activeFilters.calligrapher.slice();
    const nextTextAuthor = this.activeFilters.textAuthor.slice();

    const target = dimension === 'dynasty'
      ? nextDynasty
      : dimension === 'script'
        ? nextScript
        : dimension === 'originalRegion'
          ? nextRegion
          : dimension === 'calligrapher'
            ? nextCalligrapher
            : nextTextAuthor;

    const existing = target.indexOf(value);
    if (existing >= 0) {
      target.splice(existing, 1);
    } else if (this.activeFilterCount() < MAX_ACTIVE_FILTER_SELECTIONS) {
      target.push(value);
    }

    this.activeFilters = {
      dynasty: nextDynasty,
      script: nextScript,
      originalRegion: nextRegion,
      calligrapher: nextCalligrapher,
      textAuthor: nextTextAuthor
    };
  }

  clearFilters(): void {
    this.activeFilters = EMPTY_ACTIVE_FILTERS;
  }

  async loadCatalog(reset: boolean = true): Promise<void> {
    await this.loadTab(this.activeTab, reset);
    if (reset) {
      const sibling: CatalogTabMode = this.activeTab === 'inscription' ? 'calligraphy' : 'inscription';
      const siblingSig = this.buildLoadSignature(sibling);
      const loadedSig = sibling === 'calligraphy' ? this.calligraphyLoadedSignature : this.inscriptionLoadedSignature;
      const inflightSig = sibling === 'calligraphy' ? this.calligraphyInflightSignature : this.inscriptionInflightSignature;
      if (loadedSig !== siblingSig && !(this.isLoadingTab(sibling) && inflightSig === siblingSig)) {
        // Warm the sibling tab so horizontal swiping immediately reveals populated steles/calligraphy.
        this.loadTab(sibling, true);
      }
    }
  }

  async loadTab(tab: CatalogTabMode, reset: boolean = true): Promise<void> {
    const sig = this.buildLoadSignature(tab);

    if (!reset) {
      const busyMore = tab === 'calligraphy' ? this.calligraphyLoadingMore : this.inscriptionLoadingMore;
      const busyInitial = this.isLoadingTab(tab);
      const more = tab === 'calligraphy' ? this.calligraphyHasMore : this.inscriptionHasMore;
      if (busyMore || busyInitial || !more) {
        return;
      }
    }

    const gen = this.nextLoadGen(tab);

    // Honest Calligraphy 墨迹/拓本 empty state: no backend category taxonomy yet -> never infer!
    if (tab === 'calligraphy' && this.calligraphySub !== 'all') {
      this.calligraphyItems = [];
      this.calligraphyHasMore = false;
      this.calligraphyLoading = false;
      this.calligraphyLoadingMore = false;
      this.calligraphyInflightSignature = '';
      this.calligraphyError = '';
      this.calligraphyLoadedSignature = sig;
      this.syncActiveTabMirrors();
      return;
    }

    if (this.qaScenario !== 'live_backend' && isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      this.applyQaCatalogForTab(tab, sig);
      return;
    }

    if (reset) {
      if (tab === 'calligraphy') {
        this.calligraphyPage = 1;
        this.calligraphyLoading = true;
        this.calligraphyLoadingMore = false;
        this.calligraphyInflightSignature = sig;
        this.calligraphyError = '';
      } else {
        this.inscriptionPage = 1;
        this.inscriptionLoading = true;
        this.inscriptionLoadingMore = false;
        this.inscriptionInflightSignature = sig;
        this.inscriptionError = '';
      }
      this.syncActiveTabMirrors();
    } else {
      if (tab === 'calligraphy') {
        this.calligraphyLoadingMore = true;
        this.calligraphyInflightSignature = sig;
      } else {
        this.inscriptionLoadingMore = true;
        this.inscriptionInflightSignature = sig;
      }
      this.syncActiveTabMirrors();
    }

    const effectiveFilters: CatalogActiveFilters = tab === 'calligraphy'
      ? {
          dynasty: this.activeFilters.dynasty,
          script: this.activeFilters.script,
          originalRegion: [],
          calligrapher: this.activeFilters.calligrapher,
          textAuthor: this.activeFilters.textAuthor
        }
      : this.activeFilters;

    if (countActiveFilterSelections(effectiveFilters) > 0) {
      if (reset) {
        if (tab === 'calligraphy') {
          this.calligraphyDiscoverSequence = undefined;
          this.calligraphyDiscoverNextAfter = 0;
        } else {
          this.inscriptionDiscoverSequence = undefined;
          this.inscriptionDiscoverNextAfter = 0;
        }
      }
      const seq = tab === 'calligraphy' ? this.calligraphyDiscoverSequence : this.inscriptionDiscoverSequence;
      const after = tab === 'calligraphy' ? this.calligraphyDiscoverNextAfter : this.inscriptionDiscoverNextAfter;
      const scoped = await this.api.discoverContent({
        kind: tab,
        pageSize: 24,
        sequence: reset ? undefined : seq,
        after: reset ? 0 : after,
        filters: effectiveFilters
      });
      if (gen !== this.currentLoadGen(tab)) {
        return;
      }
      if (tab === 'calligraphy') {
        this.calligraphyLoading = false;
        this.calligraphyLoadingMore = false;
        this.calligraphyInflightSignature = '';
      } else {
        this.inscriptionLoading = false;
        this.inscriptionLoadingMore = false;
        this.inscriptionInflightSignature = '';
      }
      if (this.buildLoadSignature(tab) !== sig) {
        this.syncActiveTabMirrors();
        return;
      }
      if (!scoped.ok || scoped.data === undefined) {
        const msg = scoped.errorMessage ?? '碑帖目录暂时无法载入，请重试。';
        if (tab === 'calligraphy') {
          this.calligraphyError = msg;
        } else {
          this.inscriptionError = msg;
        }
        this.syncActiveTabMirrors();
        return;
      }
      const mapped: CatalogSummaryItem[] = [];
      for (let i = 0; i < scoped.data.items.length; i++) {
        const it = scoped.data.items[i];
        if (it.target.type === 'catalog') {
          mapped.push({
            id: it.target.id,
            kind: it.kind ?? tab,
            title: it.title,
            aliases: it.aliases,
            contributors: it.contributors,
            periodLabel: it.periodLabel,
            province: it.province,
            scriptStyle: it.scriptStyle,
            summary: it.excerpt,
            excerpt: it.excerpt,
            excerptSource: it.excerptSource,
            representativeMedia: it.media
          });
        }
      }
      if (tab === 'calligraphy') {
        this.calligraphyDiscoverSequence = scoped.data.sequence.length > 0 ? scoped.data.sequence : this.calligraphyDiscoverSequence;
        this.calligraphyDiscoverNextAfter = scoped.data.nextAfter;
        this.calligraphyItems = reset ? mapped : this.mergeUniqueCatalogItems(this.calligraphyItems, mapped);
        this.calligraphyHasMore = scoped.data.hasMore;
        this.calligraphyLoadedSignature = sig;
      } else {
        this.inscriptionDiscoverSequence = scoped.data.sequence.length > 0 ? scoped.data.sequence : this.inscriptionDiscoverSequence;
        this.inscriptionDiscoverNextAfter = scoped.data.nextAfter;
        this.inscriptionItems = reset ? mapped : this.mergeUniqueCatalogItems(this.inscriptionItems, mapped);
        this.inscriptionHasMore = scoped.data.hasMore;
        this.inscriptionLoadedSignature = sig;
      }
      this.syncActiveTabMirrors();
      return;
    }

    const currentPage = tab === 'calligraphy' ? this.calligraphyPage : this.inscriptionPage;
    const res = await this.api.listCatalog(tab as CatalogKind, currentPage, 24);
    if (gen !== this.currentLoadGen(tab)) {
      return;
    }
    if (tab === 'calligraphy') {
      this.calligraphyLoading = false;
      this.calligraphyLoadingMore = false;
      this.calligraphyInflightSignature = '';
    } else {
      this.inscriptionLoading = false;
      this.inscriptionLoadingMore = false;
      this.inscriptionInflightSignature = '';
    }
    if (this.buildLoadSignature(tab) !== sig) {
      this.syncActiveTabMirrors();
      return;
    }
    if (!res.ok || res.data === undefined) {
      const msg = res.errorMessage ?? '碑帖目录暂时无法载入，请重试。';
      if (tab === 'calligraphy') {
        this.calligraphyError = msg;
      } else {
        this.inscriptionError = msg;
      }
      this.syncActiveTabMirrors();
      return;
    }
    if (tab === 'calligraphy') {
      this.calligraphyItems = reset ? res.data.items.slice() : this.mergeUniqueCatalogItems(this.calligraphyItems, res.data.items);
      this.calligraphyHasMore = res.data.page < res.data.totalPages;
      this.calligraphyPage = res.data.page + 1;
      this.calligraphyLoadedSignature = sig;
    } else {
      this.inscriptionItems = reset ? res.data.items.slice() : this.mergeUniqueCatalogItems(this.inscriptionItems, res.data.items);
      this.inscriptionHasMore = res.data.page < res.data.totalPages;
      this.inscriptionPage = res.data.page + 1;
      this.inscriptionLoadedSignature = sig;
    }
    this.syncActiveTabMirrors();
  }

  private applyQaCatalogForTab(tab: CatalogTabMode, sig: string): void {
    let nextItems: CatalogSummaryItem[] = [];
    let nextError: string = '';

    if (this.qaScenario === 'unavailable') {
      nextError = '网络连接不可用，请检查网络后重试。';
    } else if (this.qaScenario === 'unexpected_error') {
      nextError = '目录服务异常，请稍后重试。';
    } else if (
      (this.qaScenario === 'calligraphy_ink_empty' || this.qaScenario === 'calligraphy_rubbing_empty') &&
      tab === 'calligraphy'
    ) {
      nextItems = [];
    } else {
      const effectiveFilters: CatalogActiveFilters | undefined = this.activeFilterCount() > 0
        ? (tab === 'calligraphy'
          ? {
              dynasty: this.activeFilters.dynasty,
              script: this.activeFilters.script,
              originalRegion: [],
              calligrapher: this.activeFilters.calligrapher,
              textAuthor: this.activeFilters.textAuthor
            }
          : this.activeFilters)
        : undefined;
      nextItems = buildQaCatalogItems(this.qaScenario, tab as CatalogKind, undefined, effectiveFilters);
    }

    if (tab === 'calligraphy') {
      this.calligraphyLoading = false;
      this.calligraphyLoadingMore = false;
      this.calligraphyHasMore = false;
      this.calligraphyItems = nextItems;
      this.calligraphyError = nextError;
      this.calligraphyLoadedSignature = sig;
    } else {
      this.inscriptionLoading = false;
      this.inscriptionLoadingMore = false;
      this.inscriptionHasMore = false;
      this.inscriptionItems = nextItems;
      this.inscriptionError = nextError;
      this.inscriptionLoadedSignature = sig;
    }
    this.syncActiveTabMirrors();
  }
}
