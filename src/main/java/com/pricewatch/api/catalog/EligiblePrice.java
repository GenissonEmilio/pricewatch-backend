package com.pricewatch.api.catalog;

import java.time.Instant;
import java.util.UUID;

/**
 * Menor preço elegível de uma variante no instante da leitura: a oferta mais barata entre as aprovadas,
 * em estoque, com preço em BRL e observação fresca. A oferta pode mudar; o productId, não.
 */
public record EligiblePrice(UUID offerId, int priceCents, String currency, Instant observedAt, Instant validUntil) {}
