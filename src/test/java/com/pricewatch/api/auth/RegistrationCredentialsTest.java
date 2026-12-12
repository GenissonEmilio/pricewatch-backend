package com.pricewatch.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;

class RegistrationCredentialsTest {
    private static final String PASSWORD = "  " + "🪙".repeat(12) + "  ";

    @Test
    void normalizesOnlyNameAndEmailAndPreparesConsumerWithPasswordHash() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var hashes = new PasswordHashes();
            var credentials = new RegistrationCredentials(factory.getValidator(), hashes);
            var input = new RegistrationInput("\u2003 Ana Silva \t", " ANA.I@Example.COM \n", PASSWORD);
            var prepared = credentials.prepare(input);

            assertThat(prepared.name()).isEqualTo("Ana Silva");
            assertThat(prepared.email()).isEqualTo("ana.i@example.com");
            assertThat(prepared.role()).isEqualTo("consumer");
            assertThat(hashes.matches(PASSWORD, prepared.passwordHash())).isTrue();
            assertThat(hashes.matches(PASSWORD.strip(), prepared.passwordHash())).isFalse();
            assertThat(input.toString()).doesNotContain(PASSWORD);
            assertThat(prepared.toString()).doesNotContain(prepared.passwordHash());
        }
    }

    @Test
    void measuresNormalizedInputByUnicodeCodePoints() {
        String maxEmail = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(61);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertThat(validator.validate(new RegistrationInput(" 🪙🪙 ", " " + maxEmail + " ", "🪙".repeat(12))))
                    .isEmpty();
            assertThat(validator.validate(new RegistrationInput("🪙".repeat(120), maxEmail, "🪙".repeat(128))))
                    .isEmpty();

            assertThat(validator.validate(new RegistrationInput("🪙", maxEmail, PASSWORD))).hasSize(1);
            assertThat(validator.validate(new RegistrationInput("🪙".repeat(121), maxEmail, PASSWORD))).hasSize(1);
            assertThat(validator.validate(new RegistrationInput("Ana", maxEmail + "x", PASSWORD))).hasSize(1);
            assertThat(validator.validate(new RegistrationInput("Ana", maxEmail, "🪙".repeat(11)))).hasSize(1);
            assertThat(validator.validate(new RegistrationInput("Ana", maxEmail, "🪙".repeat(129)))).hasSize(1);
            assertThat(validator.validate(new RegistrationInput("Ana", maxEmail, PASSWORD + "\uD800"))).hasSize(1);
            assertThat(validator.validate(new RegistrationInput(null, null, null))).hasSize(3);
        }
    }

    @Test
    void rejectsMissingFieldsAndInvalidEmailWithoutEchoingInputs() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var credentials = new RegistrationCredentials(factory.getValidator(), new PasswordHashes());
            for (String email : new String[]{null, "", "   ", "sem-arroba", "invalido@.example", "a @example.com"}) {
                assertThatIllegalArgumentException()
                        .isThrownBy(() -> credentials.prepare(new RegistrationInput("Ana", email, PASSWORD)))
                        .withMessage("Cadastro inválido.").withNoCause();
            }
            assertThatIllegalArgumentException().isThrownBy(() -> credentials.prepare(null))
                    .withMessage("Cadastro inválido.").withNoCause();
        }
    }

    @Test
    void rejectsRoleInStrictJsonAndSkipsPasswordFieldsWhenSerializing() {
        var mapper = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        var input = mapper.readValue("""
                {"name":"Ana","email":"ana@example.com","password":"senha-ficticia"}
                """, RegistrationInput.class);
        assertThat(input.password()).isEqualTo("senha-ficticia");
        assertThat(mapper.writeValueAsString(input)).doesNotContain("password", "senha-ficticia");
        assertThatThrownBy(() -> mapper.readValue("""
                {"name":"Ana","email":"ana@example.com","password":"senha-ficticia","role":"admin"}
                """, RegistrationInput.class)).isInstanceOf(UnrecognizedPropertyException.class);
        var prepared = new RegistrationCredentials.Prepared("Ana", "ana@example.com", "hash-ficticio");
        assertThat(mapper.writeValueAsString(prepared)).doesNotContain("passwordHash", "hash-ficticio");
    }
}
