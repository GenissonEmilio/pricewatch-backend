-- ==========================================================================
-- PriceWatch | Projeto Integrador 2026/02 | IFS, Sistemas de Informação
-- 03_consultas_e_restricoes.sql: conferência do banco
--
-- Execute depois dos arquivos 01 e 02:
--   psql -d pricewatch -v ON_ERROR_STOP=1 -f 03_consultas_e_restricoes.sql
--
-- A primeira parte só consulta. A segunda tenta gravar dados inválidos e confirma que o
-- banco recusa cada um. Nada fica gravado.
-- ==========================================================================

-- 1. Menor preço atual de cada produto publicado (RN005 e RN006).
SELECT p.name AS produto, melhor.loja, round(melhor.price_cents / 100.0, 2) AS menor_preco
FROM products p
LEFT JOIN LATERAL (
    SELECT s.seller_name AS loja, s.price_cents
    FROM offers o JOIN price_snapshots s ON s.id = o.latest_snapshot_id
    WHERE o.product_id = p.id AND o.mapping_status = 'approved' AND s.currency = 'BRL'
      AND s.availability = 'in_stock' AND s.price_cents IS NOT NULL AND s.valid_until > now()
    ORDER BY s.price_cents, o.id
    LIMIT 1
) melhor ON true
WHERE p.status = 'published'
ORDER BY p.name;

-- 2. Por que cada oferta entra ou não na comparação.
SELECT o.listing_external_id AS anuncio, p.name AS produto,
       CASE WHEN o.mapping_status <> 'approved' THEN 'fora: aguarda revisão'
            WHEN s.currency <> 'BRL' THEN 'fora: moeda diferente'
            WHEN s.availability <> 'in_stock' THEN 'fora: sem estoque'
            WHEN s.valid_until <= now() THEN 'fora: preço vencido'
            ELSE 'na comparação' END AS situacao
FROM offers o
LEFT JOIN products p ON p.id = o.product_id
LEFT JOIN price_snapshots s ON s.id = o.latest_snapshot_id
ORDER BY o.listing_external_id;

-- 3. Histórico dos últimos 30 dias de um produto, por loja (RN008).
SELECT s.seller_name AS loja, s.observed_at::date AS data, round(s.price_cents / 100.0, 2) AS preco
FROM price_snapshots s
JOIN products p ON p.id = s.product_id
WHERE p.name = 'Celular Alfa A15 128 GB Preto' AND s.observed_at > now() - interval '30 days'
ORDER BY loja, data;

-- 4. Alertas de cada pessoa e o que já foi avisado.
SELECT u.name AS pessoa, p.name AS produto, round(a.target_price_cents / 100.0, 2) AS alvo, a.status,
       round(n.price_cents / 100.0, 2) AS preco_avisado, n.read_at IS NOT NULL AS lida
FROM alerts a
JOIN users u ON u.id = a.user_id
JOIN products p ON p.id = a.product_id
LEFT JOIN notifications n ON n.alert_id = a.id
WHERE a.deleted_at IS NULL
ORDER BY pessoa, produto;

-- 5. Busca sem acento e por trecho do nome.
SELECT name FROM products
WHERE status = 'published' AND catalog_search_text(name) LIKE '%' || catalog_search_text('mecanico') || '%';

-- 6. O banco precisa recusar cada uma destas gravações.
BEGIN;
DO $$
DECLARE
    caso record;
    codigo text;
BEGIN
    FOR caso IN SELECT * FROM (VALUES
        ('e-mail repetido', '23505',
         $q$INSERT INTO users (name, email, password_hash, role, created_at, updated_at)
            VALUES ('Outra Ana', 'ana@example.com', 'x', 'consumer', now(), now())$q$),
        ('perfil inexistente', '23514',
         $q$UPDATE users SET role = 'gerente' WHERE email = 'ana@example.com'$q$),
        ('segundo alerta para o mesmo produto', '23505',
         $q$INSERT INTO alerts (user_id, product_id, target_price_cents, status, armed, created_at, updated_at)
            SELECT user_id, product_id, 100, 'active', true, now(), now() FROM alerts LIMIT 1$q$),
        ('preço desejado igual a zero', '23514', $q$UPDATE alerts SET target_price_cents = 0$q$),
        ('preço observado negativo', '23514', $q$UPDATE price_snapshots SET price_cents = -1$q$),
        ('oferta aprovada sem produto', '23514',
         $q$UPDATE offers SET mapping_status = 'approved' WHERE product_id IS NULL$q$),
        ('produto de categoria inexistente', '23503',
         $q$UPDATE products SET category_id = gen_random_uuid()$q$),
        ('exclusão de produto com histórico', '23503',
         $q$DELETE FROM products WHERE name = 'Celular Alfa A15 128 GB Preto'$q$),
        ('notificação repetida da mesma captura', '23505',
         $q$INSERT INTO notifications (user_id, type, alert_id, product_id, offer_id, trigger_snapshot_id,
                                       price_cents, target_price_cents, currency, observed_at, created_at)
            SELECT user_id, type, alert_id, product_id, offer_id, trigger_snapshot_id,
                   price_cents, target_price_cents, currency, observed_at, now() FROM notifications LIMIT 1$q$)
    ) AS t (descricao, esperado, comando)
    LOOP
        codigo := NULL;
        BEGIN
            EXECUTE caso.comando;
        EXCEPTION WHEN integrity_constraint_violation THEN
            codigo := SQLSTATE;
        END;
        IF codigo IS DISTINCT FROM caso.esperado THEN
            RAISE EXCEPTION 'FALHOU: % (esperado %, obtido %)', caso.descricao, caso.esperado, coalesce(codigo, 'aceito');
        END IF;
        RAISE NOTICE 'OK, recusado: % (código %)', caso.descricao, codigo;
    END LOOP;
END $$;
ROLLBACK;
