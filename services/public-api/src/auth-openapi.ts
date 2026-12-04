/** Existing account authentication routes, including the Development native grant. */
const reference = (name: string) => ({ $ref: `#/components/schemas/${name}` });
const json = (description: string, schema: string) => ({
  description,
  content: { "application/json": { schema: reference(schema) } },
});
const failure = (description: string) => ({
  description,
  content: { "application/json": { schema: reference("ApiError") } },
});

const commandBody = (name: string) => ({
  required: true,
  content: { "application/json": { schema: reference(name) } },
});

const authBody = (name: string) => ({
  ...commandBody(name),
  description: "At most 4096 bytes of application/json.",
});
const authFailure = (code: string, ...reasons: string[]) =>
  failure(
    `ApiErrorCode ${code}. Reasons in error.message: ${reasons.join(", ")}.`,
  );
const unauthenticated = (...reasons: string[]) =>
  authFailure("UNAUTHENTICATED", "AUTH_SOURCE_UNTRUSTED", ...reasons);
const invalidInput = (...reasons: string[]) =>
  authFailure("INVALID_INPUT", "AUTH_INVALID_IDENTIFIER", ...reasons);
const unavailable = (...reasons: string[]) =>
  authFailure("SERVICE_UNAVAILABLE", "AUTH_NOT_CONFIGURED", ...reasons);
const internalError = authFailure("INTERNAL_ERROR", "INTERNAL_ERROR");
const restricted = failure(
  "Valid session whose account is not admitted to closed beta. ApiErrorCode ACCESS_RESTRICTED.",
);
const closedBetaSessionRequired = "A valid session is required";
const directIssuance =
  "Direct native authentication is available in Development. Production auth POSTs require the existing trusted Web relay source. The Web relay removes credentials from browser responses.";
const noStore = "Private, no-store.";

const appealGrant = json(
  "Restricted appeal session valid for 30 minutes. Private, no-store.",
  "AuthAppealSignedInResult",
);
const appealUse =
  "Keep this 30-minute Bearer credential separate from ordinary account sessions. Use it only for restricted case access. The Web relay stores it in a separate HttpOnly cookie.";

