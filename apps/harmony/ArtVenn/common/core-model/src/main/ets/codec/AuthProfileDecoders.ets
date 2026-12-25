import {
  DecodeResult,
  JsonRecord,
  decodeFail,
  decodeOk,
  parseJsonRecord,
  readEnumWithUnknown,
  readOptionalBoolean,
  readOptionalNumber,
  readOptionalString,
  readRequiredString
} from './TolerantCodec';
import { decodeDiscoverItemRecord } from './CatalogDecoders';
import {
  DiscoverItem,
  DiscoverTargetType,
  MediaContentType,
  MediaFeedFraming,
  MediaRendition
} from '../models/CatalogModels';
import {
  AuthAccountSecurity,
  AuthCapabilities,
  AuthCapabilityProfile,
  AuthChannel,
  AuthFactorMutationResponse,
  AuthFactorState,
  AuthFactorStatus,
  AuthSessionPayload,
  AuthorContentPage,
  AuthorMediaAsset,
  AuthorPrivacySettings,
  AuthorProfile,
  AuthorRelationshipItem,
  AuthorRelationshipPage,
  AuthorWorksPage,
  ChallengeCreateResponse,
  ChallengeVerifyOutcome,
  ChallengeVerifyResult,
  ChannelAvailability,
  ContentSocialState,
  ContentTargetRef,
  CurrentUserProfile,
  PasswordCapability,
  PasswordIdentifierChannel,
  PrivacyVisibility,
  ProductAccessMode,
  ProductAccessState,
  ProductAccessStatus,
  PublishedWorkItem,
  RegistrationCapability,
  UploadedOwnedMedia,
  WorkAuthorship,
  WorkAuthorshipKind,
  WorkMediaItem,
  WorkVisibility
} from '../models/AuthProfileModels';

const ACCESS_STATUSES: ReadonlyArray<ProductAccessStatus> = ['granted', 'sign_in_required', 'restricted', 'unknown'];
const ACCESS_MODES: ReadonlyArray<ProductAccessMode> = ['public', 'closed_beta', 'unknown'];
const CAPABILITY_PROFILES: ReadonlyArray<AuthCapabilityProfile> = [
  'full-local',
  'email-first',
  'password-only',
  'disabled',
  'unknown'
];
const FACTOR_STATES: ReadonlyArray<AuthFactorStatus> = ['unbound', 'verified', 'unavailable', 'pending', 'unknown'];
const VERIFY_OUTCOMES: ReadonlyArray<ChallengeVerifyOutcome> = [
  'signed_in',
  'registration_required',
  'password_reset_required',
  'already_registered',
  'reauthenticated',
  'unknown'
];
const MEDIA_TYPES: ReadonlyArray<MediaContentType> = ['image/webp', 'image/jpeg', 'unknown'];
const WORK_VISIBILITIES: ReadonlyArray<WorkVisibility> = ['public', 'self', 'unknown'];
const AUTHORSHIP_KINDS: ReadonlyArray<WorkAuthorshipKind> = ['original', 'copy_practice', 'material_sharing', 'unknown'];

function asRec(value: Object | null | undefined): JsonRecord | undefined {
  if (value === undefined || value === null || typeof value !== 'object' || Array.isArray(value)) {
    return undefined;
  }
  return value as JsonRecord;
}

function asArr(value: Object | null | undefined): Object[] {
  return Array.isArray(value) ? (value as Object[]) : [];
}

function decodeRenditionList(raw: Object | null | undefined): MediaRendition[] {
  const arr = asArr(raw);
  const out: MediaRendition[] = [];
  for (let i = 0; i < arr.length; i++) {
    const rec = asRec(arr[i]);
    if (rec === undefined) {
      continue;
    }
    const src = readOptionalString(rec, 'src');
    const width = readOptionalNumber(rec, 'width');
    const height = readOptionalNumber(rec, 'height');
    if (src === undefined || width === undefined || height === undefined || width <= 0 || height <= 0) {
      continue;
    }
    const contentType = readEnumWithUnknown<MediaContentType>(rec, 'contentType', MEDIA_TYPES, 'unknown');
    out.push({ src, width, height, contentType });
  }
  return out;
}

