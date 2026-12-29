-- ==========================================================================
-- PriceWatch | Projeto Integrador 2026/02 | IFS, Sistemas de Informação
-- 01_estrutura.sql: tabelas, chaves, restrições, índices, funções e gatilhos
--
-- PostgreSQL 17.
-- Como executar, em um banco novo e vazio:
--   createdb pricewatch
--   psql -d pricewatch -v ON_ERROR_STOP=1 -f 01_estrutura.sql
--   psql -d pricewatch -v ON_ERROR_STOP=1 -f 02_dados_de_teste.sql
--
-- Este arquivo é o resultado final das migrações V1 a V8 da API, reunido em um só
-- script. As tabelas ficam no schema public. Tudo roda em uma transação: se algo
-- falhar, nada é criado.
-- ==========================================================================

BEGIN;

SET LOCAL search_path TO public;

-- Extensões usadas na busca de produtos: ignorar acentos e procurar por trecho do nome.
CREATE EXTENSION IF NOT EXISTS unaccent;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- Normaliza o texto da busca. IMMUTABLE é exigido para usar a função em um índice.
CREATE FUNCTION catalog_search_text(value text) RETURNS text
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
    RETURN public.unaccent('public.unaccent'::regdictionary, lower(value));

-- ==========================================================================
-- 1. Conta e sessão
-- ==========================================================================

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

-- ==========================================================================
-- 2. Catálogo
-- ==========================================================================

CREATE TABLE categories (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name varchar(120) NOT NULL CHECK (btrim(name) <> ''),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    required_attributes text[] NOT NULL DEFAULT '{}'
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
CREATE INDEX products_search_trgm_idx ON products
    USING gin (catalog_search_text(name) gin_trgm_ops) WHERE status = 'published';

-- ==========================================================================
-- 3. Fontes, lojas e ofertas
-- ==========================================================================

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
    CHECK (mapping_status <> 'approved' OR product_id IS NOT NULL),
    listing_gtin char(14) CHECK (listing_gtin ~ '^[0-9]{14}$'),
    listing_model varchar(160),
    listing_attributes jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(listing_attributes) = 'object')
);
CREATE INDEX offers_approved_product_idx ON offers (product_id) WHERE mapping_status = 'approved';
CREATE INDEX offers_pending_review_idx ON offers (created_at, id) WHERE mapping_status = 'pending_review';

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

-- ==========================================================================
-- 4. Execução do coletor de preços
-- ==========================================================================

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
    UNIQUE (run_id, page_number),
    normalized_items jsonb CHECK (jsonb_typeof(normalized_items) = 'array'),
    items_processed integer NOT NULL DEFAULT 0 CHECK (items_processed BETWEEN 0 AND item_count),
    CONSTRAINT collector_pages_payload_progress_check CHECK (
        normalized_items IS NULL OR (status = 'pending' AND jsonb_array_length(normalized_items) = item_count)
    )
);

CREATE TABLE collector_leases (
    source_id uuid PRIMARY KEY REFERENCES sources ON DELETE CASCADE,
    owner_id uuid NOT NULL,
    fencing_token bigint NOT NULL CHECK (fencing_token > 0),
    acquired_at timestamptz NOT NULL,
    heartbeat_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > acquired_at),
    next_attempt_at timestamptz NOT NULL DEFAULT '-infinity',
    suspended_at timestamptz,
    pending_page_id uuid REFERENCES collector_pages ON DELETE RESTRICT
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

-- ==========================================================================
-- 5. Capturas de preço (histórico)
-- ==========================================================================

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
CREATE INDEX price_snapshots_eligible_idx ON price_snapshots (valid_until)
    WHERE availability = 'in_stock' AND currency = 'BRL' AND price_cents IS NOT NULL;
CREATE INDEX price_snapshots_collector_run_idx ON price_snapshots (collector_run_id)
    WHERE collector_run_id IS NOT NULL;

