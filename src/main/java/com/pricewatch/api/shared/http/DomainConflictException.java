package com.pricewatch.api.shared.http;

import java.util.Objects;

/** Services translate known domain conflicts to these safe public codes. */
public final class DomainConflictException extends RuntimeException {
    public enum Kind {
        EMAIL_ALREADY_REGISTERED("E-mail já cadastrado."),
        ALERT_ALREADY_EXISTS("Já existe um alerta para este produto."),
        IDEMPOTENCY_CONFLICT("A chave de idempotência já foi usada com outro conteúdo."),
        CATEGORY_ALREADY_EXISTS("Já existe uma categoria com este nome."),
        PRODUCT_ALREADY_EXISTS("Já existe uma variante com esta identidade ou este GTIN."),
        SELLER_ALREADY_EXISTS("Esta loja já está cadastrada na fonte."),
        OFFER_ALREADY_EXISTS("Este anúncio já está cadastrado."),
        OFFER_MAPPING_CONFLICT("O anúncio diverge da variante ou já está aprovado com outra identificação de loja.");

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
