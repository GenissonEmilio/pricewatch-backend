# Validação HTTP e DTOs — BE-005

A base usa Jakarta Bean Validation e Jackson 3 no Spring Boot 4.2. Nenhum endpoint de autenticação, catálogo ou alertas é implementado por esta camada. Os exemplos de integração MVC estão exclusivamente em `src/test`; não entram no JAR publicado. Persistência, PostgreSQL e integração com o aplicativo serão validados nas respectivas issues.

## Integração nos próximos módulos

Controllers devem receber DTOs tipados com `@Valid @RequestBody`, ou `@Valid @ModelAttribute` para filtros. Use `Integer`/`Boolean` em campos obrigatórios com `@NotNull` para diferenciar ausência de zero/false. Os DTOs de resposta podem usar `DataEnvelope<T>`; converta explicitamente os campos do domínio e nunca devolva entidades persistentes, senhas ou tokens que não pertençam à resposta contratada.

As anotações compostas `@PriceCents` (1 a 2.147.483.647), `@AmountCents` (0 a 2.147.483.647) e `@PageSize` (1 a 50) são reutilizáveis. Elas permitem `null`; combine com `@NotNull` quando o contrato exigir presença. Aplique-as a tipos inteiros (`Integer` ou `Long`), nunca a ponto flutuante. `PageRequest` fornece `page=1` e `pageSize=20` somente quando ausentes, com página de 1 a 2.147.483.647. Outros limites, enumerações, regras entre campos, tamanho e formato de credenciais continuam responsabilidade do DTO de cada módulo, conforme `openapi.yaml`.

Serviços devem converter conflitos de domínio conhecidos para `DomainConflictException`, com `Kind.EMAIL_ALREADY_REGISTERED`, `ALERT_ALREADY_EXISTS` ou `IDEMPOTENCY_CONFLICT`. O advice responde 409 com o código correspondente e uma mensagem fixa; a causa técnica pode ser encadeada e nunca é serializada. Não traduza qualquer exceção de persistência em conflito sem confirmar sua causa. Não há dependência de JPA ou banco nesta camada.

## Conversões e limites de entrada

| Entrada | Regra |
| --- | --- |
| UUID em JSON, path e query | Texto hexadecimal `8-4-4-4-12`; maiúsculas são aceitas e a saída é canônica. Forma abreviada, base64 e espaços são rejeitados. |
| Centavos em JSON | Token JSON inteiro, dentro do limite declarado. `1.0`, `1.5`, `1e1`, `"1"` e overflow não são arredondados ou convertidos. |
| Booleano em JSON | Somente `true` e `false`; strings e números são rejeitados. |
| Booleano em path/query | Somente os textos exatos `true` e `false`; `yes`, `on`, `1`, `TRUE` e vazio são inválidos. |
| Inteiro em path/query | Decimal sem espaços, sinal `+`, zeros à esquerda, frações ou expoente; deve caber no tipo declarado. |
| Texto em JSON | Números e booleanos não viram strings automaticamente. |
| JSON | Campos desconhecidos, inclusive aninhados, chaves duplicadas, sintaxe inválida e conteúdo após o documento são rejeitados. |

Use `PageRequest` ou outro DTO tipado com `@Valid @ModelAttribute` para aplicar padrões somente aos parâmetros ausentes: `?pageSize=` é inválido e retorna 400. Para campos opcionais, `@RequestParam Optional<UUID/Boolean/Integer/Long>` também aplica os parsers estritos; ausência produz `Optional.empty()`, enquanto vazio ou texto inválido retorna 400. Parâmetros escalares repetidos também retornam 400, mesmo quando ambos os valores seriam válidos; os conversores de arrays exigem exatamente um valor e não descartam ocorrências posteriores.

**Não use `@RequestParam(defaultValue = "...")` nas novas rotas que exigem essa distinção.** O Spring substitui um valor explicitamente vazio pelo padrão antes de executar os conversores ou editores; esta camada não altera esse comportamento. O teste comparativo registra essa limitação: um parâmetro com `defaultValue="20"` aceita vazio como 20, enquanto `PageRequest` rejeita vazio. O uso suportado para defaults estritos é o DTO. A camada comum não infere limites de negócio pelo nome de um parâmetro; os próximos módulos precisam declarar as constraints e os tipos corretos.

## Erros públicos

```json
{"error":{"code":"VALIDATION_ERROR","message":"Entrada inválida.","fields":[{"field":"priceCents","message":"Valor inválido ou obrigatório."}]}}
```