-- A oferta aponta para a sua captura mais recente. A verificação fica para o fim da
-- transação porque a oferta e a primeira captura podem nascer juntas.
ALTER TABLE offers ADD CONSTRAINT offers_latest_snapshot_fk
    FOREIGN KEY (latest_snapshot_id) REFERENCES price_snapshots ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED;

-- Cada captura do coletor guarda a execução que a gravou.
ALTER TABLE price_snapshots ADD CONSTRAINT price_snapshots_collector_run_fk
    FOREIGN KEY (collector_run_id) REFERENCES collector_runs ON DELETE SET NULL;

-- ==========================================================================
-- 6. Alertas e notificações
-- ==========================================================================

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

-- ==========================================================================
-- 7. Avisos no celular (push)
-- ==========================================================================

CREATE TABLE push_devices (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    session_id uuid NOT NULL REFERENCES auth_sessions ON DELETE CASCADE,
    expo_token varchar(255) UNIQUE
        CHECK (expo_token ~ '^ExponentPushToken\[[A-Za-z0-9_-]+\]$'),
    platform text NOT NULL CHECK (platform IN ('android', 'ios'))
);
CREATE INDEX push_devices_session_idx ON push_devices (session_id);

CREATE TABLE push_outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    notification_id uuid NOT NULL REFERENCES notifications ON DELETE CASCADE,
    device_id uuid NOT NULL REFERENCES push_devices ON DELETE CASCADE,
    session_id uuid NOT NULL REFERENCES auth_sessions ON DELETE CASCADE,
    state text NOT NULL DEFAULT 'pending'
        CHECK (state IN ('pending', 'accepted', 'handed_off', 'failed', 'cancelled')),
    available_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    claim_id uuid,
    send_attempts integer NOT NULL DEFAULT 0 CHECK (send_attempts >= 0),
    receipt_attempts integer NOT NULL DEFAULT 0 CHECK (receipt_attempts >= 0),
    ticket_id varchar(255),
    UNIQUE (notification_id, device_id),
    CHECK (state <> 'accepted' OR ticket_id IS NOT NULL)
);
CREATE INDEX push_outbox_available_idx ON push_outbox (available_at, id)
    WHERE state IN ('pending', 'accepted');
CREATE INDEX push_outbox_device_idx ON push_outbox (device_id);
CREATE INDEX push_outbox_session_idx ON push_outbox (session_id);

-- ==========================================================================
-- 8. Gatilhos
-- ==========================================================================

-- Toda notificação criada entra na fila de envio dos celulares com sessão aberta.
CREATE FUNCTION queue_notification_push() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO push_outbox (notification_id, device_id, session_id)
    SELECT NEW.id, d.id, s.id
      FROM auth_sessions s
      JOIN push_devices d ON d.session_id = s.id
     WHERE s.user_id = NEW.user_id AND d.expo_token IS NOT NULL
       AND s.revoked_at IS NULL AND s.expires_at > statement_timestamp()
    ON CONFLICT (notification_id, device_id) DO NOTHING;
    RETURN NEW;
END;
$$;

CREATE TRIGGER notifications_queue_push
AFTER INSERT ON notifications FOR EACH ROW EXECUTE FUNCTION queue_notification_push();

-- Encerrar a sessão desliga os avisos do celular ligado a ela.
CREATE FUNCTION unlink_session_push_devices() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE push_devices SET expo_token = NULL WHERE session_id = NEW.id AND expo_token IS NOT NULL;
    RETURN NEW;
END;
$$;

CREATE TRIGGER auth_sessions_unlink_push_devices
AFTER UPDATE OF revoked_at ON auth_sessions FOR EACH ROW
WHEN (OLD.revoked_at IS NULL AND NEW.revoked_at IS NOT NULL)
EXECUTE FUNCTION unlink_session_push_devices();

-- ==========================================================================
-- 9. Dicionário de dados gravado no próprio banco (veja com \d+ no psql)
-- ==========================================================================

