package com.pricewatch.api.catalog;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Identidade estável de uma variante publicada. O nome exibido não participa:
 * dois anúncios com o mesmo título e armazenamento diferente são variantes diferentes.
 */
public record VariantIdentity(UUID categoryId, Optional<String> brand, Optional<String> model,
                              VariantAttributes attributes) {
    private static final String KEY_VERSION = "v1";
    private static final int MAX_BRAND_LENGTH = 120;
    private static final int MAX_MODEL_LENGTH = 160;

    public VariantIdentity {
        Objects.requireNonNull(categoryId, "categoryId");
        brand = clean(brand, "Marca", MAX_BRAND_LENGTH);
        model = clean(model, "Modelo", MAX_MODEL_LENGTH);
        Objects.requireNonNull(attributes, "attributes");
        if (model.isEmpty() && attributes.isEmpty()) {
            throw new IllegalArgumentException(
                    "A variante precisa de modelo ou atributos; o nome do produto não identifica a variante.");
        }
    }

    /** Valor de products.equivalence_key: SHA-256 em hexadecimal, com 64 caracteres. */
    public String equivalenceKey() {
        String canonical = Canonical.encode(KEY_VERSION)
                + Canonical.encode(categoryId.toString())
                + Canonical.encode(brand.map(Canonical::fold).orElse(""))
                + Canonical.encode(model.map(Canonical::fold).orElse(""))
                + Canonical.encode(attributes.canonicalForm());
        return Canonical.sha256Hex(canonical);
    }

    private static Optional<String> clean(Optional<String> value, String label, int maxLength) {
        Objects.requireNonNull(value, label);
        Optional<String> cleaned = value.map(Canonical::collapse).filter(text -> !text.isEmpty());
        if (cleaned.filter(text -> text.length() > maxLength).isPresent()) {
            throw new IllegalArgumentException(label + " deve ter até " + maxLength + " caracteres.");
        }
        return cleaned;
    }
}
