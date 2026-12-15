# Persistência e transações

Entrega da [BE-006](https://github.com/GenissonEmilio/pricewatch-backend/issues/5). A API usa Spring Data JPA com Hibernate sobre o PostgreSQL, tem um único pool HikariCP e aplica as migrações Flyway na inicialização. As versões vêm do parent do Spring Boot 4.2.0; o `pom.xml` não fixa versões próprias.

## Inicialização

1. `RuntimeEnvironmentValidator` valida `APP_ENV` e `DATABASE_URL` antes de qualquer conexão.
2. O Flyway aplica as versões pendentes de `classpath:db/migration`. O `clean` está desabilitado.
3. O Hibernate **só valida** o mapeamento (`ddl-auto=validate`). Uma entidade que não bate com as tabelas impede a subida; o Hibernate nunca cria nem altera colunas.
4. A porta HTTP abre depois disso. Banco inacessível encerra o processo sem imprimir credenciais (`ApplicationStartupIT`).

`spring.jpa.open-in-view=false`: nenhuma conexão fica presa à requisição HTTP. Tudo que precisa do banco acontece dentro de um service.

## Entidades e repositories

- A entidade fica no pacote do módulo dono do dado (`catalog`, `auth`, `alerts`, `notifications`, `capture`) e mapeia uma tabela já criada por migração, como `catalog/Category` mapeia `categories`.
- O repository é uma interface `JpaRepository<Entidade, UUID>` no mesmo pacote. Controllers não usam repositories: chamam services.
- IDs são gerados pela aplicação. Com ID atribuído, implemente `Persistable` (veja `Category`) para o Spring Data inserir sem fazer um `SELECT` antes.
- Instantes são `Instant` (colunas `timestamptz`); o Hibernate grava em UTC. Centavos são `int`, nunca `double` ou `BigDecimal`.
- Enumerações guardadas como texto usam `@Enumerated(EnumType.STRING)` com valores que batem com o `CHECK` da migração, ou um `AttributeConverter` quando o texto do banco é minúsculo.
- **Mudar o schema é uma nova migração**, nunca edição de `V1`/`V2` nem `ddl-auto=update`. Schema, migrações e índices são de B2 (revisão de B1), conforme o [guia](GUIA_IMPLEMENTACAO.md#arquivos-compartilhados). B1 mapeia as tabelas de conta, sessão, alertas, notificações e coletor que já existem na V1/V2 sem alterar as migrações; quando precisar de coluna nova, B2 escreve a versão seguinte.

## Transações

| Situação | Regra |
| --- | --- |
| Caso de uso (service chamado pelo controller ou pelo coletor) | `@Transactional` no método público do service. Leitura pura usa `@Transactional(readOnly = true)`. |
| Operação interna que deve rodar dentro da transação de quem chama (ex.: `AlertEvaluator` na captura) | `@Transactional(propagation = Propagation.MANDATORY)`. Chamar sem transação falha com `IllegalTransactionStateException`, em vez de gravar sozinho. |
| JPA e SQL direto no mesmo caso de uso (`JdbcTemplate`, `SELECT ... FOR UPDATE`) | Os dois usam a mesma conexão e a mesma transação do `JpaTransactionManager`; não crie outro `DataSource` nem outro gerenciador. |
| Chamada a provedor externo, push ou qualquer rede | Fora da transação, como manda a [fronteira da captura](internal-captura.md#regras-da-fronteira-transacional). |
| `REQUIRES_NEW` | Evitar. Abre uma segunda conexão do pool e quebra a atomicidade entre preço, alerta e notificação. |

Qualquer `RuntimeException` desfaz a transação inteira. Violações de restrição chegam como `DataIntegrityViolationException` e são o ponto de tradução para `409` (conflitos de integridade e idempotência do contrato).

`@Transactional` só vale em chamadas que passam pelo proxy do Spring: um método do mesmo objeto chamado por `this` não abre transação. Separe o trecho em outro bean, como os serviços externo e interno de `TransactionBoundariesTest`.

## Pool de conexões

Um único `HikariDataSource` (`pricewatch`), com no máximo `DATABASE_POOL_SIZE` conexões (padrão 10) e 5 s de espera por conexão. Um caso de uso usa uma conexão por vez: a transação compartilhada não abre conexões paralelas, o que o teste confere pelo número de conexões ativas no pool.

## Testes

- Toda aplicação de teste com `APP_ENV=test` recebe um PostgreSQL 17.11 descartável do Testcontainers, compartilhado na JVM (`TestDatabase` e `TestDatabaseInitializer`, registrado em `src/test/resources/META-INF/spring.factories`). O teste continua declarando `DATABASE_URL`, que é validada normalmente; a conexão real vai para o container.
- O banco é compartilhado entre os testes: cada teste grava dados com identificação própria e apaga o que criou.
- `TransactionBoundariesTest` comprova migração na subida, pool único, commit, rollback por exceção, rollback por violação de restrição no serviço interno, recusa de operação interna sem transação e mesma transação/conexão entre os dois serviços.
- `DatabaseMigrationsIT` cuida de migrações, dados de teste e promoção de administrador; `ApplicationStartupIT` sobe o JAR real contra o banco.

## Leitura do preço elegível para B1

A avaliação de alertas usa `catalog/EligiblePriceReader#lowestEligiblePrice(productId)`. Ela devolve `Optional<EligiblePrice>` (oferta, preço em centavos, `BRL`, `observedAt`, `validUntil`) com a mesma consulta de `GET /products/{id}`. O resultado é vazio quando não há oferta elegível agora ou quando a variante não existe ou não está publicada. Pelo contrato, ausência de preço não dispara nem rearma alerta. O instante vem do bean `Clock` da aplicação. O método participa da transação de quem chama (`@Transactional(readOnly = true)`, propagação padrão); fora de uma transação, abre uma só de leitura.

