import { randomBytes } from "node:crypto";
const makeFixtureResumeToken = () => randomBytes(32).toString("base64url");
/** The fixed browser fixtures retain their supplied content order. */
export const fixtureQueuePage = <T>(
  items: readonly T[],
  request: {
    queue?: string;
    after?: number;
    passed?: number[];
    pageSize?: number;
  },
) => {
  const queue = request.queue ?? "f0de661e-3527-4c37-8d46-af96c5e5cf74";
  const rows = items
    .map((item, i) => ({ item, ordinal: i + 1 }))
    .filter(
      (r) =>
        r.ordinal > (request.after ?? 0) &&
        !request.passed?.includes(r.ordinal),
    );
  const page = rows.slice(0, request.pageSize ?? 12);
  return {
    queue,
    ...(request.queue ? {} : { token: makeFixtureResumeToken() }),
    items: page.map((r) => r.item),
    ordinals: page.map((r) => r.ordinal),
    rankingVersion: "d1:open",
    hasMore: rows.length > page.length,
  };
};
