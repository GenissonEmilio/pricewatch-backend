# PriceWatch API

> **Projeto Integrador 2026/02 (IFS):** toda a documentação da entrega, os scripts SQL e as instruções de instalação estão em [`entrega/`](entrega/README.md).

Backend em **Java 21 e Spring Boot 4.2.0**, consumido pelo app React Native. O Maven Wrapper fixa o Maven 3.10.2; o parent do Spring Boot fixa as versões das dependências e plugins gerenciados. Não é necessário instalar Maven globalmente.

## Executar

Requer JDK 21 ou superior. O CI verifica os JDKs 21 e 25.

```bash
cp .env.example .env            # preencha o banco e a chave JWT conforme Configuração
docker compose up -d --wait db  # PostgreSQL local; veja "Banco de dados local"
./mvnw spring-boot:run
curl http://127.0.0.1:3000/api/v1/health
curl http://127.0.0.1:3000/api/v1/health/ready
```

No Windows, use `mvnw.cmd`. O Spring carrega o arquivo `.env` da pasta de execução como propriedades; variáveis do processo e argumentos da aplicação têm precedência. Não versione credenciais.

Resposta implementada:

```json
{"data":{"status":"ok"}}
```

Use `/health` para verificar se o servidor HTTP responde e `/health/ready` para verificar a conexão com o PostgreSQL. Quando a conexão está indisponível, a prontidão responde 503 com o código `SERVICE_UNAVAILABLE`.

## Configuração

| Variável | Regra |
| --- | --- |
| `APP_ENV` | Obrigatória: `development`, `test` ou `production`. |
| `DATABASE_URL` | Obrigatória: URL JDBC PostgreSQL com host e banco, como `jdbc:postgresql://localhost:5432/pricewatch`. |
| `DATABASE_USERNAME` / `DATABASE_PASSWORD` | Credenciais do banco. Podem ficar vazias quando a URL já traz `user` e `password`. Com o Compose local, use `pricewatch` e o mesmo valor de `POSTGRES_PASSWORD`. |
| `DATABASE_POOL_SIZE` | Padrão `10`: máximo de conexões do pool único da API. |
| `JWT_SIGNING_KEY` | Obrigatória para a API HTTP. Gere uma chave aleatória em Base64 com `openssl rand -base64 32` e guarde-a no ambiente do servidor. Réplicas da API precisam usar a mesma chave. |
| `ALERT_MINIMUM_TRIGGER_INTERVAL` | Intervalo mínimo entre disparos do mesmo alerta. Padrão `PT24H` (24 horas). |
| `PORT` | Padrão `3000`, entre 1 e 65535. Porta `0` só é aceita em `APP_ENV=test`. |
| `HOST` | Padrão `127.0.0.1`. Para emulador ou aparelho físico, use `0.0.0.0` e uma rede local acessível. |
| `CORS_ORIGINS` | Origens HTTP/HTTPS separadas por vírgula, sem caminho, credenciais ou `*`. Vazio não libera origens de navegador. |

Configuração inválida impede a inicialização antes de abrir a porta. As mensagens identificam a configuração incorreta sem imprimir seus valores. Na inicialização, a API conecta ao PostgreSQL, aplica as migrações Flyway pendentes e confere o mapeamento JPA; se o banco estiver inacessível, ela para sem abrir a porta e sem imprimir credenciais. Veja [persistência e transações](docs/PERSISTENCIA.md).

O React Native nativo não depende de CORS. No Android Emulator, a URL costuma ser `http://10.0.2.2:3000/api/v1`; no iOS Simulator, `http://localhost:3000/api/v1`. Em um aparelho físico, use o IP local do computador. O frontend configura sua própria URL; não coloque credenciais do banco no app. Para Expo Web, informe sua origem em `CORS_ORIGINS`. HTTP em builds móveis de desenvolvimento é configurado no frontend; produção usa HTTPS.

## Diagnosticar requisições

Cada requisição à aplicação recebe um `X-Request-Id` gerado pela API. Busque esse ID no evento `http_request_completed` para encontrar método, modelo da rota, status e duração. O evento usa o modelo da rota, como `/products/{id}`, e omite URL bruta, query, cabeçalhos recebidos e corpo. O console emite JSON no formato Logstash por padrão. Se `/health` responder 200 e `/health/ready` responder 503, confira conectividade e disponibilidade do PostgreSQL. O [guia de operação do banco](docs/OPERACAO_BANCO.md) descreve migrações, backup e restauração.

## Validar e empacotar

```bash
./mvnw --batch-mode --no-transfer-progress verify
java -jar target/pricewatch-api-0.0.1-SNAPSHOT.jar
```

`verify` compila, executa testes de configuração, DTOs, HTTP e transações e testa o JAR real, inclusive a recusa de configuração inválida e de banco inacessível. Os testes usam configuração própria, sem `.env` e sem provedor de preços. Toda aplicação de teste com `APP_ENV=test` usa um PostgreSQL 17.11 descartável por Testcontainers (`TestDatabaseInitializer`), então o `verify` precisa do Docker em execução. O CI executa o mesmo comando com até dois processadores visíveis e um fork de testes.