function decodeFeedFramingObj(raw: Object | null | undefined): MediaFeedFraming | undefined {
  const rec = asRec(raw);
  if (rec === undefined) {
    return undefined;
  }
  const fit = readOptionalString(rec, 'fit');
  if (fit === 'contain') {
    return { fit: 'contain', y: 0.5 };
  }
  if (fit === 'cover') {
    const y = readOptionalNumber(rec, 'y') ?? 0.5;
    return { fit: 'cover', y: Math.max(0, Math.min(1, y)) };
  }
  return undefined;
}

function decodeChannelAvailability(raw: Object | null | undefined): ChannelAvailability {
  const rec = asRec(raw);
  if (rec === undefined) {
    return { available: false, reason: undefined };
  }
  return {
    available: readOptionalBoolean(rec, 'available') ?? false,
    reason: readOptionalString(rec, 'reason')
  };
}

function decodeCapabilitiesRecord(rec: JsonRecord): AuthCapabilities {
  let password: PasswordCapability | undefined = undefined;
  const pwdRec = asRec(rec['password']);
  if (pwdRec !== undefined) {
    const rawIds = asArr(pwdRec['identifiers']);
    const identifiers: PasswordIdentifierChannel[] = [];
    for (let i = 0; i < rawIds.length; i++) {
      const idVal = rawIds[i];
      if (idVal === 'email' || idVal === 'phone' || idVal === 'handle') {
        identifiers.push(idVal as PasswordIdentifierChannel);
      }
    }
    password = {
      available: readOptionalBoolean(pwdRec, 'available') ?? false,
      identifiers,
      reason: readOptionalString(pwdRec, 'reason')
    };
  }

  let registration: RegistrationCapability | undefined = undefined;
  const regRec = asRec(rec['registration']);
  if (regRec !== undefined) {
    let agreementVersion: string | undefined = undefined;
    const agreeRec = asRec(regRec['agreement']);
    if (agreeRec !== undefined) {
      agreementVersion = readOptionalString(agreeRec, 'version');
    } else {
      agreementVersion = readOptionalString(regRec, 'agreement');
    }
    registration = {
      available: readOptionalBoolean(regRec, 'available') ?? false,
      invitationRequired: readOptionalBoolean(regRec, 'invitationRequired') ?? false,
      agreementVersion,
      reason: readOptionalString(regRec, 'reason')
    };
  }

  return {
    developmentOnly: readOptionalBoolean(rec, 'developmentOnly') ?? false,
    profile: readEnumWithUnknown<AuthCapabilityProfile>(rec, 'profile', CAPABILITY_PROFILES, 'unknown'),
    email: decodeChannelAvailability(rec['email']),
    phone: decodeChannelAvailability(rec['phone']),
    password,
    registration
  };
}

function decodeFactorRecord(raw: Object | null | undefined, fallbackChannel: AuthChannel): AuthFactorState {
  const rec = asRec(raw);
  if (rec === undefined) {
    return { channel: fallbackChannel, masked: undefined, state: 'unknown', usable: false, version: 0 };
  }
  const ch = readOptionalString(rec, 'channel');
  const channel: AuthChannel = ch === 'email' || ch === 'phone' ? ch : fallbackChannel;
  return {
    channel,
    masked: readOptionalString(rec, 'masked'),
    state: readEnumWithUnknown<AuthFactorStatus>(rec, 'state', FACTOR_STATES, 'unknown'),
    usable: readOptionalBoolean(rec, 'usable') ?? false,
    version: readOptionalNumber(rec, 'version') ?? 0
  };
}

function decodeSessionRecord(raw: Object | null | undefined): AuthSessionPayload | undefined {
  const rec = asRec(raw);
  if (rec === undefined) {
    return undefined;
  }
  const cred = readOptionalString(rec, 'token');
  const expiresAt = readOptionalString(rec, 'expiresAt');
  const profRec = asRec(rec['profile']);
  if (cred === undefined || expiresAt === undefined || profRec === undefined) {
    return undefined;
  }
  const id = readOptionalString(profRec, 'id');
  const handle = readOptionalString(profRec, 'handle');
  const displayName = readOptionalString(profRec, 'displayName');
  if (id === undefined || handle === undefined || displayName === undefined) {
    return undefined;
  }
  return {
    credentialValue: cred,
    expiresAt,
    profile: {
      id,
      handle,
      displayName,
      studioName: readOptionalString(profRec, 'studioName')
    }
  };
}

