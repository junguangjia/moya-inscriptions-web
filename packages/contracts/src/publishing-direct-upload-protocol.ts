/** Shared bounds for Backend-issued native Original multipart uploads. */
export const PUBLISHING_DIRECT_UPLOAD_PART_BYTES = 8 * 1024 * 1024;
export const PUBLISHING_DIRECT_UPLOAD_MAX_PARTS = 512;

export type {
  PublishingDirectUploadCapabilities,
  StartPublishingDirectUploadCommand,
  SignPublishingDirectUploadPartCommand,
  CompletePublishingDirectUploadCommand,
  PublishingDirectUploadPartGrant,
  PublishingDirectUploadState,
} from "./work-publishing-schemas.js";