COMMENT ON TABLE users IS 'Contas de quem usa o aplicativo e de quem administra o catálogo.';
COMMENT ON COLUMN users.id IS 'Identificador da conta.';
COMMENT ON COLUMN users.name IS 'Nome informado no cadastro.';
COMMENT ON COLUMN users.email IS 'E-mail de acesso, sempre em minúsculas e sem espaços nas pontas.';
COMMENT ON COLUMN users.password_hash IS 'Resumo da senha (PBKDF2-SHA256 com sal). A senha original nunca é guardada.';
COMMENT ON COLUMN users.role IS 'Perfil da conta: consumer (consumidor) ou admin (administrador).';
COMMENT ON COLUMN users.created_at IS 'Data do cadastro.';
COMMENT ON COLUMN users.updated_at IS 'Data da última alteração.';

COMMENT ON TABLE auth_sessions IS 'Sessões abertas: cada login cria uma.';
COMMENT ON COLUMN auth_sessions.id IS 'Identificador da sessão.';
COMMENT ON COLUMN auth_sessions.user_id IS 'Dono da sessão.';
COMMENT ON COLUMN auth_sessions.created_at IS 'Data do login.';
COMMENT ON COLUMN auth_sessions.expires_at IS 'Fim da sessão, 30 dias após o login.';
COMMENT ON COLUMN auth_sessions.revoked_at IS 'Data do encerramento antecipado. Vazio enquanto a sessão vale.';
COMMENT ON COLUMN auth_sessions.revoke_reason IS 'Motivo do encerramento: saída, reuso de token detectado ou ação administrativa.';

COMMENT ON TABLE refresh_tokens IS 'Histórico dos tokens que renovam cada sessão.';
COMMENT ON COLUMN refresh_tokens.id IS 'Identificador do token.';
COMMENT ON COLUMN refresh_tokens.session_id IS 'Sessão que o token renova.';
COMMENT ON COLUMN refresh_tokens.token_digest IS 'Resumo SHA-256 do token. O valor original nunca é guardado.';
COMMENT ON COLUMN refresh_tokens.issued_at IS 'Data da emissão.';
COMMENT ON COLUMN refresh_tokens.consumed_at IS 'Data do uso. Vazio no token atual da sessão.';
COMMENT ON COLUMN refresh_tokens.replaced_by_id IS 'Token emitido no lugar deste.';

COMMENT ON TABLE categories IS 'Categorias de produtos.';
COMMENT ON COLUMN categories.id IS 'Identificador da categoria.';
COMMENT ON COLUMN categories.name IS 'Nome exibido. Não se repete, mesmo com maiúsculas diferentes.';
COMMENT ON COLUMN categories.created_at IS 'Data do cadastro.';
COMMENT ON COLUMN categories.updated_at IS 'Data da última alteração.';
COMMENT ON COLUMN categories.required_attributes IS 'Atributos obrigatórios das variantes, como armazenamento e condição.';

COMMENT ON TABLE brands IS 'Marcas dos produtos.';
COMMENT ON COLUMN brands.id IS 'Identificador da marca.';
COMMENT ON COLUMN brands.name IS 'Nome exibido.';
COMMENT ON COLUMN brands.normalized_name IS 'Nome em minúsculas e sem espaços repetidos, usado para evitar marcas duplicadas.';
COMMENT ON COLUMN brands.created_at IS 'Data do cadastro.';

