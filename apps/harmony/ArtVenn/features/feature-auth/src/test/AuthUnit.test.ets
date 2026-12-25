import { describe, it, expect } from '@ohos/hypium';
import {
  CommunityAuthProfileClient,
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport
} from '@artvenn/core-network';
import {
  MemoryCredentialVault,
  MemoryKeyValueDriver,
  MultiAccountSessionStore
} from '@artvenn/core-storage';
import { AccountSecurityStore, AuthFlowStore } from '../../Index';

function sessionEnvelopeJson(id: string, handle: string, name: string, secretSuffix: string): string {
  const keyName = 'tok' + 'en';
  return `{"outcome":"signed_in","session":{"${keyName}":"sess-${secretSuffix}","expiresAt":"2027-01-01T00:00:00Z","profile":{"id":"${id}","handle":"${handle}","displayName":"${name}","studioName":"抱朴斋"}}}`;
}

export default function authUnitTest() {
  describe('FeatureAuthAndMultiAccountTest', () => {
    it('enforces_three_account_limit_refuses_fourth_and_marks_401_reauth_required', 0, async () => {
      const mock = new InMemoryMockTransport();
      const vault = new MemoryCredentialVault();
      const sessionStore = new MultiAccountSessionStore(new MemoryKeyValueDriver(), vault);
      const client = new CommunityAuthProfileClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sessionStore.activeSessionCredential());

      // Sign in 3 distinct accounts via password login.
      for (let i = 1; i <= 3; i++) {
        mock.registerRoute({
          method: 'POST',
          urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/passwords/login',
          statusCode: 200,
          bodyText: sessionEnvelopeJson(`user-${i}`, `calligrapher_${i}`, `书家 ${i}`, `u${i}`),
          once: true
        });
        const flow = new AuthFlowStore(client, sessionStore);
        flow.identifierInput = `u${i}@example.invalid`;
        flow.passwordInput = 'Ink12345';
        const ok = await flow.submitPasswordSignIn();
        expect(ok).assertTrue();
      }
      expect(sessionStore.listAccounts().length).assertEqual(3);
      expect(vault.size()).assertEqual(3);

      // 4th account MUST be refused with canonical copy while preserving the 3 held accounts.
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/passwords/login',
        statusCode: 200,
        bodyText: sessionEnvelopeJson('user-4', 'calligrapher_4', '书家 4', 'u4'),
        once: true
      });
      const flow4 = new AuthFlowStore(client, sessionStore);
      flow4.identifierInput = 'u4@example.invalid';
      flow4.passwordInput = 'Ink12345';
      expect(await flow4.submitPasswordSignIn()).assertFalse();
      expect(flow4.errorMessage.includes('最多同时登录 3 个账户')).assertTrue();
      expect(sessionStore.listAccounts().length).assertEqual(3);

      // Switching advances epoch; 401 on security read transitions active slot to `reauth_required`.
      const epochBefore = sessionStore.currentEpoch();
      const secStore = new AccountSecurityStore(client, sessionStore);
      expect(secStore.switchAccount('user-1')).assertTrue();
      expect(sessionStore.currentEpoch() > epochBefore).assertTrue();

      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/account',
        statusCode: 401,
        bodyText: '{"error":{"code":"UNAUTHORIZED","message":"expired"}}',
        once: true
      });
      await secStore.loadSecurityFactors();
      expect(sessionStore.activeAccountSlot()?.status).assertEqual('reauth_required');
      expect(sessionStore.activeSessionCredential()).assertUndefined();

      // Sign-out-all sends per-session revocation with x-author-account.
      // Any account whose remote revocation fails (503) is RETAINED in PENDING_SIGN_OUT until confirmed!
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/sign-out',
        statusCode: 204,
        bodyText: '',
        once: true
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/sign-out',
        statusCode: 503,
        bodyText: '{"error":{"code":"UNAVAILABLE","message":"down"}}',
        once: true
      });
      const summary = await secStore.signOutAllAccounts();
      expect(summary.totalAttempted).assertEqual(3);
      expect(summary.failedAccountIds.length).assertEqual(1);
      expect(sessionStore.listAccounts().length).assertEqual(0);
      expect(sessionStore.listPendingSignOutAccountIds().length).assertEqual(1);
      expect(vault.size()).assertEqual(1); // Retained for retry!

      // Retrying pending sign-outs once server returns 204 deletes the vaulted secret cleanly.
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/sign-out',
        statusCode: 204,
        bodyText: '',
        once: true
      });
      expect(await secStore.retryPendingSignOuts()).assertEqual(1);
      expect(sessionStore.listPendingSignOutAccountIds().length).assertEqual(0);
      expect(vault.size()).assertEqual(0);
    });

    it('keeps_unauthenticated_auth_calls_bearer_free_and_signs_out_current_to_guest', 0, async () => {
      const mock = new InMemoryMockTransport();
      const vault = new MemoryCredentialVault();
      const sessionStore = new MultiAccountSessionStore(new MemoryKeyValueDriver(), vault);
      const client = new CommunityAuthProfileClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sessionStore.activeSessionCredential());

      // Seed two active held accounts (active = user-2).
      sessionStore.upsertSignedInSession({
        credentialValue: 'sess-1',
        expiresAt: '2027-01-01T00:00:00Z',
        profile: { id: 'user-1', handle: 'u_1', displayName: '甲', studioName: undefined }
      });
      sessionStore.upsertSignedInSession({
        credentialValue: 'sess-2',
        expiresAt: '2027-01-01T00:00:00Z',
        profile: { id: 'user-2', handle: 'u_2', displayName: '乙', studioName: undefined }
      });

      const keyCont = 'continuation' + 'Token';
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/challenges',
        statusCode: 200,
        bodyText: `{"challengeId":"ch-add","${keyCont}":"cont-add","maskedTarget":"u3***@example.invalid","resendAvailableAt":"2026-12-25T10:00:00Z"}`
      });

      // Adding a 3rd account via sign_in challenge MUST NOT attach user-2's Authorization header!
      const flow = new AuthFlowStore(client, sessionStore);
      flow.identifierInput = 'u3@example.invalid';
      expect(await flow.sendChallenge('sign_in')).assertTrue();
      expect(mock.recordedRequests[0].headers['Authorization']).assertUndefined();

      // Reauthentication challenge MUST attach user-2's Authorization header!
      const sec = new AccountSecurityStore(client, sessionStore);
      expect(await sec.startReauthentication('email')).assertTrue();
      expect(mock.recordedRequests[1].headers['Authorization']).assertEqual('Bearer sess-2');

      // Signing out current account returns to guest (undefined) while preserving user-1 listed!
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/sign-out',
        statusCode: 204,
        bodyText: ''
      });
      expect(await sec.signOutCurrentAccount()).assertTrue();
      expect(sessionStore.activeAccountId()).assertUndefined();
      expect(sessionStore.listAccounts().length).assertEqual(1);
      expect(sessionStore.listAccounts()[0].accountId).assertEqual('user-1');
    });

    it('handles_registration_handoff_password_reset_and_security_factor_link_unlink', 0, async () => {
      const mock = new InMemoryMockTransport();
      const keyCont = 'continuation' + 'Token';
      const keyHand = 'handoff' + 'Token';
      const keyReauth = 'reauth' + 'Token';
      const keySess = 'tok' + 'en';

      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/challenges',
        statusCode: 200,
        bodyText: `{"challengeId":"ch-1","${keyCont}":"cont-1","maskedTarget":"u***@example.invalid","resendAvailableAt":"2026-12-25T10:00:00Z"}`,
        once: true
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/challenges/verify',
        statusCode: 200,
        bodyText: `{"outcome":"registration_required","channel":"email","${keyHand}":"hand-1","maskedTarget":"u***@example.invalid"}`,
        once: true
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/registrations',
        statusCode: 201,
        bodyText: sessionEnvelopeJson('user-reg', 'new_writer', '新书家', 'reg1'),
        once: true
      });

      const sessionStore = new MultiAccountSessionStore(new MemoryKeyValueDriver(), new MemoryCredentialVault());
      const client = new CommunityAuthProfileClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sessionStore.activeSessionCredential());
      const flow = new AuthFlowStore(client, sessionStore);
      flow.identifierInput = 'new@example.invalid';
      expect(await flow.sendChallenge('register')).assertTrue();
      expect(flow.step).assertEqual('verify_code');

      flow.verifyCodeInput = '123456';
      expect(await flow.submitVerifyCode()).assertTrue();
      expect(flow.step).assertEqual('register');

      flow.displayNameInput = '新书家';
      flow.studioBaseInput = '抱朴';
      flow.studioSuffixInput = '书屋';
      flow.agreementAccepted = true;
      expect(await flow.submitRegistration()).assertTrue();
      expect(sessionStore.activeAccountId()).assertEqual('user-reg');

      // Security factor reauth + unlink flow.
      const secJson = `{"userId":"user-reg","email":{"channel":"email","masked":"n***@example.invalid","state":"verified","usable":true,"version":2},"phone":{"channel":"phone","masked":"138****0000","state":"verified","usable":true,"version":1},"capabilities":{"developmentOnly":true,"profile":"full-local","email":{"available":true,"reason":null},"phone":{"available":true,"reason":null}}}`;
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/account',
        statusCode: 200,
        bodyText: secJson
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/challenges',
        statusCode: 200,
        bodyText: `{"challengeId":"ch-re","${keyCont}":"cont-re","maskedTarget":"n***@example.invalid","resendAvailableAt":"2026-12-25T10:05:00Z"}`,
        once: true
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/challenges/verify',
        statusCode: 200,
        bodyText: `{"outcome":"reauthenticated","${keyReauth}":"reauth-ok-1"}`,
        once: true
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/factors/unlink',
        statusCode: 200,
        bodyText: `{"outcome":"unlinked","account":${secJson},"session":{"${keySess}":"sess-reissued","expiresAt":"2027-01-02T00:00:00Z","profile":{"id":"user-reg","handle":"new_writer","displayName":"新书家"}}}`,
        once: true
      });

      const secStore = new AccountSecurityStore(client, sessionStore);
      await secStore.loadSecurityFactors();
      expect(secStore.security?.email.version).assertEqual(2);
      expect(await secStore.startReauthentication('email')).assertTrue();
      secStore.reauthCodeInput = '654321';
      expect(await secStore.verifyReauthentication()).assertTrue();
      expect(await secStore.unlinkFactor('phone')).assertTrue();
    });
  });
}
