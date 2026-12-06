-- Development published Article read grant, applied by dev:migrate after the
-- Community migrations. Requires Article migration 20260930020000.
-- Run as the local setup role with public_read_role=yoyi_dev_public,
-- ON_ERROR_STOP and one transaction so a missing view fails the command.
GRANT USAGE ON SCHEMA community TO :"public_read_role";
GRANT SELECT ON community.published_authored_articles TO :"public_read_role";
