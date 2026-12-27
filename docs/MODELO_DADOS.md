# Modelo de dados do PriceWatch

Entrega da [BE-002](https://github.com/GenissonEmilio/pricewatch-backend/issues/3). Este documento define entidades, relações, chaves, índices, precisão monetária, ciclo do alerta, retenção e a forma de evoluir o schema. A [BE-004](https://github.com/GenissonEmilio/pricewatch-backend/issues/4) transforma o modelo na primeira migração Flyway, e a [BE-006](https://github.com/GenissonEmilio/pricewatch-backend/issues/5) mapeia as tabelas em JPA. As regras que não dependem do banco já estão em código no pacote `com.pricewatch.api.catalog` e têm testes próprios.

Schema, migrações e índices são responsabilidade de B2, com revisão de B1. As tabelas de sessão, alerta, notificação e execução do coletor pertencem aos módulos de B1: os nomes e as restrições abaixo são a proposta de B2 para a revisão dele.

## Convenções

| Tema | Regra |
| --- | --- |
| Chave primária | `uuid` gerado pela aplicação; a coluna tem `DEFAULT gen_random_uuid()` para cargas manuais. |
| Instantes | `timestamptz`, sempre em UTC na API (`Z`). Instantes da fonte (`observed_at`, `fetched_at`) nunca são substituídos pelo horário da gravação. |
| Dinheiro | `integer` em centavos, igual ao contrato (máximo 2.147.483.647). Preço tem `CHECK (> 0)` e frete, `CHECK (>= 0)`. Sem `numeric` nem ponto flutuante. A soma preço + frete é validada em `bigint` e também precisa caber em `integer`. |
| Moeda | `char(3)` com `CHECK (currency ~ '^[A-Z]{3}$')`, guardada como veio da fonte. Só `BRL` entra na comparação. |
| Enumerações | `text` com `CHECK (... IN (...))`. Acrescentar um valor é uma migração simples; tipo `enum` do PostgreSQL não permite remover valores. |
| Texto | `varchar(n)` com os limites do OpenAPI. E-mail e chaves normalizadas recebem índice único. |
| Nomes | Tabelas no plural e colunas em `snake_case`. As colunas `created_at` e `updated_at` existem em toda tabela mutável. |
| Exclusão | `ON DELETE RESTRICT` por padrão. `CASCADE` só onde o dado pertence integralmente ao usuário (sessões, alertas, notificações). |

## Diagrama

```mermaid
erDiagram
    users ||--o{ auth_sessions : abre
    auth_sessions ||--o{ refresh_tokens : rotaciona
    users ||--o{ alerts : cria
    users ||--o{ notifications : recebe
    categories ||--o{ products : agrupa
    brands |o--o{ products : fabrica
    sources ||--o{ sellers : lista
    sources ||--o{ offers : publica
    sellers ||--o{ offers : vende
    products |o--o{ offers : "mapeamento aprovado"
    offers ||--o{ offer_mapping_events : audita
    offers ||--o{ price_snapshots : captura
    offers |o--o| price_snapshots : "latest_snapshot_id"
    products ||--o{ alerts : monitora
    alerts ||--o{ notifications : dispara
    price_snapshots ||--o{ notifications : "captura disparadora"
    sources ||--o| collector_leases : "posse única"
    sources ||--o{ collector_runs : executa
    collector_runs ||--o{ collector_pages : registra
    collector_runs ||--o{ collector_item_issues : sinaliza
    collector_runs |o--o{ price_snapshots : grava
```

## Conta e sessão (módulo `auth`, B1)

**users**: `id`, `name varchar(120)`, `email varchar(254)` em minúsculas e aparado, com `UNIQUE`; `password_hash text`; `role text CHECK (role IN ('consumer','admin'))`; `created_at`, `updated_at`.

**auth_sessions**: uma por login, que é a família de refresh tokens. Campos: `id`, `user_id → users ON DELETE CASCADE`, `created_at`, `expires_at` (login + 30 dias, absoluto), `revoked_at null`, `revoke_reason text null CHECK (IN ('logout','reuse_detected','admin'))`. Índice em `(user_id)`. As rotações de uma sessão são serializadas com `SELECT ... FOR UPDATE` nesta linha.

**refresh_tokens**: o histórico de rotação. Campos: `id`, `session_id → auth_sessions ON DELETE CASCADE`, `token_digest char(64) UNIQUE` (SHA-256 de `RefreshTokens.digest`, nunca o token), `issued_at`, `consumed_at null`, `replaced_by_id → refresh_tokens null`. Um índice único parcial em `(session_id) WHERE consumed_at IS NULL` garante no máximo um token vigente por família. A reapresentação de um token consumido revoga a sessão inteira.

## Catálogo (módulo `catalog`, B2)

**categories**: `id`, `name varchar(120)`, `UNIQUE (lower(name))`, `required_attributes text[]` (V8: atributos sem os quais uma variante nova é recusada), `created_at`, `updated_at`.

**brands**: `id`, `name varchar(120)`, `normalized_name varchar(120) UNIQUE`. Marca, vendedor e provedor são entidades distintas, como exige o contrato.

**products**: cada linha é uma **variante publicada**, que é o `productId` do contrato.

| Coluna | Tipo e regra |
| --- | --- |
| `id` | `uuid` |
| `category_id` | `→ categories`, `RESTRICT` |
| `brand_id` | `→ brands`, nulo quando a marca é desconhecida |
| `name` | `varchar(240)`, só para exibição e busca |
| `model` | `varchar(160) null` |
| `variant_attributes` | `jsonb NOT NULL DEFAULT '{}'`: chave → texto exibido (`VariantAttributes.asMap()`) |
| `equivalence_key` | `char(64) UNIQUE`: `VariantIdentity.equivalenceKey()` |
| `gtin` | `char(14) null`, com índice único parcial `WHERE gtin IS NOT NULL` (`Gtin`) |
| `image_url` | `varchar(2048) null CHECK (image_url LIKE 'https://%')` |
| `status` | `text CHECK (IN ('draft','published','retired'))`. A API pública só lê `published`. |
| `created_at`, `updated_at` | |

**Identidade estável.** A `equivalence_key` é o SHA-256 de uma codificação versionada (`v1`) de categoria, marca, modelo e atributos normalizados: NFC, espaços únicos, minúsculas e chaves em ordem. **O nome não participa.** Sem modelo nem atributos, a variante é recusada, porque o título sozinho não identifica nada. Dois anúncios "iPhone 15" de 128 GB e de 256 GB geram chaves diferentes. "Preto" e "preto" geram a mesma. Mudar o algoritmo exige um novo prefixo (`v2`) e uma migração que recalcule as chaves. Renomear o produto não muda o `id` nem a chave.

Índices: `(category_id, status)` e, desde a V4, GIN trigram em `catalog_search_text(name)` para variantes publicadas (ver [Índices e acessos](#índices-e-acessos)).

## Fontes, lojas e ofertas (módulos `catalog` e `capture`, B2)

**sources**: `id`, `code varchar(64) UNIQUE CHECK (code ~ '^[a-z][a-z0-9_-]{0,63}$')`, `name varchar(160)`, `enabled boolean DEFAULT false`, `validity_seconds integer CHECK (> 0)` (validade da fonte homologada na BE-027), `allowed_hosts text[]` (domínios aceitos em `source_url`), `created_at`, `updated_at`. **Credenciais ficam na configuração do servidor, nunca no banco.**

**sellers**, a loja ou vendedor: `id`, `source_id → sources`, `external_id varchar(255) null`, `name varchar(160)`, `created_at`, `updated_at`. Há um índice único parcial `(source_id, external_id) WHERE external_id IS NOT NULL`. Um vendedor sem identificador na fonte é criado por anúncio e nunca é agrupado pelo nome.

**offers**, o anúncio da fonte e o seu mapeamento:

| Coluna | Tipo e regra |
| --- | --- |
| `id` | `uuid`, o `offerId` do contrato |
| `source_id`, `listing_external_id varchar(255)`, `seller_external_id varchar(255) NOT NULL DEFAULT ''` | Formam a chave do anúncio, com `UNIQUE (source_id, listing_external_id, seller_external_id)` (`ListingKey`) |
| `seller_id` | `→ sellers` |
| `product_id` | `→ products null`. Fica nulo enquanto o anúncio não tem variante. |
| `mapping_status` | `text CHECK (IN ('pending_review','approved','rejected'))`, com `CHECK (mapping_status <> 'approved' OR product_id IS NOT NULL)` |
| `mapping_reviewed_by`, `mapping_reviewed_at` | `→ users null`, `timestamptz null` |
| `listing_gtin`, `listing_model`, `listing_attributes` | V8: `char(14) null`, `varchar(160) null` e `jsonb` com o que a fonte informou do anúncio. Servem à revisão (`ListingEvidence`) e nunca aprovam o vínculo. |
| `latest_snapshot_id` | `→ price_snapshots null`, `DEFERRABLE INITIALLY DEFERRED` (a oferta e a primeira captura nascem na mesma transação) |
| `created_at`, `updated_at` | |

Índice parcial em `(product_id) WHERE mapping_status = 'approved'`, usado no cálculo do menor preço.

- Correspondência incerta entra como `pending_review` e fica fora da comparação (`OfferEligibility`).
- Se o vendedor aparecer depois num anúncio gravado sem ele, a chave nova é outra linha `pending_review` (`ListingKey.requiresSellerReview`). A revisão decide a associação, e as capturas antigas continuam ligadas à oferta original.

**offer_mapping_events**, a auditoria do mapeamento: `id`, `offer_id → offers`, `from_status`, `to_status`, `from_product_id null`, `to_product_id null`, `actor_user_id → users null` (nulo quando é o coletor), `reason varchar(240)`, `created_at`. Tem só inserção. Um remapeamento nunca altera capturas antigas.

## Capturas de preço (módulo `capture`, B2)

**price_snapshots**, a observação de preço com tudo o que foi registrado naquele momento:

| Coluna | Tipo e regra |
| --- | --- |
| `id` | `uuid` |
| `offer_id` | `→ offers`, `RESTRICT` |
| `product_id` | `→ products null`: a variante da oferta **no momento da captura** |
| `source_id`, `seller_id`, `seller_name varchar(160)` | Origem copiada para o histórico |
| `price_cents` | `integer null CHECK (> 0)`. Nulo significa ausência de preço, nunca zero. |
| `currency` | `char(3) null` |
| `shipping_status` | `text CHECK (IN ('unknown','quoted'))` |
| `shipping_amount_cents`, `shipping_delivery_scope` | `integer null CHECK (>= 0)`, `varchar(240) null` |
| `availability` | `text CHECK (IN ('in_stock','out_of_stock','unknown'))` |
| `source_url` | `varchar(2048) CHECK (source_url LIKE 'https://%')` |
| `observed_at`, `observed_at_basis`, `fetched_at` | `timestamptz`, `text CHECK (IN ('provider','fetched'))`, `timestamptz` |
| `valid_until` | `timestamptz`: `observed_at + sources.validity_seconds`, calculado na gravação e nunca recalculado |
| `origin` | `text CHECK (IN ('collector','admin'))` |
| `collector_run_id` | `→ collector_runs null` |
| `admin_user_id`, `admin_reason` | `→ users null`, `varchar(240) null` |
| `idempotency_key` | `varchar(255)` |
| `content_digest` | `char(64)`: SHA-256 dos campos normalizados (mais o motivo, no administrativo) |
| `provider_observation_id` | `varchar(255) null` |
| `recorded_at` | `timestamptz DEFAULT now()` |

Restrições de linha:

- `CHECK ((price_cents IS NULL AND shipping_status = 'unknown') OR (price_cents IS NOT NULL AND currency IS NOT NULL))`
- `CHECK ((shipping_status = 'quoted') = (shipping_amount_cents IS NOT NULL AND shipping_delivery_scope IS NOT NULL))`
- `CHECK (price_cents::bigint + coalesce(shipping_amount_cents, 0) <= 2147483647)`
- `CHECK (observed_at <= fetched_at)`, mais `CHECK (observed_at_basis <> 'fetched' OR observed_at = fetched_at)`
- `CHECK (valid_until > observed_at)`
- `CHECK ((origin = 'collector' AND admin_user_id IS NULL AND admin_reason IS NULL) OR (origin = 'admin' AND admin_reason IS NOT NULL AND collector_run_id IS NULL))`. A aplicação exige `collector_run_id` e `admin_user_id` ao gravar. As colunas aceitam nulo porque a retenção apaga execuções antigas e contas (`ON DELETE SET NULL`), e a captura sobrevive às duas.
- A regra `fetched_at <= agora` é verificada na aplicação (`Observation.requireFetchedBy`), porque um `CHECK` com `now()` não é imutável.

Unicidade:

- `UNIQUE (offer_id, origin, idempotency_key)`: o escopo administrativo é a oferta, independentemente do administrador, e a chave do coletor fica num espaço separado.
- Índice único parcial `(source_id, provider_observation_id) WHERE provider_observation_id IS NOT NULL`: o mesmo fato da fonte reaproveita a mesma captura entre execuções.

Índices de leitura:

- `(offer_id, observed_at DESC, fetched_at DESC, id DESC)`: última observação e histórico por oferta.
- `(product_id, observed_at DESC, id DESC)`: histórico da variante por período (`[agora - days × 24h, agora]`).

**Última observação.** `offers.latest_snapshot_id` só avança quando a captura nova é **estritamente mais nova** na ordem `observed_at`, `fetched_at`, `id` (`ObservationRank`). O `id` é comparado como bytes sem sinal, igual ao `uuid` do PostgreSQL. Uma captura atrasada entra no histórico sem trocar a atual e sem avaliar alertas.

**Elegibilidade e frescor** são calculados na consulta, nunca guardados, porque dependem de `agora`. A observação está fresca enquanto `agora < valid_until`. É elegível com mapeamento `approved`, `in_stock`, preço presente, `BRL` e frescor (`OfferEligibility`). O frete é informativo: total = preço + frete só quando `quoted`.

## Alertas e notificações (módulos `alerts` e `notifications`, B1)

**alerts**: `id`, `user_id → users ON DELETE CASCADE`, `product_id → products RESTRICT`, `target_price_cents integer CHECK (BETWEEN 1 AND 2147483647)`, `status text CHECK (IN ('active','paused'))`, `armed boolean`, `last_triggered_at null`, `deleted_at null`, `created_at`, `updated_at`.

- Índice único parcial `(user_id, product_id) WHERE deleted_at IS NULL`: um alerta por par usuário × variante, inclusive pausado, e é possível recriar depois de excluir.
- Índice parcial `(product_id) WHERE status = 'active' AND deleted_at IS NULL`, usado pela avaliação na captura.
- A exclusão é lógica (`deleted_at`), porque `Notification.alertId` é obrigatório no contrato e a notificação precisa sobreviver ao alerta.

**notifications**: `id`, `user_id → users ON DELETE CASCADE`, `type text CHECK (type = 'price_target_reached')`, `alert_id → alerts ON DELETE CASCADE` (só ocorre na exclusão da conta, porque o alerta excluído pela API é lógico), `product_id → products`, `offer_id → offers`, `trigger_snapshot_id → price_snapshots`, `price_cents`, `target_price_cents`, `currency char(3)`, `observed_at`, `created_at`, `read_at null`.

- `UNIQUE (alert_id, trigger_snapshot_id)`: nunca duas notificações para o mesmo alerta e a mesma captura disparadora.
- Índices `(user_id, created_at DESC, id DESC)` e parcial `(user_id) WHERE read_at IS NULL`.
- `offer_id` guarda a oferta de menor preço, que pode ser diferente da oferta da captura disparadora.

### Ciclo do alerta

```mermaid
stateDiagram-v2
    [*] --> AtivoArmado: criar
    AtivoArmado --> AtivoDesarmado: menor preço elegível <= alvo e intervalo mínimo cumprido / notificação
    AtivoDesarmado --> AtivoArmado: menor preço elegível > alvo, ou mudança efetiva de alvo
    AtivoArmado --> Pausado: pausar
    AtivoDesarmado --> Pausado: pausar
    Pausado --> AtivoArmado: reativar
    AtivoArmado --> Excluido: excluir
    AtivoDesarmado --> Excluido: excluir
    Pausado --> Excluido: excluir
```

As transições já estão em `AlertPolicy`. Ausência de preço elegível, falha da fonte e expiração não mudam o estado. Mudança de alvo e reativação preservam `last_triggered_at`. O estado do alerta e a notificação são gravados na mesma transação da captura, com bloqueio por produto (`SELECT ... FOR UPDATE` em `products`), conforme as [regras da fronteira transacional](internal-captura.md#regras-da-fronteira-transacional).

## Execução do coletor (módulo `capture`, proposta de B2 para B1)

- **collector_leases**: uma linha por fonte. Campos: `source_id PK → sources`, `owner_id uuid`, `fencing_token bigint`, que cresce a cada aquisição, `acquired_at`, `heartbeat_at`, `expires_at`. A aquisição insere ou atualiza a linha se o lease venceu e a fonte está apta. Cada transação de escrita bloqueia a linha e confere dono, token, execução e validade pelo relógio do PostgreSQL. A V6 registra `next_attempt_at`, `suspended_at` e `pending_page_id` na mesma linha.
- **collector_runs**: `id`, `source_id`, `fencing_token`, `started_at`, `finished_at null`, `status text CHECK (IN ('running','succeeded','failed','suspended','abandoned'))`, `failure_category text null` (as categorias de `CollectorRetryPolicy.Failure`), contagens `pages_fetched`, `items_seen`, `items_accepted`, `items_pending_mapping` e `items_invalid` (`integer DEFAULT 0 CHECK (>= 0)`). Índice `(source_id, started_at DESC)`.
- **collector_pages**: `id`, `run_id → collector_runs`, `page_number integer`, `cursor_in text null`, `cursor_out text null` (cursores sanitizados e opacos), `fetched_at`, `item_count`, `content_digest char(64)`, `status text CHECK (IN ('pending','processed'))`, com `UNIQUE (run_id, page_number)`. Na V6, `normalized_items` contém os campos mínimos da página pendente, inclusive as chaves de idempotência e o `fetchedAt` de cada observação. `items_processed` acompanha aceitações e pendências confirmadas. Uma nova execução segue da posição persistida com o mesmo ID de página. O conteúdo normalizado é removido na mesma transação que avança o checkpoint.
- **collector_checkpoints**: `source_id PK`, `cursor text null`, `run_id`, `updated_at`. Só avança depois de as capturas aceitas e as pendências da página estarem gravadas.
- **collector_item_issues**: `id`, `run_id`, `page_id`, `listing_external_id varchar(255) null`, `category text CHECK (IN ('pending_mapping','invalid_observation'))`, `field_errors jsonb null`, `created_at`. **Nunca guarda payload bruto nem segredos.**

## Índices e acessos

Os índices abaixo são todos os que as migrações criam, fora os que sustentam `PRIMARY KEY` e `UNIQUE` declarados como restrição. `DatabaseMigrationsIT.documentedIndexesAreExactlyTheOnesTheMigrationsCreate` compara esta tabela com o banco migrado: índice novo sem linha aqui, ou linha sem índice, quebra o build.

| Índice | Migração | Acesso real que atende |
| --- | --- | --- |
| `auth_sessions_user_idx` | V1 | Sessões de uma conta (B1). |
| `refresh_tokens_one_current_idx` | V1 | Único parcial: no máximo um token vigente por sessão (B1). |
| `categories_name_idx` | V1 | Único em `lower(name)`: sem categorias repetidas por maiúsculas. |
| `products_gtin_idx` | V1 | Único parcial: um GTIN pertence a uma variante. |
| `products_category_status_idx` | V1 | `GET /products?categoryId=` (estratégia por variante). |
| `products_search_trgm_idx` | V4 | `GET /products?q=` com 3+ caracteres: GIN trigram em `catalog_search_text(name)`, só publicadas. |
| `sellers_external_idx` | V1 | Único parcial: vendedor da fonte pelo ID externo. |
| `offers_approved_product_idx` | V1 | Ofertas, detalhe, leitor de preço do B1 e busca por variante. |
| `offers_pending_review_idx` | V8 | Fila de anúncios que aguardam revisão, do mais antigo ao mais novo. |
| `offer_mapping_events_offer_idx` | V1 | Auditoria do mapeamento de uma oferta. |
| `price_snapshots_provider_observation_idx` | V1 | Único parcial: o mesmo fato da fonte gera uma captura (BE-016). |
| `price_snapshots_offer_order_idx` | V1 | Última observação e histórico de uma oferta (BE-016). |
| `price_snapshots_product_history_idx` | V1 | `GET /products/{id}/price-history`, já na ordem `observed_at DESC, id DESC`. |
| `price_snapshots_eligible_idx` | V4 | Menor preço de todo o catálogo (estratégia global): só capturas em estoque, BRL, com preço, por `valid_until`. |
| `price_snapshots_collector_run_idx` | V4 | Retenção: apagar uma execução do coletor faz `SET NULL` só nas capturas dela. |
| `alerts_user_product_idx` | V1 | Único parcial: um alerta não excluído por usuário e variante (B1). |
| `alerts_active_product_idx` | V1 | Alertas ativos de uma variante na avaliação da captura (B1). |
| `notifications_user_recent_idx` | V1 | Notificações recentes de um usuário (B1). |
| `notifications_user_unread_idx` | V1 | Não lidas de um usuário (B1). |
| `collector_runs_source_idx` | V2 | Execuções recentes de uma fonte. |
| `push_devices_session_idx` | V5 | Dispositivos associados a uma sessão. |
| `push_outbox_available_idx` | V5 | Envios e recibos prontos para tentativa. |
| `push_outbox_device_idx` | V5 | Referências aos dispositivos na fila de push. |
| `push_outbox_session_idx` | V5 | Referências às sessões na fila de push. |

### Planos de consulta medidos (BE-018)

`CatalogQueryPlansIT` executa `EXPLAIN (ANALYZE, BUFFERS)` sobre o SQL real dos repositórios, num PostgreSQL 17 com dados em memória e o catálogo sintético de `src/test/resources/db/volume/catalogo_em_volume.sql`: 20 mil variantes, 80 mil ofertas e 480 mil capturas cobrindo 90 dias. O teste falha se qualquer consulta varrer `price_snapshots` inteira ou deixar de usar o índice esperado. Os tempos variam com a máquina; os abaixo são de uma execução local e servem de ordem de grandeza.

| Consulta | Plano | Tempo |
| --- | --- | --- |
| Busca sem filtro ou só com preço (página 1 ou 900) | Estratégia global: `price_snapshots_eligible_idx` + hash join com ofertas | 60–90 ms |
| Busca com `q` de 3+ caracteres | Estratégia por variante: `products_search_trgm_idx`, depois `offers_approved_product_idx` por variante | 2–15 ms |
| Busca por categoria, com ou sem preço | Estratégia por variante: `products_category_status_idx` + `offers_approved_product_idx` | 7–10 ms |
| Total sem filtro de preço | Só `products` (a junção do preço é removida pelo planner) | 4 ms |
| Detalhe, ofertas | `products_pkey`, `offers_approved_product_idx` | < 1 ms |
| Histórico 30/90 dias, total e por oferta | `price_snapshots_product_history_idx`, sem ordenação extra | < 1 ms |

**Por que duas estratégias.** O menor preço elegível depende de `agora`, então não fica guardado. Calcular para todo o catálogo de uma vez (global) é o melhor quando nenhum filtro reduz as variantes. Calcular por variante (`LATERAL ... LIMIT 1`) é dez vezes mais rápido com categoria ou termo de busca, mas sem filtro custou 645 ms no mesmo volume. `ProductSearchRepository.strategyFor` escolhe por variante com `categoryId` ou `q` de 3+ caracteres. As duas usam a mesma condição de elegibilidade e o mesmo desempate, e `bothLowestPriceStrategiesReturnTheSamePagesAndTotals` confere páginas e totais iguais no volume.

**Limites conhecidos.**

- **Busca global:** o custo cresce com as capturas frescas e elegíveis (cerca de 33 mil no volume medido), não com o histórico. Se a busca sem filtro passar de ~300 ms em produção, o próximo passo é guardar o menor preço por variante na gravação da captura (BE-016/017). Isso não é feito agora porque muda a fronteira transacional da captura.
- **Paginação por `OFFSET`:** o custo é o mesmo da página 1 enquanto o cálculo do preço domina; `pageSize` vai até 50.
- **Termo curto:** com 1 ou 2 caracteres não há trigrama; a busca usa a estratégia global e filtra o nome em memória.
- **Dicionário do `unaccent`:** `catalog_search_text` fixa o dicionário padrão para o índice ser válido. Se o dicionário do servidor mudar, `REINDEX INDEX products_search_trgm_idx`.

## Retenção

| Dado | Retenção | Motivo |
| --- | --- | --- |
| `price_snapshots`, `offer_mapping_events` | Indefinida na primeira versão | É o histórico do produto, e notificações apontam para capturas. Medido na BE-018: cerca de 600 bytes por captura, com índices (480 mil capturas: tabela 139 MB e índices 129 MB, `CatalogQueryPlansIT`). Um milhão de capturas ocupam perto de 0,6 GB. Ao passar de ~10 milhões de linhas, particionar por mês em `observed_at` antes de apagar qualquer coisa; o histórico consultado pelo app vai só até 90 dias. |
| `refresh_tokens`, `auth_sessions` | Apagadas 30 dias depois de `expires_at` ou `revoked_at` | O contrato guarda as rotações até a família expirar; a folga serve para investigar uma reutilização detectada. |
| `collector_runs`, `collector_pages`, `collector_item_issues` | 90 dias | Diagnóstico operacional. A página pendente retém temporariamente os campos normalizados para retomada e protege a execução de origem contra remoção. Capturas mantêm `collector_run_id` com `ON DELETE SET NULL`. |
| `notifications` | Enquanto a conta existir | Histórico do usuário. Lidas há mais de 365 dias podem ser apagadas por rotina de operação. |
| `alerts` excluídos | Linha mantida com `deleted_at` enquanto houver notificação apontando para ela | O `alertId` da notificação continua válido. |
| Conta excluída | Apaga em cascata sessões, tokens, alertas e notificações | Dados pessoais não sobrevivem à conta. Capturas e catálogo não têm dado pessoal, e `admin_user_id` passa a nulo com o motivo preservado. |

As rotinas de limpeza são implementadas com a operação (BE-025 e BE-026), sempre em lotes e fora do horário do coletor.

## Evolução do schema

1. **Flyway** em `src/main/resources/db/migration`, com arquivos `V<n>__<descricao>.sql`. O Hibernate usa `ddl-auto=validate` e nunca cria nem altera tabelas.
2. **Migração aplicada não é editada.** Correção é uma nova versão. Nunca resetar nem recriar o banco compartilhado.
3. **Expandir e contrair:** adicionar a coluna como nula → preencher em lote → aplicar `NOT NULL` ou `CHECK` numa versão seguinte. Renomear é adicionar, copiar e remover em releases separadas.
4. `CREATE INDEX CONCURRENTLY` em tabelas grandes fica numa migração própria e sem transação (`executeInTransaction=false`).
5. Cada migração é testada contra PostgreSQL real a partir do schema anterior com dados, e não só do zero (BE-004 e BE-018).
6. Versões atuais: `V1__conta_catalogo_capturas_alertas.sql` cria conta, catálogo, ofertas, capturas, alertas e notificações (BE-004). `V2__execucao_do_coletor.sql` cria as tabelas do coletor e liga `price_snapshots.collector_run_id` às execuções (BE-004). `V3__busca_sem_acentos.sql` cria a extensão `unaccent` para a busca do catálogo (BE-013). `V4__indices_de_busca_e_retencao.sql` cria `pg_trgm`, a função `catalog_search_text` e os índices medidos na BE-018. `V8__manutencao_do_catalogo.sql` acrescenta os atributos obrigatórios por categoria e a evidência do anúncio (BE-029). Os dados de teste são um callback `afterMigrate` em `src/test/resources/db/fixtures`, fora das migrações versionadas e do JAR. `DatabaseMigrationsIT` verifica banco vazio, atualização da V1 até a última versão com dados, atualização da V3 para a V4 com os dados de teste preservados e índices válidos, backup e restauração com `pg_dump`/`pg_restore`, índices documentados iguais aos criados, carga repetida sem duplicar, recusa em produção e `clean` bloqueado. Procedimento de atualização e restauração: [OPERACAO_BANCO.md](OPERACAO_BANCO.md).

## Correspondência com o código

| Regra | Classe | Teste |
| --- | --- | --- |
| Atributos normalizados e identidade da variante sem o nome | `catalog/VariantAttributes`, `catalog/VariantIdentity` | `VariantIdentityTest` |
| GTIN com dígito verificador e 14 dígitos | `catalog/Gtin` | `GtinTest` |
| Chave do anúncio e vendedor tardio | `catalog/ListingKey` | `ListingKeyTest` |
| Moeda, URL HTTPS, frete, centavos e datas da observação | `catalog/Observation` | `ObservationTest` |
| Evidência do anúncio e divergência com a variante | `catalog/ListingEvidence` (BE-029) | `ListingEvidenceTest` |
| Manutenção administrativa e revisão de vínculos | `catalog/CatalogAdminService` (BE-029) | `CatalogAdminHttpTest` |
| Frescor e elegibilidade | `catalog/OfferEligibility` | `OfferEligibilityTest` |
| Ordem das capturas e desempate pelo `uuid` | `catalog/ObservationRank` | `ObservationRankTest` |
| Mapeamento JPA de `categories` | `catalog/Category`, `catalog/CategoryRepository` (BE-006) | `TransactionBoundariesTest` |
| Busca, detalhe, ofertas e categorias (leitura pública) | `catalog/ProductCatalogService`, `ProductSearchRepository`, `ProductOfferRepository` (BE-013, BE-014) | `ProductCatalogHttpTest` |
| Histórico por janela, oferta e loja registrada | `catalog/PriceHistoryRepository`, `PriceHistoryQuery` (BE-015) | `PriceHistoryHttpTest` |
| Menor preço elegível para alertas (B1) | `catalog/EligiblePriceReader` (BE-014) | `ProductCatalogHttpTest` |
| Ciclo do alerta | `alerts/AlertPolicy` (BE-011) | `AlertPolicyTest` |
| Tentativas do coletor | `capture/CollectorRetryPolicy` (BE-030) | `CollectorRetryPolicyTest` |