function decodeAuthorMediaRecord(raw: Object | null | undefined): AuthorMediaAsset | undefined {
  const rec = asRec(raw);
  if (rec === undefined) {
    return undefined;
  }
  const id = readOptionalString(rec, 'id');
  const src = readOptionalString(rec, 'src');
  const width = readOptionalNumber(rec, 'width');
  const height = readOptionalNumber(rec, 'height');
  if (id === undefined || src === undefined || width === undefined || height === undefined) {
    return undefined;
  }
  return {
    id,
    src,
    width,
    height,
    renditions: decodeRenditionList(rec['renditions'])
  };
}

function decodePrivacySettings(raw: Object | null | undefined): AuthorPrivacySettings {
  const rec = asRec(raw);
  const readVis = (k: string): PrivacyVisibility =>
    rec !== undefined && readOptionalString(rec, k) === 'private' ? 'private' : 'public';
  return {
    favorites: readVis('favorites'),
    likes: readVis('likes'),
    followers: readVis('followers'),
    following: readVis('following')
  };
}

export function decodeWorkMediaRecord(raw: Object | null | undefined): WorkMediaItem | undefined {
  const mRec = asRec(raw);
  if (mRec === undefined) {
    return undefined;
  }
  const mId = readOptionalString(mRec, 'id');
  const src = readOptionalString(mRec, 'src');
  const width = readOptionalNumber(mRec, 'width');
  const height = readOptionalNumber(mRec, 'height');
  if (mId === undefined || src === undefined || width === undefined || height === undefined) {
    return undefined;
  }
  return {
    id: mId,
    kind: readOptionalString(mRec, 'kind') ?? 'image',
    src,
    motionSrc: readOptionalString(mRec, 'motionSrc'),
    width,
    height,
    hasAudio: readOptionalBoolean(mRec, 'hasAudio') ?? false,
    placeholderColor: readOptionalString(mRec, 'placeholderColor'),
    renditions: decodeRenditionList(mRec['renditions']),
    feed: decodeFeedFramingObj(mRec['feed'])
  };
}

function decodeWorkItemRecord(rec: JsonRecord): PublishedWorkItem | undefined {
  const id = readOptionalString(rec, 'id');
  const authorId = readOptionalString(rec, 'authorId');
  const authorName = readOptionalString(rec, 'authorName');
  if (id === undefined || authorId === undefined || authorName === undefined) {
    return undefined;
  }
  const rawMedia = asArr(rec['media']);
  const media: WorkMediaItem[] = [];
  for (let i = 0; i < rawMedia.length; i++) {
    const decoded = decodeWorkMediaRecord(rawMedia[i]);
    if (decoded !== undefined) {
      media.push(decoded);
    }
  }

  let authorship: WorkAuthorship | undefined = undefined;
  const authRec = asRec(rec['authorship']);
  if (authRec !== undefined) {
    authorship = {
      kind: readEnumWithUnknown<WorkAuthorshipKind>(authRec, 'kind', AUTHORSHIP_KINDS, 'unknown'),
      originalAuthor: readOptionalString(authRec, 'originalAuthor'),
      referenceTitle: readOptionalString(authRec, 'referenceTitle'),
      sourceNote: readOptionalString(authRec, 'sourceNote')
    };
  }

  return {
    id,
    authorId,
    authorName,
    authorStudioName: readOptionalString(rec, 'authorStudioName'),
    title: readOptionalString(rec, 'title') ?? '',
    text: readOptionalString(rec, 'text') ?? '',
    available: readOptionalBoolean(rec, 'available') ?? true,
    canEdit: readOptionalBoolean(rec, 'canEdit') ?? false,
    publiclyVisible: readOptionalBoolean(rec, 'publiclyVisible') ?? true,
    visibility: readEnumWithUnknown<WorkVisibility>(rec, 'visibility', WORK_VISIBILITIES, 'unknown'),
    version: readOptionalNumber(rec, 'version') ?? 1,
    firstPublishedAt: readOptionalString(rec, 'firstPublishedAt'),
    editedAt: readOptionalString(rec, 'editedAt'),
    trashedAt: readOptionalString(rec, 'trashedAt'),
    coverMediaId: readOptionalString(rec, 'coverMediaId'),
    coverSrc: readOptionalString(rec, 'coverSrc'),
    coverFeed: decodeFeedFramingObj(rec['coverFeed']),
    coverRenditions: decodeRenditionList(rec['coverRenditions']),
    authorship,
    media
  };
}