COMMENT ON TABLE products IS 'Produtos monitorados. Cada linha é uma variante exata, como um modelo de 128 GB preto.';
COMMENT ON COLUMN products.id IS 'Identificador do produto.';
COMMENT ON COLUMN products.category_id IS 'Categoria do produto.';
COMMENT ON COLUMN products.brand_id IS 'Marca do produto. Vazio quando é desconhecida.';
COMMENT ON COLUMN products.name IS 'Nome exibido e usado na busca.';
COMMENT ON COLUMN products.model IS 'Modelo do fabricante.';
COMMENT ON COLUMN products.variant_attributes IS 'Atributos que diferenciam a variante, em JSON: cor, armazenamento, condição.';
COMMENT ON COLUMN products.equivalence_key IS 'Identidade da variante: SHA-256 de categoria, marca, modelo e atributos.';
COMMENT ON COLUMN products.gtin IS 'Código de barras com 14 dígitos.';
COMMENT ON COLUMN products.image_url IS 'Endereço HTTPS da imagem.';
COMMENT ON COLUMN products.status IS 'Situação: draft (rascunho), published (visível no app) ou retired (retirado).';
COMMENT ON COLUMN products.created_at IS 'Data do cadastro.';
COMMENT ON COLUMN products.updated_at IS 'Data da última alteração.';

COMMENT ON TABLE sources IS 'Fontes externas de onde vêm os preços.';
COMMENT ON COLUMN sources.id IS 'Identificador da fonte.';
COMMENT ON COLUMN sources.code IS 'Código curto da fonte, usado na configuração do coletor.';
COMMENT ON COLUMN sources.name IS 'Nome exibido como origem do preço.';
COMMENT ON COLUMN sources.enabled IS 'Indica se a coleta automática está ligada.';
COMMENT ON COLUMN sources.validity_seconds IS 'Por quantos segundos um preço da fonte é considerado atual.';
COMMENT ON COLUMN sources.allowed_hosts IS 'Domínios de internet aceitos para a fonte.';
COMMENT ON COLUMN sources.created_at IS 'Data do cadastro.';
COMMENT ON COLUMN sources.updated_at IS 'Data da última alteração.';

COMMENT ON TABLE sellers IS 'Lojas ou vendedores que anunciam em uma fonte.';
COMMENT ON COLUMN sellers.id IS 'Identificador da loja.';
COMMENT ON COLUMN sellers.source_id IS 'Fonte em que a loja anuncia.';
COMMENT ON COLUMN sellers.external_id IS 'Identificador da loja na fonte. Vazio quando a fonte não informa.';
COMMENT ON COLUMN sellers.name IS 'Nome da loja.';
COMMENT ON COLUMN sellers.created_at IS 'Data do cadastro.';
COMMENT ON COLUMN sellers.updated_at IS 'Data da última alteração.';

COMMENT ON TABLE offers IS 'Anúncios: a ligação entre uma loja e um produto.';
COMMENT ON COLUMN offers.id IS 'Identificador da oferta.';
COMMENT ON COLUMN offers.source_id IS 'Fonte do anúncio.';
COMMENT ON COLUMN offers.listing_external_id IS 'Identificador do anúncio na fonte.';
COMMENT ON COLUMN offers.seller_external_id IS 'Identificador da loja na fonte. Texto vazio quando não é informado.';
COMMENT ON COLUMN offers.seller_id IS 'Loja que anuncia.';
COMMENT ON COLUMN offers.product_id IS 'Produto correspondente. Vazio enquanto o vínculo não foi definido.';
COMMENT ON COLUMN offers.mapping_status IS 'Situação do vínculo com o produto: pending_review, approved ou rejected.';
COMMENT ON COLUMN offers.mapping_reviewed_by IS 'Administrador que revisou o vínculo.';
COMMENT ON COLUMN offers.mapping_reviewed_at IS 'Data da revisão.';
COMMENT ON COLUMN offers.latest_snapshot_id IS 'Captura de preço mais recente desta oferta.';
COMMENT ON COLUMN offers.created_at IS 'Data do cadastro.';
COMMENT ON COLUMN offers.updated_at IS 'Data da última alteração.';
COMMENT ON COLUMN offers.listing_gtin IS 'Código de barras informado no anúncio.';
COMMENT ON COLUMN offers.listing_model IS 'Modelo informado no anúncio.';
COMMENT ON COLUMN offers.listing_attributes IS 'Atributos informados no anúncio, em JSON.';

