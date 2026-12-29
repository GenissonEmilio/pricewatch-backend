# 10. DER físico

O modelo físico foi feito para o PostgreSQL 17 e tem 20 tabelas. Os diagramas mostram os nomes, os tipos e as chaves reais do banco. Para facilitar a leitura, as tabelas estão divididas em quatro partes. Uma tabela sem colunas no diagrama está detalhada em outra parte.

- **PK:** chave primária.
- **FK:** chave estrangeira.
- **UK:** valor único.

O arquivo [`01_estrutura.sql`](sql/01_estrutura.sql) cria todas as tabelas. O [dicionário de dados](12-dicionario-de-dados.md) explica cada coluna.

## Conta e sessão

```mermaid
erDiagram
    users {
        uuid id PK
        varchar(120) name
        varchar(254) email UK
        text password_hash
        text role
        timestamptz created_at
        timestamptz updated_at
    }
    auth_sessions {
        uuid id PK
        uuid user_id FK
        timestamptz created_at
        timestamptz expires_at
        timestamptz revoked_at
        text revoke_reason
    }
    refresh_tokens {
        uuid id PK
        uuid session_id FK
        char(64) token_digest UK
        timestamptz issued_at
        timestamptz consumed_at
        uuid replaced_by_id FK
    }
    users ||--o{ auth_sessions : "user_id"
    refresh_tokens |o--o{ refresh_tokens : "replaced_by_id"
    auth_sessions ||--o{ refresh_tokens : "session_id"
```

## Catálogo e ofertas

```mermaid
erDiagram
    categories {
        uuid id PK
        varchar(120) name
        timestamptz created_at
        timestamptz updated_at
        text[] required_attributes
    }
    brands {
        uuid id PK
        varchar(120) name
        varchar(120) normalized_name UK
        timestamptz created_at
    }
    products {
        uuid id PK
        uuid category_id FK
        uuid brand_id FK
        varchar(240) name
        varchar(160) model
        jsonb variant_attributes
        char(64) equivalence_key UK
        char(14) gtin
        varchar(2048) image_url
        text status
        timestamptz created_at
        timestamptz updated_at
    }
    sources {
        uuid id PK
        varchar(64) code UK
        varchar(160) name
        boolean enabled
        integer validity_seconds
        text[] allowed_hosts
        timestamptz created_at
        timestamptz updated_at
    }
    sellers {
        uuid id PK
        uuid source_id FK
        varchar(255) external_id
        varchar(160) name
        timestamptz created_at
        timestamptz updated_at
    }
    offers {
        uuid id PK
        uuid source_id FK
        varchar(255) listing_external_id
        varchar(255) seller_external_id
        uuid seller_id FK
        uuid product_id FK
        text mapping_status
        uuid mapping_reviewed_by FK
        timestamptz mapping_reviewed_at
        uuid latest_snapshot_id FK
        timestamptz created_at
        timestamptz updated_at
        char(14) listing_gtin
        varchar(160) listing_model
        jsonb listing_attributes
    }
    offer_mapping_events {
        uuid id PK
        uuid offer_id FK
        text from_status
        text to_status
        uuid from_product_id FK
        uuid to_product_id FK
        uuid actor_user_id FK
        varchar(240) reason
        timestamptz created_at
    }
    users |o--o{ offer_mapping_events : "actor_user_id"
    products |o--o{ offer_mapping_events : "from_product_id"
    offers ||--o{ offer_mapping_events : "offer_id"
    products |o--o{ offer_mapping_events : "to_product_id"
    price_snapshots |o--o{ offers : "latest_snapshot_id"
    users |o--o{ offers : "mapping_reviewed_by"
    products |o--o{ offers : "product_id"
    sellers ||--o{ offers : "seller_id"
    sources ||--o{ offers : "source_id"
    brands |o--o{ products : "brand_id"
    categories ||--o{ products : "category_id"
    sources ||--o{ sellers : "source_id"
```

## Histórico, alertas e avisos

