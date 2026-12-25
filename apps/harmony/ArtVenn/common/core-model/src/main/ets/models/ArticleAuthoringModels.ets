import {
  ArticleDocument,
  ArticleBlock,
  ArticleMediaReference
} from './TimelineEditorialModels';
import { PublishingMediaItem } from './PublishingModels';

export type ArticleDraftStatus = 'draft' | 'pending' | 'published' | 'withdrawn';

export interface ArticleDraft {
  readonly id: string;
  readonly ownerId: string;
  readonly version: number;
  readonly title: string;
  readonly coverRefId: string | null;
  readonly document: ArticleDocument;
  readonly status: ArticleDraftStatus;
  readonly publicVersion: number | null;
  readonly updatedAt: string;
  readonly fingerprint: string;
}

export interface ArticleDraftSummary {
  readonly id: string;
  readonly ownerId: string;
  readonly version: number;
  readonly title: string;
  readonly coverRefId: string | null;
  readonly status: ArticleDraftStatus;
  readonly publicVersion: number | null;
  readonly updatedAt: string;
  readonly fingerprint: string;
}

export interface ArticleDraftPage {
  readonly items: ReadonlyArray<ArticleDraftSummary>;
  readonly nextCursor: string | null;
}

export interface CreateArticleDraftCommand {
  readonly requestId: string;
  readonly title: string;
  readonly coverRefId: string | null;
  readonly document: ArticleDocument;
}

export interface UpdateArticleDraftCommand {
  readonly requestId: string;
  readonly expectedVersion: number;
  readonly title: string;
  readonly coverRefId: string | null;
  readonly document: ArticleDocument;
}

export interface DeleteArticleDraftCommand {
  readonly requestId: string;
  readonly expectedVersion: number;
}

export interface ArticleDraftDeletionResult {
  readonly id: string;
  readonly deleted: boolean;
  readonly publicVersion: number | null;
}

export interface ArticleCandidateCommand {
  readonly requestId: string;
  readonly expectedVersion: number;
  readonly fingerprint: string;
}

export type ArticleValidationIssueCode =
  | 'media_unavailable'
  | 'media_not_ready'
  | 'catalog_unavailable'
  | 'title_required'
  | 'cover_unavailable'
  | 'unknown';

export interface ArticleValidationIssue {
  readonly code: ArticleValidationIssueCode;
  readonly path: ReadonlyArray<string>;
}

export interface ArticleValidationResult {
  readonly id: string;
  readonly version: number;
  readonly fingerprint: string;
  readonly valid: boolean;
  readonly issues: ReadonlyArray<ArticleValidationIssue>;
}

export interface ArticlePreview {
  readonly draft: ArticleDraft;
  readonly validation: ArticleValidationResult;
}

export type ArticlePublicationStatus = 'pending' | 'published';

export interface ArticlePublishResult {
  readonly requestId: string;
  readonly status: ArticlePublicationStatus;
  readonly draft: ArticleDraft;
}

export type ArticleBlockEditType = 'insert' | 'replace' | 'remove' | 'move';

export interface ArticleBlockEdit {
  readonly type: ArticleBlockEditType;
  readonly afterBlockId?: string | null;
  readonly block?: ArticleBlock;
  readonly blockId?: string;
}

export interface ArticleBlockEditsCommand {
  readonly requestId: string;
  readonly expectedVersion: number;
  readonly edits: ReadonlyArray<ArticleBlockEdit>;
}

export interface ArticleOwnMediaPage {
  readonly items: ReadonlyArray<PublishingMediaItem>;
  readonly nextCursor: string | null;
}

// ---------------------------------------------------------------------------
// AI Agent OAuth Consent, Candidate Approvals & Connections (HD10)
// ---------------------------------------------------------------------------

export type ArticleAuthoringScope = 'artvenn:article:draft' | 'artvenn:article:publish';
export type ArticleGrantEnvironment = 'development' | 'production';
export type ArticleGrantStatus = 'authorized' | 'revoked';

export interface ArticleAuthoringGrant {
  readonly id: string;
  readonly ownerId: string;
  readonly clientId: string;
  readonly environment: ArticleGrantEnvironment;
  readonly issuer: string;
  readonly resource: string;
  readonly scopes: ReadonlyArray<ArticleAuthoringScope>;
  readonly generation: number;
  readonly status: ArticleGrantStatus;
  readonly consentedAt: string;
  readonly revokedAt: string | null;
}

export interface ArticleAuthoringConnections {
  readonly items: ReadonlyArray<ArticleAuthoringGrant>;
}

export interface CreateArticleAuthoringGrantCommand {
  readonly requestId: string;
  readonly interactionUid: string;
  readonly consentTicket: string;
  readonly scopes: ReadonlyArray<ArticleAuthoringScope>;
}

export interface ArticleConsentReview {
  readonly interactionUid: string;
  readonly clientId: string;
  readonly clientLabel: string;
  readonly redirectUris: ReadonlyArray<string>;
  readonly resource: string;
  readonly scopes: ReadonlyArray<ArticleAuthoringScope>;
  readonly expiresAt: string;
  readonly consentTicket: string;
}

export type ArticleConsentDecisionKind = 'approve' | 'deny';

export interface ArticleConsentDecision {
  readonly decision: ArticleConsentDecisionKind;
  readonly resumeUrl: string;
}

export interface RevokeArticleAuthoringGrantCommand {
  readonly requestId: string;
  readonly expectedGeneration: number;
}

export interface ArticleApprovalCandidate {
  readonly connectionId: string;
  readonly articleId: string;
  readonly expectedVersion: number;
  readonly fingerprint: string;
}

export interface ArticleApprovalChanges {
  readonly titleChanged: boolean;
  readonly coverChanged: boolean;
  readonly referencesChanged: boolean;
  readonly galleriesChanged: boolean;
  readonly addedBlocks: number;
  readonly removedBlocks: number;
  readonly changedBlocks: number;
}

export interface ArticleApprovalReview {
  readonly preview: ArticlePreview;
  readonly connection: ArticleAuthoringGrant;
  readonly publishedVersion: number | null;
  readonly changes: ArticleApprovalChanges;
  readonly reviewTicket: string;
}

export interface ArticleCandidateApprovalSubmission {
  readonly requestId: string;
  readonly connectionId: string;
  readonly articleId: string;
  readonly expectedVersion: number;
  readonly fingerprint: string;
  readonly reviewTicket: string;
}

export interface ArticleApprovalResult {
  readonly id: string;
  readonly connectionId: string;
  readonly articleId: string;
  readonly expectedVersion: number;
  readonly fingerprint: string;
  readonly generation: number;
  readonly expiresAt: string;
  readonly consumedAt: string | null;
}

export function createEmptyArticleDocument(): ArticleDocument {
  const startBlock: ArticleBlock = {
    id: 'start',
    type: 'paragraph',
    props: {},
    content: [],
    children: []
  };
  const references: Record<string, ArticleMediaReference> = {};
  return {
    format: 'blocknote',
    version: 1,
    blocks: [startBlock],
    references,
    galleries: {}
  };
}
