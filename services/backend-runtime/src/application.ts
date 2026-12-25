import { CommunityReportingService } from "@moya/api";
import type {
  CommunityReportingPort,
  CommunityReportingEvidenceStore,
} from "@moya/api";
import { NotificationService } from "@moya/api";
import type { NotificationPort, NotificationWorkerPort } from "@moya/api";
import {
  NotificationSignals,
  NotificationStreams,
} from "./community/notification-stream.js";
import { TimelineSnapshots } from "./community/timeline-snapshots.js";
import {
  createDevelopmentCatalogFixtureQueryPort,
  createDevelopmentCatalogFixtureSearchPort,
  developmentMediaUrlsByObjectKey,
} from "./catalog/development-catalog-fixture.js";
import {
  admittedSessions,
  createProductAccessGate,
  publicProductAccess,
} from "./http/product-access-gate.js";
import { createRouter } from "./http/router.js";

import {
  AnalyticsService,
  ArticleAuthoringService,
  ArticlePublicationOperatorService,
  AuthorCommunityService,
  CatalogCommentService,
  CatalogReadService,
  CommunityModerationService,
  CommunityAuthService,
  CommunitySessionService,
  DirectMessageService,
  EditorialContentReadService,
  PublishingOperatorService,
  ThreadService,
  TimelineOperatorService,
  FeedbackService,
  PublishingTransferRegistry,
  WorkPublishingService,
} from "@moya/api";
import { MappedStorageUrlResolver } from "@moya/image";

import type {
  AnalyticsPort,
  AnalyticsPolicy,
  ArticleAuthoringPort,
  ArticlePublicationOperatorPort,
  AuthorCommunityPort,
  CommunityContentOperatorPort,
  DiscussionPort,
  CommunityDiscoveryPort,
  CatalogPublicationPort,
  CommentAnalysisPort,
  CatalogQueryPort,
  CatalogSearchQueryPort,
  CommunityCommentPort,
  CommunityIdentityPort,
  DirectMessagePort,
  EditorialContentReadPort,
  ThreadPort,
  TimelineOperatorPort,
  TimelinePostsPort,
  FeedbackPort,
  PublishingDirectUploadService,
  PublishingMediaProcessorPort,
  PublishingMediaStorePort,
  PublishingOperatorPort,
  PublishingTransferPolicy,
  StorageUrlResolver,
  WorkPublishingPort,
} from "@moya/api";
import type { ArticleAuthoringGrant } from "@moya/contracts";
import type { CatalogRecipePolicy } from "@moya/contracts/internal/editorial";
import { AI_OPERATOR_LABEL } from "@moya/contracts/internal/admin-mcp";
import type {
  AiOperatorReader,
  AnalyticsInsightsReader,
} from "@moya/contracts/internal/admin-mcp";
import type { NodeEnvironment } from "./config.js";
import type { ArticleDelegationRuntime } from "./community/article-delegation-handler.js";
import type { DevelopmentCatalogRenditions } from "./community/development-catalog-rendition-handler.js";
import type { DevelopmentPublishingDirectUploads } from "./community/development-publishing-direct.js";
import type { createArticleMcpHandler } from "./community/article-mcp.js";
import type { HealthReadinessCheck } from "./health/health-handler.js";
import type { AuthRequestSource } from "./community/auth-request-source.js";
import type { ProductAccessPolicy } from "./http/product-access-gate.js";
import type { CommunityRouterDependencies } from "./http/router.js";
import type { RequestListener } from "node:http";

