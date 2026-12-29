# 11. Scripts SQL

Os arquivos criam o banco completo do PriceWatch no PostgreSQL 17. Execute na ordem, em um banco novo e vazio.

| Ordem | Arquivo | Conteúdo |
| :---: | --- | --- |
| 1 | [`01_estrutura.sql`](01_estrutura.sql) | Extensões, tabelas, chaves, restrições, índices, funções, gatilhos e descrição das colunas |
| 2 | [`02_dados_de_teste.sql`](02_dados_de_teste.sql) | 3 contas, 8 produtos, 14 ofertas, 169 preços, 5 alertas e 2 notificações, todos fictícios |
| 3 | [`03_consultas_e_restricoes.sql`](03_consultas_e_restricoes.sql) | Consultas das regras de negócio e 9 gravações inválidas que o banco precisa recusar |

## Pelo terminal

```bash
createdb pricewatch
psql -d pricewatch -v ON_ERROR_STOP=1 -f 01_estrutura.sql
psql -d pricewatch -v ON_ERROR_STOP=1 -f 02_dados_de_teste.sql
psql -d pricewatch -v ON_ERROR_STOP=1 -f 03_consultas_e_restricoes.sql
```

## Pelo pgAdmin

1. Crie um banco chamado `pricewatch`.
2. Abra o **Query Tool** nesse banco.
3. Abra e execute os arquivos 1, 2 e 3, um de cada vez.

## Observações

- As tabelas ficam no schema `public`, que é o schema usado pela API.
- As extensões `unaccent` e `pg_trgm` fazem parte da distribuição padrão do PostgreSQL.
- Para repetir a carga, crie outro banco. O segundo arquivo se recusa a rodar em um banco que já tem dados.
- A estrutura é a mesma das [migrações da API](../../src/main/resources/db/migration). Em 29/12/2026, a comparação entre os dois bancos com `pg_dump` não mostrou diferença em tabelas, chaves, índices, funções e gatilhos.
- A API reconhece o banco criado por estes arquivos e inicia normalmente.
