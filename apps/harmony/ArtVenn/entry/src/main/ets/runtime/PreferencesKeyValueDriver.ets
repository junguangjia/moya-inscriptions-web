import { preferences } from '@kit.ArkData';
import { common } from '@kit.AbilityKit';
import { KeyValueDriver } from '@artvenn/core-storage';

/**
 * Persistent `@kit.ArkData` Preferences driver implementing `KeyValueDriver`
 * with synchronous reads for HP1/HP5 cold-start cache hydration.
 */
export class PreferencesKeyValueDriver implements KeyValueDriver {
  private readonly pref: preferences.Preferences;

  private constructor(pref: preferences.Preferences) {
    this.pref = pref;
  }

  static openSync(
    context: common.Context,
    storeName: string = 'artvenn_harmony_store_v1'
  ): PreferencesKeyValueDriver | undefined {
    try {
      const pref = preferences.getPreferencesSync(context, { name: storeName });
      return new PreferencesKeyValueDriver(pref);
    } catch {
      return undefined;
    }
  }

  getString(key: string): string | undefined {
    try {
      if (!this.pref.hasSync(key)) {
        return undefined;
      }
      const val = this.pref.getSync(key, '');
      return typeof val === 'string' ? val : undefined;
    } catch {
      return undefined;
    }
  }

  putString(key: string, value: string): void {
    try {
      this.pref.putSync(key, value);
      this.pref.flush().catch(() => {});
    } catch {
      // Non-fatal persistence error; in-memory state stays consistent.
    }
  }

  deleteKey(key: string): void {
    try {
      this.pref.deleteSync(key);
      this.pref.flush().catch(() => {});
    } catch {
      // Ignore deletion errors.
    }
  }

  clear(): void {
    try {
      this.pref.clearSync();
      this.pref.flush().catch(() => {});
    } catch {
      // Ignore clear errors.
    }
  }
}
