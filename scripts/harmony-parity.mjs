import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const ROOT = fileURLToPath(new URL("../", import.meta.url));
const OPENAPI = "services/public-api/openapi/openapi.json";
const MATRIX = "apps/harmony/parity/parity.json";
const METHODS = new Set([
  "get",
  "put",
  "post",
  "delete",
  "options",
  "head",
  "patch",
  "trace",
  "query",
]);
const STATUSES = ["pending", "native", "embedded", "not-applicable"];
const INCREMENTS = [
  "H0.5",
  "H1",
  "H2",
  "H3",
  "H4",
  "H5",
  "H6",
  "H7",
  "S1",
  "S2",
  "S3",
  "S4",
  "unassigned",
];
const SINGLE_LINE = /^[^\r\n]+$/u;
const SOURCE = /^(docs\/(?:[a-z0-9_-]+\/)*[a-z0-9_-]+\.md)#([\p{L}\p{N}_-]+)$/u;
// Owner decisions HD1 to HD12 in the HarmonyOS native client amendment.
const DECISION = /^HD(?:[1-9]|1[0-2])$/u;
const COMPANION_EDIT =
  "Update the matching HarmonyOS parity row in the same PR. This companion edit is in scope and needs no separate authorization.";

function line(value) {
  return (
    typeof value === "string" && value.trim() !== "" && SINGLE_LINE.test(value)
  );
}

function headingSlug(heading) {
  return heading
    .toLowerCase()
    .replace(/[^\p{L}\p{N}\s_-]/gu, "")
    .replace(/\s/gu, "-");
}

