/** Shared bounds for Backend-issued native Original multipart uploads. */
export const PUBLISHING_DIRECT_UPLOAD_PART_BYTES = 8_388_608;
export const PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES = 1_048_576;
export const PUBLISHING_DIRECT_UPLOAD_MAX_PARTS = 512;

export type {
  PublishingDirectUploadCapabilities,
  StartPublishingDirectUploadCommand,
  SignPublishingDirectUploadPartCommand,
  CompletePublishingDirectUploadCommand,
  PublishingDirectUploadPartGrant,
  PublishingDirectUploadState,
} from "./work-publishing-schemas.js";
