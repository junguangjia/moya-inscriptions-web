import { strict as assert } from "node:assert";
import { test } from "node:test";
import { developmentArticlePlan } from "./prepare-development-article.mjs";

// Fictional local targets. The pure preflight never opens a database.
const development = {
  NODE_ENV: "development",
  MOYA_CONTENT_SOURCE: "payload",
  APP_DATABASE_URL:
    "postgresql://yoyi_dev_app:synthetic-app@127.0.0.1:54330/yoyi_dev",
  APP_MIGRATION_DATABASE_URL:
    "postgresql://yoyi_dev_owner:synthetic-owner@127.0.0.1:54330/yoyi_dev",
};
const store = "/artvenn-development-private";

test("preparation accepts the standard distinct Development roles and exact Web origin", () => {
  const plan = developmentArticlePlan(development, [
    store,
    "--web-origin",
    "http://127.0.0.1:3017",
  ]);
  assert.equal(plan.app.username, "yoyi_dev_app");
  assert.equal(plan.migration.username, "yoyi_dev_owner");
  assert.equal(plan.web, "http://127.0.0.1:3017");
  assert.equal(
    developmentArticlePlan(development, [store]).web,
    "http://127.0.0.1:3000",
  );
});

test("preparation refuses production, remote or unrelated databases, and a migration role reused by the backend", () => {
  for (const override of [
    { NODE_ENV: "production" },
    { MOYA_CONTENT_SOURCE: "legacy" },
    { HOST: "0.0.0.0" },
    { PORT: "3316" },
    {
      APP_DATABASE_URL: development.APP_DATABASE_URL.replace(
        "127.0.0.1",
        "db.example.invalid",
      ),
    },
    { APP_DATABASE_URL: development.APP_DATABASE_URL.replace("54330", "5432") },
    {
      APP_MIGRATION_DATABASE_URL:
        development.APP_MIGRATION_DATABASE_URL.replace(
          "yoyi_dev_owner",
          "yoyi_dev_app",
        ),
    },
    {
      APP_MIGRATION_DATABASE_URL:
        development.APP_MIGRATION_DATABASE_URL.replace(
          "/yoyi_dev",
          "/another_local_db",
        ),
    },
  ])
    assert.throws(() =>
      developmentArticlePlan({ ...development, ...override }, [store]),
    );
});

test("preparation rejects origins that share the issuer host or carry non-origin material", () => {
  for (const web of [
    "http://localhost:3000",
    "http://127.0.0.1:3003",
    "https://127.0.0.1:3000",
    "http://127.0.0.1:3000/article-authoring/embedded",
    "http://127.0.0.1:3000?test=1",
  ]) {
    assert.throws(() =>
      developmentArticlePlan(development, [store, "--web-origin", web]),
    );
  }
  assert.throws(() =>
    developmentArticlePlan(development, ["some/relative/path"]),
  );
  assert.throws(() =>
    developmentArticlePlan(development, ["/ambiguous,mount/path"]),
  );
});
