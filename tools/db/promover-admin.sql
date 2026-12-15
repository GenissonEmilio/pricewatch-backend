-- Promove uma conta já cadastrada a administradora. É a única forma prevista de criar um admin:
-- nenhuma migração ou carga de produção cria contas, e nenhuma senha passa por este script.
--
-- Uso (o operador informa o e-mail; a conta precisa ter sido cadastrada pela API):
--   psql "$URL_DO_BANCO" -v email=pessoa@example.com -f tools/db/promover-admin.sql
--
-- Sem -v email, o psql não substitui :'email' e o script para com erro, sem alterar nada.
-- Repetir com a mesma conta não muda nada.

\set ON_ERROR_STOP on

BEGIN;

SELECT set_config('pricewatch.admin_email', lower(btrim(:'email')), true) IS NOT NULL AS email_informado;

DO $$
DECLARE
    account_id uuid;
    account_role text;
BEGIN
    SELECT id, role INTO account_id, account_role
    FROM users
    WHERE email = current_setting('pricewatch.admin_email')
    FOR UPDATE;

    IF account_id IS NULL THEN
        RAISE EXCEPTION 'Nenhuma conta com esse e-mail. Cadastre a conta pela API antes de promovê-la.';
    END IF;

    IF account_role = 'admin' THEN
        RAISE NOTICE 'A conta % já é administradora; nada foi alterado.', account_id;
        RETURN;
    END IF;

    UPDATE users SET role = 'admin', updated_at = now() WHERE id = account_id;
    RAISE NOTICE 'Conta % promovida a administradora.', account_id;
END $$;

COMMIT;
