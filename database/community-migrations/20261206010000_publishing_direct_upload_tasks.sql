-- Durable Original multipart attempts, independent of the legacy relay's process.
CREATE TABLE community.publishing_direct_upload_tasks (
  id UUID PRIMARY KEY,
  component_id TEXT NOT NULL REFERENCES community.media_components (id),
  item_id TEXT NOT NULL,
  owner_id TEXT NOT NULL,
  expected_sha256 TEXT NOT NULL CHECK (expected_sha256 ~ '^[0-9a-f]{64}$'),
  state TEXT NOT NULL CHECK (state IN ('open', 'finalizing', 'committed', 'ended')),
  claim UUID,
  claim_expires_at TIMESTAMPTZ,
  committed_blob_id TEXT,
  result JSONB,
  expires_at TIMESTAMPTZ NOT NULL,
  cleaned_at TIMESTAMPTZ,
  CONSTRAINT publishing_direct_upload_item_owned FOREIGN KEY (item_id, owner_id)
    REFERENCES community.media_items (id, owner_id),
  CONSTRAINT publishing_direct_upload_task_id_valid CHECK (
    id::text ~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
  ),
  CONSTRAINT publishing_direct_upload_claim_valid CHECK (
    (state = 'finalizing' AND claim IS NOT NULL AND claim_expires_at IS NOT NULL)
    OR (state <> 'finalizing' AND claim IS NULL AND claim_expires_at IS NULL)
  ),
  CONSTRAINT publishing_direct_upload_result_valid CHECK (
    (state = 'committed' AND committed_blob_id IS NOT NULL AND result IS NOT NULL AND jsonb_typeof(result) = 'object')
    OR (state <> 'committed' AND committed_blob_id IS NULL AND result IS NULL)
  ),
  CONSTRAINT publishing_direct_upload_cleaned_valid CHECK (
    cleaned_at IS NULL OR state IN ('committed', 'ended')
  )
);

CREATE UNIQUE INDEX publishing_direct_upload_one_active
  ON community.publishing_direct_upload_tasks (component_id)
  WHERE state IN ('open', 'finalizing');

CREATE INDEX publishing_direct_upload_pending_cleanup
  ON community.publishing_direct_upload_tasks (expires_at, id)
  WHERE cleaned_at IS NULL;
