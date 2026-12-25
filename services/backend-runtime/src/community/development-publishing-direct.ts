import { PublishingDirectUploadService } from "@moya/api";

import {
  DEVELOPMENT_DIRECT_PART_PATH,
  handleDevelopmentDirectUploadPart,
  LocalDirectUploadStore,
} from "./direct-upload-local-store.js";

import type {
  PublishingDirectUploadPort,
  PublishingMediaStorePort,
} from "@moya/api";
import type { IncomingMessage, ServerResponse } from "node:http";

export type DevelopmentPublishingDirectUploads = ReturnType<
  typeof createDevelopmentPublishingDirectUploads
>;

export const createDevelopmentPublishingDirectUploads = (options: {
  readonly port: PublishingDirectUploadPort;
  readonly media: PublishingMediaStorePort;
  readonly directory: string;
  readonly origin: string;
  readonly clock?: () => Date;
}) => {
  const staging = new LocalDirectUploadStore(options.directory, options.origin);
  const service = new PublishingDirectUploadService(
    options.port,
    staging,
    options.media,
    options.clock,
  );
  return {
    service,
    handles: (request: IncomingMessage) =>
      (request.url ?? "").startsWith(DEVELOPMENT_DIRECT_PART_PATH + "/"),
    receive: (request: IncomingMessage, response: ServerResponse) =>
      handleDevelopmentDirectUploadPart(
        request,
        response,
        staging,
        (ticket, publish) => service.acceptPart(ticket, publish),
      ),
  };
};
