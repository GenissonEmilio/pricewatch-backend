package com.pricewatch.api.shared.http;

import java.util.Objects;

/** Services translate known domain conflicts to these safe public codes. */
public final class DomainConflictException extends RuntimeException {
    public enum Kind {
        EMAIL_ALREADY_REGISTERED("E-mail já cadastrado."),
        ALERT_ALREADY_EXISTS("Já existe um alerta para este produto."),
        IDEMPOTENCY_CONFLICT("A chave de idempotência já foi usada com outro conteúdo.");

        private final String publicMessage;

        Kind(String publicMessage) {
            this.publicMessage = publicMessage;
        }
    }

    private final Kind kind;

    public DomainConflictException(Kind kind) {
        this(kind, null);
    }

    public DomainConflictException(Kind kind, Throwable cause) {
        super(Objects.requireNonNull(kind).name(), cause);
        this.kind = kind;
    }

    ErrorEnvelope envelope() {
        return HttpErrors.of(kind.name(), kind.publicMessage);
    }
}
