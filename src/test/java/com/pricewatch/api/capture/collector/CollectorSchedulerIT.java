package com.pricewatch.api.capture.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pricewatch.api.capture.PriceCaptureService;
import com.pricewatch.api.capture.collector.PriceSourceAdapter.FetchRequest;
import com.pricewatch.api.capture.collector.PriceSourceAdapter.Item;
import com.pricewatch.api.capture.collector.PriceSourceAdapter.Result;
import com.pricewatch.api.catalog.Observation;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test", "spring.config.import=",
        "pricewatch.collector.poll-interval=PT1H",
        "pricewatch.collector.sources.scheduler-periodic.interval=PT1H",
        "pricewatch.collector.sources.scheduler-periodic.max-run-duration=PT10S",
        "pricewatch.collector.sources.scheduler-periodic.request-timeout=PT3S",
        "pricewatch.collector.sources.scheduler-periodic.min-request-interval=PT0.005S",
        "pricewatch.collector.sources.scheduler-periodic.retry-base-delay=PT0.005S",
        "pricewatch.collector.sources.scheduler-periodic.retry-max-delay=PT0.01S",
        "pricewatch.collector.sources.scheduler-periodic.max-pages=3",
        "pricewatch.collector.sources.scheduler-periodic.max-items=5",
        "pricewatch.collector.sources.scheduler-periodic.max-attempts=2"
})
class CollectorSchedulerIT {
    private static final CollectorSettings.Source LIMITS = new CollectorSettings.Source(
            Duration.ofHours(1), Duration.ofSeconds(10), Duration.ofSeconds(3), Duration.ofMillis(5),
            Duration.ofMillis(5), Duration.ofMillis(10), 3, 5, 2);

    @Autowired CollectorScheduler scheduler;
    @Autowired CollectorStore store;
    @Autowired PriceCaptureService captures;
    @Autowired JdbcClient jdbc;
    @Autowired PeriodicAdapter periodic;

    @Test
    void configuredSchedulerCapturesMappedPricesAndHonorsFrequency() {
        Fixture fixture = fixture(periodic.sourceCode());

        scheduler.tick();
        scheduler.tick();

        assertThat(periodic.requests).containsExactly(Optional.empty(), Optional.of("pagina-2"));
        assertThat(latestStatus(fixture)).isEqualTo("succeeded");
        assertThat(number("SELECT count(*) FROM collector_runs WHERE source_id = :source", fixture)).isEqualTo(1);
        assertThat(number("SELECT count(*) FROM price_snapshots WHERE source_id = :source", fixture)).isEqualTo(2);
        assertThat(number("""
                SELECT p.price_cents FROM offers o JOIN price_snapshots p ON p.id = o.latest_snapshot_id
                WHERE o.source_id = :source
                """, fixture)).isEqualTo(18900);
        assertThat(number("""
                SELECT count(*) FROM collector_pages p JOIN collector_runs r ON r.id = p.run_id
                WHERE r.source_id = :source AND p.status = 'processed' AND p.normalized_items IS NULL
                """, fixture)).isEqualTo(2);
    }

    @Test
    void aSecondOwnerCannotEnterAndRestartsThePendingPageAfterExpiry() throws Exception {
        Fixture fixture = fixture("scheduler-resume");
        CollectorStore.Run first;
        var start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var acquisitions = List.of(UUID.randomUUID(), UUID.randomUUID()).stream()
                    .map(owner -> executor.submit(() -> {
                        start.await();
                        return store.start(fixture.code(), owner, Duration.ofSeconds(30));
                    })).toList();
            start.countDown();
            var owners = List.of(acquisitions.getFirst().get(5, TimeUnit.SECONDS),
                    acquisitions.getLast().get(5, TimeUnit.SECONDS)).stream().flatMap(Optional::stream).toList();
            assertThat(owners).hasSize(1);
            first = owners.getFirst();
        }

        UUID page = UUID.randomUUID();
        var items = List.of(
                CollectedItem.prepare(offer("listing", null, 21000, Instant.now().minusSeconds(2)),
                        fixture.code(), first.allowedHosts(), page),
                CollectedItem.prepare(offer("unmapped", null, 22000, Instant.now().minusSeconds(2)),
                        fixture.code(), first.allowedHosts(), page),
                CollectedItem.prepare(new Item.Invalid("invalid"), fixture.code(), first.allowedHosts(), page));
        String payload = JsonMapper.builder().build().writeValueAsString(items);
        store.stage(first, page, 1, null, "next", items.size(), payload);
        var accepted = items.getFirst();
        assertThat(captures.captureCollector(first.sourceId(), first.owner(), first.token(), first.id(),
                fixture.product(), fixture.offer(), accepted.idempotencyKey(), null, accepted.sellerName(),
                accepted.price().toObservation())).isEqualTo(PriceCaptureService.CollectorOutcome.CREATED);
        assertThat(number("SELECT count(*) FROM collector_checkpoints WHERE source_id = :source", fixture)).isZero();

