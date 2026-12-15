# PriceWatch API

Backend em **Java 21 e Spring Boot 4.2.0**, consumido pelo app React Native. O Maven Wrapper fixa o Maven 3.10.2; o parent do Spring Boot fixa as versões das dependências e plugins gerenciados. Não é necessário instalar Maven globalmente.

## Executar

Requer JDK 21 ou superior. O CI verifica os JDKs 21 e 25.

```bash
cp .env.example .env
./mvnw spring-boot:run
curl http://127.0.0.1:3000/api/v1/health
```

No Windows, use `mvnw.cmd`. O Spring carrega o arquivo `.env` da pasta de execução como propriedades; variáveis do processo e argumentos da aplicação têm precedência. Não versione credenciais.

Resposta implementada:

```json
{"data":{"status":"ok"}}
```

Esse endpoint verifica que o servidor HTTP responde. Conexão com PostgreSQL, autenticação, catálogo e alertas ainda pertencem às próximas issues; o endpoint não comprova a saúde dessas integrações.

## Configuração

| Variável | Regra |
| --- | --- |
| `APP_ENV` | Obrigatória: `development`, `test` ou `production`. |
| `DATABASE_URL` | Obrigatória: URL JDBC PostgreSQL com host e banco, como `jdbc:postgresql://localhost:5432/pricewatch`. A conexão será implementada em BE-006. |
| `PORT` | Padrão `3000`, entre 1 e 65535. Porta `0` só é aceita em `APP_ENV=test`. |
| `HOST` | Padrão `127.0.0.1`. Para emulador ou aparelho físico, use `0.0.0.0` e uma rede local acessível. |
| `CORS_ORIGINS` | Origens HTTP/HTTPS separadas por vírgula, sem caminho, credenciais ou `*`. Vazio não libera origens de navegador. |

Configuração inválida impede a inicialização antes de abrir a porta. As mensagens identificam a configuração incorreta sem imprimir seus valores. `DATABASE_URL` é validada, mas não é usada para estabelecer conexão nesta base. B2 implementará persistência e migrações, preservando a configuração.

O React Native nativo não depende de CORS. No Android Emulator, a URL costuma ser `http://10.0.2.2:3000/api/v1`; no iOS Simulator, `http://localhost:3000/api/v1`. Em um aparelho físico, use o IP local do computador. O frontend configura sua própria URL; não coloque credenciais do banco no app. Para Expo Web, informe sua origem em `CORS_ORIGINS`. HTTP em builds móveis de desenvolvimento é configurado no frontend; produção usa HTTPS.

## Diagnosticar requisições

Cada requisição à aplicação recebe um `X-Request-Id` gerado pela API. Busque esse ID no evento `http_request_completed` para encontrar método, modelo da rota, status e duração. O evento usa o modelo da rota, como `/products/{id}`, e omite URL bruta, query, cabeçalhos recebidos e corpo. O console emite JSON no formato Logstash por padrão. Os logs de HTTP cobrem as rotas síncronas atuais. A prontidão do PostgreSQL e o diagnóstico do coletor serão ligados às respectivas integrações.

## Validar e empacotar

```bash
./mvnw --batch-mode --no-transfer-progress verify
java -jar target/pricewatch-api-0.0.1-SNAPSHOT.jar
```

`verify` compila, executa testes de configuração, DTOs e HTTP e testa a recusa de configuração inválida pelo JAR real. Os testes usam configuração própria, sem `.env` e sem provedor de preços. `DatabaseMigrationsIT` aplica as migrações num PostgreSQL 17.11 descartável por Testcontainers, então o `verify` precisa do Docker em execução; o restante não usa banco. O CI executa o mesmo comando com até dois processadores visíveis e um fork de testes.

Neste notebook, executar builds e testes pelo limitador:

```bash
/home/genissonemilio/.local/bin/codex-build -- ./mvnw --batch-mode --no-transfer-progress verify
```

## Banco de dados local

As migrações Flyway ficam em `src/main/resources/db/migration` e seguem o [modelo de dados](docs/MODELO_DADOS.md). A API ainda não conecta ao banco: a conexão e a execução das migrações na inicialização entram na BE-006. Até lá, aplique-as pelo plugin do Maven.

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

- **Atualizar** é só rodar `flyway:migrate` de novo: aplica as versões pendentes e preserva os dados. O `clean` está desabilitado; não apague o volume como rotina de atualização.
- **Dados de teste** (`src/test/resources/db/fixtures`) são fictícios, têm IDs fixos e podem ser carregados quantas vezes quiser sem duplicar. Eles ficam fora do JAR e recusam qualquer `environment` que não seja `development` ou `test`.
- **Produção** recebe somente as migrações versionadas. Nenhuma migração cria contas.
- **Administrador:** cadastre a conta normalmente e promova-a com `psql "<url>" -v email=<e-mail> -f tools/db/promover-admin.sql`. O script não recebe senha, recusa e-mail sem conta e não muda nada quando repetido.
- `POSTGRES_PORT` muda a porta local (padrão 5432), que fica ligada só a `127.0.0.1`.

## Trabalho paralelo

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
- [Contrato HTTP](docs/CONTRATO_API.md): as rotas de negócio documentadas são planejadas; esta base implementa somente saúde.
- [Validação de DTOs e erros HTTP](docs/VALIDACAO_HTTP.md): tipos estritos, constraints, defaults suportados e integração nos próximos módulos.
- [Como contribuir](CONTRIBUTING.md): uma branch por issue, nomes como `feat/be001-base-springboot`, PR para `main` e revisão de outro integrante.
