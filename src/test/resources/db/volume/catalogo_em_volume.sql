-- Catálogo sintético em volume para analisar planos de consulta (BE-018). Só para testes e bancos descartáveis.
-- 40 categorias, 100 marcas, 20 mil variantes, 4 fontes, 2 mil lojas, 80 mil ofertas e 6 capturas por oferta
-- (uma a cada 15 dias, 480 mil, cobrindo a janela de 90 dias). Validade de 6 h: parte das últimas capturas está fresca, parte vencida.
SELECT setseed(0.42);

CREATE TEMP TABLE volume_categories AS SELECT gen_random_uuid() AS id, i FROM generate_series(1, 40) AS i;
INSERT INTO categories (id, name, created_at, updated_at)
SELECT id, 'Categoria ' || i, now(), now() FROM volume_categories;

CREATE TEMP TABLE volume_brands AS SELECT gen_random_uuid() AS id, i FROM generate_series(1, 100) AS i;
INSERT INTO brands (id, name, normalized_name, created_at)
SELECT id, 'Marca ' || i, 'marca ' || i, now() FROM volume_brands;

CREATE TEMP TABLE volume_products AS SELECT gen_random_uuid() AS id, i FROM generate_series(1, 20000) AS i;
INSERT INTO products (id, category_id, brand_id, name, model, variant_attributes, equivalence_key, status,
                      created_at, updated_at)
SELECT p.id, c.id, b.id,
       (ARRAY['Telefone', 'Notebook', 'Câmera', 'Fone de ouvido', 'Televisão', 'Relógio', 'Tablet', 'Monitor'])[1 + p.i % 8]
           || ' ' || (ARRAY['Alfa', 'Beta', 'Gama', 'Delta', 'Épsilon'])[1 + (p.i / 8) % 5] || ' ' || p.i,
       'M' || p.i, jsonb_build_object('storage', (64 * (1 + p.i % 4)) || ' GB'),
       encode(sha256(convert_to('volume-' || p.i, 'UTF8')), 'hex'),
       CASE p.i % 20 WHEN 0 THEN 'draft' WHEN 1 THEN 'retired' ELSE 'published' END, now(), now()
FROM volume_products p
JOIN volume_categories c ON c.i = 1 + p.i % 40
LEFT JOIN volume_brands b ON b.i = 1 + p.i % 100 AND p.i % 7 <> 0;

CREATE TEMP TABLE volume_sources AS SELECT gen_random_uuid() AS id, i FROM generate_series(1, 4) AS i;
INSERT INTO sources (id, code, name, enabled, validity_seconds, created_at, updated_at)
SELECT id, 'volume-' || i, 'Fonte em volume ' || i, true, 21600, now(), now() FROM volume_sources;

CREATE TEMP TABLE volume_sellers AS
SELECT gen_random_uuid() AS id, s.id AS source_id, s.i AS source_i, n
FROM volume_sources s CROSS JOIN generate_series(1, 500) AS n;
INSERT INTO sellers (id, source_id, external_id, name, created_at, updated_at)
SELECT id, source_id, 'v-' || n, 'Loja ' || source_i || '-' || n, now(), now() FROM volume_sellers;

-- 4 ofertas por variante: 1 em cada 10 pendente de revisão e 1 em cada 25 rejeitada, sem variante.
CREATE TEMP TABLE volume_offers AS
SELECT gen_random_uuid() AS id, g.i, p.id AS product_id, seller.id AS seller_id, seller.source_id,
       'v-' || seller.n AS seller_external_id,
       CASE WHEN g.i % 25 = 0 THEN 'rejected' WHEN g.i % 10 = 0 THEN 'pending_review' ELSE 'approved' END AS mapping_status
FROM generate_series(1, 80000) AS g(i)
JOIN volume_products p ON p.i = (g.i + 3) / 4
JOIN volume_sellers seller ON seller.source_i = 1 + g.i % 4 AND seller.n = 1 + g.i % 500;
INSERT INTO offers (id, source_id, listing_external_id, seller_external_id, seller_id, product_id, mapping_status,
                    created_at, updated_at)
SELECT id, source_id, 'V-' || i, seller_external_id, seller_id,
       CASE WHEN mapping_status = 'approved' THEN product_id END, mapping_status, now(), now()
FROM volume_offers;

-- k = 0 é a captura atual (até 12 h atrás); as demais recuam 15 dias cada.
-- Uma faixa por INSERT limita a fila de verificações de chaves estrangeiras por instrução.
DO $$
BEGIN
    FOR k IN 0..5 LOOP
        INSERT INTO price_snapshots (offer_id, product_id, source_id, seller_id, seller_name, price_cents, currency,
                                     shipping_status, availability, source_url, observed_at, observed_at_basis, fetched_at,
                                     valid_until, origin, idempotency_key, content_digest)
        SELECT o.id, CASE WHEN o.mapping_status = 'approved' THEN o.product_id END, o.source_id, o.seller_id, 'Loja',
               CASE WHEN r.availability = 'unknown' THEN NULL ELSE 50000 + ((o.i * 7919 + k * 104729) % 250000) END,
               CASE WHEN r.availability = 'unknown' THEN NULL WHEN o.i % 33 = 0 THEN 'USD' ELSE 'BRL' END,
               'unknown', r.availability, 'https://loja.example/v/' || o.i, r.observed_at, 'fetched', r.observed_at,
               r.observed_at + interval '6 hours', 'collector', 'k' || k, repeat('0', 64)
        FROM volume_offers o
        CROSS JOIN LATERAL (
            SELECT now() - k * interval '15 days' - ((o.i * 31 + k) % 720) * interval '1 minute' AS observed_at,
                   CASE
                       WHEN (o.i + k) % 20 = 0 THEN 'unknown'
                       WHEN (o.i + k) % 10 = 1 THEN 'out_of_stock'
                       ELSE 'in_stock'
                   END AS availability
        ) AS r;
    END LOOP;
END $$;

UPDATE offers o SET latest_snapshot_id = s.id
FROM price_snapshots s
WHERE s.offer_id = o.id AND s.origin = 'collector' AND s.idempotency_key = 'k0';

ANALYZE;
