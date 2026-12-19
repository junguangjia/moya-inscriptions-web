// Run explicitly in a fresh, private Android release export. Gradle stays offline.
// Only the anonymous public directory is read. Never print response or config values.
import { createHash } from "node:crypto";
import {
  existsSync,
  mkdirSync,
  readFileSync,
  realpathSync,
  writeFileSync,
} from "node:fs";
import { dirname, join } from "node:path";

const MAX_RESPONSE = 4_000_000;
const MAX_DIRECTORY = 1024 * 1024;
const id = /^[a-z0-9-]{1,64}$/;

function check(condition) {
  if (!condition) throw new Error("Invalid timeline input");
}

function text(value) {
  check(
    typeof value === "string" &&
      value.length > 0 &&
      value.trim() === value &&
      value.length <= 200,
  );
  check(
    value.isWellFormed() && !/\0|:\/\/|^\/\/|(?:data|mailto):/i.test(value),
  );
  return value;
}

// Match TimelineDirectory.from, additionally dropping all publishing links.
// Never copy a row or media object wholesale, even after shape validation.
export function project(entries, savedAt) {
  check(Array.isArray(entries) && entries.length > 0 && entries.length <= 5000);
  check(Number.isSafeInteger(savedAt) && savedAt > 0);
  const ids = new Set();
  const portraits = Object.create(null);
  const rows = entries.map((row) => {
    check(id.test(text(row.id)) && !ids.has(row.id));
    ids.add(row.id);
    const { startYear, endYear, disputed, onAxis, groupId, groupTitle, media } =
      row;
    check(
      [startYear, endYear].every(
        (n) => Number.isInteger(n) && n && Math.abs(n) <= 3000,
      ),
    );
    check(
      startYear <= endYear &&
        typeof disputed === "boolean" &&
        typeof onAxis === "boolean",
    );
    check((groupId === null) === (groupTitle === null));
    if (groupId !== null) check(id.test(text(groupId)));
    if (row.catalogId !== null)
      check(
        typeof row.catalogId === "string" && /^\S{1,128}$/.test(row.catalogId),
      );
    if (media !== null) {
      check(
        media.kind === "image" &&
          [media.width, media.height].every(
            (n) => Number.isSafeInteger(n) && n > 0,
          ),
      );
      portraits[row.id] = media.height > media.width;
    }
    const result = {
      id: row.id,
      startYear,
      endYear,
      disputed,
      onAxis,
      groupId,
      catalogId: null,
      media: null,
    };
    for (const name of ["title", "fullTitle", "chapter", "precision"])
      result[name] = text(row[name]);
    for (const name of [
      "dateLabel",
      "groupTitle",
      "holder",
      "polity",
      "province",
    ]) {
      result[name] = row[name] === null ? null : text(row[name]);
    }
    return result;
  });
  const bytes = Buffer.from(
    JSON.stringify({ savedAt, timeline: { entries: rows }, portraits }),
  );
  check(bytes.length <= MAX_DIRECTORY);
  return bytes;
}

export async function download(properties, request = fetch) {
  const matches = [
    ...properties.matchAll(
      /^[ \t]*artvenn\.releaseBackendOrigin[ \t]*=[ \t]*([^\s]+)[ \t]*$/gm,
    ),
  ];
  check(matches.length === 1);
  const origin = matches[0][1].replace(/\/$/, "");
  const url = new URL(origin);
  check(url.protocol === "https:" && url.origin === origin);
  const response = await request(new URL("/v1/community/timeline", url), {
    headers: { Accept: "application/json" },
    credentials: "omit",
    redirect: "error",
    cache: "no-store",
    signal: AbortSignal.timeout(20_000),
  });
  check(
    response.status === 200 &&
      /^application\/json(?:;|$)/i.test(
        response.headers.get("content-type") ?? "",
      ),
  );
  const chunks = [];
  let size = 0;
  for await (const chunk of response.body) {
    size += chunk.length;
    check(size <= MAX_RESPONSE);
    chunks.push(chunk);
  }
  const decoded = new TextDecoder("utf-8", { fatal: true }).decode(
    Buffer.concat(chunks),
  );
  const { entries } = JSON.parse(decoded);
  const bytes = project(entries, Date.now());
  const sha256 = createHash("sha256").update(bytes).digest("hex");
  return {
    bytes,
    metadata: { sha256, rows: entries.length, bytes: bytes.length },
  };
}

async function main() {
  const root = realpathSync(import.meta.dirname);
  check(
    root === realpathSync(process.cwd()) &&
      existsSync(join(root, "app/build.gradle.kts")),
  );
  for (let dir = root; ; dir = dirname(dir)) {
    check(!existsSync(join(dir, ".git")));
    if (dir === dirname(dir)) break;
  }
  const assets = join(root, "app/src/release/assets");
  const file = join(assets, "timeline-v1.json");
  check(!existsSync(file));
  const { bytes, metadata } = await download(
    readFileSync(join(root, "local.properties"), "utf8"),
  );
  mkdirSync(assets, { recursive: true, mode: 0o700 });
  check(realpathSync(assets) === assets);
  writeFileSync(file, bytes, { flag: "wx", mode: 0o600, flush: true });
  console.log(JSON.stringify(metadata));
}

if (import.meta.main) {
  main().catch(() => {
    console.error(
      "Timeline preparation failed. Check the private export, release origin and public response.",
    );
    process.exitCode = 1;
  });
}
