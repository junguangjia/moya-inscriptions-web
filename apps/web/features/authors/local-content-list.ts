import type { ContentCard, ContentIdentity } from "@moya/contracts";
import { AuthorRequestError } from "./author-data";

/** Public metadata reads only; local lists never become a server collection.
 * Resolves one page (at most twelve targets) in order; a deleted item is
 * left out. */
export const resolveLocalContent = async (
  targets: readonly ContentIdentity[],
  read: (target: ContentIdentity) => Promise<ContentCard>,
): Promise<ContentCard[]> =>
  (
    await Promise.all(
      targets.map((target) =>
        read(target).catch((error: unknown) => {
          if (error instanceof AuthorRequestError && error.status === 404)
            return null;
          throw error;
        }),
      ),
    )
  ).filter((item): item is ContentCard => item !== null);
