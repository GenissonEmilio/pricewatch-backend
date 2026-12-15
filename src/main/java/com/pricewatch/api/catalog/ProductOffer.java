package com.pricewatch.api.catalog;

import java.time.Instant;
import java.util.UUID;

/**
 * Oferta aprovada de uma variante com a última observação aceita. Vendedor (loja) e fonte (provedor) são
 * entidades próprias; a marca do produto nunca aparece aqui.
 */
public record ProductOffer(UUID id, UUID productId, Seller seller, Source source, Observation latest,
                           Instant validUntil, OfferEligibility.Freshness freshness, boolean eligible) {

    public record Seller(UUID id, String name) {}

    public record Source(String code, String name) {}
}
