import { describe, it, expect } from '@ohos/hypium';
import {
  ArticleApprovalCandidate,
  SessionCredential,
  X_AUTHOR_ACCOUNT_HEADER,
  parseAppDeepLink
} from '@artvenn/core-model';
import {
  ArticleAuthoringClient,
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport
} from '@artvenn/core-network';
import {
  ArticleDraftCryptoStore,
  MemoryKeyValueDriver,
  TestDraftCipherDriver
} from '@artvenn/core-storage';
import { HARMONY_LIGHT_PALETTE } from '@artvenn/design-system';
import {
  ArticleAuthoringStore,
  AgentOAuthStore,
  RawRichSpanReadback,
  blockContentToRichSpans,
  resolveArticleHighlightHex,
  resolveArticleTextColorHex,
  richSpanReadbacksToBlockContent
} from '../../Index';

const ACCT_A = 'user-11111111111111111111111111111111';
const ACCT_B = 'user-22222222222222222222222222222222';
const ART_ID = 'article-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
const CONN_ID = 'article-connection-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb';
const MEDIA_ID = 'media-item-cccccccccccccccccccccccccccccccc';
const FP_V1 = '1111111111111111111111111111111111111111111111111111111111111111';
const FP_V2 = '2222222222222222222222222222222222222222222222222222222222222222';
const TICKET_32 = 'ticket_abcdefghijklmnopqrstuvwxyz123456';

function sampleDraftJson(version: number, status: string, title: string, fp: string): string {
  return `{"id":"${ART_ID}","ownerId":"${ACCT_A}","version":${version},"title":"${title}","coverRefId":null,"document":{"format":"blocknote","version":1,"blocks":[{"id":"start","type":"paragraph","props":{},"content":[{"type":"text","text":"初拓考释","styles":{}}],"children":[]}],"references":{},"galleries":{}},"status":"${status}","publicVersion":${status === 'published' ? version : 'null'},"updatedAt":"2026-12-25T10:00:00Z","fingerprint":"${fp}"}`;
}

