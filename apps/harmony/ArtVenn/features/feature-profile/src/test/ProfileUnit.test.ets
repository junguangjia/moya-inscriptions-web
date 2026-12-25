import { describe, it, expect } from '@ohos/hypium';
import { SessionCredential, sanitizePngForCommunityMedia } from '@artvenn/core-model';
import {
  CommunityAuthProfileClient,
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport
} from '@artvenn/core-network';
import {
  AvatarEditorStore,
  COVER_DISPLAY_FALLBACK_COPY,
  COVER_DISPLAY_FALLBACK_TIMEOUT_MS,
  CoverEditorStore,
  HEIC_UNSUPPORTED_COPY,
  ProfileStore,
  buildXuanSampleBitmap
} from '../../Index';

export default function profileUnitTest() {
  describe('FeatureProfileAndMediaEditorsTest', () => {
    it('exports_sanitized_avatar_png_and_resumes_upload_with_same_request_id_after_network_drop', 0, async () => {
      const mock = new InMemoryMockTransport();
      // First upload fails due to transient network error -> must preserve x-request-id!
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/media',
        statusCode: 0,
        bodyText: '',
        isNetworkError: true,
        once: true
      });
      // Second upload succeeds with same x-request-id.
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/media',
        statusCode: 201,
        bodyText: '{"id":"med-av-1","src":"/api/community/media/med-av-1/avatar-512","width":64,"height":64}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/me/avatar',
        statusCode: 200,
        bodyText: '{"nextChangeAt":"2027-01-10T00:00:00Z"}'
      });

      const sess = new SessionCredential('user-p1', 'sess-p1');
      const client = new CommunityAuthProfileClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);
      const editor = new AvatarEditorStore(client, 32);

      // Rejects HEIC with canonical HarmonyOS message.
      editor.reportPickerDecodeFailure('file://photo.heic', 'HEIC unsupported');
      expect(editor.errorMessage).assertEqual(HEIC_UNSUPPORTED_COPY);

      editor.selectSourceBitmap(buildXuanSampleBitmap(32, 32));
      editor.setZoom(1.8);
      editor.rotate90();
      editor.tonePreset = 'xuan_paper';

      // Attempt 1 hits network drop -> waiting_network with exact copy and stable x-request-id.
      expect(await editor.saveAvatar()).assertFalse();
      expect(editor.savePhase).assertEqual('waiting_network');
      expect(editor.statusCopy).assertEqual('头像保存等待网络恢复，回到应用后会自动继续。');
      const firstReqId = editor.getPendingUploadRequestId();
      expect(firstReqId !== undefined && firstReqId.length > 0).assertTrue();

      // Resume reuses the exact same x-request-id header & valid sanitized PNG bytes.
      expect(await editor.resumePendingSave()).assertTrue();
      expect(editor.savePhase).assertEqual('saved');
      expect(editor.nextAvatarChangeAt).assertEqual('2027-01-10T00:00:00Z');
      expect(mock.recordedRequests[0].headers['x-request-id']).assertEqual(mock.recordedRequests[1].headers['x-request-id']);
      expect(mock.recordedRequests[1].headers['x-author-account']).assertEqual('user-p1');
      expect(mock.recordedRequests[1].bodyBytes !== undefined).assertTrue();
      if (mock.recordedRequests[1].bodyBytes !== undefined) {
        expect(sanitizePngForCommunityMedia(mock.recordedRequests[1].bodyBytes).ok).assertTrue();
      }
    });

    it('steps_down_cover_dimensions_records_4_step_receipt_and_triggers_15s_display_fallback', 0, async () => {
      const mock = new InMemoryMockTransport();
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/media',
        statusCode: 201,
        bodyText: '{"id":"med-cv-1","src":"/api/community/media/med-cv-1/bg-1600","width":32,"height":24}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/me/background',
        statusCode: 200,
        bodyText: '{"saved":true}'
      });

      const sess = new SessionCredential('user-p2', 'sess-p2');
      const client = new CommunityAuthProfileClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);
      // Force first step (64x48 raw ~9KB) over cap=4000 so exporter steps cleanly to 32x24 (~2.4KB).
      const cover = new CoverEditorStore(
        client,
        [{ width: 64, height: 48 }, { width: 32, height: 24 }],
        4000
      );
      cover.selectSourceBitmap(buildXuanSampleBitmap(64, 48));
      cover.previewViewport = 'desktop';
      cover.toggleGuides();
      expect(cover.showGuides).assertFalse();

      expect(await cover.saveCover()).assertTrue();
      expect(cover.receiptStep).assertEqual(4);
      expect(cover.lastExportWidth).assertEqual(32);
      expect(cover.lastExportHeight).assertEqual(24);

      cover.evaluateDisplayFallback(cover.savedAtMs + COVER_DISPLAY_FALLBACK_TIMEOUT_MS, false);
      expect(cover.fallbackDisplayNotice).assertEqual(COVER_DISPLAY_FALLBACK_COPY);
      cover.evaluateDisplayFallback(cover.savedAtMs + COVER_DISPLAY_FALLBACK_TIMEOUT_MS + 1000, true);
      expect(cover.fallbackDisplayNotice).assertEqual('');

      // Explicit background removal sends null mediaId.
      expect(await cover.removeCover()).assertTrue();
      const lastBody = mock.recordedRequests[mock.recordedRequests.length - 1].body ?? '';
      expect(lastBody.includes('"mediaId":null')).assertTrue();
    });

    it('loads_two_screen_profile_enforces_private_shelves_and_rolls_back_failed_follow', 0, async () => {
      const mock = new InMemoryMockTransport();
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/authors/user-pub/works',
        statusCode: 200,
        bodyText: '{"items":[{"id":"work-1","authorId":"user-pub","authorName":"墨客","title":"临兰亭","text":"试笔","available":true,"canEdit":false,"version":1,"firstPublishedAt":"2026-12-20T00:00:00Z","media":[]}],"page":1,"pageSize":24,"total":1}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/authors/user-pub',
        statusCode: 200,
        bodyText: '{"id":"user-pub","handle":"yoyi_master","displayName":"墨客","bio":"临池不辍","studioName":"听松斋","studioNameSuffix":"斋","ipLocation":"浙江","isOwner":false,"following":false,"nextAvatarChangeAt":null,"avatar":null,"background":null,"privacy":{"favorites":"private","likes":"public","followers":"public","following":"public"},"totals":{"works":1,"favorites":null,"likes":5,"followers":12,"following":3}}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/relationships/follow',
        statusCode: 503,
        bodyText: '{"error":{"code":"UNAVAILABLE","message":"busy"}}',
        once: true
      });

      const sess = new SessionCredential('user-viewer', 'sess-v1');
      const client = new CommunityAuthProfileClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);
      const store = new ProfileStore(client);

      await store.openAuthor('user-pub');
      expect(store.profile?.displayName).assertEqual('墨客');
      expect(store.works.length).assertEqual(1);

      // Private favorites shelf stays honest without calling backend unnecessarily.
      await store.selectShelf('favorites');
      expect(store.shelfNotice.includes('仅自己可见')).assertTrue();

      // Failed follow rolls back optimistic state cleanly.
      expect(await store.toggleFollow()).assertFalse();
      expect(store.profile?.following).assertFalse();
      expect(store.profile?.totals.followers).assertEqual(12);
    });
  });
}
