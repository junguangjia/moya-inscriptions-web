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

export type CatalogTabMode = 'all' | 'inscription' | 'calligraphy';
export type CatalogDisplayMode = 'stele_wall' | 'two_column';
export type CatalogFilterDimension =
  | 'dynasty'
  | 'script'
  | 'originalRegion'
  | 'calligrapher'
  | 'textAuthor';

@ObservedV2
export class CatalogBrowseStore {
  @Trace activeTab: CatalogTabMode = 'all';
  @Trace calligraphySub: CalligraphySubCategory = 'all';
  @Trace displayMode: CatalogDisplayMode = 'stele_wall';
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
  @Trace activeFilters: CatalogActiveFilters = EMPTY_ACTIVE_FILTERS;
  @Trace qaScenario: QaScenarioId = 'live_backend';

  private page: number = 1;
  private discoverSequence: string | undefined = undefined;
  private discoverNextAfter: number = 0;
  private activeSearchToken: HttpCancellationToken | undefined = undefined;
  private readonly api: PublicApiClient;

  constructor(api: PublicApiClient) {
    this.api = api;
  }

  setQaScenario(scenario: QaScenarioId): void {
    if (!isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      this.qaScenario = 'live_backend';
      return;
    }
    this.qaScenario = scenario;
  }

  activeFilterCount(): number {
    return countActiveFilterSelections(this.activeFilters);
  }

  selectTab(tab: CatalogTabMode): void {
    if (this.activeTab === tab) {
      return;
    }
    this.activeTab = tab;
    if (tab !== 'calligraphy') {
      this.calligraphySub = 'all';
    }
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
    this.loadCatalog(true);
  }

  selectCalligraphySub(sub: CalligraphySubCategory): void {
    this.calligraphySub = sub;
    // Honest ink/rubbing sub-category state: never infer from title or image (HM05).
    this.loadCatalog(true);
  }

  toggleDisplayMode(): void {
    this.displayMode = this.displayMode === 'stele_wall' ? 'two_column' : 'stele_wall';
  }

  updateSearchInput(nextText: string): void {
    this.searchInput = nextText;
    // Immediately cancel in-flight search on any input change (HM05).
    if (this.activeSearchToken !== undefined) {
      this.activeSearchToken.cancel();
      this.activeSearchToken = undefined;
    }
    if (nextText.trim().length === 0) {
      this.submittedQuery = '';
      this.searchResults = [];
      this.searchError = '';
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

    const kindFilter: CatalogKind | undefined = this.activeTab === 'all' ? undefined : this.activeTab;
    const res = await this.api.searchCatalog(check.normalized, kindFilter, 1, 24, cancelCtrl);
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
    if (this.qaScenario !== 'live_backend' && isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      this.filterOptions = buildQaFilterOptions();
      return;
    }
    const kind: 'inscription' | 'calligraphy' = this.activeTab === 'calligraphy' ? 'calligraphy' : 'inscription';
    const res = await this.api.readFilterOptions(kind);
    if (res.ok && res.data !== undefined) {
      this.filterOptions = res.data;
    }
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
    // Honest Calligraphy 墨迹/拓本 empty state: no backend category taxonomy yet -> never infer!
    if (this.activeTab === 'calligraphy' && this.calligraphySub !== 'all') {
      this.items = [];
      this.hasMore = false;
      this.loading = false;
      this.errorMessage = '';
      return;
    }

    if (this.qaScenario !== 'live_backend' && isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      this.applyQaCatalog();
      return;
    }

    if (reset) {
      this.page = 1;
      this.loading = true;
      this.errorMessage = '';
    } else {
      if (this.loadingMore || !this.hasMore) {
        return;
      }
      this.loadingMore = true;
    }

    // If word-cell filters are active, query scoped `/v1/community/discover` with filters.
    // OpenAPI only accepts non-empty `filters` on `inscription` or `calligraphy`.
    if (this.activeFilterCount() > 0) {
      if (this.activeTab === 'all') {
        // Keep the visible tab aligned with the inscription-scoped filter query.
        this.activeTab = 'inscription';
      }
      const scopedKind: 'inscription' | 'calligraphy' =
        this.activeTab === 'calligraphy' ? 'calligraphy' : 'inscription';
      if (reset) {
        this.discoverSequence = undefined;
        this.discoverNextAfter = 0;
      }
      const scoped = await this.api.discoverContent({
        kind: scopedKind,
        pageSize: 24,
        sequence: reset ? undefined : this.discoverSequence,
        after: reset ? 0 : this.discoverNextAfter,
        filters: this.activeFilters
      });
      this.loading = false;
      this.loadingMore = false;
      if (!scoped.ok || scoped.data === undefined) {
        this.errorMessage = scoped.errorMessage ?? '碑帖目录暂时无法载入，请重试。';
        return;
      }
      this.discoverSequence = scoped.data.sequence.length > 0 ? scoped.data.sequence : this.discoverSequence;
      this.discoverNextAfter = scoped.data.nextAfter;
      const mapped: CatalogSummaryItem[] = [];
      for (let i = 0; i < scoped.data.items.length; i++) {
        const it = scoped.data.items[i];
        if (it.target.type === 'catalog') {
          mapped.push({
            id: it.target.id,
            kind: it.kind ?? 'unknown',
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
      this.items = reset ? mapped : this.items.concat(mapped);
      this.hasMore = scoped.data.hasMore;
      return;
    }

    const kindParam: CatalogKind | undefined = this.activeTab === 'all' ? undefined : this.activeTab;
    const res = await this.api.listCatalog(kindParam, this.page, 24);
    this.loading = false;
    this.loadingMore = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '碑帖目录暂时无法载入，请重试。';
      return;
    }
    this.items = reset ? res.data.items.slice() : this.items.concat(res.data.items);
    this.hasMore = res.data.page < res.data.totalPages;
    this.page = res.data.page + 1;
  }

  private applyQaCatalog(): void {
    this.loading = false;
    this.loadingMore = false;
    this.hasMore = false;
    if (this.qaScenario === 'unavailable') {
      this.items = [];
      this.errorMessage = '网络连接不可用，请检查网络后重试。';
      return;
    }
    if (this.qaScenario === 'unexpected_error') {
      this.items = [];
      this.errorMessage = '目录服务异常，请稍后重试。';
      return;
    }
    if (
      (this.qaScenario === 'calligraphy_ink_empty' || this.qaScenario === 'calligraphy_rubbing_empty') &&
      this.activeTab === 'calligraphy'
    ) {
      this.items = [];
      this.errorMessage = '';
      return;
    }
    const kind: CatalogKind | undefined = this.activeTab === 'all' ? undefined : this.activeTab;
    const filters = this.activeFilterCount() > 0 ? this.activeFilters : undefined;
    this.items = buildQaCatalogItems(this.qaScenario, kind, undefined, filters);
    this.errorMessage = '';
  }
}
