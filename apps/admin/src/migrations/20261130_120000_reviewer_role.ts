import {
  sql,
  type MigrateDownArgs,
  type MigrateUpArgs,
} from "@payloadcms/db-postgres";

// admin-reviewer-role-v1 (Issue #441; amendment 2026-11-30). Alone in its
// migration: PostgreSQL cannot use a new enum value in the transaction that adds
// it, and Payload runs each migration in its own transaction.
//
// Rollback fails on the cast while any row still holds reviewer, and the
// transaction leaves everything in place; change or remove those rows first.
export async function up({ db }: MigrateUpArgs): Promise<void> {
  await db.execute(sql`
   ALTER TYPE "public"."enum_users_role" ADD VALUE 'reviewer';`);
}

export async function down({ db }: MigrateDownArgs): Promise<void> {
  await db.execute(sql`
   ALTER TABLE "users" ALTER COLUMN "role" SET DATA TYPE text;
  ALTER TABLE "users" ALTER COLUMN "role" SET DEFAULT 'automation'::text;
  DROP TYPE "public"."enum_users_role";
  CREATE TYPE "public"."enum_users_role" AS ENUM('owner', 'automation', 'ai_operator');
  ALTER TABLE "users" ALTER COLUMN "role" SET DEFAULT 'automation'::"public"."enum_users_role";
  ALTER TABLE "users" ALTER COLUMN "role" SET DATA TYPE "public"."enum_users_role" USING "role"::"public"."enum_users_role";`);
}
