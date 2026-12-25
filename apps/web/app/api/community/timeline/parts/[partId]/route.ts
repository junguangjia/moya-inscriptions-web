import { relayServerAuthorCommunity } from "../../../../../../lib/public-api/server";
import { relayServerTimelinePart } from "../../../../../../lib/public-api/timeline-relay";

export const runtime = "nodejs";

interface TimelinePartRouteContext {
  params: Promise<{ partId: string }>;
}

/**
 * timeline-fast-load-v1: one part of the list, named by its content. `parts`
 * is a valid entry id too, and `posts` no part's id: that path is the posts of
 * such a row (timeline-posts-v1) and stays the community relay's.
 */
export const GET = async (
  request: Request,
  context: TimelinePartRouteContext,
): Promise<Response> => {
  const { partId } = await context.params;
  return partId === "posts"
    ? relayServerAuthorCommunity(request)
    : relayServerTimelinePart(request, partId);
};
