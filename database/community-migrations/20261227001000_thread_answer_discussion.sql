-- A Thread answer is not a Work or a Catalog comment. Older applications
-- retain their original relations, constraints and targets even on rollback.
CREATE TABLE IF NOT EXISTS community.thread_answers (
  id text PRIMARY KEY CHECK (id ~ '^comment-[0-9a-f]{32}$'),
  thread_id text NOT NULL REFERENCES community.threads(id),
  author_id text NOT NULL REFERENCES community.public_users(id),
  text text NOT NULL CHECK (char_length(text)<=5000 AND text=btrim(text)),
  moderation text NOT NULL CHECK (moderation IN ('visible','pending','hidden')),
  created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
  moderated_at timestamptz,
  moderated_by text CHECK (moderated_by ~ '^[a-z][a-z0-9-]{0,63}$'),
  body_deleted_at timestamptz,
  thread_removed_at timestamptz,
  author_deleted_at timestamptz,
  was_public boolean NOT NULL DEFAULT false,
  mentions jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(mentions)='array' AND jsonb_array_length(mentions)<=20),
  image_refs jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(image_refs)='array' AND jsonb_array_length(image_refs)<=6),
  reporting_revision bigint NOT NULL DEFAULT 0,
  reporting_thread_revision bigint NOT NULL DEFAULT 0,
  CHECK ((moderated_at IS NULL)=(moderated_by IS NULL)),
  CHECK (char_length(text)>0 OR jsonb_array_length(image_refs)>0)
);
CREATE TABLE IF NOT EXISTS community.thread_answer_replies (
  id text PRIMARY KEY CHECK (id ~ '^comment-[0-9a-f]{32}$'),
  root_comment_id text NOT NULL REFERENCES community.thread_answers(id),
  reply_to_reply_id text CHECK (reply_to_reply_id<>id),
  author_id text NOT NULL REFERENCES community.public_users(id),
  text text NOT NULL CHECK (char_length(text)<=1000 AND text=btrim(text)),
  moderation text NOT NULL CHECK (moderation IN ('visible','pending','hidden')),
  created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
  moderated_at timestamptz,
  moderated_by text CHECK (moderated_by ~ '^[a-z][a-z0-9-]{0,63}$'),
  body_deleted_at timestamptz,
  author_deleted_at timestamptz,
  was_public boolean NOT NULL DEFAULT false,
  mentions jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(mentions)='array' AND jsonb_array_length(mentions)<=20),
  image_refs jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(image_refs)='array' AND jsonb_array_length(image_refs)<=6),
  reporting_revision bigint NOT NULL DEFAULT 0,
  CHECK ((moderated_at IS NULL)=(moderated_by IS NULL)),
  CHECK (char_length(text)>0 OR jsonb_array_length(image_refs)>0),
  UNIQUE (id,root_comment_id),
  FOREIGN KEY (reply_to_reply_id,root_comment_id) REFERENCES community.thread_answer_replies(id,root_comment_id)
);
CREATE INDEX IF NOT EXISTS thread_answer_heads_idx
  ON community.thread_answers(thread_id,created_at DESC,id DESC)
  WHERE thread_removed_at IS NULL AND author_deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS thread_answer_replies_idx
  ON community.thread_answer_replies(root_comment_id,created_at,id);
CREATE INDEX IF NOT EXISTS thread_answer_children_idx
  ON community.thread_answer_replies(reply_to_reply_id) WHERE reply_to_reply_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS thread_answers_by_author_idx ON community.thread_answers(author_id,created_at DESC,id DESC);
CREATE INDEX IF NOT EXISTS thread_replies_by_author_idx ON community.thread_answer_replies(author_id,created_at DESC,id DESC);
CREATE INDEX IF NOT EXISTS thread_answer_media_idx ON community.thread_answers USING gin(image_refs jsonb_path_ops);
CREATE INDEX IF NOT EXISTS thread_reply_media_idx ON community.thread_answer_replies USING gin(image_refs jsonb_path_ops);

-- Union reads share one audience policy, the existing polymorphic likes,
-- command receipts and media references. All writes lock concrete rows.
CREATE OR REPLACE VIEW community.discussion_roots WITH (security_invoker=true) AS
  SELECT id,catalog_id,target_type,author_id,text,moderation,created_at,body_deleted_at,thread_removed_at,
         author_deleted_at,was_public,mentions,image_refs FROM community.catalog_comments
  UNION ALL
  SELECT id,thread_id,'thread',author_id,text,moderation,created_at,body_deleted_at,thread_removed_at,
         author_deleted_at,was_public,mentions,image_refs FROM community.thread_answers;
