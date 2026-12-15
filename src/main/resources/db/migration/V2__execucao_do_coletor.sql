-- BE-004: execução do coletor (lease, execuções, páginas, checkpoints e pendências).
-- As capturas da V1 passam a referenciar a execução que as gravou.

CREATE TABLE collector_leases (
    source_id uuid PRIMARY KEY REFERENCES sources ON DELETE CASCADE,
    owner_id uuid NOT NULL,
    fencing_token bigint NOT NULL CHECK (fencing_token > 0),
    acquired_at timestamptz NOT NULL,
    heartbeat_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > acquired_at)
);

CREATE TABLE collector_runs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    source_id uuid NOT NULL REFERENCES sources ON DELETE RESTRICT,
    fencing_token bigint NOT NULL,
    started_at timestamptz NOT NULL,
    finished_at timestamptz CHECK (finished_at >= started_at),
    status text NOT NULL CHECK (status IN ('running', 'succeeded', 'failed', 'suspended', 'abandoned')),
    failure_category text CHECK (failure_category IN ('transient', 'permanent', 'access_denied', 'invalid_response')),
    pages_fetched integer NOT NULL DEFAULT 0 CHECK (pages_fetched >= 0),
    items_seen integer NOT NULL DEFAULT 0 CHECK (items_seen >= 0),
    items_accepted integer NOT NULL DEFAULT 0 CHECK (items_accepted >= 0),
    items_pending_mapping integer NOT NULL DEFAULT 0 CHECK (items_pending_mapping >= 0),
    items_invalid integer NOT NULL DEFAULT 0 CHECK (items_invalid >= 0),
    CHECK ((status = 'running') = (finished_at IS NULL))
);
CREATE INDEX collector_runs_source_idx ON collector_runs (source_id, started_at DESC);

CREATE TABLE collector_pages (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id uuid NOT NULL REFERENCES collector_runs ON DELETE CASCADE,
    page_number integer NOT NULL CHECK (page_number >= 1),
    cursor_in text,
    cursor_out text,
    fetched_at timestamptz NOT NULL,
    item_count integer NOT NULL CHECK (item_count >= 0),
    content_digest char(64) NOT NULL,
    status text NOT NULL CHECK (status IN ('pending', 'processed')),
    UNIQUE (run_id, page_number)
);

CREATE TABLE collector_checkpoints (
    source_id uuid PRIMARY KEY REFERENCES sources ON DELETE CASCADE,
    cursor text,
    run_id uuid REFERENCES collector_runs ON DELETE SET NULL,
    updated_at timestamptz NOT NULL
);

CREATE TABLE collector_item_issues (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id uuid NOT NULL REFERENCES collector_runs ON DELETE CASCADE,
    page_id uuid NOT NULL REFERENCES collector_pages ON DELETE CASCADE,
    listing_external_id varchar(255),
    category text NOT NULL CHECK (category IN ('pending_mapping', 'invalid_observation')),
    field_errors jsonb,
    created_at timestamptz NOT NULL
);

ALTER TABLE price_snapshots ADD CONSTRAINT price_snapshots_collector_run_fk
    FOREIGN KEY (collector_run_id) REFERENCES collector_runs ON DELETE SET NULL;
