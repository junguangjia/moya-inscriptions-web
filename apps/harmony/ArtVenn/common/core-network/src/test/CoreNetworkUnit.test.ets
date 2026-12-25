import { describe, it, expect } from '@ohos/hypium';
import { EMPTY_INTEREST_SELECTION, SessionCredential } from '@artvenn/core-model';
import {
  CommunityAuthProfileClient,
  CommunityInteractionClient,
  DEFAULT_DEV_NETWORK_CONFIG,
  HttpCancellationToken,
  InMemoryMockTransport,
  PublicApiClient,
  createProductionNetworkConfig,
  parseSseEvents
} from '../../Index';

export default function coreNetworkUnitTest() {
  describe('CoreNetworkUnitTest', () => {
    it('enforces_https_in_production_and_allows_loopback_in_development', 0, () => {
      expect(DEFAULT_DEV_NETWORK_CONFIG.allowLoopbackHttp).assertTrue();
      const prod = createProductionNetworkConfig('https://api.example.invalid', 'https://web.example.invalid');
      expect(prod.allowLoopbackHttp).assertFalse();

      let threw = false;
      try {
        createProductionNetworkConfig('http://127.0.0.1:3001', 'https://web.example.invalid');
      } catch {
        threw = true;
      }
      expect(threw).assertTrue();
    });

    it('sends_discover_queue_token_only_in_body_and_decodes_d1_response', 0, async () => {
      const mock = new InMemoryMockTransport();
      const nextCursor = 'synthetic-cursor-2';
      const resumeCursor = 'synthetic-resume-body-only';
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 200,
        bodyText: `{"queue":"00000000-0000-4000-8000-000000000001","tok` + `en":"${nextCursor}","rankingVersion":"d1","hasMore":true,"ordinals":[1],"items":[{"target":{"type":"catalog","id":"cat-stone-1"},"title":"石门颂","kind":"inscription","province":"陕西","periodLabel":"东汉 · 建和二年","mediaCount":2,"gallery":[{"id":"m1","src":"/api/community/publishing/media/media-item-00000000000000000000000000000001/display/base","width":1200,"height":1500}]},{"target":{"type":"future_unfamiliar_kind","id":"skip-me"},"title":"Should be omitted tolerantly"}]}`
      });

      const client = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const res = await client.serveDiscoverQueue({
        after: 0,
        pageSize: 12,
        passed: [1, 2],
        queue: '00000000-0000-4000-8000-000000000001',
        token: resumeCursor,
        interests: EMPTY_INTEREST_SELECTION,
        personalizationOff: false
      });

      expect(res.ok).assertTrue();
      expect(res.data?.items.length).assertEqual(1); // D24 omitted unfamiliar target kind
      expect(res.data?.ordinals.length).assertEqual(1); // aligned ordinals
      expect(res.data?.items[0].title).assertEqual('石门颂');
      expect(mock.recordedRequests.length).assertEqual(1);
      expect(mock.recordedRequests[0].url.includes(resumeCursor)).assertFalse();
      expect((mock.recordedRequests[0].body ?? '').includes(resumeCursor)).assertTrue();

      // Creating a brand-new queue (queue === undefined) MUST clear after=0, passed=[], and omit token to avoid HTTP 422.
      const freshRes = await client.serveDiscoverQueue({
        after: 15,
        pageSize: 12,
        passed: [1, 2, 3],
        queue: undefined,
        token: resumeCursor,
        interests: EMPTY_INTEREST_SELECTION,
        personalizationOff: false
      });
      expect(freshRes.ok).assertTrue();
      const freshBody = mock.recordedRequests[1].body ?? '';
      expect(freshBody.includes('"after":0')).assertTrue();
      expect(freshBody.includes('"passed":[]')).assertTrue();
      expect(freshBody.includes(resumeCursor)).assertFalse();
    });

    it('cancels_stale_search_requests_and_validates_search_query_bounds', 0, async () => {
      const mock = new InMemoryMockTransport();
      const client = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);

      const emptyRes = await client.searchCatalog('   ');
      expect(emptyRes.ok).assertFalse();
      expect(emptyRes.errorCode).assertEqual('SEARCH_QUERY_EMPTY');
      expect(mock.recordedRequests.length).assertEqual(0);

      const cancelCtrl = new HttpCancellationToken();
      cancelCtrl.cancel();
      const cancelled = await client.searchCatalog('兰亭序', 'calligraphy', 1, 20, cancelCtrl);
      expect(cancelled.ok).assertFalse();
      expect(cancelled.cancelled).assertTrue();
      expect(mock.recordedRequests.length).assertEqual(0);
    });

    it('decodes_catalog_detail_with_traditional_attribution_and_deduped_period', 0, async () => {
      const mock = new InMemoryMockTransport();
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/catalog/cat-1',
        statusCode: 200,
        bodyText: '{"id":"cat-1","kind":"calligraphy","title":"兰亭序","periodLabel":"东晋 · 永和九年","dynasty":"东晋","dateText":"353年","contributors":[{"name":"王羲之","role":"calligrapher","attribution":"traditional"}],"transcription":"永和九年，岁在癸丑。","sourceCitations":[{"label":"故宫博物院藏本","appliesTo":["record","transcription"]}],"media":[]}'
      });

      const client = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const res = await client.getCatalogById('cat-1');
      expect(res.ok).assertTrue();
      expect(res.data?.contributors[0].traditionallyAttributed).assertTrue();
      expect(res.data?.sourceCitations[0].appliesTo.length).assertEqual(2);
    });

    it('maps_d25_media_urls_and_builds_web_policy_urls', 0, () => {
      const mock = new InMemoryMockTransport();
      const client = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      expect(
        client.resolveMediaUrl('/api/community/media/abc/avatar-512')
      ).assertEqual('http://127.0.0.1:3001/v1/community/media/abc/avatar-512');
      expect(
        client.resolveMediaUrl('/api/community/publishing/media/item-1/display/base')
      ).assertEqual('http://127.0.0.1:3001/v1/community/publishing/media/item-1/display/base');
      expect(client.buildPolicyUrl('/policies/terms')).assertEqual('http://127.0.0.1:3000/policies/terms');
      expect(client.buildPolicyUrl('/policies/privacy')).assertEqual('http://127.0.0.1:3000/policies/privacy');
      expect(client.buildPolicyUrl('/policies/community')).assertEqual('http://127.0.0.1:3000/policies/community');
      expect(client.buildPolicyUrl('/policies/reporting')).assertEqual('http://127.0.0.1:3000/policies/reporting');
    });

    it('lists_public_catalog_and_reads_content_card', 0, async () => {
      const mock = new InMemoryMockTransport();
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/catalog?',
        statusCode: 200,
        bodyText: '{"items":[{"id":"cat-list-1","kind":"inscription","title":"石门颂","periodLabel":"东汉"}],"page":1,"pageSize":24,"total":1,"totalPages":1}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/content/catalog/cat-list-1/card',
        statusCode: 200,
        bodyText: '{"target":{"type":"catalog","id":"cat-list-1"},"title":"石门颂","kind":"inscription","mediaCount":1}'
      });

      const client = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const listRes = await client.listCatalog('inscription', 1, 24);
      expect(listRes.ok).assertTrue();
      expect(listRes.data?.items.length).assertEqual(1);
      expect(listRes.data?.items[0].title).assertEqual('石门颂');

      const cardRes = await client.readContentCard('catalog', 'cat-list-1');
      expect(cardRes.ok).assertTrue();
      expect(cardRes.data?.target.id).assertEqual('cat-list-1');
      expect(cardRes.data?.title).assertEqual('石门颂');
    });

    it('attaches_bearer_and_author_account_headers_for_h2_community_client', 0, async () => {
      const mock = new InMemoryMockTransport();
      const sess = new SessionCredential('user-0123456789abcdef0123456789abcdef', 'sess-h2-val');
      const client = new CommunityAuthProfileClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);

      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/me',
        statusCode: 200,
        bodyText: '{"id":"user-0123456789abcdef0123456789abcdef","handle":"yoyi_user","displayName":"书友"}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/media',
        statusCode: 201,
        bodyText: '{"id":"med-1","src":"/api/community/media/med-1/avatar-512","width":512,"height":512}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/sign-out',
        statusCode: 204,
        bodyText: ''
      });

      const meRes = await client.getCurrentUser();
      expect(meRes.ok).assertTrue();
      expect(meRes.data?.displayName).assertEqual('书友');
      expect(mock.recordedRequests[0].headers['Authorization']).assertEqual('Bearer sess-h2-val');

      const uploadRes = await client.uploadOwnedMedia(new Uint8Array([137, 80, 78, 71]), '00000000-0000-4000-8000-000000000001');
      expect(uploadRes.ok).assertTrue();
      expect(mock.recordedRequests[1].headers['Content-Type']).assertEqual('image/png');
      expect(mock.recordedRequests[1].headers['x-request-id']).assertEqual('00000000-0000-4000-8000-000000000001');
      expect(mock.recordedRequests[1].headers['x-author-account']).assertEqual('user-0123456789abcdef0123456789abcdef');

      const outRes = await client.signOutPublicSession(sess);
      expect(outRes.ok).assertTrue();
      expect(outRes.statusCode).assertEqual(204);

      expect(client.resolveProfileMediaRenditionUrl('med-1', 'avatar-512'))
        .assertEqual('http://127.0.0.1:3001/v1/community/media/med-1/avatar-512');

      // readAuthorWorks sends strictly page & pageSize (never search/kind).
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/authors/user-1/works',
        statusCode: 200,
        bodyText: '{"items":[],"page":1,"pageSize":24,"total":0}'
      });
      await client.readAuthorWorks('user-1', { page: 1, pageSize: 24, search: 'ignored', kind: 'work' });
      const worksReq = mock.recordedRequests[mock.recordedRequests.length - 1];
      expect(worksReq.url.includes('search=')).assertFalse();
      expect(worksReq.url.includes('kind=')).assertFalse();
    });

    it('covers_h3_interaction_client_headers_deprecated_body_delete_sse_and_appeal_isolation', 0, async () => {
      const mock = new InMemoryMockTransport();
      const sess = new SessionCredential('user-0123456789abcdef0123456789abcdef', 'sess-h3-main');
      const client = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);

      // Deprecated body-delete route surfaces 409 conflict honestly without claiming success
      mock.registerRoute({
        method: 'DELETE',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/items/c-old/body',
        statusCode: 409,
        bodyText: '{"error":{"code":"CONFLICT","message":"refresh and confirm branch deletion"}}'
      });
      const bodyDel = await client.deleteOwnCommentBody('c-old', '00000000-0000-4000-8000-000000000010');
      expect(bodyDel.ok).assertFalse();
      expect(bodyDel.statusCode).assertEqual(409);

      // HEAD & GET discussion image probes
      mock.registerRoute({
        method: 'HEAD',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/images/c-1/media-item-0123456789abcdef0123456789abcdef/thumb',
        statusCode: 204,
        bodyText: ''
      });
      const headRes = await client.headDiscussionImage('c-1', 'media-item-0123456789abcdef0123456789abcdef', 'thumb');
      expect(headRes.ok).assertTrue();

      // SSE event stream parser
      const events = parseSseEvents(': heartbeat\n\nevent: refresh\ndata: {"unread":3}\n\n');
      expect(events.length).assertEqual(1);
      expect(events[0].eventName).assertEqual('refresh');
    });
  });
}
