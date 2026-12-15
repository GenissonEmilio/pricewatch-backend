package com.pricewatch.api.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ObservationRankTest {
    private static final Instant T = Instant.parse("2026-01-01T12:00:00Z");
    private static final UUID LOW = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID HIGH_BIT = UUID.fromString("ffffffff-0000-0000-0000-000000000000");

    @Test
    void ordersByObservedAtThenFetchedAtThenId() {
        ObservationRank older = new ObservationRank(T, T.plusSeconds(10), HIGH_BIT);
        ObservationRank newerObserved = new ObservationRank(T.plusSeconds(1), T.plusSeconds(1), LOW);
        ObservationRank laterFetch = new ObservationRank(T, T.plusSeconds(20), LOW);

        assertThat(newerObserved.supersedes(older)).isTrue();
        assertThat(laterFetch.supersedes(older)).isTrue();
        assertThat(newerObserved.supersedes(laterFetch)).isTrue();
        assertThat(older.supersedes(older)).isFalse();
    }

    @Test
    void lateArrivalOfOlderObservationDoesNotReplaceCurrent() {
        ObservationRank current = new ObservationRank(T.plusSeconds(60), T.plusSeconds(60), LOW);
        ObservationRank delayed = new ObservationRank(T, T.plusSeconds(120), HIGH_BIT);

        assertThat(delayed.supersedes(current)).isFalse();
    }

    @Test
    void idTieBreakMatchesPostgresUnsignedUuidOrder() {
        ObservationRank low = new ObservationRank(T, T, LOW);
        ObservationRank high = new ObservationRank(T, T, HIGH_BIT);

        assertThat(high.supersedes(low)).isTrue();
        assertThat(ObservationRank.compareUuidUnsigned(
                UUID.fromString("00000000-0000-0000-8000-000000000000"),
                UUID.fromString("00000000-0000-0000-7fff-ffffffffffff"))).isPositive();

        List<ObservationRank> ranks = new ArrayList<>(List.of(high, low));
        ranks.sort(null);
        assertThat(ranks).containsExactly(low, high);
    }
}