```mermaid
erDiagram
    price_snapshots {
        uuid id PK
        uuid offer_id FK
        uuid product_id FK
        uuid source_id FK
        uuid seller_id FK
        varchar(160) seller_name
        integer price_cents
        char(3) currency
        text shipping_status
        integer shipping_amount_cents
        varchar(240) shipping_delivery_scope
        text availability
        varchar(2048) source_url
        timestamptz observed_at
        text observed_at_basis
        timestamptz fetched_at
        timestamptz valid_until
        text origin
        uuid collector_run_id FK
        uuid admin_user_id FK
        varchar(240) admin_reason
        varchar(255) idempotency_key
        char(64) content_digest
        varchar(255) provider_observation_id
        timestamptz recorded_at
    }
    alerts {
        uuid id PK
        uuid user_id FK
        uuid product_id FK
        integer target_price_cents
        text status
        boolean armed
        timestamptz last_triggered_at
        timestamptz deleted_at
        timestamptz created_at
        timestamptz updated_at
    }
    notifications {
        uuid id PK
        uuid user_id FK
        text type
        uuid alert_id FK
        uuid product_id FK
        uuid offer_id FK
        uuid trigger_snapshot_id FK
        integer price_cents
        integer target_price_cents
        char(3) currency
        timestamptz observed_at
        timestamptz created_at
        timestamptz read_at
    }
    push_devices {
        uuid id PK
        uuid session_id FK
        varchar(255) expo_token UK
        text platform
    }
    push_outbox {
        uuid id PK
        uuid notification_id FK
        uuid device_id FK
        uuid session_id FK
        text state
        timestamptz available_at
        uuid claim_id
        integer send_attempts
        integer receipt_attempts
        varchar(255) ticket_id
    }
    products ||--o{ alerts : "product_id"
    users ||--o{ alerts : "user_id"
    alerts ||--o{ notifications : "alert_id"
    offers ||--o{ notifications : "offer_id"
    products ||--o{ notifications : "product_id"
    price_snapshots ||--o{ notifications : "trigger_snapshot_id"
    users ||--o{ notifications : "user_id"
    users |o--o{ price_snapshots : "admin_user_id"
    collector_runs |o--o{ price_snapshots : "collector_run_id"
    offers ||--o{ price_snapshots : "offer_id"
    products |o--o{ price_snapshots : "product_id"
    sellers ||--o{ price_snapshots : "seller_id"
    sources ||--o{ price_snapshots : "source_id"
    auth_sessions ||--o{ push_devices : "session_id"
    push_devices ||--o{ push_outbox : "device_id"
    notifications ||--o{ push_outbox : "notification_id"
    auth_sessions ||--o{ push_outbox : "session_id"
```

## Coleta automática

```mermaid
erDiagram
    collector_runs {
        uuid id PK
        uuid source_id FK
        bigint fencing_token
        timestamptz started_at
        timestamptz finished_at
        text status
        text failure_category
        integer pages_fetched
        integer items_seen
        integer items_accepted
        integer items_pending_mapping
        integer items_invalid
    }
    collector_pages {
        uuid id PK
        uuid run_id FK
        integer page_number
        text cursor_in
        text cursor_out
        timestamptz fetched_at
        integer item_count
        char(64) content_digest
        text status
        jsonb normalized_items
        integer items_processed
    }
    collector_leases {
        uuid source_id PK, FK
        uuid owner_id
        bigint fencing_token
        timestamptz acquired_at
        timestamptz heartbeat_at
        timestamptz expires_at
        timestamptz next_attempt_at
        timestamptz suspended_at
        uuid pending_page_id FK
    }
    collector_checkpoints {
        uuid source_id PK, FK
        text cursor
        uuid run_id FK
        timestamptz updated_at
    }
    collector_item_issues {
        uuid id PK
        uuid run_id FK
        uuid page_id FK
        varchar(255) listing_external_id
        text category
        jsonb field_errors
        timestamptz created_at
    }
    collector_runs |o--o{ collector_checkpoints : "run_id"
    sources ||--o| collector_checkpoints : "source_id"
    collector_pages ||--o{ collector_item_issues : "page_id"
    collector_runs ||--o{ collector_item_issues : "run_id"
    collector_pages |o--o{ collector_leases : "pending_page_id"
    sources ||--o| collector_leases : "source_id"
    collector_runs ||--o{ collector_pages : "run_id"
    sources ||--o{ collector_runs : "source_id"
```

## Chaves estrangeiras