export interface BackendApplicationOptions {
  readonly reportingPort?: CommunityReportingPort;
  readonly reportingEvidenceStore?: CommunityReportingEvidenceStore;
  readonly onAuthenticated?: (id: string, source: string) => Promise<void>;
  readonly catalogRecipePolicy?: () => Promise<CatalogRecipePolicy>;
  readonly catalogDeliveryReadiness?: import("./community/operator-handler.js").OperatorRouteDependencies["catalogDeliveryReadiness"];
  readonly catalogPublishedRenditions?: import("./community/operator-handler.js").OperatorRouteDependencies["catalogPublishedRenditions"];
  readonly catalogThumbnail?: import("./community/operator-handler.js").OperatorRouteDependencies["catalogThumbnail"];
  /** The App's Catalog render backlog for the pacing of bulk work; absent answers 503. */
  readonly catalogRenderBacklog?: import("./community/operator-handler.js").OperatorRouteDependencies["catalogRenderBacklog"];
  readonly analytics?: {
    readonly port: AnalyticsPort;
    readonly policy: AnalyticsPolicy;
    readonly insights?: AnalyticsInsightsReader;
    readonly source?: AuthRequestSource;
  };
  /**
   * Who may reach product content and commands. Absent means `public`; the
   * production composition root always supplies an explicit policy.
   */
  readonly productAccess?: ProductAccessPolicy;
  readonly notificationPort?: NotificationPort;
  readonly notificationWorkerPort?: NotificationWorkerPort;
  readonly notificationSignals?: NotificationSignals;
  readonly nodeEnv: NodeEnvironment;
  readonly catalogQueryPort?: CatalogQueryPort;
  readonly catalogSearchQueryPort?: CatalogSearchQueryPort;
  readonly storageUrlResolver?: StorageUrlResolver;
  readonly healthReadinessCheck?: HealthReadinessCheck;
  /** Backend-owned identity and sessions; without it every credential is unauthenticated. */
  readonly communityIdentityPort?: CommunityIdentityPort;
  /**
   * Real authentication supplied by the composition root. Production rejects
   * Development-only providers; no local provider is used as a fallback.
   */
  readonly authService?: CommunityAuthService;
  /** Validated Web forwarding authority; never generic client forwarding claims. */
  readonly authRequestSource?: AuthRequestSource;
  readonly authorCommunityPort?: AuthorCommunityPort;
  readonly discussionPort?: DiscussionPort;
  readonly contentOperatorPort?: CommunityContentOperatorPort;
  readonly discoveryPort?: CommunityDiscoveryPort;
  /** Comments, moderation and the publication setting; requires the identity port. */
  readonly communityCommentPort?: CommunityCommentPort;
  /** Answers whether a Catalog record is currently published, from the Catalog read side. */
  readonly catalogPublicationPort?: CatalogPublicationPort;
  /** Advisory analysis provider; absent means the boundary reports "not connected". */
  readonly communityAnalysisPort?: CommentAnalysisPort;
  /** The Owner's operator credential; empty leaves the internal subpath closed. */
  readonly communityOperatorCredential?: string;
  /** The AI credential for Catalog work and analytics; empty leaves its routes closed. */
  readonly operatorAiBaseCredential?: string;
  /** The AI credential for community routes; empty leaves its routes closed. */
  readonly operatorAiCommunityCredential?: string;
  /** The AI-only reads; absent, those routes and the self-only check answer 503. */
  readonly aiOperatorReader?: AiOperatorReader;
  /** Work publishing persistence; requires the author port. */
  readonly workPublishingPort?: WorkPublishingPort;
  /** Human Article drafts and publication. */
  readonly articleAuthoringPort?: ArticleAuthoringPort;
  /** One shared authoring service for explicitly configured human and MCP entries. */
  readonly articleDelegation?: {
    readonly environment: ArticleAuthoringGrant["environment"];
    readonly human: ArticleDelegationRuntime;
    readonly mcp: ReturnType<typeof createArticleMcpHandler>;
    readonly resource: string;
  };
  /** Separate staff moderation authority; public humans and Agents cannot compose it. */
  readonly articlePublicationOperatorPort?: ArticlePublicationOperatorPort;
  /** Owner work publishing operations behind the private operator boundary. */
  readonly publishingOperatorPort?: PublishingOperatorPort;
  /** Private media bytes; without it uploads and media reads answer 503. */
  readonly publishingMediaStore?: PublishingMediaStorePort;
  readonly developmentPublishingDirectUploads?: DevelopmentPublishingDirectUploads;
  readonly productionPublishingDirectUploads?: PublishingDirectUploadService;
  /** Derivative processing; without it no media item is accepted (503). */
  readonly publishingMediaProcessor?: PublishingMediaProcessorPort;
  /**
   * Shared with the publishing worker in the same process so cancels and
   * session expiry stop transfers; create it with
   * {@link createPublishingTransferRegistry}. A private registry otherwise.
   */
  readonly publishingTransfers?: PublishingTransferRegistry;
  /** Published editorial content reads from the real read projection. */
  readonly editorialContentPort?: EditorialContentReadPort;
  /** Threads over Works. */
  readonly threadPort?: ThreadPort;
  /**
   * The operator side of the Home timeline (home-timeline-v1); the public read
   * stays on the discovery port. Absent leaves the timeline operator routes
   * unrouted.
   */
  readonly timelineOperatorPort?: TimelineOperatorPort;
  /**
   * Public reads of posts attached to timeline rows (timeline-posts-v1).
   * Absent leaves those routes not found; the author's attach command lives
   * on the work publishing port.
   */
  readonly timelinePostsPort?: TimelinePostsPort;
  /**
   * The finished Home timeline in memory (timeline-fast-load-v1). A
   * composition root that builds it before it listens creates exactly one,
   * passes it here and awaits its `warmUp()`; a private one otherwise.
   */
  readonly timelineSnapshots?: TimelineSnapshots;
  /** Private settings feedback. */
  readonly feedbackPort?: FeedbackPort;
  /** Direct messages. */
  readonly directMessagePort?: DirectMessagePort;
  /** Injected clock for publishing commands; defaults to the system clock. */
  readonly publishingClock?: () => Date;
  /** Upload idle timeout and refusal read window; defaults 120 s and 5 s. */
  readonly publishingTransferPolicy?: Partial<PublishingTransferPolicy>;
  /**
   * Catalog rendition bytes behind the Development delivery URLs (unified
   * media pipeline, PR 1b). Only composed under NODE_ENV=development, for
   * synthetic Development with local storage; ignored otherwise.
   */
  readonly developmentCatalogRenditions?: DevelopmentCatalogRenditions;
}

