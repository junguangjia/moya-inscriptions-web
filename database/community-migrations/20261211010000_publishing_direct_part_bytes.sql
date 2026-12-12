-- Existing attempts and clients retain the original 8 MiB layout.
ALTER TABLE community.publishing_direct_upload_tasks
  ADD COLUMN part_bytes INTEGER NOT NULL DEFAULT 8388608
  CONSTRAINT publishing_direct_upload_part_bytes_allowed
  CHECK (part_bytes IN (1048576, 8388608));
