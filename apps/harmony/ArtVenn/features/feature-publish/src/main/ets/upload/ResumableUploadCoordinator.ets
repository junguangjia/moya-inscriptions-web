import {
  MediaComponentRole,
  PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES,
  PUBLISHING_UPLOAD_ATTEMPT_CHANGED_CODE,
  PublishingMediaItem,
  PublishingUploadResult,
  computeSha256Hex,
  generateRequestUuid
} from '@artvenn/core-model';
import {
  HttpCancellationToken,
  PublishingClient
} from '@artvenn/core-network';
import {
  PersistedUploadTaskCheckpoint,
  PublishingRecoveryStore
} from '@artvenn/core-storage';

export interface ComponentUploadProgressEvent {
  readonly componentId: string;
  readonly uploadedBytes: number;
  readonly totalBytes: number;
  readonly completedParts: number;
  readonly totalParts: number;
}

export interface ComponentUploadOutcome {
  readonly ok: boolean;
  readonly recoveredWithoutResend: boolean;
  readonly usedDirectMultipart: boolean;
  readonly directTaskOpened?: boolean;
  readonly result: PublishingUploadResult | undefined;
  readonly item: PublishingMediaItem | undefined;
  readonly errorCode: string | undefined;
  readonly errorMessage: string;
}

/**
 * Bounded resumable upload coordinator (H4):
 * - Prefers Backend-issued 1 MiB chunked direct multipart upload when
 *   capabilities report `available: true`, skipping already-received parts and
 *   sending ZERO ArtVenn credentials to external pre-signed storage hosts.
 * - Falls back cleanly to `POST /v1/community/publishing/uploads/{componentId}`
 *   with a persisted `x-upload-attempt` UUID.
 * - On network/uncertain failures, checks `readMediaItem` first (`lost-answer`
 *   recovery) so already-accepted components are NEVER resent, and only calls
 *   compare-and-reset (`expectedAttempt`) when the component truly needs reset.
 */
export class ResumableUploadCoordinator {
  private readonly client: PublishingClient;
  private readonly recoveryStore: PublishingRecoveryStore;

  constructor(client: PublishingClient, recoveryStore: PublishingRecoveryStore) {
    this.client = client;
    this.recoveryStore = recoveryStore;
  }

  private async delayWithCancel(ms: number, cancelToken?: HttpCancellationToken): Promise<void> {
    if (ms <= 0 || (cancelToken !== undefined && cancelToken.isCancelled())) {
      return;
    }
    await new Promise<void>((resolve) => {
      let unsub: (() => void) | undefined = undefined;
      const timerId = setTimeout(() => {
        if (unsub !== undefined) {
          unsub();
        }
        resolve();
      }, ms);
      if (cancelToken !== undefined) {
        unsub = cancelToken.onCancel(() => {
          clearTimeout(timerId);
          resolve();
        });
      }
    });
  }

