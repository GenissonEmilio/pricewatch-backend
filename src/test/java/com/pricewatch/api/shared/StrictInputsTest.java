package com.pricewatch.api.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.pricewatch.api.shared.validation.AmountCents;
import com.pricewatch.api.shared.validation.PageSize;
import com.pricewatch.api.shared.validation.PriceCents;
import com.pricewatch.api.shared.validation.StrictInputs;
import jakarta.validation.Validation;
import jakarta.validation.constraints.NotNull;
import org.junit.jupiter.api.Test;

class StrictInputsTest {
    record Price(@NotNull @PriceCents Long value) {}
    record Amount(@NotNull @AmountCents Long value) {}
    record Size(@NotNull @PageSize Integer value) {}

    @Test
    void validatesMoneyAndPaginationBoundariesWithoutRoundingOrOverflow() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertThat(validator.validate(new Price(1L))).isEmpty();
            assertThat(validator.validate(new Price(2147483647L))).isEmpty();
            for (Long value : new Long[]{null, -1L, 0L, 2147483648L}) {
                assertThat(validator.validate(new Price(value))).isNotEmpty();
            }
            assertThat(validator.validate(new Amount(0L))).isEmpty();
            assertThat(validator.validate(new Amount(2147483647L))).isEmpty();
            assertThat(validator.validate(new Amount(-1L))).isNotEmpty();
            assertThat(validator.validate(new Amount(2147483648L))).isNotEmpty();
            assertThat(validator.validate(new Size(1))).isEmpty();
            assertThat(validator.validate(new Size(50))).isEmpty();
            assertThat(validator.validate(new Size(0))).isNotEmpty();
            assertThat(validator.validate(new Size(51))).isNotEmpty();
        }
    }

    @Test
    void parsesOnlyCanonicalUuidAndExplicitBooleanOrIntegerText() {
        assertThat(StrictInputs.uuid("A0000000-0000-4000-8000-000000000001").toString())
                .isEqualTo("a0000000-0000-4000-8000-000000000001");
        for (String value : new String[]{null, "", "1-1-1-1-1", "a0000000000040008000000000000001",
                "oAAAAAAAAACAAAAAAAAAAQ==", " a0000000-0000-4000-8000-000000000001"}) {
            assertThatIllegalArgumentException().isThrownBy(() -> StrictInputs.uuid(value));
        }
        assertThat(StrictInputs.bool("true")).isTrue();
        assertThat(StrictInputs.bool("false")).isFalse();
        for (String value : new String[]{null, "", "TRUE", "True", "1", "0", "on", "yes", " false "}) {
            assertThatIllegalArgumentException().isThrownBy(() -> StrictInputs.bool(value));
        }
        assertThat(StrictInputs.integer("2147483647")).isEqualTo(Integer.MAX_VALUE);
        assertThat(StrictInputs.longInteger("9223372036854775807")).isEqualTo(Long.MAX_VALUE);
        for (String value : new String[]{null, "", "1.0", "1e1", " 1", "+1", "01", "2147483648"}) {
            assertThatIllegalArgumentException().isThrownBy(() -> StrictInputs.integer(value));
        }
        assertThatIllegalArgumentException().isThrownBy(() -> StrictInputs.longInteger("9223372036854775808"));
        for (String secret : new String[]{"987654321098765432109876543210", "FAKE_SECRET"}) {
            assertThatIllegalArgumentException().isThrownBy(() -> StrictInputs.integer(secret))
                    .withMessageNotContaining(secret).withNoCause();
            assertThatIllegalArgumentException().isThrownBy(() -> StrictInputs.longInteger(secret))
                    .withMessageNotContaining(secret).withNoCause();
        }
    }
}
