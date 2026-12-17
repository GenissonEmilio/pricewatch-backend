package com.pricewatch.api.auth;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.pricewatch.api.shared.http.DataEnvelope;
import com.pricewatch.api.shared.http.HttpErrors;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuthController {
    private final AuthService auth;

    AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping(path = "/auth/register", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<DataEnvelope<AuthUser>> register(@Valid @RequestBody RegistrationInput input) {
        return ResponseEntity.status(HttpStatus.CREATED).body(new DataEnvelope<>(auth.register(input)));
    }

    @PostMapping(path = "/auth/login", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> login(@Valid @RequestBody LoginInput input) {
        return auth.login(input.email(), input.password()).<ResponseEntity<?>>map(AuthController::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(HttpErrors.of("INVALID_CREDENTIALS", "E-mail ou senha inválidos.")));
    }

    @PostMapping(path = "/auth/refresh", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> refresh(@Valid @RequestBody RefreshInput input) {
        return auth.refresh(input.refreshToken()).<ResponseEntity<?>>map(AuthController::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(HttpErrors.of("INVALID_REFRESH_TOKEN", "Sessão inválida. Faça login novamente.")));
    }

    @PostMapping(path = "/auth/logout", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> logout(@Valid @RequestBody RefreshInput input) {
        auth.logout(input.refreshToken());
        return ResponseEntity.noContent().build();
    }

    @GetMapping(path = "/users/me", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> currentUser(@AuthenticationPrincipal UUID id) {
        return auth.user(id).<ResponseEntity<?>>map(AuthController::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(HttpErrors.forStatus(HttpStatus.UNAUTHORIZED.value())));
    }

    private static <T> ResponseEntity<DataEnvelope<T>> ok(T value) {
        return ResponseEntity.ok(new DataEnvelope<>(value));
    }

    record LoginInput(
            @NotNull @Email @Pattern(regexp = "[^\\p{Cs}]{1,254}") String email,
            @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
            @NotNull @Pattern(regexp = PasswordHashes.LOGIN_PASSWORD_PATTERN) String password) {
        LoginInput {
            email = email == null ? null : email.strip().toLowerCase(Locale.ROOT);
        }

        @Override
        public String toString() {
            return "LoginInput[redacted]";
        }
    }

    record RefreshInput(
            @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
            @NotNull @Pattern(regexp = RefreshTokens.TOKEN_PATTERN) String refreshToken) {
        @Override
        public String toString() {
            return "RefreshInput[redacted]";
        }
    }
}