export const authPaths = {
  "/v1/community/auth/appeals/login": {
    post: {
      operationId: "signInForAppeal",
      summary: "Verify a password for restricted case access",
      description: `${directIssuance} ${appealUse} Read capabilities for supported identifiers. Suspended accounts can use restricted sign-in. The password target, source and service-wide limits are 8, 20 and 200 attempts per 15 minutes, respectively. A manual retry spends that budget and may issue a fresh restricted session.`,
      requestBody: authBody("AuthPasswordLoginRequest"),
      responses: {
        "200": appealGrant,
        "401": unauthenticated("AUTH_INVALID_CREDENTIALS"),
        "409": authFailure("CONFLICT", "AUTH_RATE_LIMITED"),
        "422": invalidInput(),
        "500": internalError,
        "503": unavailable("AUTH_CHANNEL_UNAVAILABLE"),
      },
    },
  },
  "/v1/community/auth/appeals/challenges": {
    post: {
      operationId: "createAppealSignInChallenge",
      summary:
        "Send an existing-account sign-in challenge without an ordinary session",
      description: `${directIssuance} Send purpose sign_in and the account's verified channel identifier. The challenge lasts five minutes, allows up to five attempts, and has a 60-second resend cooldown. Target, source and service-wide limits are 8, 20 and 200 sends per 15 minutes, respectively. Reuse a held continuation proof only for the matching challengeId. If a response with the proof was lost, wait until resendAvailableAt and start a fresh challenge with a new idempotency key.`,
      requestBody: authBody("AuthChallengeRequest"),
      responses: {
        "200": json(
          "Existing challenge continuation. Private, no-store.",
          "AuthChallengeAccepted",
        ),
        "401": unauthenticated(),
        "409": authFailure(
          "CONFLICT",
          "AUTH_RATE_LIMITED",
          "AUTH_CODE_EXHAUSTED",
        ),
        "422": invalidInput("AUTH_PROOF_REJECTED"),
        "500": internalError,
        "503": unavailable(
          "AUTH_CHANNEL_UNAVAILABLE",
          "AUTH_DELIVERY_FAILED",
          "AUTH_DELIVERY_UNKNOWN",
        ),
      },
    },
  },
  "/v1/community/auth/appeals/verify": {
    post: {
      operationId: "verifyAppealSignInChallenge",
      summary: "Verify a sign-in challenge for restricted case access",
      description: `${directIssuance} ${appealUse} A successful verification consumes the challenge. If it succeeded but the grant was lost in transit, obtain a fresh challenge after cooldown.`,
      requestBody: authBody("AuthVerifyRequest"),
      responses: {
        "200": appealGrant,
        "401": unauthenticated("AUTH_ACCOUNT_SUSPENDED"),
        "409": authFailure("CONFLICT", "AUTH_CODE_EXHAUSTED"),
        "422": invalidInput(
          "AUTH_CODE_INVALID",
          "AUTH_CODE_EXPIRED",
          "AUTH_CODE_SUPERSEDED",
          "AUTH_PROOF_REJECTED",
          "AUTH_PROVENANCE_REJECTED",
          "AUTH_INVITATION_REQUIRED",
          "AUTH_INVITATION_INVALID",
        ),
        "500": internalError,
        "503": unavailable(
          "AUTH_CHANNEL_UNAVAILABLE",
          "AUTH_DELIVERY_FAILED",
          "AUTH_DELIVERY_UNKNOWN",
        ),
      },
    },
  },
  "/v1/community/auth/appeals/session": {
    get: {
      operationId: "readOwnAppealSession",
      summary: "Read the verified appeal session owner",
      description:
        "Supply the restricted appeal Bearer credential to check its owner and expiry. Ordinary account credentials are refused here.",
      security: [{ session: [] }],
      responses: {
        "200": json(
          "Identity metadata only, no credential. Private, no-store.",
          "CommunityAppealSession",
        ),
        "401": authFailure("UNAUTHENTICATED", "AUTH_UNAUTHENTICATED"),
        "500": internalError,
        "503": unavailable(),
      },
    },
  },
  "/v1/community/auth/appeals/sign-out": {
    post: {
      operationId: "signOutAppealSession",
      summary: "Revoke the restricted session without changing ordinary login",
      description: `${directIssuance} Supply the restricted appeal Bearer credential and send no body. An absent, expired or already-ended grant, or a credential with another scope, leaves ordinary account sessions untouched.`,
      security: [{}, { session: [] }],
      responses: {
        "204": {
          description:
            "No active presented appeal session remains. Private, no-store.",
        },
        "401": unauthenticated(),
        "500": internalError,
        "503": unavailable(),
      },
    },
  },

  "/v1/community/auth/challenges": {
    post: {
      operationId: "createSignInChallenge",
      summary: "Start an authentication challenge",
      description: `${directIssuance} Read capabilities before choosing a channel. The Backend normalizes phone identifiers to +86 mainland mobile numbers. Send a Bearer session for link, replace or reauthenticate. Link and replace also require the reauthentication proof. Start sign-in, registration and password reset without an existing session. Challenges last 5 minutes, allow up to 5 verification attempts, and have a 60-second resend cooldown. New sends are limited per target, source and service-wide in a 15-minute window (8, 20 and 200 respectively). Development callers on the same loopback socket address share the source budget.`,
      security: [{}, { session: [] }],
      requestBody: authBody("AuthChallengeRequest"),
      responses: {
        "200": json(
          `Challenge accepted. A replay may omit the continuation proof. Reuse a held proof only for the matching challengeId. If the first response was lost, wait until resendAvailableAt and start a new challenge with a fresh idempotency key. ${noStore}`,
          "AuthChallengeAccepted",
        ),
        "401": unauthenticated(
          "AUTH_UNAUTHENTICATED",
          "AUTH_ACCOUNT_SUSPENDED",
        ),
        "409": authFailure(
          "CONFLICT",
          "AUTH_RATE_LIMITED",
          "AUTH_CODE_EXHAUSTED",
        ),
        "422": invalidInput(
          "AUTH_PROOF_REJECTED",
          "AUTH_INVITATION_REQUIRED",
          "AUTH_INVITATION_INVALID",
        ),
        "500": internalError,
        "503": unavailable(
          "AUTH_CHANNEL_UNAVAILABLE",
          "AUTH_DELIVERY_FAILED",
          "AUTH_DELIVERY_UNKNOWN",
        ),
      },
    },
  },
  "/v1/community/auth/challenges/verify": {
    post: {
      operationId: "verifySignInChallenge",
      summary: "Verify the code for a purpose-bound challenge",
      description: `${directIssuance} Send the challenge identity, continuation proof, code and idempotency key. Only signed_in grants an ordinary session. registration_required and password_reset_required supply purpose-bound handoffs, already_registered returns the channel, and reauthenticated supplies a proof bound to the originating session.`,
      requestBody: authBody("AuthVerifyRequest"),
      responses: {
        "200": json(
          `Sign-in or purpose-specific continuation. ${noStore}`,
          "AuthVerifyResult",
        ),
        "401": unauthenticated(
          "AUTH_UNAUTHENTICATED",
          "AUTH_ACCOUNT_SUSPENDED",
        ),
        "409": authFailure("CONFLICT", "AUTH_CODE_EXHAUSTED"),
        "422": invalidInput(
          "AUTH_CODE_INVALID",
          "AUTH_CODE_EXPIRED",
          "AUTH_CODE_SUPERSEDED",
          "AUTH_PROOF_REJECTED",
          "AUTH_PROVENANCE_REJECTED",
          "AUTH_INVITATION_REQUIRED",
          "AUTH_INVITATION_INVALID",
        ),
        "500": internalError,
        "503": unavailable(
          "AUTH_CHANNEL_UNAVAILABLE",
          "AUTH_DELIVERY_FAILED",
          "AUTH_DELIVERY_UNKNOWN",
        ),
      },
    },
  },
  "/v1/community/auth/registrations": {
    post: {
      operationId: "registerPublicAccount",
      summary: "Finish registration with the verified handoff",
      description: `${directIssuance} Submit the registration handoff, explicit agreement, and profile fields. Reuse the same idempotency key for an exact retry.`,
      requestBody: authBody("AuthRegistrationRequest"),
      responses: {
        "201": json(
          `Account registered with a session and absolute expiry. ${noStore}`,
          "AuthRegisteredResult",
        ),
        "401": unauthenticated("AUTH_ACCOUNT_SUSPENDED"),
        "409": authFailure(
          "CONFLICT",
          "AUTH_IDENTIFIER_CONFLICT",
          "AUTH_RATE_LIMITED",
        ),
        "422": invalidInput(
          "AUTH_AGREEMENT_REQUIRED",
          "AUTH_CODE_EXPIRED",
          "AUTH_INVALID_DISPLAY_NAME",
          "AUTH_INVALID_PASSWORD",
          "AUTH_INVALID_STUDIO_NAME",
          "AUTH_INVITATION_REQUIRED",
          "AUTH_INVITATION_INVALID",
          "AUTH_PROOF_REJECTED",
        ),
        "500": internalError,
        "503": unavailable(),
      },
    },
  },
  "/v1/community/auth/passwords/login": {
    post: {
      operationId: "passwordSignIn",
      summary: "Password sign-in for an existing public account",
      description: `${directIssuance} Capabilities select supported identifiers, including explicitly enabled provisioned handles. Missing credentials and wrong passwords have the same response. Target, source and service-wide limits are 8, 20 and 200 attempts per 15 minutes, respectively, before password verification. A busy password verifier also returns AUTH_RATE_LIMITED.`,
      requestBody: authBody("AuthPasswordLoginRequest"),
      responses: {
        "200": json(
          `Session issued with the current profile and absolute expiry. ${noStore}`,
          "AuthSignedInResult",
        ),
        "401": unauthenticated("AUTH_INVALID_CREDENTIALS"),
        "409": authFailure("CONFLICT", "AUTH_RATE_LIMITED"),
        "422": invalidInput("AUTH_PROOF_REJECTED"),
        "500": internalError,
        "503": unavailable("AUTH_CHANNEL_UNAVAILABLE"),
      },
    },
  },
  "/v1/community/auth/passwords/reset": {
    post: {
      operationId: "resetPublicAccountPassword",
      summary:
        "Consume a password_reset proof and replace an existing account's password",
      description: `${directIssuance} Revoke all sessions for this account, close prior auth receipts and invalidate proofs atomically. Exact manual retries return the prior result. Sign in explicitly with the new password to obtain a new session.`,
      requestBody: authBody("AuthPasswordResetRequest"),
      responses: {
        "200": json(
          "Password reset. Continue with explicit sign-in.",
          "AuthPasswordResetResult",
        ),
        "401": unauthenticated(),
        "409": authFailure("CONFLICT", "AUTH_RATE_LIMITED"),
        "422": invalidInput(
          "AUTH_CODE_EXPIRED",
          "AUTH_INVALID_PASSWORD",
          "AUTH_PROOF_REJECTED",
        ),
        "500": internalError,
        "503": unavailable("AUTH_CHANNEL_UNAVAILABLE"),
      },
    },
  },
  "/v1/community/auth/sign-out": {
    post: {
      operationId: "signOutPublicSession",
      summary: "Revoke the presented public session",
      description: `${directIssuance} Send no body. Revokes only the presented session lineage. To remove an account or sign out every held account, call this operation for each corresponding credential. Until this operation returns 204 or 401 with AUTH_UNAUTHENTICATED, retain an unconfirmed credential for retry. If an asserted sign-out answers AUTH_ACCOUNT_SUSPENDED, retry with the exact same held credential and omit the optional assertion. An identity read can already refuse a rotated credential while its factor-change receipt is still open. Sign-out closes that receipt.`,
      security: [{ session: [] }],
      parameters: [
        {
          name: "x-author-account",
          in: "header",
          required: false,
          schema: reference("PublicUserId"),
          description:
            "Optional account assertion. A live session for a different account is refused and kept.",
        },
      ],
      responses: {
        "204": {
          description: "The presented session ended. Private, no-store.",
        },
        "401": unauthenticated(
          "AUTH_UNAUTHENTICATED",
          "AUTH_ACCOUNT_SUSPENDED",
        ),
        "409": authFailure("CONFLICT", "AUTH_ACCOUNT_MISMATCH"),
        "500": internalError,
        "503": unavailable(),
      },
    },
  },
  "/v1/community/auth/factors/complete": {
    post: {
      operationId: "completeAuthFactor",
      summary: "Finish linking or replacing a login factor",
      description: `${directIssuance} Use the existing session, its reauthentication proof, and the code and continuation proof for the new contact. The expected version guards against stale writes. Success replaces the session and returns the updated masked account. Retry only the exact command. If the old credential has rotated and the closed-beta gate rejects it before receipt replay, recover through explicit sign-in.`,
      security: [{ session: [] }],
      requestBody: authBody("AuthFactorCompleteRequest"),
      responses: {
        "200": json(`Factor updated. ${noStore}`, "AuthFactorUpdatedResult"),
        "401": unauthenticated(
          "AUTH_UNAUTHENTICATED",
          "AUTH_ACCOUNT_SUSPENDED",
          closedBetaSessionRequired,
        ),
        "403": restricted,
        "409": authFailure(
          "CONFLICT",
          "AUTH_CODE_EXHAUSTED",
          "AUTH_IDENTIFIER_CONFLICT",
          "AUTH_STALE_VERSION",
        ),
        "422": invalidInput(
          "AUTH_CODE_INVALID",
          "AUTH_CODE_EXPIRED",
          "AUTH_CODE_SUPERSEDED",
          "AUTH_PROOF_REJECTED",
          "AUTH_PROVENANCE_REJECTED",
        ),
        "500": internalError,
        "503": unavailable(
          "AUTH_CHANNEL_UNAVAILABLE",
          "AUTH_DELIVERY_FAILED",
          "AUTH_DELIVERY_UNKNOWN",
        ),
      },
    },
  },
  "/v1/community/auth/factors/unlink": {
    post: {
      operationId: "unlinkAuthFactor",
      summary: "Remove a login factor after reauthentication",
      description: `${directIssuance} Supply the existing session, its reauthentication proof and the current factor version. The last usable factor is protected. Success replaces the session and returns the masked account. The same exact-retry and sign-in recovery rules apply as for factor completion.`,
      security: [{ session: [] }],
      requestBody: authBody("AuthUnlinkRequest"),
      responses: {
        "200": json(`Factor removed. ${noStore}`, "AuthFactorUpdatedResult"),
        "401": unauthenticated(
          "AUTH_UNAUTHENTICATED",
          "AUTH_ACCOUNT_SUSPENDED",
          closedBetaSessionRequired,
        ),
        "403": restricted,
        "409": authFailure(
          "CONFLICT",
          "AUTH_LAST_FACTOR",
          "AUTH_STALE_VERSION",
        ),
        "422": invalidInput("AUTH_LAST_FACTOR", "AUTH_PROOF_REJECTED"),
        "500": internalError,
        "503": unavailable("AUTH_CHANNEL_UNAVAILABLE"),
      },
    },
  },
  "/v1/community/auth/capabilities": {
    get: {
      operationId: "getAuthCapabilities",
      summary: "Authentication channel capabilities",
      description:
        "Server-owned channel and registration capabilities, invitation requirement and approved agreement. A client cannot enable registration, simulation or live delivery. Production requires explicit server configuration.",
      responses: {
        "200": json("The active acceptance profile.", "AuthCapabilities"),
        "400": failure("Invalid query. ApiErrorCode INVALID_QUERY."),
        "500": failure("Internal service error. ApiErrorCode INTERNAL_ERROR."),
        "503": failure(
          "Service unavailable. ApiErrorCode SERVICE_UNAVAILABLE.",
        ),
      },
    },
  },
  "/v1/community/auth/account": {
    get: {
      operationId: "getAuthAccountSecurity",
      summary: "Masked login factors for the current account",
      description:
        "Authenticated account security view. Masked contacts only; no raw email, phone, OTP or session token.",
      security: [{ session: [] }],
      responses: {
        "200": json(
          "The current account's login factors.",
          "AuthAccountSecurity",
        ),
        "400": failure("Invalid query. ApiErrorCode INVALID_QUERY."),
        "401": authFailure(
          "UNAUTHENTICATED",
          "AUTH_UNAUTHENTICATED",
          "AUTH_ACCOUNT_SUSPENDED",
          closedBetaSessionRequired,
        ),
        "403": restricted,
        "500": failure("Internal service error. ApiErrorCode INTERNAL_ERROR."),
        "503": failure(
          "Service unavailable. ApiErrorCode SERVICE_UNAVAILABLE.",
        ),
      },
    },
  },
  "/v1/community/auth/account/deletion": {
    post: {
      operationId: "deleteOwnAccount",
      summary: "Permanently delete the signed-in public account",
      description: `${directIssuance} Takes effect at once and cannot be undone. Requires the Session, x-author-account naming the Session's account and a single-use reauthenticate proof of a bound phone or email issued to this Session. One transaction revokes every Session, closes auth receipts, removes every login identity and the password credential (the phone and email are free to register again), anonymizes the profile (the handle stays reserved), removes the account's follows in both directions, the blocks it set (blocks other users set against it stay in force), its likes, favorites and comment likes, and withdraws its public content; works and media are purged in the background. Comments, replies and direct messages keep their text under the anonymized name. Keep the original Bearer credential, confirmed account and request for a retry after an ambiguous result. The original credential and idempotency key recover the deletion receipt after revocation. This route remains reachable under closed beta so the receipt can be recovered.`,
      security: [{ session: [] }],
      parameters: [
        {
          name: "x-author-account",
          in: "header",
          required: true,
          schema: { type: "string", pattern: "^user-[0-9a-f]{32}$" },
          description:
            "The account the client confirmed. A missing or different account is refused and nothing changes.",
        },
      ],
      requestBody: authBody("AuthAccountDeletionRequest"),
      responses: {
        "200": json(
          "The account is deleted. No credential in the body.",
          "AuthAccountDeletionResult",
        ),
        "401": unauthenticated(
          "AUTH_UNAUTHENTICATED",
          "AUTH_ACCOUNT_SUSPENDED",
        ),
        "422": invalidInput("AUTH_PROOF_REJECTED"),
        "500": internalError,
        "503": unavailable("AUTH_CHANNEL_UNAVAILABLE"),
      },
    },
  },
};
