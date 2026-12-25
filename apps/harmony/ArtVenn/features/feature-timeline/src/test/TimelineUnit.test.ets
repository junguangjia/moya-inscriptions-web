import { describe, expect, it } from '@ohos/hypium';
import {
  SessionCredential,
  TimelineChapter,
  TimelineEntry,
  TimelineManifest,
  TimelinePartPayload,
  TimelinePayload
} from '@artvenn/core-model';
import {
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport,
  TimelineEditorialClient
} from '@artvenn/core-network';
import {
  MemoryKeyValueDriver,
  TIMELINE_PART_CACHE_TTL_MS,
  TimelinePartCacheStore
} from '@artvenn/core-storage';
import {
  TIMELINE_RAIL,
  buildTimelineIndex,
  buildTimelineRows,
  closedTimelineEras,
  elapsedTimelineYears,
  formatTimelineGap,
  formatTimelineYear,
  formatTimelineYearRange,
  parseTimelineYearInput,
  timelineEraOf
} from '../main/ets/model/TimelineDynastyModel';
import { BAR_YEAR_THROTTLE_MS, TimelineStore } from '../main/ets/state/TimelineStore';

function makeEntry(
  id: string,
  title: string,
  startYear: number,
  chapter: TimelineChapter,
  polity: string | null,
  onAxis: boolean = true,
  groupId: string | null = null,
  groupTitle: string | null = null
): TimelineEntry {
  return {
    id,
    title,
    fullTitle: `${title}全称`,
    startYear,
    endYear: startYear,
    precision: 'year',
    dateLabel: `${startYear}年`,
    onAxis,
    chapter,
    polity,
    disputed: false,
    groupId,
    groupTitle,
    province: '陕西',
    holder: '西安碑林博物馆',
    catalogId: `cat-${id}`,
    media: null
  };
}