  async uploadComponentBytes(
    accountId: string,
    itemKey: string,
    itemId: string,
    componentId: string,
    role: MediaComponentRole,
    bytes: Uint8Array,
    preferDirectMultipart: boolean,
    onProgress?: (evt: ComponentUploadProgressEvent) => void,
    cancelToken?: HttpCancellationToken
  ): Promise<ComponentUploadOutcome> {
    const sha256 = computeSha256Hex(bytes);
    const existingCheckpoints = this.recoveryStore.listUploadCheckpoints(accountId);
    let existing: PersistedUploadTaskCheckpoint | undefined = undefined;
    for (let i = 0; i < existingCheckpoints.length; i++) {
      if (existingCheckpoints[i].componentId === componentId) {
        if (
          existingCheckpoints[i].sha256 === sha256 &&
          existingCheckpoints[i].byteSize === bytes.byteLength
        ) {
          existing = existingCheckpoints[i];
        } else {
          this.recoveryStore.removeUploadCheckpoint(accountId, componentId);
        }
        break;
      }
    }

    const attemptUuid = existing !== undefined && existing.attemptUuid.length > 0
      ? existing.attemptUuid
      : generateRequestUuid();

    // Short-circuit retry when a prior direct upload checkpoint already committed on server
    if (existing !== undefined && existing.directTaskId !== undefined && existing.directTaskId.length > 0) {
      const checkRes = await this.client.readMediaItem(itemId, cancelToken);
      if (checkRes.ok && checkRes.data !== undefined) {
        const comp = checkRes.data.components.find(c => c.id === componentId);
        if (
          checkRes.data.state === 'ready' ||
          checkRes.data.state === 'processing' ||
          comp?.state === 'verified' ||
          comp?.state === 'received'
        ) {
          this.recoveryStore.removeUploadCheckpoint(accountId, componentId);
          return {
            ok: true,
            recoveredWithoutResend: true,
            usedDirectMultipart: true,
            directTaskOpened: true,
            result: {
              componentId,
              sha256,
              receivedBytes: bytes.byteLength,
              item: checkRes.data
            },
            item: checkRes.data,
            errorCode: undefined,
            errorMessage: ''
          };
        }
      }
    }

    // 1. Check whether direct multipart upload is available and desired
    let useDirect = false;
    let preferredPartBytes: number | undefined = undefined;
    if (preferDirectMultipart) {
      const capRes = await this.client.getPublishingDirectUploadCapabilities(cancelToken);
      if (capRes.ok && capRes.data !== undefined && capRes.data.available) {
        useDirect = true;
        preferredPartBytes = capRes.data.preferredPartBytes ?? PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES;
      }
    }

    if (useDirect) {
      const directOutcome = await this.runDirectMultipartUpload(
        accountId,
        itemKey,
        itemId,
        componentId,
        role,
        bytes,
        sha256,
        attemptUuid,
        preferredPartBytes,
        onProgress,
        cancelToken
      );
      // NEVER fall back to bounded Backend upload (which would overwrite the resumable
      // part checkpoint and reset the server's open multipart task) once a direct task
      // has opened (`open` or `finalizing`)! Only fall back if start was refused pre-open.
      if (directOutcome.ok || directOutcome.errorCode === 'CANCELLED' || directOutcome.directTaskOpened === true) {
        return directOutcome;
      }
    }

    return this.runBoundedBackendUpload(
      accountId,
      itemKey,
      itemId,
      componentId,
      role,
      bytes,
      sha256,
      attemptUuid,
      onProgress,
      cancelToken
    );
  }

