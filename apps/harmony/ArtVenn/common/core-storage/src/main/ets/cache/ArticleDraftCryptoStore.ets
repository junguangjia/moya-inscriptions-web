import { ArticleDocument } from '@artvenn/core-model';
import { KeyValueDriver } from '../storage/KeyValueDriver';

/**
 * Hardware-backed local draft cipher seam (`HuksDraftCipherDriver` via
 * `@kit.UniversalKeystoreKit` in `entry`; `TestDraftCipherDriver` in Hypium unit tests).
 * Local article drafts NEVER persist unencrypted plaintext into Preferences on device.
 */
export interface DraftCipherDriver {
  encryptForAccount(accountId: string, plaintext: string): Promise<string | undefined>;
  decryptForAccount(accountId: string, ciphertext: string): Promise<string | undefined>;
  destroyAccountKey(accountId: string): Promise<void>;
}

/** Deterministic per-account XOR/hex stream cipher strictly for Hypium unit tests. */
export class TestDraftCipherDriver implements DraftCipherDriver {
  private readonly revokedKeys: Set<string> = new Set<string>();

  private keyByte(accountId: string, index: number): number {
    let acc = 0x5a;
    for (let i = 0; i < accountId.length; i++) {
      acc = (acc * 33 + accountId.charCodeAt(i)) & 0xff;
    }
    return (acc ^ ((index * 31 + 17) & 0xff)) & 0xff;
  }

  async encryptForAccount(accountId: string, plaintext: string): Promise<string | undefined> {
    if (accountId.length === 0) {
      return undefined;
    }
    this.revokedKeys.delete(accountId);
    const hexChars = '0123456789abcdef';
    let out = 'testenc:v1:';
    for (let i = 0; i < plaintext.length; i++) {
      const code = plaintext.charCodeAt(i);
      const k = this.keyByte(accountId, i);
      const hi = ((code >> 8) & 0xff) ^ k;
      const lo = (code & 0xff) ^ ((k * 7) & 0xff);
      out += hexChars.charAt((hi >> 4) & 0xf) + hexChars.charAt(hi & 0xf);
      out += hexChars.charAt((lo >> 4) & 0xf) + hexChars.charAt(lo & 0xf);
    }
    return out;
  }

  async decryptForAccount(accountId: string, ciphertext: string): Promise<string | undefined> {
    if (accountId.length === 0 || this.revokedKeys.has(accountId) || !ciphertext.startsWith('testenc:v1:')) {
      return undefined;
    }
    const body = ciphertext.slice('testenc:v1:'.length);
    if (body.length % 4 !== 0) {
      return undefined;
    }
    let out = '';
    for (let i = 0; i < body.length; i += 4) {
      const hi = parseInt(body.slice(i, i + 2), 16);
      const lo = parseInt(body.slice(i + 2, i + 4), 16);
      if (Number.isNaN(hi) || Number.isNaN(lo)) {
        return undefined;
      }
      const k = this.keyByte(accountId, i / 4);
      const code = (((hi ^ k) & 0xff) << 8) | ((lo ^ ((k * 7) & 0xff)) & 0xff);
      out += String.fromCharCode(code);
    }
    return out;
  }

  async destroyAccountKey(accountId: string): Promise<void> {
    this.revokedKeys.add(accountId);
  }
}

export interface PersistedLocalArticleDraft {
  readonly accountId: string;
  readonly draftKey: string;
  readonly articleId: string | null;
  readonly baseVersion: number;
  readonly title: string;
  readonly coverRefId: string | null;
  readonly document: ArticleDocument;
  readonly savedAtMs: number;
}

const INDEX_PREFIX: string = 'artvenn.article.enc_index_v1.';
const ITEM_PREFIX: string = 'artvenn.article.enc_draft_v1.';

/**
 * Account-isolated, HUKS-encrypted local article draft store (`behavior-harmony-native-blocknote-v1-editor`):
 * - Encrypts every draft JSON payload via `DraftCipherDriver` before writing to Preferences.
 * - Keeps drafts strictly scoped to `accountId` (never readable across accounts).
 * - Wipes all stored ciphertexts and destroys the HUKS key on sign-out / account deletion.
 */
export class ArticleDraftCryptoStore {
  private readonly driver: KeyValueDriver;
  private readonly cipher: DraftCipherDriver;
  private readonly wipeGenerationByAccount: Map<string, number> = new Map<string, number>();
  private readonly opQueueByAccount: Map<string, Promise<void>> = new Map<string, Promise<void>>();

  constructor(driver: KeyValueDriver, cipher: DraftCipherDriver = new TestDraftCipherDriver()) {
    this.driver = driver;
    this.cipher = cipher;
  }

  private getWipeGen(accountId: string): number {
    return this.wipeGenerationByAccount.get(accountId) ?? 0;
  }

