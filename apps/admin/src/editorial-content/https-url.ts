/** Field rule: empty, or an https address with no account in it. */
export const httpsUrl = (value: unknown): true | string => {
  if (value === undefined || value === null || value === "") return true;
  if (typeof value !== "string") return "仅接受 https 链接";
  try {
    const url = new URL(value);
    return url.protocol === "https:" && !url.username && !url.password
      ? true
      : "仅接受 https 链接";
  } catch {
    return "仅接受 https 链接";
  }
};
