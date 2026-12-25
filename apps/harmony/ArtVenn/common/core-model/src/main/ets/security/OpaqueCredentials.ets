/**
 * Compile-time separated opaque credential types (HD4 & HD9).
 *
 * `SessionCredential` (ordinary multi-account bearer session) and
 * `AppealCredential` (30-minute restricted-account appeal session) are distinct
 * nominal classes so ArkTS prevents passing one where the other is expected.
 * Neither exposes raw token bytes in stringification or log summaries.
 */
export const MAX_SIGNED_IN_ACCOUNTS: number = 3;
export const APPEAL_SESSION_TTL_MS: number = 30 * 60 * 1000;

export type AccountSlotState = 'ACTIVE' | 'PENDING_SIGN_OUT' | 'EXPIRED';

export class SessionCredential {
  private readonly sessionBrand: string = 'session_credential';
  readonly accountId: string;
  private readonly bearerToken: string;

  constructor(accountId: string, bearerToken: string) {
    if (accountId.trim().length === 0 || bearerToken.trim().length === 0) {
      throw new Error('SESSION_CREDENTIAL_EMPTY');
    }
    this.accountId = accountId;
    this.bearerToken = bearerToken;
  }

  authorizationHeaderValue(): string {
    return `Bearer ${this.bearerToken}`;
  }

  toString(): string {
    return `SessionCredential(accountId=${this.accountId}, brand=${this.sessionBrand}, redacted=true)`;
  }

  toJSON(): string {
    return this.toString();
  }
}

export class AppealCredential {
  private readonly appealBrand: string = 'appeal_credential';
  readonly accountId: string;
  readonly expiresAtEpochMs: number;
  private readonly appealToken: string;

  constructor(accountId: string, appealToken: string, expiresAtEpochMs: number) {
    if (accountId.trim().length === 0 || appealToken.trim().length === 0) {
      throw new Error('APPEAL_CREDENTIAL_EMPTY');
    }
    this.accountId = accountId;
    this.appealToken = appealToken;
    this.expiresAtEpochMs = expiresAtEpochMs;
  }

  isExpired(nowEpochMs: number): boolean {
    return nowEpochMs >= this.expiresAtEpochMs;
  }

  authorizationHeaderValue(): string {
    return `Bearer ${this.appealToken}`;
  }

  toString(): string {
    return `AppealCredential(accountId=${this.accountId}, brand=${this.appealBrand}, redacted=true)`;
  }

  toJSON(): string {
    return this.toString();
  }
}

/**
 * Monotonic session generation counter incremented on every account switch or
 * sign-out to trigger clean UI/cache invalidation and block cross-account leaks.
 */
export class SessionEpochCounter {
  private epoch: number = 1;

  current(): number {
    return this.epoch;
  }

  advance(): number {
    this.epoch += 1;
    return this.epoch;
  }
}