| Tabela | Coluna | Referência | Ao excluir o registro de origem |
| --- | --- | --- | --- |
| `auth_sessions` | `user_id` | `users` | Exclui junto |
| `refresh_tokens` | `replaced_by_id` | `refresh_tokens` | Deixa vazio |
| `refresh_tokens` | `session_id` | `auth_sessions` | Exclui junto |
| `products` | `brand_id` | `brands` | Impede a exclusão |
| `products` | `category_id` | `categories` | Impede a exclusão |
| `sellers` | `source_id` | `sources` | Impede a exclusão |
| `offers` | `latest_snapshot_id` | `price_snapshots` | Impede a exclusão |
| `offers` | `mapping_reviewed_by` | `users` | Deixa vazio |
| `offers` | `product_id` | `products` | Impede a exclusão |
| `offers` | `seller_id` | `sellers` | Impede a exclusão |
| `offers` | `source_id` | `sources` | Impede a exclusão |
| `offer_mapping_events` | `actor_user_id` | `users` | Deixa vazio |
| `offer_mapping_events` | `from_product_id` | `products` | Impede a exclusão |
| `offer_mapping_events` | `offer_id` | `offers` | Impede a exclusão |
| `offer_mapping_events` | `to_product_id` | `products` | Impede a exclusão |
| `price_snapshots` | `admin_user_id` | `users` | Deixa vazio |
| `price_snapshots` | `collector_run_id` | `collector_runs` | Deixa vazio |
| `price_snapshots` | `offer_id` | `offers` | Impede a exclusão |
| `price_snapshots` | `product_id` | `products` | Impede a exclusão |
| `price_snapshots` | `seller_id` | `sellers` | Impede a exclusão |
| `price_snapshots` | `source_id` | `sources` | Impede a exclusão |
| `alerts` | `product_id` | `products` | Impede a exclusão |
| `alerts` | `user_id` | `users` | Exclui junto |
| `notifications` | `alert_id` | `alerts` | Exclui junto |
| `notifications` | `offer_id` | `offers` | Impede a exclusão |
| `notifications` | `product_id` | `products` | Impede a exclusão |
| `notifications` | `trigger_snapshot_id` | `price_snapshots` | Impede a exclusão |
| `notifications` | `user_id` | `users` | Exclui junto |
| `push_devices` | `session_id` | `auth_sessions` | Exclui junto |
| `push_outbox` | `device_id` | `push_devices` | Exclui junto |
| `push_outbox` | `notification_id` | `notifications` | Exclui junto |
| `push_outbox` | `session_id` | `auth_sessions` | Exclui junto |
| `collector_runs` | `source_id` | `sources` | Impede a exclusão |
| `collector_pages` | `run_id` | `collector_runs` | Exclui junto |
| `collector_leases` | `pending_page_id` | `collector_pages` | Impede a exclusão |
| `collector_leases` | `source_id` | `sources` | Exclui junto |
| `collector_checkpoints` | `run_id` | `collector_runs` | Deixa vazio |
| `collector_checkpoints` | `source_id` | `sources` | Exclui junto |
| `collector_item_issues` | `page_id` | `collector_pages` | Exclui junto |
| `collector_item_issues` | `run_id` | `collector_runs` | Exclui junto |

## Índices

As chaves primárias já têm índice próprio e não estão repetidas aqui.

