package com.pricewatch.api.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VariantIdentityTest {
    private static final UUID PHONES = new UUID(0, 1);
    private static final UUID TABLETS = new UUID(0, 2);

    @Test
    void normalizesAttributesWithoutLosingDisplayText() {
        var raw = new LinkedHashMap<String, String>();
        raw.put(" Storage ", "  256   GB ");
        raw.put("color", "Azul\tMeia-noite");

        VariantAttributes attributes = VariantAttributes.of(raw);

        assertThat(attributes.asMap()).containsExactly(
                Map.entry("color", "Azul Meia-noite"), Map.entry("storage", "256 GB"));
        assertThat(attributes).isEqualTo(VariantAttributes.of(Map.of("STORAGE", "256 gb", "Color", "azul meia-noite")));
        assertThat(VariantAttributes.of(Map.of())).isSameAs(VariantAttributes.NONE);
    }

    @Test
    void rejectsInvalidOrDuplicatedAttributes() {
        assertThatIllegalArgumentException().isThrownBy(() -> VariantAttributes.of(Map.of("cor ", "azul", "COR", "verde")));
        assertThatIllegalArgumentException().isThrownBy(() -> VariantAttributes.of(Map.of("1cor", "azul")));
        assertThatIllegalArgumentException().isThrownBy(() -> VariantAttributes.of(Map.of("cor", "   ")));
        assertThatIllegalArgumentException().isThrownBy(() -> VariantAttributes.of(Map.of("cor", "x".repeat(121))));
    }

    @Test
    void sameVariantProducesSameKeyRegardlessOfFormatting() {
        VariantIdentity first = phone(" Apple ", "iPhone 15", Map.of("storage", "128 GB", "color", "Preto"));
        VariantIdentity second = phone("apple", "IPHONE   15", Map.of("Color", "preto", "storage", "128 gb"));

        assertThat(first.equivalenceKey()).isEqualTo(second.equivalenceKey()).hasSize(64).matches("[0-9a-f]{64}");
    }

    @Test
    void attributesCategoryBrandAndModelSeparateVariants() {
        String base = phone("Apple", "iPhone 15", Map.of("storage", "128 GB")).equivalenceKey();

        assertThat(phone("Apple", "iPhone 15", Map.of("storage", "256 GB")).equivalenceKey()).isNotEqualTo(base);
        assertThat(phone("Apple", "iPhone 15", Map.of("storage", "128 GB", "condition", "usado")).equivalenceKey())
                .isNotEqualTo(base);
        assertThat(phone("Samsung", "iPhone 15", Map.of("storage", "128 GB")).equivalenceKey()).isNotEqualTo(base);
        assertThat(phone("Apple", "iPhone 15 Pro", Map.of("storage", "128 GB")).equivalenceKey()).isNotEqualTo(base);
        assertThat(new VariantIdentity(TABLETS, Optional.of("Apple"), Optional.of("iPhone 15"),
                VariantAttributes.of(Map.of("storage", "128 GB"))).equivalenceKey()).isNotEqualTo(base);
    }

    @Test
    void encodingDoesNotLetPartsBleedIntoEachOther() {
        VariantIdentity brandHeavy = new VariantIdentity(PHONES, Optional.of("ab"), Optional.of("c"), VariantAttributes.NONE);
        VariantIdentity modelHeavy = new VariantIdentity(PHONES, Optional.of("a"), Optional.of("bc"), VariantAttributes.NONE);
        VariantIdentity noBrand = new VariantIdentity(PHONES, Optional.empty(), Optional.of("abc"), VariantAttributes.NONE);

        assertThat(brandHeavy.equivalenceKey()).isNotEqualTo(modelHeavy.equivalenceKey())
                .isNotEqualTo(noBrand.equivalenceKey());
    }

    @Test
    void nameAloneCannotIdentifyAVariant() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new VariantIdentity(PHONES, Optional.of("Apple"), Optional.of("   "), VariantAttributes.NONE));
        assertThat(new VariantIdentity(PHONES, Optional.of(" "), Optional.of("A15"), VariantAttributes.NONE).brand())
                .isEmpty();
        assertThatIllegalArgumentException().isThrownBy(() ->
                new VariantIdentity(PHONES, Optional.empty(), Optional.of("m".repeat(161)), VariantAttributes.NONE));
    }

    private static VariantIdentity phone(String brand, String model, Map<String, String> attributes) {
        return new VariantIdentity(PHONES, Optional.of(brand), Optional.of(model), VariantAttributes.of(attributes));
    }
}