export function decodeProductAccess(rawJson: string): DecodeResult<ProductAccessState> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ProductAccessState>(root.failureCategory ?? 'INVALID_JSON');
  }
  return decodeOk<ProductAccessState>({
    access: readEnumWithUnknown<ProductAccessStatus>(root.value, 'access', ACCESS_STATUSES, 'unknown'),
    mode: readEnumWithUnknown<ProductAccessMode>(root.value, 'mode', ACCESS_MODES, 'unknown')
  });
}

export function decodeAuthCapabilities(rawJson: string): DecodeResult<AuthCapabilities> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<AuthCapabilities>(root.failureCategory ?? 'INVALID_JSON');
  }
  return decodeOk<AuthCapabilities>(decodeCapabilitiesRecord(root.value));
}

export function decodeAuthAccountSecurity(rawJson: string): DecodeResult<AuthAccountSecurity> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<AuthAccountSecurity>(root.failureCategory ?? 'INVALID_JSON');
  }
  const userIdRes = readRequiredString(root.value, 'userId');
  if (!userIdRes.ok || userIdRes.value === undefined) {
    return decodeFail<AuthAccountSecurity>('MISSING_REQUIRED_FIELD', 'userId');
  }
  const capRec = asRec(root.value['capabilities']);
  return decodeOk<AuthAccountSecurity>({
    userId: userIdRes.value,
    email: decodeFactorRecord(root.value['email'], 'email'),
    phone: decodeFactorRecord(root.value['phone'], 'phone'),
    capabilities: capRec !== undefined
      ? decodeCapabilitiesRecord(capRec)
      : {
          developmentOnly: false,
          profile: 'unknown',
          email: { available: false, reason: undefined },
          phone: { available: false, reason: undefined },
          password: undefined,
          registration: undefined
        }
  });
}

export function decodeChallengeCreateResponse(rawJson: string): DecodeResult<ChallengeCreateResponse> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ChallengeCreateResponse>(root.failureCategory ?? 'INVALID_JSON');
  }
  const idRes = readRequiredString(root.value, 'challengeId');
  const maskedRes = readRequiredString(root.value, 'maskedTarget');
  const resendRes = readRequiredString(root.value, 'resendAvailableAt');
  if (!idRes.ok || idRes.value === undefined || !maskedRes.ok || maskedRes.value === undefined || !resendRes.ok || resendRes.value === undefined) {
    return decodeFail<ChallengeCreateResponse>('MISSING_REQUIRED_FIELD', 'challengeId');
  }
  return decodeOk<ChallengeCreateResponse>({
    challengeId: idRes.value,
    continuationCredential: readOptionalString(root.value, 'continuationToken'),
    maskedTarget: maskedRes.value,
    resendAvailableAt: resendRes.value
  });
}

export function decodeChallengeVerifyResult(rawJson: string): DecodeResult<ChallengeVerifyResult> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ChallengeVerifyResult>(root.failureCategory ?? 'INVALID_JSON');
  }
  const outcome = readEnumWithUnknown<ChallengeVerifyOutcome>(root.value, 'outcome', VERIFY_OUTCOMES, 'unknown');
  const rawCh = readOptionalString(root.value, 'channel');
  const channel: AuthChannel | undefined = rawCh === 'email' || rawCh === 'phone' ? rawCh : undefined;
  return decodeOk<ChallengeVerifyResult>({
    outcome,
    session: decodeSessionRecord(root.value['session']),
    handoffCredential: readOptionalString(root.value, 'handoffToken'),
    reauthCredential: readOptionalString(root.value, 'reauthToken'),
    channel,
    maskedTarget: readOptionalString(root.value, 'maskedTarget')
  });
}

export function decodeAuthSessionEnvelope(rawJson: string): DecodeResult<AuthSessionPayload> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<AuthSessionPayload>(root.failureCategory ?? 'INVALID_JSON');
  }
  const session = decodeSessionRecord(root.value['session']);
  if (session === undefined) {
    return decodeFail<AuthSessionPayload>('MISSING_REQUIRED_FIELD', 'session');
  }
  return decodeOk<AuthSessionPayload>(session);
}

