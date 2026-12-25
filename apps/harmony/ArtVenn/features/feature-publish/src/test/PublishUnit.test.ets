import { describe, it, expect } from '@ohos/hypium';
import {
  PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES,
  SessionCredential,
  X_AUTHOR_ACCOUNT_HEADER,
  X_UPLOAD_ATTEMPT_HEADER
} from '@artvenn/core-model';
import {
  CommunityInteractionClient,
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport,
  PublishingClient
} from '@artvenn/core-network';
import { MemoryKeyValueDriver, PublishingRecoveryStore } from '@artvenn/core-storage';
import { buildSampleCalligraphyFrame } from '@artvenn/photo-edit';
import { ComposerStore } from '../../Index';

export default function publishUnitTest() {
  describe('FeaturePublishTest', () => {
    it('executes_1mib_direct_multipart_upload_bearer_free_and_seal_stamp_submission_with_lost_receipt_recovery', 0, async () => {
      const mock = new InMemoryMockTransport();
      const accountId = 'user-0123456789abcdef0123456789abcdef';
      const sess = new SessionCredential(accountId, 'sess-pub-1');
      const pubClient = new PublishingClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);
      const interClient = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);
      const recovery = new PublishingRecoveryStore(new MemoryKeyValueDriver());

      const draftId = 'work-draft-0123456789abcdef0123456789abcdef';
      const itemId = 'media-item-0123456789abcdef0123456789abcdef';
      const compId = 'media-component-0123456789abcdef0123456789abcdef';
      const workId = 'work-0123456789abcdef0123456789abcdef';
      const revId = 'work-revision-0123456789abcdef0123456789abcdef';
      const threadId = 'thread-0123456789abcdef0123456789abcdef';
      const presignedUrl = 'https://cos-upload.example.invalid/parts/part-1?sig=test';

      const readyMediaJson = `{"id":"${itemId}","kind":"static","qualityMode":"original","state":"ready","failureCode":null,"components":[{"id":"${compId}","role":"still","state":"verified","byteSize":1024,"receivedBytes":1024}],"presentation":{"width":32,"height":48},"media":{"thumbSrc":"/api/community/publishing/media/${itemId}/thumb/base","displaySrc":"/api/community/publishing/media/${itemId}/display/base"}}`;

      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/limits',
        statusCode: 200,
        bodyText: '{"maxItems":20,"originalItemMaxBytes":52428800,"standardComponentMaxBytes":10485760,"titleMax":200,"bodyMax":10000}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/direct-upload-capabilities',
        statusCode: 200,
        bodyText: `{"available":true,"preferredPartBytes":${PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES}}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/drafts/${draftId}/readiness`,
        statusCode: 200,
        bodyText: '{"ready":true,"pendingItemKeys":[],"failedItemKeys":[],"editKeys":{}}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/drafts',
        statusCode: 201,
        bodyText: `{"id":"${draftId}","kind":"new","workId":null,"baseRevisionId":null,"revision":1,"content":{"title":"","body":"","authorship":null,"visibility":"public","items":[],"coverKey":null,"coverCrop":null},"mediaItems":[],"conflict":null,"deviceClass":"phone","createdAt":"2026-12-25T10:00:00Z","updatedAt":"2026-12-25T10:00:00Z"}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/items',
        statusCode: 201,
        bodyText: `{"id":"${itemId}","kind":"static","qualityMode":"original","state":"awaiting_upload","failureCode":null,"components":[{"id":"${compId}","role":"still","state":"awaiting","byteSize":1024,"receivedBytes":0}],"presentation":null,"media":null}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/direct-uploads/${compId}/parts`,
        statusCode: 200,
        bodyText: `{"url":"${presignedUrl}","expiresAt":"2026-12-25T11:00:00Z"}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/direct-uploads/${compId}/complete`,
        statusCode: 200,
        bodyText: '{"status":"finalizing","taskId":"00000000-0000-4000-8000-000000000001"}',
        once: true
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/direct-uploads/${compId}/complete`,
        statusCode: 200,
        bodyText: `{"status":"committed","result":{"componentId":"${compId}","sha256":"0000000000000000000000000000000000000000000000000000000000000000","receivedBytes":1024,"item":${readyMediaJson}}}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/direct-uploads/${compId}`,
        statusCode: 200,
        bodyText: `{"status":"open","taskId":"00000000-0000-4000-8000-000000000001","partBytes":${PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES},"partCount":1,"receivedParts":[]}`
      });
      mock.registerRoute({
        method: 'PUT',
        urlPrefix: 'https://cos-upload.example.invalid/',
        statusCode: 200,
        bodyText: ''
      });
      // First submission suffers a network drop; lost-answer receipt query recovers it immediately!
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/submissions',
        statusCode: 0,
        bodyText: '',
        isNetworkError: true,
        once: true
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/submissions/',
        statusCode: 200,
        bodyText: `{"state":"confirmed","requestId":"00000000-0000-4000-8000-000000000099","workId":"${workId}","revisionId":"${revId}","visibility":"public","submittedAt":"2026-12-25T10:15:00Z"}`
      });

      const store = new ComposerStore(pubClient, interClient, recovery);
      await store.openForThread(accountId, threadId, '临兰亭序');
      store.contextTimelineEntryId = 'entry-jin-353';
      store.titleInput = '丙戌冬临兰亭';
      store.bodyInput = '用兼毫书写。';
      const rawBytes = new Uint8Array(1024);
      const photo = store.addStaticPhoto(buildSampleCalligraphyFrame(32, 48), rawBytes, 'image/jpeg');
      expect(photo !== undefined).assertTrue();
      store.setPhotoQualityMode(photo!.key, 'original');

      expect(await store.prepareSubmissionConfirmation()).assertTrue();
      expect(store.sealConfirmOpen).assertTrue();

      // Verify external pre-signed PUT carried ZERO Authorization or x-author-account headers!
      const putReq = mock.recordedRequests.find(r => r.method === 'PUT' && r.url.startsWith('https://cos-upload.example.invalid/'));
      expect(putReq !== undefined).assertTrue();
      expect(putReq?.headers['Authorization']).assertUndefined();
      expect(putReq?.headers[X_AUTHOR_ACCOUNT_HEADER]).assertUndefined();

      // Seal-stamp confirm hits network drop -> recovers confirmed receipt cleanly!
      expect(await store.confirmAndStampPublish()).assertTrue();
      expect(store.sealStamped).assertTrue();
      expect(store.lastReceipt?.workId).assertEqual(workId);

      // Verify `submitWork` placed `threadId` & `timelineEntryId` at TOP LEVEL, NOT inside `content`!
      const subReq = mock.recordedRequests.find(r => r.method === 'POST' && r.url.endsWith('/publishing/submissions'));
      const subBody = subReq?.body ?? '';
      expect(subBody.includes(`"threadId":"${threadId}"`)).assertTrue();
      expect(subBody.includes('"timelineEntryId":"entry-jin-353"')).assertTrue();
      const contentIdx = subBody.indexOf('"content":{');
      const tlIdx = subBody.indexOf('"timelineEntryId":"entry-jin-353"');
      // Verify `timelineEntryId` appears outside `"content"` (top-level only)
      expect(subBody.slice(contentIdx, contentIdx + 180).includes('timelineEntryId')).assertFalse();
      expect(tlIdx > 0).assertTrue();
    });

    it('recovers_lost_backend_upload_resolves_draft_conflict_restores_snapshot_and_manages_owned_works', 0, async () => {
      const mock = new InMemoryMockTransport();
      const accountId = 'user-11111111111111111111111111111111';
      const sess = new SessionCredential(accountId, 'sess-pub-2');
      const pubClient = new PublishingClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);
      const interClient = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);
      const recovery = new PublishingRecoveryStore(new MemoryKeyValueDriver());

      const draftId = 'work-draft-11111111111111111111111111111111';
      const snapId = 'work-snapshot-11111111111111111111111111111111';
      const itemId = 'media-item-11111111111111111111111111111111';
      const compId = 'media-component-11111111111111111111111111111111';
      const workId = 'work-11111111111111111111111111111111';
      const revId = 'work-revision-11111111111111111111111111111111';

      const baseContent = '{"title":"初稿","body":"正文","authorship":null,"visibility":"public","items":[],"coverKey":null,"coverCrop":null}';
      const draftJson = `{"id":"${draftId}","kind":"edit","workId":"${workId}","baseRevisionId":"${revId}","revision":2,"content":${baseContent},"mediaItems":[],"conflict":null,"deviceClass":"phone","createdAt":"2026-12-25T09:00:00Z","updatedAt":"2026-12-25T09:10:00Z"}`;

      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/limits',
        statusCode: 200,
        bodyText: '{"maxItems":20,"originalItemMaxBytes":52428800,"standardComponentMaxBytes":10485760,"titleMax":200,"bodyMax":10000}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/direct-upload-capabilities',
        statusCode: 200,
        bodyText: '{"available":false}'
      });
      // Open edit draft with `created: false` -> untouched leave MUST NOT delete another device's draft!
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/works/${workId}/draft`,
        statusCode: 200,
        bodyText: `{"draft":${draftJson},"created":false}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/drafts/${draftId}/save`,
        statusCode: 200,
        bodyText: `{"status":"conflict","draft":{"id":"${draftId}","kind":"edit","workId":"${workId}","baseRevisionId":"${revId}","revision":3,"content":${baseContent},"mediaItems":[],"conflict":{"id":"${draftId}","device":{"content":${baseContent},"baseRevision":2,"deviceClass":"phone","savedAt":"2026-12-25T09:15:00Z"},"account":{"content":${baseContent},"revision":3,"deviceClass":"tablet","updatedAt":"2026-12-25T09:14:00Z"},"createdAt":"2026-12-25T09:15:00Z"},"deviceClass":"phone","createdAt":"2026-12-25T09:00:00Z","updatedAt":"2026-12-25T09:15:00Z"},"conflict":{"id":"${draftId}","device":{"content":${baseContent},"baseRevision":2,"deviceClass":"phone","savedAt":"2026-12-25T09:15:00Z"},"account":{"content":${baseContent},"revision":3,"deviceClass":"tablet","updatedAt":"2026-12-25T09:14:00Z"},"createdAt":"2026-12-25T09:15:00Z"}}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/drafts/${draftId}/resolve`,
        statusCode: 200,
        bodyText: draftJson.replace('"revision":2', '"revision":4')
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/drafts/${draftId}/history`,
        statusCode: 200,
        bodyText: `{"items":[{"id":"${snapId}","kind":"saved","draftId":"${draftId}","workId":"${workId}","sourceRevision":2,"pinned":false,"createdAt":"2026-12-25T09:10:00Z","content":${baseContent}}],"total":1,"page":1,"pageSize":20,"totalPages":1}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/drafts/${draftId}/restore`,
        statusCode: 200,
        bodyText: draftJson.replace('"revision":2', '"revision":5')
      });
      // Fallback upload suffers network error AFTER server accepted component -> `readMediaItem` recovers without resend!
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/items',
        statusCode: 201,
        bodyText: `{"id":"${itemId}","kind":"static","qualityMode":"standard","state":"awaiting_upload","failureCode":null,"components":[{"id":"${compId}","role":"still","state":"awaiting","byteSize":1024,"receivedBytes":0}],"presentation":null,"media":null}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/uploads/${compId}`,
        statusCode: 0,
        bodyText: '',
        isNetworkError: true
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/items/${itemId}`,
        statusCode: 200,
        bodyText: `{"id":"${itemId}","kind":"static","qualityMode":"standard","state":"ready","failureCode":null,"components":[{"id":"${compId}","role":"still","state":"verified","byteSize":1024,"receivedBytes":1024}],"presentation":{"width":32,"height":48},"media":{"thumbSrc":"/api/community/publishing/media/${itemId}/thumb/base","displaySrc":"/api/community/publishing/media/${itemId}/display/base"}}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/works/${workId}/visibility`,
        statusCode: 200,
        bodyText: `{"workId":"${workId}","visibility":"self"}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/works/${workId}/timeline-entry`,
        statusCode: 200,
        bodyText: `{"workId":"${workId}","entryId":"entry-tang-758","version":1}`
      });
      mock.registerRoute({
        method: 'DELETE',
        urlPrefix: `http://127.0.0.1:3001/v1/community/works/${workId}`,
        statusCode: 200,
        bodyText: '{"deleted":true}'
      });

      const store = new ComposerStore(pubClient, interClient, recovery);
      expect(await store.openForEditingWork(accountId, workId, true)).assertTrue();
      expect(store.editDraftCreatedByUs).assertFalse();

      // Leaving untouched when `created === false` MUST NOT delete the draft!
      await store.leaveComposerCleanly();
      const delDraftReqs = mock.recordedRequests.filter(r => r.method === 'DELETE' && r.url.includes('/publishing/drafts/'));
      expect(delDraftReqs.length).assertEqual(0);

      // Save hits conflict -> resolve -> load history -> restore snapshot!
      expect(await store.saveDraft(false)).assertFalse();
      expect(store.activeConflict !== undefined).assertTrue();
      expect(await store.resolveConflict('device')).assertTrue();
      expect(await store.loadDraftHistory()).assertTrue();
      expect(store.snapshots.length).assertEqual(1);
      expect(await store.restoreSnapshot(snapId)).assertTrue();

      // Fallback upload carries `x-upload-attempt` & recovers cleanly via `readMediaItem` on network drop!
      const p = store.addStaticPhoto(buildSampleCalligraphyFrame(32, 48));
      expect(p !== undefined).assertTrue();
      expect(await store.uploadPhoto(p!.key)).assertTrue();
      const upReq = mock.recordedRequests.find(r => r.url.includes(`/publishing/uploads/${compId}`));
      expect((upReq?.headers[X_UPLOAD_ATTEMPT_HEADER] ?? '').length > 10).assertTrue();
      expect(store.photos[0].uploadState).assertEqual('ready');

      // Authored work visibility, timeline-entry, and permanent deletion
      expect(await store.changeWorkVisibility(workId, 'self')).assertTrue();
      expect(await store.changeWorkTimelineEntry(workId, 'entry-tang-758')).assertTrue();
      expect(await store.permanentlyDeleteWork(workId)).assertTrue();
    });

    it('preserves_multipart_checkpoint_reuses_item_on_retry_reorders_rtl_and_hydrates_legacy_no_save_edits', 0, async () => {
      const mock = new InMemoryMockTransport();
      const accountId = 'user-22222222222222222222222222222222';
      const sess = new SessionCredential(accountId, 'sess-pub-3');
      const pubClient = new PublishingClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);
      const interClient = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);
      const recovery = new PublishingRecoveryStore(new MemoryKeyValueDriver());

      const draftId = 'work-draft-22222222222222222222222222222222';
      const itemId = 'media-item-22222222222222222222222222222222';
      const compId = 'media-component-22222222222222222222222222222222';
      const workId = 'work-22222222222222222222222222222222';
      const revId = 'work-revision-22222222222222222222222222222222';
      const readyMediaJson = `{"id":"${itemId}","kind":"static","qualityMode":"original","state":"ready","failureCode":null,"components":[{"id":"${compId}","role":"still","state":"verified","byteSize":2048,"receivedBytes":2048}],"presentation":{"width":32,"height":48},"media":{"thumbSrc":"/api/community/publishing/media/${itemId}/thumb/base","displaySrc":"/api/community/publishing/media/${itemId}/display/base"}}`;

      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/limits',
        statusCode: 200,
        bodyText: '{"maxItems":20,"originalItemMaxBytes":52428800,"standardComponentMaxBytes":10485760,"titleMax":200,"bodyMax":10000}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/direct-upload-capabilities',
        statusCode: 200,
        bodyText: `{"available":true,"preferredPartBytes":${PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES}}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/drafts',
        statusCode: 201,
        bodyText: `{"id":"${draftId}","kind":"new","workId":null,"baseRevisionId":null,"revision":1,"content":{"title":"","body":"","authorship":null,"visibility":"public","items":[],"coverKey":null,"coverCrop":null},"mediaItems":[],"conflict":null,"deviceClass":"phone","createdAt":"2026-12-25T10:00:00Z","updatedAt":"2026-12-25T10:00:00Z"}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/publishing/items',
        statusCode: 201,
        bodyText: `{"id":"${itemId}","kind":"static","qualityMode":"original","state":"awaiting_upload","failureCode":null,"components":[{"id":"${compId}","role":"still","state":"awaiting","byteSize":2048,"receivedBytes":0}],"presentation":null,"media":null}`
      });
      // Attempt 1: 2 parts; part 1 PUT succeeds, part 2 PUT fails with network error!
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/direct-uploads/${compId}/parts`,
        statusCode: 200,
        bodyText: '{"url":"https://cos-upload.example.invalid/part-1","expiresAt":"2026-12-25T11:00:00Z"}',
        once: true
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/direct-uploads/${compId}/parts`,
        statusCode: 200,
        bodyText: '{"url":"https://cos-upload.example.invalid/part-2","expiresAt":"2026-12-25T11:00:00Z"}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/direct-uploads/${compId}/complete`,
        statusCode: 200,
        bodyText: `{"status":"committed","result":{"componentId":"${compId}","sha256":"0000000000000000000000000000000000000000000000000000000000000000","receivedBytes":2048,"item":${readyMediaJson}}}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/direct-uploads/${compId}`,
        statusCode: 200,
        bodyText: '{"status":"open","taskId":"00000000-0000-4000-8000-000000000022","partBytes":1024,"partCount":2,"receivedParts":[]}',
        once: true
      });
      // Attempt 2: server reports part 1 already received -> skips part 1 and uploads ONLY part 2!
      mock.registerRoute({
        method: 'POST',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/direct-uploads/${compId}`,
        statusCode: 200,
        bodyText: '{"status":"open","taskId":"00000000-0000-4000-8000-000000000022","partBytes":1024,"partCount":2,"receivedParts":[1]}'
      });
      mock.registerRoute({
        method: 'PUT',
        urlPrefix: 'https://cos-upload.example.invalid/part-1',
        statusCode: 200,
        bodyText: ''
      });
      mock.registerRoute({
        method: 'PUT',
        urlPrefix: 'https://cos-upload.example.invalid/part-2',
        statusCode: 0,
        bodyText: '',
        isNetworkError: true,
        once: true
      });
      mock.registerRoute({
        method: 'PUT',
        urlPrefix: 'https://cos-upload.example.invalid/part-2',
        statusCode: 200,
        bodyText: ''
      });

      const store = new ComposerStore(pubClient, interClient, recovery);
      await store.openNew(accountId, false);
      const p1 = store.addStaticPhoto(buildSampleCalligraphyFrame(32, 48), new Uint8Array(2048), 'image/jpeg');
      const p2 = store.addStaticPhoto(buildSampleCalligraphyFrame(32, 48), new Uint8Array(512), 'image/jpeg');
      expect(p1 !== undefined && p2 !== undefined).assertTrue();
      // RTL photo strip reorder works cleanly (`movePhoto`)
      store.movePhoto(0, 1);
      expect(store.photos[0].key).assertEqual(p2!.key);
      expect(store.photos[1].key).assertEqual(p1!.key);

      store.setPhotoQualityMode(p1!.key, 'original');
      expect(await store.uploadPhoto(p1!.key)).assertFalse();

      // MUST NOT fall back to `/uploads/{componentId}` or `/reset`, and MUST preserve part-1 checkpoint!
      expect(mock.recordedRequests.filter(r => r.url.includes('/publishing/uploads/')).length).assertEqual(0);
      expect(mock.recordedRequests.filter(r => r.url.includes('/reset')).length).assertEqual(0);
      const savedCps = recovery.listUploadCheckpoints(accountId);
      expect(savedCps.length).assertEqual(1);
      expect(savedCps[0].uploadedParts.length).assertEqual(1);
      expect(savedCps[0].uploadedParts[0]).assertEqual(1);

      // Retry reuses the existing `awaiting_upload` itemId (ONLY 1 `POST /publishing/items` total) & resumes part 2!
      expect(await store.retryPhoto(p1!.key)).assertTrue();
      expect(mock.recordedRequests.filter(r => r.method === 'POST' && r.url.endsWith('/publishing/items')).length).assertEqual(1);
      expect(mock.recordedRequests.filter(r => r.method === 'PUT' && r.url.endsWith('/part-1')).length).assertEqual(1);

      // No-save editing (`readEditableWork`) preserves `legacy` qualityMode, `authorship` & `mentions`!
      mock.registerRoute({
        method: 'GET',
        urlPrefix: `http://127.0.0.1:3001/v1/community/publishing/works/${workId}/editable`,
        statusCode: 200,
        bodyText: `{"workId":"${workId}","revisionId":"${revId}","content":{"title":"旧作","body":"问候 @wang_xz","mentions":[{"userId":"user-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","handle":"wang_xz","start":3,"end":11}],"authorship":{"kind":"copy_practice","referenceTitle":"兰亭序","originalAuthor":"王羲之","sourceNote":"神龙本"},"visibility":"public","items":[{"key":"leg-1","itemId":"${itemId}","kind":"static","qualityMode":"legacy","edit":{"rotation":0,"crop":null}}],"coverKey":"leg-1","coverCrop":null},"mediaItems":[${readyMediaJson.replace('"qualityMode":"original"', '"qualityMode":"legacy"')}],"visibility":"public","firstPublishedAt":"2026-12-01T00:00:00Z","editedAt":null,"draftId":null,"version":1}`
      });
      expect(await store.openForEditingWork(accountId, workId, false)).assertTrue();
      expect(store.authorshipKind).assertEqual('copy_practice');
      expect(store.referenceTitleInput).assertEqual('兰亭序');
      expect(store.originalAuthorInput).assertEqual('王羲之');
      expect(store.sourceNoteInput).assertEqual('神龙本');
      expect(store.attachedMentions.length).assertEqual(1);
      expect(store.photos.length).assertEqual(1);
      expect(store.photos[0].qualityMode).assertEqual('legacy');
    });
  });
}
