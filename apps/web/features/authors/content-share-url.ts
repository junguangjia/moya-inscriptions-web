import type { ContentIdentity } from "@moya/contracts";

export const contentShareUrl = (target: ContentIdentity, origin: string) => {
  const url = new URL("/", origin);
  url.searchParams.set(
    target.type === "catalog" ? "catalogId" : "workId",
    target.id,
  );
  url.hash = "detail";
  return url;
};
