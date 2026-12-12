package com.pricewatch.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class PasswordHashesTest {
    private static final String UTF8_VECTOR = "$pbkdf2-sha256$v1$600000$000102030405060708090a0b0c0d0e0f"
            + "$05c3541e6f4df74f815e83e9ac4db8216c82a01b60a47e4854030fd0497acca3";
    private final PasswordHashes hashes = new PasswordHashes();

    @Test
    void matchesReferenceVectorDerivedFromFullUtf8Password() {
        String password = "preço🪙".repeat(7) + " a ";
        assertThat(hashes.matches(password, UTF8_VECTOR)).isTrue();
        assertThat(hashes.matches(password.strip(), UTF8_VECTOR)).isFalse();
    }

    @Test
    void generatesDistinctSaltsAndChecksCharactersBeyondBcryptsByteLimit() {
        String password = "🪙".repeat(128);
        String first = hashes.hash(password);
        String second = hashes.hash(password);
        assertThat(first).matches("\\$pbkdf2-sha256\\$v1\\$600000\\$[0-9a-f]{32}\\$[0-9a-f]{64}");
        assertThat(second.split("\\$")[4]).isNotEqualTo(first.split("\\$")[4]);
        assertThat(hashes.matches(password, first)).isTrue();
        assertThat(hashes.matches(password, second)).isTrue();
        assertThat(hashes.matches("🪙".repeat(127) + "a", first)).isFalse();
    }

    @Test
    void rejectsMalformedHashesInvalidPasswordsAndUnrecognizedWorkFactors() {
        String password = "preço🪙".repeat(7) + " a ";
        for (String hash : new String[]{null, "", UTF8_VECTOR + "\n", UTF8_VECTOR.substring(1),
                UTF8_VECTOR.replace("$v1$", "$v2$"), UTF8_VECTOR.replace("$600000$", "$2147483647$")}) {
            assertThat(hashes.matches(password, hash)).isFalse();
        }
        for (String value : new String[]{null, "", "\uD800", "🪙".repeat(129)}) {
            assertThat(hashes.matches(value, UTF8_VECTOR)).isFalse();
            assertThatIllegalArgumentException().isThrownBy(() -> hashes.hash(value))
                    .withMessage("Senha inválida.").withNoCause();
        }
    }
}
