package com.pricewatch.api.alerts;

import static com.pricewatch.api.alerts.AlertRepository.timestamp;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.pricewatch.api.shared.dto.PageRequest;
import com.pricewatch.api.shared.http.DomainConflictException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test", "spring.config.import="
})
class AlertPersistenceIT {
    private static final Instant EVALUATED_AT = Instant.parse("2026-01-07T12:00:00Z");
    private static final PageRequest PAGE = new PageRequest(1, 20);

    private final UUID owner = UUID.randomUUID();
    private final UUID stranger = UUID.randomUUID();
    private final UUID category = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();
    private final UUID source = UUID.randomUUID();
    private final UUID cheapestOffer = UUID.randomUUID();
    private final UUID otherOffer = UUID.randomUUID();

    @Autowired private AlertService alerts;
    @Autowired private AlertEvaluationService evaluator;
    @Autowired private NotificationService notifications;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockitoBean private Clock clock;

    @BeforeEach
    void insertCatalogAndUsers() {
        when(clock.instant()).thenReturn(EVALUATED_AT.minusSeconds(30));
        for (UUID user : new UUID[] {owner, stranger}) {
            jdbc.update("""
                    INSERT INTO users (id, name, email, password_hash, role, created_at, updated_at)
                    VALUES (?, 'Teste de alerta', ?, 'fixture', 'consumer', now(), now())
                    """, user, user + "@example.test");
        }
        jdbc.update("INSERT INTO categories (id, name, created_at, updated_at) VALUES (?, ?, now(), now())",
                category, category.toString());
        jdbc.update("""
                INSERT INTO products (id, category_id, name, equivalence_key, status, created_at, updated_at)
                VALUES (?, ?, 'Variante de teste', replace(?::text, '-', '') || repeat('0', 32), 'published', now(), now())
                """, product, category, product);
        jdbc.update("""
                INSERT INTO sources (id, code, name, validity_seconds, created_at, updated_at)
                VALUES (?, ?, 'Fonte de teste', 259200, now(), now())
                """, source, "test-" + source);
        addOffer(cheapestOffer, "loja1");
        addOffer(otherOffer, "loja2");
    }

    @AfterEach
    void removeTestRows() {
        jdbc.update("DELETE FROM users WHERE id IN (?, ?)", owner, stranger);
        jdbc.update("UPDATE offers SET latest_snapshot_id = NULL WHERE source_id = ?", source);
        jdbc.update("DELETE FROM price_snapshots WHERE source_id = ?", source);
        jdbc.update("DELETE FROM offers WHERE source_id = ?", source);
        jdbc.update("DELETE FROM sellers WHERE source_id = ?", source);
        jdbc.update("DELETE FROM sources WHERE id = ?", source);
        jdbc.update("DELETE FROM products WHERE id = ?", product);
        jdbc.update("DELETE FROM categories WHERE id = ?", category);
    }

