# S1 Android reading route candidate

[The route map](s1-reading-routes.conf) replaces the single `$artvenn_s1_route`
map in the existing guarded S1 native virtual host. Keep the existing virtual
host around it, including its network check, test-account login restriction,
header handling, no-store response policy and Backend upstream. Its route
classes remain `read`, `login` and `blocked`.

## Timeline and profile reads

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

## Editorial, catalog and thread reads

| Added GET path                                        | What the Backend returns                                                |
| ----------------------------------------------------- | ----------------------------------------------------------------------- |
| `/v1/catalog-search`                                  | Public catalog results and pagination for a validated query             |
| `/v1/catalog/{catalogId}/media/{mediaId}/zoom-blocks` | A block descriptor for an eligible image of a published catalog record  |
| `/v1/community/editorial/articles`                    | Published article pages, with `news` or `academic` presentation filters |
| `/v1/community/editorial/articles/{articleId}`        | An existing published article                                           |
| `/v1/community/editorial/collections/{collectionId}`  | An existing published collection and its members                        |
| `/v1/community/threads`                               | The viewer's visible page of public threads                             |
| `/v1/community/threads/{threadId}`                    | A thread visible to the viewer                                          |
| `/v1/community/threads/{threadId}/posts`              | An eligible page of related works visible to the viewer                 |

The descriptor accepts catalog and media IDs of 1–128 characters from the
existing S1 alphabet of letters, digits, underscores and hyphens. It returns
block addresses through the existing catalog publication mechanism. Published
article images follow their existing delivery addresses. Verify the image bytes
on an eligible sample as well as the metadata response.

Editorial reads use the published-content backend. Thread reads preserve its
viewer checks. The standalone collection-list path, article authoring, original
media, thread proposals and thread mark-read keep their existing blocked
classification.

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
`21f4cda496ab91f416c68e1d15a46bf4e8de3b4a73da838fd33872fcc99a6bd7` after the
timeline and profile rollout. Preserve a copy of the exact active configuration
for rollback and review that the replacement changes only the map.

For the next production phone check, open both editorial tabs and an eligible
article, follow a collection link, search for a published catalog record and
open it, and inspect the thread list, details and posts. Verify zoom on an image
whose catalog detail advertises a zoom frame. Record the descriptor, block
delivery and visible enlarged image. A genuine Backend 404 is expected for a
published image without a zoom frame.

Retest discovery, Web reads, the existing test-account login and the timeline
and profile reads. Verify through the S1 edge that the responses retain
`Cache-Control: private, no-store` and that an unauthorized viewer receives the
Backend's visibility refusal. Record phone display results and API responses
alongside the isolated rehearsal. For a rollback, restore the saved active
configuration, validate with `nginx -t` and reload.