  private async runDirectMultipartUpload(
    accountId: string,
    itemKey: string,
    itemId: string,
    componentId: string,
    role: MediaComponentRole,
    bytes: Uint8Array,
    sha256: string,
    attemptUuid: string,
    preferredPartBytes: number | undefined,
    onProgress?: (evt: ComponentUploadProgressEvent) => void,
    cancelToken?: HttpCancellationToken
  ): Promise<ComponentUploadOutcome> {
    const startRes = await this.client.startPublishingDirectUpload(componentId, {
      requestId: attemptUuid,
      preferredPartBytes: preferredPartBytes === PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES
        ? PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES
        : undefined,
      byteSize: bytes.byteLength,
      sha256
    }, cancelToken);

    if (!startRes.ok || startRes.data === undefined) {
      return {
        ok: false,
        recoveredWithoutResend: false,
        usedDirectMultipart: true,
        directTaskOpened: false,
        result: undefined,
        item: undefined,
        errorCode: startRes.errorCode,
        errorMessage: startRes.errorMessage ?? '无法发起分片直传。'
      };
    }

    if (startRes.data.status === 'committed' && startRes.data.result !== undefined) {
      this.recoveryStore.removeUploadCheckpoint(accountId, componentId);
      return {
        ok: true,
        recoveredWithoutResend: true,
        usedDirectMultipart: true,
        directTaskOpened: true,
        result: startRes.data.result,
        item: startRes.data.result.item,
        errorCode: undefined,
        errorMessage: ''
      };
    }

    const taskId = startRes.data.taskId ?? attemptUuid;
    // Task is now opened on Backend (`open` or `finalizing`): preserve its resumable checkpoint!
    if (startRes.data.status === 'open') {
      const partBytes = startRes.data.partBytes ?? PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES;
      const partCount = startRes.data.partCount ?? Math.max(1, Math.ceil(bytes.byteLength / partBytes));
      const receivedSet: Set<number> = new Set<number>();
      const already = startRes.data.receivedParts ?? [];
      for (let i = 0; i < already.length; i++) {
        receivedSet.add(already[i]);
      }

      const uploadedPartsList: number[] = [];
      receivedSet.forEach((p: number) => uploadedPartsList.push(p));

      // Save initial open-task checkpoint so a retry before part 1 completes still reuses `attemptUuid`!
      this.recoveryStore.saveUploadCheckpoint({
        accountId,
        itemKey,
        itemId,
        componentId,
        role,
        attemptUuid,
        directTaskId: taskId,
        sha256,
        byteSize: bytes.byteLength,
        uploadedParts: uploadedPartsList.slice(),
        updatedAtMs: Date.now()
      });

      for (let partNumber = 1; partNumber <= partCount; partNumber++) {
        if (cancelToken !== undefined && cancelToken.isCancelled()) {
          return {
            ok: false,
            recoveredWithoutResend: false,
            usedDirectMultipart: true,
            directTaskOpened: true,
            result: undefined,
            item: undefined,
            errorCode: 'CANCELLED',
            errorMessage: '上传已取消。'
          };
        }
        if (receivedSet.has(partNumber)) {
          continue;
        }
        const sliceStart = (partNumber - 1) * partBytes;
        const sliceEnd = Math.min(bytes.byteLength, sliceStart + partBytes);
        const chunk = bytes.subarray(sliceStart, sliceEnd);

        const grantRes = await this.client.signPublishingDirectUploadPart(componentId, {
          taskId,
          partNumber
        }, cancelToken);
        if (!grantRes.ok || grantRes.data === undefined) {
          return {
            ok: false,
            recoveredWithoutResend: false,
            usedDirectMultipart: true,
            directTaskOpened: true,
            result: undefined,
            item: undefined,
            errorCode: grantRes.errorCode,
            errorMessage: grantRes.errorMessage ?? '无法签发分片上传地址。'
          };
        }

        const putRes = await this.client.uploadDirectPartBytes(grantRes.data.url, chunk, cancelToken);
        if (!putRes.ok) {
          return {
            ok: false,
            recoveredWithoutResend: false,
            usedDirectMultipart: true,
            directTaskOpened: true,
            result: undefined,
            item: undefined,
            errorCode: putRes.errorCode,
            errorMessage: putRes.errorMessage ?? '分片直传中断，已保留已完成分片，请点击重试续传。'
          };
        }

        receivedSet.add(partNumber);
        uploadedPartsList.push(partNumber);
        this.recoveryStore.saveUploadCheckpoint({
          accountId,
          itemKey,
          itemId,
          componentId,
          role,
          attemptUuid,
          directTaskId: taskId,
          sha256,
          byteSize: bytes.byteLength,
          uploadedParts: uploadedPartsList.slice(),
          updatedAtMs: Date.now()
        });
        if (onProgress !== undefined) {
          onProgress({
            componentId,
            uploadedBytes: Math.min(bytes.byteLength, uploadedPartsList.length * partBytes),
            totalBytes: bytes.byteLength,
            completedParts: uploadedPartsList.length,
            totalParts: partCount
          });
        }
      }
    }

    // Complete direct upload (poll up to 5 times with bounded backoff if status === 'finalizing')
    const pollDelaysMs: ReadonlyArray<number> = [250, 500, 750, 1000];
    for (let poll = 0; poll < 5; poll++) {
      if (cancelToken !== undefined && cancelToken.isCancelled()) {
        return {
          ok: false,
          recoveredWithoutResend: false,
          usedDirectMultipart: true,
          directTaskOpened: true,
          result: undefined,
          item: undefined,
          errorCode: 'CANCELLED',
          errorMessage: '上传已取消。'
        };
      }
      const completeRes = await this.client.completePublishingDirectUpload(componentId, { taskId }, cancelToken);
      if (!completeRes.ok || completeRes.data === undefined) {
        return {
          ok: false,
          recoveredWithoutResend: false,
          usedDirectMultipart: true,
          directTaskOpened: true,
          result: undefined,
          item: undefined,
          errorCode: completeRes.errorCode,
          errorMessage: completeRes.errorMessage ?? '完成分片合片失败，请点击重试继续。'
        };
      }
      if (completeRes.data.status === 'committed' && completeRes.data.result !== undefined) {
        this.recoveryStore.removeUploadCheckpoint(accountId, componentId);
        return {
          ok: true,
          recoveredWithoutResend: false,
          usedDirectMultipart: true,
          directTaskOpened: true,
          result: completeRes.data.result,
          item: completeRes.data.result.item,
          errorCode: undefined,
          errorMessage: ''
        };
      }
      if (completeRes.data.status !== 'finalizing') {
        break;
      }
      if (poll < pollDelaysMs.length) {
        await this.delayWithCancel(pollDelaysMs[poll], cancelToken);
      }
    }

    return {
      ok: false,
      recoveredWithoutResend: false,
      usedDirectMultipart: true,
      directTaskOpened: true,
      result: undefined,
      item: undefined,
      errorCode: 'FINALIZING_TIMEOUT',
      errorMessage: '分片仍在校验合片中，请稍后重试确认完成。'
    };
  }

