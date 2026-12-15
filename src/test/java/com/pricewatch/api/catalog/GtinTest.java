package com.pricewatch.api.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class GtinTest {
    @Test
    void acceptsEveryGtinLengthAndStoresFourteenDigits() {
        assertThat(Gtin.parse("96385074").value()).isEqualTo("00000096385074");
        assertThat(Gtin.parse("036000291452").value()).isEqualTo("00036000291452");
        assertThat(Gtin.parse(" 4006381333931 ").value()).isEqualTo("04006381333931");
        assertThat(Gtin.parse("04006381333931")).isEqualTo(Gtin.parse("4006381333931"));
    }

    @Test
    void rejectsWrongCheckDigitLengthOrCharacters() {
        assertThatIllegalArgumentException().isThrownBy(() -> Gtin.parse("4006381333932"));
        assertThatIllegalArgumentException().isThrownBy(() -> Gtin.parse("400638133393"));
        assertThatIllegalArgumentException().isThrownBy(() -> Gtin.parse("40063813339a1"));
        assertThatIllegalArgumentException().isThrownBy(() -> Gtin.parse(null));
        assertThatIllegalArgumentException().isThrownBy(() -> new Gtin("4006381333931"));
    }
}
