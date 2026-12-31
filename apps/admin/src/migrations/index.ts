import * as migration_20260908_030835_p2_04_initial from "./20260908_030835_p2_04_initial";
import * as migration_20260908_031500_published_views from "./20260908_031500_published_views";
import * as migration_20260908_035348_p2_04_identity_claims from "./20260908_035348_p2_04_identity_claims";
import * as migration_20260908_120000_published_search from "./20260908_120000_published_search";
import * as migration_20260913_063830_phase4_discovery_metadata from "./20260913_063830_phase4_discovery_metadata";
import * as migration_20260913_064000_discovery_publication from "./20260913_064000_discovery_publication";
import * as migration_20260917_010000_agent_admin from "./20260917_010000_agent_admin";
import * as migration_20260922_014939_editorial_content from "./20260922_014939_editorial_content";
import * as migration_20260922_015000_editorial_content_views from "./20260922_015000_editorial_content_views";
import * as migration_20260922_021836_editorial_article_approvals from "./20260922_021836_editorial_article_approvals";
import * as migration_20261020_160000_catalog_delivery_intents from "./20261020_160000_catalog_delivery_intents";
import * as migration_20261023_000000_catalog_media_keyed_reads from "./20261023_000000_catalog_media_keyed_reads";
import * as migration_20261024_000000_catalog_delivery_live_prepare from "./20261024_000000_catalog_delivery_live_prepare";
import * as migration_20261103_143652_ai_operator_role from "./20261103_143652_ai_operator_role";
import * as migration_20261103_150451_mcp_key_lifecycle from "./20261103_150451_mcp_key_lifecycle";
import * as migration_20261103_153046_mcp_control from "./20261103_153046_mcp_control";
import * as migration_20261103_153057_mcp_audit_events from "./20261103_153057_mcp_audit_events";
import * as migration_20261103_184050_editorial_receipts_document_refs from "./20261103_184050_editorial_receipts_document_refs";
import * as migration_20261104_114731_editorial_receipt_operations from "./20261104_114731_editorial_receipt_operations";
import * as migration_20261105_131739_mcp_connection_identity from "./20261105_131739_mcp_connection_identity";
import * as migration_20261130_120000_reviewer_role from "./20261130_120000_reviewer_role";
import * as migration_20261130_130000_catalog_object_kind from "./20261130_130000_catalog_object_kind";
import * as migration_20261130_130022_catalog_relations_storage from "./20261130_130022_catalog_relations_storage";
import * as migration_20261201_100000_mcp_runs from "./20261201_100000_mcp_runs";
import * as migration_20261202_100000_catalog_relation_part_of from "./20261202_100000_catalog_relation_part_of";
import * as migration_20261202_100100_catalog_relation_one_whole from "./20261202_100100_catalog_relation_one_whole";
import * as migration_20261231_100000_article_own_pictures from "./20261231_100000_article_own_pictures";
import * as migration_20261231_220346_article_exhibition from "./20261231_220346_article_exhibition";

