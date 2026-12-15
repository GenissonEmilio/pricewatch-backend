package com.pricewatch.api.catalog;

import java.time.Instant;
import java.util.Objects;

/** Regras de comparação de uma oferta a partir da última observação aceita. */
public final class OfferEligibility {
    public enum MappingStatus {
        PENDING_REVIEW, APPROVED, REJECTED
    }

    public enum Freshness {
        FRESH, EXPIRED
    }

    private OfferEligibility() {
    }

    /** Fresca enquanto agora < validUntil; no próprio validUntil já está vencida. */
    public static Freshness freshness(Instant validUntil, Instant now) {
        Objects.requireNonNull(validUntil, "validUntil");
        Objects.requireNonNull(now, "now");
        return now.isBefore(validUntil) ? Freshness.FRESH : Freshness.EXPIRED;
    }

    /** Elegível: mapeamento aprovado, em estoque, preço positivo, BRL e observação fresca. */
    public static boolean isEligible(MappingStatus mapping, Observation latest, Instant validUntil, Instant now) {
        Objects.requireNonNull(mapping, "mapping");
        Objects.requireNonNull(latest, "latest");
        return mapping == MappingStatus.APPROVED
                && latest.availability() == Observation.Availability.IN_STOCK
                && latest.priceCents().isPresent()
                && latest.currency().filter(Observation.COMPARED_CURRENCY::equals).isPresent()
                && freshness(validUntil, now) == Freshness.FRESH;
    }
}
