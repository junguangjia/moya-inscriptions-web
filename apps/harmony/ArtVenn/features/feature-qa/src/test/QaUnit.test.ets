import { describe, it, expect } from '@ohos/hypium';
import {
  decodeArticleCollectionDetail,
  decodeArticleDetail,
  decodeArticleDraftPage,
  decodeAuthorProfile,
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
      for (let i = 0; i < items.length; i++) {
        expect(isQaSyntheticId(items[i].target.id)).assertTrue();
      }
      expect(buildQaCatalogDetail('real-catalog-id-1', true)).assertUndefined();
      expect(buildQaCatalogDetail(items[0].target.id, true) !== undefined).assertTrue();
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

      // 2. Editorial BlockNote v1 Article & Collection
      const artRes = backend.handleRequest('visual', {
        method: 'GET', url: 'http://127.0.0.1:3001/v1/community/editorial/articles/qa-synthetic-art-shimen', headers, body: undefined, bodyBytesLength: 0
      }, true);
      const artDec = decodeArticleDetail(artRes!.bodyText);
      expect(artDec.ok && artDec.value?.document !== undefined).assertTrue();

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
      expect((decodeArticleDraftPage(artDraftsRes!.bodyText).value?.items.length ?? 0) >= 1).assertTrue();
    });
  });
}