  private async runBoundedBackendUpload(
    accountId: string,
    itemKey: string,
    itemId: string,
    componentId: string,
    role: MediaComponentRole,
    bytes: Uint8Array,
    sha256: string,
    attemptUuid: string,
    onProgress?: (evt: ComponentUploadProgressEvent) => void,
    cancelToken?: HttpCancellationToken
  ): Promise<ComponentUploadOutcome> {
    // Persist attempt UUID BEFORE sending so lost answers can be verified & safely reset!
    this.recoveryStore.saveUploadCheckpoint({
      accountId,
      itemKey,
      itemId,
      componentId,
      role,
      attemptUuid,
      sha256,
      byteSize: bytes.byteLength,
      uploadedParts: [],
      updatedAtMs: Date.now()
    });

    const uploadRes = await this.client.uploadMediaComponent(componentId, attemptUuid, bytes, cancelToken);
    if (uploadRes.ok && uploadRes.data !== undefined) {
      this.recoveryStore.removeUploadCheckpoint(accountId, componentId);
      if (onProgress !== undefined) {
        onProgress({
          componentId,
          uploadedBytes: bytes.byteLength,
          totalBytes: bytes.byteLength,
          completedParts: 1,
          totalParts: 1
        });
      }
      return {
        ok: true,
        recoveredWithoutResend: false,
        usedDirectMultipart: false,
        result: uploadRes.data,
        item: uploadRes.data.item,
        errorCode: undefined,
        errorMessage: ''
      };
    }

    if (uploadRes.cancelled) {
      return {
        ok: false,
        recoveredWithoutResend: false,
        usedDirectMultipart: false,
        result: undefined,
        item: undefined,
        errorCode: 'CANCELLED',
        errorMessage: '上传已取消。'
      };
    }

    // Lost-answer recovery: inspect server item state BEFORE resetting or resending!
    const probeRes = await this.client.readMediaItem(itemId, cancelToken);
    if (probeRes.ok && probeRes.data !== undefined) {
      const serverItem = probeRes.data;
      const comp = serverItem.components.find(c => c.id === componentId || c.role === role);
      const alreadyAccepted =
        serverItem.state === 'processing' ||
        serverItem.state === 'ready' ||
        comp?.state === 'received' ||
        comp?.state === 'verified';
      if (alreadyAccepted) {
        this.recoveryStore.removeUploadCheckpoint(accountId, componentId);
        return {
          ok: true,
          recoveredWithoutResend: true,
          usedDirectMultipart: false,
          result: {
            componentId,
            sha256,
            receivedBytes: bytes.byteLength,
            item: serverItem
          },
          item: serverItem,
          errorCode: undefined,
          errorMessage: ''
        };
      }

      // Component is stuck in receiving/rejected: perform guarded compare-and-reset with `expectedAttempt`.
      if (comp !== undefined && (comp.state === 'receiving' || comp.state === 'rejected')) {
        const resetRes = await this.client.resetMediaComponent(itemId, role, {
          requestId: generateRequestUuid(),
          expectedAttempt: attemptUuid
        }, cancelToken);
        if (!resetRes.ok && resetRes.errorMessage?.includes(PUBLISHING_UPLOAD_ATTEMPT_CHANGED_CODE)) {
          // Another attempt already superseded ours; re-read item state cleanly.
          const reread = await this.client.readMediaItem(itemId, cancelToken);
          if (reread.ok && reread.data !== undefined && (reread.data.state === 'processing' || reread.data.state === 'ready')) {
            this.recoveryStore.removeUploadCheckpoint(accountId, componentId);
            return {
              ok: true,
              recoveredWithoutResend: true,
              usedDirectMultipart: false,
              result: { componentId, sha256, receivedBytes: bytes.byteLength, item: reread.data },
              item: reread.data,
              errorCode: undefined,
              errorMessage: ''
            };
          }
        }
      }
    }

    return {
      ok: false,
      recoveredWithoutResend: false,
      usedDirectMultipart: false,
      result: undefined,
      item: undefined,
      errorCode: uploadRes.errorCode,
      errorMessage: uploadRes.errorMessage ?? '图片上传失败，可点击重试。'
    };
  }
}
