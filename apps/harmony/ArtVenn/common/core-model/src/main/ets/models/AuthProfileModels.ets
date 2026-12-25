import {
  DiscoverItem,
  DiscoverTargetType,
  MediaFeedFraming,
  MediaRendition
} from './CatalogModels';

/**
 * Pure ArkTS domain models for H2 (Auth, 3-Account Isolation, Security Factors,
 * Public/Own Author Profile, Works Reading, Social State, and Profile Media).
 * Aligned field-for-field with `services/public-api/openapi/openapi.json`.
 */

export type ProductAccessStatus = 'granted' | 'sign_in_required' | 'restricted' | 'unknown';
export type ProductAccessMode = 'public' | 'closed_beta' | 'unknown';

export interface ProductAccessState {
  readonly access: ProductAccessStatus;
  readonly mode: ProductAccessMode;
}

export type AuthChannel = 'email' | 'phone';
export type PasswordIdentifierChannel = 'email' | 'phone' | 'handle';
export type AuthCapabilityProfile = 'full-local' | 'email-first' | 'password-only' | 'disabled' | 'unknown';
export type AuthFactorStatus = 'unbound' | 'verified' | 'unavailable' | 'pending' | 'unknown';
export type ChallengePurpose =
  | 'sign_in'
  | 'register'
  | 'link'
  | 'replace'
  | 'reauthenticate'
  | 'password_reset';

export interface ChannelAvailability {
  readonly available: boolean;
  readonly reason: string | undefined;
}

export interface PasswordCapability {
  readonly available: boolean;
  readonly identifiers: ReadonlyArray<PasswordIdentifierChannel>;
  readonly reason: string | undefined;
}

export interface RegistrationCapability {
  readonly available: boolean;
  readonly invitationRequired: boolean;
  readonly agreementVersion: string | undefined;
  readonly reason: string | undefined;
}

export interface AuthCapabilities {
  readonly developmentOnly: boolean;
  readonly profile: AuthCapabilityProfile;
  readonly email: ChannelAvailability;
  readonly phone: ChannelAvailability;
  readonly password: PasswordCapability | undefined;
  readonly registration: RegistrationCapability | undefined;
}

export interface AuthFactorState {
  readonly channel: AuthChannel;
  readonly masked: string | undefined;
  readonly state: AuthFactorStatus;
  readonly usable: boolean;
  readonly version: number;
}

export interface AuthAccountSecurity {
  readonly userId: string;
  readonly email: AuthFactorState;
  readonly phone: AuthFactorState;
  readonly capabilities: AuthCapabilities;
}

export interface ChallengeCreateRequest {
  readonly channel: AuthChannel;
  readonly purpose: ChallengePurpose;
  readonly idempotencyKey: string;
  readonly identifier?: string;
  readonly invitationCode?: string;
  readonly reauthCredential?: string;
}

export interface ChallengeCreateResponse {
  readonly challengeId: string;
  readonly continuationCredential: string | undefined;
  readonly maskedTarget: string;
  readonly resendAvailableAt: string;
}

export interface AuthSessionProfile {
  readonly id: string;
  readonly handle: string;
  readonly displayName: string;
  readonly studioName: string | undefined;
}

export interface AuthSessionPayload {
  readonly credentialValue: string;
  readonly expiresAt: string;
  readonly profile: AuthSessionProfile;
}

export type ChallengeVerifyOutcome =
  | 'signed_in'
  | 'registration_required'
  | 'password_reset_required'
  | 'already_registered'
  | 'reauthenticated'
  | 'unknown';

export interface ChallengeVerifyResult {
  readonly outcome: ChallengeVerifyOutcome;
  readonly session: AuthSessionPayload | undefined;
  readonly handoffCredential: string | undefined;
  readonly reauthCredential: string | undefined;
  readonly channel: AuthChannel | undefined;
  readonly maskedTarget: string | undefined;
}

export interface AuthFactorMutationResponse {
  readonly outcome: string;
  readonly account: AuthAccountSecurity;
  readonly session: AuthSessionPayload;
}

export interface PasswordSignInRequest {
  readonly channel: PasswordIdentifierChannel;
  readonly identifier: string;
  readonly password: string;
  readonly idempotencyKey: string;
}

export interface PasswordResetRequest {
  readonly handoffCredential: string;
  readonly password: string;
  readonly idempotencyKey: string;
}

export interface RegisterAccountRequest {
  readonly handoffCredential: string;
  readonly displayName: string;
  readonly agreement: boolean;
  readonly agreementVersion?: string;
  readonly idempotencyKey: string;
  readonly password?: string;
  readonly studioName?: string;
  readonly studioNameSuffix?: string;
}

export interface CompleteAuthFactorRequest {
  readonly challengeId: string;
  readonly code: string;
  readonly continuationCredential: string;
  readonly expectedVersion: number;
  readonly idempotencyKey: string;
  readonly reauthCredential: string;
}

export interface UnlinkAuthFactorRequest {
  readonly channel: AuthChannel;
  readonly expectedVersion: number;
  readonly idempotencyKey: string;
  readonly reauthCredential: string;
}

export interface CurrentUserProfile {
  readonly id: string;
  readonly handle: string;
  readonly displayName: string;
  readonly studioName: string | undefined;
}

export type PrivacyVisibility = 'public' | 'private';

export interface AuthorPrivacySettings {
  readonly favorites: PrivacyVisibility;
  readonly likes: PrivacyVisibility;
  readonly followers: PrivacyVisibility;
  readonly following: PrivacyVisibility;
}

