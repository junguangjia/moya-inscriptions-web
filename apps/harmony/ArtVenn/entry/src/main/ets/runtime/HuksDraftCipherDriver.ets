import { huks } from '@kit.UniversalKeystoreKit';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';
import { util } from '@kit.ArkTS';
import { DraftCipherDriver } from '@artvenn/core-storage';

const KEY_ALIAS_PREFIX: string = 'artvenn_huks_article_draft_v1_';
const FORMAT_PREFIX: string = 'huksgcm:v1:';
const GCM_NONCE_BYTES: number = 12;
const HUKS_STREAM_CHUNK_BYTES: number = 65536;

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

function concatUint8Arrays(chunks: ReadonlyArray<Uint8Array>): Uint8Array {
  let total = 0;
  for (let i = 0; i < chunks.length; i++) {
    total += chunks[i].length;
  }
  const combined = new Uint8Array(total);
  let offset = 0;
  for (let i = 0; i < chunks.length; i++) {
    combined.set(chunks[i], offset);
    offset += chunks[i].length;
  }
  return combined;
}

/**
 * Hardware-backed `@kit.UniversalKeystoreKit` (HUKS) AES-256-GCM local draft
 * encryption driver (HD4 / H6):
 * - Generates a dedicated non-exportable AES-256-GCM key per account inside HUKS.
 * - Uses fresh 12-byte cryptographic nonces and binds AAD to `accountId`.
 * - Streams drafts up to 1 MiB through 64 KiB `huks.updateSession` segments before
 *   `huks.finishSession` and always aborts leaked handles via `huks.abortSession` on failure.
 * - Fails closed (returns `undefined`, never writes unencrypted plaintext) if HUKS
 *   or CSPRNG is unavailable on device.
 * - Permanently destroys the account's HUKS key on sign-out or account deletion.
 */
export class HuksDraftCipherDriver implements DraftCipherDriver {
  private readonly encoder: util.TextEncoder = new util.TextEncoder();
  private readonly decoder: util.TextDecoder = util.TextDecoder.create('utf-8');
  private readonly inflightEnsureKey: Map<string, Promise<boolean>> = new Map<string, Promise<boolean>>();

  private keyAlias(accountId: string): string {
    return `${KEY_ALIAS_PREFIX}${accountId}`;
  }

  private async ensureKey(alias: string): Promise<boolean> {
    const existing = this.inflightEnsureKey.get(alias);
    if (existing !== undefined) {
      return existing;
    }
    const flight = this.runEnsureKey(alias);
    this.inflightEnsureKey.set(alias, flight);
    try {
      return await flight;
    } finally {
      if (this.inflightEnsureKey.get(alias) === flight) {
        this.inflightEnsureKey.delete(alias);
      }
    }
  }

  private async runEnsureKey(alias: string): Promise<boolean> {
    const emptyOpts: huks.HuksOptions = { properties: [] };
    try {
      const exists = await huks.isKeyItemExist(alias, emptyOpts);
      if (exists) {
        return true;
      }
    } catch (err) {
      // Fail closed on transient HUKS/IPC errors so existing AES-256 keys are NEVER overwritten!
      const errCode = (err as Record<string, Object> | undefined)?.['code'];
      if (errCode !== huks.HuksExceptionErrCode.HUKS_ERR_CODE_ITEM_NOT_EXIST && errCode !== 12000011) {
        return false;
      }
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

  private async runStreamingSession(
    alias: string,
    props: Array<huks.HuksParam>,
    inputBytes: Uint8Array
  ): Promise<Uint8Array | undefined> {
    let sessionHandle: number | undefined = undefined;
    try {
      const initRes = await huks.initSession(alias, { properties: props });
      sessionHandle = initRes.handle;
      const outputs: Uint8Array[] = [];
      let offset = 0;
      while (offset + HUKS_STREAM_CHUNK_BYTES < inputBytes.length) {
        const chunk = inputBytes.slice(offset, offset + HUKS_STREAM_CHUNK_BYTES);
        const updRes = await huks.updateSession(sessionHandle, {
          properties: props,
          inData: chunk
        });
        if (updRes.outData !== undefined && updRes.outData.length > 0) {
          outputs.push(updRes.outData);
        }
        offset += HUKS_STREAM_CHUNK_BYTES;
      }
      const tail = inputBytes.slice(offset);
      const finishRes = await huks.finishSession(sessionHandle, {
        properties: props,
        inData: tail
      });
      // Session handle is finalized on finishSession success; clear before post-processing.
      sessionHandle = undefined;
      if (finishRes.outData !== undefined && finishRes.outData.length > 0) {
        outputs.push(finishRes.outData);
      }
      return concatUint8Arrays(outputs);
    } catch {
      if (sessionHandle !== undefined) {
        try {
          await huks.abortSession(sessionHandle, { properties: [] });
        } catch {
          // Best-effort HUKS session handle release.
        }
      }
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
    const outData = await this.runStreamingSession(alias, props, plainBytes);
    if (outData === undefined || outData.length <= 16) {
      return undefined;
    }
    return `${FORMAT_PREFIX}${toHex(nonce)}:${toHex(outData)}`;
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
    const outData = await this.runStreamingSession(alias, props, cipherPayload);
    if (outData === undefined) {
      return undefined;
    }
    return this.decoder.decodeToString(outData);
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