/**
 * The in-process registry of streaming component uploads. A composition root
 * that also runs the publishing worker creates exactly one, passes it as
 * `publishingTransfers` and hands its `stop(componentIds)` to the worker, so a
 * session the worker expires stops its live transfers early; the port fence
 * refuses their commits in any case. Composition roots never import the
 * application package for this.
 */
export const createPublishingTransferRegistry =
  (): PublishingTransferRegistry => new PublishingTransferRegistry();

const resolveCatalogQueryPort = ({
  nodeEnv,
  catalogQueryPort,
}: BackendApplicationOptions): CatalogQueryPort => {
  if (catalogQueryPort !== undefined) return catalogQueryPort;
  if (nodeEnv !== "production") {
    return createDevelopmentCatalogFixtureQueryPort();
  }

  throw new Error(
    "A CatalogQueryPort must be explicitly provided in production",
  );
};

const resolveStorageUrlResolver = ({
  nodeEnv,
  storageUrlResolver,
}: BackendApplicationOptions): StorageUrlResolver => {
  if (storageUrlResolver !== undefined) return storageUrlResolver;
  if (nodeEnv !== "production") {
    return new MappedStorageUrlResolver(developmentMediaUrlsByObjectKey);
  }

  throw new Error(
    "A StorageUrlResolver must be explicitly provided in production",
  );
};

// Publishing routes require their real ports; operator authority stays separate.
const resolvePublishing = (
  options: BackendApplicationOptions,
): Pick<CommunityRouterDependencies, "publishingService"> =>
  options.authorCommunityPort !== undefined &&
  options.workPublishingPort !== undefined
    ? {
        publishingService: new WorkPublishingService(
          options.workPublishingPort,
          {
            store: options.publishingMediaStore,
            directUploads:
              options.nodeEnv === "development"
                ? options.developmentPublishingDirectUploads?.service
                : options.productionPublishingDirectUploads,
            clock: options.publishingClock,
            processor: options.publishingMediaProcessor,
            transfers: options.publishingTransfers,
            transferPolicy: options.publishingTransferPolicy,
          },
        ),
      }
    : {};

