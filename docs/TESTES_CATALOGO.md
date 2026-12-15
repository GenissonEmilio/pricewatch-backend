# Testes do catálogo, ofertas e histórico

Mapa das regras de `GET /products`, `GET /products/{id}`, `GET /products/{id}/offers`, `GET /products/{id}/price-history`, `GET /categories` e do leitor de preço do B1 (`EligiblePriceReader`) para os testes que as verificam. Todos rodam por HTTP real contra PostgreSQL 17 (Testcontainers), com relógio fixo. Nenhum usa provedor de preços: as capturas são gravadas pelo próprio teste. Isso valida a API e o banco isoladamente, não o fluxo com o app (ver [VALIDACAO_RELEASE.md](VALIDACAO_RELEASE.md)).

```bash
./mvnw test -Dtest='ProductCatalogHttpTest,PriceHistoryHttpTest,ThreeStoresScenarioHttpTest'
./mvnw verify   # inclui CatalogQueryPlansIT (planos em volume) e DatabaseMigrationsIT
```

## Cenário de três lojas (BE-020)

`ThreeStoresScenarioHttpTest` monta um caso parecido com o uso real e confere as quatro leituras juntas:

- **Variantes:** duas do mesmo modelo, *Alfa A15* 128 GB e 256 GB, com chaves de equivalência calculadas por `VariantIdentity`, e um fone sem ofertas.
- **Lojas e fontes:** Loja Norte e Loja Sul na Fonte A, Loja Centro na Fonte B.
- **Ofertas do 128 GB:** Norte R$ 1.899,00, Sul R$ 1.849,00 (com frete cotado) e Centro R$ 1.999,00.
- **Ofertas que não podem baixar o preço do 128 GB:** o 256 GB a R$ 1.799,00, um anúncio pendente a R$ 999,00 e uma oferta em USD.
- **Histórico do 128 GB:** capturas de 1 hora até 95 dias atrás, incluindo uma a 30 dias menos 1 hora e outra a 31 dias.

| Regra | Teste |
| --- | --- |
| Menor preço vem só das lojas da própria variante; oferta de outra variante, pendente ou em outra moeda não altera | `lowestPriceComesFromTheThreeStoresOfTheSameVariantOnly` |
| Lista, detalhe e leitor do B1 dão a mesma oferta e o mesmo preço | `assertLowest`, usado nos testes de preço |
| Total conta variantes, não ofertas; ordem pelo menor preço | `listingCountsVariantsNotOffersAndOrdersByLowestPrice` |
| Faixa de preço inclusiva e comparada com o menor preço; sem preço elegível fica fora com filtro | `priceFiltersAreInclusiveAndUseEachVariantsLowestPrice` |
| Busca por texto separa as variantes | `textSearchSeparatesTheVariants` |
| Ofertas mostram as três lojas, fontes e o total com frete | `offersShowTheThreeStoresOfTheVariant` |
| Captura de 31 dias fica fora dos 30 e entra nos 60; 95 dias fica fora de todas; filtro por oferta | `historyPeriodsKeepOldCapturesOutOfTheShorterWindows` |
| Histórico de uma variante não mostra capturas da outra | `historyOfOneVariantNeverShowsCapturesOfTheOther` |
| Uma captura nova mais barata troca a oferta do menor preço e a ordem, sem trocar a variante | `aNewCheaperCaptureMovesTheLowestPriceWithoutChangingTheVariant` |
| Variantes têm identidades e atributos distintos | `variantsHaveDistinctIdentitiesAndAttributes` |

Os testes detectam regressões. Na BE-020 foram introduzidos dois erros de propósito, depois desfeitos:

- Janela do histórico 2 dias maior: o teste de períodos falhou, porque a captura de 31 dias entrou nos 30.
- Elegibilidade sem a condição de BRL: 4 testes falharam, porque o preço em USD virou o menor do 256 GB.

## Regras isoladas

| Regra | Teste |
| --- | --- |
| Busca sem maiúsculas e acentos; `%`, `_` e `\` como texto; rascunho fora | `ProductCatalogHttpTest.searchIgnoresCaseAndAccentsAndTreatsWildcardsAsText` |
| Elegibilidade: USD, sem estoque, expirada, pendente, sem preço e captura antiga substituída não contam | `ProductCatalogHttpTest.lowestPriceIgnoresIneligibleOffersAndBreaksTiesByOfferId` |
| Empate de preço: menor ID de oferta escolhe o menor preço e `productId` desempata a lista | `ProductCatalogHttpTest.ordersByLowestEligiblePriceThenIdWithProductsWithoutPriceLast` |
| Paginação estável, página além do fim com total | `ProductCatalogHttpTest.paginatesWithAStableOrderAndCountsProductsNotOffers`, `PriceHistoryHttpTest.paginatesWithAStableOrder` |
| Campos do contrato com `null` explícito | `ProductCatalogHttpTest.returnsTheContractFieldsWithExplicitNulls`, `offerCarriesSellerSourceAndTheOriginalObservation` |
| 404 para variante inexistente ou não publicada; 200 sem preço | `ProductCatalogHttpTest.detailDistinguishesAProductWithoutValidOfferFromAnUnknownId`, `PriceHistoryHttpTest.productWithoutCapturesIsEmptyAndUnknownOrUnpublishedIsNotFound` |
| Entradas inválidas (preço, página, `days`, UUID) | `ProductCatalogHttpTest.invalidFiltersReturnTheValidationEnvelope`, `PriceHistoryHttpTest.invalidParametersAreRejected` |
| Limites exatos da janela (`agora - 30d` entra, 1 s antes não), pontos futuros fora, mesmo instante desempatado por ID | `PriceHistoryHttpTest.defaultWindowIsThirtyDaysInclusiveOrderedByObservedAtThenIdDescending`, `sixtyAndNinetyDaysWidenTheWindowWithoutPointsAfterNow` |
| Remapeamento não move pontos antigos; nome da loja da captura | `PriceHistoryHttpTest.offerFilterSeparatesTheSeries`, `eachPointCarriesItsOfferStoreAndTheRecordedObservation` |
| Categorias por nome e ID | `ProductCatalogHttpTest.categoriesArePagedByNameThenId` |
| As duas estratégias de menor preço dão o mesmo resultado; planos usam os índices | `CatalogQueryPlansIT` (ver [MODELO_DADOS.md](MODELO_DADOS.md#planos-de-consulta-medidos-be-018)) |
| Regras de domínio sem banco (frescor, elegibilidade, ordem das capturas, identidade) | `OfferEligibilityTest`, `ObservationTest`, `ObservationRankTest`, `VariantIdentityTest` |
