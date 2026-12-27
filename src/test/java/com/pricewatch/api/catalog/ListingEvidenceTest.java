package com.pricewatch.api.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ListingEvidenceTest {
    private static final Optional<Gtin> GTIN = Optional.of(Gtin.parse("4006381333931"));

    @Test
    void differentStorageConditionKitModelOrGtinContradictTheVariant() {
        var product = VariantAttributes.of(Map.of("storage", "128 GB", "condition", "novo", "kit", "sem kit"));
        assertThat(contradicts(Map.of("storage", "128gb", "condition", "Novo"), product)).isFalse();
        assertThat(contradicts(Map.of("storage", "256 GB"), product)).isTrue();
        assertThat(contradicts(Map.of("condition", "usado"), product)).isTrue();
        assertThat(contradicts(Map.of("kit", "com capa"), product)).isTrue();
        assertThat(ListingEvidence.lenient(null, "A16", Map.of())
                .contradicts(GTIN, Optional.of("A15"), product)).isTrue();
        assertThat(ListingEvidence.lenient("036000291452", null, Map.of())
                .contradicts(GTIN, Optional.empty(), product)).isTrue();
    }

    @Test
    void missingDataIsNotAContradictionAndInvalidDataIsDiscarded() {
        assertThat(contradicts(Map.of("color", "azul"), VariantAttributes.NONE)).isFalse();
        var withNull = new HashMap<String, String>();
        withNull.put("storage", null);
        assertThat(ListingEvidence.lenient("123", " ", withNull)).isEqualTo(ListingEvidence.NONE);
        assertThat(ListingEvidence.lenient(null, null, null)).isEqualTo(ListingEvidence.NONE);
    }

    private static boolean contradicts(Map<String, String> listing, VariantAttributes product) {
        return ListingEvidence.lenient("4006381333931", "a15", listing)
                .contradicts(GTIN, Optional.of("A15"), product);
    }
}
