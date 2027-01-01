import { describe, it, expect } from '@ohos/hypium';
import { CatalogSummaryItem } from '@artvenn/core-model';
import {
  DEFAULT_DEV_NETWORK_CONFIG,
  HttpCancellationToken,
  HttpRequestSpec,
  HttpResponseData,
  HttpTransport,
  InMemoryMockTransport,
  PublicApiClient
} from '@artvenn/core-network';
import { CatalogBrowseStore } from '../main/ets/state/CatalogBrowseStore';
import { computeSteleWallRows } from '../main/ets/layout/SteleWallLayout';

class DeferredCalligraphyTransport implements HttpTransport {
  private readonly pendingCalligraphyResolvers: Array<(resp: HttpResponseData) => void> = [];
  calligraphyRequestCount: number = 0;

  async send(request: HttpRequestSpec, _cancelToken?: HttpCancellationToken): Promise<HttpResponseData> {
    if (request.url.includes('kind=calligraphy')) {
      this.calligraphyRequestCount += 1;
      return new Promise<HttpResponseData>((resolve: (resp: HttpResponseData) => void) => {
        this.pendingCalligraphyResolvers.push(resolve);
      });
    }
    return {
      statusCode: 200,
      bodyText: '{"items":[{"id":"cat-ins-1","kind":"inscription","title":"石门颂"}],"page":1,"pageSize":24,"total":1,"totalPages":1}',
      isNetworkError: false,
      cancelled: false,
      errorCategory: undefined
    };
  }

  resolveAllStaleCalligraphy(): number {
    const queue = this.pendingCalligraphyResolvers.splice(0, this.pendingCalligraphyResolvers.length);
    for (let i = 0; i < queue.length; i++) {
      queue[i]({
        statusCode: 200,
        bodyText: '{"items":[{"id":"cat-cal-stale","kind":"calligraphy","title":"兰亭序"}],"page":1,"pageSize":24,"total":1,"totalPages":1}',
        isNetworkError: false,
        cancelled: false,
        errorCategory: undefined
      });
    }
    return queue.length;
  }

  close(): void {}
}

function makeSummary(id: string, w: number, h: number): CatalogSummaryItem {
  return {
    id,
    kind: 'inscription',
    title: `碑 ${id}`,
    aliases: [],
    contributors: [],
    periodLabel: '汉',
    province: '陕西',
    scriptStyle: '隶书',
    summary: undefined,
    excerpt: undefined,
    excerptSource: undefined,
    representativeMedia: {
      id: `m-${id}`,
      src: '',
      alt: id,
      width: w,
      height: h,
      placeholderColor: '#EFEADF',
      renditions: [],
      zoom: undefined,
      feed: undefined,
      live: false
    }
  };
}

