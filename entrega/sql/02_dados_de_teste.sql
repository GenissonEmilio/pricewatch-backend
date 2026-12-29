-- ==========================================================================
-- PriceWatch | Projeto Integrador 2026/02 | IFS, Sistemas de Informação
-- 02_dados_de_teste.sql: dados fictícios para avaliar o sistema
--
-- Execute depois de 01_estrutura.sql, uma única vez:
--   psql -d pricewatch -v ON_ERROR_STOP=1 -f 02_dados_de_teste.sql
--
-- Pessoas, marcas, lojas e preços são inventados. As datas são calculadas a partir do
-- momento da carga, então os preços ficam válidos por 30 dias.
--
-- Contas para entrar no aplicativo (só para um banco local de avaliação):
--   ana@example.com     consumidora, com alertas e notificações
--   bruno@example.com   consumidor, para conferir o isolamento entre contas
--   admin@example.com   administrador do catálogo
-- Senha das três: PriceWatch-Teste-2026
-- Nunca carregue este arquivo em um banco acessível pela internet.
-- ==========================================================================

BEGIN;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM users) OR EXISTS (SELECT 1 FROM products) THEN
        RAISE EXCEPTION 'O banco já tem dados. Use um banco novo, criado com 01_estrutura.sql.';
    END IF;
END $$;

-- Contas. A coluna password_hash guarda PBKDF2-SHA256 com 600 mil iterações.
INSERT INTO users (id, name, email, password_hash, role, created_at, updated_at) VALUES
    ('10000000-0000-4000-8000-000001000001', 'Ana Souza', 'ana@example.com', '$pbkdf2-sha256$v1$600000$50a18cb277a058536c4da23a8d0dc1aa$a04b40caa0c1cc0b4e024ab0dd699a0fd00e455dfaad4adf26fc851c189e2bf5', 'consumer', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000001000002', 'Bruno Lima', 'bruno@example.com', '$pbkdf2-sha256$v1$600000$3333566323b67616c1a5e2ff1c07b335$b2b1b778a32ff3bd82752a2dac641fca5323fa5a72d6c525878a739a0ded2c16', 'consumer', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000001000003', 'Administração PriceWatch', 'admin@example.com', '$pbkdf2-sha256$v1$600000$312fa9123e34d96d7d368105e36116eb$3e58e8a0041082c69e8593dead9fd41b10b8b4788631e50f361fe5a8903e90ed', 'admin', now() - interval '100 days', now() - interval '100 days');

