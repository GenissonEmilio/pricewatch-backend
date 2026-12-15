-- BE-004: conta, catálogo, ofertas, capturas, alertas e notificações.
-- Modelo descrito em docs/MODELO_DADOS.md. Migração aplicada não é editada: corrija com uma nova versão.

CREATE TABLE users (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name varchar(120) NOT NULL,
    email varchar(254) NOT NULL UNIQUE CHECK (email = lower(btrim(email))),
    password_hash text NOT NULL,
    role text NOT NULL CHECK (role IN ('consumer', 'admin')),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE TABLE auth_sessions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > created_at),
    revoked_at timestamptz,
    revoke_reason text CHECK (revoke_reason IN ('logout', 'reuse_detected', 'admin')),
    CHECK ((revoked_at IS NULL) = (revoke_reason IS NULL))
);
CREATE INDEX auth_sessions_user_idx ON auth_sessions (user_id);

CREATE TABLE refresh_tokens (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    session_id uuid NOT NULL REFERENCES auth_sessions ON DELETE CASCADE,
    token_digest char(64) NOT NULL UNIQUE CHECK (token_digest ~ '^[0-9a-f]{64}$'),
    issued_at timestamptz NOT NULL,
    consumed_at timestamptz,
    replaced_by_id uuid REFERENCES refresh_tokens ON DELETE SET NULL
);
CREATE UNIQUE INDEX refresh_tokens_one_current_idx ON refresh_tokens (session_id) WHERE consumed_at IS NULL;

CREATE TABLE categories (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name varchar(120) NOT NULL CHECK (btrim(name) <> ''),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);
CREATE UNIQUE INDEX categories_name_idx ON categories (lower(name));

CREATE TABLE brands (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name varchar(120) NOT NULL,
    normalized_name varchar(120) NOT NULL UNIQUE,
    created_at timestamptz NOT NULL
);

CREATE TABLE products (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    category_id uuid NOT NULL REFERENCES categories ON DELETE RESTRICT,
    brand_id uuid REFERENCES brands ON DELETE RESTRICT,
    name varchar(240) NOT NULL CHECK (btrim(name) <> ''),
    model varchar(160),
    variant_attributes jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(variant_attributes) = 'object'),
    equivalence_key char(64) NOT NULL UNIQUE CHECK (equivalence_key ~ '^[0-9a-f]{64}$'),
    gtin char(14) CHECK (gtin ~ '^[0-9]{14}$'),
    image_url varchar(2048) CHECK (image_url LIKE 'https://%'),
    status text NOT NULL CHECK (status IN ('draft', 'published', 'retired')),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);
CREATE UNIQUE INDEX products_gtin_idx ON products (gtin) WHERE gtin IS NOT NULL;
CREATE INDEX products_category_status_idx ON products (category_id, status);

CREATE TABLE sources (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(64) NOT NULL UNIQUE CHECK (code ~ '^[a-z][a-z0-9_-]{0,63}$'),
    name varchar(160) NOT NULL,
    enabled boolean NOT NULL DEFAULT false,
    validity_seconds integer NOT NULL CHECK (validity_seconds > 0),
    allowed_hosts text[] NOT NULL DEFAULT '{}',
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE TABLE sellers (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    source_id uuid NOT NULL REFERENCES sources ON DELETE RESTRICT,
    external_id varchar(255) CHECK (btrim(external_id) <> ''),
    name varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);
CREATE UNIQUE INDEX sellers_external_idx ON sellers (source_id, external_id) WHERE external_id IS NOT NULL;

CREATE TABLE offers (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    source_id uuid NOT NULL REFERENCES sources ON DELETE RESTRICT,
    listing_external_id varchar(255) NOT NULL CHECK (btrim(listing_external_id) <> ''),
    seller_external_id varchar(255) NOT NULL DEFAULT '',
    seller_id uuid NOT NULL REFERENCES sellers ON DELETE RESTRICT,
    product_id uuid REFERENCES products ON DELETE RESTRICT,
    mapping_status text NOT NULL CHECK (mapping_status IN ('pending_review', 'approved', 'rejected')),
    mapping_reviewed_by uuid REFERENCES users ON DELETE SET NULL,
    mapping_reviewed_at timestamptz,
    latest_snapshot_id uuid,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (source_id, listing_external_id, seller_external_id),
    CHECK (mapping_status <> 'approved' OR product_id IS NOT NULL)
);
CREATE INDEX offers_approved_product_idx ON offers (product_id) WHERE mapping_status = 'approved';

CREATE TABLE offer_mapping_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    offer_id uuid NOT NULL REFERENCES offers ON DELETE RESTRICT,
    from_status text CHECK (from_status IN ('pending_review', 'approved', 'rejected')),
    to_status text NOT NULL CHECK (to_status IN ('pending_review', 'approved', 'rejected')),
    from_product_id uuid REFERENCES products ON DELETE RESTRICT,
    to_product_id uuid REFERENCES products ON DELETE RESTRICT,
    actor_user_id uuid REFERENCES users ON DELETE SET NULL,
    reason varchar(240) NOT NULL,
    created_at timestamptz NOT NULL
);
CREATE INDEX offer_mapping_events_offer_idx ON offer_mapping_events (offer_id, created_at);

