# Discover personal feed v1

## Task status

The r5 algorithm and r6 acceptance update are recorded in
[Task #445](https://github.com/junguangjia/moya-inscriptions-web/issues/445).
Stages 1 and 2 are assigned to this task. Stages 3 and 4 are specified for later
tasks and have not been built.

## 4.1 Stages

| Stage | Content                                                                                   | Built by                      |
| ----- | ----------------------------------------------------------------------------------------- | ----------------------------- |
| 1     | Rotation: an order per visitor, no repeats, resume, ownership                             | this task                     |
| 2     | Labels, interest tags, posts (entry labels, title dictionary, hot score, room, diversity) | this task                     |
| 3     | Labels chosen by the author when publishing                                               | later task (4.12)             |
| 4     | Behavior weights, popularity prior, signed-in signals                                     | later task, data-gated (4.12) |

The shape is the usual one: keep a bounded set of candidates per visitor, rank
at request time, filter what was delivered.

## 4.2 Terms

- Eligible: exactly today's eligibility for the viewer in browse with kind=all,
  no search and no filter (published Catalog records; public posts by active
  authors the viewer can interact with).
- Queue: one visitor's feed state on the server.
- Window: the queue's undelivered rows. At most 240.
- Candidate: an eligible item that has no row in the queue.
- Delivered row: a row that has been returned at least once. It gets an ordinal
  (1, 2, 3 ...) at that moment and keeps it for the life of the queue.
- Passed: the Web's own record that a delivered card was looked at or scrolled
  by: at least half of the card has been inside the viewport, or its bottom edge
  is above the top of the viewport. It does not depend on the analytics runtime
  and has no dwell time.
- List: the cards the Web shows in one page view of the feed.
- Visit: a request on a queue that was last used at least 10 minutes earlier.

## 4.3 Labels

Dimensions: category, script, era, calligrapher.

Catalog record

- category: its kind (inscription, shown as 碑刻; calligraphy, shown as 书帖).
- script: the buckets of its derived script token (table below). No bucket means
  no script label.
- era: the chapter of the visible timeline entry whose catalog_id is this record
  (the lowest position when several link to it). No entry means no era label;
  report such records.
- calligrapher: its derived calligrapher tokens.

Post, per dimension the first source that yields a value:

1. labels chosen by the author (stage 3; no such data exists until then);
2. the timeline entry the post is attached to (state attached, entry visible):
   era from the entry's chapter; if the entry links to an eligible Catalog
   record, that record's category, script and calligrapher;
3. the title dictionary (below).

A post with no source for a dimension has no label there. Labels are never
displayed by this task.

Script buckets. Compare after applying the view's normalization (NFKC, trim) to
both sides. A token may belong to two buckets. The tokens are the published
values read from Production on 2026-11-30.

- 隶书: 隶书, 隶书；碑额篆书, 隶书（兼具篆楷笔意，书体尚待考证）, 汉代刻文含隶书；清代大字及题款另有书写层次, 隶楷, 篆书、隶书
- 楷书: 楷书, 楷书；碑额篆书, 行楷书, 隶楷
- 行书: 行书, 行书；碑额篆书, 行书；馆方介绍亦称草书。, 碑额篆书；碑文行书（部分资料称行楷）, 行草书, 行楷书
- 草书: 草书, 草书（圆笔为主，间用隶法）, 草书（第六幅《县户帖》正文）；旁有小楷释文, 行草书
- 篆书: 篆书、隶书

Eras. The era vocabulary is the timeline's own 19 chapters, one value each, with
no
grouping: 商, 西周, 春秋, 战国, 秦, 西汉, 东汉, 三国, 两晋, 南北朝, 隋, 唐, 五代十国, 宋辽金夏, 元, 明, 清, 民国, 当代.

Periods inside a chapter (北宋 and 南宋, 北朝 and 南朝, 西晋 and 东晋) are not
used yet. The only field that could carry them, polity, is not consistent today:
of the 60 linked entries, 3 name a polity that contradicts their chapter and 8
use a name too broad for a finer split (for example 宋). They can become a
second level in a later revision once the Owner has cleaned that field.

Title dictionary. Input: the post's public title plus originalAuthor and
referenceTitle when declared, after NFKC. It is conservative on purpose: a wrong
label is worse than none.

- script: each bucket name found as a substring (隶书, 楷书, 行书, 草书, 篆书),
  plus the
  aliases 行草 (行书 and 草书), 行楷 (行书 and 楷书), 隶楷 (隶书 and 楷书), 篆隶 (篆书 and 隶书).
- entry: the longest visible timeline entry title of at least 3 characters that
  is a substring of the input. With exactly one longest match, the post takes
  that entry's era and, if the entry links to an eligible Catalog record, that
  record's category, script and calligrapher. With several longest matches in
  different chapters, nothing.
- calligrapher: each calligrapher token of an eligible Catalog record, at least
  2 characters long, found as a substring. If every eligible record by that
  calligrapher has the same chapter, the post takes that era when it still has
  none.
- A dynasty name alone never gives an era (a title with 唐寅 or 宋克 must stay
  without one).

Do not guess a bucket for a token outside the script table. Report such tokens.

An item's labels do not depend on the viewer.

## 4.4 Score and ranks

For item $i$, with the interests of the current request:

$$T_i = \ln 2 \cdot \big|\{\, d \in \{\text{category}, \text{script}, \text{era}\} : \text{chosen}_d \cap \text{labels}_d(i) \neq \emptyset \,\}\big|$$

$T_i = 0$ when personalization is off or nothing is chosen.

For a post, with $e$ running over the likes and favorites by other active
accounts and the publicly visible comments and replies by other accounts, $w_e$
= 1 for a like, 1 for a favorite, 2 for a comment or reply, and $a_e$ the age of
$e$ in days:

$$E_i = \sum_e w_e \cdot 2^{-a_e/30}, \qquad H_i = \min\big(\ln 2,\ \tfrac12 \ln(1 + E_i)\big)$$

"Other" means other than the post's author; no account list is excluded (D16).
$H_i = 0$ for a Catalog record.

Noise: $G_{q,i} = -\ln(-\ln U_{q,i})$, where $U_{q,i} \in (0,1)$ is a
deterministic hash of the queue id, the content type and the content id,
computed with built-in functions only. It is fixed for the life of the queue.

The same noise feeds two ranks. Both are descending; ties go by content type,
then content id.

- Admission rank $a_i = H_i + G_{q,i}$. It decides which candidates enter the
  window and which undelivered rows leave it (4.5). It does not depend on the
  request.
- Serving rank $r_i = s_i + G_{q,i}$ with
  $s_i = \max\big(-\ln 4,\ \min(\ln 4,\ T_i + H_i)\big)$. It orders the rows of
  the window when a page is served (4.6).

Without interests the two ranks are equal. So, apart from the rules of 4.5 and
4.6 (pins, reserve, room, diversity), the delivered order is the same as if
there were no window: a Plackett-Luce sample over everything eligible with
weights $e^{H_i}$, and a uniform random permutation when every $H_i = 0$. With
interests, the rows of the window are drawn with weights $e^{s_i}$.

Stage 4 adds terms inside the same clamp (4.12). Nothing else changes.

## 4.5 The queue and its window

When a fill runs. A request runs at most one fill, before it selects new rows,
in any of these cases:

- the queue is new;
- the request starts a visit;
- the window holds fewer than $n + 24$ undelivered rows, $n$ being the number of
  new rows the page needs (4.6);
- none of the above applied and the window turns out unable to supply $n$
  eligible rows.

What a fill does, in this order:

1. Refresh. It removes the undelivered rows that are no longer eligible and
   recomputes the labels and the hot score of the other undelivered rows.
2. Featured. Admit the next batch in the existing featured order and within the
   configured quantity. Preserve the reserve for both kinds. Remaining featured
   items are admitted on later fills.
3. Fresh. Among the candidates first published within the last 14 days and, in a
   later fill, after the previous fill, it adds and pins the newest first: at
   most one per post author, at most 3.
4. Reserve. While the window holds fewer than 40 posts and a candidate post
   exists, it adds the candidate post with the best admission rank. Then the
   same for Catalog records.
5. Top-up. While the window holds fewer than 240 rows and a candidate exists, it
   adds the candidate with the best admission rank.

Making room. Steps 3 and 4 also work on a full window. Before such a row is
added to a window of 240, the fill removes one undelivered row that is not
pinned: the one with the lowest admission rank among the kinds that hold more
than 40 rows. The removed item was never shown and has no row any more, so it is
a candidate again in later fills. If nothing can be removed, the row is not
added.

Pin order. Featured rows in today's order, then fresh rows, newest first.

Rows. A row stores its noise, its pin, the item's labels and its hot score.
Delivered rows stay in the queue; their count is bounded by what the visitor
consumed.

A fill never reads the interests of the request. It inserts at most 240 rows,
removes at most 240 and updates at most 240.

## 4.6 Serving a page of P rows

1. First, the delivered rows with an ordinal greater than after that are not
   listed in passed and are still eligible, in ordinal order, at most P.
2. If these are fewer than P, the page needs $n$ new rows. After the fill
   decision of 4.5, select them from the eligible rows of the window: pinned
   rows in pin order, then the others by serving rank, under two rules:

- Room. Of the $n$ new rows, at least
  $\min(\lfloor n/6 \rfloor, \text{available})$ are posts and at least
  $\min(\lfloor n/6 \rfloor, \text{available})$ are Catalog records. Skip a
  candidate when placing it would make that impossible with the slots left.
- Diversity. Among the candidates Room allows, do not place a row whose run key
  equals the run key of both rows before it in ordinal order while another
  candidate can be placed. Run key: the author id for a post; the calligrapher
  token for a Catalog record with exactly one; none otherwise.

3. The selected rows receive the next ordinals and count as delivered.

Ranking happens here, at request time, with the interests of this request and of
no other. A row is written once, when it is delivered.

Requests on one queue are processed one at a time, and a second request that
arrives meanwhile still succeeds. A request repeated with the same after, passed
and page size returns the same rows, so a retry never skips cards.

## 4.7 Paging, resume and the end

- Start of a list. The first request of a list carries a start: after and
  passed. Every later request of the same list carries after = the highest
  ordinal the list holds and the same passed.
- New visitor. No stored queue: the request creates one, with after 0 and an
  empty passed.
- Reload or reopen. The start is the stored passed prefix and the stored passed
  ordinals above it. Delivered cards that were not passed return in order;
  passed cards never return; then new rows follow.
- Restore. When the Web rebuilds a list it showed before (today: the return from
  sign-in), it reuses that list's start and loads until it holds as many cards
  as before. Delivered rows never change, so the list comes back the same, apart
  from items that are no longer eligible.
- Passed state. The passed prefix is the highest ordinal such that every card
  the Web was given at or below it has been passed. passed carries at most 200
  ordinals; with more, the Web treats the oldest cards below them as passed.
  Tabs of one browser share the stored state: a tab merges its passed state into
  what is stored and never lowers it.
- hasMore is true when undelivered rows remain in the window after this
  response, or when a delivered row above the returned range was not returned.
  It is never false while an eligible item is still undelivered. A response with
  no rows is only given after a fill, has hasMore false, and means that nothing
  eligible is left.
- End. After a response with hasMore false the Web stops loading by itself. When
  every card of the list has been passed, it sends one confirming request. Rows
  that come back are appended and paging goes on as usual. If none come back,
  the feed shows the end state of section 6 and sends nothing more by itself.
  Its button starts a new round, which is simply a new queue.
- At load. If the first response of a stored queue has no rows, the Web starts
  one new round by itself. If the first response of a new queue has no rows, the
  feed shows its existing empty message and starts nothing by itself.
- If browser storage is unavailable, every load starts a new queue and the feed
  still works.

## 4.8 Ownership, lifetime and cleanup

- Token. Creating a queue returns a resume token once: 32 random bytes. The
  browser keeps it; the server keeps only its SHA-256 digest. Every later
  request on the queue must present it. The token travels in the request body
  only: never in a URL, an analytics payload or a log. The queue id is public
  and remains the analytics sequence id.
- Viewer. The route identifies the viewer by the session alone, as the existing
  GET does. It is open to guests and does not use the account assertion header.
- Binding. A guest queue continued with its token by a signed-in viewer becomes
  that viewer's queue, so returning from sign-in shows the same list. A bound
  queue is refused for guests and for other viewers. Signing out starts a new
  queue.
- Refusal. Unknown queue, wrong or missing token, wrong viewer or expired queue:
  HTTP 409, with no detail that tells these cases apart.
- Lifetime. D4. Every request with the queue id counts as use.
- Cleanup. A sweep runs on a creation request and on the first request of a
  visit, in a statement of its own outside the request's transaction, as the
  existing sweep does. It takes expired queues oldest first and deletes their
  rows in batches: at most 5,000 rows per sweep, from at most 20 queues. A queue
  record is deleted only when it has no rows left, at most 20 per sweep, so a
  queue too large for one sweep is finished by later ones. Sweeps that run at
  the same time do not wait for each other. An expired queue is refused from the
  moment it expires, whether or not it was swept yet.
- Account deletion deletes the account's queues in the deletion transaction.

## 4.9 What is kept where

| Kept in the browser                                                                                                                                                                | Kept in the queue tables, per queue                                                                                                                                                    | Never kept in the queue tables                                                  |
| ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------- |
| queue id and resume token; the start of the current list; passed prefix and passed ordinals; interest choices; the personalization switch; whether the interest card was dismissed | token digest; viewer id once bound; creation, last-use and last-fill time; window rows with noise, pin, the item's labels and hot score; delivered rows with ordinal and delivery time | interest choices; the personalization switch; which cards were passed or opened |

Three things outside the queue tables stay as they are and must be described
truthfully:

- The post hot score is computed from the existing public interactions (likes,
  favorites, comments and replies) of all accounts (D16).
- Product analytics, where it runs, keeps recording its existing events
  (impressions and opens with the content id, the position and the sequence id,
  which for this feed is the queue id) under its existing exclusions and
  retention. This task adds the ranking version to them.
- What a queue delivered while interests were sent reflects those interests. The
  interests themselves are not stored.

The privacy text states exactly this, the lifetimes of D4 in the wording "after
that the record is no longer used and is removed by a later cleanup", the
binding to the account after sign-in, and where to turn personalization off.

## 4.10 Ranking version and analytics

- The response carries rankingVersion = the algorithm id, a colon, and the mode:
  open (no interests used) or tags. The algorithm id is d1; it changes whenever
  a rule or constant of section 4 changes.
- The Web attaches the ranking version to the analytics events of the Discover
  feed. position keeps its meaning and its source: the card's place in the list
  on screen, set by the shared layout (fact 8). This is what a later popularity
  prior needs: exposure under a known order that is not fixed.
- Once the feed supplies a version, the rankingVersion capability statement must
  stop saying it is not collected.

## 4.11 Constants

| Constant                                                                     | Value                                                       |
| ---------------------------------------------------------------------------- | ----------------------------------------------------------- |
| algorithm id                                                                 | d1                                                          |
| page size                                                                    | 12 (1 to 24 accepted)                                       |
| window limit; rows kept after a page before a fill is due; reserve per kind  | 240; 24; 40                                                 |
| visit gap                                                                    | 10 minutes                                                  |
| fresh window; per fill; per author                                           | 14 days; 3; 1                                               |
| lifetime                                                                     | 24 hours, or 14 days after last use once continued          |
| passed list                                                                  | 200 ordinals                                                |
| tag weight; clamp                                                            | \ln 2 per matched dimension; \pm \ln 4                      |
| hot weights; half-life; factor; cap                                          | like 1, favorite 1, comment or reply 2; 30 days; 1/2; \ln 2 |
| diversity run                                                                | 2                                                           |
| room                                                                         | \lfloor n/6 \rfloor of each kind                            |
| offer threshold; card position; minimum options; interest values per request | 3 items; after the 6th card; 4; 12                          |
| sweep bound                                                                  | 5,000 rows and 20 queues per sweep                          |
| token                                                                        | 32 random bytes; the server stores the SHA-256 digest       |

## 4.12 Later stages (specified, not built by this task)

Write these into the design record as specified and not built. Do not implement
them here.

Stage 3: labels chosen by the author. A post revision may carry labels from the
same vocabularies: one category, up to two scripts, one era. The author picks
them in the composer and may skip. They are source 1 of section 4.3. Task
discover-post-labels-v1; start it with yoyi-task plan, because it changes the
publishing contract, the composer and the Admin views of a revision.

Stage 4: behavior weights, popularity prior, signed-in signals. Task
discover-behavior-weights-v1. Gate: at least 8,400 Discover impressions that
carry a ranking version within a trailing 28 days. The figure is the total a
two-arm comparison of a 3.75% against a 5% open rate needs with equal arms, a
two-sided 5% level, 80% power and independent impressions (4,200 per arm).
Impressions of one visitor are not independent, so reaching the gate allows the
design of stage 4 to start; it is not evidence that an experiment has that
power.

- Marks. The Web reports, in the request body, which delivered cards were
  viewable (at least 50% visible for at least 1 second, the existing impression
  rule) and which were opened. An open is recorded when Detail data has loaded
  successfully for a card opened from the feed, and it must work with the
  analytics runtime off. The server stores both per delivered row.
- Estimate. With $p_0 = 0.0375$ and $m_0 = m = 20$, $N$ and $K$ the queue's
  viewable and opened counts, and $n_v$, $k_v$ those counts over rows that carry
  the label value $v$:

$$p_u = \frac{K + m_0\,p_0}{N + m_0}, \qquad \ell_v = \frac{(k_v + m\,p_u)/(n_v + m)}{p_u}$$

$$B_i = \sum_d \frac{c_d}{|V_d(i)|} \sum_{v \in V_d(i)} \ln \ell_v$$

with $c_d$ = 1.0 for calligrapher and for the post author, 0.7 for script, 0.5
for era and for category. Checks: $N = 24$, $K = 3$ give $p_u = 0.0852$;
$(n_v, k_v) = (8, 2)$ gives $\ell_v = 1.55$; $(10, 0)$ gives 0.67.

- Rounds. A new round's request carries the old queue's id and token and its
  pending marks. The server applies them to the old queue, then carries half of
  its totals into the new queue.
- Popularity. $Q_i$ is the smoothed open rate of item $i$ over analytics events
  that carry a ranking version, relative to $p_0$, on a log scale, cached in
  process for up to an hour.
- Signed in. A liked or favorited item counts as one viewable and opened
  observation for its labels without changing $N$ or $K$. A post by a followed
  author gets $\ln 2$.
- Score: $s_i = \mathrm{clamp}(T_i + H_i + B_i + Q_i + F_i)$ with the same
  bounds. Turning personalization off also removes the stored marks. Stage 4
  changes section 4.9 and the privacy text.

## Release and rollback

Apply community migration `20261201010000_discover_queues.sql`, then apply the
matching guarded Discover grants from
`infra/development/work-publishing/grant-runtime.sql` for the actual runtime
role. Both database arrangements use the same queue tables on the App role.
Deploy the Backend before the Web; older clients continue calling GET. To roll
back the Web behavior, restore the client that calls GET. The additive tables
can remain while previously issued queues expire.

Queue creation can insert up to 240 window rows and mark at most one page as
delivered. Its sweep can additionally remove up to 5,000 rows and 20 expired
parents. A per-client creation limit is advisable. Its key depends on the
trusted real-client address at the site's ingress. Deployment, Production
grants, rate limiting and configuration are separate release decisions.

The feed checks live eligibility for every response. Fresh and editorial pins
are served ahead of ordinary new rows subject to room and run constraints. The
browser's saved list start also preserves its sparse exclusions throughout a
sign-in restoration. Interest options count each eligible item once per value.

Development acceptance uses disposable synthetic records. Real-data coverage of
the dictionary and missing timeline links requires an authorized inventory of
the intended data set.
