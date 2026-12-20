import type { InscriptionFilters } from "@moya/contracts";

type Dimension = keyof InscriptionFilters;

export function filterLabel(key: Dimension, raw: string): string {
  if (raw === "@unknown") return "未知";
  if (raw === "@unsupplied") return "未提供";
  if (key === "originalRegion") return raw.replace(/^(.{2,})省$/u, "$1");

  // Keep the original tokens for queries. Only reduce recognized annotations;
  // the reader can inspect and select each original separately in 原文.
  const text = raw.normalize("NFKC");
  if (key === "script") {
    const main =
      text.match(/(?:^|;)碑文([篆隶楷行草]{1,2}书)/u) ??
      text.match(/^([篆隶楷行草]{1,2}书)[(;]/u) ??
      text.match(/^[一-鿿]{1,4}刻文含([篆隶楷行草]{1,2}书)/u);
    if (main) return main[1]!;
    if (/^[篆隶楷行草]书、[篆隶楷行草]书$/u.test(text))
      return text.replaceAll("书", "").replace("、", "·");
    return raw;
  }
  if (key === "dynasty") {
    const recut = text.match(/疑([\p{Script=Han}]{1,3}?)代?重刻/u);
    if (recut) return "疑" + recut[1] + "重刻";
    if (/^.{1,3}及.{1,3}代$/u.test(text))
      return text.slice(0, -1).replace("及", "·");
    const period = text.match(
      /^([\p{Script=Han}]{1,4}?)(?:代)?(?:\(|原书[,;])/u,
    );
    if (period) {
      const attribution = text.includes("(拟)")
        ? "拟"
        : text.includes("(传统归属)")
          ? "传"
          : "";
      return attribution + period[1];
    }
  }
  if (key === "calligrapher" || key === "textAuthor") {
    const name = text.match(/^([\p{Script=Han}·]{2,8})\(([^)]*)\)/u);
    if (
      name &&
      /^(原书|馆藏归名|馆藏归属|传|传统归属|据.*传统归属)/u.test(name[2]!)
    )
      return (name[2]!.includes("传") ? "传" : "") + name[1];
  }
  return raw;
}

// Group by the complete short name, never by a visually truncated prefix.
// Reserved states are distinct from a literal name with the same spelling.
export function filterGroups(
  key: Dimension,
  values: string[],
  original = false,
) {
  const groups = new Map<string, string[]>();
  for (const value of values) {
    const id =
      original || value === "@unknown" || value === "@unsupplied"
        ? value
        : "label:" + filterLabel(key, value);
    const group = groups.get(id);
    if (group) group.push(value);
    else groups.set(id, [value]);
  }
  return [...groups].map(([id, tokens]) => {
    const first = tokens[0]!;
    const label =
      original && first !== "@unknown" && first !== "@unsupplied"
        ? first
        : filterLabel(key, first);
    return { id, label, tokens };
  });
}