        jdbc.sql("""
                UPDATE collector_leases SET acquired_at = clock_timestamp() - interval '2 seconds',
                    expires_at = clock_timestamp() - interval '1 second' WHERE source_id = :source
                """).param("source", fixture.source()).update();
        assertThatThrownBy(() -> store.recordItem(first, page, 0, "listing", CollectorStore.ItemOutcome.ACCEPTED))
                .isInstanceOf(CollectorStore.LeaseLost.class);

        var requests = new ArrayList<Optional<String>>();
        scheduler.collect(adapter(fixture.code(), request -> {
            requests.add(request.cursor());
            return new Result.Page(List.of(), Optional.empty());
        }), LIMITS);

        assertThat(requests).containsExactly(Optional.of("next"));
        assertThat(number("SELECT fencing_token FROM collector_leases WHERE source_id = :source", fixture)).isEqualTo(2);
        assertThat(number("""
                SELECT count(*) FROM collector_runs WHERE source_id = :source AND status = 'abandoned'
                """, fixture)).isEqualTo(1);
        assertThat(number("SELECT count(*) FROM price_snapshots WHERE source_id = :source", fixture)).isEqualTo(1);
        assertThat(number("""
                SELECT count(*) FROM collector_item_issues i JOIN collector_runs r ON r.id = i.run_id
                WHERE r.source_id = :source AND i.category IN ('pending_mapping', 'invalid_observation')
                """, fixture)).isEqualTo(2);
        assertThat(number("""
                SELECT count(*) FROM collector_pages WHERE id = :page AND status = 'processed' AND items_processed = 3
                """, page)).isEqualTo(1);
        assertThatThrownBy(() -> store.completePage(first, page)).isInstanceOf(CollectorStore.LeaseLost.class);
        assertThat(latestStatus(fixture)).isEqualTo("succeeded");
    }

    @Test
    void rateFloorAndSuspensionSurviveLaterTicks() {
        Fixture fixture = fixture("scheduler-rate");
        var calls = new AtomicInteger();
        var rateLimited = adapter(fixture.code(), request -> {
            calls.incrementAndGet();
            return new Result.RateLimited(Optional.of(Duration.ofHours(2)));
        });

        scheduler.collect(rateLimited, LIMITS);
        scheduler.collect(rateLimited, LIMITS);

        assertThat(calls).hasValue(1);
        assertThat(latestStatus(fixture)).isEqualTo("failed");
        assertThat(number("""
                SELECT count(*) FROM collector_leases WHERE source_id = :source
                  AND next_attempt_at >= clock_timestamp() + interval '119 minutes'
                """, fixture)).isEqualTo(1);
        allowNextTick(fixture);

        var denied = adapter(fixture.code(), request -> {
            calls.incrementAndGet();
            return new Result.AccessDenied();
        });
        scheduler.collect(denied, LIMITS);
        allowNextTick(fixture);
        scheduler.collect(denied, LIMITS);

        assertThat(calls).hasValue(2);
        assertThat(latestStatus(fixture)).isEqualTo("suspended");
        assertThat(number("""
                SELECT count(*) FROM collector_leases WHERE source_id = :source AND suspended_at IS NOT NULL
                """, fixture)).isEqualTo(1);
    }

    @Test
    void partialFailureKeepsTheCheckpointAndBoundsRetries() {
        Fixture fixture = fixture("scheduler-partial");
        var requests = new ArrayList<Optional<String>>();
        scheduler.collect(adapter(fixture.code(), request -> {
            requests.add(request.cursor());
            if (request.cursor().isEmpty()) {
                return new Result.Page(List.of(offer("listing", null, 20000, Instant.now().minusSeconds(1))),
                        Optional.of("resume"));
            }
            return new Result.Unavailable(true);
        }), LIMITS);
        assertThat(requests).containsExactly(Optional.empty(), Optional.of("resume"), Optional.of("resume"));
        assertThat(latestStatus(fixture)).isEqualTo("failed");
        assertThat(number("""
                SELECT count(*) FROM collector_checkpoints WHERE source_id = :source AND cursor = 'resume'
                """, fixture)).isEqualTo(1);
        assertThat(number("SELECT count(*) FROM price_snapshots WHERE source_id = :source", fixture)).isEqualTo(1);
    }

    @Test
    void providerTimeoutCancelsTheCall() throws InterruptedException {
        Fixture fixture = fixture("scheduler-timeout");
        var cancelled = new CountDownLatch(1);
        var timeoutLimit = new CollectorSettings.Source(Duration.ofHours(1), Duration.ofSeconds(5),
                Duration.ofMillis(250), Duration.ofMillis(5), Duration.ofMillis(5), Duration.ofMillis(10), 1, 1, 1);

        scheduler.collect(new PriceSourceAdapter() {
            @Override
            public String sourceCode() {
                return fixture.code();
            }

            @Override
            public Result fetchPage(FetchRequest request) throws InterruptedException {
                try {
                    Thread.sleep(Duration.ofSeconds(10));
                    return new Result.InvalidResponse();
                } catch (InterruptedException interrupted) {
                    cancelled.countDown();
                    throw interrupted;
                }
            }
        }, timeoutLimit);

        assertThat(cancelled.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(latestStatus(fixture)).isEqualTo("failed");
        assertThat(number("SELECT count(*) FROM price_snapshots WHERE source_id = :source", fixture)).isZero();
    }

    @Test
    void disabledSourceNeverCallsTheAdapter() {
        Fixture fixture = fixture("scheduler-disabled");
        jdbc.sql("UPDATE sources SET enabled = false WHERE id = :id").param("id", fixture.source()).update();
        var calls = new AtomicInteger();

        scheduler.collect(adapter(fixture.code(), request -> {
            calls.incrementAndGet();
            return new Result.AccessDenied();
        }), LIMITS);

        assertThat(calls).hasValue(0);
        assertThat(number("SELECT count(*) FROM collector_runs WHERE source_id = :source", fixture)).isZero();
    }

    private Fixture fixture(String code) {
        UUID category = jdbc.sql("""
                INSERT INTO categories (name, created_at, updated_at) VALUES (:code, now(), now()) RETURNING id
                """).param("code", code).query(UUID.class).single();
        UUID product = jdbc.sql("""
                INSERT INTO products (category_id, name, equivalence_key, status, created_at, updated_at)
                VALUES (:category, 'Variante de teste', :key, 'published', now(), now()) RETURNING id
                """).param("category", category).param("key", CollectedItem.digest(code)).query(UUID.class).single();
        UUID source = jdbc.sql("""
                INSERT INTO sources (code, name, enabled, validity_seconds, allowed_hosts, created_at, updated_at)
                VALUES (:code, :code, true, 3600, ARRAY['example.test'], now(), now()) RETURNING id
                """).param("code", code).query(UUID.class).single();
        UUID seller = jdbc.sql("""
                INSERT INTO sellers (source_id, name, created_at, updated_at)
                VALUES (:source, 'Loja de teste', now(), now()) RETURNING id
                """).param("source", source).query(UUID.class).single();
        UUID offer = jdbc.sql("""
                INSERT INTO offers (source_id, listing_external_id, seller_id, product_id, mapping_status,
                                    created_at, updated_at)
                VALUES (:source, 'listing', :seller, :product, 'approved', now(), now()) RETURNING id
                """).param("source", source).param("seller", seller).param("product", product).query(UUID.class).single();
        return new Fixture(code, source, product, offer);
    }

    private void allowNextTick(Fixture fixture) {
        jdbc.sql("UPDATE collector_leases SET next_attempt_at = '-infinity' WHERE source_id = :source")
                .param("source", fixture.source()).update();
    }

    private String latestStatus(Fixture fixture) {
        return jdbc.sql("""
                SELECT status FROM collector_runs WHERE source_id = :source ORDER BY fencing_token DESC LIMIT 1
                """).param("source", fixture.source()).query(String.class).single();
    }

    private int number(String sql, Fixture fixture) {
        return jdbc.sql(sql).param("source", fixture.source()).query(Integer.class).single();
    }

    private int number(String sql, UUID page) {
        return jdbc.sql(sql).param("page", page).query(Integer.class).single();
    }

    private static Item.Offer offer(String listing, String externalId, int price, Instant fetched) {
        var observation = new Observation(OptionalInt.of(price), Optional.of("BRL"),
                new Observation.Shipping.Unknown(), Observation.Availability.IN_STOCK,
                URI.create("https://example.test/produto"), fetched, Observation.TimeBasis.FETCHED, fetched);
        return new Item.Offer(listing, null, "Loja de teste", externalId, null, null, Map.of(), observation);
    }

    private static PriceSourceAdapter adapter(String code, Function<FetchRequest, Result> fetch) {
        return new PriceSourceAdapter() {
            @Override
            public String sourceCode() {
                return code;
            }

            @Override
            public Result fetchPage(FetchRequest request) {
                return fetch.apply(request);
            }
        };
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AdapterConfiguration {
        @Bean
        PeriodicAdapter periodicAdapter() {
            return new PeriodicAdapter();
        }
    }

    static final class PeriodicAdapter implements PriceSourceAdapter {
        private final List<Optional<String>> requests = new ArrayList<>();

        @Override
        public String sourceCode() {
            return "scheduler-periodic";
        }

        @Override
        public Result fetchPage(FetchRequest request) {
            requests.add(request.cursor());
            Instant at = Instant.now().minusSeconds(2);
            if (request.cursor().isEmpty()) {
                return new Result.Page(List.of(offer("listing", "previous", 19900, at.minusSeconds(1))),
                        Optional.of("pagina-2"));
            }
            return new Result.Page(List.of(offer("listing", "current", 18900, at)), Optional.empty());
        }
    }

    private record Fixture(String code, UUID source, UUID product, UUID offer) {}
}