COMMENT ON TABLE offer_mapping_events IS 'Auditoria das decisões de vínculo entre anúncio e produto.';
COMMENT ON COLUMN offer_mapping_events.id IS 'Identificador do evento.';
COMMENT ON COLUMN offer_mapping_events.offer_id IS 'Oferta revisada.';
COMMENT ON COLUMN offer_mapping_events.from_status IS 'Situação anterior. Vazio no primeiro registro.';
COMMENT ON COLUMN offer_mapping_events.to_status IS 'Nova situação.';
COMMENT ON COLUMN offer_mapping_events.from_product_id IS 'Produto anterior.';
COMMENT ON COLUMN offer_mapping_events.to_product_id IS 'Novo produto.';
COMMENT ON COLUMN offer_mapping_events.actor_user_id IS 'Quem decidiu. Vazio quando foi o coletor.';
COMMENT ON COLUMN offer_mapping_events.reason IS 'Motivo da decisão.';
COMMENT ON COLUMN offer_mapping_events.created_at IS 'Data da decisão.';

COMMENT ON TABLE collector_runs IS 'Execuções da coleta automática de preços.';
COMMENT ON COLUMN collector_runs.id IS 'Identificador da execução.';
COMMENT ON COLUMN collector_runs.source_id IS 'Fonte consultada.';
COMMENT ON COLUMN collector_runs.fencing_token IS 'Número da posse da fonte nesta execução. Impede que um processo antigo grave dados.';
COMMENT ON COLUMN collector_runs.started_at IS 'Início da execução.';
COMMENT ON COLUMN collector_runs.finished_at IS 'Fim da execução. Vazio enquanto está em andamento.';
COMMENT ON COLUMN collector_runs.status IS 'Resultado: running, succeeded, failed, suspended ou abandoned.';
COMMENT ON COLUMN collector_runs.failure_category IS 'Tipo de falha, quando houve.';
COMMENT ON COLUMN collector_runs.pages_fetched IS 'Quantidade de páginas lidas.';
COMMENT ON COLUMN collector_runs.items_seen IS 'Quantidade de anúncios recebidos.';
COMMENT ON COLUMN collector_runs.items_accepted IS 'Quantidade de preços gravados.';
COMMENT ON COLUMN collector_runs.items_pending_mapping IS 'Quantidade de anúncios que aguardam revisão do vínculo.';
COMMENT ON COLUMN collector_runs.items_invalid IS 'Quantidade de anúncios recusados por dados inválidos.';

COMMENT ON TABLE collector_pages IS 'Páginas recebidas em cada execução, guardadas para retomar após uma falha.';
COMMENT ON COLUMN collector_pages.id IS 'Identificador da página.';
COMMENT ON COLUMN collector_pages.run_id IS 'Execução que leu a página.';
COMMENT ON COLUMN collector_pages.page_number IS 'Número da página na execução.';
COMMENT ON COLUMN collector_pages.cursor_in IS 'Posição usada para pedir a página.';
COMMENT ON COLUMN collector_pages.cursor_out IS 'Posição da próxima página.';
COMMENT ON COLUMN collector_pages.fetched_at IS 'Data da leitura.';
COMMENT ON COLUMN collector_pages.item_count IS 'Quantidade de itens da página.';
COMMENT ON COLUMN collector_pages.content_digest IS 'Resumo SHA-256 do conteúdo.';
COMMENT ON COLUMN collector_pages.status IS 'Situação: pending (a processar) ou processed (processada).';
COMMENT ON COLUMN collector_pages.normalized_items IS 'Itens já padronizados, em JSON, enquanto a página está pendente.';
COMMENT ON COLUMN collector_pages.items_processed IS 'Quantidade de itens já processados.';

