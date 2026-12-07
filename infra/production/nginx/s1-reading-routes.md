# S1 Android reading route candidate

[The route map](s1-reading-routes.conf) replaces the single `$artvenn_s1_route`
map in the existing guarded S1 native virtual host. Keep the existing virtual
host around it, including its network check, test-account login restriction,
header handling, no-store response policy and Backend upstream. Its route
classes remain `read`, `login` and `blocked`.

## HTTP operations

| Added GET path                                                                            | What the Backend checks                                                                                          |
| ----------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------- |
| `/v1/community/timeline`                                                                  | Published timeline read                                                                                          |
| `/v1/community/timeline/post-counts`                                                      | Timeline post counts for the current viewer                                                                      |
| `/v1/community/timeline/{entryId}/posts`                                                  | Entry ID, pagination and per-viewer post visibility                                                              |
| `/v1/community/content/{type}/{id}/timeline-entry`                                        | Existing work or catalog item and its visible linked timeline entry                                              |
| `/v1/community/authors/{authorId}/favorites` and `/v1/community/authors/{authorId}/likes` | Author privacy, viewer relationship and pagination                                                               |
| `/v1/community/media/{mediaId}/{rendition}`                                               | Existing ready avatar or background rendition, current profile pointer or owner access, account and block checks |

The media pattern accepts the existing four derived sizes. The owner can also
access their own eligible noncurrent ready rendition through this existing
operation. The original-image endpoint and media-editing endpoints remain
outside the map. For the catalog relation, the pattern uses the same catalog ID
alphabet as the existing S1 content-card route. The Backend still handles
invalid sessions, missing items and viewer visibility. An eligible path can
therefore return a Backend JSON `401` or `404`. The gateway's blocked-path
response is `404` before forwarding. The candidate adds GET only.

## Verify the candidate

Run the local Nginx regression from the repository root:

```sh
python3 infra/production/nginx/s1-reading-routes.test.py
```

The test uses Python's standard library and a local Docker daemon with the
`nginx:1.28-alpine` image already present. It disables Docker networking and
uses a synthetic loopback upstream.

In an isolated Nginx rehearsal, exercise the existing launch, discovery, details
and test-login classifications alongside the added reads. Use synthetic IDs.
Confirm wrong methods and unrelated paths stay blocked and that the upstream's
status passes through for matched routes. Test Nginx against the full candidate
rendered configuration before reloading an authorized deployment.

Before a separately approved rollout, compare the active route rows to the
baseline. The SHA-256 of the newline-terminated sequence of trimmed nonempty row
lines inside the existing map was
`6856e69933b6d692dc229e5571e4628278e9621a0273e2c809a8c473362ffdff` at the last
production readback. Preserve a copy of the exact active configuration for
rollback. Review that the replacement changes only the map.

For the first production phone check, verify public timeline rows and attached
posts, visible profile photo and background bytes, and the signed-in test
account's likes and favorites. Check that the Web versions still read and that
the existing test-account login path remains available. Verify through the S1
edge that the added responses retain `Cache-Control: private, no-store` and that
a signed-in response is not served to an unauthorized viewer. A file or response
alone does not establish that the phone displayed it. If the rollout has to be
reverted, restore the saved active configuration, validate with `nginx -t` and
reload. Record successful production routes and device observations separately
from the isolated rehearsal.