export const migrations = [
  {
    up: migration_20260908_030835_p2_04_initial.up,
    down: migration_20260908_030835_p2_04_initial.down,
    name: "20260908_030835_p2_04_initial",
  },
  {
    up: migration_20260908_031500_published_views.up,
    down: migration_20260908_031500_published_views.down,
    name: "20260908_031500_published_views",
  },
  {
    up: migration_20260908_035348_p2_04_identity_claims.up,
    down: migration_20260908_035348_p2_04_identity_claims.down,
    name: "20260908_035348_p2_04_identity_claims",
  },
  {
    up: migration_20260908_120000_published_search.up,
    down: migration_20260908_120000_published_search.down,
    name: "20260908_120000_published_search",
  },
  {
    up: migration_20260913_063830_phase4_discovery_metadata.up,
    down: migration_20260913_063830_phase4_discovery_metadata.down,
    name: "20260913_063830_phase4_discovery_metadata",
  },
  {
    up: migration_20260913_064000_discovery_publication.up,
    down: migration_20260913_064000_discovery_publication.down,
    name: "20260913_064000_discovery_publication",
  },
  {
    up: migration_20260917_010000_agent_admin.up,
    down: migration_20260917_010000_agent_admin.down,
    name: "20260917_010000_agent_admin",
  },
  {
    up: migration_20260922_014939_editorial_content.up,
    down: migration_20260922_014939_editorial_content.down,
    name: "20260922_014939_editorial_content",
  },
  {
    up: migration_20260922_015000_editorial_content_views.up,
    down: migration_20260922_015000_editorial_content_views.down,
    name: "20260922_015000_editorial_content_views",
  },
  {
    up: migration_20260922_021836_editorial_article_approvals.up,
    down: migration_20260922_021836_editorial_article_approvals.down,
    name: "20260922_021836_editorial_article_approvals",
  },
  {
    up: migration_20261020_160000_catalog_delivery_intents.up,
    down: migration_20261020_160000_catalog_delivery_intents.down,
    name: "20261020_160000_catalog_delivery_intents",
  },
  {
    up: migration_20261023_000000_catalog_media_keyed_reads.up,
    down: migration_20261023_000000_catalog_media_keyed_reads.down,
    name: "20261023_000000_catalog_media_keyed_reads",
  },
  {
    up: migration_20261024_000000_catalog_delivery_live_prepare.up,
    down: migration_20261024_000000_catalog_delivery_live_prepare.down,
    name: "20261024_000000_catalog_delivery_live_prepare",
  },
  {
    up: migration_20261103_143652_ai_operator_role.up,
    down: migration_20261103_143652_ai_operator_role.down,
    name: "20261103_143652_ai_operator_role",
  },
  {
    up: migration_20261103_150451_mcp_key_lifecycle.up,
    down: migration_20261103_150451_mcp_key_lifecycle.down,
    name: "20261103_150451_mcp_key_lifecycle",
  },
  {
    up: migration_20261103_153046_mcp_control.up,
    down: migration_20261103_153046_mcp_control.down,
    name: "20261103_153046_mcp_control",
  },
  {
    up: migration_20261103_153057_mcp_audit_events.up,
    down: migration_20261103_153057_mcp_audit_events.down,
    name: "20261103_153057_mcp_audit_events",
  },
  {
    up: migration_20261103_184050_editorial_receipts_document_refs.up,
    down: migration_20261103_184050_editorial_receipts_document_refs.down,
    name: "20261103_184050_editorial_receipts_document_refs",
  },
  {
    up: migration_20261104_114731_editorial_receipt_operations.up,
    down: migration_20261104_114731_editorial_receipt_operations.down,
    name: "20261104_114731_editorial_receipt_operations",
  },
  {
    up: migration_20261105_131739_mcp_connection_identity.up,
    down: migration_20261105_131739_mcp_connection_identity.down,
    name: "20261105_131739_mcp_connection_identity",
  },
  {
    up: migration_20261130_120000_reviewer_role.up,
    down: migration_20261130_120000_reviewer_role.down,
    name: "20261130_120000_reviewer_role",
  },
  {
    up: migration_20261130_130000_catalog_object_kind.up,
    down: migration_20261130_130000_catalog_object_kind.down,
    name: "20261130_130000_catalog_object_kind",
  },
  {
    up: migration_20261130_130022_catalog_relations_storage.up,
    down: migration_20261130_130022_catalog_relations_storage.down,
    name: "20261130_130022_catalog_relations_storage",
  },
  {
    up: migration_20261201_100000_mcp_runs.up,
    down: migration_20261201_100000_mcp_runs.down,
    name: "20261201_100000_mcp_runs",
  },
  {
    up: migration_20261202_100000_catalog_relation_part_of.up,
    down: migration_20261202_100000_catalog_relation_part_of.down,
    name: "20261202_100000_catalog_relation_part_of",
  },
  {
    up: migration_20261202_100100_catalog_relation_one_whole.up,
    down: migration_20261202_100100_catalog_relation_one_whole.down,
    name: "20261202_100100_catalog_relation_one_whole",
  },
  {
    up: migration_20261231_100000_article_own_pictures.up,
    down: migration_20261231_100000_article_own_pictures.down,
    name: "20261231_100000_article_own_pictures",
  },
  {
    up: migration_20261231_220346_article_exhibition.up,
    down: migration_20261231_220346_article_exhibition.down,
    name: "20261231_220346_article_exhibition",
  },
];