export default function articleEditorUnitTest(): void {
  describe('FeatureArticleEditorUnit', () => {
    it('exercises all 11 article authoring APIs with Bearer + x-author-account, 20-step undo, conflict recovery & HUKS encryption', 0, async () => {
      const transport = new InMemoryMockTransport();
      const base = DEFAULT_DEV_NETWORK_CONFIG.backendOrigin;

      // Register specific subpaths BEFORE shorter prefixes
      transport.registerRoute({
        method: 'GET',
        urlPrefix: `${base}/v1/community/article-authoring/media`,
        statusCode: 200,
        bodyText: `{"items":[{"id":"${MEDIA_ID}","kind":"static","qualityMode":"standard","state":"ready","failureCode":null,"components":[],"presentation":{"width":1200,"height":900},"media":{"thumbSrc":"/media/stone_thumb.jpg","displaySrc":"/media/stone.jpg"}}],"nextCursor":null}`
      });
      transport.registerRoute({
        method: 'POST',
        urlPrefix: `${base}/v1/community/article-authoring/${ART_ID}/blocks`,
        statusCode: 200,
        bodyText: sampleDraftJson(3, 'draft', '石门颂校记', FP_V2)
      });
      transport.registerRoute({
        method: 'POST',
        urlPrefix: `${base}/v1/community/article-authoring/${ART_ID}/validate`,
        statusCode: 200,
        bodyText: `{"id":"${ART_ID}","version":3,"fingerprint":"${FP_V2}","valid":true,"issues":[]}`
      });
      transport.registerRoute({
        method: 'POST',
        urlPrefix: `${base}/v1/community/article-authoring/${ART_ID}/preview`,
        statusCode: 200,
        bodyText: `{"draft":${sampleDraftJson(3, 'draft', '石门颂校记', FP_V2)},"validation":{"id":"${ART_ID}","version":3,"fingerprint":"${FP_V2}","valid":true,"issues":[]}}`
      });
      transport.registerRoute({
        method: 'POST',
        urlPrefix: `${base}/v1/community/article-authoring/${ART_ID}/publish`,
        statusCode: 200,
        bodyText: `{"requestId":"00000000-0000-4000-8000-000000000001","status":"published","draft":${sampleDraftJson(4, 'published', '石门颂校记', FP_V2)}}`
      });
      transport.registerRoute({
        method: 'POST',
        urlPrefix: `${base}/v1/community/article-authoring/${ART_ID}/withdraw`,
        statusCode: 200,
        bodyText: sampleDraftJson(5, 'withdrawn', '石门颂校记', FP_V2)
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: `${base}/v1/community/article-authoring/${ART_ID}`,
        statusCode: 200,
        bodyText: sampleDraftJson(2, 'draft', '石门颂云端新版', FP_V2)
      });
      // First PUT returns 409 conflict (once: true), second PUT succeeds with v3
      transport.registerRoute({
        method: 'PUT',
        urlPrefix: `${base}/v1/community/article-authoring/${ART_ID}`,
        statusCode: 409,
        bodyText: '{"error":{"code":"article_changed","message":"Draft version conflict"}}',
        once: true
      });
      transport.registerRoute({
        method: 'PUT',
        urlPrefix: `${base}/v1/community/article-authoring/${ART_ID}`,
        statusCode: 200,
        bodyText: sampleDraftJson(3, 'draft', '石门颂校记', FP_V2)
      });
      transport.registerRoute({
        method: 'DELETE',
        urlPrefix: `${base}/v1/community/article-authoring/${ART_ID}`,
        statusCode: 200,
        bodyText: `{"id":"${ART_ID}","deleted":true,"publicVersion":null}`
      });
      transport.registerRoute({
        method: 'POST',
        urlPrefix: `${base}/v1/community/article-authoring`,
        statusCode: 201,
        bodyText: sampleDraftJson(1, 'draft', '石门颂校记', FP_V1)
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: `${base}/v1/community/article-authoring`,
        statusCode: 200,
        bodyText: `{"items":[{"id":"${ART_ID}","ownerId":"${ACCT_A}","version":1,"title":"石门颂校记","coverRefId":null,"status":"draft","publicVersion":null,"updatedAt":"2026-12-25T10:00:00Z","fingerprint":"${FP_V1}"}],"nextCursor":null}`
      });

      const session = new SessionCredential(ACCT_A, 'unit-session-value-h6-alpha');
      const client = new ArticleAuthoringClient(DEFAULT_DEV_NETWORK_CONFIG, transport, () => session);
      const kv = new MemoryKeyValueDriver();
      const cipher = new TestDraftCipherDriver();
      const cryptoStore = new ArticleDraftCryptoStore(kv, cipher);
      const store = new ArticleAuthoringStore(client, cryptoStore);

      await store.openNewDraft(ACCT_A);
      store.setTitle('石门颂校记');
      store.updateBlockText('start', '汉建和二年刻于褒斜道。');
      expect(store.undoDepth).assertEqual(2);
      expect(store.undo()).assertTrue();
      expect(store.redo()).assertTrue();

      // HUKS/cipher encrypted local persistence + strict account isolation
      const encSaved = await store.persistLocalEncryptedDraft(1700000000000);
      expect(encSaved).assertTrue();
      const rawStored = kv.getString(`artvenn.article.enc_draft_v1.${ACCT_A}.new_draft`) ?? '';
      expect(rawStored.startsWith('testenc:v1:')).assertTrue();
      expect(rawStored.indexOf('石门颂校记')).assertEqual(-1);
      const crossAccount = await cryptoStore.loadEncryptedDraft(ACCT_B, 'new_draft');
      expect(crossAccount === undefined).assertTrue();

      // Ready media + cover + image insert + resize/crop
      await store.loadReadyMedia(true);
      expect(store.readyMedia.length).assertEqual(1);
      store.setCoverFromMediaItem(store.readyMedia[0]);
      store.insertManagedMediaItem(store.readyMedia[0], '褒斜道拓片');
      let imgBlockId = '';
      for (let i = 0; i < store.flattenedBlocks.length; i++) {
        if (store.flattenedBlocks[i].block.type === 'managedImage') {
          imgBlockId = store.flattenedBlocks[i].block.id;
          break;
        }
      }
      expect(imgBlockId.length > 0).assertTrue();
      store.updateImageBlockFrame(imgBlockId, {
        displayWidth: 0.7,
        cropX: 0.1,
        cropY: 0.1,
        cropWidth: 0.8,
        cropHeight: 0.8
      });

      // 1. Create cloud draft (POST)
      expect(await store.saveToCloud()).assertTrue();
      expect(store.articleId).assertEqual(ART_ID);
      expect(store.version).assertEqual(1);

      // 2. Save cloud draft -> 409 conflict triggers encrypted local backup, then reload resolves
      store.setTitle('石门颂改稿');
      expect(await store.saveToCloud()).assertFalse();
      expect(store.conflictDetected).assertTrue();
      expect(store.localEncryptedSaved).assertTrue();
      expect(await store.reloadCloudDraftDiscardingConflict()).assertTrue();
      expect(store.conflictDetected).assertFalse();
      expect(store.version).assertEqual(2);

      // 3. Save cloud draft succeeds (PUT -> v3) & block edit (POST /blocks)
      store.setTitle('石门颂校记');
      expect(await store.saveToCloud()).assertTrue();
      expect(await store.applyRemoteBlockEdits([{
        type: 'insert',
        afterBlockId: 'start',
        block: { id: 'div_1', type: 'divider', props: {}, children: [] }
      }])).assertTrue();

      // 4. Validate + Preview + Publish + Withdraw + Delete
      expect(await store.runValidateAndPreview()).assertTrue();
      expect(store.lastValidation?.valid).assertTrue();
      expect(await store.publishCurrentCandidate()).assertTrue();
      expect(store.status).assertEqual('published');
      expect(await store.withdrawCurrentArticle()).assertTrue();
      expect(store.status).assertEqual('withdrawn');
      expect(await store.deleteCurrentDraft()).assertTrue();

      // Verify every single request carried Authorization: Bearer + x-author-account
      expect(transport.recordedRequests.length >= 11).assertTrue();
      for (let i = 0; i < transport.recordedRequests.length; i++) {
        const req = transport.recordedRequests[i];
        expect((req.headers['Authorization'] ?? '').startsWith('Bearer ')).assertTrue();
        expect(req.headers[X_AUTHOR_ACCOUNT_HEADER]).assertEqual(ACCT_A);
      }

      // Sign-out / account deletion destroys local encrypted drafts & key
      await cryptoStore.saveEncryptedDraft({
        accountId: ACCT_A,
        draftKey: 'temp_unsaved',
        articleId: null,
        baseVersion: 0,
        title: '临时',
        coverRefId: null,
        document: store.document,
        savedAtMs: 1700000001000
      });
      await cryptoStore.clearAccountDrafts(ACCT_A);
      expect(await cryptoStore.loadEncryptedDraft(ACCT_A, 'temp_unsaved') === undefined).assertTrue();
    });

    it('exercises all 7 Agent OAuth APIs, origin-locked ArkWeb guard, fail-closed guest mode & deep links', 0, async () => {
      const transport = new InMemoryMockTransport();
      const base = DEFAULT_DEV_NETWORK_CONFIG.backendOrigin;
      const web = DEFAULT_DEV_NETWORK_CONFIG.webOrigin;

      transport.registerRoute({
        method: 'GET',
        urlPrefix: `${base}/v1/community/article-authoring/connections`,
        statusCode: 200,
        bodyText: `{"items":[{"id":"${CONN_ID}","ownerId":"${ACCT_A}","clientId":"https://agent.example/client.json","environment":"development","issuer":"${base}","resource":"${base}/mcp","scopes":["artvenn:article:draft","artvenn:article:publish"],"generation":1,"status":"authorized","consentedAt":"2026-12-25T10:00:00Z","revokedAt":null}]}`
      });
      transport.registerRoute({
        method: 'POST',
        urlPrefix: `${base}/v1/community/article-authoring/connections/${CONN_ID}/revoke`,
        statusCode: 204,
        bodyText: ''
      });
      transport.registerRoute({
        method: 'POST',
        urlPrefix: `${base}/v1/community/article-authoring/consents/uid-42/approve`,
        statusCode: 200,
        bodyText: `{"decision":"approve","resumeUrl":"${web}/oauth/resume?uid=uid-42"}`
      });
      transport.registerRoute({
        method: 'POST',
        urlPrefix: `${base}/v1/community/article-authoring/consents/uid-42/deny`,
        statusCode: 200,
        bodyText: `{"decision":"deny","resumeUrl":"${web}/oauth/resume?uid=uid-42&denied=1"}`
      });
      transport.registerRoute({
        method: 'GET',
        urlPrefix: `${base}/v1/community/article-authoring/consents/uid-42`,
        statusCode: 200,
        bodyText: `{"interactionUid":"uid-42","clientId":"https://agent.example/client.json","clientLabel":"金石协作助手","redirectUris":["https://agent.example/cb"],"resource":"${base}/mcp","scopes":["artvenn:article:draft","artvenn:article:publish"],"expiresAt":"2026-12-25T11:00:00Z","consentTicket":"${TICKET_32}"}`
      });
      transport.registerRoute({
        method: 'POST',
        urlPrefix: `${base}/v1/community/article-authoring/approvals/review`,
        statusCode: 200,
        bodyText: `{"preview":{"draft":${sampleDraftJson(2, 'draft', '协作草稿', FP_V2)},"validation":{"id":"${ART_ID}","version":2,"fingerprint":"${FP_V2}","valid":true,"issues":[]}},"connection":{"id":"${CONN_ID}","ownerId":"${ACCT_A}","clientId":"https://agent.example/client.json","environment":"development","issuer":"${base}","resource":"${base}/mcp","scopes":["artvenn:article:draft"],"generation":1,"status":"authorized","consentedAt":"2026-12-25T10:00:00Z","revokedAt":null},"publishedVersion":null,"changes":{"titleChanged":true,"coverChanged":false,"referencesChanged":false,"galleriesChanged":false,"addedBlocks":1,"removedBlocks":0,"changedBlocks":1},"reviewTicket":"${TICKET_32}"}`
      });
      transport.registerRoute({
        method: 'POST',
        urlPrefix: `${base}/v1/community/article-authoring/approvals`,
        statusCode: 201,
        bodyText: `{"id":"article-approval-dddddddddddddddddddddddddddddddd","connectionId":"${CONN_ID}","articleId":"${ART_ID}","expectedVersion":2,"fingerprint":"${FP_V2}","generation":1,"expiresAt":"2026-12-25T11:30:00Z","consumedAt":null}`
      });

      // Fail-closed guest client refuses all authoring/OAuth calls
      const guestClient = new ArticleAuthoringClient(DEFAULT_DEV_NETWORK_CONFIG, transport, () => undefined);
      const guestList = await guestClient.listOwnedArticleDrafts();
      expect(guestList.ok).assertFalse();
      expect(guestList.statusCode).assertEqual(401);

      const session = new SessionCredential(ACCT_A, 'unit-session-value-h6-beta');
      const client = new ArticleAuthoringClient(DEFAULT_DEV_NETWORK_CONFIG, transport, () => session);
      const oauth = new AgentOAuthStore(client, [base, web]);

      // Connections list + revoke (204)
      await oauth.loadConnections();
      expect(oauth.connections.length).assertEqual(1);
      expect(await oauth.revokeConnection(oauth.connections[0])).assertTrue();

      // Consent review + explicit publish-scope opt-in + exact scope preservation on approve & deny + origin-locked ArkWeb
      expect(await oauth.openConsentReview('uid-42')).assertTrue();
      expect(oauth.consentReview?.clientLabel).assertEqual('金石协作助手');
      expect(oauth.requiresPublishConfirmation()).assertTrue();
      expect(oauth.publishScopeConfirmed).assertFalse();
      expect(oauth.canSubmitApprove()).assertFalse();
      // Approve must fail until publish scope is explicitly confirmed
      expect(await oauth.submitConsentDecision(true)).assertFalse();

      // Explicit opt-in enables approve and sends exact requested scopes verbatim
      oauth.publishScopeConfirmed = true;
      expect(oauth.canSubmitApprove()).assertTrue();
      expect(await oauth.submitConsentDecision(true)).assertTrue();
      const approveReq = transport.recordedRequests[transport.recordedRequests.length - 1];
      expect((approveReq.body ?? '').indexOf('"artvenn:article:publish"') >= 0).assertTrue();
      expect(oauth.consentReview === undefined).assertTrue();
      expect(oauth.ephemeralResumeUrl.indexOf('/oauth/resume') >= 0).assertTrue();
      expect(oauth.isAllowedEphemeralNavigation(`${web}/oauth/resume?uid=uid-42`)).assertTrue();
      expect(oauth.isAllowedEphemeralNavigation('https://agent.example/cb?code=123')).assertTrue();
      expect(oauth.isAllowedEphemeralNavigation('https://evil.invalid/steal')).assertFalse();
      expect(oauth.isAllowedEphemeralNavigation('javascript:alert(1)')).assertFalse();
      oauth.closeEphemeralWeb();
      expect(oauth.ephemeralResumeUrl).assertEqual('');

      // Re-open consent review and deny WITHOUT toggling publishScopeConfirmed: must still send exact scopes verbatim!
      expect(await oauth.openConsentReview('uid-42')).assertTrue();
      expect(oauth.publishScopeConfirmed).assertFalse();
      expect(await oauth.submitConsentDecision(false)).assertTrue();
      const denyReq = transport.recordedRequests[transport.recordedRequests.length - 1];
      expect((denyReq.body ?? '').indexOf('"artvenn:article:publish"') >= 0).assertTrue();

      // Candidate approval deep link (real singular path & query keys: connection, article, version, fingerprint)
      const approvalLink = parseAppDeepLink(
        `${web}/article-authoring/approval?connection=${CONN_ID}&article=${ART_ID}&version=2&fingerprint=${FP_V2}`
      );
      expect(approvalLink.kind).assertEqual('article_agent_approval');
      const candidate: ArticleApprovalCandidate = approvalLink.approvalCandidate!;
      expect(await oauth.openCandidateApprovalReview(candidate)).assertTrue();
      expect(await oauth.approveActiveCandidate()).assertTrue();
      expect(oauth.approvalResult?.expectedVersion).assertEqual(2);

      // Consent deep link shape (real singular path /article-authoring/consent/<uid>)
      const consentLink = parseAppDeepLink(`${web}/article-authoring/consent/uid-42`);
      expect(consentLink.kind).assertEqual('article_agent_consent');
      expect(consentLink.targetId).assertEqual('uid-42');
      // Plural non-contract paths must not falsely match
      expect(parseAppDeepLink(`${web}/article-authoring/consents/uid-42`).kind).assertEqual('unknown');

      // Verify all OAuth requests also carried Authorization: Bearer + x-author-account
      expect(transport.recordedRequests.length >= 7).assertTrue();
      for (let i = 0; i < transport.recordedRequests.length; i++) {
        const req = transport.recordedRequests[i];
        expect((req.headers['Authorization'] ?? '').startsWith('Bearer ')).assertTrue();
        expect(req.headers[X_AUTHOR_ACCOUNT_HEADER]).assertEqual(ACCT_A);
      }
    });

    it('round_trips_rich_editor_spans_handles_enter_backspace_markdown_and_catalog_summary_cards', 0, async () => {
      const transport = new InMemoryMockTransport();
      const session = new SessionCredential(ACCT_A, 'unit-session-value-r14');
      const client = new ArticleAuthoringClient(DEFAULT_DEV_NETWORK_CONFIG, transport, () => session);
      const kv = new MemoryKeyValueDriver();
      const cryptoStore = new ArticleDraftCryptoStore(kv, new TestDraftCipherDriver());
      const store = new ArticleAuthoringStore(client, cryptoStore);

      await store.openNewDraft(ACCT_A);
      store.updateBlockText('start', '汉隶石门颂笔法考');
      expect(store.applyStyleToSelectionRange('start', 2, 5, { bold: true, textColor: 'red', backgroundColor: 'brown' })).assertTrue();
      expect(store.applyLinkToSelectionRange('start', 5, 8, 'https://artvenn.example/shimen')).assertTrue();

      // Round-trip BlockNote inline runs -> RichEditor span descriptors -> raw readbacks -> BlockNote inline runs
      const blk = store.findBlockById('start')!;
      const descriptors = blockContentToRichSpans(blk.content);
      expect(descriptors.length).assertEqual(3);
      const simulatedReadbacks: RawRichSpanReadback[] = [];
      for (let i = 0; i < descriptors.length; i++) {
        const d = descriptors[i];
        simulatedReadbacks.push({
          value: d.text,
          fontWeight: d.bold ? 700 : 400,
          isItalic: d.italic,
          isUnderlined: d.underline || d.href !== undefined,
          fontColorHex: resolveArticleTextColorHex(d.href !== undefined && d.textColor === 'default' ? 'red' : d.textColor, HARMONY_LIGHT_PALETTE, false),
          bgColorHex: resolveArticleHighlightHex(d.backgroundColor, HARMONY_LIGHT_PALETTE, false),
          url: d.href ?? ''
        });
      }
      const restored = richSpanReadbacksToBlockContent(simulatedReadbacks, HARMONY_LIGHT_PALETTE, false);
      expect(restored.length).assertEqual(3);
      expect(restored[1].type).assertEqual('text');
      if (restored[1].type === 'text') {
        expect(restored[1].styles.bold).assertTrue();
        expect(restored[1].styles.textColor).assertEqual('red');
        expect(restored[1].styles.backgroundColor).assertEqual('brown');
      }
      expect(restored[2].type).assertEqual('link');
      if (restored[2].type === 'link') {
        expect(restored[2].href).assertEqual('https://artvenn.example/shimen');
      }

      // Enter split + Backspace merge + Markdown shortcut
      const secondId = store.handleEnterKeyInBlock('start', 5);
      expect(store.flattenedBlocks.length).assertEqual(2);
      expect(store.focusTargetBlockId).assertEqual(secondId);
      expect(store.handleBackspaceAtStartOfBlock(secondId)).assertTrue();
      expect(store.flattenedBlocks.length).assertEqual(1);

      const thirdId = store.handleEnterKeyInBlock('start', 8);
      expect(store.tryApplyMarkdownShortcut(thirdId, '## 用笔分析')).assertTrue();
      expect(store.findBlockById(thirdId)?.type).assertEqual('heading');
      expect(store.findBlockById(thirdId)?.props.level).assertEqual(2);

      // Catalog summary card caching displays real inscription title & metadata
      expect(store.insertCatalogReferenceWithSummary({
        id: 'cat-shimen-1',
        kind: 'inscription',
        title: '石门颂',
        aliases: [],
        contributors: [],
        periodLabel: '东汉',
        province: '陕西',
        scriptStyle: '隶书',
        summary: undefined,
        excerpt: undefined,
        excerptSource: undefined,
        representativeMedia: undefined
      })).assertTrue();
      expect(store.resolveCatalogDisplayTitle('cat-shimen-1')).assertEqual('石门颂');
      expect(store.resolveCatalogDisplayMeta('cat-shimen-1')).assertEqual('东汉 · 隶书 · 陕西');
    });
  });
}
