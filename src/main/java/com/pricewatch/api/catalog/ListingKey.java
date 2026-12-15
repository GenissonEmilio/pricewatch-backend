package com.pricewatch.api.catalog;

import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Chave do anúncio na fonte: (sourceCode, listingExternalId, sellerExternalId).
 * Sem identificador de vendedor, a terceira posição é a string vazia, como no contrato.
 * Os identificadores externos são guardados exatamente como a fonte os envia.
 */
public record ListingKey(String sourceCode, String listingExternalId, String sellerExternalId) {
    public static final Pattern SOURCE_CODE = Pattern.compile("[a-z][a-z0-9_-]{0,63}");
    private static final int MAX_EXTERNAL_ID_LENGTH = 255;

    public ListingKey {
        Objects.requireNonNull(sourceCode, "sourceCode");
        Objects.requireNonNull(listingExternalId, "listingExternalId");
        Objects.requireNonNull(sellerExternalId, "sellerExternalId");
        if (!SOURCE_CODE.matcher(sourceCode).matches()) {
            throw new IllegalArgumentException("Código da fonte inválido.");
        }
        requireExternalId(listingExternalId, "anúncio");
        if (!sellerExternalId.isEmpty()) {
            requireExternalId(sellerExternalId, "vendedor");
        }
    }

    public static ListingKey of(String sourceCode, String listingExternalId, Optional<String> sellerExternalId) {
        return new ListingKey(sourceCode, listingExternalId, sellerExternalId.orElse(""));
    }

    public boolean hasSellerIdentity() {
        return !sellerExternalId.isEmpty();
    }

    /**
     * O vendedor apareceu numa captura posterior do mesmo anúncio. A associação não é automática:
     * o anúncio vai para revisão e o histórico da chave antiga é preservado.
     */
    public boolean requiresSellerReview(ListingKey later) {
        return !hasSellerIdentity() && later.hasSellerIdentity()
                && sourceCode.equals(later.sourceCode) && listingExternalId.equals(later.listingExternalId);
    }

    private static void requireExternalId(String value, String label) {
        if (value.isBlank() || value.length() > MAX_EXTERNAL_ID_LENGTH
                || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Identificador externo do " + label + " inválido.");
        }
    }
}
