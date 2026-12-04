/** Reporting is authenticated; private staff operations are intentionally excluded. */
const ref = (name: string) => ({ $ref: `#/components/schemas/${name}` });
const json = (name: string) => ({ "application/json": { schema: ref(name) } });
const failure = (description: string) => ({
  description,
  content: json("ApiError"),
});
const path = (name: string) => ({
  name,
  in: "path",
  required: true,
  schema: { type: "string", minLength: 1, maxLength: 128 },
});
const pagination = [
  {
    name: "page",
    in: "query",
    schema: { type: "integer", minimum: 1, maximum: 100000, default: 1 },
  },
  {
    name: "pageSize",
    in: "query",
    schema: { type: "integer", minimum: 1, maximum: 100, default: 20 },
  },
];
const accountAssertion = {
  name: "x-author-account",
  in: "header",
  required: false,
  schema: ref("PublicUserId"),
  description:
    "Optional assertion of the account behind the supplied Bearer. A mismatch refuses the action.",
};
const caseAccess =
  "Use an ordinary session or the separate restricted appeal Bearer. Case authorization applies independently of general closed-beta access.";
const productAccess =
  "Use the ordinary account session. Closed beta requires the account to be admitted.";
const commandReplay =
  "Retry an uncertain command with the same requestId and payload. Reuse with a different payload conflicts.";

const op = (
  operationId: string,
  description: string,
  options: {
    readonly content: Record<string, unknown>;
    readonly caseAccess?: boolean;
    readonly input?: string;
    readonly parameters?: unknown[];
    readonly status?: "200" | "201";
  },
) => ({
  operationId,
  tags: ["CommunityReporting"],
  security: [{ session: [] }],
  parameters: [...(options.parameters ?? []), accountAssertion],
  description: `Private, no-store. ${options.caseAccess ? caseAccess : productAccess} ${description}`,
  ...(options.input
    ? { requestBody: { required: true, content: json(options.input) } }
    : {}),
  responses: {
    [options.status ?? "200"]: {
      description: "Authorized private result.",
      content: options.content,
    },
    "401": failure(
      "Missing or invalid session, or account assertion mismatch. ApiErrorCode UNAUTHENTICATED. Mismatched assertions return Account changed in error.message.",
    ),
    ...(!options.caseAccess
      ? {
          "403": failure(
            "The ordinary session is valid but the account is not admitted to closed beta. ApiErrorCode ACCESS_RESTRICTED.",
          ),
        }
      : {}),
    "404": failure(
      "Unavailable or foreign-owned case, message, or evidence. ApiErrorCode ITEM_NOT_FOUND.",
    ),
    "409": failure(
      "Case changed or request identity was reused. ApiErrorCode CONFLICT.",
    ),
    "422": failure(
      "Invalid bounded input or unavailable target or action. ApiErrorCode INVALID_INPUT.",
    ),
    "500": failure("Unexpected reporting error. ApiErrorCode INTERNAL_ERROR."),
    "503": failure(
      "Infrastructure is unavailable. ApiErrorCode SERVICE_UNAVAILABLE.",
    ),
  },
});

const reports = "/v1/community/reports";
const one = `${reports}/{caseId}`;
const caseId = path("caseId");
export const reportingPaths: Record<string, unknown> = {
  [reports]: {
    get: op(
      "listOwnReports",
      "List only reports filed by the current account.",
      {
        content: json("CommunityReportPage"),
        parameters: pagination,
      },
    ),
    post: op(
      "createReport",
      `Report JSON is capped at 64 KiB. ${commandReplay}`,
      {
        content: json("CommunityReport"),
        input: "CreateCommunityReportRequest",
        status: "201",
      },
    ),
  },
  [one]: {
    get: op("readOwnReport", "Only the reporter can read this case view.", {
      caseAccess: true,
      content: json("CommunityReport"),
      parameters: [caseId],
    }),
  },
  [`${one}/materials`]: {
    post: op(
      "supplementOwnReport",
      `The reporter may add material while the case permits supplements. JSON is capped at 64 KiB. ${commandReplay}`,
      {
        content: json("CommunityReport"),
        input: "CommunityReportMaterialRequest",
        parameters: [caseId],
      },
    ),
  },
  [`${one}/statements`]: {
    post: op(
      "submitRightsStatement",
      `Only the affected account may submit a statement for a decided rights-notice case. JSON is capped at 64 KiB. ${commandReplay}`,
      {
        caseAccess: true,
        content: json("CommunityReportingDecision"),
        input: "CommunityReportMaterialRequest",
        parameters: [caseId],
      },
    ),
  },
  [`${one}/evidence`]: {
    post: op(
      "uploadPrivateReportEvidence",
      `Provide base64 bytes of a JPEG, PNG, WebP, or PDF. JSON is capped at 12 MiB and decoded bytes at 8 MiB. Each uploader may attach up to ten files per case. The reporter can upload while its case is unresolved. The affected account can upload when its appeal is pending or the case is a rights notice with a decision. The server treats uploads as sensitive. An exact retry of a finished upload returns the existing metadata. An in-progress upload or changed payload with the same requestId conflicts.`,
      {
        caseAccess: true,
        content: json("CommunityReportEvidence"),
        input: "CommunityReportEvidenceUploadRequest",
        parameters: [caseId],
        status: "201",
      },
    ),
  },
  [`${one}/evidence/{evidenceId}`]: {
    get: op(
      "readPrivateReportEvidence",
      "Read only the supplied case's evidence uploaded by the authenticated account. Fetch the Backend-relative downloadPath with the same authorized Bearer. The response is an authenticated binary attachment with nosniff and no-store.",
      {
        caseAccess: true,
        content: Object.fromEntries(
          ["image/jpeg", "image/png", "image/webp", "application/pdf"].map(
            (type) => [type, { schema: { type: "string", format: "binary" } }],
          ),
        ),
        parameters: [caseId, path("evidenceId")],
      },
    ),
  },
  "/v1/community/decisions": {
    get: op(
      "listOwnReportingDecisions",
      "List decisions for the affected account, with its appeal and deliberately forwarded material.",
      {
        caseAccess: true,
        content: json("CommunityReportingDecisionPage"),
        parameters: pagination,
      },
    ),
  },
  "/v1/community/decisions/{decisionId}/appeals": {
    post: op(
      "appealReportingDecision",
      `Only the affected account may appeal its current, eligible decision. JSON is capped at 64 KiB. ${commandReplay}`,
      {
        caseAccess: true,
        content: json("CommunityReportingDecision"),
        input: "CommunityReportAppealRequest",
        parameters: [path("decisionId")],
      },
    ),
  },
  "/v1/community/reporting-inbox": {
    get: op(
      "readReportingInbox",
      "Return the current account's newest 100 case messages.",
      {
        content: json("CommunityReportingInbox"),
      },
    ),
  },
  "/v1/community/reporting-inbox/{messageId}/read": {
    post: op(
      "markReportingMessageRead",
      "Mark only the current account's message as read. Repeating the command preserves its first read time. Send no body.",
      {
        content: json("ReportingReadResult"),
        parameters: [path("messageId")],
      },
    ),
  },
};
