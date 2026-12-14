import type { ContentCard, ContentIdentity } from "@moya/contracts";
import { AuthorRequestError } from "./author-data";

/** Public metadata reads only; local lists never become a server collection.
 * Resolves in order, with at most twelve reads in flight. */
export const resolveLocalContent = async (
  targets: readonly ContentIdentity[],
  read: (target: ContentIdentity) => Promise<ContentCard>,
  current: () => boolean = () => true,
): Promise<ContentCard[]> => {
  const items: ContentCard[] = [];
  for (let offset = 0; offset < targets.length; offset += 12) {
    if (!current()) return [];
    const batch = await Promise.all(
      targets.slice(offset, offset + 12).map((target) =>
        read(target).catch((error: unknown) => {
          if (error instanceof AuthorRequestError && error.status === 404)
            return null;
          throw error;
        }),
      ),
    );
    for (const item of batch) if (item) items.push(item);
  }
  return items;
};
