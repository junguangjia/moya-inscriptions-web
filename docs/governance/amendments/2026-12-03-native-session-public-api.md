# Owner Amendment — Native Session Public API v1

- Status: Signed by the Owner on 2026-12-03.
- Effective date: 2026-12-03.
- Authority: Owner approval of this wording and of
  [native-session-api-v1 r1](https://github.com/junguangjia/moya-inscriptions-web/issues/467).
- Applies to: Android A2b and the separately scoped A3 restricted appeal grant.

## MODERNIZE — Community V1 §§2 and 4

The Backend may return an opaque session credential, its absolute expiry, and
the authenticated public profile directly to a native client through the
authentication operations approved in a Shared task. The Public Contract may
describe these fields and the purpose-bound proofs required by the existing
authentication flow. The Backend remains the sole issuer and validator. Native
clients store session credentials encrypted and isolated by account, and present
them only in the `Authorization: Bearer` header. Credential values are excluded
from URLs, logs, caches, examples, and fixtures.

This is the native transport exception to the
[Community V1 amendment](2026-09-11-community-v1-scope.md) and the approved
Shared contract expansion under
[Android native client D3](2026-12-01-android-native-client.md).

## PRESERVE — Web and Production

The Web keeps its existing HttpOnly cookies, same-origin relay, and browser
protections. The relay continues to remove session credentials before returning
a response to browser JavaScript. Native issuance is limited to Development
until S1 is separately approved and activated. Ordinary native sessions use the
same expiry and revocation rules as Web sessions. Existing provider policies,
rate limits, closed-beta access, and Production source assertions remain in
force. A3 may apply this transport exception to the existing restricted appeal
grant under its own approved scope and case-access rules.
