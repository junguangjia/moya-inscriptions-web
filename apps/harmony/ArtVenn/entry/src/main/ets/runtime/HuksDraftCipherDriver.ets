import { huks } from '@kit.UniversalKeystoreKit';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';
import { util } from '@kit.ArkTS';
import { DraftCipherDriver } from '@artvenn/core-storage';

const KEY_ALIAS_PREFIX: string = 'artvenn_huks_article_draft_v1_';
const FORMAT_PREFIX: string = 'huksgcm:v1:';
const GCM_NONCE_BYTES: number = 12;

function toHex(bytes: Uint8Array): string {
  const digits = '0123456789abcdef';
  let out = '';
  for (let i = 0; i < bytes.length; i++) {
    const b = bytes[i];
    out += digits.charAt((b >> 4) & 0xf) + digits.charAt(b & 0xf);
  }
  return out;
}

function fromHex(hex: string): Uint8Array | undefined {
  if (hex.length % 2 !== 0) {
    return undefined;
  }
  const out = new Uint8Array(hex.length / 2);
  for (let i = 0; i < hex.length; i += 2) {
    const val = parseInt(hex.slice(i, i + 2), 16);
    if (Number.isNaN(val)) {
      return undefined;
    }
    out[i / 2] = val;
  }
  return out;
}

/**
 * Hardware-backed `@kit.UniversalKeystoreKit` (HUKS) AES-256-GCM local draft
 * encryption driver (HD4 / H6):
 * - Generates a dedicated non-exportable AES-256-GCM key per account inside HUKS.
 * - Uses fresh 12-byte cryptographic nonces and binds AAD to `accountId`.
 * - Fails closed (returns `undefined`, never writes unencrypted plaintext) if HUKS
 *   or CSPRNG is unavailable on device.
 * - Permanently destroys the account's HUKS key on sign-out or account deletion.
 */
export class HuksDraftCipherDriver implements DraftCipherDriver {
  private readonly encoder: util.TextEncoder = new util.TextEncoder();
  private readonly decoder: util.TextDecoder = util.TextDecoder.create('utf-8');

  private keyAlias(accountId: string): string {
    return `${KEY_ALIAS_PREFIX}${accountId}`;
  }

  private async ensureKey(alias: string): Promise<boolean> {
    const emptyOpts: huks.HuksOptions = { properties: [] };
    try {
      const exists = await huks.isKeyItemExist(alias, emptyOpts);
      if (exists) {
        return true;
      }
    } catch {
      // Proceed to key generation.
    }
    const genProps: Array<huks.HuksParam> = [
      { tag: huks.HuksTag.HUKS_TAG_ALGORITHM, value: huks.HuksKeyAlg.HUKS_ALG_AES },
      { tag: huks.HuksTag.HUKS_TAG_KEY_SIZE, value: huks.HuksKeySize.HUKS_AES_KEY_SIZE_256 },
      {
        tag: huks.HuksTag.HUKS_TAG_PURPOSE,
        value: huks.HuksKeyPurpose.HUKS_KEY_PURPOSE_ENCRYPT | huks.HuksKeyPurpose.HUKS_KEY_PURPOSE_DECRYPT
      },
      { tag: huks.HuksTag.HUKS_TAG_BLOCK_MODE, value: huks.HuksCipherMode.HUKS_MODE_GCM },
      { tag: huks.HuksTag.HUKS_TAG_PADDING, value: huks.HuksKeyPadding.HUKS_PADDING_NONE }
    ];
    try {
      await huks.generateKeyItem(alias, { properties: genProps });
      return true;
    } catch {
      return false;
    }
  }

  private generateNonce(): Uint8Array | undefined {
    try {
      const rand = cryptoFramework.createRandom();
      const blob = rand.generateRandomSync(GCM_NONCE_BYTES);
      return blob.data;
    } catch {
      return undefined;
    }
  }

