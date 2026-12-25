export {
  HttpMethod,
  PublicApiOperationDescriptor,
  OPENAPI_CONTRACT_VERSION,
  OPENAPI_CONTRACT_SHA256,
  OPENAPI_PATH_COUNT,
  OPENAPI_OPERATION_COUNT,
  X_AUTHOR_ACCOUNT_HEADER,
  X_YOYI_COMMENT_IMAGES_HEADER,
  COMMENT_IMAGES_PROTOCOL_VERSION,
  API_PATHS,
  PublicApiPaths,
  PUBLIC_API_OPERATIONS,
  findPublicApiOperation
} from './src/main/ets/contract/PublicApiContract';

export {
  JsonRecord,
  DecodeFailureCategory,
  DecodeResult,
  ApiErrorEnvelope,
  decodeOk,
  decodeFail,
  parseJsonRecord,
  readOptionalString,
  readRequiredString,
  readOptionalNumber,
  readOptionalBoolean,
  readEnumWithUnknown,
  parseApiErrorEnvelope
} from './src/main/ets/codec/TolerantCodec';

export {
  TextValidationResult,
  TEXT_LIMITS,
  TextDomainLimits,
  normalizeLineBreaks,
  hasNulOrLoneSurrogate,
  countCodePoints,
  countUtf16CodeUnits,
  isSafeUtf16Offset,
  containsForbiddenControlChars,
  validateWorkTitle,
  validateWorkBody,
  validateCommentBody,
  validateCommentImageOffset,
  validateProposedThreadTitle,
  validateProposedThreadDescription,
  validateDirectMessageBody,
  validatePassword,
  validateStudioName,
  validateStudioNamePair,
  validateArticleTitle,
  validateArticleBody,
  validateCatalogSearchQuery,
  validateMentionQuery,
  validateFeedbackBody
} from './src/main/ets/validation/TextLimits';

export {
  isSafeHttpUrl,
  resolveBackendMediaUrl,
  mediaCacheIdentity,
  isPresignedExternalUploadUrl
} from './src/main/ets/url/UrlBoundary';

export {
  PNG_MAX_BYTES,
  PNG_MAX_PIXELS,
  PNG_MAX_DIMENSION,
  PNG_ALLOWED_ANCILLARY_CHUNKS,
  PngSanitizeErrorCode,
  PngSanitizeResult,
  computeCrc32,
  sanitizePngForCommunityMedia
} from './src/main/ets/media/PngChunkSanitizer';

export {
  MAX_SIGNED_IN_ACCOUNTS,
  APPEAL_SESSION_TTL_MS,
  AccountSlotState,
  SessionCredential,
  AppealCredential,
  SessionEpochCounter
} from './src/main/ets/security/OpaqueCredentials';

export {
  CatalogKind,
  CalligraphySubCategory,
  ContributorRole,
  CitationScope,
  ExcerptSource,
  SearchMatchKind,
  DiscoverTargetType,
  InterestDimension,
  MediaContentType,
  MediaRendition,
  MediaFeedFraming,
  MediaZoomExtent,
  CatalogMediaItem,
  CatalogContributor,
  CatalogSourceCitation,
  CatalogSummaryItem,
  CatalogDetail,
  CatalogPageResult,
  CatalogSearchItem,
  CatalogSearchResult,
  FilterDimensionBucket,
  CatalogFilterOptions,
  CatalogActiveFilters,
  EMPTY_ACTIVE_FILTERS,
  MAX_ACTIVE_FILTER_SELECTIONS,
  MAX_DISCOVER_INTERESTS,
  countActiveFilterSelections,
  DiscoverTarget,
  DiscoverItem,
  DiscoverInterestOption,
  DiscoverInterestSelection,
  EMPTY_INTEREST_SELECTION,
  countDiscoverInterests,
  DiscoverQueueRequest,
  DiscoverQueueResponse,
  DiscoverScopedResponse,
  QA_SYNTHETIC_ID_PREFIX,
  isQaSyntheticId,
  formatCatalogPeriodLine,
  formatCatalogRegionLine,
  formatCitationScopeLabel,
  formatSearchMatchBadge
} from './src/main/ets/models/CatalogModels';

export {
  decodeMediaItem,
  decodeCatalogListResponse,
  decodeCatalogDetail,
  decodeCatalogSearchResponse,
  decodeDiscoverItemRecord,
  decodeDiscoverQueueResponse,
  decodeDiscoverScopedResponse,
  decodeContentCard,
  decodeDiscoverInterestOptions,
  decodeFilterOptions
} from './src/main/ets/codec/CatalogDecoders';

export {
  AppDeepLinkKind,
  AppDeepLinkRoute,
  parseAppDeepLink
} from './src/main/ets/router/AppLinkRouter';
