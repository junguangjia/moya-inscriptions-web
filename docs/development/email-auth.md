# Email-first authentication

Task `email-auth-v1` originally made email the primary login channel. The
`aliyun-pnvs-live-auth-v1` continuation also supports SMS-only Production
configuration. Phone stays on the same public user, challenge and session
system. Payload operator users and Agent Connection identities are not public
accounts.

## Status

| Gate                     | State                                                                                                                                      |
| ------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------ |
| SOFTWARE IMPLEMENTED     | Yes, in this Draft                                                                                                                         |
| LOCAL FLOW VERIFIED      | Automated service and HTTP tests. Owner visual and device acceptance are pending                                                           |
| PROVIDER CONTRACT TESTED | Tencent SendEmail and Aliyun check mapping, including non-PASS failure, with no live call                                                  |
| LIVE DELIVERY NOT TESTED | No Tencent or Aliyun request is made                                                                                                       |
| PRODUCTION FACTORY WIRED | full-release-runtime-v1 reuses the existing service with signed Tencent SES/optional Aliyun Dypns; final acceptance is recorded separately |

## Profiles

`AUTH_PROFILE=full-local` enables local email capture and simulated SMS.
`AUTH_PROFILE=email-first` enables local email and disables phone sending and
completion. Unset leaves the routes unmounted, which is the existing Development
default.

Both profiles use loopback Mailpit. A client header, query or body cannot select
the provider.

## Keys

Three 32-byte keys, base64, versioned by `AUTH_KEY_VERSION`:

- `AUTH_LOOKUP_KEY` — HMAC for identifier lookup and idempotency
- `AUTH_ENCRYPTION_KEY` — AES-256-GCM contact storage
- `AUTH_OTP_KEY` — HMAC for application-generated email and simulated SMS codes