| Tabela | Índice | Colunas | Único | Finalidade |
| --- | --- | --- | :---: | --- |
| `users` | `users_email_key` | `(email)` | Sim | Um e-mail por conta |
| `auth_sessions` | `auth_sessions_user_idx` | `(user_id)` | Não | Sessões de uma pessoa |
| `refresh_tokens` | `refresh_tokens_one_current_idx` | `(session_id) WHERE (consumed_at IS NULL)` | Sim | Um token atual por sessão |
| `refresh_tokens` | `refresh_tokens_token_digest_key` | `(token_digest)` | Sim | Localizar o token e impedir repetição |
| `categories` | `categories_name_idx` | `(lower((name)))` | Sim | Nome único sem diferenciar maiúsculas |
| `brands` | `brands_normalized_name_key` | `(normalized_name)` | Sim | Impedir marca repetida |
| `products` | `products_category_status_idx` | `(category_id, status)` | Não | Filtro por categoria |
| `products` | `products_equivalence_key_key` | `(equivalence_key)` | Sim | Impedir variante repetida |
| `products` | `products_gtin_idx` | `(gtin) WHERE (gtin IS NOT NULL)` | Sim | Código de barras único |
| `products` | `products_search_trgm_idx` | `(catalog_search_text((name)) gin_trgm_ops) WHERE (status = 'published')` | Não | Busca por trecho do nome |
| `sources` | `sources_code_key` | `(code)` | Sim | Código único da fonte |
| `sellers` | `sellers_external_idx` | `(source_id, external_id) WHERE (external_id IS NOT NULL)` | Sim | Loja única dentro da fonte |
| `offers` | `offers_approved_product_idx` | `(product_id) WHERE (mapping_status = 'approved')` | Não | Ofertas que entram na comparação |
| `offers` | `offers_pending_review_idx` | `(created_at, id) WHERE (mapping_status = 'pending_review')` | Não | Fila de revisão |
| `offers` | `offers_source_id_listing_external_id_seller_external_id_key` | `(source_id, listing_external_id, seller_external_id)` | Sim | Impedir anúncio repetido |
| `offer_mapping_events` | `offer_mapping_events_offer_idx` | `(offer_id, created_at)` | Não | Auditoria de uma oferta |
| `price_snapshots` | `price_snapshots_collector_run_idx` | `(collector_run_id) WHERE (collector_run_id IS NOT NULL)` | Não | Capturas de uma execução |
| `price_snapshots` | `price_snapshots_eligible_idx` | `(valid_until) WHERE ((availability = 'in_stock') AND (currency = 'BRL'::bpchar) AND (price_cents IS NOT NULL))` | Não | Cálculo do menor preço válido |
| `price_snapshots` | `price_snapshots_offer_id_origin_idempotency_key_key` | `(offer_id, origin, idempotency_key)` | Sim | Impedir captura repetida |
| `price_snapshots` | `price_snapshots_offer_order_idx` | `(offer_id, observed_at DESC, fetched_at DESC, id DESC)` | Não | Última captura da oferta |
| `price_snapshots` | `price_snapshots_product_history_idx` | `(product_id, observed_at DESC, id DESC)` | Não | Histórico do produto |
| `price_snapshots` | `price_snapshots_provider_observation_idx` | `(source_id, provider_observation_id) WHERE (provider_observation_id IS NOT NULL)` | Sim | Impedir a mesma observação duas vezes |
| `alerts` | `alerts_active_product_idx` | `(product_id) WHERE ((status = 'active') AND (deleted_at IS NULL))` | Não | Alertas a avaliar |
| `alerts` | `alerts_user_product_idx` | `(user_id, product_id) WHERE (deleted_at IS NULL)` | Sim | Um alerta por produto |
| `notifications` | `notifications_alert_id_trigger_snapshot_id_key` | `(alert_id, trigger_snapshot_id)` | Sim | Impedir notificação repetida |
| `notifications` | `notifications_user_recent_idx` | `(user_id, created_at DESC, id DESC)` | Não | Lista de notificações |
| `notifications` | `notifications_user_unread_idx` | `(user_id) WHERE (read_at IS NULL)` | Não | Notificações não lidas |
| `push_devices` | `push_devices_expo_token_key` | `(expo_token)` | Sim | Um registro por celular |
| `push_devices` | `push_devices_session_idx` | `(session_id)` | Não | Celulares de uma sessão |
| `push_outbox` | `push_outbox_available_idx` | `(available_at, id) WHERE (state = ANY (ARRAY['pending', 'accepted']))` | Não | Próximos envios |
| `push_outbox` | `push_outbox_device_idx` | `(device_id)` | Não | Envios de um celular |
| `push_outbox` | `push_outbox_notification_id_device_id_key` | `(notification_id, device_id)` | Sim | Um envio por celular e notificação |
| `push_outbox` | `push_outbox_session_idx` | `(session_id)` | Não | Envios de uma sessão |
| `collector_runs` | `collector_runs_source_idx` | `(source_id, started_at DESC)` | Não | Últimas execuções da fonte |
| `collector_pages` | `collector_pages_run_id_page_number_key` | `(run_id, page_number)` | Sim | Uma página por posição na execução |

## Restrições de valor

O banco tem 68 restrições `CHECK`. Elas limitam situações a listas conhecidas, exigem valores positivos e conferem a ordem das datas. O [dicionário de dados](12-dicionario-de-dados.md) mostra a regra de cada coluna.

## Gatilhos

| Tabela | Gatilho | Efeito |
| --- | --- | --- |
| `notifications` | `notifications_queue_push` | Coloca a notificação nova na fila dos celulares com sessão aberta |
| `auth_sessions` | `auth_sessions_unlink_push_devices` | Desliga os avisos do celular quando a sessão é encerrada |

## Controle de versão

A tabela `flyway_schema_history` registra as migrações aplicadas. Ela pertence à ferramenta Flyway e não faz parte do negócio.
