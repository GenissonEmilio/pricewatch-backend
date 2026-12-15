package com.pricewatch.api.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class ListingKeyTest {
    @Test
    void missingSellerUsesEmptyStringLikeTheContract() {
        ListingKey key = ListingKey.of("loja-exemplo", "MLB123", Optional.empty());

        assertThat(key).isEqualTo(new ListingKey("loja-exemplo", "MLB123", ""));
        assertThat(key.hasSellerIdentity()).isFalse();
    }

    @Test
    void keepsExternalIdentifiersExactly() {
        ListingKey key = ListingKey.of("fonte_1", "Abc-01", Optional.of("Vendedor 9"));

        assertThat(key.listingExternalId()).isEqualTo("Abc-01");
        assertThat(key).isNotEqualTo(ListingKey.of("fonte_1", "abc-01", Optional.of("Vendedor 9")));
    }

    @Test
    void sellerAppearingLaterRequiresReviewInsteadOfSilentMerge() {
        ListingKey anonymous = ListingKey.of("fonte", "L1", Optional.empty());
        ListingKey identified = ListingKey.of("fonte", "L1", Optional.of("S1"));

        assertThat(anonymous).isNotEqualTo(identified);
        assertThat(anonymous.requiresSellerReview(identified)).isTrue();
        assertThat(identified.requiresSellerReview(anonymous)).isFalse();
        assertThat(anonymous.requiresSellerReview(ListingKey.of("fonte", "L2", Optional.of("S1")))).isFalse();
        assertThat(anonymous.requiresSellerReview(ListingKey.of("outra", "L1", Optional.of("S1")))).isFalse();
    }

    @Test
    void rejectsInvalidParts() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ListingKey("Fonte", "L1", ""));
        assertThatIllegalArgumentException().isThrownBy(() -> new ListingKey("fonte", " ", ""));
        assertThatIllegalArgumentException().isThrownBy(() -> new ListingKey("fonte", "L\n1", ""));
        assertThatIllegalArgumentException().isThrownBy(() -> new ListingKey("fonte", "x".repeat(256), ""));
        assertThatIllegalArgumentException().isThrownBy(() -> new ListingKey("fonte", "L1", "  "));
    }
}