COMMENT ON TABLE collector_leases IS 'Controle para que só um processo por vez colete cada fonte.';
COMMENT ON COLUMN collector_leases.source_id IS 'Fonte controlada.';
COMMENT ON COLUMN collector_leases.owner_id IS 'Processo que tem a posse.';
COMMENT ON COLUMN collector_leases.fencing_token IS 'Número da posse, que cresce a cada troca.';
COMMENT ON COLUMN collector_leases.acquired_at IS 'Início da posse.';
COMMENT ON COLUMN collector_leases.heartbeat_at IS 'Último sinal do processo.';
COMMENT ON COLUMN collector_leases.expires_at IS 'Fim da posse, se não for renovada.';
COMMENT ON COLUMN collector_leases.next_attempt_at IS 'Próxima coleta permitida.';
COMMENT ON COLUMN collector_leases.suspended_at IS 'Data da suspensão por erro de acesso.';
COMMENT ON COLUMN collector_leases.pending_page_id IS 'Página que falta terminar.';

COMMENT ON TABLE collector_checkpoints IS 'Ponto em que a coleta de cada fonte parou.';
COMMENT ON COLUMN collector_checkpoints.source_id IS 'Fonte.';
COMMENT ON COLUMN collector_checkpoints.cursor IS 'Posição para continuar a leitura.';
COMMENT ON COLUMN collector_checkpoints.run_id IS 'Execução que gravou a posição.';
COMMENT ON COLUMN collector_checkpoints.updated_at IS 'Data da gravação.';

COMMENT ON TABLE collector_item_issues IS 'Anúncios que a coleta não pôde aproveitar.';
COMMENT ON COLUMN collector_item_issues.id IS 'Identificador da ocorrência.';
COMMENT ON COLUMN collector_item_issues.run_id IS 'Execução em que ocorreu.';
COMMENT ON COLUMN collector_item_issues.page_id IS 'Página em que ocorreu.';
COMMENT ON COLUMN collector_item_issues.listing_external_id IS 'Identificador do anúncio na fonte.';
COMMENT ON COLUMN collector_item_issues.category IS 'Tipo: pending_mapping (falta revisar o vínculo) ou invalid_observation (dados inválidos).';
COMMENT ON COLUMN collector_item_issues.field_errors IS 'Campos com erro, em JSON.';
COMMENT ON COLUMN collector_item_issues.created_at IS 'Data da ocorrência.';

COMMENT ON TABLE price_snapshots IS 'Histórico de preços. Cada linha é um preço observado e não é alterada depois.';
COMMENT ON COLUMN price_snapshots.id IS 'Identificador da captura.';
COMMENT ON COLUMN price_snapshots.offer_id IS 'Oferta observada.';
COMMENT ON COLUMN price_snapshots.product_id IS 'Produto vinculado à oferta no momento da captura.';
COMMENT ON COLUMN price_snapshots.source_id IS 'Fonte do preço.';
COMMENT ON COLUMN price_snapshots.seller_id IS 'Loja no momento da captura.';
COMMENT ON COLUMN price_snapshots.seller_name IS 'Nome da loja no momento da captura.';
COMMENT ON COLUMN price_snapshots.price_cents IS 'Preço em centavos. Vazio quando a loja não informou preço.';
COMMENT ON COLUMN price_snapshots.currency IS 'Moeda, com três letras. Só BRL entra na comparação.';
COMMENT ON COLUMN price_snapshots.shipping_status IS 'Frete: quoted (informado) ou unknown (desconhecido).';
COMMENT ON COLUMN price_snapshots.shipping_amount_cents IS 'Valor do frete em centavos.';
COMMENT ON COLUMN price_snapshots.shipping_delivery_scope IS 'Região em que o frete vale.';
COMMENT ON COLUMN price_snapshots.availability IS 'Disponibilidade: in_stock, out_of_stock ou unknown.';
COMMENT ON COLUMN price_snapshots.source_url IS 'Endereço HTTPS do anúncio.';
COMMENT ON COLUMN price_snapshots.observed_at IS 'Momento em que o preço valia na fonte.';
COMMENT ON COLUMN price_snapshots.observed_at_basis IS 'Origem dessa data: provider (fonte) ou fetched (hora da consulta).';
COMMENT ON COLUMN price_snapshots.fetched_at IS 'Momento em que o sistema consultou a fonte.';
COMMENT ON COLUMN price_snapshots.valid_until IS 'Até quando o preço é considerado atual.';
COMMENT ON COLUMN price_snapshots.origin IS 'Quem gravou: collector (coletor) ou admin (administrador).';
COMMENT ON COLUMN price_snapshots.collector_run_id IS 'Execução que gravou a captura.';
COMMENT ON COLUMN price_snapshots.admin_user_id IS 'Administrador que gravou a captura.';
COMMENT ON COLUMN price_snapshots.admin_reason IS 'Motivo do registro manual.';
COMMENT ON COLUMN price_snapshots.idempotency_key IS 'Chave que impede gravar duas vezes a mesma captura.';
COMMENT ON COLUMN price_snapshots.content_digest IS 'Resumo SHA-256 dos dados, usado para comparar repetições.';
COMMENT ON COLUMN price_snapshots.provider_observation_id IS 'Identificador da observação na fonte.';
COMMENT ON COLUMN price_snapshots.recorded_at IS 'Data da gravação no banco.';

