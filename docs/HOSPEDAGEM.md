# Hospedagem da demonstração

O banco fica no Supabase e a API no Render, ambos no plano gratuito e só com dados fictícios. O Render constrói o [`Dockerfile`](../Dockerfile) da raiz. As migrações Flyway rodam quando a API sobe.

## Banco no Supabase

1. Crie um projeto exclusivo do PriceWatch na região `us-east-1`.
2. Desligue a **Data API** em Integrations. A API Spring é o único acesso às tabelas. Com a Data API ligada, contas e sessões poderiam ficar expostas pela chave pública do projeto. [Proteção da Data API](https://supabase.com/docs/guides/api/securing-your-api)
3. Em **Connect**, copie host e usuário do **Session pooler**, na porta 5432. A conexão direta usa IPv6, e o modo transação não atende aos prepared statements do JDBC. [Conexões do Supabase](https://supabase.com/docs/guides/database/connecting-to-postgres)

## API no Render

Crie um Web Service Docker na região Virginia, com instância Free e verificação de saúde em `/api/v1/health`. Cadastre as variáveis no painel. Senhas e chaves nunca entram no repositório.

| Variável | Valor |
| --- | --- |
| `APP_ENV` | `production` |
| `DATABASE_URL` | `jdbc:postgresql://<host do session pooler>:5432/postgres?sslmode=require` |
| `DATABASE_USERNAME` | usuário do session pooler, no formato `postgres.<projeto>` |
| `DATABASE_PASSWORD` | senha do banco (secreta) |
| `DATABASE_POOL_SIZE` | `5` |
| `SPRING_DATASOURCE_HIKARI_INITIALIZATIONFAILTIMEOUT` | `60000`, para repetir a primeira conexão ao subir |
| `JWT_PARTE_A` e `JWT_PARTE_B` | um valor do botão **Generate** do Render para cada (secretas) |
| `JWT_SIGNING_KEY` | `${JWT_PARTE_A}${JWT_PARTE_B}`, porque um só valor gerado pelo Render é menor que os 32 bytes exigidos |
| `SERVER_FORWARD_HEADERS_STRATEGY` | `native`, para o limite de login usar o endereço do cliente |
| `PRICEWATCH_COLLECTOR_POLL_INTERVAL` | `PT30S` |
| `PRICEWATCH_CATALOGO_DEMO_ENABLED` | `true` |
| `PRICEWATCH_PUSH_ENABLED` | `true` |
| `PRICEWATCH_PUSH_EXPO_ACCESS_TOKEN` | só se o projeto Expo exigir push autenticado (secreta) |
| `SPRING_APPLICATION_JSON` | limites do coletor, abaixo |

O código `catalogo-demo` tem hífen e não cabe no nome de uma variável de ambiente. Por isso os limites da fonte vão em JSON:

```json
{"pricewatch":{"collector":{"sources":{"catalogo-demo":{"interval":"PT1H","max-run-duration":"PT20S","request-timeout":"PT10S","min-request-interval":"PT1S","retry-base-delay":"PT5S","retry-max-delay":"PT1M","max-pages":1,"max-items":20,"max-attempts":2}}}}}
```

## Limites do plano gratuito

- O Render hiberna a API após 15 minutos sem chamadas. Coleta e push param nesse período e voltam na próxima chamada. [Plano gratuito do Render](https://render.com/docs/free)
- Em um ensaio local com 512 MB e 0,1 CPU, a API levou cerca de 100 segundos para subir, usou de 256 a 300 MB e respondeu ao login em cerca de 1,3 segundo.
- Com 0,1 CPU, a primeira negociação TLS do Java demora alguns segundos e o pooler pode encerrá-la (`Remote host terminated the handshake`). As tentativas seguintes são mais rápidas, por isso a API insiste por até 60 segundos.
- O Supabase pausa o projeto após uma semana com pouca atividade. Reative-o pelo painel antes da demonstração. [Pausa de projetos](https://supabase.com/kb/faqs/platform/free-project-pausing)
