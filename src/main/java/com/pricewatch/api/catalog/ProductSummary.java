package com.pricewatch.api.catalog;

import java.time.Instant;
import java.util.Optional;
import java.util.SortedMap;
import java.util.UUID;

/** Variante publicada com o menor preço elegível no instante da consulta, se houver. */
public record ProductSummary(UUID id, String name, Optional<String> brand, Optional<String> imageUrl, UUID categoryId,
                             SortedMap<String, String> variantAttributes, Optional<LowestPrice> lowestEligiblePrice) {

    public record LowestPrice(UUID offerId, int priceCents, String currency, Instant observedAt, Instant validUntil) {}
}
