# Owner Amendment — Personal Discover feed

- Status: Draft for Owner signature.
- Task:
  [discover-personal-feed-v1, Issue #445, revision r5](https://github.com/junguangjia/moya-inscriptions-web/issues/445).
- Applies to: stages 1 and 2 of the unfiltered Home Discover feed on the Web and
  its Backend in Development and Production. Production activation requires
  separate Owner approval.
- Effective date: on merge after the Owner signs this amendment, confirms the
  privacy wording and accepts the feature on a phone.

## Authority and scope

Modernize Constitution §17 items 1–3 for this subsystem. The Task authorizes the
two Discover routes, their public schemas, the queue implementation on the
existing application and PostgreSQL servers, and one forward community
migration. The migration creates the queue and row tables. The task permits a
content-keyed index for post engagement if the query plan justifies it. Runtime
grants are limited to the new statements.

Modernize the recommendation deferral in project status for rotation, optional
device interests and the post rules of stages 1 and 2. The design record
specifies the later author-chosen labels and behavior weights for separate
tasks. Those stages have their own decisions and release scope.

Modernize open hardening decision 2 for the new feed. Each queue holds at most
240 undelivered candidates and keeps a unique delivery record for each item it
has served. Each request serves at most one page, fills at most once and runs at
most one bounded sweep. The existing Discover GET retains its order,
materialization, eligibility and lifetime.

Preserve the rules for Catalog facts, import, publication and moderation. Permit
only the specified dictionary to infer private ordering labels from a post's
public title and declared authorship fields. These labels belong to the feed's
ranking process. They carry no editorial authority, appear on no post and do not
modify the post revision, timeline entry or Catalog record.

## Data and review

The queue records candidates and deliveries. Interests, the personalization
switch and passed state are held by the browser. The server stores the digest of
the queue's resume token. The design record specifies sign-in binding, expiry,
bounded cleanup, account deletion, and the separate roles of public post
engagement and product analytics.

The [design record](../../community/discover-personal-feed-v1.md) contains the
specified algorithm. The task record controls the approved paths, Behavior
Matrix, checks and delivery stop. Owner review on a phone, confirmation of
policy wording and the Owner's signature precede merge. Production migration,
grants, deployment and configuration each remain subject to the Owner's release
authority.
