import {
  AccountSessionSlot,
  AuthSessionPayload,
  MAX_SIGNED_IN_ACCOUNTS,
  SessionCredential,
  SessionEpochCounter
} from '@artvenn/core-model';
import { KeyValueDriver } from '../storage/KeyValueDriver';

/**
 * Hardware-backed credential vault seam (`@kit.AssetStoreKit` in production
 * `entry` runtime; `MemoryCredentialVault` in Hypium unit tests).
 * Opaque session secrets NEVER enter plain Preferences or JSON logs.
 */
export interface SecureCredentialVault {
  saveSecret(alias: string, secretValue: string): boolean;
  readSecret(alias: string): string | undefined;
  deleteSecret(alias: string): void;
}

export class MemoryCredentialVault implements SecureCredentialVault {
  private readonly store: Map<string, string> = new Map<string, string>();

  saveSecret(alias: string, secretValue: string): boolean {
    this.store.set(alias, secretValue);
    return true;
  }

  readSecret(alias: string): string | undefined {
    return this.store.get(alias);
  }

  deleteSecret(alias: string): void {
    this.store.delete(alias);
  }

  size(): number {
    return this.store.size;
  }
}

export interface AddAccountOutcome {
  readonly ok: boolean;
  readonly reason: 'added' | 'updated' | 'limit_reached' | 'vault_error';
  readonly message: string;
}

const KEY_ACCOUNT_SLOTS: string = 'artvenn.auth.account_slots_v1';
const KEY_ACTIVE_ACCOUNT_ID: string = 'artvenn.auth.active_account_id_v1';
const VAULT_PREFIX: string = 'artvenn_acct_sess_';

/**
 * Multi-account session manager (HM07):
 * - Holds at most 3 simultaneous accounts on device (`MAX_SIGNED_IN_ACCOUNTS = 3`).
 * - Refuses a 4th account with canonical copy.
 * - Stores opaque bearer credentials strictly in `SecureCredentialVault`
 *   (backed by `@kit.AssetStoreKit` hardware encryption on HarmonyOS).
 * - Advances `SessionEpochCounter` on every switch, sign-out, or account change
 *   so stale in-flight requests and caches from prior accounts are discarded.
 */
export class MultiAccountSessionStore {
  private readonly prefsDriver: KeyValueDriver;
  private readonly vault: SecureCredentialVault;
  private readonly epoch: SessionEpochCounter = new SessionEpochCounter();

  constructor(prefsDriver: KeyValueDriver, vault: SecureCredentialVault) {
    this.prefsDriver = prefsDriver;
    this.vault = vault;
  }

  currentEpoch(): number {
    return this.epoch.current();
  }

  listAccounts(): AccountSessionSlot[] {
    const raw = this.prefsDriver.getString(KEY_ACCOUNT_SLOTS);
    if (raw === undefined || raw.length === 0) {
      return [];
    }
    try {
      const parsed = JSON.parse(raw) as Object;
      if (!Array.isArray(parsed)) {
        return [];
      }
      const out: AccountSessionSlot[] = [];
      for (let i = 0; i < parsed.length && out.length < MAX_SIGNED_IN_ACCOUNTS; i++) {
        const rec = parsed[i] as Record<string, Object>;
        if (rec === null || typeof rec !== 'object') {
          continue;
        }
        const accountId = rec['accountId'];
        const handle = rec['handle'];
        const displayName = rec['displayName'];
        const expiresAt = rec['expiresAt'];
        const status = rec['status'];
        if (
          typeof accountId === 'string' && accountId.length > 0 &&
          typeof handle === 'string' &&
          typeof displayName === 'string' &&
          typeof expiresAt === 'string'
        ) {
          out.push({
            accountId,
            handle,
            displayName,
            studioName: typeof rec['studioName'] === 'string' ? rec['studioName'] : undefined,
            expiresAt,
            status: status === 'reauth_required' ? 'reauth_required' : 'active'
          });
        }
      }
      return out;
    } catch {
      return [];
    }
  }

  private persistAccounts(slots: AccountSessionSlot[]): void {
    this.prefsDriver.putString(KEY_ACCOUNT_SLOTS, JSON.stringify(slots));
  }

  activeAccountId(): string | undefined {
    const id = this.prefsDriver.getString(KEY_ACTIVE_ACCOUNT_ID);
    if (id === undefined || id.length === 0) {
      return undefined;
    }
    const slots = this.listAccounts();
    for (let i = 0; i < slots.length; i++) {
      if (slots[i].accountId === id) {
        return id;
      }
    }
    return undefined;
  }

  activeAccountSlot(): AccountSessionSlot | undefined {
    const id = this.activeAccountId();
    if (id === undefined) {
      return undefined;
    }
    const slots = this.listAccounts();
    for (let i = 0; i < slots.length; i++) {
      if (slots[i].accountId === id) {
        return slots[i];
      }
    }
    return undefined;
  }

