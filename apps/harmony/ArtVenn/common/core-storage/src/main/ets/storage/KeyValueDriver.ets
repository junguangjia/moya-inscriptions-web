/**
 * Synchronous-read key-value storage abstraction so the first cold-start frame
 * reads local preferences and cached Discover cards without blocking on network
 * or HUKS (HP1 & HP5).
 */
export interface KeyValueDriver {
  getString(key: string): string | undefined;
  putString(key: string, value: string): void;
  deleteKey(key: string): void;
  clear(): void;
}

export class MemoryKeyValueDriver implements KeyValueDriver {
  private readonly store: Map<string, string> = new Map<string, string>();

  getString(key: string): string | undefined {
    return this.store.get(key);
  }

  putString(key: string, value: string): void {
    this.store.set(key, value);
  }

  deleteKey(key: string): void {
    this.store.delete(key);
  }

  clear(): void {
    this.store.clear();
  }
}
