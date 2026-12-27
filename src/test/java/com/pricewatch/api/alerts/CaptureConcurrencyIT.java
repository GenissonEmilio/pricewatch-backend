package com.pricewatch.api.alerts;

import static org.assertj.core.api.Assertions.assertThat;

import com.pricewatch.api.alerts.AlertPolicy.Status;
import com.pricewatch.api.capture.PriceCaptureService;
import com.pricewatch.api.catalog.Observation;
import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** BE-022: capturas de lojas diferentes e mudanças de alerta disputam a mesma variante no PostgreSQL. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test", "spring.config.import="
})
class CaptureConcurrencyIT {
    private final UUID user = UUID.randomUUID();
    private final UUID category = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();
    private final UUID source = UUID.randomUUID();
    private final UUID cheapStore = UUID.randomUUID();
    private final UUID otherStore = UUID.randomUUID();
    private final Instant observed = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MILLIS);

    @Autowired JdbcTemplate db;
    @Autowired AlertService alerts;
    @Autowired PriceCaptureService captures;
    @Autowired PlatformTransactionManager transactions;

    @BeforeEach
    void insertTwoStores() {
        String suffix = source.toString().replace("-", "");
        db.update("INSERT INTO users VALUES (?, 'Conta', ?, 'test', 'admin', now(), now())", user, suffix + "@example.test");
        db.update("INSERT INTO categories VALUES (?, ?, now(), now())", category, suffix);
        db.update("""
                INSERT INTO products (id, category_id, name, equivalence_key, status, created_at, updated_at)
                VALUES (?, ?, 'Variante', ?, 'published', now(), now())
                """, product, category, suffix + "0".repeat(32));
        db.update("""
                INSERT INTO sources (id, code, name, enabled, validity_seconds, allowed_hosts, created_at, updated_at)
                VALUES (?, ?, 'Fonte', false, 3600, ARRAY['loja.example'], now(), now())
                """, source, "con-" + suffix);
        for (UUID offer : new UUID[] {cheapStore, otherStore}) {
            db.update("INSERT INTO sellers VALUES (?, ?, ?, 'Loja', now(), now())", offer, source, offer.toString());
            db.update("""
                    INSERT INTO offers (id, source_id, listing_external_id, seller_external_id, seller_id, product_id,
                        mapping_status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, 'approved', now(), now())
                    """, offer, source, offer.toString(), offer.toString(), offer, product);
        }
    }

    @AfterEach
    void removeRows() {
        db.update("DELETE FROM users WHERE id = ?", user);
        db.update("UPDATE offers SET latest_snapshot_id = NULL WHERE source_id = ?", source);
        db.update("DELETE FROM price_snapshots WHERE source_id = ?", source);
        db.update("DELETE FROM offers WHERE source_id = ?", source);
        db.update("DELETE FROM sellers WHERE source_id = ?", source);
        db.update("DELETE FROM sources WHERE id = ?", source);
        db.update("DELETE FROM products WHERE id = ?", product);
        db.update("DELETE FROM categories WHERE id = ?", category);
    }

    @Test
    void simultaneousCapturesFromTwoStoresNotifyOnceAndKeepEveryObservation() throws Exception {
        alerts.create(user, product, 1000);
        var start = new CountDownLatch(1);
        var results = new ArrayList<Future<?>>();
        try (var workers = Executors.newFixedThreadPool(4)) {
            for (int index = 0; index < 20; index++) {
                UUID offer = index % 2 == 0 ? cheapStore : otherStore;
                int price = index % 2 == 0 ? 900 : 950;
                Instant at = observed.plusSeconds(index);
                String key = "captura-" + index;
                results.add(workers.submit(() -> {
                    start.await();
                    return capture(offer, key, price, at);
                }));
            }
            start.countDown();
            for (var result : results) {
                result.get(30, TimeUnit.SECONDS);
            }
        }

        assertThat(count("SELECT count(*) FROM price_snapshots WHERE product_id = ?")).isEqualTo(20);
        assertThat(count("SELECT count(*) FROM notifications WHERE product_id = ?")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM alerts WHERE product_id = ? AND NOT armed")).isEqualTo(1);
        // Cada oferta termina na observação mais nova, qualquer que tenha sido a ordem de gravação.
        assertThat(count("""
                SELECT count(*) FROM offers o JOIN price_snapshots s ON s.id = o.latest_snapshot_id
                WHERE o.product_id = ? AND s.observed_at = (SELECT max(observed_at) FROM price_snapshots
                                                            WHERE offer_id = o.id)
                """)).isEqualTo(2);
    }

    @Test
    void aCaptureWaitingForAPauseOrALowerTargetSeesTheCommittedAlert() throws Exception {
        UUID alert = alerts.create(user, product, 1000).alertId();
        captureWhileChanging("pausa", 900, observed, () ->
                alerts.update(user, alert, OptionalInt.empty(), Optional.of(Status.PAUSED)));
        assertThat(count("SELECT count(*) FROM notifications WHERE product_id = ?")).isZero();

        captureWhileChanging("alvo", 890, observed.plusSeconds(1), () ->
                alerts.update(user, alert, OptionalInt.of(800), Optional.of(Status.ACTIVE)));
        assertThat(count("SELECT count(*) FROM notifications WHERE product_id = ?")).isZero();

        captureWhileChanging("queda", 790, observed.plusSeconds(2), () -> { });
        assertThat(db.queryForObject("SELECT target_price_cents FROM notifications WHERE product_id = ?",
                Integer.class, product)).isEqualTo(800);
    }

    /** Mantém a mudança aberta até o PostgreSQL mostrar a captura parada na trava da variante. */
    private void captureWhileChanging(String key, int price, Instant at, Runnable change) throws Exception {
        try (var worker = Executors.newSingleThreadExecutor()) {
            var pending = new TransactionTemplate(transactions).execute(status -> {
                db.queryForObject("SELECT id FROM products WHERE id = ? FOR UPDATE", UUID.class, product);
                change.run();
                var capture = worker.submit(() -> capture(cheapStore, key, price, at));
                awaitBlockedCapture();
                return capture;
            });
            pending.get(15, TimeUnit.SECONDS);
        }
    }

    private void awaitBlockedCapture() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (db.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE pg_backend_pid() = ANY (pg_blocking_pids(pid))",
                Integer.class) == 0) {
            assertThat(System.nanoTime()).as("a captura deveria esperar a trava").isLessThan(deadline);
            Thread.onSpinWait();
        }
    }

    private PriceCaptureService.AdminOutcome capture(UUID offer, String key, int price, Instant at) {
        return captures.captureAdmin(user, offer, key, "Teste de concorrência", new Observation(OptionalInt.of(price),
                Optional.of("BRL"), new Observation.Shipping.Unknown(), Observation.Availability.IN_STOCK,
                URI.create("https://loja.example/item"), at, Observation.TimeBasis.FETCHED, at));
    }

    private int count(String sql) {
        return db.queryForObject(sql, Integer.class, product);
    }
}
