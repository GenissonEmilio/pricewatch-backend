package com.pricewatch.api.auth;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.Validator;
import org.springframework.stereotype.Component;

@Component
public final class RegistrationCredentials {
    private final Validator validator;
    private final PasswordHashes passwordHashes;

    public RegistrationCredentials(Validator validator, PasswordHashes passwordHashes) {
        this.validator = validator;
        this.passwordHashes = passwordHashes;
    }

    public Prepared prepare(RegistrationInput input) {
        if (input == null || !validator.validate(input).isEmpty()) {
            throw new IllegalArgumentException("Cadastro inválido.");
        }
        return new Prepared(input.name(), input.email(), passwordHashes.hash(input.password()));
    }

    public record Prepared(String name, String email, @JsonIgnore String passwordHash) {
        public String role() {
            return "consumer";
        }

        @Override
        public String toString() {
            return "RegistrationCredentials.Prepared[redacted]";
        }
    }
}
