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
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/catalog/cat-1/locate/c-1',
        statusCode: 200,
        bodyText: '{"page":1,"rootId":"c-1"}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/catalog/cat-1/replies/c-1',
        statusCode: 201,
        bodyText: '{"id":"r-2","rootId":"c-1","awaitingApproval":false}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/catalog/cat-1',
        statusCode: 200,
        bodyText: '{"hot":[{"id":"c-hot","author":{"id":"user-9","displayName":"热评书友"},"text":"精彩","createdAt":"2026-12-24T07:00:00Z","deleted":false,"liked":false,"likeCount":9,"replyTotal":0,"replyPageTotal":1,"target":{"type":"catalog","id":"cat-1"},"replies":[]}],"items":[{"id":"c-1","author":{"id":"user-0123456789abcdef0123456789abcdef","displayName":"书友甲","studioName":"抱朴斋"},"text":"笔势雄浑","createdAt":"2026-12-24T08:00:00Z","deleted":false,"liked":false,"likeCount":2,"replyTotal":1,"replyPageTotal":1,"target":{"type":"catalog","id":"cat-1"},"replies":[{"id":"r-1","author":{"id":"user-2","displayName":"书友乙"},"text":"深以为然","createdAt":"2026-12-24T09:00:00Z","deleted":false,"liked":false,"likeCount":0}]}],"page":1,"pageSize":20,"total":1,"totalPages":1,"visibleTotal":1}'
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

      // Surrogate pair UTF-16 offset safety check + unique itemId + ascending sort
      const extB = '\uD842\uDFB7';
      store.beginInscribe();
      store.composerText = `  墨${extB}碑`;
      expect(store.attachInlineImage('media-item-0123456789abcdef0123456789abcdef', 2)).assertFalse();
      expect(store.attachInlineImage('media-item-0123456789abcdef0123456789abcdef', 3)).assertTrue();
      // Duplicate image itemId MUST be rejected
      expect(store.attachInlineImage('media-item-0123456789abcdef0123456789abcdef', 0)).assertFalse();
      // Earlier offset sorts ascending before offset 3
      expect(store.attachInlineImage('media-item-11111111111111111111111111111111', 1)).assertTrue();
      expect(store.attachedImages[0].offset).assertEqual(1);
      expect(store.attachedImages[1].offset).assertEqual(3);

      // Mention lookup inserts `@handle` (NOT displayName), rejects duplicate userId, and trims offsets cleanly
      await store.searchMentions('王羲之');
      expect(store.mentionCandidates.length).assertEqual(1);
      const firstCandidate = store.mentionCandidates[0];
      expect(store.insertMention(firstCandidate)).assertTrue();
      expect(store.composerText.includes('@wang_xz')).assertTrue();
      expect(store.insertMention(firstCandidate)).assertFalse();
      expect(await store.submitComposer()).assertTrue();

      const submitPost = mock.recordedRequests.find(
        r => r.method === 'POST' && r.url === 'http://127.0.0.1:3001/v1/community/discussion/catalog/cat-1'
      );
      expect(submitPost !== undefined).assertTrue();
      const postBody = submitPost?.body ?? '';
      // Trimmed text starts with `墨\uD842\uDFB7碑@wang_xz` -> `@wang_xz` starts at UTF-16 offset 4, ends at 12!
      expect(postBody.includes('"text":"墨\uD842\uDFB7碑@wang_xz"')).assertTrue();
      expect(postBody.includes('"handle":"wang_xz","start":4,"end":12')).assertTrue();
      expect(postBody.indexOf('"offset":1') < postBody.indexOf('"offset":3')).assertTrue();

      // Reply to a root comment MUST omit `replyTo`; reply to a sibling reply MUST include `replyTo`
      store.beginInscribe('c-1', '', '书友甲');
      store.composerText = '附议根题跋';
      expect(await store.submitComposer()).assertTrue();
      const replyPosts = mock.recordedRequests.filter(
        r => r.method === 'POST' && r.url.includes('/discussion/catalog/cat-1/replies/c-1')
      );
      expect(replyPosts.length).assertEqual(1);
      expect((replyPosts[0].body ?? '').includes('"replyTo"')).assertFalse();

      store.beginInscribe('c-1', 'r-1', '书友乙');
      store.composerText = '答复书友乙';
      expect(await store.submitComposer()).assertTrue();
      const replyPostsAfter = mock.recordedRequests.filter(
        r => r.method === 'POST' && r.url.includes('/discussion/catalog/cat-1/replies/c-1')
      );
      expect(replyPostsAfter.length).assertEqual(2);
      expect((replyPostsAfter[1].body ?? '').includes('"replyTo":"r-1"')).assertTrue();

      // Like rollback on 503
      expect(await store.toggleLikeComment('c-1')).assertFalse();
      expect(store.comments[0].liked).assertFalse();
      expect(store.comments[0].likeCount).assertEqual(2);

      // Branch cascade delete confirmation
      store.requestDeleteBranch('c-1');
      expect(await store.confirmDeleteBranch()).assertTrue();

      // Locate clears stale `pinned` param from prior discussion
      expect(await store.locateComment('catalog', 'cat-1', 'c-1')).assertTrue();
      const locateReq = mock.recordedRequests.find(r => r.url.includes('/locate/c-1'));
      expect(locateReq !== undefined).assertTrue();
      expect((locateReq?.url ?? '').includes('pinned=')).assertFalse();

      // Locate unavailable comment surfaces truthful error
      expect(await store.locateComment('catalog', 'cat-1', 'c-999')).assertFalse();
      expect(store.errorMessage.includes('不可见')).assertTrue();
    });
  });
}
