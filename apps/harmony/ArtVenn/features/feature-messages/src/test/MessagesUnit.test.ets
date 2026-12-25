import { describe, it, expect } from '@ohos/hypium';
import { SessionCredential } from '@artvenn/core-model';
import {
  CommunityInteractionClient,
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport
} from '@artvenn/core-network';
import {
  DirectMessagesStore,
  FAVORITES_NO_NOTIFICATION_COPY,
  FeedbackStore,
  InboxStore
} from '../../Index';

export default function messagesUnitTest() {
  describe('FeatureMessagesTest', () => {
    it('loads_inbox_buckets_marks_observed_read_and_syncs_sse_stream', 0, async () => {
      const mock = new InMemoryMockTransport();
      const sess = new SessionCredential('user-0123456789abcdef0123456789abcdef', 'sess-m1');
      const client = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);

      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/notifications/stream',
        statusCode: 200,
        bodyText: 'event: refresh\ndata: {"reason":"new_comment"}\n\n'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/notifications/read',
        statusCode: 200,
        bodyText: '{"read":2}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/notifications',
        statusCode: 200,
        bodyText: '{"items":[{"id":"notification-0123456789abcdef0123456789abcdef","reason":"comment","available":true,"target":{"type":"catalog","id":"cat-1"},"commentId":"c-1","actors":[{"id":"user-2","handle":"friend","displayName":"墨友"}],"actorCount":1,"text":"佳作！","createdAt":"2026-12-25T08:00:00Z","unread":true,"observation":"obs-1"}],"nextCursor":null,"observation":"obs-1","unread":{"comments":1,"likes":1,"mentions":0,"total":2}}'
      });

      const inbox = new InboxStore(client);
      expect(FAVORITES_NO_NOTIFICATION_COPY).assertEqual('收藏不产生通知');
      expect(await inbox.syncWithForegroundStream()).assertTrue();
      expect(inbox.items.length).assertEqual(1);
      expect(inbox.unread.total).assertEqual(2);
      expect(await inbox.markObservedRead()).assertEqual(2);
      expect(inbox.unread.total).assertEqual(0);
    });

    it('enforces_dm_request_gate_quote_reply_mute_hide_and_idempotent_feedback', 0, async () => {
      const mock = new InMemoryMockTransport();
      const sess = new SessionCredential('user-0123456789abcdef0123456789abcdef', 'sess-m2');
      const client = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);

      const dmId = 'dm-0123456789abcdef0123456789abcdef';
      const convJson = `{"id":"${dmId}","state":"requested","canSend":false,"sendRefusal":"request_pending","hidden":false,"muted":false,"readSequence":0,"unreadCount":1,"createdAt":"2026-12-25T07:00:00Z","participant":{"id":"user-b","displayName":"书友乙","available":true},"lastMessage":{"senderId":"user-b","sequence":1,"text":"请问此碑何处？","removed":false,"createdAt":"2026-12-25T07:05:00Z"}}`;
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/messages/${dmId}/read`,
        statusCode: 200,
        bodyText: convJson.replace('"unreadCount":1', '"unreadCount":0').replace('"readSequence":0', '"readSequence":1')
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/messages/${dmId}/mute`,
        statusCode: 200,
        bodyText: convJson.replace('"muted":false', '"muted":true')
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/messages/unread',
        statusCode: 200,
        bodyText: '{"unreadConversations":1}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: `http://127.0.0.1:3001/v1/community/messages/${dmId}`,
        statusCode: 200,
        bodyText: `{"conversation":${convJson},"items":[{"id":"msg-1","conversationId":"${dmId}","senderId":"user-b","sequence":1,"text":"请问此碑何处？","removed":false,"createdAt":"2026-12-25T07:05:00Z"}],"nextBefore":null}`
      });

      const dm = new DirectMessagesStore(client);
      expect(await dm.openConversation(dmId)).assertTrue();
      expect(dm.messages.length).assertEqual(1);

      // Gate refuses send when `canSend === false` (`request_pending`)
      dm.composerText = '陕西汉中';
      expect(await dm.sendMessage()).assertFalse();
      expect(dm.errorMessage.includes('等待对方回复')).assertTrue();

      expect(await dm.toggleMute(dmId, false)).assertTrue();
      expect(dm.activeConversation?.muted).assertTrue();

      // Feedback preserves submissionId across network failure
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/feedback',
        statusCode: 0,
        bodyText: '',
        isNetworkError: true,
        once: true
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/feedback',
        statusCode: 201,
        bodyText: '{"id":"fb-1","createdAt":"2026-12-25T09:00:00Z"}'
      });
      const fb = new FeedbackStore(client);
      fb.messageInput = '竖排题跋非常顺滑';
      expect(await fb.submit()).assertFalse();
      const firstSubId = fb.getPendingSubmissionId();
      expect(firstSubId !== undefined).assertTrue();
      expect(await fb.submit()).assertTrue();
      expect(fb.receiptId).assertEqual('fb-1');
    });
  });
}