export default function timelineUnitTest(): void {
  describe('FeatureTimelineH5Suite', () => {
    it('splits Song-Liao-Jin-Xia into independent dynasties (#526) and keeps 22-glyph rail', 0, () => {
      expect(timelineEraOf('宋辽金夏', '辽')).assertEqual('辽');
      expect(timelineEraOf('宋辽金夏', '北宋')).assertEqual('宋');
      expect(timelineEraOf('宋辽金夏', '南宋')).assertEqual('宋');
      expect(timelineEraOf('宋辽金夏', '大理国')).assertEqual('宋');
      expect(timelineEraOf('宋辽金夏', '高丽')).assertEqual('高丽');
      expect(timelineEraOf('宋辽金夏', '西夏')).assertEqual('西夏');
      expect(timelineEraOf('宋辽金夏', '金')).assertEqual('金');
      expect(timelineEraOf('西汉', '新')).assertEqual('新莽');
      expect(TIMELINE_RAIL.length).assertEqual(22);
    });

    it('computes signed years without year 0, gaps >= 20 years, group folding >= 3, and undated sections', 0, () => {
      expect(formatTimelineYear(-1200)).assertEqual('约前1200');
      expect(formatTimelineYear(-219)).assertEqual('前219');
      expect(formatTimelineYearRange(-206, 8)).assertEqual('前206–公元8');
      expect(elapsedTimelineYears(-1, 1)).assertEqual(1);
      expect(formatTimelineGap(45)).assertEqual('隔 45 年');
      expect(parseTimelineYearInput('353', false)).assertEqual(353);
      expect(parseTimelineYearInput('前219', false)).assertEqual(-219);
      expect(parseTimelineYearInput('219', true)).assertEqual(-219);
      expect(parseTimelineYearInput('0', false)).assertEqual(null);

      const entries: TimelineEntry[] = [
        makeEntry('e1', '甲骨一片', -1200, '商', '商'),
        makeEntry('e2', '大盂鼎', -1000, '西周', '西周'),
        makeEntry('e3', '毛公鼎', -820, '西周', '西周'),
        makeEntry('e4', '兰亭一', 353, '两晋', '东晋', true, 'g-lanting', '兰亭诸本'),
        makeEntry('e5', '兰亭二', 353, '两晋', '东晋', true, 'g-lanting', '兰亭诸本'),
        makeEntry('e6', '兰亭三', 353, '两晋', '东晋', true, 'g-lanting', '兰亭诸本'),
        makeEntry('e7', '无纪年东晋砖', 380, '两晋', '东晋', false)
      ];
      const idx = buildTimelineIndex(entries);
      const rows = buildTimelineRows(idx);
      const hasGap = rows.some((r) => r.kind === 'gap' && r.gapYears >= 20);
      const hasGroup = rows.some((r) => r.kind === 'group' && r.groupEntries?.length === 3);
      const hasUndated = rows.some((r) => r.kind === 'undated' && r.era === '东晋');
      expect(hasGap).assertEqual(true);
      expect(hasGroup).assertEqual(true);
      expect(hasUndated).assertEqual(true);
    });

    it('loads manifest + 30-day cached parts without row ceiling and reuses unchanged parts (#537)', 0, async () => {
      const transport = new InMemoryMockTransport();
      const driver = new MemoryKeyValueDriver();
      const cache = new TimelinePartCacheStore(driver);
      const sess = new SessionCredential('u-timeline', 'sess-tl-1');
      const client = new TimelineEditorialClient(DEFAULT_DEV_NETWORK_CONFIG, transport, () => sess);
      const store = new TimelineStore(client, cache);

      const manifest: TimelineManifest = {
        version: 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
        parts: [
          { id: '11111111111111111111111111111111', fromYear: -1250 },
          { id: '22222222222222222222222222222222', fromYear: 618 }
        ]
      };
      const closed = closedTimelineEras(manifest);
      expect(closed.has('商')).assertEqual(true);
      expect(closed.has('唐')).assertEqual(false);

      const part0Payload: TimelinePartPayload = {
        entries: [makeEntry('p0-1', '泰山刻石', -219, '秦', '秦')]
      };
      const part1Payload: TimelinePartPayload = {
        entries: [
          makeEntry('p1-1', '九成宫醴泉铭', 632, '唐', '唐'),
          makeEntry('p1-2', '寒食帖', 1082, '宋辽金夏', '北宋'),
          makeEntry('p1-3', '女真进士题名碑', 1224, '宋辽金夏', '金')
        ]
      };

      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline/manifest',
        statusCode: 200,
        bodyText: JSON.stringify(manifest),
        etag: manifest.version
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline/parts/11111111111111111111111111111111',
        statusCode: 200,
        bodyText: JSON.stringify(part0Payload)
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline/parts/22222222222222222222222222222222',
        statusCode: 200,
        bodyText: JSON.stringify(part1Payload)
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline/post-counts',
        statusCode: 200,
        bodyText: '{"counts":{"p1-2":5}}'
      });

      const t0 = 1_700_000_000_000;
      await store.loadTimeline(false, t0);
      expect(store.entries.length).assertEqual(4);
      expect(store.postCountFor('p1-2')).assertEqual(5);
      // Verify Authorization: Bearer attached on closed_beta timeline manifest/parts!
      const manifestReq = transport.recordedRequests.find((r) => r.url.indexOf('/timeline/manifest') >= 0);
      expect(manifestReq !== undefined && manifestReq.headers['Authorization'] === sess.authorizationHeaderValue()).assertEqual(true);

      // Re-open 10 days later with 304 manifest: quoted If-None-Match sent & zero part refetches!
      transport.clearRoutes();
      transport.recordedRequests.length = 0;
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline/manifest',
        statusCode: 304,
        bodyText: '',
        etag: `"${manifest.version}"`
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline/post-counts',
        statusCode: 200,
        bodyText: '{"counts":{"p1-2":6}}'
      });

      const store2 = new TimelineStore(client, cache);
      expect(store2.hydrateFromCache(t0 + 10 * 24 * 3600 * 1000)).assertEqual(true);
      expect(store2.entries.length).assertEqual(4);
      await store2.loadTimeline(false, t0 + 10 * 24 * 3600 * 1000);
      expect(store2.entries.length).assertEqual(4);
      const condReq = transport.recordedRequests.find((r) => r.url.indexOf('/timeline/manifest') >= 0);
      expect(condReq?.headers['If-None-Match']).assertEqual(`"${manifest.version}"`);
      const fetchedParts = transport.recordedRequests.filter((r) => r.url.indexOf('/timeline/parts/') >= 0);
      expect(fetchedParts.length).assertEqual(0);

      // Atomic persistent cache guard: mid-fetch failure on v2 MUST preserve v1 manifest intact!
      const manifestV2: TimelineManifest = {
        version: 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',
        parts: [
          { id: '11111111111111111111111111111111', fromYear: -1250 },
          { id: '33333333333333333333333333333333', fromYear: 618 }
        ]
      };
      transport.clearRoutes();
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline/manifest',
        statusCode: 200,
        bodyText: JSON.stringify(manifestV2)
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline/parts/33333333333333333333333333333333',
        statusCode: 404,
        bodyText: '{"error":{"code":"NOT_FOUND","message":"rotated"}}'
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline',
        statusCode: 503,
        bodyText: '{"error":{"code":"UNAVAILABLE","message":"down"}}'
      });
      await store2.loadTimeline(true, t0 + 11 * 24 * 3600 * 1000);
      expect(cache.readManifest(t0 + 11 * 24 * 3600 * 1000)?.manifest.version).assertEqual(manifest.version);

      // Expired past 30 days should not return stale cache
      expect(cache.readManifest(t0 + TIMELINE_PART_CACHE_TTL_MS + 1000)).assertEqual(undefined);
    });

    it('throttles top-bar year label <= 2 Hz and loads paginated card-deck entry posts', 0, async () => {
      const transport = new InMemoryMockTransport();
      const cache = new TimelinePartCacheStore(new MemoryKeyValueDriver());
      const client = new TimelineEditorialClient(DEFAULT_DEV_NETWORK_CONFIG, transport);
      const store = new TimelineStore(client, cache);

      const fullPayload: TimelinePayload = {
        entries: [
          makeEntry('e-qin', '峄山刻石', -219, '秦', '秦'),
          makeEntry('e-tang', '九成宫醴泉铭', 632, '唐', '唐')
        ]
      };

      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline/manifest',
        statusCode: 500,
        bodyText: '{"error":{"code":"UNAVAILABLE","message":"fallback"}}'
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline/post-counts',
        statusCode: 200,
        bodyText: '{"counts":{"e-tang":2}}'
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline/e-tang/posts?page=1',
        statusCode: 200,
        bodyText: '{"items":[{"id":"w-1","authorId":"u-1","authorName":"书友甲","title":"临九成宫","text":"习作","available":true,"canEdit":false,"publiclyVisible":true,"visibility":"public","version":1,"media":[]}],"total":2,"page":1,"pageSize":20}'
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline/e-tang/posts?page=2',
        statusCode: 200,
        bodyText: '{"items":[{"id":"w-2","authorId":"u-2","authorName":"书友乙","title":"九成宫校记","text":"笔记","available":true,"canEdit":false,"publiclyVisible":true,"visibility":"public","version":1,"media":[]}],"total":2,"page":2,"pageSize":20}'
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/timeline',
        statusCode: 200,
        bodyText: JSON.stringify(fullPayload)
      });

      await store.loadTimeline();
      expect(store.entries.length).assertEqual(2);

      // Verify <= 2 Hz bar-year throttle (500 ms)
      const qinRow = store.rows.findIndex((r) => r.entry?.id === 'e-qin');
      const tangRow = store.rows.findIndex((r) => r.entry?.id === 'e-tang');
      store.updateVisibleRow(qinRow, 1000, true);
      const qinLabel = store.barYearLabel;
      store.updateVisibleRow(tangRow, 1000 + BAR_YEAR_THROTTLE_MS - 100, false);
      expect(store.barYearLabel).assertEqual(qinLabel);
      store.updateVisibleRow(tangRow, 1000 + BAR_YEAR_THROTTLE_MS + 10, false);
      expect(store.barYearLabel.indexOf('632') >= 0).assertEqual(true);

      // Open 9-degree card deck: absent entry returns false, present opens & paginates
      expect(store.openCardDeckForEntry('missing-id')).assertEqual(false);
      expect(store.openCardDeckForEntry('e-tang')).assertEqual(true);
      expect(store.deckOpen).assertEqual(true);
      await store.loadDeckEntryPosts('e-tang', true);
      expect(store.deckPosts.length).assertEqual(1);
      expect(store.hasMoreDeckPosts()).assertEqual(true);
      await store.loadDeckEntryPosts('e-tang', false);
      expect(store.deckPosts.length).assertEqual(2);
      expect(store.hasMoreDeckPosts()).assertEqual(false);
    });
  });
}