CREATE TABLE price_snapshots (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    offer_id uuid NOT NULL REFERENCES offers ON DELETE RESTRICT,
    product_id uuid REFERENCES products ON DELETE RESTRICT,
    source_id uuid NOT NULL REFERENCES sources ON DELETE RESTRICT,
    seller_id uuid NOT NULL REFERENCES sellers ON DELETE RESTRICT,
    seller_name varchar(160) NOT NULL,
    price_cents integer CHECK (price_cents > 0),
    currency char(3) CHECK (currency ~ '^[A-Z]{3}$'),
    shipping_status text NOT NULL CHECK (shipping_status IN ('unknown', 'quoted')),
    shipping_amount_cents integer CHECK (shipping_amount_cents >= 0),
    shipping_delivery_scope varchar(240),
    availability text NOT NULL CHECK (availability IN ('in_stock', 'out_of_stock', 'unknown')),
    source_url varchar(2048) NOT NULL CHECK (source_url LIKE 'https://%'),
    observed_at timestamptz NOT NULL,
    observed_at_basis text NOT NULL CHECK (observed_at_basis IN ('provider', 'fetched')),
    fetched_at timestamptz NOT NULL,
    valid_until timestamptz NOT NULL,
    origin text NOT NULL CHECK (origin IN ('collector', 'admin')),
    collector_run_id uuid,
    admin_user_id uuid REFERENCES users ON DELETE SET NULL,
    admin_reason varchar(240),
    idempotency_key varchar(255) NOT NULL,
    content_digest char(64) NOT NULL,
    provider_observation_id varchar(255),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((price_cents IS NULL AND shipping_status = 'unknown')
        OR (price_cents IS NOT NULL AND currency IS NOT NULL)),
    CHECK ((shipping_status = 'quoted')
        = (shipping_amount_cents IS NOT NULL AND shipping_delivery_scope IS NOT NULL)),
    CHECK (price_cents::bigint + coalesce(shipping_amount_cents, 0) <= 2147483647),
    CHECK (observed_at <= fetched_at),
    CHECK (observed_at_basis <> 'fetched' OR observed_at = fetched_at),
    CHECK (valid_until > observed_at),
    CHECK ((origin = 'collector' AND admin_user_id IS NULL AND admin_reason IS NULL)
        OR (origin = 'admin' AND admin_reason IS NOT NULL AND collector_run_id IS NULL)),
    UNIQUE (offer_id, origin, idempotency_key)
);
CREATE UNIQUE INDEX price_snapshots_provider_observation_idx
    ON price_snapshots (source_id, provider_observation_id) WHERE provider_observation_id IS NOT NULL;
CREATE INDEX price_snapshots_offer_order_idx
    ON price_snapshots (offer_id, observed_at DESC, fetched_at DESC, id DESC);
CREATE INDEX price_snapshots_product_history_idx
    ON price_snapshots (product_id, observed_at DESC, id DESC);

ALTER TABLE offers ADD CONSTRAINT offers_latest_snapshot_fk
    FOREIGN KEY (latest_snapshot_id) REFERENCES price_snapshots ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE alerts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    product_id uuid NOT NULL REFERENCES products ON DELETE RESTRICT,
    target_price_cents integer NOT NULL CHECK (target_price_cents BETWEEN 1 AND 2147483647),
    status text NOT NULL CHECK (status IN ('active', 'paused')),
    armed boolean NOT NULL,
    last_triggered_at timestamptz,
    deleted_at timestamptz,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);
CREATE UNIQUE INDEX alerts_user_product_idx ON alerts (user_id, product_id) WHERE deleted_at IS NULL;
CREATE INDEX alerts_active_product_idx ON alerts (product_id) WHERE status = 'active' AND deleted_at IS NULL;

CREATE TABLE notifications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES users ON DELETE CASCADE,
    type text NOT NULL CHECK (type = 'price_target_reached'),
    alert_id uuid NOT NULL REFERENCES alerts ON DELETE CASCADE,
    product_id uuid NOT NULL REFERENCES products ON DELETE RESTRICT,
    offer_id uuid NOT NULL REFERENCES offers ON DELETE RESTRICT,
    trigger_snapshot_id uuid NOT NULL REFERENCES price_snapshots ON DELETE RESTRICT,
    price_cents integer NOT NULL CHECK (price_cents > 0),
    target_price_cents integer NOT NULL CHECK (target_price_cents > 0),
    currency char(3) NOT NULL CHECK (currency = 'BRL'),
    observed_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL,
    read_at timestamptz,
    UNIQUE (alert_id, trigger_snapshot_id)
);
CREATE INDEX notifications_user_recent_idx ON notifications (user_id, created_at DESC, id DESC);
CREATE INDEX notifications_user_unread_idx ON notifications (user_id) WHERE read_at IS NULL;