/**
 * The services that record who acted, for one audit label. The Owner's bundle and
 * AI's come from here alike, so a route reaches the same code whoever calls it, and
 * every row it writes names that caller.
 */
const createOperatorServices = (
  label: string,
  options: BackendApplicationOptions,
  communityIdentityPort: CommunityIdentityPort,
  catalogPublicationPort: CatalogPublicationPort,
  catalogReadService: CatalogReadService,
  publishing: Pick<CommunityRouterDependencies, "publishingService">,
): Pick<
  CommunityRouterDependencies,
  | "moderationService"
  | "reportingService"
  | "publishingOperatorService"
  | "articlePublicationOperatorService"
> => ({
  ...(options.communityCommentPort === undefined
    ? {}
    : {
        moderationService: new CommunityModerationService(
          options.communityCommentPort,
          communityIdentityPort,
          catalogPublicationPort,
          {
            operatorLabel: label,
            ...(options.contentOperatorPort
              ? { contentOperatorPort: options.contentOperatorPort }
              : {}),
            ...(options.communityAnalysisPort === undefined
              ? {}
              : { analysisPort: options.communityAnalysisPort }),
          },
        ),
      }),
  ...(options.reportingPort
    ? {
        reportingService: new CommunityReportingService(options.reportingPort, {
          operatorLabel: label,
          ...(options.reportingEvidenceStore
            ? { evidenceStore: options.reportingEvidenceStore }
            : {}),
        }),
      }
    : {}),
  ...(options.publishingOperatorPort !== undefined
    ? {
        publishingOperatorService: new PublishingOperatorService(
          options.publishingOperatorPort,
          {
            operatorLabel: label,
            store: options.publishingMediaStore,
            clock: options.publishingClock,
          },
        ),
      }
    : {}),
  ...(options.articlePublicationOperatorPort !== undefined
    ? {
        articlePublicationOperatorService:
          new ArticlePublicationOperatorService(
            options.articlePublicationOperatorPort,
            {
              operatorLabel: label,
              ...(options.publishingClock === undefined
                ? {}
                : { clock: options.publishingClock }),
              publishing: publishing.publishingService,
              catalog: catalogReadService,
              authorMedia: options.authorCommunityPort,
            },
          ),
      }
    : {}),
});

