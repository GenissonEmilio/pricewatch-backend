-- BE-013: a busca do catálogo ignora maiúsculas e acentos (contrato de GET /products, parâmetro q).
-- unaccent é extensão confiável (trusted) desde o PostgreSQL 13: o dono do banco pode criá-la.
CREATE EXTENSION IF NOT EXISTS unaccent;