function hasSource(source, readSource) {
  if (/^#[1-9]\d*$/u.test(source)) return true;
  const match = SOURCE.exec(source);
  if (!match) return false;
  const [, file, fragment] = match;
  return readSource(file)?.has(fragment) ?? false;
}

function addRowFor(source, operation) {
  const id =
    operation.operationId ??
    source.toLowerCase().replaceAll(/[^a-z0-9]+/gu, "-");
  const summary = line(operation.summary)
    ? operation.summary
    : id
        .replace(/([a-z\d])([A-Z])/gu, "$1 $2")
        .replace(/^./u, (letter) => letter.toUpperCase());
  return {
    id,
    kind: "api",
    source,
    summary,
    status: "pending",
    increment: "unassigned",
    reason: "Assign a delivery increment in a later HarmonyOS task.",
  };
}

export function checkHarmonyParity(rows, openApi, readSource) {
  if (!Array.isArray(rows))
    return ["The HarmonyOS parity matrix must contain an array of rows."];
  if (
    !openApi?.paths ||
    typeof openApi.paths !== "object" ||
    Array.isArray(openApi.paths)
  )
    return ["OpenAPI must contain a paths object."];

  const operations = new Map(
    Object.entries(openApi.paths).flatMap(([path, item]) =>
      Object.entries(item)
        .filter(([method]) => METHODS.has(method))
        .map(([method, operation]) => [
          method.toUpperCase() + " " + path,
          operation,
        ]),
    ),
  );
  const ids = new Set();
  const covered = new Set();
  const errors = [];

  for (const [index, row] of rows.entries()) {
    if (!row || typeof row !== "object" || Array.isArray(row)) {
      errors.push(`Row ${index + 1}: expected an object.`);
      continue;
    }
    const id = line(row.id) ? row.id : `Row ${index + 1}`;
    if (!line(row.id)) errors.push(`${id}: a single-line id is required.`);
    if (ids.has(row.id)) errors.push(`${id}: duplicate id.`);
    ids.add(row.id);

    if (!line(row.summary))
      errors.push(`${id}: a single-line summary is required.`);
    if (!STATUSES.includes(row.status)) errors.push(`${id}: invalid status.`);
    if (
      !INCREMENTS.includes(row.increment) ||
      (row.increment === "unassigned" &&
        (row.kind !== "api" || row.status !== "pending"))
    )
      errors.push(`${id}: invalid increment.`);

    if (row.kind === "api") {
      if (!operations.has(row.source))
        errors.push(
          `${id}: unknown OpenAPI operation ${JSON.stringify(row.source)}. Remove the row if the operation was withdrawn. ${COMPANION_EDIT}`,
        );
      if (covered.has(row.source))
        errors.push(`${id}: duplicate OpenAPI operation ${row.source}.`);
      covered.add(row.source);
    } else if (row.kind === "behavior") {
      if (!line(row.source) || !hasSource(row.source, readSource))
        errors.push(
          `${id}: expected an existing documentation heading or an Issue reference. Replace the reference if the heading moved. ${COMPANION_EDIT}`,
        );
    } else {
      errors.push(`${id}: invalid kind.`);
    }

    const requiresDecision =
      row.status === "embedded" || row.status === "not-applicable";
    if ((requiresDecision || row.reason !== undefined) && !line(row.reason))
      errors.push(`${id}: a single-line reason is required.`);
    if (
      (requiresDecision || row.decision !== undefined) &&
      !DECISION.test(row.decision ?? "")
    )
      errors.push(
        `${id}: an Owner decision id (HD1-HD12) is required for this disposition.`,
      );
    if (
      (row.status === "native" ||
        row.status === "embedded" ||
        row.evidence !== undefined) &&
      !line(row.evidence)
    )
      errors.push(`${id}: a PR, Issue, or test evidence reference is required.`);
  }

  for (const [source, operation] of operations) {
    if (!covered.has(source)) {
      errors.push(
        `Missing OpenAPI operation ${source}. Add this pending row as printed. A HarmonyOS task assigns its increment later. ${COMPANION_EDIT}\n${JSON.stringify(addRowFor(source, operation), null, 2)}`,
      );
    }
  }
  return errors;
}

export function summarizeHarmonyParity(rows) {
  const byStatus = Object.fromEntries(STATUSES.map((status) => [status, 0]));
  const byIncrement = {};
  for (const { status, increment } of rows) {
    byStatus[status]++;
    byIncrement[increment] ??= Object.fromEntries(
      STATUSES.map((value) => [value, 0]),
    );
    byIncrement[increment][status]++;
  }
  return {
    total: rows.length,
    api: rows.filter(({ kind }) => kind === "api").length,
    behavior: rows.filter(({ kind }) => kind === "behavior").length,
    byStatus,
    byIncrement: Object.fromEntries(
      INCREMENTS.filter((increment) => byIncrement[increment]).map(
        (increment) => [increment, byIncrement[increment]],
      ),
    ),
  };
}

export function loadHarmonyParity(root = ROOT) {
  const read = (path) => readFileSync(resolve(root, path), "utf8");
  const sources = new Map();
  const readSource = (file) => {
    if (!sources.has(file)) {
      try {
        const headings = read(file).matchAll(/^#{1,6}\s+(.+?)\s*#*$/gmu);
        sources.set(
          file,
          new Set(Array.from(headings, ([, heading]) => headingSlug(heading))),
        );
      } catch (error) {
        if (error.code !== "ENOENT") throw error;
        sources.set(file, null);
      }
    }
    return sources.get(file);
  };
  const rows = JSON.parse(read(MATRIX));
  const errors = checkHarmonyParity(rows, JSON.parse(read(OPENAPI)), readSource);
  return { rows, errors };
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(resolve(process.argv[1])).href
) {
  try {
    const args = process.argv.slice(2);
    if (
      args.length > 1 ||
      (args.length === 1 && !["--check", "--summary"].includes(args[0]))
    )
      throw new Error(
        "Usage: node scripts/harmony-parity.mjs [--check|--summary]",
      );
    const { rows, errors } = loadHarmonyParity();
    if (errors.length) throw new Error(errors.join("\n"));
    const summary = summarizeHarmonyParity(rows);
    console.log(
      args[0] === "--summary"
        ? JSON.stringify(summary, null, 2)
        : `HarmonyOS parity OK: ${summary.api} OpenAPI operations and ${summary.behavior} behavior rows.`,
    );
  } catch (error) {
    console.error(`HarmonyOS parity check failed: ${error.message}`);
    process.exitCode = 1;
  }
}
