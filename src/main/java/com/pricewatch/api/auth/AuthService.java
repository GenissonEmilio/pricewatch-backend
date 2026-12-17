package com.pricewatch.api.auth;

import com.pricewatch.api.shared.http.DomainConflictException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class AuthService {
    private static final Duration REFRESH_LIFETIME = Duration.ofDays(30);

    private final AuthRepository repository;
    private final RegistrationCredentials registration;
    private final PasswordHashes passwords;
    private final RefreshTokens refreshTokens;
    private final AccessTokens accessTokens;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final String dummyHash;

    AuthService(AuthRepository repository, RegistrationCredentials registration, PasswordHashes passwords,
                RefreshTokens refreshTokens, AccessTokens accessTokens,
                PlatformTransactionManager manager, Clock clock) {
        this.repository = repository;
        this.registration = registration;
        this.passwords = passwords;
        this.refreshTokens = refreshTokens;
        this.accessTokens = accessTokens;
        this.clock = clock;
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.dummyHash = passwords.hash("pricewatch-login-baseline");
    }

    AuthUser register(RegistrationInput input) {
        var prepared = registration.prepare(input);
        return repository.register(prepared, clock.instant()).orElseThrow(
                () -> new DomainConflictException(DomainConflictException.Kind.EMAIL_ALREADY_REGISTERED));
    }

    Optional<AuthSession> login(String email, String password) {
        var credentials = repository.credentials(email);
        String hash = credentials.map(AuthRepository.Credentials::passwordHash).orElse(dummyHash);
        if (!passwords.matches(password, hash) || credentials.isEmpty()) {
            return Optional.empty();
        }
        return transactions.execute(status -> repository.user(credentials.get().id()).map(user -> {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            Instant expiresAt = now.plus(REFRESH_LIFETIME);
            UUID sessionId = repository.createSession(user.id(), now, expiresAt);
            var refresh = refreshTokens.issue();
            repository.insertToken(sessionId, refresh.digest(), now);
            return response(user, sessionId, refresh, now, expiresAt);
        }));
    }

    Optional<AuthSession> refresh(String rawToken) {
        String digest = refreshTokens.digest(rawToken);
        return transactions.execute(status -> repository.lockSession(digest)
                .flatMap(session -> rotate(session, digest)));
    }

    void logout(String rawToken) {
        String digest = refreshTokens.digest(rawToken);
        transactions.executeWithoutResult(status -> repository.lockSession(digest)
                .ifPresent(session -> repository.revoke(session.id(), clock.instant(), "logout")));
    }

    Optional<AuthUser> user(UUID id) {
        return repository.user(id);
    }

    private Optional<AuthSession> rotate(AuthRepository.SessionRow session, String digest) {
        Instant now = clock.instant();
        if (session.revokedAt() != null || !now.isBefore(session.expiresAt())) {
            return Optional.empty();
        }

        // READ COMMITTED takes a new snapshot after the family lock, so a waiting request sees prior rotation.
        var oldToken = repository.token(session.id(), digest).orElseThrow();
        if (oldToken.consumedAt() != null) {
            repository.revoke(session.id(), now, "reuse_detected");
            // Return a regular result so revocation commits before the controller emits HTTP 401.
            return Optional.empty();
        }

        var user = repository.user(session.userId()).orElseThrow();
        var refresh = refreshTokens.issue();
        repository.consume(oldToken.id(), now);
        UUID replacementId = repository.insertToken(session.id(), refresh.digest(), now);
        repository.linkReplacement(oldToken.id(), replacementId);
        return Optional.of(response(user, session.id(), refresh, now, session.expiresAt()));
    }

    private AuthSession response(AuthUser user, UUID sessionId, RefreshTokens.IssuedToken refresh,
                                 Instant now, Instant expiresAt) {
        return new AuthSession(user, accessTokens.issue(user, sessionId, now), refresh.token(), "Bearer",
                AccessTokens.LIFETIME.toSeconds(), expiresAt);
    }
}