// Without an identity and comment port no session or comment can exist and no
// community route is composed; the production composition root always wires the
// App-role adapters. The Development sign-in entry itself exists only under
// NODE_ENV=development, and the operator boundary only with a credential.
const resolveCommunity = (
  options: BackendApplicationOptions,
  catalogPublicationPort: CatalogPublicationPort,
  storageUrlResolver: StorageUrlResolver,
  catalogReadService: CatalogReadService,
  productAccess: ProductAccessPolicy,
): CommunityRouterDependencies | undefined => {
  const { nodeEnv, communityIdentityPort, communityCommentPort } = options;
  if (communityIdentityPort === undefined) return undefined;
  if (
    nodeEnv === "production" &&
    options.authService !== undefined &&
    options.authService.capabilities().developmentOnly !== false
  )
    throw new Error("Development authentication is not composed in production");
  const sessionService = new CommunitySessionService(communityIdentityPort);
  const publishing = resolvePublishing(options);
  const threadService =
    options.threadPort !== undefined
      ? new ThreadService(options.threadPort)
      : undefined;
  const feedbackService =
    options.feedbackPort === undefined
      ? undefined
      : new FeedbackService(options.feedbackPort, options.publishingMediaStore);
  const directMessageService =
    options.directMessagePort !== undefined
      ? new DirectMessageService(options.directMessagePort)
      : undefined;
  const articleDelegation =
    nodeEnv === "test" ? undefined : options.articleDelegation;
  if (articleDelegation !== undefined) {
    if (articleDelegation.environment !== nodeEnv)
      throw new Error("Article authority environment must match its runtime");
    if (
      nodeEnv === "production" &&
      (new URL(articleDelegation.resource).protocol !== "https:" ||
        new URL(articleDelegation.human.issuer).protocol !== "https:")
    )
      throw new Error("Production Article delegation requires HTTPS");
  }
  const authorService =
    options.authorCommunityPort === undefined
      ? undefined
      : new AuthorCommunityService(
          options.authorCommunityPort,
          catalogPublicationPort,
          options.discussionPort,
          options.discoveryPort,
          storageUrlResolver,
          options.editorialContentPort === undefined
            ? undefined
            : new EditorialContentReadService(
                options.editorialContentPort,
                storageUrlResolver,
              ),
          threadService,
          directMessageService,
          options.timelinePostsPort,
        );
  const timelineSnapshots =
    authorService?.discovery === undefined
      ? undefined
      : (options.timelineSnapshots ?? new TimelineSnapshots()).buildWith(
          (kept) => authorService.timeline(kept),
        );
  const operatorServices = (label: string) =>
    createOperatorServices(
      label,
      options,
      communityIdentityPort,
      catalogPublicationPort,
      catalogReadService,
      publishing,
    );
  const aiServices = operatorServices(AI_OPERATOR_LABEL);
  return {
    sessionService,
    ...operatorServices("owner"),
    ...(aiServices.moderationService === undefined
      ? {}
      : {
          aiServices: {
            ...aiServices,
            moderationService: aiServices.moderationService,
            reportingService: aiServices.reportingService?.forAiOperator(),
          },
        }),
    ...(options.aiOperatorReader === undefined
      ? {}
      : { aiOperatorReader: options.aiOperatorReader }),
    ...(options.reportingPort && options.authService
      ? {
          reportingIdentify: async (token: string) => {
            const result = await options.authService!.readAppealSession(token);
            return result.ok ? { id: result.value.profile.id } : null;
          },
        }
      : {}),
    ...(options.onAuthenticated
      ? { onAuthenticated: options.onAuthenticated }
      : {}),
    ...(articleDelegation !== undefined ||
    options.articleAuthoringPort !== undefined
      ? {
          articleAuthoringService:
            articleDelegation?.human.authoring ??
            new ArticleAuthoringService(
              options.articleAuthoringPort!,
              options.publishingClock === undefined
                ? {}
                : { now: options.publishingClock },
            ),
          ...(articleDelegation === undefined ? {} : { articleDelegation }),
        }
      : {}),
    ...(options.authService !== undefined
      ? {
          authService: options.authService,
          ...(options.authRequestSource === undefined
            ? {}
            : { authRequestSource: options.authRequestSource }),
        }
      : {}),
    ...(options.notificationPort
      ? {
          notificationService: new NotificationService(
            options.notificationPort,
          ),
          // The heartbeat re-identifies each stream, so one that is no longer
          // admitted ends there.
          notificationStreams: new NotificationStreams(
            admittedSessions(sessionService, productAccess),
            options.notificationSignals ?? new NotificationSignals(),
          ),
        }
      : {}),
    ...(authorService === undefined ? {} : { authorService }),
    ...(timelineSnapshots === undefined ? {} : { timelineSnapshots }),
    ...(threadService === undefined ? {} : { threadService }),
    ...(options.timelineOperatorPort === undefined
      ? {}
      : {
          timelineService: new TimelineOperatorService(
            options.timelineOperatorPort,
            () => timelineSnapshots?.changed(),
          ),
        }),
    ...(feedbackService === undefined ? {} : { feedbackService }),
    ...(directMessageService === undefined ? {} : { directMessageService }),
    // Publishing reuses the existing services and their access checks.
    ...publishing,
    developmentEntry: nodeEnv === "development",
    ...(nodeEnv === "development" &&
    options.developmentCatalogRenditions !== undefined
      ? { developmentCatalogRenditions: options.developmentCatalogRenditions }
      : {}),
    contentOperatorPort: options.contentOperatorPort,
    discussionPort: options.discussionPort,
    // Comments and moderation need their own port; identity works without it.
    ...(communityCommentPort === undefined
      ? {}
      : {
          commentService: new CatalogCommentService(
            communityCommentPort,
            catalogPublicationPort,
            options.discussionPort
              ? { discussionPort: options.discussionPort }
              : {},
          ),
        }),
    catalogRecipePolicy: options.catalogRecipePolicy,
    catalogDeliveryReadiness: options.catalogDeliveryReadiness,
    catalogPublishedRenditions: options.catalogPublishedRenditions,
    catalogThumbnail: options.catalogThumbnail,
    catalogRenderBacklog: options.catalogRenderBacklog,
    operatorCredential: options.communityOperatorCredential ?? "",
    aiCredentials: {
      base: options.operatorAiBaseCredential ?? "",
      community: options.operatorAiCommunityCredential ?? "",
    },
  };
};

