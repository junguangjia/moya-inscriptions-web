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
        bodyText: '{"read":true}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/notifications',
        statusCode: 200,
        bodyText: '{"items":[{"id":"notification-0123456789abcdef0123456789abcdef","reason":"comment","available":true,"target":{"type":"catalog","id":"cat-1"},"commentId":"c-1","actors":[{"id":"user-2","handle":"friend","displayName":"墨友"}],"actorCount":1,"text":"佳作！","createdAt":"2026-12-25T08:00:00Z","unread":true,"observation":"obs-1"}],"nextCursor":null,"observation":"obs-1","unread":{"comments":1,"likes":3,"mentions":2,"total":6}}'
      });

      const inbox = new InboxStore(client);
      expect(FAVORITES_NO_NOTIFICATION_COPY).assertEqual('收藏不产生通知');
      await inbox.selectFilter('comments');
      expect(await inbox.syncWithForegroundStream(false)).assertTrue();
      expect(inbox.streamEventsReceived >= 1).assertTrue();
      expect(inbox.items.length).assertEqual(1);
      expect(inbox.unread.total).assertEqual(6);

      // Marking `comments` observed read decodes `{"read":true}` and zeroes ONLY `comments` bucket!
      expect(await inbox.markObservedRead()).assertTrue();
      expect(inbox.unread.comments).assertEqual(0);
      expect(inbox.unread.likes).assertEqual(3);
      expect(inbox.unread.mentions).assertEqual(2);
      expect(inbox.unread.total).assertEqual(5);
      expect(inbox.unreadForActiveFilter()).assertEqual(0);
      inbox.stopForegroundStream();
    });

    it('advances_sse_exponential_backoff_and_cancels_in_flight_refresh_cleanly', 0, async () => {
      const mock = new InMemoryMockTransport();
      const sess = new SessionCredential('user-0123456789abcdef0123456789abcdef', 'sess-m-sse');
      const client = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);

      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/notifications/stream',
        statusCode: 503,
        bodyText: '{"error":{"code":"UNAVAILABLE","message":"Stream limit reached"}}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/notifications',
        statusCode: 200,
        bodyText: '{"items":[],"nextCursor":null,"observation":"obs-2","unread":{"comments":0,"likes":0,"mentions":0,"total":0}}'
      });

      const inbox = new InboxStore(client);
      // 1. Consecutive 503 stream failures advance exponential backoff: 2000 -> 4000 -> 8000 ms!
      await inbox.syncWithForegroundStream(true);
      expect(inbox.lastScheduledBackoffMs).assertEqual(2000);
      await inbox.runReconnectAttemptForTest(true);
      expect(inbox.lastScheduledBackoffMs).assertEqual(4000);
      await inbox.runReconnectAttemptForTest(true);
      expect(inbox.lastScheduledBackoffMs).assertEqual(8000);
      inbox.stopForegroundStream();

      // 2. Stopping while initial REST refresh is in flight MUST NOT open an SSE stream!
      const streamReqsBefore = mock.recordedRequests.filter(r => r.url.includes('/notifications/stream')).length;
      const inFlight = inbox.syncWithForegroundStream(false);
      inbox.stopForegroundStream();
      expect(await inFlight).assertFalse();
      const streamReqsAfter = mock.recordedRequests.filter(r => r.url.includes('/notifications/stream')).length;
      expect(streamReqsAfter).assertEqual(streamReqsBefore);
    });

    it('enforces_dm_request_gate_newest_first_ordering_quote_reply_mute_hide_and_idempotent_feedback', 0, async () => {
      const mock = new InMemoryMockTransport();
      const sess = new SessionCredential('user-0123456789abcdef0123456789abcdef', 'sess-m2');
      const client = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);

      const dmId = 'dm-0123456789abcdef0123456789abcdef';
      const convJson = `{"id":"${dmId}","state":"requested","canSend":false,"sendRefusal":"request_pending","hidden":false,"muted":false,"readSequence":2,"unreadCount":3,"createdAt":"2026-12-25T07:00:00Z","participant":{"id":"user-b","displayName":"书友乙","available":true},"lastMessage":{"senderId":"user-b","sequence":5,"text":"请问此碑何处？","removed":false,"createdAt":"2026-12-25T07:05:00Z"}}`;
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/messages/${dmId}/read`,
        statusCode: 200,
        bodyText: convJson.replace('"unreadCount":3', '"unreadCount":0').replace('"readSequence":2', '"readSequence":5')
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
      // Backend returns newest-first (`sequence: 5, 4, 3`)
      mock.registerRoute({
        method: 'GET',
        urlPrefix: `http://127.0.0.1:3001/v1/community/messages/${dmId}`,
        statusCode: 200,
        bodyText: `{"conversation":${convJson},"items":[{"id":"msg-5","conversationId":"${dmId}","senderId":"user-b","sequence":5,"text":"请问此碑何处？","removed":false,"createdAt":"2026-12-25T07:05:00Z"},{"id":"msg-4","conversationId":"${dmId}","senderId":"user-b","sequence":4,"text":"字口清晰","removed":false,"createdAt":"2026-12-25T07:04:00Z"},{"id":"msg-3","conversationId":"${dmId}","senderId":"user-b","sequence":3,"text":"见字如面","removed":false,"createdAt":"2026-12-25T07:03:00Z"}],"nextBefore":null}`
      });

      const dm = new DirectMessagesStore(client);
      // Refuses send safely when neither activeConversation nor pendingRecipientId is set
      dm.composerText = '无收件人消息';
      expect(await dm.sendMessage()).assertFalse();
      expect(dm.errorMessage.includes('缺少收件人')).assertTrue();

      expect(await dm.openConversation(dmId)).assertTrue();
      // Normalized to oldest-first ascending order [3, 4, 5] and marks read up to maxSeq 5!
      expect(dm.messages.length).assertEqual(3);
      expect(dm.messages[0].sequence).assertEqual(3);
      expect(dm.messages[1].sequence).assertEqual(4);
      expect(dm.messages[2].sequence).assertEqual(5);
      const readPost = mock.recordedRequests.find(r => r.url.includes(`/messages/${dmId}/read`));
      expect((readPost?.body ?? '').includes('"sequence":5')).assertTrue();

      // Gate refuses send when `canSend === false` (`request_pending`)
      dm.composerText = '陕西汉中';
      expect(await dm.sendMessage()).assertFalse();
      expect(dm.errorMessage.includes('等待对方回复')).assertTrue();

      expect(await dm.toggleMute(dmId, false)).assertTrue();
      expect(dm.activeConversation?.muted).assertTrue();

      // Feedback preserves submissionId across network failure & deduplicates/caps images at 3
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
      fb.addImageId('img-1');
      fb.addImageId('img-1'); // duplicate ignored
      fb.addImageId('img-2');
      fb.addImageId('img-3');
      fb.addImageId('img-4'); // exceeds cap of 3
      expect(fb.attachedImageIds.length).assertEqual(3);
      fb.messageInput = '竖排题跋非常顺滑';
      expect(await fb.submit()).assertFalse();
      const firstSubId = fb.getPendingSubmissionId();
      expect(firstSubId !== undefined).assertTrue();
      expect(await fb.submit()).assertTrue();
      expect(fb.receiptId).assertEqual('fb-1');
    });

    it('strips_nested_quote_prefix_removes_hidden_conv_and_resets_for_account_change', 0, async () => {
      const mock = new InMemoryMockTransport();
      const sess = new SessionCredential('user-0123456789abcdef0123456789abcdef', 'sess-m3');
      const client = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);

      const dmId = 'dm-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
      const convJson = `{"id":"${dmId}","state":"active","canSend":true,"sendRefusal":null,"hidden":false,"muted":false,"readSequence":1,"unreadCount":0,"createdAt":"2026-12-25T07:00:00Z","participant":{"id":"user-b","displayName":"书友乙","available":true},"lastMessage":{"senderId":"user-b","sequence":1,"text":"「前一条」\\n原话正文","removed":false,"createdAt":"2026-12-25T07:05:00Z"}}`;
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/messages/unread',
        statusCode: 200,
        bodyText: '{"unreadConversations":0}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/messages/${dmId}/read`,
        statusCode: 200,
        bodyText: convJson
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/messages/${dmId}/hide`,
        statusCode: 200,
        bodyText: convJson.replace('"hidden":false', '"hidden":true')
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/messages',
        statusCode: 201,
        bodyText: `{"id":"msg-2","conversationId":"${dmId}","senderId":"user-0123456789abcdef0123456789abcdef","sequence":2,"text":"「原话正文」\\n回复内容","removed":false,"createdAt":"2026-12-25T07:06:00Z"}`
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: `http://127.0.0.1:3001/v1/community/messages/${dmId}`,
        statusCode: 200,
        bodyText: `{"conversation":${convJson},"items":[{"id":"msg-1","conversationId":"${dmId}","senderId":"user-b","sequence":1,"text":"「前一条」\\n原话正文","removed":false,"createdAt":"2026-12-25T07:05:00Z"}],"nextBefore":null}`
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/messages',
        statusCode: 200,
        bodyText: `{"items":[${convJson}],"nextCursor":null}`
      });

      const dm = new DirectMessagesStore(client);
      await dm.loadConversations(true);
      expect(dm.conversations.length).assertEqual(1);
      expect(await dm.openConversation(dmId)).assertTrue();

      // Quoting a message that already contains a quote prefix strips the outer quote!
      dm.setQuotedMessage(dm.messages[0]);
      dm.composerText = '回复内容';
      expect(await dm.sendMessage()).assertTrue();
      const sendReq = mock.recordedRequests.find(r => r.method === 'POST' && r.url.endsWith('/v1/community/messages'));
      expect(sendReq !== undefined).assertTrue();
      expect((sendReq?.body ?? '').includes('「前一条」')).assertFalse();
      expect((sendReq?.body ?? '').includes('「原话正文」')).assertTrue();

      // Hiding conversation removes it from active list!
      expect(await dm.toggleHide(dmId, false)).assertTrue();
      expect(dm.conversations.length).assertEqual(0);

      // Account switch clears all state
      dm.resetForAccountChange();
      expect(dm.activeConversation).assertUndefined();
      expect(dm.messages.length).assertEqual(0);
    });
  });
}
