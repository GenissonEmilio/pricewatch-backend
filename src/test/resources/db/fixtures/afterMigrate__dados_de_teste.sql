-- Dados fictícios e determinísticos para desenvolvimento e testes (BE-004).
-- Ficam em src/test/resources e nunca entram no JAR. Rodam depois de cada migrate quando a
-- pasta db/fixtures está nas locations, e o placeholder environment é obrigatório.
-- Repetir a carga não duplica nada: IDs fixos e ON CONFLICT DO NOTHING em todas as inserções.
--
-- IDs: 00000000-0000-4000-8000-00000T000NNN, onde T é o tipo:
-- 1 usuário, 2 categoria, 3 marca, 4 variante, 5 fonte, 6 loja, 7 oferta, 8 captura, 9 alerta.

DO $$
BEGIN
    IF '${environment}' NOT IN ('development', 'test') THEN
        RAISE EXCEPTION 'Dados de teste do PriceWatch só podem ser carregados em development ou test.';
    END IF;
END $$;

-- Conta sem login possível: o hash não segue o formato de PasswordHashes. Para entrar, cadastre
-- uma conta pela API; para administrar, promova-a com tools/db/promover-admin.sql.
INSERT INTO users (id, name, email, password_hash, role, created_at, updated_at) VALUES
    ('00000000-0000-4000-8000-000001000001', 'Pessoa Exemplo', 'pessoa@example.com', '!fixture-sem-login',
     'consumer', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')
ON CONFLICT DO NOTHING;

INSERT INTO categories (id, name, created_at, updated_at) VALUES
    ('00000000-0000-4000-8000-000002000001', 'Celulares', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('00000000-0000-4000-8000-000002000002', 'Notebooks', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')
ON CONFLICT DO NOTHING;

INSERT INTO brands (id, name, normalized_name, created_at) VALUES
    ('00000000-0000-4000-8000-000003000001', 'Marca Alfa', 'marca alfa', '2026-01-01T00:00:00Z'),
    ('00000000-0000-4000-8000-000003000002', 'Marca Beta', 'marca beta', '2026-01-01T00:00:00Z')
ON CONFLICT DO NOTHING;

-- equivalence_key = VariantIdentity.equivalenceKey(); DatabaseMigrationsIT confere cada uma.
INSERT INTO products (id, category_id, brand_id, name, model, variant_attributes, equivalence_key, gtin,
                      image_url, status, created_at, updated_at) VALUES
    ('00000000-0000-4000-8000-000004000001', '00000000-0000-4000-8000-000002000001',
     '00000000-0000-4000-8000-000003000001', 'Alfa A15 128 GB Preto', 'A15',
     '{"color": "Preto", "storage": "128 GB"}',
     '40d1de523dba49b9d25adf820110b0d2bac56eae6f5b08c986c38de04745f004', '04006381333931',
     'https://img.example/alfa-a15.png', 'published', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('00000000-0000-4000-8000-000004000002', '00000000-0000-4000-8000-000002000001',
     '00000000-0000-4000-8000-000003000001', 'Alfa A15 256 GB Preto', 'A15',
     '{"color": "Preto", "storage": "256 GB"}',
     'db1530f2c79afdaa5c91d5df88d2e3a9f9527ad0ad2796f1fcf0e3df9d1d6223', null,
     null, 'published', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('00000000-0000-4000-8000-000004000003', '00000000-0000-4000-8000-000002000002',
     '00000000-0000-4000-8000-000003000002', 'Beta Book 14 16 GB 512 GB', 'Book 14',
     '{"ram": "16 GB", "storage": "512 GB"}',
     '0df55623e21d920423feb22c0ea25da4ee35e8f83235767270ecf91240db1ff6', null,
     null, 'published', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')
ON CONFLICT DO NOTHING;

-- Fonte com validade longa (preços frescos) e fonte com validade de 1 hora (preços já expirados).
INSERT INTO sources (id, code, name, enabled, validity_seconds, allowed_hosts, created_at, updated_at) VALUES
    ('00000000-0000-4000-8000-000005000001', 'fonte-dev', 'Fonte de desenvolvimento', false, 315360000,
     '{loja.example}', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('00000000-0000-4000-8000-000005000002', 'fonte-dev-curta', 'Fonte de desenvolvimento curta', false, 3600,
     '{outra.example}', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')
ON CONFLICT DO NOTHING;

INSERT INTO sellers (id, source_id, external_id, name, created_at, updated_at) VALUES
    ('00000000-0000-4000-8000-000006000001', '00000000-0000-4000-8000-000005000001', 'loja-1', 'Loja Exemplo 1',
     '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('00000000-0000-4000-8000-000006000002', '00000000-0000-4000-8000-000005000001', 'loja-2', 'Loja Exemplo 2',
     '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('00000000-0000-4000-8000-000006000003', '00000000-0000-4000-8000-000005000002', null, 'Loja sem identificador',
     '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')
ON CONFLICT DO NOTHING;

-- 7001 elegível; 7002 em USD (fora da comparação); 7003 sem estoque; 7004 expirada; 7005 pendente de revisão.
INSERT INTO offers (id, source_id, listing_external_id, seller_external_id, seller_id, product_id, mapping_status,
                    created_at, updated_at) VALUES
    ('00000000-0000-4000-8000-000007000001', '00000000-0000-4000-8000-000005000001', 'L-100', 'loja-1',
     '00000000-0000-4000-8000-000006000001', '00000000-0000-4000-8000-000004000001', 'approved',
     '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('00000000-0000-4000-8000-000007000002', '00000000-0000-4000-8000-000005000001', 'L-200', 'loja-2',
     '00000000-0000-4000-8000-000006000002', '00000000-0000-4000-8000-000004000001', 'approved',
     '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('00000000-0000-4000-8000-000007000003', '00000000-0000-4000-8000-000005000001', 'L-300', 'loja-1',
     '00000000-0000-4000-8000-000006000001', '00000000-0000-4000-8000-000004000002', 'approved',
     '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('00000000-0000-4000-8000-000007000004', '00000000-0000-4000-8000-000005000002', 'L-400', '',
     '00000000-0000-4000-8000-000006000003', '00000000-0000-4000-8000-000004000003', 'approved',
     '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('00000000-0000-4000-8000-000007000005', '00000000-0000-4000-8000-000005000001', 'L-500', 'loja-2',
     '00000000-0000-4000-8000-000006000002', null, 'pending_review',
     '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')
ON CONFLICT DO NOTHING;

-- Capturas administrativas fictícias; valid_until = observed_at + validade da fonte.
INSERT INTO price_snapshots (id, offer_id, product_id, source_id, seller_id, seller_name, price_cents, currency,
                             shipping_status, shipping_amount_cents, shipping_delivery_scope, availability, source_url,
                             observed_at, observed_at_basis, fetched_at, valid_until, origin, admin_reason,
                             idempotency_key, content_digest, recorded_at)
SELECT f.id::uuid, f.offer_id::uuid, o.product_id, o.source_id, o.seller_id, s.name, f.price_cents, f.currency,
       f.shipping_status, f.shipping_amount_cents, f.shipping_delivery_scope, f.availability, f.source_url,
       f.observed_at::timestamptz, f.basis, f.fetched_at::timestamptz,
       f.observed_at::timestamptz + make_interval(secs => src.validity_seconds), 'admin',
       'Dados fictícios de desenvolvimento', 'fixture-' || f.id, encode(sha256(convert_to(f.id, 'UTF8')), 'hex'),
       f.fetched_at::timestamptz
FROM (VALUES
    ('00000000-0000-4000-8000-000008000001', '00000000-0000-4000-8000-000007000001', 199900, 'BRL',
     'quoted', 0, 'Brasil', 'in_stock', 'https://loja.example/l-100',
     '2026-01-01T10:00:00Z', 'provider', '2026-01-01T10:05:00Z'),
    ('00000000-0000-4000-8000-000008000002', '00000000-0000-4000-8000-000007000001', 189900, 'BRL',
     'unknown', null, null, 'in_stock', 'https://loja.example/l-100',
     '2026-01-02T10:00:00Z', 'fetched', '2026-01-02T10:00:00Z'),
    ('00000000-0000-4000-8000-000008000003', '00000000-0000-4000-8000-000007000002', 35000, 'USD',
     'unknown', null, null, 'in_stock', 'https://loja.example/l-200',
     '2026-01-02T11:00:00Z', 'fetched', '2026-01-02T11:00:00Z'),
    ('00000000-0000-4000-8000-000008000004', '00000000-0000-4000-8000-000007000003', null, null,
     'unknown', null, null, 'out_of_stock', 'https://loja.example/l-300',
     '2026-01-02T12:00:00Z', 'fetched', '2026-01-02T12:00:00Z'),
    ('00000000-0000-4000-8000-000008000005', '00000000-0000-4000-8000-000007000004', 459900, 'BRL',
     'quoted', 2500, 'Capitais', 'in_stock', 'https://outra.example/l-400',
     '2026-01-02T09:00:00Z', 'provider', '2026-01-02T09:30:00Z')
) AS f (id, offer_id, price_cents, currency, shipping_status, shipping_amount_cents, shipping_delivery_scope,
        availability, source_url, observed_at, basis, fetched_at)
JOIN offers o ON o.id = f.offer_id::uuid
JOIN sellers s ON s.id = o.seller_id
JOIN sources src ON src.id = o.source_id
ON CONFLICT DO NOTHING;

UPDATE offers o SET latest_snapshot_id = latest.id
FROM (
    SELECT DISTINCT ON (offer_id) offer_id, id
    FROM price_snapshots
    WHERE idempotency_key LIKE 'fixture-%'
    ORDER BY offer_id, observed_at DESC, fetched_at DESC, id DESC
) latest
WHERE o.id = latest.offer_id AND o.latest_snapshot_id IS NULL;

INSERT INTO alerts (id, user_id, product_id, target_price_cents, status, armed, created_at, updated_at) VALUES
    ('00000000-0000-4000-8000-000009000001', '00000000-0000-4000-8000-000001000001',
     '00000000-0000-4000-8000-000004000001', 180000, 'active', true, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')
ON CONFLICT DO NOTHING;
