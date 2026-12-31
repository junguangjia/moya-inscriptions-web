-- admin-mcp-full-control-v1: moderation of a public Article whose author has
-- deleted the editable draft.
--
-- Deleting a draft leaves the public revision up, and until now the terminal
-- trigger refused every later change to the row, so no operator could take the
-- page down: not even a decision on a report. This function admits one more
-- update: exactly the operator's own flag, `reporting_hidden`, with the one
-- version step article_document_identity requires. Every other column stays as
-- it was, so an ended draft still never comes back to its author. The erase
-- branch of a deleted account (account-deletion-v1) is unchanged.
--
-- Triggers of one row fire by name, so this one runs before
-- reporting_article_revision advances its counter; the counter is left out of
-- the comparison all the same, so the rule does not rest on that order.
CREATE OR REPLACE FUNCTION community.reject_deleted_article_update()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, community
AS $$
BEGIN
  IF OLD.deleted_at IS NOT NULL THEN
    IF NEW.reporting_hidden IS DISTINCT FROM OLD.reporting_hidden
      AND to_jsonb(NEW) - ARRAY['version', 'updated_at', 'reporting_hidden', 'reporting_revision']
        = to_jsonb(OLD) - ARRAY['version', 'updated_at', 'reporting_hidden', 'reporting_revision']
    THEN
      RETURN NEW;
    END IF;
    IF NEW.title = ''
      AND NEW.cover_ref_id IS NULL
      AND NEW.document = '{"format":"blocknote","version":1,"blocks":[{"id":"start","type":"paragraph","props":{},"content":[],"children":[]}],"references":{},"galleries":{}}'::jsonb
      AND NEW.fingerprint = '754b50734ee6819405393bb58aeae93bd2dca523d7b9cbd4b5c7ef4ecf5b7648'
      AND to_jsonb(NEW) - ARRAY['version', 'title', 'cover_ref_id', 'document', 'fingerprint', 'updated_at']
        = to_jsonb(OLD) - ARRAY['version', 'title', 'cover_ref_id', 'document', 'fingerprint', 'updated_at']
      AND EXISTS (
        SELECT 1
        FROM community.public_users
        WHERE id = OLD.owner_id AND status = 'deleted'
      )
    THEN
      RETURN NEW;
    END IF;
    RAISE EXCEPTION 'Deleted Article drafts cannot be changed' USING ERRCODE='23000';
  END IF;
  RETURN NEW;
END;
$$;
