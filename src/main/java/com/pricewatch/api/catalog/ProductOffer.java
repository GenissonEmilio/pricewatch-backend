package com.pricewatch.api.catalog;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Oferta aprovada de uma variante com a última observação aceita. Vendedor (loja) e fonte (provedor) são
 * entidades próprias; a marca do produto nunca aparece aqui.
 */
public record ProductOffer(UUID id, UUID productId, Seller seller, Source source, Observation latest,
                           Instant validUntil, OfferEligibility.Freshness freshness, boolean eligible,
                           Collection collection) {

    public record Seller(UUID id, String name) {}

    public record Source(String code, String name) {}

    /** Situação da última coleta da fonte. Uma falha explica por que o preço não foi atualizado. */
    public record Collection(CollectionStatus status, Optional<Instant> lastSuccessAt) {}

    public enum CollectionStatus {
        NOT_COLLECTED, OK, FAILED, SUSPENDED
    }
}
