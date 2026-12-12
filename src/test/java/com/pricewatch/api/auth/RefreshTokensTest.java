package com.pricewatch.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Base64;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RefreshTokensTest {
    private final RefreshTokens tokens = new RefreshTokens();

    @Test
    void issuesUrlSafeTokensFrom32RandomBytesWithDistinctLookupDigests() {
        var first = tokens.issue();
        var second = tokens.issue();

        assertThat(first.token()).matches("[A-Za-z0-9_-]{43}");
        assertThat(Base64.getUrlDecoder().decode(first.token())).hasSize(32);
        assertThat(first.digest()).matches("[0-9a-f]{64}").isEqualTo(tokens.digest(first.token()));
        assertThat(second.digest()).isNotEqualTo(first.digest()).isEqualTo(tokens.digest(second.token()));
        assertThat(first.toString()).doesNotContain(first.token(), first.digest());
        assertThat(JsonMapper.builder().build().writeValueAsString(first))
                .contains(first.token()).doesNotContain("digest", first.digest());
    }

    @Test
    void hashesTheExactTokenTextAndAcceptsTheFullContractedRange() {
        assertThat(tokens.digest("token-opaco-ficticio-para-exemplo"))
                .isEqualTo("73ddc9351324db18bd7403a7e2fc96b0ea27c0c999986f243ddcc6ecbf519ad0");
        assertThat(tokens.digest("a".repeat(32))).matches("[0-9a-f]{64}");
        assertThat(tokens.digest("a".repeat(512))).matches("[0-9a-f]{64}");
        assertThat(tokens.digest("A".repeat(32))).isNotEqualTo(tokens.digest("a".repeat(32)));
    }

    @Test
    void rejectsMalformedTokensWithoutEchoingTheValue() {
        String token = "a".repeat(32);
        for (String invalid : new String[]{null, "", token.substring(1), "a".repeat(513),
                " " + token, token + "\n", token + "=", token + "+", token + "🪙"}) {
            assertThatIllegalArgumentException().isThrownBy(() -> tokens.digest(invalid))
                    .withMessage("Token de renovação inválido.").withNoCause();
        }
    }
}