    @Test
    void persistsActualCheapestOfferOnceAndKeepsNotificationAfterDeletingAlert() {
        var alert = alerts.create(owner, product, 1_000);
        UUID alertId = alert.alertId();
        assertThat(alerts.update(owner, alertId, OptionalInt.of(1_000), Optional.empty())).isEqualTo(alert);
        assertThatThrownBy(() -> alerts.get(stranger, alertId))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        alerts.update(owner, alertId, OptionalInt.empty(), Optional.of(AlertPolicy.Status.PAUSED));
        assertThat(alerts.list(owner, "paused", PAGE).data()).extracting(AlertResponse::id).containsExactly(alertId);
        assertThatThrownBy(() -> alerts.create(owner, product, 2_000))
                .isInstanceOf(DomainConflictException.class).hasMessage("ALERT_ALREADY_EXISTS");
        alerts.update(owner, alertId, OptionalInt.empty(), Optional.of(AlertPolicy.Status.ACTIVE));
        assertThat(notifications.list(owner, null, PAGE).data()).isEmpty();

        Instant cheapestObservedAt = EVALUATED_AT.minusSeconds(10);
        UUID trigger = new TransactionTemplate(transactionManager).execute(status -> {
            lockProduct();
            promote(cheapestOffer, 900, cheapestObservedAt, EVALUATED_AT.plus(Duration.ofDays(3)));
            UUID snapshot = promote(otherOffer, 1_200, EVALUATED_AT, EVALUATED_AT.plusSeconds(300));
            evaluator.evaluate(product, snapshot, EVALUATED_AT);
            return snapshot;
        });

        var unread = notifications.list(owner, false, PAGE).data();
        assertThat(unread).hasSize(1);
        var notification = unread.getFirst();
        assertThat(notification.alertId()).isEqualTo(alertId);
        assertThat(notification.offerId()).isEqualTo(cheapestOffer);
        assertThat(notification.priceCents()).isEqualTo(900);
        assertThat(notification.targetPriceCents()).isEqualTo(1_000);
        assertThat(notification.observedAt()).isEqualTo(cheapestObservedAt);
        assertThat(notification.createdAt()).isEqualTo(EVALUATED_AT);
        assertThat(notification.readAt()).isNull();
        assertThat(jdbc.queryForObject("SELECT trigger_snapshot_id FROM notifications WHERE id = ?", UUID.class,
                notification.id())).isEqualTo(trigger);
        assertThat(alerts.get(owner, alertId).armed()).isFalse();

        when(clock.instant()).thenReturn(EVALUATED_AT.plusSeconds(1));
        alerts.update(owner, alertId, OptionalInt.of(950), Optional.empty());
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            lockProduct();
            evaluator.evaluate(product, trigger, EVALUATED_AT.plus(Duration.ofDays(1)));
        });
        assertThat(notifications.list(owner, null, PAGE).meta().total()).isEqualTo(1);
        assertThat(alerts.get(owner, alertId).armed()).isTrue();
        assertThat(alerts.get(owner, alertId).lastTriggeredAt()).contains(EVALUATED_AT);

        assertThat(notifications.list(stranger, null, PAGE).data()).isEmpty();
        assertThatThrownBy(() -> notifications.markRead(stranger, notification.id()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

        Instant readAt = notifications.markRead(owner, notification.id()).readAt();
        assertThat(readAt).isEqualTo(EVALUATED_AT.plusSeconds(1));
        when(clock.instant()).thenReturn(EVALUATED_AT.plusSeconds(2));
        assertThat(notifications.markRead(owner, notification.id()).readAt()).isEqualTo(readAt);
        assertThat(notifications.list(owner, false, PAGE).data()).isEmpty();

        alerts.delete(owner, alertId);
        assertThat(alerts.list(owner, null, PAGE).data()).isEmpty();
        assertThat(alerts.create(owner, product, 1_000).alertId()).isNotEqualTo(alertId);
        assertThat(notifications.list(owner, true, PAGE).data())
                .singleElement().extracting(NotificationResponse::alertId).isEqualTo(alertId);
    }

    @Test
    void evaluationRequiresCaptureTransactionAndFailureRollsBackOfferStateAndEvent() {
        var alert = alerts.create(owner, product, 1_000);
        UUID missingTrigger = UUID.randomUUID();
        assertThatThrownBy(() -> evaluator.evaluate(product, missingTrigger, EVALUATED_AT))
                .isInstanceOf(IllegalTransactionStateException.class);

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            lockProduct();
            promote(otherOffer, 900, EVALUATED_AT, EVALUATED_AT.plusSeconds(300));
            evaluator.evaluate(product, missingTrigger, EVALUATED_AT);
        })).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            lockProduct();
            UUID trigger = promote(otherOffer, 900, EVALUATED_AT, EVALUATED_AT.plusSeconds(300));
            evaluator.evaluate(product, trigger, EVALUATED_AT);
            assertThat(alerts.get(owner, alert.alertId()).armed()).isFalse();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE alert_id = ?", Long.class,
                    alert.alertId())).isEqualTo(1);
            throw new IllegalStateException("Falha da captura após a avaliação.");
        })).isInstanceOf(IllegalStateException.class).hasMessage("Falha da captura após a avaliação.");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM price_snapshots WHERE offer_id = ?", Long.class,
                otherOffer)).isZero();
        assertThat(jdbc.queryForObject("SELECT latest_snapshot_id FROM offers WHERE id = ?", UUID.class, otherOffer))
                .isNull();
        assertThat(alerts.get(owner, alert.alertId())).isEqualTo(alert);
        assertThat(notifications.list(owner, null, PAGE).data()).isEmpty();
    }

    private void addOffer(UUID offer, String sellerName) {
        UUID seller = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sellers (id, source_id, name, created_at, updated_at) VALUES (?, ?, ?, now(), now())
                """, seller, source, sellerName);
        jdbc.update("""
                INSERT INTO offers (id, source_id, listing_external_id, seller_id, product_id, mapping_status,
                                    created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'approved', now(), now())
                """, offer, source, offer.toString(), seller, product);
    }

    private void lockProduct() {
        jdbc.queryForObject("SELECT id FROM products WHERE id = ? FOR UPDATE", UUID.class, product);
    }

    private UUID promote(UUID offer, int priceCents, Instant observedAt, Instant validUntil) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO price_snapshots (id, offer_id, product_id, source_id, seller_id, seller_name,
                                             price_cents, currency, shipping_status, availability, source_url,
                                             observed_at, observed_at_basis, fetched_at, valid_until, origin,
                                             idempotency_key, content_digest)
                SELECT ?, o.id, o.product_id, o.source_id, o.seller_id, s.name, ?, 'BRL', 'unknown', 'in_stock',
                       'https://example.test/oferta', ?, 'fetched', ?, ?, 'collector', ?, repeat('a', 64)
                FROM offers o JOIN sellers s ON s.id = o.seller_id WHERE o.id = ?
                """, id, priceCents, timestamp(observedAt), timestamp(observedAt), timestamp(validUntil),
                id.toString(), offer);
        jdbc.update("UPDATE offers SET latest_snapshot_id = ? WHERE id = ?", id, offer);
        return id;
    }
}