/** Composes the HTTP listener before any TCP listener is created. */
export const createBackendApplication = (
  options: BackendApplicationOptions,
): RequestListener => {
  const productAccess = options.productAccess ?? publicProductAccess;
  const catalogQueryPort = resolveCatalogQueryPort(options);
  const storageUrlResolver = resolveStorageUrlResolver(options);
  const catalogReadService = new CatalogReadService(
    catalogQueryPort,
    storageUrlResolver,
    options.catalogSearchQueryPort ??
      (options.nodeEnv !== "production" &&
      options.catalogQueryPort === undefined
        ? createDevelopmentCatalogFixtureSearchPort()
        : undefined),
  );
  const community = resolveCommunity(
    options,
    options.catalogPublicationPort ?? {
      // A comment may only attach to a record the Catalog read side publishes;
      // the same read side names the record in the Owner's review queue.
      isPublished: async (catalogId) =>
        (await catalogQueryPort.getById(catalogId)) !== null,
      readTitle: async (catalogId) =>
        (await catalogQueryPort.getById(catalogId))?.title ?? null,
    },
    storageUrlResolver,
    catalogReadService,
    productAccess,
  );
  const delegatedPaths = new Set<string>();
  if (community?.articleDelegation !== undefined) {
    const resource = new URL(community.articleDelegation.resource).pathname;
    delegatedPaths.add(resource);
    delegatedPaths.add(`/.well-known/oauth-protected-resource${resource}`);
  }
  const handleProduct = createProductAccessGate(
    {
      policy: productAccess,
      sessions: community?.sessionService,
      delegatedPaths,
      refusalReadMs:
        community?.publishingService?.transferPolicy.refusalReadMs ?? 5_000,
    },
    createRouter({
      catalogReadService,
      ...(options.analytics === undefined
        ? {}
        : {
            analytics: {
              service: new AnalyticsService(
                options.analytics.port,
                options.analytics.policy,
              ),
              ...(options.analytics.source === undefined
                ? {}
                : { source: options.analytics.source }),
              ...(community?.sessionService === undefined
                ? {}
                : { sessions: community.sessionService }),
              operatorCredential: options.communityOperatorCredential ?? "",
              insights: options.analytics.insights,
            },
          }),
      healthReadinessCheck:
        options.healthReadinessCheck ?? (async (): Promise<void> => undefined),
      ...(community === undefined ? {} : { community }),
    }),
  );
  const direct =
    options.nodeEnv === "development" &&
    community?.publishingService?.directUploads !== undefined
      ? options.developmentPublishingDirectUploads
      : undefined;
  return (request, response) => {
    if (direct?.handles(request)) {
      // The narrowly scoped part capability is validated and fenced by the receiver.
      void direct.receive(request, response).catch(() => response.destroy());
      return;
    }
    handleProduct(request, response);
  };
};
