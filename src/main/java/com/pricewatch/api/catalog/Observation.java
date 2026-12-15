package com.pricewatch.api.catalog;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Pattern;

/**
 * Uma observação de preço como o contrato a define. Moeda, URL, origem temporal e frete
 * ficam junto do valor; nenhum campo é inferido quando a fonte não o informa.
 */
public record Observation(OptionalInt priceCents, Optional<String> currency, Shipping shipping,
                          Availability availability, URI sourceUrl, Instant observedAt,
                          TimeBasis observedAtBasis, Instant fetchedAt) {
    public static final String COMPARED_CURRENCY = "BRL";

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private static final int MAX_URL_LENGTH = 2048;

    public enum Availability {
        IN_STOCK, OUT_OF_STOCK, UNKNOWN
    }

    /** PROVIDER: horário confiável da fonte. FETCHED: preço corrente sem horário próprio. */
    public enum TimeBasis {
        PROVIDER, FETCHED
    }

    public sealed interface Shipping {
        record Unknown() implements Shipping {
        }

        /** Frete grátis é uma cotação explícita de zero; ausência de frete nunca vira zero. */
        record Quoted(int amountCents, String deliveryScope) implements Shipping {
            private static final int MAX_SCOPE_LENGTH = 240;

            public Quoted {
                Objects.requireNonNull(deliveryScope, "deliveryScope");
                deliveryScope = deliveryScope.strip();
                if (amountCents < 0) {
                    throw new IllegalArgumentException("Frete em centavos não pode ser negativo.");
                }
                if (deliveryScope.isEmpty() || deliveryScope.length() > MAX_SCOPE_LENGTH) {
                    throw new IllegalArgumentException("Condição de entrega deve ter de 1 a 240 caracteres.");
                }
            }
        }
    }

    public Observation {
        Objects.requireNonNull(priceCents, "priceCents");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(shipping, "shipping");
        Objects.requireNonNull(availability, "availability");
        Objects.requireNonNull(sourceUrl, "sourceUrl");
        Objects.requireNonNull(observedAt, "observedAt");
        Objects.requireNonNull(observedAtBasis, "observedAtBasis");
        Objects.requireNonNull(fetchedAt, "fetchedAt");

        if (priceCents.isPresent() && priceCents.getAsInt() < 1) {
            throw new IllegalArgumentException("Preço deve estar entre 1 e 2147483647 centavos.");
        }
        if (currency.filter(code -> !CURRENCY.matcher(code).matches()).isPresent()) {
            throw new IllegalArgumentException("Moeda deve seguir o código ISO 4217.");
        }
        if (priceCents.isPresent() && currency.isEmpty()) {
            throw new IllegalArgumentException("Preço informado exige a moeda da fonte.");
        }
        if (priceCents.isEmpty() && shipping instanceof Shipping.Quoted) {
            throw new IllegalArgumentException("Captura sem preço não pode ter frete cotado.");
        }
        requireHttpsUrl(sourceUrl);
        if (fetchedAt.isBefore(observedAt)) {
            throw new IllegalArgumentException("observedAt não pode ser posterior a fetchedAt.");
        }
        if (observedAtBasis == TimeBasis.FETCHED && !observedAt.equals(fetchedAt)) {
            throw new IllegalArgumentException("Com observedAtBasis=fetched, observedAt deve ser igual a fetchedAt.");
        }
        totalCents(priceCents, shipping);
    }

    /** Preço do item mais frete cotado. Vazio quando o frete é desconhecido ou não há preço. */
    public OptionalInt totalCents() {
        return totalCents(priceCents, shipping);
    }

    /** A consulta não pode ter acontecido depois do instante em que o servidor a recebe. */
    public void requireFetchedBy(Instant now) {
        if (fetchedAt.isAfter(Objects.requireNonNull(now, "now"))) {
            throw new IllegalArgumentException("fetchedAt não pode estar no futuro.");
        }
    }

    /** validUntil = observedAt + validade da fonte, calculado no momento da captura. */
    public Instant validUntil(Duration sourceValidity) {
        Objects.requireNonNull(sourceValidity, "sourceValidity");
        if (sourceValidity.isZero() || sourceValidity.isNegative()) {
            throw new IllegalArgumentException("A validade da fonte deve ser positiva.");
        }
        return observedAt.plus(sourceValidity);
    }

    private static OptionalInt totalCents(OptionalInt priceCents, Shipping shipping) {
        if (priceCents.isEmpty() || !(shipping instanceof Shipping.Quoted quoted)) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of(Math.addExact(priceCents.getAsInt(), quoted.amountCents()));
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException("Preço com frete excede 2147483647 centavos.", overflow);
        }
    }

    private static void requireHttpsUrl(URI url) {
        if (!url.isAbsolute() || !"https".equalsIgnoreCase(url.getScheme()) || url.getHost() == null
                || url.getRawUserInfo() != null || url.toString().length() > MAX_URL_LENGTH) {
            throw new IllegalArgumentException("sourceUrl deve ser uma URL HTTPS válida de até 2048 caracteres.");
        }
    }
}