CREATE OR REPLACE VIEW community.discussion_replies WITH (security_invoker=true) AS
  SELECT id,root_comment_id,reply_to_reply_id,author_id,text,moderation,created_at,body_deleted_at,
         author_deleted_at,was_public,mentions,image_refs FROM community.catalog_comment_replies
  UNION ALL
  SELECT id,root_comment_id,reply_to_reply_id,author_id,text,moderation,created_at,body_deleted_at,
         author_deleted_at,was_public,mentions,image_refs FROM community.thread_answer_replies;

-- The legacy reply-publication functions name Catalog tables directly.
-- Apply equivalent tombstone rules to the new foreign-key pair only.
CREATE OR REPLACE FUNCTION community.remember_answer_reply_publication() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.moderation='visible' AND NEW.body_deleted_at IS NULL AND EXISTS (
    SELECT 1 FROM community.thread_answers a WHERE a.id=NEW.root_comment_id
      AND a.moderation='visible' AND a.thread_removed_at IS NULL)
  THEN NEW.was_public:=true;
  ELSE NEW.was_public:=COALESCE(OLD.was_public,false);
  END IF;
  RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION community.remember_answer_publication() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.moderation='visible' AND NEW.thread_removed_at IS NULL THEN
    UPDATE community.thread_answer_replies SET was_public=true
      WHERE root_comment_id=NEW.id AND moderation='visible' AND body_deleted_at IS NULL;
  END IF;
  RETURN NEW;
END $$;
CREATE OR REPLACE TRIGGER remember_root_publication BEFORE INSERT OR UPDATE ON community.thread_answers
  FOR EACH ROW EXECUTE FUNCTION community.remember_root_publication();
CREATE OR REPLACE TRIGGER remember_answer_publication AFTER UPDATE OF moderation ON community.thread_answers
  FOR EACH ROW EXECUTE FUNCTION community.remember_answer_publication();
CREATE OR REPLACE TRIGGER remember_answer_reply_publication BEFORE INSERT OR UPDATE ON community.thread_answer_replies
  FOR EACH ROW EXECUTE FUNCTION community.remember_answer_reply_publication();
CREATE OR REPLACE TRIGGER reporting_answer_revision BEFORE UPDATE OF moderation,body_deleted_at,thread_removed_at ON community.thread_answers
  FOR EACH ROW EXECUTE FUNCTION community.bump_reporting_revision();
CREATE OR REPLACE TRIGGER reporting_answer_thread_revision BEFORE UPDATE OF thread_removed_at ON community.thread_answers
  FOR EACH ROW EXECUTE FUNCTION community.bump_reporting_thread_revision();
CREATE OR REPLACE TRIGGER reporting_answer_reply_revision BEFORE UPDATE OF moderation,body_deleted_at ON community.thread_answer_replies
  FOR EACH ROW EXECUTE FUNCTION community.bump_reporting_revision();
CREATE OR REPLACE TRIGGER reporting_answer_write BEFORE INSERT ON community.thread_answers
  FOR EACH ROW EXECUTE FUNCTION community.enforce_reporting_comment_restriction();
CREATE OR REPLACE TRIGGER reporting_answer_reply_write BEFORE INSERT ON community.thread_answer_replies
  FOR EACH ROW EXECUTE FUNCTION community.enforce_reporting_comment_restriction();
CREATE OR REPLACE TRIGGER reporting_answer_guard BEFORE UPDATE OF moderation ON community.thread_answers
  FOR EACH ROW EXECUTE FUNCTION community.guard_reporting_restriction('comment');
CREATE OR REPLACE TRIGGER reporting_answer_reply_guard BEFORE UPDATE OF moderation ON community.thread_answer_replies
  FOR EACH ROW EXECUTE FUNCTION community.guard_reporting_restriction('reply');
CREATE OR REPLACE TRIGGER reporting_answer_thread_guard BEFORE UPDATE OF thread_removed_at ON community.thread_answers
  FOR EACH ROW EXECUTE FUNCTION community.guard_reporting_restriction('comment_thread');