export default function catalogUnitTest() {
  describe('CatalogBrowseAndSteleWallTest', () => {
    it('lays_out_uncropped_stele_wall_rows_preserving_natural_aspect_ratios', 0, () => {
      const items = [
        makeSummary('1', 800, 1200),
        makeSummary('2', 1400, 900),
        makeSummary('3', 1000, 1000)
      ];
      const phoneRows = computeSteleWallRows(items, 358);
      expect(phoneRows.length >= 1).assertTrue();
      for (let r = 0; r < phoneRows.length; r++) {
        for (let c = 0; c < phoneRows[r].cells.length; c++) {
          const cell = phoneRows[r].cells[c];
          const renderedRatio = cell.widthVp / cell.heightVp;
          expect(Math.abs(renderedRatio - cell.naturalAspectRatio) < 0.08).assertTrue();
        }
      }

      // Narrow 345.6vp high-DPI phone container (`345.6 - 32 = 313vp` content width) must never overflow row width.
      const narrowRows = computeSteleWallRows(items, 313, 12);
      for (let r = 0; r < narrowRows.length; r++) {
        let rowTotalW = 12 * Math.max(0, narrowRows[r].cells.length - 1);
        for (let c = 0; c < narrowRows[r].cells.length; c++) {
          const cell = narrowRows[r].cells[c];
          rowTotalW += cell.widthVp;
          const renderedRatio = cell.widthVp / cell.heightVp;
          expect(Math.abs(renderedRatio - cell.naturalAspectRatio) < 0.08).assertTrue();
        }
        expect(rowTotalW <= 313).assertTrue();
      }
    });

    it('caps_word_cell_filters_at_25_and_keeps_honest_calligraphy_sub_categories', 0, async () => {
      const mock = new InMemoryMockTransport();
      const api = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const store = new CatalogBrowseStore(api);

      expect(store.activeTab).assertEqual('inscription');

      for (let i = 1; i <= 30; i++) {
        store.toggleFilterValue('dynasty', `朝代_${i}`);
      }
      expect(store.activeFilterCount()).assertEqual(25);
      store.clearFilters();
      expect(store.activeFilterCount()).assertEqual(0);

      // Honest empty state for ink/rubbing without guessing from titles.
      store.selectTab('calligraphy');
      store.selectCalligraphySub('ink');
      expect(store.itemsForTab('calligraphy').length).assertEqual(0);
      expect(store.items.length).assertEqual(0);
    });

    it('cancels_inflight_search_on_input_change_and_loads_filter_options_and_scoped_discover', 0, async () => {
      const mock = new InMemoryMockTransport();
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/catalog-search',
        statusCode: 200,
        bodyText: '{"query":"石门","total":1,"page":1,"pageSize":24,"totalPages":1,"items":[{"id":"cat-shimen","kind":"inscription","title":"石门颂","matchKind":"title-exact"}]}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/filter-options',
        statusCode: 200,
        bodyText: '{"dynasty":{"values":["汉","唐"],"unknown":2,"unsupplied":1},"script":{"values":["隶书"],"unknown":0,"unsupplied":0},"originalRegion":{"values":["陕西"],"unknown":0,"unsupplied":0},"calligrapher":{"values":[],"unknown":1,"unsupplied":0},"textAuthor":{"values":[],"unknown":0,"unsupplied":0}}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover',
        statusCode: 200,
        bodyText: '{"items":[{"target":{"type":"catalog","id":"cat-filtered-1"},"title":"曹全碑","kind":"inscription","periodLabel":"东汉","mediaCount":0}],"hasMore":false}'
      });

      const api = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const store = new CatalogBrowseStore(api);

      store.searchOpen = true;
      store.searchInput = '石门';
      await store.submitSearch();
      expect(store.searchResults.length).assertEqual(1);
      expect(store.searchResults[0].matchKind).assertEqual('title-exact');

      // Mutating input immediately cancels an in-flight search token.
      store.searchInput = '兰亭';
      const pendingSearch = store.submitSearch();
      store.updateSearchInput('兰亭序');
      await pendingSearch;
      expect(mock.recordedCancelTokens.length >= 2).assertTrue();
      expect(mock.recordedCancelTokens[1]?.isCancelled()).assertTrue();

      await store.loadFilterOptions();
      expect(store.filterOptions !== undefined).assertTrue();
      expect(store.filterOptions!.dynasty.unknownCount).assertEqual(2);
      expect(store.filterOptions!.dynasty.unsuppliedCount).assertEqual(1);

      store.toggleFilterValue('dynasty', '汉');
      await store.loadCatalog(true);
      expect(store.activeTab).assertEqual('inscription');
      expect(store.items.length).assertEqual(1);
      expect(store.items[0].id).assertEqual('cat-filtered-1');
    });

    it('drops_stale_inflight_calligraphy_warmload_after_switching_to_honest_empty_ink_subcategory', 0, async () => {
      const deferred = new DeferredCalligraphyTransport();
      const api = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, deferred);
      const store = new CatalogBrowseStore(api);

      // Loads inscription and fires concurrent calligraphy sibling warm-load.
      await store.loadCatalog(true);
      expect(store.itemsForTab('inscription').length).assertEqual(1);
      expect(deferred.calligraphyRequestCount).assertEqual(1);

      // User swipes to calligraphy while warm-load is already in-flight (must not duplicate request)
      // and selects `墨迹` before the warm-load resolves.
      store.selectTab('calligraphy');
      expect(deferred.calligraphyRequestCount).assertEqual(1);
      store.selectCalligraphySub('ink');
      expect(store.itemsForTab('calligraphy').length).assertEqual(0);

      // Late warm-load resolves after `墨迹` selection -> drain full async chain & verify it was dropped (HM05).
      const resolvedCount = deferred.resolveAllStaleCalligraphy();
      expect(resolvedCount).assertEqual(1);
      await new Promise<void>((resolve: () => void) => {
        setTimeout(() => {
          resolve();
        }, 25);
      });
      expect(store.calligraphySub).assertEqual('ink');
      expect(store.itemsForTab('calligraphy').length).assertEqual(0);
      expect(store.items.length).assertEqual(0);
      expect(store.isLoadingTab('calligraphy')).assertFalse();
    });
  });
}
