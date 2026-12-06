import { Buffer } from "node:buffer";
import console from "node:console";
import { randomBytes } from "node:crypto";
import { constants } from "node:fs";
import {
  lstat,
  mkdir,
  open,
  readFile,
  realpath,
  rename,
  rm,
  writeFile,
} from "node:fs/promises";
import path from "node:path";
import process from "node:process";
import { URL, pathToFileURL } from "node:url";
import { parseEnv } from "node:util";

const roles = {
  app: "yoyi_dev_app",
  owner: "yoyi_dev_owner",
  issuer: "yoyi_dev_article_issuer",
  control: "yoyi_dev_article_control",
};
const credentialLengths = {
  control: 43,
  issuer: 43,
  providerIndex: 44,
  providerSeal: 44,
  wrapperIndex: 44,
  wrapperSeal: 44,
  cookie: 43,
};
const consentClient = JSON.stringify([
  {
    clientId: "artvenn-development-article",
    family: "artvenn-development-article",
    label: "本机专题助手（Development）",
    redirectUris: ["http://127.0.0.1:3004/callback"],
  },
]);

const fail = (message) => {
  throw new Error(message);
};
const contains = (parent, child) =>
  child === parent || child.startsWith(parent + path.sep);

function localDatabase(raw, role) {
  let url;
  try {
    url = new URL(raw);
  } catch {
    fail("需要常用 Development 的数据库配置。");
  }
  if (
    !["postgresql:", "postgres:"].includes(url.protocol) ||
    !["127.0.0.1", "localhost"].includes(url.hostname) ||
    url.port !== "54330" ||
    url.pathname !== "/yoyi_dev" ||
    url.username !== role ||
    !url.password ||
    url.hash ||
    [...url.searchParams].some(
      ([key, value]) => key !== "sslmode" || value !== "disable",
    )
  )
    fail("准备步骤仅适用于本机 54330 上的 yoyi_dev 和现有 Development 角色。");
  return url;
}