COMMENT ON TABLE alerts IS 'Alertas de preço criados pelos usuários.';
COMMENT ON COLUMN alerts.id IS 'Identificador do alerta.';
COMMENT ON COLUMN alerts.user_id IS 'Dono do alerta.';
COMMENT ON COLUMN alerts.product_id IS 'Produto monitorado.';
COMMENT ON COLUMN alerts.target_price_cents IS 'Preço desejado, em centavos.';
COMMENT ON COLUMN alerts.status IS 'Situação: active (ativo) ou paused (pausado).';
COMMENT ON COLUMN alerts.armed IS 'Indica se o alerta está pronto para disparar.';
COMMENT ON COLUMN alerts.last_triggered_at IS 'Data do último disparo.';
COMMENT ON COLUMN alerts.deleted_at IS 'Data da exclusão. O registro é mantido por causa das notificações já enviadas.';
COMMENT ON COLUMN alerts.created_at IS 'Data da criação.';
COMMENT ON COLUMN alerts.updated_at IS 'Data da última alteração.';

COMMENT ON TABLE notifications IS 'Avisos de que um produto chegou ao preço desejado.';
COMMENT ON COLUMN notifications.id IS 'Identificador da notificação.';
COMMENT ON COLUMN notifications.user_id IS 'Quem recebe.';
COMMENT ON COLUMN notifications.type IS 'Tipo do aviso. Hoje só existe price_target_reached (preço desejado atingido).';
COMMENT ON COLUMN notifications.alert_id IS 'Alerta que disparou.';
COMMENT ON COLUMN notifications.product_id IS 'Produto do aviso.';
COMMENT ON COLUMN notifications.offer_id IS 'Oferta com o menor preço no momento.';
COMMENT ON COLUMN notifications.trigger_snapshot_id IS 'Captura que causou o disparo.';
COMMENT ON COLUMN notifications.price_cents IS 'Preço encontrado, em centavos.';
COMMENT ON COLUMN notifications.target_price_cents IS 'Preço desejado no momento do disparo, em centavos.';
COMMENT ON COLUMN notifications.currency IS 'Moeda do preço. Sempre BRL.';
COMMENT ON COLUMN notifications.observed_at IS 'Data em que o preço foi observado.';
COMMENT ON COLUMN notifications.created_at IS 'Data da notificação.';
COMMENT ON COLUMN notifications.read_at IS 'Data da leitura. Vazio enquanto não foi lida.';

COMMENT ON TABLE push_devices IS 'Celulares autorizados a receber avisos.';
COMMENT ON COLUMN push_devices.id IS 'Identificador do dispositivo.';
COMMENT ON COLUMN push_devices.session_id IS 'Sessão em que o celular foi registrado.';
COMMENT ON COLUMN push_devices.expo_token IS 'Endereço de entrega do aviso no serviço Expo. Vazio após encerrar a sessão.';
COMMENT ON COLUMN push_devices.platform IS 'Sistema do celular: android ou ios.';

