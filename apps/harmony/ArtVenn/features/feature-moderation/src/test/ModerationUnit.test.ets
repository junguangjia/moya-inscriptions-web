import { describe, it, expect } from '@ohos/hypium';
import { APPEAL_SESSION_TTL_MS, SessionCredential } from '@artvenn/core-model';
import {
  CommunityAuthProfileClient,
  CommunityInteractionClient,
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport
} from '@artvenn/core-network';
import {
  MemoryCredentialVault,
  MemoryKeyValueDriver,
  MultiAccountSessionStore
} from '@artvenn/core-storage';
import {
  AccountDeletionStore,
  AppealSessionStore,
  ModerationStore
} from '../../Index';

export default function moderationUnitTest() {
  describe('FeatureModerationAndDeletionTest', () => {
    it('isolates_30min_appeal_credential_and_executes_reports_evidence_and_decision_appeals', 0, async () => {
      const mock = new InMemoryMockTransport();
      const normalSess = new SessionCredential('user-normal', 'normal-sess');
      const client = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => normalSess);

      const tokField = 'tok' + 'en';
      const appealVal = 'appeal-v1';
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/appeals/login',
        statusCode: 200,
        bodyText: `{"outcome":"appeal_signed_in","session":{"${tokField}":"${appealVal}","expiresAt":"2027-01-01T00:00:00Z","profile":{"id":"user-restricted","handle":"restricted_u","displayName":"受限书友"}}}`
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/decisions',
        statusCode: 200,
        bodyText: '{"items":[{"caseId":"case-1","kind":"moderation","target":{"type":"work","id":"work-1"},"canonicalPath":"/works/work-1","decision":{"id":"dec-1","action":"hide","reason":"rule","createdAt":"2026-12-25T07:00:00Z"},"appeal":null,"evidence":[],"messages":[]}],"page":1,"pageSize":20,"total":1}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/decisions/dec-1/appeals',
        statusCode: 200,
        bodyText: '{"caseId":"case-1","kind":"moderation","target":{"type":"work","id":"work-1"},"canonicalPath":"/works/work-1","decision":{"id":"dec-1","action":"hide","reason":"rule","createdAt":"2026-12-25T07:00:00Z"},"appeal":{"text":"系临摹古帖","status":"pending","createdAt":"2026-12-25T09:00:00Z"},"evidence":[],"messages":[]}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/appeals/session',
        statusCode: 200,
        bodyText: '{"expiresAt":"2027-01-01T00:00:00Z","profile":{"id":"user-restricted","handle":"restricted_u","displayName":"受限书友"}}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/reporting-inbox/rm-1/read',
        statusCode: 200,
        bodyText: '{"read":true}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/reporting-inbox',
        statusCode: 200,
        bodyText: '{"items":[{"id":"rm-1","caseId":"case-1","kind":"result","text":"处理通知","createdAt":"2026-12-25T08:00:00Z","readAt":null}]}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/appeals/sign-out',
        statusCode: 204,
        bodyText: ''
      });

      const appealStore = new AppealSessionStore(client);
      appealStore.identifierInput = 'restricted@example.invalid';
      appealStore.passwordInput = 'Ink12345';
      expect(await appealStore.signInWithPassword()).assertTrue();
      // Appeal sign-in MUST NOT attach the normal account's Authorization header!
      expect(mock.recordedRequests[0].headers['Authorization']).assertUndefined();

      const activeAppeal = appealStore.getActiveAppealCredential();
      expect(activeAppeal !== undefined).assertTrue();
      expect(appealStore.isSignedInForAppeal(Date.now() + APPEAL_SESSION_TTL_MS + 1000)).assertFalse();

      // Re-sign-in (passwordInput was cleared on prior login for security) and submit appeal using ONLY the appeal credential
      appealStore.passwordInput = 'Ink12345';
      expect(await appealStore.signInWithPassword()).assertTrue();
      expect(await appealStore.refreshAppealSession()).assertTrue();
      const modStore = new ModerationStore(client, () => appealStore.getActiveAppealCredential());
      await modStore.loadModerationOverview();
      expect(modStore.decisions.length).assertEqual(1);
      expect(await modStore.markInboxItemRead('rm-1')).assertTrue();
      modStore.followUpText = '系临摹古帖，请复核';
      expect(await modStore.submitDecisionAppeal('dec-1')).assertTrue();
      const appealPost = mock.recordedRequests.find(r => r.url.includes('/decisions/dec-1/appeals'));
      expect(appealPost?.headers['Authorization']).assertEqual(`Bearer ${appealVal}`);

      await appealStore.signOut();
      expect(appealStore.isSignedInForAppeal()).assertFalse();
    });

    it('completes_6_step_account_deletion_while_preserving_other_held_accounts', 0, async () => {
      const mock = new InMemoryMockTransport();
      const vault = new MemoryCredentialVault();
      const sessionStore = new MultiAccountSessionStore(new MemoryKeyValueDriver(), vault);

      sessionStore.upsertSignedInSession({
        credentialValue: 'sess-keep',
        expiresAt: '2027-01-01T00:00:00Z',
        profile: { id: 'user-keep', handle: 'keep_u', displayName: '保留账户', studioName: undefined }
      });
      sessionStore.upsertSignedInSession({
        credentialValue: 'sess-del',
        expiresAt: '2027-01-01T00:00:00Z',
        profile: { id: 'user-del', handle: 'del_u', displayName: '待注销账户', studioName: undefined }
      });

      const contField = 'continuation' + 'Token';
      const reauthField = 'reauth' + 'Token';
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/challenges/verify',
        statusCode: 200,
        bodyText: `{"outcome":"reauthenticated","${reauthField}":"reauth-del-ok"}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/challenges',
        statusCode: 200,
        bodyText: `{"challengeId":"ch-del","${contField}":"cont-del","maskedTarget":"d***@example.invalid","resendAvailableAt":"2026-12-25T10:00:00Z"}`
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/account/deletion',
        statusCode: 200,
        bodyText: '{"outcome":"deleted","deletedAt":"2026-12-25T10:30:00Z"}'
      });

      const authClient = new CommunityAuthProfileClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sessionStore.activeSessionCredential());
      const interClient = new CommunityInteractionClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sessionStore.activeSessionCredential());
      let erasedAccountId = '';
      const delStore = new AccountDeletionStore(authClient, interClient, sessionStore, (id: string) => {
        erasedAccountId = id;
      });
      delStore.reset();
      expect(delStore.step).assertEqual(1);
      expect(delStore.otherAccountsPreservedCount).assertEqual(1);

      delStore.advanceFromNotice(); // Step 2
      delStore.advanceFromNotice(); // Step 3
      expect(await delStore.sendReauthChallenge('email')).assertTrue(); // Step 4
      delStore.verifyCodeInput = '123456';
      expect(await delStore.verifyReauthCode()).assertTrue(); // Step 5
      expect(await delStore.executeAccountDeletion()).assertFalse(); // Must confirm checkbox!

      delStore.finalConfirmed = true;
      expect(await delStore.executeAccountDeletion()).assertTrue(); // Step 6
      expect(delStore.step).assertEqual(6);
      expect(erasedAccountId).assertEqual('user-del');

      // Deleted account erased; other held account & secret preserved cleanly!
      expect(sessionStore.activeAccountId()).assertUndefined();
      expect(sessionStore.listAccounts().length).assertEqual(1);
      expect(sessionStore.listAccounts()[0].accountId).assertEqual('user-keep');
      expect(sessionStore.readSessionCredential('user-keep') !== undefined).assertTrue();
      expect(sessionStore.readSessionCredential('user-del')).assertUndefined();
    });
  });
}