export interface AuthorProfileTotals {
  readonly works: number;
  readonly favorites: number | undefined;
  readonly likes: number | undefined;
  readonly followers: number | undefined;
  readonly following: number | undefined;
}

export interface AuthorMediaAsset {
  readonly id: string;
  readonly src: string;
  readonly width: number;
  readonly height: number;
  readonly renditions: ReadonlyArray<MediaRendition>;
}

export interface AuthorProfile {
  readonly id: string;
  readonly handle: string;
  readonly displayName: string;
  readonly bio: string;
  readonly studioName: string | undefined;
  readonly studioNameSuffix: string | undefined;
  readonly ipLocation: string | undefined;
  readonly isOwner: boolean;
  readonly following: boolean;
  readonly nextAvatarChangeAt: string | undefined;
  readonly avatar: AuthorMediaAsset | undefined;
  readonly background: AuthorMediaAsset | undefined;
  readonly privacy: AuthorPrivacySettings;
  readonly totals: AuthorProfileTotals;
}

export interface AuthorRelationshipItem {
  readonly id: string;
  readonly handle: string;
  readonly displayName: string;
  readonly studioName: string | undefined;
  readonly avatar: AuthorMediaAsset | undefined;
}

export interface AuthorRelationshipPage {
  readonly items: ReadonlyArray<AuthorRelationshipItem>;
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
}

export type WorkAuthorshipKind = 'original' | 'copy_practice' | 'material_sharing' | 'unknown';

export interface WorkAuthorship {
  readonly kind: WorkAuthorshipKind;
  readonly originalAuthor: string | undefined;
  readonly referenceTitle: string | undefined;
  readonly sourceNote: string | undefined;
}

export interface WorkMediaItem {
  readonly id: string;
  readonly kind: string;
  readonly src: string;
  readonly motionSrc: string | undefined;
  readonly width: number;
  readonly height: number;
  readonly hasAudio: boolean;
  readonly placeholderColor: string | undefined;
  readonly renditions: ReadonlyArray<MediaRendition>;
  readonly feed: MediaFeedFraming | undefined;
}

export type WorkVisibility = 'public' | 'self' | 'unknown';

export interface PublishedWorkItem {
  readonly id: string;
  readonly authorId: string;
  readonly authorName: string;
  readonly authorStudioName: string | undefined;
  readonly title: string;
  readonly text: string;
  readonly available: boolean;
  readonly canEdit: boolean;
  readonly publiclyVisible: boolean;
  readonly visibility: WorkVisibility;
  readonly version: number;
  readonly firstPublishedAt: string | undefined;
  readonly editedAt: string | undefined;
  readonly trashedAt: string | undefined;
  readonly coverMediaId: string | undefined;
  readonly coverSrc: string | undefined;
  readonly coverFeed: MediaFeedFraming | undefined;
  readonly coverRenditions: ReadonlyArray<MediaRendition>;
  readonly authorship: WorkAuthorship | undefined;
  readonly media: ReadonlyArray<WorkMediaItem>;
}

export interface AuthorWorksPage {
  readonly items: ReadonlyArray<PublishedWorkItem>;
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
}

export interface AuthorContentPage {
  readonly items: ReadonlyArray<DiscoverItem>;
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
}

export interface ContentSocialState {
  readonly liked: boolean;
  readonly favorite: boolean;
  readonly likeCount: number;
  readonly favoriteCount: number;
  readonly commentCount: number;
}

export interface ContentTargetRef {
  readonly type: DiscoverTargetType;
  readonly id: string;
}

export interface UpdateOwnProfileRequest {
  readonly displayName: string;
  readonly bio: string;
  readonly studioName?: string;
  readonly studioNameSuffix?: string;
  readonly requestId: string;
}

export interface UploadedOwnedMedia {
  readonly id: string;
  readonly src: string;
  readonly width: number;
  readonly height: number;
  readonly renditions: ReadonlyArray<MediaRendition>;
}

export type AccountSlotStatus = 'active' | 'reauth_required';

export interface AccountSessionSlot {
  readonly accountId: string;
  readonly handle: string;
  readonly displayName: string;
  readonly studioName: string | undefined;
  readonly expiresAt: string;
  readonly status: AccountSlotStatus;
}

let uuidCounter: number = 1;

/** Deterministic-safe RFC 4122 v4 UUID generator for `idempotencyKey` and `requestId`. */
export function generateRequestUuid(): string {
  uuidCounter = (uuidCounter + 1) & 0x7FFFFFFF;
  const nowHex = ((Date.now() & 0xFFFFFFFF) >>> 0).toString(16).padStart(8, '0');
  const r1 = (Math.floor(Math.random() * 0x10000) >>> 0).toString(16).padStart(4, '0');
  const r2 = ((0x4000 | Math.floor(Math.random() * 0x1000)) >>> 0).toString(16).padStart(4, '0');
  const r3 = ((0x8000 | Math.floor(Math.random() * 0x4000)) >>> 0).toString(16).padStart(4, '0');
  const r4 = (((Math.floor(Math.random() * 0x1000000) ^ uuidCounter) & 0xFFFFFF) >>> 0).toString(16).padStart(6, '0');
  const r5 = (Math.floor(Math.random() * 0x1000000) >>> 0).toString(16).padStart(6, '0');
  return `${nowHex}-${r1}-${r2}-${r3}-${r4}${r5}`;
}
