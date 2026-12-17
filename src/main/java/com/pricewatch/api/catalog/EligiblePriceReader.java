package com.pricewatch.api.catalog;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Leitura do menor preço elegível para os módulos de B1 (avaliação de alertas). Usa a mesma consulta de
 * GET /products/{id}, então o app e o alerta nunca veem regras diferentes. Participa da transação de quem
 * chama, quando houver.
 */
@Component
public class EligiblePriceReader {
    private final ProductSearchRepository products;
    private final Clock clock;

    public EligiblePriceReader(ProductSearchRepository products, Clock clock) {
        this.products = products;
        this.clock = clock;
    }

    /**
     * Vazio quando a variante não tem oferta elegível agora, ou quando não existe ou não está publicada.
     * Ausência de preço não dispara nem rearma alerta (contrato, seção de alertas).
     */
    @Transactional(readOnly = true)
    public Optional<EligiblePrice> lowestEligiblePrice(UUID productId) {
        return lowestEligiblePrice(productId, clock.instant());
    }

    @Transactional(readOnly = true)
    public Optional<EligiblePrice> lowestEligiblePrice(UUID productId, Instant asOf) {
        return products.findPublished(productId, asOf).flatMap(ProductSummary::lowestEligiblePrice);
    }
}
