-- Personal Discover queues. Discardable window rows become immutable deliveries.
CREATE TABLE community.discover_queues (
  id uuid PRIMARY KEY,
  token_digest bytea NOT NULL CHECK (octet_length(token_digest) = 32),
  viewer_id text REFERENCES community.public_users(id),
  created_at timestamptz NOT NULL,
  last_used_at timestamptz NOT NULL,
  last_fill_at timestamptz,
  continued boolean NOT NULL DEFAULT false
);
CREATE INDEX discover_queues_expiry_order ON community.discover_queues(created_at, id);
CREATE INDEX discover_queues_bound_viewer ON community.discover_queues(viewer_id) WHERE viewer_id IS NOT NULL;
CREATE TABLE community.discover_queue_rows (
  queue_id uuid NOT NULL REFERENCES community.discover_queues(id) ON DELETE CASCADE,
  content_type text NOT NULL CHECK (content_type IN ('catalog','work')),
  content_id text NOT NULL,
  noise double precision NOT NULL,
  featured_order bigint,
  fresh_at timestamptz,
  labels jsonb NOT NULL,
  hot double precision NOT NULL,
  run_key text,
  ordinal bigint CHECK (ordinal > 0),
  delivered_at timestamptz,
  PRIMARY KEY (queue_id, content_type, content_id),
  UNIQUE (queue_id, ordinal),
  CHECK ((ordinal IS NULL) = (delivered_at IS NULL))
);
CREATE INDEX discover_queue_window ON community.discover_queue_rows(queue_id) WHERE ordinal IS NULL;
