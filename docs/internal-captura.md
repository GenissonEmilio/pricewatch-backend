# Contrato entre coleta, preços e alertas

## Acesso à fonte e execução periódica

A fonte real escolhida na [BE-027](https://github.com/GenissonEmilio/pricewatch-backend/issues/24) é o [Open Prices](OPEN_PRICES.md), com o acesso, os limites e a cobertura registrados. Para cada nova fonte, B2 registra o provedor escolhido, modo de autenticação, evidência sanitizada de acesso, paginação, limites, confiabilidade das datas, domínios autorizados e cobertura de identificação de variante e vendedor. As credenciais ficam na configuração do servidor. O coletor permanece desabilitado enquanto fonte e limites de produção não estiverem configurados.

B1 executa a rotina da BE-030 em intervalos configurados por fonte, com um lease persistido por fonte, renovação e identificador crescente de posse. Escritas de checkpoint e capturas de um processo cujo lease expirou são rejeitadas mesmo que o processo volte a responder. Cada execução limita páginas, itens e tempo. A chamada do provedor fica fora de transações de captura, recebe timeout e respeita limitação de taxa, inclusive o período informado pelo provedor.

O coletor aplica backoff exponencial com jitter e teto configurável para falhas transitórias. Um `429` espera pelo menos o `Retry-After`. Erro de acesso suspende a coleta da fonte até correção operacional. Respostas inválidas ficam sinalizadas para investigação e não alteram dados correntes. Os logs registram fonte, execução, cursor sanitizado, contagens e categoria de falha sem segredos ou payloads brutos.

Para retomada após falha, a execução registra a página normalizada com ID estável e a chave das observações antes de iniciar as capturas. Retentar um lote pendente usa o mesmo conteúdo normalizado, inclusive `fetchedAt`. O cursor avança após persistir as capturas aceitas e registrar itens pendentes de mapeamento ou inválidos. Uma leitura nova começa em outra execução, com nova identificação; quando a fonte oferece um ID imutável de observação, usa-se esse ID para reusar a mesma captura mesmo entre execuções. A captura automática e a escrita administrativa usam a mesma fronteira transacional.

## Implementação

`PriceCaptureService` grava a observação e atualiza a oferta em uma transação. Quando a observação se torna a atual, chama `AlertEvaluationService.evaluate(productId, triggerSnapshotId, evaluatedAt)`. O avaliador consulta o menor preço elegível pelo mesmo leitor usado pelo catálogo, no contexto da transação, e registra estado e notificação juntos.

O agendador recebe um `PriceSourceAdapter` para a fonte habilitada, coordena a execução pelo lease persistente e retoma páginas pendentes. O adaptador do Open Prices foi [homologado com preços reais](OPEN_PRICES.md#homologar-com-preços-reais). O do Mercado Livre aguarda um aplicativo autorizado.

## Ativação de uma fonte autorizada

Registre um bean `PriceSourceAdapter` com o código da fonte e cadastre a mesma fonte em `sources`, com `enabled`, `validity_seconds` e `allowed_hosts`. O adaptador aplica os hosts permitidos e o timeout a toda chamada, inclusive redirecionamentos. Credenciais e conteúdo bruto da resposta permanecem no adaptador. Os cursores são opacos e precisam ser seguros para persistência.

Depois de confirmar os limites da fonte, configure as propriedades abaixo para cada código em `pricewatch.collector.sources.<codigo>`. Os intervalos aceitam durações no formato ISO 8601.

| Propriedade | Finalidade |
| --- | --- |
| `interval` | Intervalo mínimo contado do fim da execução. |
| `max-run-duration` | Orçamento de tempo para consultas e processamento da execução. |
| `request-timeout` | Tempo máximo de uma chamada. |
| `min-request-interval` | Intervalo mínimo entre chamadas, preservado em todas as instâncias. |
| `retry-base-delay`, `retry-max-delay` | Faixa local do backoff. Um `Retry-After` pode exigir atraso superior ao teto local. |
| `max-pages`, `max-items`, `max-attempts` | Limites de páginas e itens por execução e de tentativas por página. |

A aplicação consulta as fontes configuradas em `pricewatch.collector.poll-interval`, com padrão de um segundo. Sem adaptador registrado, configuração e fonte ativa com hosts permitidos, o agendamento fica inativo para aquele código. Os adaptadores do [Open Prices](OPEN_PRICES.md#ligar-a-fonte) e do [Mercado Livre](MERCADO_LIVRE.md#configurar-o-ambiente-de-homologação) exigem habilitação explícita.

Um anúncio válido sem vínculo aprovado entra uma única vez em `offers` como `pending_review`, com o GTIN, o modelo e os atributos informados pela fonte, e aguarda a [revisão administrativa](CONTRATO_API.md#manutenção-do-catálogo). Nenhum preço é gravado antes da aprovação. A execução conta esses itens em `items_pending_mapping`.

Depois de corrigir uma falha de acesso, a operação libera a fonte limpando `collector_leases.suspended_at` para o `source_id` correspondente. `next_attempt_at` continua aplicando o intervalo. Consulte `collector_runs` para conferir a última execução e a categoria de falha.

## Interfaces de referência

As assinaturas ilustram as fronteiras em Java 21 para os serviços do Spring Boot. `Observation` e `Snapshot` representam os campos de domínio do [OpenAPI](openapi.yaml). B1 e B2 decidem injeção e armazenamento junto da implementação. A coordenação em JPA deve usar uma única transação compartilhada pelo serviço de captura e pelo avaliador.

```java
record OfferObservation(
    String listingExternalId, Optional<String> sellerExternalId, String sellerName,
    Optional<String> observationExternalId, Optional<String> gtin,
    Optional<String> model, Map<String, String> variantAttributes,
    Observation observation
) {}

sealed interface ProviderResult {
    record Page(List<OfferObservation> items, Optional<String> nextCursor)
        implements ProviderResult {}
    record RateLimited(Optional<Duration> retryAfter) implements ProviderResult {}
    record Unavailable(boolean retryable) implements ProviderResult {}
    record AccessDenied() implements ProviderResult {}
    record InvalidResponse() implements ProviderResult {}
}

// B2 implementa um adaptador por fonte. O cursor é opaco para B1.
interface PriceSourceAdapter {
    String sourceCode();
    ProviderResult fetchPage(Optional<String> cursor, int limit, Duration timeout);
}

sealed interface OfferMapping {
    record Approved(UUID productId, UUID offerId) implements OfferMapping {}
    record PendingReview() implements OfferMapping {}
}

interface OfferMappingResolver {
    OfferMapping resolve(String sourceCode, OfferObservation candidate);
}

record EligibleProductPrice(
    UUID productId, UUID offerId, int priceCents, String currency,
    Instant observedAt, Instant validUntil
) {}

sealed interface ProductPriceResult {
    record NotFound() implements ProductPriceResult {}
    record Found(Optional<EligibleProductPrice> bestPrice) implements ProductPriceResult {}
}

interface ProductPricingReader {
    ProductPriceResult getCurrentPrice(UUID productId, Instant asOf);
}

sealed interface CaptureOrigin {
    record Collector(String sourceCode, long leaseVersion) implements CaptureOrigin {}
    record Admin(UUID adminUserId, String reason) implements CaptureOrigin {}
}

record CaptureCommand(
    UUID offerId, String idempotencyKey, Observation observation, CaptureOrigin origin
) {}

record FieldError(String field, String message) {}

sealed interface CaptureResult {
    record Created(Snapshot snapshot) implements CaptureResult {}
    record Replayed(Snapshot snapshot) implements CaptureResult {}
    record IdempotencyConflict() implements CaptureResult {}
    record NotFound() implements CaptureResult {}
    record InvalidObservation(List<FieldError> fields) implements CaptureResult {}
    record LeaseLost() implements CaptureResult {}
}

interface PriceCaptureWriter {
    CaptureResult capture(CaptureCommand command);
}

// O serviço de captura chama a implementação de B1 na transação JPA ativa.
interface AlertEvaluator {
    void evaluate(
        UUID productId,
        UUID triggerSnapshotId,
        Instant evaluatedAt,
        Optional<EligibleProductPrice> bestPrice
    );
}
```

## Regras da fronteira transacional

1. Validar a observação, autorização ou posse do lease e o vínculo vigente com a variante. A chave do anúncio é `(sourceCode, listingExternalId, sellerExternalId)`. Quando a fonte não informa `sellerExternalId`, a chave usa a string vazia nessa posição. Se o identificador do vendedor aparecer em uma captura posterior, a associação com o anúncio já cadastrado exige revisão e preserva o histórico. A equivalência considera atributos conhecidos; ambiguidades ficam pendentes para B2.
2. Adquirir o controle concorrente por produto, compartilhado com mudanças de estado e alvo de alertas. Registrar a chave pela oferta e pelo tipo de origem com unicidade no banco. Comparar conteúdo canônico dos campos normalizados e, no administrativo, o motivo. Numa repetição, a captura existente é devolvida; conflito de conteúdo não grava nada.
3. Se houver ID imutável de observação do provedor, reutilizar os campos da primeira ingestão daquela observação para comparar a repetição. Um novo `fetchedAt` para o mesmo fato não é uma mudança de preço. Mudanças incompatíveis no conteúdo de um ID imutável ficam registradas como conflito. Sem ID imutável do provedor, derivar a chave em formato estável a partir da execução, página persistida e anúncio. Assim a mesma tentativa reprocessa a mesma observação, e leituras futuras da mesma oferta podem produzir novas capturas.
4. Gravar a captura com os dados de origem daquele momento. Se ela promover a última observação da oferta, chamar o avaliador de B1 no mesmo contexto transacional. O avaliador consulta o menor preço elegível pelo leitor do catálogo. Uma captura antiga entra apenas no histórico. Preço, estado do alerta e notificações confirmam juntos. Falha do avaliador reverte toda a gravação.
5. A transação é curta e não chama provedor ou serviço de notificações externas. As notificações internas possuem garantia de unicidade para o par alerta × captura que disparou. Integração push futura consome a notificação registrada depois da confirmação.

A política de coleta pode ser conferida com um adaptador simulado em testes de paginação, intervalo, backoff, rejeição de lease e retomada. A prova de rollback e unicidade sob concorrência usa PostgreSQL. O aceite da fonte exige uma chamada autorizada real com evidência sanitizada.
