package com.pricewatch.api.catalog;

import java.util.Map;
import java.util.Optional;

/**
 * O que a fonte informou para identificar a variante de um anúncio. Ajuda a revisão e acusa divergência,
 * mas não aprova um vínculo: o mesmo GTIN pode aparecer em anúncio usado, recondicionado ou em kit.
 */
public record ListingEvidence(Optional<Gtin> gtin, Optional<String> model, VariantAttributes attributes) {
    private static final int MAX_MODEL_LENGTH = 160;
    private static final int MAX_ATTRIBUTES = 30;

    public static final ListingEvidence NONE =
            new ListingEvidence(Optional.empty(), Optional.empty(), VariantAttributes.NONE);

    /** Dado opcional do provedor: o que vier inválido é descartado, sem recusar a observação de preço. */
    public static ListingEvidence lenient(String gtin, String model, Map<String, String> attributes) {
        return new ListingEvidence(parseGtin(gtin), cleanModel(model), parseAttributes(attributes));
    }

    /** Verdadeiro quando um dado presente nos dois lados é diferente. Dado ausente não é divergência. */
    public boolean contradicts(Optional<Gtin> productGtin, Optional<String> productModel,
                               VariantAttributes productAttributes) {
        return differs(gtin.map(Gtin::value), productGtin.map(Gtin::value))
                || differs(model, productModel)
                || attributes.asMap().entrySet().stream().anyMatch(entry -> differs(Optional.of(entry.getValue()),
                        Optional.ofNullable(productAttributes.asMap().get(entry.getKey()))));
    }

    /** "128GB" e "128 GB" são o mesmo valor; "128 GB" e "256 GB" não são. */
    private static boolean differs(Optional<String> listing, Optional<String> product) {
        return listing.isPresent() && product.isPresent()
                && !compact(listing.get()).equals(compact(product.get()));
    }

    private static String compact(String value) {
        return Canonical.fold(value).replace(" ", "");
    }

    private static Optional<Gtin> parseGtin(String value) {
        try {
            return value == null ? Optional.empty() : Optional.of(Gtin.parse(value));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private static Optional<String> cleanModel(String value) {
        return Optional.ofNullable(value).filter(ListingEvidence::printable).map(Canonical::collapse)
                .filter(text -> !text.isEmpty() && text.length() <= MAX_MODEL_LENGTH);
    }

    private static VariantAttributes parseAttributes(Map<String, String> values) {
        if (values == null || values.size() > MAX_ATTRIBUTES
                || !values.values().stream().allMatch(value -> value != null && printable(value))) {
            return VariantAttributes.NONE;
        }
        try {
            return VariantAttributes.of(values);
        } catch (IllegalArgumentException invalid) {
            return VariantAttributes.NONE;
        }
    }

    private static boolean printable(String value) {
        return value.chars().noneMatch(Character::isISOControl);
    }
}
