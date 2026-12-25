import { describe, it, expect } from '@ohos/hypium';
import { SessionCredential, X_YOYI_COMMENT_IMAGES_HEADER } from '@artvenn/core-model';
import {
  CommunityInteractionClient,
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport
} from '@artvenn/core-network';
import { ColophonStore } from '../../Index';

export default function colophonUnitTest() {
  describe('FeatureColophonTest', () => {
    it('loads_discussion_with_images_protocol_validates_utf16_offset_mentions_like_rollback_and_branch_delete', 0, async () => {
      const mock = new InMemoryMockTransport();
      const sess = new SessionCredential('user-0123456789abcdef0123456789abcdef', 'sess-c1');
      const client = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);

      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/catalog/cat-1/locate/c-999',
        statusCode: 404,
        bodyText: '{"error":{"code":"NOT_FOUND","message":"deleted"}}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/catalog/cat-1',
        statusCode: 200,
        bodyText: '{"hot":[],"items":[{"id":"c-1","author":{"id":"user-0123456789abcdef0123456789abcdef","displayName":"书友甲","studioName":"抱朴斋"},"text":"笔势雄浑","createdAt":"2026-12-24T08:00:00Z","deleted":false,"liked":false,"likeCount":2,"replyTotal":1,"replyPageTotal":1,"target":{"type":"catalog","id":"cat-1"},"replies":[{"id":"r-1","author":{"id":"user-2","displayName":"书友乙"},"text":"深以为然","createdAt":"2026-12-24T09:00:00Z","deleted":false,"liked":false,"likeCount":0}]}],"page":1,"pageSize":20,"total":1,"totalPages":1,"visibleTotal":1}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/mentions',
        statusCode: 200,
        bodyText: '{"items":[{"id":"user-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","handle":"wang_xz","displayName":"王羲之","studioName":"兰亭"}]}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/catalog/cat-1',
        statusCode: 201,
        bodyText: '{"id":"c-2","rootId":"c-2","awaitingApproval":false}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/items/c-1/like',
        statusCode: 503,
        bodyText: '{"error":{"code":"UNAVAILABLE","message":"busy"}}',
        once: true
      });
      mock.registerRoute({
        method: 'DELETE',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/items/c-1/branch',
        statusCode: 200,
        bodyText: '{"deleted":true}'
      });

      const store = new ColophonStore(client);
      store.setCurrentAccountId('user-0123456789abcdef0123456789abcdef');
      await store.openDiscussion('catalog', 'cat-1', '石门颂');
      expect(store.comments.length).assertEqual(1);
      expect(mock.recordedRequests[0].headers[X_YOYI_COMMENT_IMAGES_HEADER]).assertEqual('1');

      // Surrogate pair UTF-16 offset safety check
      const extB = '\uD842\uDFB7';
      store.beginInscribe();
      store.composerText = `墨${extB}碑`;
      expect(store.attachInlineImage('media-item-0123456789abcdef0123456789abcdef', 2)).assertFalse();
      expect(store.attachInlineImage('media-item-0123456789abcdef0123456789abcdef', 3)).assertTrue();

      // Mention lookup & insertion
      await store.searchMentions('王羲之');
      expect(store.mentionCandidates.length).assertEqual(1);
      expect(store.insertMention(store.mentionCandidates[0])).assertTrue();
      expect(await store.submitComposer()).assertTrue();

      // Like rollback on 503
      expect(await store.toggleLikeComment('c-1')).assertFalse();
      expect(store.comments[0].liked).assertFalse();
      expect(store.comments[0].likeCount).assertEqual(2);

      // Branch cascade delete confirmation
      store.requestDeleteBranch('c-1');
      expect(await store.confirmDeleteBranch()).assertTrue();

      // Locate unavailable comment surfaces truthful error
      expect(await store.locateComment('catalog', 'cat-1', 'c-999')).assertFalse();
      expect(store.errorMessage.includes('不可见')).assertTrue();
    });
  });
}
