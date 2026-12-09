import type { ContentIdentity } from "@moya/contracts";
import { contentShareUrl } from "../authors/content-share-url";
import type { HomeFeed } from "../home/home-feed";

export const androidApplicationId = "com.artvenn.app";

export type AndroidOpenInAppDestination =
  | { readonly target: ContentIdentity }
  | { readonly feed: HomeFeed }
  | { readonly topicId: string }
  | { readonly authorId: string };

/** The certified HTTPS origin, a public product route and its Web fallback. */
export function androidOpenInAppUrl(
  host: string,
  destination: AndroidOpenInAppDestination,
): string {
  const origin = `https://${host}`;
  const url =
    "target" in destination
      ? contentShareUrl(destination.target, origin)
      : new URL("/", origin);
  if ("feed" in destination && destination.feed !== "discover") {
    url.searchParams.set("feed", destination.feed);
  }
  if ("topicId" in destination)
    url.searchParams.set("topic", destination.topicId);
  if ("authorId" in destination)
    url.searchParams.set("authorId", destination.authorId);
  // The intent fragment owns the Android descriptor. The content query already
  // identifies Detail in the app. Preserve the complete public URL for the browser.
  return `intent://${url.host}${url.pathname}${url.search}#Intent;scheme=https;package=${androidApplicationId};S.browser_fallback_url=${encodeURIComponent(url.href)};end`;
}