-- Categorias e os atributos que cada variante precisa informar.
INSERT INTO categories (id, name, required_attributes, created_at, updated_at) VALUES
    ('10000000-0000-4000-8000-000002000001', 'Celulares', '{storage,condition}', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000002000002', 'Notebooks', '{ram,storage,condition}', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000002000003', 'Áudio', '{condition}', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000002000004', 'Periféricos', '{condition}', now() - interval '100 days', now() - interval '100 days');

-- Marcas fictícias.
INSERT INTO brands (id, name, normalized_name, created_at) VALUES
    ('10000000-0000-4000-8000-000003000001', 'Alfa', 'alfa', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000003000002', 'Beta', 'beta', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000003000003', 'Sonora', 'sonora', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000003000004', 'Teclar', 'teclar', now() - interval '100 days');

-- Produtos. Cada variante é uma linha: 128 GB e 256 GB nunca se misturam na comparação.
-- equivalence_key é o SHA-256 de categoria, marca, modelo e atributos, igual ao calculado pela API.
INSERT INTO products (id, category_id, brand_id, name, model, variant_attributes, equivalence_key, status, created_at, updated_at) VALUES
    ('10000000-0000-4000-8000-000004000001', '10000000-0000-4000-8000-000002000001', '10000000-0000-4000-8000-000003000001', 'Celular Alfa A15 128 GB Preto', 'A15', '{"color": "Preto", "condition": "Novo", "storage": "128 GB"}', 
     '1a2d19919b719664761ba1970dd710bc2986edf98a52a02503d42574d8bc5a15', 'published', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000004000002', '10000000-0000-4000-8000-000002000001', '10000000-0000-4000-8000-000003000001', 'Celular Alfa A15 256 GB Preto', 'A15', '{"color": "Preto", "condition": "Novo", "storage": "256 GB"}', 
     'f0aefcc4635da70bf257a11ebc7699c06db8465360b5ecf246e74d7da57dfe7a', 'published', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000004000003', '10000000-0000-4000-8000-000002000001', '10000000-0000-4000-8000-000003000002', 'Celular Beta One 128 GB Azul', 'One', '{"color": "Azul", "condition": "Novo", "storage": "128 GB"}', 
     'c0db9ec970ee31aea55725cbb581b83650c4f28a9526a7ebfeb1aaab420838ed', 'published', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000004000004', '10000000-0000-4000-8000-000002000002', '10000000-0000-4000-8000-000003000002', 'Notebook Beta Book 14 16 GB 512 GB', 'Book 14', '{"condition": "Novo", "ram": "16 GB", "storage": "512 GB"}', 
     'fd39934482d47fbf8cbd7c4347f528795b357f8e5d6c230039f072443ae58eca', 'published', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000004000005', '10000000-0000-4000-8000-000002000003', '10000000-0000-4000-8000-000003000003', 'Fone de ouvido Sonora Bass Bluetooth', 'Bass', '{"color": "Preto", "condition": "Novo"}', 
     'b92d5388d32535fcd7ec6d3226dc8b046c316bf9ac9bbfd70af080dc57e1d56d', 'published', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000004000006', '10000000-0000-4000-8000-000002000003', '10000000-0000-4000-8000-000003000003', 'Caixa de som Sonora Mini', 'Mini', '{"color": "Vermelho", "condition": "Novo"}', 
     '3a13e9a821ecabc9f85a9c00b07bd79171ec6f6234393bae131f7446b68c5fc9', 'published', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000004000007', '10000000-0000-4000-8000-000002000004', '10000000-0000-4000-8000-000003000004', 'Teclado mecânico Teclar K2', 'K2', '{"condition": "Novo", "layout": "ABNT2"}', 
     '7dec200427d208a14b807d265622afa53db8c8158e0fbec5d207f7817b98bc26', 'published', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000004000008', '10000000-0000-4000-8000-000002000004', '10000000-0000-4000-8000-000003000004', 'Mouse sem fio Teclar M1', 'M1', '{"color": "Preto", "condition": "Novo"}', 
     '51e6521d9fbf5e98d065509e66cd40d2ee837005339f4a29bb669b6f6f68d494', 'draft', now() - interval '100 days', now() - interval '100 days');

-- Fonte dos preços: cada captura vale por 30 dias. A coleta automática fica desligada.
INSERT INTO sources (id, code, name, enabled, validity_seconds, allowed_hosts, created_at, updated_at) VALUES
    ('10000000-0000-4000-8000-000005000001', 'dados-de-teste', 'Dados de teste', false, 2592000, '{loja.example}', now() - interval '100 days', now() - interval '100 days');

-- Lojas fictícias.
INSERT INTO sellers (id, source_id, external_id, name, created_at, updated_at) VALUES
    ('10000000-0000-4000-8000-000006000001', '10000000-0000-4000-8000-000005000001', 'loja-1', 'Loja Aracaju', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000006000002', '10000000-0000-4000-8000-000005000001', 'loja-2', 'Loja Centro', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000006000003', '10000000-0000-4000-8000-000005000001', 'loja-3', 'Loja Online', now() - interval '100 days', now() - interval '100 days');

-- Ofertas. A última ainda aguarda revisão, por isso não aparece no aplicativo.
-- O produto 6 fica sem oferta, para mostrar a tela sem preço.
INSERT INTO offers (id, source_id, listing_external_id, seller_external_id, seller_id, product_id, mapping_status, 
                    mapping_reviewed_by, mapping_reviewed_at, created_at, updated_at) VALUES
    ('10000000-0000-4000-8000-000007000001', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-001', 'loja-1', '10000000-0000-4000-8000-000006000001', '10000000-0000-4000-8000-000004000001', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000002', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-002', 'loja-2', '10000000-0000-4000-8000-000006000002', '10000000-0000-4000-8000-000004000001', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000003', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-003', 'loja-3', '10000000-0000-4000-8000-000006000003', '10000000-0000-4000-8000-000004000001', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000004', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-004', 'loja-1', '10000000-0000-4000-8000-000006000001', '10000000-0000-4000-8000-000004000002', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000005', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-005', 'loja-3', '10000000-0000-4000-8000-000006000003', '10000000-0000-4000-8000-000004000002', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000006', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-006', 'loja-2', '10000000-0000-4000-8000-000006000002', '10000000-0000-4000-8000-000004000003', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000007', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-007', 'loja-3', '10000000-0000-4000-8000-000006000003', '10000000-0000-4000-8000-000004000003', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000008', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-008', 'loja-1', '10000000-0000-4000-8000-000006000001', '10000000-0000-4000-8000-000004000004', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000009', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-009', 'loja-2', '10000000-0000-4000-8000-000006000002', '10000000-0000-4000-8000-000004000004', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000010', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-010', 'loja-2', '10000000-0000-4000-8000-000006000002', '10000000-0000-4000-8000-000004000005', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000011', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-011', 'loja-3', '10000000-0000-4000-8000-000006000003', '10000000-0000-4000-8000-000004000005', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000012', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-012', 'loja-1', '10000000-0000-4000-8000-000006000001', '10000000-0000-4000-8000-000004000007', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000013', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-013', 'loja-3', '10000000-0000-4000-8000-000006000003', '10000000-0000-4000-8000-000004000007', 'approved', '10000000-0000-4000-8000-000001000003', now() - interval '100 days', now() - interval '100 days', now() - interval '100 days'),
    ('10000000-0000-4000-8000-000007000014', '10000000-0000-4000-8000-000005000001', 'ANUNCIO-014', 'loja-3', '10000000-0000-4000-8000-000006000003', NULL, 'pending_review', NULL, NULL, now() - interval '100 days', now() - interval '100 days');

-- Auditoria: quem aprovou cada vínculo entre anúncio e produto.
INSERT INTO offer_mapping_events (offer_id, from_status, to_status, to_product_id, actor_user_id, reason, created_at)
SELECT id, 'pending_review', 'approved', product_id, mapping_reviewed_by, 'Modelo e atributos conferidos', mapping_reviewed_at
FROM offers
WHERE mapping_status = 'approved';

-- Treze coletas semanais, da mais antiga para a mais recente.
INSERT INTO collector_runs (id, source_id, fencing_token, started_at, finished_at, status,
                            pages_fetched, items_seen, items_accepted, items_pending_mapping)
SELECT ('10000000-0000-4000-8000-000010' || lpad(semana::text, 6, '0'))::uuid,
       '10000000-0000-4000-8000-000005000001', semana,
       now() - make_interval(days => (13 - semana) * 7, hours => 1),
       now() - make_interval(days => (13 - semana) * 7, mins => 59),
       'succeeded', 1, 14, 13, 1
FROM generate_series(1, 13) AS semana;

-- Histórico: 13 preços por oferta, em centavos, um por coleta. Casos especiais no preço mais recente:
-- a oferta 5 está sem estoque e a oferta 7 está em dólar, então nenhuma das duas entra na comparação.
INSERT INTO price_snapshots (offer_id, product_id, source_id, seller_id, seller_name, price_cents, currency,
                             shipping_status, shipping_amount_cents, shipping_delivery_scope, availability,
                             source_url, observed_at, observed_at_basis, fetched_at, valid_until, origin,
                             collector_run_id, idempotency_key, content_digest, recorded_at)
SELECT o.id, o.product_id, o.source_id, o.seller_id, s.name, preco.centavos, v.moeda,
       CASE WHEN v.frete IS NULL THEN 'unknown' ELSE 'quoted' END, v.frete,
       CASE WHEN v.frete IS NULL THEN NULL ELSE 'Brasil' END,
       CASE WHEN preco.semana = 13 THEN v.disponibilidade ELSE 'in_stock' END,
       'https://loja.example/' || lower(o.listing_external_id), r.started_at, 'fetched', r.started_at,
       r.started_at + make_interval(secs => f.validity_seconds), 'collector', r.id,
       'teste-' || o.listing_external_id || '-' || preco.semana,
       encode(sha256(convert_to(o.listing_external_id || '-' || preco.semana, 'UTF8')), 'hex'), r.finished_at
FROM (VALUES
    ('ANUNCIO-001', 'BRL', 'in_stock', 0,
     ARRAY[207990, 202990, 205990, 196990, 198990, 193990, 187990, 189990, 181990, 182990, 179990, 179990, 174900]),
    ('ANUNCIO-002', 'BRL', 'in_stock', 1990,
     ARRAY[203990, 206990, 198990, 200990, 199990, 195990, 195990, 191990, 193990, 192990, 190990, 194990, 184900]),
    ('ANUNCIO-003', 'BRL', 'in_stock', NULL::integer,
     ARRAY[198990, 201990, 199990, 196990, 197990, 196990, 197990, 197990, 199990, 198990, 195990, 195990, 189900]),
    ('ANUNCIO-004', 'BRL', 'in_stock', 0,
     ARRAY[251990, 250990, 250990, 246990, 247990, 248990, 251990, 251990, 245990, 246990, 246990, 246990, 239900]),
    ('ANUNCIO-005', 'BRL', 'out_of_stock', NULL::integer,
     ARRAY[246990, 245990, 245990, 242990, 242990, 241990, 245990, 241990, 240990, 241990, 240990, 241990, 234900]),
    ('ANUNCIO-006', 'BRL', 'in_stock', NULL::integer,
     ARRAY[157990, 155990, 155990, 155990, 153990, 158990, 155990, 156990, 153990, 153990, 157990, 155990, 149900]),
    ('ANUNCIO-007', 'USD', 'in_stock', NULL::integer,
     ARRAY[30000, 30000, 30000, 30000, 30000, 30000, 30000, 30000, 30000, 30000, 30000, 30000, 30000]),
    ('ANUNCIO-008', 'BRL', 'in_stock', 2500,
     ARRAY[430990, 417990, 424990, 432990, 427990, 420990, 416990, 410990, 414990, 412990, 408990, 408990, 399900]),
    ('ANUNCIO-009', 'BRL', 'in_stock', 0,
     ARRAY[423990, 423990, 426990, 420990, 423990, 423990, 421990, 424990, 422990, 422990, 418990, 415990, 404900]),
    ('ANUNCIO-010', 'BRL', 'in_stock', NULL::integer,
     ARRAY[24990, 24990, 23990, 22990, 21990, 22990, 21990, 20990, 19990, 18990, 19990, 18990, 17990]),
    ('ANUNCIO-011', 'BRL', 'in_stock', 990,
     ARRAY[23990, 22990, 22990, 22990, 21990, 21990, 21990, 21990, 20990, 20990, 20990, 20990, 19990]),
    ('ANUNCIO-012', 'BRL', 'in_stock', NULL::integer,
     ARRAY[32990, 32990, 31990, 31990, 31990, 31990, 30990, 30990, 30990, 29990, 30990, 30990, 28990]),
    ('ANUNCIO-013', 'BRL', 'in_stock', 1500,
     ARRAY[32990, 30990, 31990, 31990, 31990, 31990, 31990, 30990, 31990, 30990, 31990, 31990, 29990])
) AS v (anuncio, moeda, disponibilidade, frete, precos)
JOIN offers o ON o.listing_external_id = v.anuncio
JOIN sellers s ON s.id = o.seller_id
JOIN sources f ON f.id = o.source_id
CROSS JOIN LATERAL unnest(v.precos) WITH ORDINALITY AS preco (centavos, semana)
JOIN collector_runs r ON r.fencing_token = preco.semana;

-- Cada oferta aponta para a sua captura mais recente.
UPDATE offers o
SET latest_snapshot_id = (
    SELECT p.id FROM price_snapshots p
    WHERE p.offer_id = o.id
    ORDER BY p.observed_at DESC, p.fetched_at DESC, p.id DESC
    LIMIT 1
)
WHERE o.product_id IS NOT NULL;

-- Alertas: dois já dispararam, um espera a queda de preço, um está pausado e um é de outra pessoa.
INSERT INTO alerts (id, user_id, product_id, target_price_cents, status, armed, last_triggered_at, created_at, updated_at) VALUES
    ('10000000-0000-4000-8000-000009000001', '10000000-0000-4000-8000-000001000001', '10000000-0000-4000-8000-000004000001', 176000, 'active', false, now() - interval '1 hour', now() - interval '30 days', now() - interval '1 hour'),
    ('10000000-0000-4000-8000-000009000002', '10000000-0000-4000-8000-000001000001', '10000000-0000-4000-8000-000004000005', 18000, 'active', false, now() - interval '1 hour', now() - interval '30 days', now() - interval '1 hour'),
    ('10000000-0000-4000-8000-000009000003', '10000000-0000-4000-8000-000001000001', '10000000-0000-4000-8000-000004000004', 380000, 'active', true, NULL, now() - interval '30 days', now() - interval '1 hour'),
    ('10000000-0000-4000-8000-000009000004', '10000000-0000-4000-8000-000001000001', '10000000-0000-4000-8000-000004000007', 25000, 'paused', true, NULL, now() - interval '30 days', now() - interval '1 hour'),
    ('10000000-0000-4000-8000-000009000005', '10000000-0000-4000-8000-000001000002', '10000000-0000-4000-8000-000004000003', 140000, 'active', true, NULL, now() - interval '30 days', now() - interval '1 hour');

-- Notificações dos dois alertas que dispararam. A do fone já foi lida.
INSERT INTO notifications (user_id, type, alert_id, product_id, offer_id, trigger_snapshot_id, price_cents,
                           target_price_cents, currency, observed_at, created_at, read_at)
SELECT a.user_id, 'price_target_reached', a.id, a.product_id, o.id, p.id, p.price_cents, a.target_price_cents,
       p.currency, p.observed_at, a.last_triggered_at,
       CASE WHEN a.id = '10000000-0000-4000-8000-000009000002' THEN now() END
FROM alerts a
JOIN LATERAL (
    SELECT o.id, o.latest_snapshot_id
    FROM offers o JOIN price_snapshots s ON s.id = o.latest_snapshot_id
    WHERE o.product_id = a.product_id AND s.currency = 'BRL' AND s.availability = 'in_stock'
    ORDER BY s.price_cents, o.id
    LIMIT 1
) o ON true
JOIN price_snapshots p ON p.id = o.latest_snapshot_id
WHERE a.last_triggered_at IS NOT NULL;

COMMIT;

-- Resumo da carga.
SELECT (SELECT count(*) FROM users) AS contas, (SELECT count(*) FROM products) AS produtos,
       (SELECT count(*) FROM offers) AS ofertas, (SELECT count(*) FROM price_snapshots) AS capturas,
       (SELECT count(*) FROM alerts) AS alertas, (SELECT count(*) FROM notifications) AS notificacoes;
