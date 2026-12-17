ALTER TABLE collector_pages
    ADD COLUMN normalized_items jsonb CHECK (jsonb_typeof(normalized_items) = 'array'),
    ADD COLUMN items_processed integer NOT NULL DEFAULT 0 CHECK (items_processed BETWEEN 0 AND item_count),
    ADD CONSTRAINT collector_pages_payload_progress_check CHECK (
        normalized_items IS NULL OR (status = 'pending' AND jsonb_array_length(normalized_items) = item_count)
    );

ALTER TABLE collector_leases
    ADD COLUMN next_attempt_at timestamptz NOT NULL DEFAULT '-infinity',
    ADD COLUMN suspended_at timestamptz,
    ADD COLUMN pending_page_id uuid REFERENCES collector_pages ON DELETE RESTRICT;
