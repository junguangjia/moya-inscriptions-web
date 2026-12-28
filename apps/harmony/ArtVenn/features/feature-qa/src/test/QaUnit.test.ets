import { describe, it, expect } from '@ohos/hypium';
import {
  decodeArticleCollectionDetail,
  decodeArticleDetail,
  decodeArticleDraftPage,
  decodeAuthorProfile,
  decodeCatalogListResponse,
  decodeCatalogSearchResponse,
  decodeContentSocialState,
  decodeCurrentUser,
  decodeDirectMessagePage,
  decodeDiscussionPage,
  decodeNotificationPage,
  decodePublishingDraftPage,
  decodeThreadListPage,
  decodeTimelineManifest,
  decodeTimelinePart,
  isQaSyntheticId
} from '@artvenn/core-model';
import {
  QA_USER_GU_ID,
  QA_USER_SHEN_ID,
  QaSimulatedBackend,
  buildQaCatalogDetail,
  buildQaCatalogItems,
  buildQaDemoAccountSessions,
  buildQaDiscoverItems,
  buildQaFilterOptions,
  buildQaInterestOptions,
  getQaScenarioOptions,
  isQaEnabledForEnvironment,
  isQaSyntheticAccountId
} from '../../Index';

export default function qaUnitTest() {
  describe('FeatureQaIsolationTest', () => {
    it('locks_qa_out_of_production_and_release_builds_and_isolates_synthetic_ids', 0, () => {
      expect(isQaEnabledForEnvironment('development', true)).assertTrue();
      expect(isQaEnabledForEnvironment('production', true)).assertFalse();
      expect(isQaEnabledForEnvironment('development', false)).assertFalse();
      expect(isQaEnabledForEnvironment('production', false)).assertFalse();

      // Release build (`isDebugBuild = false`) must expose ZERO QA options, accounts, or synthetic fixtures
      expect(getQaScenarioOptions('development', false).length).assertEqual(0);
      expect(buildQaDiscoverItems('visual', false).length).assertEqual(0);
      expect(buildQaCatalogItems('visual', undefined, false).length).assertEqual(0);
      expect(buildQaCatalogDetail('qa-synthetic-shimen', false)).assertUndefined();
      expect(buildQaInterestOptions(false).length).assertEqual(0);
      expect(buildQaFilterOptions(false).dynasty.values.length).assertEqual(0);
      expect(buildQaDemoAccountSessions(false).length).assertEqual(0);

      const backend = new QaSimulatedBackend();
      expect(
        backend.handleRequest(
          'visual',
          { method: 'GET', url: 'http://127.0.0.1:3001/v1/community/editorial/articles', headers: {}, body: undefined, bodyBytesLength: 0 },
          false
        )
      ).assertUndefined();
      expect(
        backend.handleRequest(
          'live_backend',
          { method: 'GET', url: 'http://127.0.0.1:3001/v1/community/editorial/articles', headers: {}, body: undefined, bodyBytesLength: 0 },
          true
        )
      ).assertUndefined();

      // Debug + Development preserves synthetic QA fixtures with strict qa-synthetic- ID prefix
      const items = buildQaDiscoverItems('visual', true, backend.listPublicCommunityWorks(true));
      expect(items.length >= 12).assertTrue();
      let firstCatalogId = '';
      for (let i = 0; i < items.length; i++) {
        expect(isQaSyntheticId(items[i].target.id)).assertTrue();
        if (firstCatalogId.length === 0 && items[i].target.type === 'catalog') {
          firstCatalogId = items[i].target.id;
        }
      }
      expect(firstCatalogId.length > 0).assertTrue();
      expect(buildQaCatalogDetail('real-catalog-id-1', true)).assertUndefined();
      expect(buildQaCatalogDetail(firstCatalogId, true) !== undefined).assertTrue();
    });

    it('serves_contract_valid_simulated_payloads_across_all_client_domains', 0, () => {
      const backend = new QaSimulatedBackend();
      const demoSessions = buildQaDemoAccountSessions(true);
      expect(demoSessions.length).assertEqual(2);
      expect(isQaSyntheticAccountId(demoSessions[0].profile.id)).assertTrue();
      expect(isQaSyntheticAccountId(demoSessions[1].profile.id)).assertTrue();

      const headers: Record<string, string> = { 'x-author-account': QA_USER_SHEN_ID };

      // 1. Timeline manifest & parts
      const mfRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/timeline/manifest', headers, body: undefined, bodyBytesLength: 0
      }, true);
      expect(mfRes !== undefined && decodeTimelineManifest(mfRes!.bodyText).ok).assertTrue();

      const partRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/timeline/parts/part-ancient-han-tang', headers, body: undefined, bodyBytesLength: 0
      }, true);
      const partDec = decodeTimelinePart(partRes!.bodyText);
      expect(partDec.ok && (partDec.value?.entries.length ?? 0) >= 8).assertTrue();

      // 2. Editorial BlockNote v1 Article (including wire resolvedReferences `"media"` decoding) & Collection
      const artRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/editorial/articles/qa-synthetic-art-shimen', headers, body: undefined, bodyBytesLength: 0
      }, true);
      const artDec = decodeArticleDetail(artRes!.bodyText);
      expect(artDec.ok && artDec.value?.document !== undefined).assertTrue();
      expect(artDec.value?.resolvedReferences?.['ref_shimen_1']?.catalogMedia?.id).assertEqual('qa-m-shimen-1');
      expect(artDec.value?.resolvedReferences?.['ref_shimen_2']?.catalogMedia?.id).assertEqual('qa-m-shimen-2');

      const colRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/editorial/collections/qa-synthetic-col-han', headers, body: undefined, bodyBytesLength: 0
      }, true);
      const colDec = decodeArticleCollectionDetail(colRes!.bodyText);
      expect(colDec.ok && (colDec.value?.members.length ?? 0) === 4).assertTrue();

      // 3. Threads + live propose mutation
      const createThreadRes = backend.handleRequest('visual', {
        method: 'POST',
        url: 'http://127.0.0.1:3001/v1/community/threads',
        headers,
        body: '{"title":"新发起碑帖讨论","description":"测试话题创建","requestId":"req-t1"}',
        bodyBytesLength: 0
      }, true);
      expect(createThreadRes?.statusCode).assertEqual(201);
      const thList = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/threads', headers, body: undefined, bodyBytesLength: 0
      }, true);
      expect((decodeThreadListPage(thList!.bodyText).value?.items.length ?? 0) >= 5).assertTrue();

      // 4. Colophon discussion, Profile, Notifications, Direct Messages, Composer & Article Editor Drafts
      const discRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/discussion/catalog/qa-synthetic-shimen', headers, body: undefined, bodyBytesLength: 0
      }, true);
      expect((decodeDiscussionPage(discRes!.bodyText).value?.items.length ?? 0) >= 3).assertTrue();

      const profRes = backend.handleRequest('visual', {
        method: 'GET', url: `http://127.0.0.1:3001/v1/community/authors/${QA_USER_SHEN_ID}`, headers, body: undefined, bodyBytesLength: 0
      }, true);
      expect(decodeAuthorProfile(profRes!.bodyText).value?.studioName).assertEqual('清风斋');

      const notifRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/notifications?filter=all&limit=20', headers, body: undefined, bodyBytesLength: 0
      }, true);
      expect((decodeNotificationPage(notifRes!.bodyText).value?.items.length ?? 0) >= 4).assertTrue();

      const dmRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/messages/qa-synthetic-conv-gu', headers, body: undefined, bodyBytesLength: 0
      }, true);
      expect((decodeDirectMessagePage(dmRes!.bodyText).value?.items.length ?? 0) >= 3).assertTrue();

      const pubDraftsRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/publishing/drafts?page=1&pageSize=20', headers, body: undefined, bodyBytesLength: 0
      }, true);
      expect((decodePublishingDraftPage(pubDraftsRes!.bodyText).value?.items.length ?? 0) >= 1).assertTrue();

      const artDraftsRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/article-authoring?pageSize=20', headers, body: undefined, bodyBytesLength: 0
      }, true);
      const draftItems = decodeArticleDraftPage(artDraftsRes!.bodyText).value?.items ?? [];
      expect(draftItems.length >= 1).assertTrue();

      // Publishing an article draft populates wire resolvedReferences on the newly published article
      const draftId = draftItems[0].id;
      const pubArtRes = backend.handleRequest('visual', {
        method: 'POST',
        url: `http://127.0.0.1:3001/v1/community/article-authoring/${draftId}/publish`,
        headers,
        body: '{"requestId":"req-pub-art-1"}',
        bodyBytesLength: 0
      }, true);
      expect(pubArtRes?.statusCode).assertEqual(200);
      const newArtGet = backend.handleRequest('visual', {
        method: 'GET',
        url: `http://127.0.0.1:3001/v1/community/editorial/articles/qa-synthetic-art-pub-${draftId}`,
        headers,
        body: undefined,
        bodyBytesLength: 0
      }, true);
      const newArtDec = decodeArticleDetail(newArtGet!.bodyText);
      expect(newArtDec.ok && newArtDec.value?.document !== undefined).assertTrue();
      expect(
        newArtDec.value?.resolvedReferences !== undefined &&
        Object.keys(newArtDec.value!.resolvedReferences!).length >= 1
      ).assertTrue();

      // 5. /v1/me, /v1/catalog-search, attribution: 'traditional', and per-actor social state isolation
      const meRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/me', headers, body: undefined, bodyBytesLength: 0
      }, true);
      expect(decodeCurrentUser(meRes!.bodyText).value?.id).assertEqual(QA_USER_SHEN_ID);

      const searchRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/catalog-search?q=%E5%85%B0%E4%BA%AD', headers, body: undefined, bodyBytesLength: 0
      }, true);
      const searchDec = decodeCatalogSearchResponse(searchRes!.bodyText);
      expect(searchDec.ok && (searchDec.value?.items.length ?? 0) >= 1).assertTrue();

      const catListRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/catalog?kind=calligraphy', headers, body: undefined, bodyBytesLength: 0
      }, true);
      const catListDec = decodeCatalogListResponse(catListRes!.bodyText);
      expect(catListDec.ok && (catListDec.value?.items.length ?? 0) >= 1).assertTrue();
      expect(catListDec.value?.items[0].contributors[0].traditionallyAttributed).assertTrue();

      const shenStateRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/content/catalog/qa-synthetic-shimen/state', headers, body: undefined, bodyBytesLength: 0
      }, true);
      expect(decodeContentSocialState(shenStateRes!.bodyText).value?.liked).assertTrue();

      const guHeaders: Record<string, string> = { 'x-author-account': QA_USER_GU_ID };
      const guStateRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/content/catalog/qa-synthetic-shimen/state', headers: guHeaders, body: undefined, bodyBytesLength: 0
      }, true);
      expect(decodeContentSocialState(guStateRes!.bodyText).value?.liked).assertFalse();
      expect(decodeContentSocialState(guStateRes!.bodyText).value?.favorite).assertTrue();
    });
  });
}
