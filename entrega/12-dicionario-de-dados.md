# 12. Dicionário de dados

Descreve as 20 tabelas e as 183 colunas do banco. O conteúdo foi extraído do banco criado por [`01_estrutura.sql`](sql/01_estrutura.sql), que também guarda essas descrições em `COMMENT ON`.

**Como ler**

- **Tipo:** inclui o tamanho máximo, quando existe.
- **Nulo:** diz se a coluna aceita ficar vazia.
- **Chave:** PK é chave primária, FK é chave estrangeira e UK é valor único.
- **Valores aceitos:** domínio garantido pelo banco.

Valores em dinheiro são inteiros em centavos: R$ 10,50 é gravado como 1050. Datas usam `timestamptz`, que guarda o instante exato.

## Tabelas

| Tabela | Finalidade |
| --- | --- |
| [`users`](#users) | Contas de quem usa o aplicativo e de quem administra o catálogo. |
| [`auth_sessions`](#auth_sessions) | Sessões abertas: cada login cria uma. |
| [`refresh_tokens`](#refresh_tokens) | Histórico dos tokens que renovam cada sessão. |
| [`categories`](#categories) | Categorias de produtos. |
| [`brands`](#brands) | Marcas dos produtos. |
| [`products`](#products) | Produtos monitorados. Cada linha é uma variante exata, como um modelo de 128 GB preto. |
| [`sources`](#sources) | Fontes externas de onde vêm os preços. |
| [`sellers`](#sellers) | Lojas ou vendedores que anunciam em uma fonte. |
| [`offers`](#offers) | Anúncios: a ligação entre uma loja e um produto. |
| [`offer_mapping_events`](#offer_mapping_events) | Auditoria das decisões de vínculo entre anúncio e produto. |
| [`price_snapshots`](#price_snapshots) | Histórico de preços. Cada linha é um preço observado e não é alterada depois. |
| [`alerts`](#alerts) | Alertas de preço criados pelos usuários. |
| [`notifications`](#notifications) | Avisos de que um produto chegou ao preço desejado. |
| [`push_devices`](#push_devices) | Celulares autorizados a receber avisos. |
| [`push_outbox`](#push_outbox) | Fila de avisos a enviar para os celulares. |
| [`collector_runs`](#collector_runs) | Execuções da coleta automática de preços. |
| [`collector_pages`](#collector_pages) | Páginas recebidas em cada execução, guardadas para retomar após uma falha. |
| [`collector_leases`](#collector_leases) | Controle para que só um processo por vez colete cada fonte. |
| [`collector_checkpoints`](#collector_checkpoints) | Ponto em que a coleta de cada fonte parou. |
| [`collector_item_issues`](#collector_item_issues) | Anúncios que a coleta não pôde aproveitar. |

## users

Contas de quem usa o aplicativo e de quem administra o catálogo.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador da conta. |
| `name` | varchar(120) | Não | - | - | - | Nome informado no cadastro. |
| `email` | varchar(254) | Não | - | UK | `email = lower(btrim((email)))` | E-mail de acesso, sempre em minúsculas e sem espaços nas pontas. |
| `password_hash` | text | Não | - | - | - | Resumo da senha (PBKDF2-SHA256 com sal). A senha original nunca é guardada. |
| `role` | text | Não | - | - | um de: consumer, admin | Perfil da conta: consumer (consumidor) ou admin (administrador). |
| `created_at` | timestamptz | Não | - | - | - | Data do cadastro. |
| `updated_at` | timestamptz | Não | - | - | - | Data da última alteração. |

## auth_sessions

Sessões abertas: cada login cria uma.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador da sessão. |
| `user_id` | uuid | Não | - | FK de `users` | - | Dono da sessão. |
| `created_at` | timestamptz | Não | - | - | - | Data do login. |
| `expires_at` | timestamptz | Não | - | - | - | Fim da sessão, 30 dias após o login. |
| `revoked_at` | timestamptz | Sim | - | - | - | Data do encerramento antecipado. Vazio enquanto a sessão vale. |
| `revoke_reason` | text | Sim | - | - | um de: logout, reuse_detected, admin | Motivo do encerramento: saída, reuso de token detectado ou ação administrativa. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- `expires_at > created_at`
- `(revoked_at IS NULL) = (revoke_reason IS NULL)`

## refresh_tokens

Histórico dos tokens que renovam cada sessão.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador do token. |
| `session_id` | uuid | Não | - | FK de `auth_sessions` | - | Sessão que o token renova. |
| `token_digest` | char(64) | Não | - | UK | `token_digest ~ '^[0-9a-f]{64}$'` | Resumo SHA-256 do token. O valor original nunca é guardado. |
| `issued_at` | timestamptz | Não | - | - | - | Data da emissão. |
| `consumed_at` | timestamptz | Sim | - | - | - | Data do uso. Vazio no token atual da sessão. |
| `replaced_by_id` | uuid | Sim | - | FK de `refresh_tokens` | - | Token emitido no lugar deste. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- Índice único: `(session_id) WHERE (consumed_at IS NULL)`.

## categories

Categorias de produtos.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador da categoria. |
| `name` | varchar(120) | Não | - | - | `btrim((name)) <> ''` | Nome exibido. Não se repete, mesmo com maiúsculas diferentes. |
| `created_at` | timestamptz | Não | - | - | - | Data do cadastro. |
| `updated_at` | timestamptz | Não | - | - | - | Data da última alteração. |
| `required_attributes` | text[] | Não | `'{}'[]` | - | - | Atributos obrigatórios das variantes, como armazenamento e condição. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- Índice único: `(lower((name)))`.

## brands

Marcas dos produtos.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador da marca. |
| `name` | varchar(120) | Não | - | - | - | Nome exibido. |
| `normalized_name` | varchar(120) | Não | - | UK | - | Nome em minúsculas e sem espaços repetidos, usado para evitar marcas duplicadas. |
| `created_at` | timestamptz | Não | - | - | - | Data do cadastro. |

## products

Produtos monitorados. Cada linha é uma variante exata, como um modelo de 128 GB preto.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador do produto. |
| `category_id` | uuid | Não | - | FK de `categories` | - | Categoria do produto. |
| `brand_id` | uuid | Sim | - | FK de `brands` | - | Marca do produto. Vazio quando é desconhecida. |
| `name` | varchar(240) | Não | - | - | `btrim((name)) <> ''` | Nome exibido e usado na busca. |
| `model` | varchar(160) | Sim | - | - | - | Modelo do fabricante. |
| `variant_attributes` | jsonb | Não | `'{}'` | - | sempre object | Atributos que diferenciam a variante, em JSON: cor, armazenamento, condição. |
| `equivalence_key` | char(64) | Não | - | UK | `equivalence_key ~ '^[0-9a-f]{64}$'` | Identidade da variante: SHA-256 de categoria, marca, modelo e atributos. |
| `gtin` | char(14) | Sim | - | - | `gtin ~ '^[0-9]{14}$'` | Código de barras com 14 dígitos. |
| `image_url` | varchar(2048) | Sim | - | - | `(image_url) LIKE 'https://%'` | Endereço HTTPS da imagem. |
| `status` | text | Não | - | - | um de: draft, published, retired | Situação: draft (rascunho), published (visível no app) ou retired (retirado). |
| `created_at` | timestamptz | Não | - | - | - | Data do cadastro. |
| `updated_at` | timestamptz | Não | - | - | - | Data da última alteração. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- Índice único: `(gtin) WHERE (gtin IS NOT NULL)`.

## sources

Fontes externas de onde vêm os preços.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador da fonte. |
| `code` | varchar(64) | Não | - | UK | `code ~ '^[a-z][a-z0-9_-]{0,63}$'` | Código curto da fonte, usado na configuração do coletor. |
| `name` | varchar(160) | Não | - | - | - | Nome exibido como origem do preço. |
| `enabled` | boolean | Não | `false` | - | - | Indica se a coleta automática está ligada. |
| `validity_seconds` | integer | Não | - | - | `validity_seconds > 0` | Por quantos segundos um preço da fonte é considerado atual. |
| `allowed_hosts` | text[] | Não | `'{}'[]` | - | - | Domínios de internet aceitos para a fonte. |
| `created_at` | timestamptz | Não | - | - | - | Data do cadastro. |
| `updated_at` | timestamptz | Não | - | - | - | Data da última alteração. |

## sellers

Lojas ou vendedores que anunciam em uma fonte.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador da loja. |
| `source_id` | uuid | Não | - | FK de `sources` | - | Fonte em que a loja anuncia. |
| `external_id` | varchar(255) | Sim | - | - | `btrim((external_id)) <> ''` | Identificador da loja na fonte. Vazio quando a fonte não informa. |
| `name` | varchar(160) | Não | - | - | - | Nome da loja. |
| `created_at` | timestamptz | Não | - | - | - | Data do cadastro. |
| `updated_at` | timestamptz | Não | - | - | - | Data da última alteração. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- Índice único: `(source_id, external_id) WHERE (external_id IS NOT NULL)`.

## offers

Anúncios: a ligação entre uma loja e um produto.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador da oferta. |
| `source_id` | uuid | Não | - | FK de `sources` | - | Fonte do anúncio. |
| `listing_external_id` | varchar(255) | Não | - | - | `btrim((listing_external_id)) <> ''` | Identificador do anúncio na fonte. |
| `seller_external_id` | varchar(255) | Não | `''` | - | - | Identificador da loja na fonte. Texto vazio quando não é informado. |
| `seller_id` | uuid | Não | - | FK de `sellers` | - | Loja que anuncia. |
| `product_id` | uuid | Sim | - | FK de `products` | - | Produto correspondente. Vazio enquanto o vínculo não foi definido. |
| `mapping_status` | text | Não | - | - | um de: pending_review, approved, rejected | Situação do vínculo com o produto: pending_review, approved ou rejected. |
| `mapping_reviewed_by` | uuid | Sim | - | FK de `users` | - | Administrador que revisou o vínculo. |
| `mapping_reviewed_at` | timestamptz | Sim | - | - | - | Data da revisão. |
| `latest_snapshot_id` | uuid | Sim | - | FK de `price_snapshots` | - | Captura de preço mais recente desta oferta. |
| `created_at` | timestamptz | Não | - | - | - | Data do cadastro. |
| `updated_at` | timestamptz | Não | - | - | - | Data da última alteração. |
| `listing_gtin` | char(14) | Sim | - | - | `listing_gtin ~ '^[0-9]{14}$'` | Código de barras informado no anúncio. |
| `listing_model` | varchar(160) | Sim | - | - | - | Modelo informado no anúncio. |
| `listing_attributes` | jsonb | Não | `'{}'` | - | sempre object | Atributos informados no anúncio, em JSON. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- `(mapping_status <> 'approved') OR (product_id IS NOT NULL)`
- Combinação única: `source_id`, `listing_external_id`, `seller_external_id`.

## offer_mapping_events

Auditoria das decisões de vínculo entre anúncio e produto.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador do evento. |
| `offer_id` | uuid | Não | - | FK de `offers` | - | Oferta revisada. |
| `from_status` | text | Sim | - | - | um de: pending_review, approved, rejected | Situação anterior. Vazio no primeiro registro. |
| `to_status` | text | Não | - | - | um de: pending_review, approved, rejected | Nova situação. |
| `from_product_id` | uuid | Sim | - | FK de `products` | - | Produto anterior. |
| `to_product_id` | uuid | Sim | - | FK de `products` | - | Novo produto. |
| `actor_user_id` | uuid | Sim | - | FK de `users` | - | Quem decidiu. Vazio quando foi o coletor. |
| `reason` | varchar(240) | Não | - | - | - | Motivo da decisão. |
| `created_at` | timestamptz | Não | - | - | - | Data da decisão. |

## price_snapshots

Histórico de preços. Cada linha é um preço observado e não é alterada depois.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador da captura. |
| `offer_id` | uuid | Não | - | FK de `offers` | - | Oferta observada. |
| `product_id` | uuid | Sim | - | FK de `products` | - | Produto vinculado à oferta no momento da captura. |
| `source_id` | uuid | Não | - | FK de `sources` | - | Fonte do preço. |
| `seller_id` | uuid | Não | - | FK de `sellers` | - | Loja no momento da captura. |
| `seller_name` | varchar(160) | Não | - | - | - | Nome da loja no momento da captura. |
| `price_cents` | integer | Sim | - | - | `price_cents > 0` | Preço em centavos. Vazio quando a loja não informou preço. |
| `currency` | char(3) | Sim | - | - | `currency ~ '^[A-Z]{3}$'` | Moeda, com três letras. Só BRL entra na comparação. |
| `shipping_status` | text | Não | - | - | um de: unknown, quoted | Frete: quoted (informado) ou unknown (desconhecido). |
| `shipping_amount_cents` | integer | Sim | - | - | `shipping_amount_cents >= 0` | Valor do frete em centavos. |
| `shipping_delivery_scope` | varchar(240) | Sim | - | - | - | Região em que o frete vale. |
| `availability` | text | Não | - | - | um de: in_stock, out_of_stock, unknown | Disponibilidade: in_stock, out_of_stock ou unknown. |
| `source_url` | varchar(2048) | Não | - | - | `(source_url) LIKE 'https://%'` | Endereço HTTPS do anúncio. |
| `observed_at` | timestamptz | Não | - | - | - | Momento em que o preço valia na fonte. |
| `observed_at_basis` | text | Não | - | - | um de: provider, fetched | Origem dessa data: provider (fonte) ou fetched (hora da consulta). |
| `fetched_at` | timestamptz | Não | - | - | - | Momento em que o sistema consultou a fonte. |
| `valid_until` | timestamptz | Não | - | - | - | Até quando o preço é considerado atual. |
| `origin` | text | Não | - | - | um de: collector, admin | Quem gravou: collector (coletor) ou admin (administrador). |
| `collector_run_id` | uuid | Sim | - | FK de `collector_runs` | - | Execução que gravou a captura. |
| `admin_user_id` | uuid | Sim | - | FK de `users` | - | Administrador que gravou a captura. |
| `admin_reason` | varchar(240) | Sim | - | - | - | Motivo do registro manual. |
| `idempotency_key` | varchar(255) | Não | - | - | - | Chave que impede gravar duas vezes a mesma captura. |
| `content_digest` | char(64) | Não | - | - | - | Resumo SHA-256 dos dados, usado para comparar repetições. |
| `provider_observation_id` | varchar(255) | Sim | - | - | - | Identificador da observação na fonte. |
| `recorded_at` | timestamptz | Não | `now()` | - | - | Data da gravação no banco. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- `((price_cents IS NULL) AND (shipping_status = 'unknown')) OR ((price_cents IS NOT NULL) AND (currency IS NOT NULL))`
- `(shipping_status = 'quoted') = ((shipping_amount_cents IS NOT NULL) AND (shipping_delivery_scope IS NOT NULL))`
- `((price_cents)::bigint + COALESCE(shipping_amount_cents, 0)) <= 2147483647`
- `observed_at <= fetched_at`
- `(observed_at_basis <> 'fetched') OR (observed_at = fetched_at)`
- `valid_until > observed_at`
- `((origin = 'collector') AND (admin_user_id IS NULL) AND (admin_reason IS NULL)) OR ((origin = 'admin') AND (admin_reason IS NOT NULL) AND (collector_run_id IS NULL))`
- Combinação única: `offer_id`, `origin`, `idempotency_key`.
- Índice único: `(source_id, provider_observation_id) WHERE (provider_observation_id IS NOT NULL)`.

## alerts

Alertas de preço criados pelos usuários.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador do alerta. |
| `user_id` | uuid | Não | - | FK de `users` | - | Dono do alerta. |
| `product_id` | uuid | Não | - | FK de `products` | - | Produto monitorado. |
| `target_price_cents` | integer | Não | - | - | `(target_price_cents >= 1) AND (target_price_cents <= 2147483647)` | Preço desejado, em centavos. |
| `status` | text | Não | - | - | um de: active, paused | Situação: active (ativo) ou paused (pausado). |
| `armed` | boolean | Não | - | - | - | Indica se o alerta está pronto para disparar. |
| `last_triggered_at` | timestamptz | Sim | - | - | - | Data do último disparo. |
| `deleted_at` | timestamptz | Sim | - | - | - | Data da exclusão. O registro é mantido por causa das notificações já enviadas. |
| `created_at` | timestamptz | Não | - | - | - | Data da criação. |
| `updated_at` | timestamptz | Não | - | - | - | Data da última alteração. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- Índice único: `(user_id, product_id) WHERE (deleted_at IS NULL)`.

## notifications

Avisos de que um produto chegou ao preço desejado.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador da notificação. |
| `user_id` | uuid | Não | - | FK de `users` | - | Quem recebe. |
| `type` | text | Não | - | - | sempre price_target_reached | Tipo do aviso. Hoje só existe price_target_reached (preço desejado atingido). |
| `alert_id` | uuid | Não | - | FK de `alerts` | - | Alerta que disparou. |
| `product_id` | uuid | Não | - | FK de `products` | - | Produto do aviso. |
| `offer_id` | uuid | Não | - | FK de `offers` | - | Oferta com o menor preço no momento. |
| `trigger_snapshot_id` | uuid | Não | - | FK de `price_snapshots` | - | Captura que causou o disparo. |
| `price_cents` | integer | Não | - | - | `price_cents > 0` | Preço encontrado, em centavos. |
| `target_price_cents` | integer | Não | - | - | `target_price_cents > 0` | Preço desejado no momento do disparo, em centavos. |
| `currency` | char(3) | Não | - | - | sempre BRL | Moeda do preço. Sempre BRL. |
| `observed_at` | timestamptz | Não | - | - | - | Data em que o preço foi observado. |
| `created_at` | timestamptz | Não | - | - | - | Data da notificação. |
| `read_at` | timestamptz | Sim | - | - | - | Data da leitura. Vazio enquanto não foi lida. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- Combinação única: `alert_id`, `trigger_snapshot_id`.

## push_devices

Celulares autorizados a receber avisos.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador do dispositivo. |
| `session_id` | uuid | Não | - | FK de `auth_sessions` | - | Sessão em que o celular foi registrado. |
| `expo_token` | varchar(255) | Sim | - | UK | `expo_token ~ '^ExponentPushToken\[[A-Za-z0-9_-]+\]$'` | Endereço de entrega do aviso no serviço Expo. Vazio após encerrar a sessão. |
| `platform` | text | Não | - | - | um de: android, ios | Sistema do celular: android ou ios. |

## push_outbox

Fila de avisos a enviar para os celulares.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador do envio. |
| `notification_id` | uuid | Não | - | FK de `notifications` | - | Notificação a enviar. |
| `device_id` | uuid | Não | - | FK de `push_devices` | - | Celular de destino. |
| `session_id` | uuid | Não | - | FK de `auth_sessions` | - | Sessão do celular quando o envio foi criado. |
| `state` | text | Não | `'pending'` | - | um de: pending, accepted, handed_off, failed, cancelled | Situação do envio: pending, accepted, handed_off, failed ou cancelled. |
| `available_at` | timestamptz | Não | `statement_timestamp()` | - | - | Momento a partir do qual o envio pode ser feito. |
| `claim_id` | uuid | Sim | - | - | - | Marca do processo que está enviando. |
| `send_attempts` | integer | Não | `0` | - | `send_attempts >= 0` | Quantidade de tentativas de envio. |
| `receipt_attempts` | integer | Não | `0` | - | `receipt_attempts >= 0` | Quantidade de consultas ao comprovante de entrega. |
| `ticket_id` | varchar(255) | Sim | - | - | - | Comprovante devolvido pelo serviço Expo. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- `(state <> 'accepted') OR (ticket_id IS NOT NULL)`
- Combinação única: `notification_id`, `device_id`.

## collector_runs

Execuções da coleta automática de preços.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador da execução. |
| `source_id` | uuid | Não | - | FK de `sources` | - | Fonte consultada. |
| `fencing_token` | bigint | Não | - | - | - | Número da posse da fonte nesta execução. Impede que um processo antigo grave dados. |
| `started_at` | timestamptz | Não | - | - | - | Início da execução. |
| `finished_at` | timestamptz | Sim | - | - | - | Fim da execução. Vazio enquanto está em andamento. |
| `status` | text | Não | - | - | um de: running, succeeded, failed, suspended, abandoned | Resultado: running, succeeded, failed, suspended ou abandoned. |
| `failure_category` | text | Sim | - | - | um de: transient, permanent, access_denied, invalid_response | Tipo de falha, quando houve. |
| `pages_fetched` | integer | Não | `0` | - | `pages_fetched >= 0` | Quantidade de páginas lidas. |
| `items_seen` | integer | Não | `0` | - | `items_seen >= 0` | Quantidade de anúncios recebidos. |
| `items_accepted` | integer | Não | `0` | - | `items_accepted >= 0` | Quantidade de preços gravados. |
| `items_pending_mapping` | integer | Não | `0` | - | `items_pending_mapping >= 0` | Quantidade de anúncios que aguardam revisão do vínculo. |
| `items_invalid` | integer | Não | `0` | - | `items_invalid >= 0` | Quantidade de anúncios recusados por dados inválidos. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- `finished_at >= started_at`
- `(status = 'running') = (finished_at IS NULL)`

## collector_pages

Páginas recebidas em cada execução, guardadas para retomar após uma falha.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador da página. |
| `run_id` | uuid | Não | - | FK de `collector_runs` | - | Execução que leu a página. |
| `page_number` | integer | Não | - | - | `page_number >= 1` | Número da página na execução. |
| `cursor_in` | text | Sim | - | - | - | Posição usada para pedir a página. |
| `cursor_out` | text | Sim | - | - | - | Posição da próxima página. |
| `fetched_at` | timestamptz | Não | - | - | - | Data da leitura. |
| `item_count` | integer | Não | - | - | `item_count >= 0` | Quantidade de itens da página. |
| `content_digest` | char(64) | Não | - | - | - | Resumo SHA-256 do conteúdo. |
| `status` | text | Não | - | - | um de: pending, processed | Situação: pending (a processar) ou processed (processada). |
| `normalized_items` | jsonb | Sim | - | - | sempre array | Itens já padronizados, em JSON, enquanto a página está pendente. |
| `items_processed` | integer | Não | `0` | - | - | Quantidade de itens já processados. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- `(items_processed >= 0) AND (items_processed <= item_count)`
- `(normalized_items IS NULL) OR ((status = 'pending') AND (jsonb_array_lengthnormalized_items = item_count))`
- Combinação única: `run_id`, `page_number`.

## collector_leases

Controle para que só um processo por vez colete cada fonte.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `source_id` | uuid | Não | - | PK, FK de `sources` | - | Fonte controlada. |
| `owner_id` | uuid | Não | - | - | - | Processo que tem a posse. |
| `fencing_token` | bigint | Não | - | - | `fencing_token > 0` | Número da posse, que cresce a cada troca. |
| `acquired_at` | timestamptz | Não | - | - | - | Início da posse. |
| `heartbeat_at` | timestamptz | Não | - | - | - | Último sinal do processo. |
| `expires_at` | timestamptz | Não | - | - | - | Fim da posse, se não for renovada. |
| `next_attempt_at` | timestamptz | Não | `'-infinity'` | - | - | Próxima coleta permitida. |
| `suspended_at` | timestamptz | Sim | - | - | - | Data da suspensão por erro de acesso. |
| `pending_page_id` | uuid | Sim | - | FK de `collector_pages` | - | Página que falta terminar. |

**Regras que envolvem mais de uma coluna ou só parte dos registros**

- `expires_at > acquired_at`

## collector_checkpoints

Ponto em que a coleta de cada fonte parou.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `source_id` | uuid | Não | - | PK, FK de `sources` | - | Fonte. |
| `cursor` | text | Sim | - | - | - | Posição para continuar a leitura. |
| `run_id` | uuid | Sim | - | FK de `collector_runs` | - | Execução que gravou a posição. |
| `updated_at` | timestamptz | Não | - | - | - | Data da gravação. |

## collector_item_issues

Anúncios que a coleta não pôde aproveitar.

| Coluna | Tipo | Nulo | Padrão | Chave | Valores aceitos | Descrição |
| --- | --- | :---: | --- | --- | --- | --- |
| `id` | uuid | Não | `gen_random_uuid()` | PK | - | Identificador da ocorrência. |
| `run_id` | uuid | Não | - | FK de `collector_runs` | - | Execução em que ocorreu. |
| `page_id` | uuid | Não | - | FK de `collector_pages` | - | Página em que ocorreu. |
| `listing_external_id` | varchar(255) | Sim | - | - | - | Identificador do anúncio na fonte. |
| `category` | text | Não | - | - | um de: pending_mapping, invalid_observation | Tipo: pending_mapping (falta revisar o vínculo) ou invalid_observation (dados inválidos). |
| `field_errors` | jsonb | Sim | - | - | - | Campos com erro, em JSON. |
| `created_at` | timestamptz | Não | - | - | - | Data da ocorrência. |