COMMENT ON TABLE push_outbox IS 'Fila de avisos a enviar para os celulares.';
COMMENT ON COLUMN push_outbox.id IS 'Identificador do envio.';
COMMENT ON COLUMN push_outbox.notification_id IS 'Notificação a enviar.';
COMMENT ON COLUMN push_outbox.device_id IS 'Celular de destino.';
COMMENT ON COLUMN push_outbox.session_id IS 'Sessão do celular quando o envio foi criado.';
COMMENT ON COLUMN push_outbox.state IS 'Situação do envio: pending, accepted, handed_off, failed ou cancelled.';
COMMENT ON COLUMN push_outbox.available_at IS 'Momento a partir do qual o envio pode ser feito.';
COMMENT ON COLUMN push_outbox.claim_id IS 'Marca do processo que está enviando.';
COMMENT ON COLUMN push_outbox.send_attempts IS 'Quantidade de tentativas de envio.';
COMMENT ON COLUMN push_outbox.receipt_attempts IS 'Quantidade de consultas ao comprovante de entrega.';
COMMENT ON COLUMN push_outbox.ticket_id IS 'Comprovante devolvido pelo serviço Expo.';
COMMENT ON FUNCTION catalog_search_text(text) IS 'Texto da busca em minúsculas e sem acentos.';
COMMENT ON FUNCTION queue_notification_push() IS 'Coloca a notificação na fila dos celulares com sessão aberta.';
COMMENT ON FUNCTION unlink_session_push_devices() IS 'Desliga os avisos do celular quando a sessão termina.';

-- ==========================================================================
-- 10. Controle de versão do banco
-- ==========================================================================

-- A API usa o Flyway para saber quais migrações já foram aplicadas. Com este registro,
-- ela reconhece o banco criado por este script e inicia normalmente.
CREATE TABLE flyway_schema_history (
    installed_rank integer NOT NULL CONSTRAINT flyway_schema_history_pk PRIMARY KEY,
    version varchar(50),
    description varchar(200) NOT NULL,
    type varchar(20) NOT NULL,
    script varchar(1000) NOT NULL,
    checksum integer,
    installed_by varchar(100) NOT NULL,
    installed_on timestamp NOT NULL DEFAULT now(),
    execution_time integer NOT NULL,
    success boolean NOT NULL
);
CREATE INDEX flyway_schema_history_s_idx ON flyway_schema_history (success);
COMMENT ON TABLE flyway_schema_history IS 'Controle interno do Flyway: migrações aplicadas ao banco.';

INSERT INTO flyway_schema_history
    (installed_rank, version, description, type, script, checksum, installed_by, execution_time, success) VALUES
    (1, '1', 'conta catalogo capturas alertas', 'SQL', 'V1__conta_catalogo_capturas_alertas.sql', -1203545652, current_user, 0, true),
    (2, '2', 'execucao do coletor', 'SQL', 'V2__execucao_do_coletor.sql', -983517175, current_user, 0, true),
    (3, '3', 'busca sem acentos', 'SQL', 'V3__busca_sem_acentos.sql', 1093909525, current_user, 0, true),
    (4, '4', 'indices de busca e retencao', 'SQL', 'V4__indices_de_busca_e_retencao.sql', -1470767166, current_user, 0, true),
    (5, '5', 'dispositivos e outbox push', 'SQL', 'V5__dispositivos_e_outbox_push.sql', 970212101, current_user, 0, true),
    (6, '6', 'agenda e retomada do coletor', 'SQL', 'V6__agenda_e_retomada_do_coletor.sql', -1933551742, current_user, 0, true),
    (7, '7', 'hospedagem catalogo demo', 'SQL', 'V7__hospedagem_catalogo_demo.sql', -807974231, current_user, 0, true),
    (8, '8', 'manutencao do catalogo', 'SQL', 'V8__manutencao_do_catalogo.sql', -1010064128, current_user, 0, true);

COMMIT;
