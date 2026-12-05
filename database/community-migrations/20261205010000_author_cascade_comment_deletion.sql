-- Author self-deletion cascades across a root comment's thread or a reply's
-- descendant reply chain without reusing operator thread_removed_at (which
-- carries revocable staff-moderation/reporting guards) or altering operator
-- body-only deletion (body_deleted_at without author_deleted_at).
ALTER TABLE community.catalog_comments
  ADD COLUMN author_deleted_at TIMESTAMPTZ;
ALTER TABLE community.catalog_comment_replies
  ADD COLUMN author_deleted_at TIMESTAMPTZ;
CREATE INDEX catalog_comment_replies_parent_reply_idx
  ON community.catalog_comment_replies (root_comment_id, reply_to_reply_id)
  WHERE reply_to_reply_id IS NOT NULL;
