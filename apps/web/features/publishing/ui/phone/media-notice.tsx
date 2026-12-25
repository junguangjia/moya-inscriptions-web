"use client";

import mediaStyles from "../media/media.module.css";

/**
 * The media section's last notice (a cover composition that followed an
 * edit, a file that could not be read, a removal still cleaning up), with
 * 知道了, drawn the way the section draws it. Every phone screen shows it, so
 * a notice raised on 编辑 or on the way to 发布 is seen where the author is,
 * not later on 选择照片.
 */
export const MediaNotice = ({
  notice,
  onDismiss,
}: {
  readonly notice: string | null;
  readonly onDismiss: () => void;
}) =>
  notice === null ? null : (
    <div className={mediaStyles.notice} data-media-notice="">
      <p>{notice}</p>
      <button
        className={mediaStyles.textButton}
        onClick={onDismiss}
        type="button"
      >
        知道了
      </button>
    </div>
  );

/**
 * The manager-level pause (a restored edit with interrupted uploads, a lost
 * connection, an account change) with 继续上传, drawn the way the desktop
 * media section draws it. Without it a phone author whose photos wait at
 * 准备中 under a paused manager has no way to continue (#461).
 */
export const UploadsPausedNotice = ({
  reason,
  onContinue,
}: {
  /** The manager's pause reason; null while it is not paused. */
  readonly reason: "account" | "offline" | null;
  readonly onContinue: () => void;
}) =>
  reason === null ? null : (
    <div className={mediaStyles.notice} data-media-paused="">
      <p>
        {reason === "account"
          ? "账户状态已变化，上传已暂停"
          : "上传已暂停，确认网络正常后可继续"}
      </p>
      <button
        className={mediaStyles.secondaryButton}
        onClick={onContinue}
        type="button"
      >
        继续上传
      </button>
    </div>
  );