Neste notebook, executar builds e testes pelo limitador:

```bash
/home/genissonemilio/.local/bin/codex-build -- ./mvnw --batch-mode --no-transfer-progress verify
```

## Banco de dados local

As migrações Flyway ficam em `src/main/resources/db/migration` e seguem o [modelo de dados](docs/MODELO_DADOS.md). A API as aplica sozinha ao iniciar. O plugin do Maven serve para preparar o banco sem subir a API e para carregar os dados fictícios.

```bash
# 1. Acrescente ao .env uma senha local para o container (não reutilize senhas reais)
#    POSTGRES_PASSWORD=...
docker compose up -d --wait db

# 2. Aplique as migrações. Com -Pdados-de-teste, carrega também os dados fictícios
export FLYWAY_URL=jdbc:postgresql://127.0.0.1:5432/pricewatch FLYWAY_USER=pricewatch
export FLYWAY_PASSWORD="$POSTGRES_PASSWORD"
./mvnw -Pdados-de-teste flyway:migrate
./mvnw flyway:info
```

- **Atualizar** é iniciar a nova versão da API (ou rodar `flyway:migrate`): aplica as versões pendentes e preserva os dados. O `clean` está desabilitado; não apague o volume como rotina de atualização.
- **Dados de teste** (`src/test/resources/db/fixtures`) são fictícios, têm IDs fixos e podem ser carregados quantas vezes quiser sem duplicar. Eles ficam fora do JAR e recusam qualquer `environment` que não seja `development` ou `test`.
- **Produção** recebe somente as migrações versionadas. Nenhuma migração cria contas.
- **Administrador:** cadastre a conta normalmente e promova-a com `psql "<url>" -v email=<e-mail> -f tools/db/promover-admin.sql`. O script não recebe senha, recusa e-mail sem conta e não muda nada quando repetido.
- `POSTGRES_PORT` muda a porta local (padrão 5432), que fica ligada só a `127.0.0.1`.

## Trabalho paralelo

Para rodar a coleta, o histórico e os alertas com uma fonte HTTPS de produtos fictícios, veja a [demonstração acadêmica](docs/CATALOGO_DEMO.md). Para preços reais, veja o [Open Prices](docs/OPEN_PRICES.md).

Frontend e backend usam o contrato sem bloqueios entre repositórios. O app é testado com mocks HTTP explícitos; a API é testada por HTTP sem exigir telas prontas. Dependências internas de banco e catálogo continuam válidas. Veja [as regras](docs/DESENVOLVIMENTO_PARALELO.md) e [a homologação conjunta da versão](docs/VALIDACAO_RELEASE.md).

## Estrutura e trabalho em equipe

```text
src/main/java/com/pricewatch/api/
  PriceWatchApplication.java    inicialização
  config/                       validação de ambiente e CORS
  health/                       endpoint HTTP de saúde
  catalog/                      identidade de variantes, anúncios e observações de preço
src/main/resources/             propriedades, registro da validação inicial e db/migration (Flyway)
src/test/                       testes unitários, HTTP, do JAR e das migrações; dados de teste em resources/db/fixtures
tools/db/                       scripts de operação do banco (promoção de administrador)
compose.yaml                    PostgreSQL local de desenvolvimento
docs/                           escopo, backlog e contrato com React Native
```

Organizar novos módulos por domínio (`auth`, `catalog`, `alerts`, `notifications`, `capture`). Controllers cuidam do HTTP, services das regras e repositories da persistência. A divisão dos módulos de negócio e seus testes será feita nas respectivas issues, sem classes vazias antecipadas.

- [Escopo](docs/ESCOPO.md), [backlog](docs/BACKLOG.md) e [guia de implementação](docs/GUIA_IMPLEMENTACAO.md).
- [Modelo de dados](docs/MODELO_DADOS.md): entidades, relações, índices, retenção e evolução do schema.
- [Persistência e transações](docs/PERSISTENCIA.md): JPA, repositories, pool único e regras de `@Transactional`.
- [Operação do banco](docs/OPERACAO_BANCO.md): atualizar, fazer backup e restaurar o PostgreSQL sem perder dados.
- [Hospedagem da demonstração](docs/HOSPEDAGEM.md): publicar o banco no Supabase e a API no Render.
- [Testes do catálogo](docs/TESTES_CATALOGO.md): regras de busca, ofertas e histórico e os testes que as verificam.
- [Contrato HTTP](docs/CONTRATO_API.md) e [OpenAPI](docs/openapi.yaml) descrevem as rotas e os formatos de resposta.
- [Credenciais de conta](docs/CREDENCIAIS.md) e [regras de alerta](docs/REGRAS_ALERTAS.md) descrevem as decisões de cada módulo.
- [Validação de DTOs e erros HTTP](docs/VALIDACAO_HTTP.md): tipos estritos, constraints, defaults suportados e integração nos próximos módulos.
- [Como contribuir](CONTRIBUTING.md): uma branch por issue, nomes como `feat/be001-base-springboot`, PR para `main` e revisão de outro integrante.
