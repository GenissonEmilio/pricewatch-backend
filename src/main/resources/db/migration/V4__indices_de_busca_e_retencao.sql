-- BE-018: índices para os acessos medidos da busca e para a retenção (docs/MODELO_DADOS.md, "Índices e acessos").

-- Busca por trecho do nome sem acentos e sem maiúsculas. pg_trgm é extensão confiável desde o PostgreSQL 13.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- unaccent() é STABLE porque lê um dicionário; um índice exige uma expressão IMMUTABLE. A função fixa o
-- dicionário padrão. Se esse dicionário mudar no servidor, o índice products_search_trgm_idx precisa de REINDEX.
CREATE FUNCTION catalog_search_text(value text) RETURNS text
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
    RETURN public.unaccent('public.unaccent'::regdictionary, lower(value));

CREATE INDEX products_search_trgm_idx ON products
    USING gin (catalog_search_text(name) gin_trgm_ops) WHERE status = 'published';

-- Menor preço elegível: só capturas em estoque, com preço em BRL, ainda dentro da validade. A faixa
-- valid_until > agora separa as poucas capturas frescas do histórico inteiro.
CREATE INDEX price_snapshots_eligible_idx ON price_snapshots (valid_until)
    WHERE availability = 'in_stock' AND currency = 'BRL' AND price_cents IS NOT NULL;

-- Retenção de 90 dias das execuções do coletor: apagar uma execução faz SET NULL nas capturas dela. Sem este
-- índice, cada execução apagada percorreria price_snapshots inteira.
CREATE INDEX price_snapshots_collector_run_idx ON price_snapshots (collector_run_id)
    WHERE collector_run_id IS NOT NULL;