  /** Returns opaque `SessionCredential` wrapper (redacts `toString`/`JSON.stringify`). */
  readSessionCredential(accountId: string): SessionCredential | undefined {
    const secret = this.vault.readSecret(`${VAULT_PREFIX}${accountId}`);
    if (secret === undefined || secret.length === 0) {
      return undefined;
    }
    return new SessionCredential(accountId, secret);
  }

  activeSessionCredential(): SessionCredential | undefined {
    const slot = this.activeAccountSlot();
    if (slot === undefined || slot.status === 'reauth_required') {
      return undefined;
    }
    return this.readSessionCredential(slot.accountId);
  }

  upsertSignedInSession(payload: AuthSessionPayload): AddAccountOutcome {
    const slots = this.listAccounts();
    const targetId = payload.profile.id;
    let existingIdx = -1;
    for (let i = 0; i < slots.length; i++) {
      if (slots[i].accountId === targetId) {
        existingIdx = i;
        break;
      }
    }

    if (existingIdx < 0 && slots.length >= MAX_SIGNED_IN_ACCOUNTS) {
      return {
        ok: false,
        reason: 'limit_reached',
        message: '最多同时登录 3 个账户（含当前账户）。账户只保存在这台设备上，其他设备不受影响。'
      };
    }

    const saved = this.vault.saveSecret(`${VAULT_PREFIX}${targetId}`, payload.credentialValue);
    if (!saved) {
      return {
        ok: false,
        reason: 'vault_error',
        message: '设备安全存储暂不可用，请重试登录。'
      };
    }

    const nextSlot: AccountSessionSlot = {
      accountId: targetId,
      handle: payload.profile.handle,
      displayName: payload.profile.displayName,
      studioName: payload.profile.studioName,
      expiresAt: payload.expiresAt,
      status: 'active'
    };

    if (existingIdx >= 0) {
      slots[existingIdx] = nextSlot;
    } else {
      slots.push(nextSlot);
    }

    this.persistAccounts(slots);
    this.prefsDriver.putString(KEY_ACTIVE_ACCOUNT_ID, targetId);
    this.epoch.advance();

    return {
      ok: true,
      reason: existingIdx >= 0 ? 'updated' : 'added',
      message: ''
    };
  }

  switchAccount(accountId: string): boolean {
    const slots = this.listAccounts();
    for (let i = 0; i < slots.length; i++) {
      if (slots[i].accountId === accountId) {
        this.prefsDriver.putString(KEY_ACTIVE_ACCOUNT_ID, accountId);
        this.epoch.advance();
        return true;
      }
    }
    return false;
  }

  markReauthRequired(accountId: string): void {
    const slots = this.listAccounts();
    let changed = false;
    for (let i = 0; i < slots.length; i++) {
      if (slots[i].accountId === accountId) {
        slots[i] = {
          accountId: slots[i].accountId,
          handle: slots[i].handle,
          displayName: slots[i].displayName,
          studioName: slots[i].studioName,
          expiresAt: slots[i].expiresAt,
          status: 'reauth_required'
        };
        changed = true;
        break;
      }
    }
    this.vault.deleteSecret(`${VAULT_PREFIX}${accountId}`);
    if (changed) {
      this.persistAccounts(slots);
      this.epoch.advance();
    }
  }

  /** Removes a single held account; switches active to next healthy account or guest. */
  removeAccount(accountId: string): AccountSessionSlot | undefined {
    const slots = this.listAccounts();
    const remaining: AccountSessionSlot[] = [];
    for (let i = 0; i < slots.length; i++) {
      if (slots[i].accountId !== accountId) {
        remaining.push(slots[i]);
      }
    }
    this.vault.deleteSecret(`${VAULT_PREFIX}${accountId}`);
    this.persistAccounts(remaining);

    const currentActive = this.prefsDriver.getString(KEY_ACTIVE_ACCOUNT_ID);
    if (currentActive === accountId) {
      let nextActive: AccountSessionSlot | undefined = undefined;
      for (let i = 0; i < remaining.length; i++) {
        if (remaining[i].status === 'active') {
          nextActive = remaining[i];
          break;
        }
      }
      if (nextActive !== undefined) {
        this.prefsDriver.putString(KEY_ACTIVE_ACCOUNT_ID, nextActive.accountId);
      } else {
        this.prefsDriver.deleteKey(KEY_ACTIVE_ACCOUNT_ID);
      }
    }
    this.epoch.advance();
    return this.activeAccountSlot();
  }

  /** Signs out all held accounts locally and removes every vaulted secret. */
  clearAllAccounts(): void {
    const slots = this.listAccounts();
    for (let i = 0; i < slots.length; i++) {
      this.vault.deleteSecret(`${VAULT_PREFIX}${slots[i].accountId}`);
    }
    this.prefsDriver.deleteKey(KEY_ACCOUNT_SLOTS);
    this.prefsDriver.deleteKey(KEY_ACTIVE_ACCOUNT_ID);
    this.epoch.advance();
  }

  /** Clears active selection while keeping held accounts intact (guest fallback). */
  enterGuestMode(): void {
    this.prefsDriver.deleteKey(KEY_ACTIVE_ACCOUNT_ID);
    this.epoch.advance();
  }
}
