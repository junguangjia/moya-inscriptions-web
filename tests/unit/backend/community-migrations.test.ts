import { fileURLToPath } from "node:url";

import { CommunityStoreUnavailableError } from "@moya/api";
import {
  CommunitySchemaNotReadyError,
  readCommunityMigrationFiles,
  requiredCommunityMigrations,
  verifyCommunityMigrationLedger,
} from "@moya/community-postgres";
import {
  timelineChapterSchema,
  timelinePrecisionSchema,
} from "@moya/contracts/schemas";
import { describe, expect, it, vi } from "vitest";

type LedgerPool = Parameters<typeof verifyCommunityMigrationLedger>[0];

const poolWith = (query: (sql: string) => Promise<unknown>) => {
  const release = vi.fn();
  return {
    pool: {
      connect: async () => ({ query, release }),
    } as unknown as LedgerPool,
    release,
  };
};

const pgError = (code: string) => Object.assign(new Error(code), { code });

describe("community migration family", () => {
  it("pins the checked-in SQL files to the manifest checksums", async () => {
    const files = await readCommunityMigrationFiles(
      fileURLToPath(
        new URL("../../../database/community-migrations", import.meta.url),
      ),
    );
    expect(
      files.map(({ migrationId, filename, checksum }) => ({
        migrationId,
        filename,
        checksum,
      })),
    ).toEqual(requiredCommunityMigrations);
    // Append-only: implemented Community features and release corrections.
    expect(requiredCommunityMigrations.map(({ filename }) => filename)).toEqual(
      [
        "20260912030000_community_identity_sessions.sql",
        "20260912050000_community_comments_moderation.sql",
        "20260912080000_community_direct_publication_default.sql",
        "20260912100000_community_moderation_reject_and_history.sql",
        "20260913090000_author_community_foundations.sql",
        "20260913100000_discussion_lifecycle.sql",
        "20260913110000_discovery_sequences.sql",
        "20260913120000_featured_operator_versions.sql",
        "20260914090000_work_publishing_storage.sql",
        "20260914091000_work_publishing_revisions.sql",
        "20260914092000_work_publishing_legacy_backfill.sql",
        "20260914093000_work_publishing_legacy_bridge.sql",
        "20260914094000_work_publishing_legacy_authorship.sql",
        "20260915010000_featured_users.sql",
        "20260916010000_community_access_indexes.sql",
        "20260916011000_receipt_timestamps.sql",
        "20260917010000_agent_administration.sql",
        "20260917020000_agent_operation_criteria.sql",
        "20260918010000_agent_connections.sql",
        "20260918020000_agent_connection_provider_artifacts.sql",
        "20260918030000_agent_connection_invariants.sql",
        "20260918040000_agent_connection_ledger_integrity.sql",
        "20260918050000_agent_connection_destroyed_at_terminal.sql",
        "20260920010000_agent_connection_principal_identity.sql",
        "20260920020000_profile_background_and_permanent_media.sql",
        "20260920050000_agent_connection_consent.sql",
        "20260920060000_agent_connection_identity_frozen.sql",
        "20260920070000_agent_connection_identity_reason.sql",
        "20260920080000_agent_connection_client_slug.sql",
        "20260921010000_agent_connection_one_per_client.sql",
        "20260922010000_email_phone_login_identities.sql",
        "20260922011000_auth_failure_rows_and_receipt_seal.sql",
        "20260922020000_notification_foundation.sql",
        "20260922030000_threads.sql",
        "20260922031000_article_discussion_target.sql",
        "20260922032000_direct_messages.sql",
        "20260930010000_password_credentials_and_studio.sql",
        "20260930020000_article_authoring.sql",
        "20260930030000_article_authoring_delegation.sql",
        "20260930040000_article_consent_uid_check.sql",
        "20261001010000_profile_studio_name_suffix.sql",
        "20261001020000_article_draft_deletion.sql",
        "20261002010000_login_lookup_version_rotation.sql",
        "20261002020000_article_connection_environments.sql",
        "20261003010000_operator_password_accounts.sql",
        "20261004010000_unified_media_renditions.sql",
        "20261004020000_catalog_media_delivery.sql",
        "20261008010000_media_publication.sql",
        "20261014010000_profile_media_renditions.sql",
        "20261016010000_publishing_preview_first.sql",
        "20261019010000_product_analytics.sql",
        "20261019020000_upload_timing_instrumentation.sql",
        "20261020010000_catalog_zoom_blocks.sql",
        "20261020160000_catalog_delivery_prepares.sql",
        "20261023010000_registration_invitations.sql",
        "20261023020000_registration_invitation_xid_cast.sql",
        "20261024010000_catalog_publication_scope.sql",
        "20261024020000_settings_feedback.sql",
        "20261024030000_feedback_images.sql",
        "20261025010000_reporting_appeals.sql",
        "20261026010000_appeal_session_scope.sql",
        "20261026020000_phone_registration_invitations.sql",
        "20261027010000_account_deletion.sql",
        "20261028010000_analytics_ip_retention_60_days.sql",
        "20261102010000_comment_inline_images.sql",
        "20261104010000_ai_operator_locate_indexes.sql",
        "20261105010000_article_consent_resume_secret.sql",
        "20261105020000_agent_connection_operator_preset.sql",
        "20261105030000_agent_connection_resume_secret.sql",
        "20261105235900_timeline_entries.sql",
        "20261107010000_timeline_entry_posts.sql",
        "20261129010000_user_proposed_threads.sql",
        "20261201010000_discover_queues.sql",
        "20261205010000_author_cascade_comment_deletion.sql",
        "20261206010000_publishing_direct_upload_tasks.sql",
        "20261211010000_publishing_direct_part_bytes.sql",
        "20261227001000_thread_answer_discussion.sql",
        "20261230010000_article_moderation_after_draft_deletion.sql",
      ],
    );
    expect(files.every((file) => file.sql.includes("community."))).toBe(true);
    expect(files.some((file) => /CREATE SCHEMA/i.test(file.sql))).toBe(false);
  });

  it("keeps the timeline checks on the contract's closed lists", async () => {
    const files = await readCommunityMigrationFiles(
      fileURLToPath(
        new URL("../../../database/community-migrations", import.meta.url),
      ),
    );
    const { sql } = files.find(
      ({ filename }) => filename === "20261105235900_timeline_entries.sql",
    )!;
    const listed = (constraint: string) =>
      [
        ...new RegExp(`${constraint} CHECK \\(\\s*\\w+ IN \\(([^)]*)\\)`, "u")
          .exec(sql)![1]!
          .matchAll(/'([^']+)'/gu),
      ].map((match) => match[1]);
    expect(listed("timeline_entries_precision_valid")).toEqual(
      timelinePrecisionSchema.options,
    );
    expect(listed("timeline_entries_chapter_valid")).toEqual(
      timelineChapterSchema.options,
    );
  });

  it("adds the Thread proposer additively, with its label check, index and restriction guard", async () => {
    // contextual-publish-entry-v1 (Issue #390 r2, amendment 2026-11-29).
    const files = await readCommunityMigrationFiles(
      fileURLToPath(
        new URL("../../../database/community-migrations", import.meta.url),
      ),
    );
    const { sql } = files.find(
      ({ filename }) => filename === "20261129010000_user_proposed_threads.sql",
    )!;
    const code = sql
      .split("\n")
      .filter((line) => !line.trimStart().startsWith("--"))
      .join("\n");
    expect(code).toMatch(
      /ADD COLUMN proposer_id text REFERENCES community\.public_users\(id\)/u,
    );
    expect(code).toMatch(
      /ADD CONSTRAINT threads_proposer_labelled CHECK \(\s*\(proposer_id IS NOT NULL\) = \(created_by = 'user'\)\s*\)/u,
    );
    expect(code).toMatch(
      /CREATE INDEX threads_proposer_idx\s+ON community\.threads \(proposer_id, created_at DESC\)\s+WHERE proposer_id IS NOT NULL;/u,
    );
    // The comment-restriction guard, as the comments trigger of 20261025010000.
    expect(code).toMatch(
      /CREATE TRIGGER reporting_thread_proposal_write\s+BEFORE INSERT ON community\.threads/u,
    );
    expect(code).toContain("NEW.created_by = 'user'");
    expect(code).toContain("reporting_comments_restricted");
    expect(code).toContain("CONSTRAINT = 'report_thread_proposal_restricted'");
    // Locks first, under a timeout; nothing dropped, granted or revoked, and
    // no frequency limit in r2.
    expect(code.indexOf("SET LOCAL lock_timeout = '5s';")).toBeLessThan(
      code.indexOf("ALTER TABLE"),
    );
    expect(code).toMatch(
      /LOCK TABLE community\.public_users IN SHARE ROW EXCLUSIVE MODE;\s+LOCK TABLE community\.threads IN ACCESS EXCLUSIVE MODE;/u,
    );
    expect(code).not.toMatch(/\b(?:DROP|GRANT|REVOKE|DELETE|UPDATE)\b/u);
    expect(code).not.toMatch(/limit/iu);
  });

  it("verifies the ledger read-only and releases the client", async () => {
    const statements: string[] = [];
    const { pool, release } = poolWith(async (sql) => {
      statements.push(sql);
      return {
        rows: requiredCommunityMigrations.map(
          ({ migrationId, filename, checksum }) => ({
            migration_id: migrationId,
            filename,
            checksum,
          }),
        ),
      };
    });
    await expect(verifyCommunityMigrationLedger(pool)).resolves.toBeUndefined();
    expect(statements).toHaveLength(1);
    expect(statements.join("\n")).not.toMatch(
      /\b(?:CREATE|ALTER|DROP|INSERT|UPDATE|DELETE)\b/,
    );
    expect(release).toHaveBeenCalledOnce();
  });

  it.each(["42P01", "3F000", "42501"])(
    "fails closed as schema-not-ready when the ledger is missing or ungranted (%s)",
    async (code) => {
      const { pool, release } = poolWith(async () => {
        throw pgError(code);
      });
      await expect(verifyCommunityMigrationLedger(pool)).rejects.toBeInstanceOf(
        CommunitySchemaNotReadyError,
      );
      expect(release).toHaveBeenCalledOnce();
    },
  );

  it("reports a changed applied migration and connection loss distinctly", async () => {
    const { pool: tampered } = poolWith(async () => ({
      rows: requiredCommunityMigrations.map(({ migrationId, filename }) => ({
        migration_id: migrationId,
        filename,
        checksum: "0".repeat(64),
      })),
    }));
    await expect(verifyCommunityMigrationLedger(tampered)).rejects.toThrow(
      "immutable",
    );
    const { pool: down } = poolWith(async () => {
      throw pgError("57P01");
    });
    await expect(verifyCommunityMigrationLedger(down)).rejects.toBeInstanceOf(
      CommunityStoreUnavailableError,
    );
  });
});