export function decodeAuthFactorMutationResponse(rawJson: string): DecodeResult<AuthFactorMutationResponse> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<AuthFactorMutationResponse>(root.failureCategory ?? 'INVALID_JSON');
  }
  const session = decodeSessionRecord(root.value['session']);
  const acctRec = asRec(root.value['account']);
  if (session === undefined || acctRec === undefined) {
    return decodeFail<AuthFactorMutationResponse>('MISSING_REQUIRED_FIELD', 'account');
  }
  const userId = readOptionalString(acctRec, 'userId');
  if (userId === undefined) {
    return decodeFail<AuthFactorMutationResponse>('MISSING_REQUIRED_FIELD', 'userId');
  }
  const capRec = asRec(acctRec['capabilities']);
  return decodeOk<AuthFactorMutationResponse>({
    outcome: readOptionalString(root.value, 'outcome') ?? 'updated',
    session,
    account: {
      userId,
      email: decodeFactorRecord(acctRec['email'], 'email'),
      phone: decodeFactorRecord(acctRec['phone'], 'phone'),
      capabilities: capRec !== undefined
        ? decodeCapabilitiesRecord(capRec)
        : {
            developmentOnly: false,
            profile: 'unknown',
            email: { available: false, reason: undefined },
            phone: { available: false, reason: undefined },
            password: undefined,
            registration: undefined
          }
    }
  });
}

export function decodePasswordResetResponse(rawJson: string): DecodeResult<boolean> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<boolean>(root.failureCategory ?? 'INVALID_JSON');
  }
  return decodeOk<boolean>(readOptionalBoolean(root.value, 'reset') ?? false);
}

export function decodeCurrentUser(rawJson: string): DecodeResult<CurrentUserProfile> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<CurrentUserProfile>(root.failureCategory ?? 'INVALID_JSON');
  }
  const id = readOptionalString(root.value, 'id');
  const handle = readOptionalString(root.value, 'handle');
  const displayName = readOptionalString(root.value, 'displayName');
  if (id === undefined || handle === undefined || displayName === undefined) {
    return decodeFail<CurrentUserProfile>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<CurrentUserProfile>({
    id,
    handle,
    displayName,
    studioName: readOptionalString(root.value, 'studioName')
  });
}

export function decodeAuthorProfile(rawJson: string): DecodeResult<AuthorProfile> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<AuthorProfile>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rec = root.value;
  const id = readOptionalString(rec, 'id');
  const handle = readOptionalString(rec, 'handle');
  const displayName = readOptionalString(rec, 'displayName');
  if (id === undefined || handle === undefined || displayName === undefined) {
    return decodeFail<AuthorProfile>('MISSING_REQUIRED_FIELD', 'id');
  }
  const totalsRec = asRec(rec['totals']);
  return decodeOk<AuthorProfile>({
    id,
    handle,
    displayName,
    bio: readOptionalString(rec, 'bio') ?? '',
    studioName: readOptionalString(rec, 'studioName'),
    studioNameSuffix: readOptionalString(rec, 'studioNameSuffix'),
    ipLocation: readOptionalString(rec, 'ipLocation'),
    isOwner: readOptionalBoolean(rec, 'isOwner') ?? false,
    following: readOptionalBoolean(rec, 'following') ?? false,
    nextAvatarChangeAt: readOptionalString(rec, 'nextAvatarChangeAt'),
    avatar: decodeAuthorMediaRecord(rec['avatar']),
    background: decodeAuthorMediaRecord(rec['background']),
    privacy: decodePrivacySettings(rec['privacy']),
    totals: {
      works: totalsRec !== undefined ? (readOptionalNumber(totalsRec, 'works') ?? 0) : 0,
      favorites: totalsRec !== undefined ? readOptionalNumber(totalsRec, 'favorites') : undefined,
      likes: totalsRec !== undefined ? readOptionalNumber(totalsRec, 'likes') : undefined,
      followers: totalsRec !== undefined ? readOptionalNumber(totalsRec, 'followers') : undefined,
      following: totalsRec !== undefined ? readOptionalNumber(totalsRec, 'following') : undefined
    }
  });
}

export function decodeAuthorRelationshipPage(rawJson: string): DecodeResult<AuthorRelationshipPage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<AuthorRelationshipPage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rawItems = asArr(root.value['items']);
  const items: AuthorRelationshipItem[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec === undefined) {
      continue;
    }
    const id = readOptionalString(rec, 'id');
    const handle = readOptionalString(rec, 'handle');
    const displayName = readOptionalString(rec, 'displayName');
    if (id === undefined || handle === undefined || displayName === undefined) {
      continue;
    }
    items.push({
      id,
      handle,
      displayName,
      studioName: readOptionalString(rec, 'studioName'),
      avatar: decodeAuthorMediaRecord(rec['avatar'])
    });
  }
  return decodeOk<AuthorRelationshipPage>({
    items,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? items.length,
    total: readOptionalNumber(root.value, 'total') ?? items.length
  });
}