export function developmentArticlePlan(environment, args) {
  if (
    environment.NODE_ENV !== "development" ||
    environment.MOYA_CONTENT_SOURCE !== "payload" ||
    ![undefined, "127.0.0.1", "localhost"].includes(environment.HOST) ||
    ![undefined, "3001"].includes(environment.PORT)
  )
    fail("需要使用本机 3001 的 Payload Development 配置。");
  if (
    ![1, 3].includes(args.length) ||
    (args.length === 3 && args[1] !== "--web-origin")
  )
    fail(
      "用法：dev:article:prepare <媒体绝对路径> [--web-origin http://127.0.0.1:3000]",
    );
  const mediaRoot = args[0];
  if (
    !path.isAbsolute(mediaRoot) ||
    path.normalize(mediaRoot) !== mediaRoot ||
    mediaRoot === path.dirname(mediaRoot) ||
    mediaRoot.endsWith(path.sep) ||
    /[,'"\r\n]/u.test(mediaRoot) ||
    mediaRoot.includes(String.fromCharCode(0))
  )
    fail("媒体根目录必须是规范化的私有绝对路径。");
  const web = args[2] ?? "http://127.0.0.1:3000";
  let consent;
  try {
    consent = new URL(web);
  } catch {
    fail("Web 入口必须是本机 127.0.0.1 的 HTTP origin。");
  }
  if (
    consent.hostname !== "127.0.0.1" ||
    consent.protocol !== "http:" ||
    consent.origin !== web ||
    !consent.port ||
    ["3001", "3003", "3004"].includes(consent.port)
  )
    fail("Web 入口必须是具有独立端口的本机 127.0.0.1 HTTP origin。");
  const migration = localDatabase(
    environment.APP_MIGRATION_DATABASE_URL,
    roles.owner,
  );
  return { migration, mediaRoot, web };
}

const makeSecret = () => randomBytes(32).toString("base64url");
const fromSecret = (value) =>
  Buffer.from(value, "base64url").toString("base64");

async function privateDirectory(directory) {
  await mkdir(directory, { mode: 0o700, recursive: true });
  const info = await lstat(directory);
  if (
    !info.isDirectory() ||
    info.uid !== process.getuid() ||
    (info.mode & 0o077) !== 0 ||
    (await realpath(directory)) !== directory
  )
    fail("已有目录必须是归当前用户所有、无符号链接且仅所有者可访问的目录。");
}

async function loadOrCreateSecrets(directory) {
  const file = path.join(directory, "state.json");
  try {
    const material = Object.fromEntries(
      Object.keys(credentialLengths).map((key) => [key, makeSecret()]),
    );
    for (const [key, length] of Object.entries(credentialLengths)) {
      if (length === 44) material[key] = fromSecret(material[key]);
    }
    material.setupId = randomBytes(16).toString("hex");
    await writeFile(file, JSON.stringify(material), {
      flag: "wx",
      mode: 0o600,
    });
  } catch (error) {
    if (error.code !== "EEXIST") throw error;
  }
  const fd = await open(
    file,
    constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK,
  );
  try {
    const info = await fd.stat();
    if (
      !info.isFile() ||
      info.uid !== process.getuid() ||
      info.nlink !== 1 ||
      (info.mode & 0o077) !== 0 ||
      info.size > 4096
    )
      fail("本机文章助手配置文件不安全。");
    const material = JSON.parse(await fd.readFile("utf8"));
    if (
      !/^[0-9a-f]{32}$/u.test(material.setupId) ||
      Object.entries(credentialLengths).some(
        ([key, length]) =>
          typeof material[key] !== "string" ||
          material[key].length !== length ||
          !/^[\w+/=-]+$/u.test(material[key]),
      )
    )
      fail("本机文章助手配置文件格式不可用。");
    return material;
  } finally {
    await fd.close();
  }
}

const roleIdentifierSql = /^[a-z_]+$/u;
async function provisionRoles(db, material) {
  const roleComment = `ArtVenn Development article authorization v1 (${material.setupId})`;
  try {
    await db.query("BEGIN");
    // The generated passwords travel as bind values. Refuse to submit any until
    // statements and parameters are disabled in this setup transaction's logs.
    await db.query(
      "SET LOCAL log_statement = 'none'; SET LOCAL log_min_duration_statement = -1; SET LOCAL log_min_duration_sample = -1; SET LOCAL log_transaction_sample_rate = 0; SET LOCAL log_min_error_statement = 'panic'; SET LOCAL log_error_verbosity = 'terse'; SET LOCAL log_parameter_max_length = 0; SET LOCAL log_parameter_max_length_on_error = 0",
    );
    const existing = await db.query(
      `SELECT rolname, rolcanlogin AND NOT (rolsuper OR rolbypassrls OR rolcreatedb OR rolcreaterole OR rolreplication OR rolinherit) AS restricted, shobj_description(oid,'pg_authid') AS marker FROM pg_roles WHERE rolname=ANY($1::text[])`,
      [[roles.issuer, roles.control]],
    );
    if (
      existing.rows.some((row) => !row.restricted || row.marker !== roleComment)
    )
      fail("发现非本步骤管理的文章助手角色，请保留现有角色并核对本地配置。");
    for (const kind of ["issuer", "control"]) {
      const role = roles[kind];
      if (existing.rows.some((row) => row.rolname === role)) continue;
      if (!roleIdentifierSql.test(role)) fail("文章助手角色配置不可用。");
      await db.query("SELECT set_config('article_setup.password', $1, true)", [
        material[kind],
      ]);
      await db.query(`DO $$BEGIN
        EXECUTE format('CREATE ROLE %I LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOREPLICATION NOINHERIT PASSWORD %L', '${role}', current_setting('article_setup.password'));
        COMMENT ON ROLE ${role} IS '${roleComment}';
      END$$;`);
    }
    await db.query(
      "SELECT set_config('article_authoring.issuer_role',$1,true), set_config('article_authoring.control_role',$2,true), set_config('article_authoring.resource_role',$3,true)",
      [roles.issuer, roles.control, roles.app],
    );
    const grants = await readFile(
      new URL(
        "../infra/development/article-authoring/grant-delegation.sql",
        import.meta.url,
      ),
      "utf8",
    );
    await db.query(grants);
    await db.query("COMMIT");
  } catch {
    await db.query("ROLLBACK").catch(() => {});
    // Do not emit driver exceptions, statement text or private URLs.
    fail(
      "Development 角色准备失败。请确认 dev:migrate 已通过，并检查本地角色和配置文件。",
    );
  }
}

function roleUrl(app, name, password = "") {
  const url = new URL(app);
  url.username = name;
  url.password = password;
  return url.href;
}

const serializeEnv = (entries) =>
  Object.entries(entries)
    .map(([name, value]) => {
      if (/['\r\n]/u.test(value)) fail("无法安全写入 Development 环境配置。");
      return `${name}='${value}'`;
    })
    .join("\n") + "\n";

async function writePrivateEnv(directory, name, entries) {
  const dest = path.join(directory, name);
  const temporary = path.join(
    directory,
    `.${name}.${randomBytes(12).toString("hex")}`,
  );
  try {
    const contents = serializeEnv(entries);
    // Detect a quoting regression before persisting any generated credentials.
    const parsed = parseEnv(contents);
    if (Object.entries(entries).some(([key, value]) => parsed[key] !== value))
      fail("Development 环境文件引号无效。");
    await writeFile(temporary, contents, { flag: "wx", mode: 0o600 });
    await rename(temporary, dest);
  } finally {
    await rm(temporary, { force: true });
  }
}

export async function prepareDevelopmentArticle(
  environment,
  args,
  workspace = process.cwd(),
) {
  const plan = developmentArticlePlan(environment, args);
  const root = await realpath(workspace);
  for (const base of [root, "/tmp", "/private/tmp"]) {
    if (contains(base, plan.mediaRoot))
      fail("素材目录必须在 Git 工作区和系统临时目录之外。");
  }
  for (
    let dir = plan.mediaRoot;
    dir !== path.dirname(dir);
    dir = path.dirname(dir)
  ) {
    const git = await lstat(path.join(dir, ".git")).catch((error) => {
      if (error.code === "ENOENT") return null;
      throw error;
    });
    if (git !== null) fail("素材目录不得位于任何 Git 工作区内。");
  }
  const directory = path.join(root, ".local", "article-development");
  const store = path.join(plan.mediaRoot, "store"),
    work = path.join(plan.mediaRoot, "work");
  const media = {
    WORK_MEDIA_STORE_DIR: store,
    WORK_MEDIA_WORK_DIR: work,
    WORK_MEDIA_TOOLS_IMAGE: "yoyi-work-publishing-media-tools:v2",
    WORK_MEDIA_WORKER: "embedded",
  };
  const { parsePublishingMediaConfig } =
    await import("../services/backend-production/dist/publishing/config.js");
  const { assertPrivateMediaDirectory } =
    await import("../services/backend-production/dist/storage/publishing-media-store.js");
  // Match the Backend's mount and temporary-directory rules before any role changes.
  parsePublishingMediaConfig(media);
  for (const dir of [plan.mediaRoot, store, work]) await privateDirectory(dir);
  await assertPrivateMediaDirectory(store);
  await assertPrivateMediaDirectory(work);
  await privateDirectory(directory);
  const { createPostgresPool, parsePostgresConfig, closePostgresPool } =
    await import("../services/catalog-postgres/dist/index.js");
  const pool = createPostgresPool(
    parsePostgresConfig({ DATABASE_URL: plan.migration.href }),
  );
  let db;
  try {
    db = await pool.connect();
    // Keep one session lock until both overlays have been published. An
    // interrupted process drops the lock with its database connection.
    const result = await db.query(
      "SELECT pg_try_advisory_lock(hashtext('artvenn-dev-article-provision-v1')) AS acquired",
    );
    if (!result.rows[0]?.acquired) fail("另一轮 Development 准备正在运行。");
    const material = await loadOrCreateSecrets(directory);
    await provisionRoles(db, material);
    await writeRuntimeConfig(directory, plan, media, material);
  } finally {
    db?.release(true);
    await closePostgresPool(pool);
  }
}

async function writeRuntimeConfig(directory, plan, media, material) {
  // Only the migration connection is read here. The running Backend checks
  // that its App connection and the new Article roles point to the same DB.
  const target = roleUrl(plan.migration, roles.app);
  const shared = {
    ARTICLE_AUTHORING_ENABLED: "true",
    ARTICLE_AUTHORIZATION_PORT: "3003",
    ARTICLE_AUTHORING_ISSUER: "http://localhost:3003",
    ARTICLE_AUTHORING_CONSENT_ORIGIN: plan.web,
    ARTICLE_AUTHORING_RESOURCE: "http://127.0.0.1:3001/mcp/article-authoring",
    ARTICLE_AUTHORING_CLIENTS: consentClient,
    ARTICLE_AUTHORING_WRAPPER_INDEX_KEY: material.wrapperIndex,
    ARTICLE_AUTHORING_WRAPPER_SEAL_KEY: material.wrapperSeal,
  };
  await writePrivateEnv(directory, "issuer.env", {
    ...shared,
    NODE_ENV: "development",
    ARTICLE_AUTHORIZATION_DATABASE_URL: roleUrl(
      target,
      roles.issuer,
      material.issuer,
    ),
    ARTICLE_AUTHORING_PROVIDER_INDEX_KEY: material.providerIndex,
    ARTICLE_AUTHORING_PROVIDER_SEAL_KEY: material.providerSeal,
    ARTICLE_AUTHORING_COOKIE_KEY: material.cookie,
  });
  await writePrivateEnv(directory, "backend.env", {
    ...shared,
    ...media,
    ARTICLE_AUTHORIZATION_DATABASE_TARGET: roleUrl(target, roles.issuer),
    ARTICLE_AUTHORING_CONTROL_DATABASE_URL: roleUrl(
      target,
      roles.control,
      material.control,
    ),
  });
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  try {
    await prepareDevelopmentArticle(process.env, process.argv.slice(2));
    console.info(
      "常用 Development 文章助手和素材配置已准备。Private overlays: .local/article-development/",
    );
  } catch {
    console.error(
      "Development 文章助手/素材准备失败。请检查本地 dev:migrate、参数和私有目录权限。",
    );
    process.exitCode = 1;
  }
}
