package com.pricewatch.api.auth;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Locale;

public record RegistrationInput(
        @NotNull @Pattern(regexp = "[^\\p{Cs}]{2,120}") String name,
        @NotNull @Email @Pattern(regexp = "[^\\p{Cs}]{1,254}") String email,
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        @NotNull @Pattern(regexp = PasswordHashes.REGISTRATION_PASSWORD_PATTERN) String password) {

    public RegistrationInput {
        name = name == null ? null : name.strip();
        email = email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }

    @Override
    public String toString() {
        return "RegistrationInput[redacted]";
    }
}