export function decodeAuthorWorksPage(rawJson: string): DecodeResult<AuthorWorksPage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<AuthorWorksPage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rawItems = asArr(root.value['items']);
  const items: PublishedWorkItem[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec !== undefined) {
      const decoded = decodeWorkItemRecord(rec);
      if (decoded !== undefined) {
        items.push(decoded);
      }
    }
  }
  return decodeOk<AuthorWorksPage>({
    items,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? items.length,
    total: readOptionalNumber(root.value, 'total') ?? items.length
  });
}

export function decodeAuthorContentPage(rawJson: string): DecodeResult<AuthorContentPage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<AuthorContentPage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rawItems = asArr(root.value['items']);
  const items: DiscoverItem[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec !== undefined) {
      const decoded = decodeDiscoverItemRecord(rec);
      if (decoded !== undefined) {
        items.push(decoded);
      }
    }
  }
  return decodeOk<AuthorContentPage>({
    items,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? items.length,
    total: readOptionalNumber(root.value, 'total') ?? items.length
  });
}

export function decodePublishedWork(rawJson: string): DecodeResult<PublishedWorkItem> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<PublishedWorkItem>(root.failureCategory ?? 'INVALID_JSON');
  }
  const work = decodeWorkItemRecord(root.value);
  if (work === undefined) {
    return decodeFail<PublishedWorkItem>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<PublishedWorkItem>(work);
}

export function decodeContentSocialState(rawJson: string): DecodeResult<ContentSocialState> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ContentSocialState>(root.failureCategory ?? 'INVALID_JSON');
  }
  return decodeOk<ContentSocialState>({
    liked: readOptionalBoolean(root.value, 'liked') ?? false,
    favorite: readOptionalBoolean(root.value, 'favorite') ?? false,
    likeCount: readOptionalNumber(root.value, 'likeCount') ?? 0,
    favoriteCount: readOptionalNumber(root.value, 'favoriteCount') ?? 0,
    commentCount: readOptionalNumber(root.value, 'commentCount') ?? 0
  });
}

export function decodeSavedResponse(rawJson: string): DecodeResult<boolean> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<boolean>(root.failureCategory ?? 'INVALID_JSON');
  }
  return decodeOk<boolean>(readOptionalBoolean(root.value, 'saved') ?? false);
}

export function decodeMergeFavoritesResponse(rawJson: string): DecodeResult<ContentTargetRef[]> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ContentTargetRef[]>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rawAck = asArr(root.value['acknowledged']);
  const ack: ContentTargetRef[] = [];
  for (let i = 0; i < rawAck.length; i++) {
    const rec = asRec(rawAck[i]);
    if (rec === undefined) {
      continue;
    }
    const t = readOptionalString(rec, 'type');
    const id = readOptionalString(rec, 'id');
    if ((t === 'catalog' || t === 'work') && id !== undefined && id.length > 0) {
      ack.push({ type: t as DiscoverTargetType, id });
    }
  }
  return decodeOk<ContentTargetRef[]>(ack);
}

export function decodeAvatarChangeResponse(rawJson: string): DecodeResult<string> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<string>(root.failureCategory ?? 'INVALID_JSON');
  }
  const nextAt = readRequiredString(root.value, 'nextChangeAt');
  if (!nextAt.ok || nextAt.value === undefined) {
    return decodeFail<string>('MISSING_REQUIRED_FIELD', 'nextChangeAt');
  }
  return decodeOk<string>(nextAt.value);
}

export function decodeUploadedOwnedMedia(rawJson: string): DecodeResult<UploadedOwnedMedia> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<UploadedOwnedMedia>(root.failureCategory ?? 'INVALID_JSON');
  }
  const id = readOptionalString(root.value, 'id');
  const src = readOptionalString(root.value, 'src');
  const width = readOptionalNumber(root.value, 'width');
  const height = readOptionalNumber(root.value, 'height');
  if (id === undefined || src === undefined || width === undefined || height === undefined) {
    return decodeFail<UploadedOwnedMedia>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<UploadedOwnedMedia>({
    id,
    src,
    width,
    height,
    renditions: decodeRenditionList(root.value['renditions'])
  });
}