  async encryptForAccount(accountId: string, plaintext: string): Promise<string | undefined> {
    if (accountId.length === 0) {
      return undefined;
    }
    const alias = this.keyAlias(accountId);
    const ready = await this.ensureKey(alias);
    if (!ready) {
      return undefined;
    }
    const nonce = this.generateNonce();
    if (nonce === undefined || nonce.length !== GCM_NONCE_BYTES) {
      return undefined;
    }
    const aad = this.encoder.encodeInto(accountId);
    const plainBytes = this.encoder.encodeInto(plaintext);
    const props: Array<huks.HuksParam> = [
      { tag: huks.HuksTag.HUKS_TAG_ALGORITHM, value: huks.HuksKeyAlg.HUKS_ALG_AES },
      { tag: huks.HuksTag.HUKS_TAG_KEY_SIZE, value: huks.HuksKeySize.HUKS_AES_KEY_SIZE_256 },
      { tag: huks.HuksTag.HUKS_TAG_PURPOSE, value: huks.HuksKeyPurpose.HUKS_KEY_PURPOSE_ENCRYPT },
      { tag: huks.HuksTag.HUKS_TAG_BLOCK_MODE, value: huks.HuksCipherMode.HUKS_MODE_GCM },
      { tag: huks.HuksTag.HUKS_TAG_PADDING, value: huks.HuksKeyPadding.HUKS_PADDING_NONE },
      { tag: huks.HuksTag.HUKS_TAG_NONCE, value: nonce },
      { tag: huks.HuksTag.HUKS_TAG_ASSOCIATED_DATA, value: aad }
    ];
    try {
      const initRes = await huks.initSession(alias, { properties: props });
      const finishRes = await huks.finishSession(initRes.handle, {
        properties: props,
        inData: plainBytes
      });
      if (finishRes.outData === undefined || finishRes.outData.length <= 16) {
        return undefined;
      }
      return `${FORMAT_PREFIX}${toHex(nonce)}:${toHex(finishRes.outData)}`;
    } catch {
      return undefined;
    }
  }

  async decryptForAccount(accountId: string, ciphertext: string): Promise<string | undefined> {
    if (accountId.length === 0 || !ciphertext.startsWith(FORMAT_PREFIX)) {
      return undefined;
    }
    const rest = ciphertext.slice(FORMAT_PREFIX.length);
    const sepIdx = rest.indexOf(':');
    if (sepIdx <= 0) {
      return undefined;
    }
    const nonce = fromHex(rest.slice(0, sepIdx));
    const combined = fromHex(rest.slice(sepIdx + 1));
    if (nonce === undefined || nonce.length !== GCM_NONCE_BYTES || combined === undefined || combined.length <= 16) {
      return undefined;
    }
    const cipherPayload = combined.slice(0, combined.length - 16);
    const gcmTag = combined.slice(combined.length - 16);
    const aad = this.encoder.encodeInto(accountId);
    const alias = this.keyAlias(accountId);
    const props: Array<huks.HuksParam> = [
      { tag: huks.HuksTag.HUKS_TAG_ALGORITHM, value: huks.HuksKeyAlg.HUKS_ALG_AES },
      { tag: huks.HuksTag.HUKS_TAG_KEY_SIZE, value: huks.HuksKeySize.HUKS_AES_KEY_SIZE_256 },
      { tag: huks.HuksTag.HUKS_TAG_PURPOSE, value: huks.HuksKeyPurpose.HUKS_KEY_PURPOSE_DECRYPT },
      { tag: huks.HuksTag.HUKS_TAG_BLOCK_MODE, value: huks.HuksCipherMode.HUKS_MODE_GCM },
      { tag: huks.HuksTag.HUKS_TAG_PADDING, value: huks.HuksKeyPadding.HUKS_PADDING_NONE },
      { tag: huks.HuksTag.HUKS_TAG_NONCE, value: nonce },
      { tag: huks.HuksTag.HUKS_TAG_ASSOCIATED_DATA, value: aad },
      { tag: huks.HuksTag.HUKS_TAG_AE_TAG, value: gcmTag }
    ];
    try {
      const initRes = await huks.initSession(alias, { properties: props });
      const finishRes = await huks.finishSession(initRes.handle, {
        properties: props,
        inData: cipherPayload
      });
      if (finishRes.outData === undefined) {
        return undefined;
      }
      return this.decoder.decodeToString(finishRes.outData);
    } catch {
      return undefined;
    }
  }

  async destroyAccountKey(accountId: string): Promise<void> {
    if (accountId.length === 0) {
      return;
    }
    try {
      await huks.deleteKeyItem(this.keyAlias(accountId), { properties: [] });
    } catch {
      // Ignore not-found cleanup errors.
    }
  }
}
