import { asset } from '@kit.AssetStoreKit';
import { util } from '@kit.ArkTS';
import { SecureCredentialVault } from '@artvenn/core-storage';

/**
 * Hardware-backed `@kit.AssetStoreKit` credential vault (HM07):
 * - Stores opaque session credentials encrypted inside HarmonyOS Asset Store
 *   with `DEVICE_FIRST_UNLOCKED` accessibility and `OVERWRITE` conflict resolution.
 * - Fails closed (`saveSecret` returns `false`) if the hardware Asset service
 *   is unavailable on device rather than masking failures in ephemeral memory.
 */
export class AssetStoreVaultDriver implements SecureCredentialVault {
  private readonly encoder: util.TextEncoder = new util.TextEncoder();
  private readonly decoder: util.TextDecoder = util.TextDecoder.create('utf-8');

  private toBytes(text: string): Uint8Array {
    return this.encoder.encodeInto(text);
  }

  saveSecret(alias: string, secretValue: string): boolean {
    const attr: asset.AssetMap = new Map<asset.Tag, asset.Value>();
    attr.set(asset.Tag.ALIAS, this.toBytes(alias));
    attr.set(asset.Tag.SECRET, this.toBytes(secretValue));
    attr.set(asset.Tag.ACCESSIBILITY, asset.Accessibility.DEVICE_FIRST_UNLOCKED);
    attr.set(asset.Tag.CONFLICT_RESOLUTION, asset.ConflictResolution.OVERWRITE);
    try {
      asset.addSync(attr);
      return true;
    } catch {
      // Never mask hardware vault failure with an ephemeral in-memory map on device.
      return false;
    }
  }

  readSecret(alias: string): string | undefined {
    const query: asset.AssetMap = new Map<asset.Tag, asset.Value>();
    query.set(asset.Tag.ALIAS, this.toBytes(alias));
    query.set(asset.Tag.RETURN_TYPE, asset.ReturnType.ALL);
    try {
      const results: Array<asset.AssetMap> = asset.querySync(query);
      if (results.length > 0) {
        const raw = results[0].get(asset.Tag.SECRET);
        if (raw instanceof Uint8Array && raw.length > 0) {
          return this.decoder.decodeToString(raw);
        }
      }
    } catch {
      // Asset not found or service unavailable.
    }
    return undefined;
  }

  deleteSecret(alias: string): void {
    const query: asset.AssetMap = new Map<asset.Tag, asset.Value>();
    query.set(asset.Tag.ALIAS, this.toBytes(alias));
    try {
      asset.removeSync(query);
    } catch {
      // Ignore not-found removal errors.
    }
  }
}