`fields` só aparece quando há campos identificáveis com segurança e nunca é uma lista vazia. Erros de parsing usam mensagem geral, sem reproduzir o documento, o valor rejeitado ou o nome de uma chave desconhecida. Bean Validation usa mensagens públicas fixas, sem interpolar valores ou mensagens customizadas das constraints. O nome exposto é somente a propriedade raiz declarada no DTO: `attributes[chave]` vira `attributes` e `entries[0].label` vira `entries`. Chaves dinâmicas desaparecem por inteiro, inclusive quando contêm `]` ou pontos; caminhos sem raiz declarada viram `body`. O adaptador de Bean Validation também reduz o caminho antes de o Spring navegar pelas propriedades, evitando que uma chave com `]` seja interpretada como outro campo e transforme a entrada inválida em erro interno. O cliente decide por `code`.

`ApiExceptionHandler` mantém o status e os cabeçalhos das falhas MVC, incluindo `Allow` em 405, e fornece o envelope JSON. `ApiErrorController` aplica o mesmo formato aos despachos de erro do servlet em `/error` (configurável somente por `spring.web.error.path`), inclusive quando o cliente pede HTML. HEAD não possui corpo. O caminho fora do contexto `/api/v1` pertence ao container e não é coberto pelo controller da aplicação.

| HTTP | Código comum |
| --- | --- |
| 400 | `VALIDATION_ERROR` |
| 401 / 403 / 404 | `UNAUTHORIZED` / `FORBIDDEN` / `NOT_FOUND` |
| 405 / 406 / 415 | `METHOD_NOT_ALLOWED` / `NOT_ACCEPTABLE` / `UNSUPPORTED_MEDIA_TYPE` |
| 409 | Código de domínio conhecido; `CONFLICT` para falha HTTP genérica |
| 413 / 429 / 503 | `PAYLOAD_TOO_LARGE` / `RATE_LIMITED` / `SERVICE_UNAVAILABLE` |
| 500 | `INTERNAL_ERROR` |

Exceções anotadas com `@ResponseStatus` preservam o status, inclusive aliases `value`/`code` e causas anotadas. Uma `ResponseStatusException` encapsulada também preserva status e cabeçalhos HTTP; nunca seu `reason` ou mensagem técnica. As propriedades de erro usam o prefixo `spring.web.error.*` do Boot 4.2.

Outros erros 4xx usam `REQUEST_ERROR`; outros 5xx usam `INTERNAL_ERROR`, mantendo o status original. Exceções inesperadas viram 500 e não são copiadas nem registradas pelo advice, evitando vazamento de SQL, senha ou token em respostas ou logs da própria camada. Erros anteriores ao dispatcher e falhas de rede/container exigem tratamento próprio. A recusa CORS pré-existente acontece antes do advice e continua com a resposta padrão do Spring (403 texto); futuras cadeias de segurança/filtros precisam integrar seu próprio tratamento.

## Evidências e execução

```bash
/home/genissonemilio/.local/bin/codex-build -- ./mvnw --batch-mode --no-transfer-progress verify
```

`StrictInputsTest` cobre fronteiras de valores e os parsers. `ValidationHttpTest` inicia o servidor em porta aleatória e cobre DTO tipado, JSON estrito, limites, query/path, Bean Validation, conflitos conhecidos, exceções inesperadas com segredos fictícios, 404/405/406/415, cabeçalhos, `/error`, Optional, limites de `defaultValue`, chaves dinâmicas e HEAD. `CustomErrorPathHttpTest` verifica o despacho real de erro e HEAD com `spring.web.error.path=/falha`. Controllers de prova usam `/__validation` somente no classpath de testes. Os testes existentes de saúde e inicialização do JAR continuam válidos. Não há teste físico do app, consulta a provedor ou integração com PostgreSQL nesta entrega.

Referências oficiais utilizadas: [JSON no Spring Boot 4.2](https://docs.spring.io/spring-boot/reference/features/json.html), [aplicações servlet e erros](https://docs.spring.io/spring-boot/reference/web/servlet.html) e [tratamento de exceções do Spring MVC](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-rest-exceptions.html), [semântica de RequestParam.defaultValue](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/web/bind/annotation/RequestParam.html) e [propriedades do Boot 4.2](https://docs.spring.io/spring-boot/appendix/application-properties/index.html). As assinaturas foram conferidas também nos JARs das dependências resolvidas pelo projeto.
