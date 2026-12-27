# Operação do banco: atualização, backup e restauração

Vale para PostgreSQL 17 com as migrações Flyway de `src/main/resources/db/migration`. Os comandos usam as mesmas variáveis do [README](../README.md#banco-de-dados-local). Senhas vêm do ambiente ou do `.env`, nunca da linha de comando versionada. O passo a passo foi verificado em `DatabaseMigrationsIT` (BE-018). O roteiro [`open_prices_smoke.py`](OPEN_PRICES.md#homologar-com-preços-reais) repete a atualização, a coleta real, o backup e a restauração em um banco descartável (BE-026).

## Regras

- Nunca resetar, recriar nem rodar `flyway clean`. O `clean` está bloqueado na aplicação e no plugin Maven.
- Migração aplicada não é editada. Correção vira uma versão nova.
- Toda atualização começa por um backup verificado.
- Não existe migração de volta. Desfazer uma versão é restaurar o backup tirado antes dela.

## Atualizar para uma versão nova

1. **Backup** (seção abaixo), conferindo que o arquivo foi gerado sem erro.
2. **Conferir a versão atual:**
   ```bash
   docker compose exec db psql -U pricewatch -d pricewatch \
     -c "SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank"
   ```
3. **Aplicar.** O JAR novo aplica as migrações pendentes antes de abrir a porta HTTP (`spring.flyway`, ver [PERSISTENCIA.md](PERSISTENCIA.md)). Para aplicar sem subir a API, use o plugin, com `FLYWAY_URL`, `FLYWAY_USER` e `FLYWAY_PASSWORD` no ambiente:
   ```bash
   ./mvnw flyway:migrate
   ```
4. **Verificar:**
   - `flyway_schema_history` mostra a versão nova com `success = true`.
   - `GET /api/v1/health` e `GET /api/v1/health/ready` respondem 200. A segunda rota verifica a conexão da própria API com o banco.
   - Se a migração criou índices, todos estão válidos (`SELECT indexrelid::regclass FROM pg_index WHERE NOT indisvalid` não devolve linhas).
5. **Se falhar:** a API não sobe, porque Flyway e Hibernate (`validate`) param a inicialização. Não edite a migração nem o histórico à mão. Restaure o backup do passo 1 e corrija com uma versão nova.

Migrações com `CREATE INDEX CONCURRENTLY` em tabelas grandes ficam em arquivo próprio, sem transação (ver [MODELO_DADOS.md](MODELO_DADOS.md#evolução-do-schema)). A V4 cria os índices dentro da transação normal: sobre 480 mil capturas, levou 263 ms (`flyway_schema_history.execution_time`), bloqueando escritas só nesse intervalo.

## Backup

Formato custom do `pg_dump`: compactado e restaurável por partes, com `pg_restore` da mesma versão ou mais nova.

```bash
docker compose exec -T db pg_dump -U pricewatch --format=custom pricewatch > pricewatch-$(date +%Y%m%d-%H%M).dump
docker compose exec -T db pg_restore --list < pricewatch-AAAAMMDD-HHMM.dump > /dev/null && echo "backup legível"
```

O arquivo contém dados de contas (e-mail e hash de senha). Guarde-o fora do repositório, com o mesmo cuidado de uma credencial.

## Restaurar

Restaure sempre num banco vazio e novo. Só depois de conferir, aponte a API para ele.

```bash
docker compose exec db createdb -U pricewatch pricewatch_restaurado
docker compose exec -T db pg_restore -U pricewatch --no-owner --exit-on-error \
  --dbname=pricewatch_restaurado < pricewatch-AAAAMMDD-HHMM.dump
docker compose exec db vacuumdb -U pricewatch --analyze-only --dbname=pricewatch_restaurado
```

O `pg_restore` não traz as estatísticas do planner. Sem o `vacuumdb --analyze-only`, a primeira busca sem filtro no banco restaurado levou 5,2 s; com as estatísticas, 90 ms.

Para conferir:

- `flyway_schema_history` do banco restaurado tem a mesma última versão do original.
- As contagens das tabelas principais batem com o original (`users`, `products`, `offers`, `price_snapshots`, `alerts`).
- `SELECT catalog_search_text('Câmera')` devolve `camera`, o que mostra que as extensões `unaccent` e `pg_trgm` voltaram.
- A API sobe contra o banco restaurado: o Flyway valida as migrações já aplicadas e não reaplica nenhuma.

As extensões `unaccent` e `pg_trgm` são confiáveis (*trusted*), então o dono do banco consegue recriá-las sem superusuário. `--no-owner` faz os objetos pertencerem ao usuário que restaura.

## Retenção

As regras e os prazos estão em [MODELO_DADOS.md](MODELO_DADOS.md#retenção). As rotinas de limpeza entram com a operação (BE-025/026), sempre em lotes. A limpeza de execuções do coletor usa o índice `price_snapshots_collector_run_idx` para anular só as capturas da execução apagada.
