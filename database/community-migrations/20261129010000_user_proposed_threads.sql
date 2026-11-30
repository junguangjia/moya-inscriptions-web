-- contextual-publish-entry-v1 (Issue #390 r2, Owner amendment 2026-11-29):
-- a signed-in member proposes a Thread through the Backend's public route. A
-- proposed Thread is the same community.threads row an operator creates
-- (status 'open', position 0, no tags); its created_by is the fixed label
-- 'user' and proposer_id names the account. Forward-only and additive.
--
-- proposer_id is set exactly on the rows whose created_by is 'user' (CHECK
-- threads_proposer_labelled), so an operator Thread ('owner', 'ai-admin')
-- never carries one. Before this migration no stored Thread carries
-- created_by 'user', so no existing row fails the check or is relabelled.
-- proposer_id is never rewritten: the App role's column UPDATE grant on
-- community.threads does not name it.
--
-- The key references community.public_users, whose rows are never deleted (a
-- deleted account stays as an anonymized tombstone), so it never holds back
-- the account purge. A Thread its proposer leaves behind by deleting the
-- account is kept: its title, its description and other people's posts stay
-- public, and only operators see the proposer, as a deleted account.
--
-- A comment-restricted account may not propose: the Backend refuses it under
-- the account lock (thread_proposal_restricted), and the BEFORE INSERT guard
-- below refuses the same write in the database, as reporting_comment_write
-- does for comments (20261025010000). The guard looks at user rows only.
--
-- The partial index serves the operators' filter by proposer, newest first.
-- r2 sets no frequency limit on proposals.
--
-- No grant changes: the App role's table-level INSERT on community.threads
-- already covers the new column, and nothing here deletes.
--
-- Deploy order: apply this migration, then start the release. The previous
-- release starts with it applied: it never writes created_by 'user' and reads
-- no new column.

-- release: contraction-ok ADD_CONSTRAINT:community.threads (threads_proposer_labelled;
-- approved with the 2026-11-29 amendment, section 4: no stored row has created_by
-- 'user' and earlier code writes operator labels with a NULL proposer_id, so the
-- previous release keeps writing rows that pass it.)

-- Every lock is taken at once, before any ALTER, never upgraded midway: the
-- new foreign key needs SHARE ROW EXCLUSIVE on public_users, the new column,
-- check, index and trigger need threads to themselves.
SET LOCAL lock_timeout = '5s';
LOCK TABLE community.public_users IN SHARE ROW EXCLUSIVE MODE;
LOCK TABLE community.threads IN ACCESS EXCLUSIVE MODE;

ALTER TABLE community.threads
  ADD COLUMN proposer_id text REFERENCES community.public_users(id),
  ADD CONSTRAINT threads_proposer_labelled CHECK (
    (proposer_id IS NOT NULL) = (created_by = 'user')
  );

CREATE INDEX threads_proposer_idx
  ON community.threads (proposer_id, created_at DESC)
  WHERE proposer_id IS NOT NULL;

-- The constraint name lets the Backend report the refusal as
-- thread_proposal_restricted.
CREATE FUNCTION community.enforce_reporting_thread_proposal_restriction()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
  IF NEW.created_by = 'user' AND EXISTS (
    SELECT 1 FROM community.public_users
    WHERE id = NEW.proposer_id AND reporting_comments_restricted
  ) THEN
    RAISE EXCEPTION 'thread_proposal_restricted'
      USING ERRCODE = '23514', CONSTRAINT = 'report_thread_proposal_restricted';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER reporting_thread_proposal_write
  BEFORE INSERT ON community.threads
  FOR EACH ROW
  EXECUTE FUNCTION community.enforce_reporting_thread_proposal_restriction();
