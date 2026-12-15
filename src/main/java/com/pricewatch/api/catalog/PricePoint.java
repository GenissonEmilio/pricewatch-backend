package com.pricewatch.api.catalog;

import java.util.UUID;

/**
 * Uma captura do histórico com a loja e a fonte registradas nela. A loja vem do nome copiado na captura,
 * não do cadastro atual, para o histórico não mudar quando o vendedor for renomeado.
 */
public record PricePoint(UUID id, UUID offerId, ProductOffer.Seller seller, ProductOffer.Source source,
                         Observation observation) {}
