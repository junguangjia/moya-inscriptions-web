import { describe, it, expect } from '@ohos/hypium';
import { SessionCredential } from '@artvenn/core-model';
import {
  CommunityInteractionClient,
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport
} from '@artvenn/core-network';
import { PROPOSE_THREAD_CANONICAL_NOTICE, ThreadsStore } from '../../Index';

export default function threadsUnitTest() {
  describe('FeatureThreadsTest', () => {
    it('loads_threads_marks_read_on_open_and_enforces_propose_validation_with_canonical_notice', 0, async () => {
      const mock = new InMemoryMockTransport();
      const sess = new SessionCredential('user-0123456789abcdef0123456789abcdef', 'sess-t1');
      const client = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);

      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/threads/thread-0123456789abcdef0123456789abcdef/posts',
        statusCode: 200,
        bodyText: '{"items":[{"id":"work-0123456789abcdef0123456789abcdef","authorId":"user-a","authorName":"书友","title":"临石门颂","text":"秋日试笔","available":true,"canEdit":false,"version":1,"media":[]}],"page":1,"pageSize":24,"total":1}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/threads/thread-0123456789abcdef0123456789abcdef/read',
        statusCode: 200,
        bodyText: '{"observedActivityAt":"2026-12-25T08:00:00Z"}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/threads/thread-0123456789abcdef0123456789abcdef',
        statusCode: 200,
        bodyText: '{"id":"thread-0123456789abcdef0123456789abcdef","title":"摩崖石刻保护","description":"各地摩崖巡访笔记","heat":88,"postCount":1,"status":"open","tags":["摩崖"],"createdAt":"2026-12-20T00:00:00Z","latestActivityAt":"2026-12-25T08:00:00Z","unread":true}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/threads',
        statusCode: 200,
        bodyText: '{"anchor":"anc-1","items":[{"id":"thread-0123456789abcdef0123456789abcdef","title":"摩崖石刻保护","description":"各地摩崖巡访笔记","heat":88,"postCount":1,"status":"open","tags":["摩崖"],"createdAt":"2026-12-20T00:00:00Z","latestActivityAt":"2026-12-25T08:00:00Z","unread":true}],"page":1,"pageSize":20,"total":1,"totalPages":1}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/threads',
        statusCode: 201,
        bodyText: '{"id":"thread-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","title":"汉隶用笔讨论","description":"方笔与圆笔","heat":1,"postCount":0,"status":"open","tags":[],"createdAt":"2026-12-25T09:00:00Z","latestActivityAt":null,"unread":false}'
      });

      const store = new ThreadsStore(client);
      expect(PROPOSE_THREAD_CANONICAL_NOTICE).assertEqual('发布后立即公开，不显示发起人，暂不能修改或撤回。');

      await store.loadThreads(true);
      expect(store.threads.length).assertEqual(1);
      expect(store.threads[0].unread).assertTrue();

      await store.openThread('thread-0123456789abcdef0123456789abcdef', true);
      expect(store.threadPosts.length).assertEqual(1);
      expect(store.threads[0].unread).assertFalse();

      // Reject multiline thread title
      store.proposeTitleInput = '第一行\n第二行';
      expect(await store.submitProposedThread()).assertFalse();

      // Accept clean thread proposal
      store.proposeTitleInput = '汉隶用笔讨论';
      store.proposeDescriptionInput = '方笔与圆笔';
      expect(await store.submitProposedThread()).assertTrue();
      expect(store.threads.length).assertEqual(2);
      expect(store.threads[0].title).assertEqual('汉隶用笔讨论');
    });
  });
}
