/**
 * Reconciled OpenAPI contract pin (HD5 / D24).
 * Source: services/public-api/openapi/openapi.json
 */
export const OPENAPI_CONTRACT_VERSION: string = '1.0.0';
export const OPENAPI_CONTRACT_SHA256: string = 'afd62bf66f3b4bbf220d557cf156bf94fc6dbcac28287883d324872fe1859696';
export const OPENAPI_PATH_COUNT: number = 143;
export const OPENAPI_OPERATION_COUNT: number = 157;

export const X_AUTHOR_ACCOUNT_HEADER: string = 'x-author-account';
export const X_YOYI_COMMENT_IMAGES_HEADER: string = 'x-yoyi-comment-images';
export const COMMENT_IMAGES_PROTOCOL_VERSION: string = '1';

export interface PublicApiPaths {
  readonly health: string;
  readonly catalogList: string;
  readonly catalogSearch: string;
  readonly discoverQueue: string;
  readonly discoverInterests: string;
  readonly productAccess: string;
  readonly currentUser: string;
  readonly authCapabilities: string;
  readonly timeline: string;
  readonly threads: string;
  readonly notifications: string;
  readonly notificationsStream: string;
  readonly messages: string;
  readonly publishingLimits: string;
  readonly articleAuthoring: string;
}

export const API_PATHS: PublicApiPaths = {
  health: '/health',
  catalogList: '/v1/catalog',
  catalogSearch: '/v1/catalog-search',
  discoverQueue: '/v1/community/discover/queue',
  discoverInterests: '/v1/community/discover/interests',
  productAccess: '/v1/community/access',
  currentUser: '/v1/me',
  authCapabilities: '/v1/community/auth/capabilities',
  timeline: '/v1/community/timeline',
  threads: '/v1/community/threads',
  notifications: '/v1/community/notifications',
  notificationsStream: '/v1/community/notifications/stream',
  messages: '/v1/community/messages',
  publishingLimits: '/v1/community/publishing/limits',
  articleAuthoring: '/v1/community/article-authoring'
};
