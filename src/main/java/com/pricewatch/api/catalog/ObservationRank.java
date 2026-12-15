package com.pricewatch.api.catalog;

import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;

/**
 * Ordem das capturas de uma oferta: observedAt, depois fetchedAt, depois o ID da captura.
 * O ID é comparado como bytes sem sinal, a mesma ordem do tipo uuid no PostgreSQL;
 * {@link UUID#compareTo} usa sinal e divergiria do banco para IDs com o bit alto ligado.
 */
public record ObservationRank(Instant observedAt, Instant fetchedAt, UUID snapshotId)
        implements Comparable<ObservationRank> {
    private static final Comparator<ObservationRank> ORDER = Comparator
            .comparing(ObservationRank::observedAt)
            .thenComparing(ObservationRank::fetchedAt)
            .thenComparing(ObservationRank::snapshotId, ObservationRank::compareUuidUnsigned);

    public ObservationRank {
        Objects.requireNonNull(observedAt, "observedAt");
        Objects.requireNonNull(fetchedAt, "fetchedAt");
        Objects.requireNonNull(snapshotId, "snapshotId");
    }

    /** Uma captura só promove a última observação da oferta quando é estritamente mais nova. */
    public boolean supersedes(ObservationRank current) {
        return compareTo(current) > 0;
    }

    @Override
    public int compareTo(ObservationRank other) {
        return ORDER.compare(this, other);
    }

    static int compareUuidUnsigned(UUID left, UUID right) {
        int high = Long.compareUnsigned(left.getMostSignificantBits(), right.getMostSignificantBits());
        return high != 0 ? high : Long.compareUnsigned(left.getLeastSignificantBits(), right.getLeastSignificantBits());
    }
}