  private serializeAccountOp<T>(accountId: string, op: () => Promise<T>): Promise<T> {
    const prev = this.opQueueByAccount.get(accountId) ?? Promise.resolve();
    let releaseNext: () => void = () => {};
    const nextGate = new Promise<void>((resolve: () => void) => {
      releaseNext = resolve;
    });
    const tail = prev.then(() => nextGate);
    this.opQueueByAccount.set(accountId, tail);
    return prev.then(async (): Promise<T> => {
      try {
        return await op();
      } finally {
        releaseNext();
        if (this.opQueueByAccount.get(accountId) === tail) {
          this.opQueueByAccount.delete(accountId);
        }
      }
    });
  }

  private itemStorageKey(accountId: string, draftKey: string): string {
    return `${ITEM_PREFIX}${accountId}.${draftKey}`;
  }

  private readIndex(accountId: string): string[] {
    const raw = this.driver.getString(`${INDEX_PREFIX}${accountId}`);
    if (raw === undefined || raw.length === 0) {
      return [];
    }
    try {
      const parsed = JSON.parse(raw) as Object[];
      if (!Array.isArray(parsed)) {
        return [];
      }
      const out: string[] = [];
      for (let i = 0; i < parsed.length; i++) {
        if (typeof parsed[i] === 'string' && (parsed[i] as string).length > 0) {
          out.push(parsed[i] as string);
        }
      }
      return out;
    } catch {
      return [];
    }
  }

  private writeIndex(accountId: string, keys: ReadonlyArray<string>): void {
    if (keys.length === 0) {
      this.driver.deleteKey(`${INDEX_PREFIX}${accountId}`);
    } else {
      this.driver.putString(`${INDEX_PREFIX}${accountId}`, JSON.stringify(keys));
    }
  }

  async saveEncryptedDraft(record: PersistedLocalArticleDraft): Promise<boolean> {
    if (record.accountId.length === 0 || record.draftKey.length === 0) {
      return false;
    }
    const genAtStart = this.getWipeGen(record.accountId);
    return this.serializeAccountOp<boolean>(record.accountId, async (): Promise<boolean> => {
      if (this.getWipeGen(record.accountId) !== genAtStart) {
        return false;
      }
      const serialized = JSON.stringify(record);
      const cipherText = await this.cipher.encryptForAccount(record.accountId, serialized);
      if (cipherText === undefined || cipherText.length === 0) {
        return false;
      }
      if (this.getWipeGen(record.accountId) !== genAtStart) {
        return false;
      }
      this.driver.putString(this.itemStorageKey(record.accountId, record.draftKey), cipherText);
      const idx = this.readIndex(record.accountId);
      if (idx.indexOf(record.draftKey) < 0) {
        idx.push(record.draftKey);
        this.writeIndex(record.accountId, idx);
      }
      return true;
    });
  }

  async loadEncryptedDraft(accountId: string, draftKey: string): Promise<PersistedLocalArticleDraft | undefined> {
    if (accountId.length === 0 || draftKey.length === 0) {
      return undefined;
    }
    const cipherText = this.driver.getString(this.itemStorageKey(accountId, draftKey));
    if (cipherText === undefined || cipherText.length === 0) {
      return undefined;
    }
    const plain = await this.cipher.decryptForAccount(accountId, cipherText);
    if (plain === undefined || plain.length === 0) {
      return undefined;
    }
    try {
      const parsed = JSON.parse(plain) as PersistedLocalArticleDraft;
      if (parsed.accountId !== accountId || parsed.document === undefined) {
        return undefined;
      }
      return parsed;
    } catch {
      return undefined;
    }
  }

  listDraftKeys(accountId: string): string[] {
    return this.readIndex(accountId);
  }

  deleteDraft(accountId: string, draftKey: string): void {
    this.driver.deleteKey(this.itemStorageKey(accountId, draftKey));
    const idx = this.readIndex(accountId);
    const remaining: string[] = [];
    for (let i = 0; i < idx.length; i++) {
      if (idx[i] !== draftKey) {
        remaining.push(idx[i]);
      }
    }
    this.writeIndex(accountId, remaining);
  }

  async clearAccountDrafts(accountId: string): Promise<void> {
    if (accountId.length === 0) {
      return;
    }
    const nextGen = this.getWipeGen(accountId) + 1;
    this.wipeGenerationByAccount.set(accountId, nextGen);
    // Synchronously purge stored ciphertexts & index immediately so no reader sees stale data while key deletion queues.
    const idx = this.readIndex(accountId);
    for (let i = 0; i < idx.length; i++) {
      this.driver.deleteKey(this.itemStorageKey(accountId, idx[i]));
    }
    this.driver.deleteKey(`${INDEX_PREFIX}${accountId}`);
    await this.serializeAccountOp<void>(accountId, async (): Promise<void> => {
      if (this.getWipeGen(accountId) !== nextGen) {
        return;
      }
      await this.cipher.destroyAccountKey(accountId);
    });
  }
}