The unique database key is `(kind, lookup_digest)`. Key version is not part of
that key. A deferrable exclusion constraint refuses mixed lookup-key versions,
including concurrent writes. Controlled rotation rewrites every digest and
re-encrypts its contact ciphertext in one migration-privileged transaction
before the new key accepts writes. Multiple statements explicitly defer only the
version constraint, then validate it before commit. See the
[controlled rotation procedure](../deployment/full-release-database-v1.md#identity-rotation-correction).
Do not run two versions side by side or relabel old verification provenance.

Email lookup lowercases the local-part and the ASCII domain. Delivery keeps the
original local-part, including dots and plus suffixes. Phone storage is E.164.
The live SMS adapter accepts +86 only.

`verification_mode` is `local_capture`, `simulated` or `provider`, stored with
`environment`. Those columns are not updated. A local proof cannot become a
provider verification by changing configuration or `NODE_ENV`.

## Local acceptance

Suggested ports: Web 3460, Backend 3461, Mailpit UI/SMTP 3463/3464,
PostgreSQL 54370. The launcher is `node scripts/email-auth-acceptance.mjs`. It
does not start another task's services.

Open Mailpit, register with an email, read the code from the inbox, and finish
in the UI. Simulated SMS is labeled `SIMULATED SMS — NOT SENT` and is delivered
to `sms@localhost` in the same inbox. Codes are not returned by the API and must
not be copied into Issues, PRs or screenshots.

## Providers, not yet live

Tencent Cloud SES `SendEmail` uses one recipient, `Template.TemplateID` and
`Template.TemplateData` (`code`, `minutes`). The application generates and
checks the email OTP. `MessageId` is delivery metadata only. No CC, BCC or
attachments. SMTP is not the production path.

Aliyun Number Authentication `SendSmsVerifyCode` / `CheckSmsVerifyCode` uses
provider-generated codes (`##code##`), six digits, 300 seconds, resend interval
60 seconds, `DuplicatePolicy=1`, and `ReturnVerifyCode=false`. Verification
succeeds only when `Model.VerifyResult` is `PASS`. `OutId` is correlation, not
an authorization key. A response that echoes the code is a failure.

Configure protected server inputs when separately authorized; no live activation
or delivery runs in the runtime task:

- `TENCENT_SES_SECRET_ID`, `TENCENT_SES_SECRET_KEY`, `TENCENT_SES_REGION`,
  `TENCENT_SES_FROM`, `TENCENT_SES_TEMPLATE_ID`, `TENCENT_SES_ENDPOINT`
- `ALIYUN_ACCESS_KEY_ID`, `ALIYUN_ACCESS_KEY_SECRET`, `ALIYUN_SMS_SIGN_NAME`,
  `ALIYUN_SMS_TEMPLATE_CODE`, `ALIYUN_SMS_SCHEME_NAME`

Signed HTTPS transport uses one attempt, an8-second deadline and64KiB response
ceiling; redirects are rejected. Aliyun `AutoRetry=0` prevents provider
template/signature retry. An unknown timeout is not retried and does not verify
the contact.

## Sessions

[Native Session Public API v1](../governance/amendments/2026-12-03-native-session-public-api.md)
allows the Android app to use the published Backend authentication operations
directly in Development. Use the Backend loopback origin over `adb reverse` and
select sign-in and account security actions from `getAuthCapabilities`. Native
requests carry a Bearer credential where the operation requires one. The Web
continues to use its server relay and HttpOnly cookies.

- Password sign-in, successful sign-in challenge verification, registration and
  factor updates carry `session { token, expiresAt, profile }`. The credential
  has the same absolute lifetime as the Web, seven days by default. Persist its
  expiry with the encrypted, account-scoped credential. `getCurrentUser`
  confirms the profile and identity when resuming or switching.
- Registration and password-reset handoffs, reauthentication proofs and
  challenge continuation proofs are purpose-bound. A successful password reset
  ends the account's existing sessions. Use explicit password sign-in to obtain
  the next session. Link or replace a factor using the bound session, the
  reauthentication proof, and the target challenge. An exact factor retry may
  recover the prior grant while its receipt is open. A closed-beta gate can
  refuse the rotated credential before replay; sign in again to recover.
- Keep at most three accounts locally. Call `signOutPublicSession` with each
  credential being signed out or removed, and with its account assertion. Keep
  an unconfirmed session for retry until sign-out returns 204 or returns 401
  with `AUTH_UNAUTHENTICATED`. A rotated credential can already fail an identity
  check while its factor-change receipt is still open. Retrying sign-out with
  that credential allows the Backend to close the receipt. For
  `AUTH_ACCOUNT_SUSPENDED` on asserted sign-out, retry with that exact held
  credential and omit the optional assertion. Access refusal (403
  `ACCESS_RESTRICTED`) leaves the session held. Check `getProductAccess` for
  current standing. A rejected purpose proof calls for restarting that
  verification step.
- Read exact HTTP statuses and error reasons from OpenAPI. Auth reasons are in
  `error.message`; the envelope also carries `error.code` and `requestId`. Auth
  JSON is capped at 4096 bytes. Use the existing idempotency keys, cooldowns,
  and attempt budgets. The Mac and phone share the socket-source budget when
  both connect through the same loopback address.
- For device QA, the Owner can register independent test users on their
  Development instance with the local Mailpit capture under `email-first`
  (`full-local` also supplies simulated phone codes). Use three accounts for
  switching and a separate disposable account for destructive A3 acceptance. The
  legacy seeded handle flow remains separate from public authentication.

Development restricted appeal sign-in uses `signInForAppeal` or
`createAppealSignInChallenge` followed by `verifyAppealSignInChallenge`. It
returns its own 30-minute credential. Keep it separate from the ordinary account
slot and use it for the approved case operations. Call `readOwnAppealSession` to
verify its identity and expiry and `signOutAppealSession` to end it. If an OTP
verification succeeded and its grant was lost, obtain a fresh challenge after
cooldown. The Web relay continues to keep this credential in its own HttpOnly
cookie.

Use the B1 `reauthenticate` challenge before self-service account deletion. If
deletion's response is uncertain, retry with the same Bearer, account assertion
and request before discarding the original credential. The deletion receipt
remains readable through that exact retry after revocation. Use a disposable
account for this test.

For device acceptance of private case attachments, set
`MOYA_REPORT_EVIDENCE_DIRECTORY` to an absolute, private directory owned by the
Development process. Use synthetic case evidence. Download the returned
Backend-relative `downloadPath` with the authorized case Bearer.

`CommunitySessionService.identify` remains the current-user check. Revocation
sets `community.sessions.revoked_at`. Factor replacement and unlinking revoke
other sessions and issue a fresh one for the current device. Ordinary sign-in
does not. Logout revokes the presented session, closes the verify receipt for
that session lineage, and clears the `yoyi-session` cookie. A closed receipt
cannot mint another session. A lost response can still be recovered before
logout, while that session is live. A browser whose session the Backend no
longer accepts (logged out or factor-replaced on another device, expired or
unknown) is treated as signed out: when the Backend refuses that session itself,
the current-user check (`/api/community/me`) and the same-origin community relay
clear the `yoyi-session` cookie, and the relay answers a read as it would for a
signed-out browser, so public content stays readable; a write is refused and not
repeated. A check that cannot reach the Backend never signs out. The login,
registration and account-security pages also work on the plain-HTTP Development
LAN origin used for phone QA, which is not a secure context: their idempotency
keys come from `crypto.getRandomValues`, not `crypto.randomUUID`. Notification
streams and DM admission must treat a failed `identify` as logged out. That
combined check is pending until tracks N and C integrate.

## Database

Migrations `20260922010000` and `20260922011000`. Apply with the community
migration role, then re-apply
`infra/development/work-publishing/grant-runtime.sql` as the database owner.
`20260922011000` gives each failed attempt its own row and records when logout
closes a receipt. Do not apply this to a retained Development database or
TencentDB until a separate instruction. New accounts use ordinary privacy
defaults and do not receive the owner publishing class.

## Rollback

Leave `AUTH_PROFILE` unset in Development, or set `AUTH_PUBLIC_ENABLED=false` in
Production. The routes stay unmounted; a local/capture/simulated Production
profile remains invalid. A forward migration can be corrected only by another
forward migration after it has been applied.

## Production continuation in full-release-runtime-v1

`loadProductionAuthConfiguration` validates enabled configuration and the
optional approved registration file before database pools. `AUTH_PUBLIC_ENABLED`
unset/false keeps auth unmounted; enabled incomplete configuration refuses
startup. `AUTH_PROFILE=email-first` retains its public profile name while
`AUTH_EMAIL_PROVIDER=tencent-ses|disabled` and
`AUTH_PHONE_PROVIDER=aliyun-dypns|disabled` independently select real channels.
At least one OTP provider must be enabled; omitted phone remains disabled for
existing email configurations. SMS-only explicitly disables email and requires
no SES inputs. Disabled providers are not parsed or initialized. The existing
CommunityAuthService still owns every identity and Session. `password-only`
continues to require both OTP providers disabled and no delivery configuration.

Phone registration uses the same invitation, approved agreement and atomic beta
grant as email registration. The forward migration
`20261026020000_phone_registration_invitations.sql` is required: the original
invitation checks and redemption function admitted email only. Linking an
email-only account still requires its existing usable email factor; disabling
email does not bypass reauthentication. See
[PNVS configuration and release procedure](aliyun-pnvs-live-auth-v1.md) for
purpose templates, challenge-bound schemes and current acceptance boundaries.

`AUTH_REGISTRATION_AGREEMENT_FILE` points to private approved plain-text JSON
{version,title,body}. Missing material closes registration; a supplied invalid
file refuses startup. The capability carries its version and material to the
existing escaped-text agreement dialog. Production registration must submit the
same version; the idempotency receipt binds it. Development keeps its labeled
draft/legacy boolean. No approved legal copy is assumed or shipped.

Production identity/account/factor/receipt-lock checks admit only active
`issuer=verified_login`, `auth_environment=production` Sessions. Legacy or
Development cookies/bearers do not grant Production authority. Factor and proof
provenance, lookup-version constraints, last-login-factor protection and logout
receipt closure remain enforced in the existing implementation.

Official-provider wire tests and code-only simulated low-level transport tests
are distinct from activation, actual inbox/SMS receipt and vendor integration.
Use the common candidate's
[runtime evidence](../production/full-release-runtime-v1.md) for current
acceptance, not this earlier Development status table.
