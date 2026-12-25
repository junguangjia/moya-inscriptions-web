import { KeyValueDriver } from '../storage/KeyValueDriver';

export interface PersistedUploadTaskCheckpoint {
  readonly accountId: string;
  readonly itemKey: string;
  readonly itemId: string;
  readonly componentId: string;
  readonly role: 'still' | 'motion' | 'package';
  readonly attemptUuid: string;
  readonly directTaskId?: string;
  readonly sha256: string;
  readonly byteSize: number;
  readonly uploadedParts: ReadonlyArray<number>;
  readonly updatedAtMs: number;
}

export interface PersistedComposerRecoveryRecord {
  readonly accountId: string;
  readonly draftId?: string;
  readonly sessionId?: string;
  readonly editWorkId?: string;
  readonly editDraftCreatedByUs: boolean;
  readonly threadId?: string;
  readonly timelineEntryId?: string;
  readonly pendingSubmissionRequestId?: string;
  readonly title: string;
  readonly body: string;
  readonly updatedAtMs: number;
}

const KEY_UPLOAD_PREFIX: string = 'artvenn.publish.upload.';
const KEY_COMPOSER_PREFIX: string = 'artvenn.publish.composer.';

/**
 * Account-bound interrupted upload queue & composer recovery storage (H4
 * `behavior-upload-queue-recovery`, `behavior-draft-save-and-recover`).
 * Strictly keyed by `accountId` so switching or deleting an account never leaks
 * pending upload attempts or draft context across accounts.
 */
export class PublishingRecoveryStore {
  private readonly driver: KeyValueDriver;

  constructor(driver: KeyValueDriver) {
    this.driver = driver;
  }

  saveUploadCheckpoint(checkpoint: PersistedUploadTaskCheckpoint): void {
    if (checkpoint.accountId.length === 0) {
      return;
    }
    const existing = this.listUploadCheckpoints(checkpoint.accountId);
    const next: PersistedUploadTaskCheckpoint[] = [];
    let replaced = false;
    for (let i = 0; i < existing.length; i++) {
      if (existing[i].componentId === checkpoint.componentId) {
        next.push(checkpoint);
        replaced = true;
      } else {
        next.push(existing[i]);
      }
    }
    if (!replaced) {
      next.push(checkpoint);
    }
    this.driver.putString(`${KEY_UPLOAD_PREFIX}${checkpoint.accountId}`, JSON.stringify(next));
  }

  removeUploadCheckpoint(accountId: string, componentId: string): void {
    if (accountId.length === 0) {
      return;
    }
    const existing = this.listUploadCheckpoints(accountId);
    const next = existing.filter((c: PersistedUploadTaskCheckpoint) => c.componentId !== componentId);
    if (next.length === 0) {
      this.driver.deleteKey(`${KEY_UPLOAD_PREFIX}${accountId}`);
    } else {
      this.driver.putString(`${KEY_UPLOAD_PREFIX}${accountId}`, JSON.stringify(next));
    }
  }

  listUploadCheckpoints(accountId: string): PersistedUploadTaskCheckpoint[] {
    if (accountId.length === 0) {
      return [];
    }
    const raw = this.driver.getString(`${KEY_UPLOAD_PREFIX}${accountId}`);
    if (raw === undefined || raw.length === 0) {
      return [];
    }
    try {
      const parsed: Object = JSON.parse(raw) as Object;
      if (!Array.isArray(parsed)) {
        return [];
      }
      const out: PersistedUploadTaskCheckpoint[] = [];
      for (let i = 0; i < parsed.length; i++) {
        const entry = parsed[i] as Record<string, Object>;
        if (
          typeof entry['accountId'] === 'string' &&
          entry['accountId'] === accountId &&
          typeof entry['componentId'] === 'string' &&
          typeof entry['attemptUuid'] === 'string'
        ) {
          out.push(entry as Object as PersistedUploadTaskCheckpoint);
        }
      }
      return out;
    } catch {
      return [];
    }
  }

  saveComposerRecovery(record: PersistedComposerRecoveryRecord): void {
    if (record.accountId.length === 0) {
      return;
    }
    this.driver.putString(`${KEY_COMPOSER_PREFIX}${record.accountId}`, JSON.stringify(record));
  }

  readComposerRecovery(accountId: string): PersistedComposerRecoveryRecord | undefined {
    if (accountId.length === 0) {
      return undefined;
    }
    const raw = this.driver.getString(`${KEY_COMPOSER_PREFIX}${accountId}`);
    if (raw === undefined || raw.length === 0) {
      return undefined;
    }
    try {
      const parsed = JSON.parse(raw) as Record<string, Object>;
      if (parsed['accountId'] !== accountId) {
        return undefined;
      }
      return parsed as Object as PersistedComposerRecoveryRecord;
    } catch {
      return undefined;
    }
  }

  clearComposerRecovery(accountId: string): void {
    if (accountId.length === 0) {
      return;
    }
    this.driver.deleteKey(`${KEY_COMPOSER_PREFIX}${accountId}`);
  }

  clearAccountRecovery(accountId: string): void {
    if (accountId.length === 0) {
      return;
    }
    this.driver.deleteKey(`${KEY_UPLOAD_PREFIX}${accountId}`);
    this.driver.deleteKey(`${KEY_COMPOSER_PREFIX}${accountId}`);
  }
}
