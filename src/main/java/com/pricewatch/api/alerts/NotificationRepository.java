package com.pricewatch.api.alerts;

import static com.pricewatch.api.alerts.AlertRepository.instant;
import static com.pricewatch.api.alerts.AlertRepository.timestamp;

import com.pricewatch.api.alerts.AlertPolicy.EligiblePrice;
import com.pricewatch.api.alerts.AlertPolicy.Trigger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class NotificationRepository {
    private static final String COLUMNS = """
            id, type, alert_id, product_id, offer_id, price_cents, target_price_cents, currency, observed_at, created_at,
            read_at
            """;
    private static final String FILTERED = """
            FROM notifications WHERE user_id = :userId
              AND (CAST(:read AS boolean) IS NULL OR (read_at IS NOT NULL) = :read)
            """;

    private final JdbcClient jdbc;

    NotificationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    boolean insert(UUID userId, Trigger trigger) {
        EligiblePrice price = trigger.price();
        return jdbc.sql("""
                INSERT INTO notifications (user_id, type, alert_id, product_id, offer_id, trigger_snapshot_id,
                                           price_cents, target_price_cents, currency, observed_at, created_at)
                VALUES (:userId, 'price_target_reached', :alertId, :productId, :offerId, :triggerSnapshotId,
                        :price, :target, :currency, :observedAt, :createdAt)
                ON CONFLICT (alert_id, trigger_snapshot_id) DO NOTHING
                """).param("userId", userId)
                .param("alertId", trigger.alertId())
                .param("productId", price.productId())
                .param("offerId", price.offerId())
                .param("triggerSnapshotId", trigger.triggerSnapshotId())
                .param("price", price.priceCents())
                .param("target", trigger.targetPriceCents())
                .param("currency", price.currency())
                .param("observedAt", timestamp(price.observedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("createdAt", timestamp(trigger.triggeredAt()), Types.TIMESTAMP_WITH_TIMEZONE).update() == 1;
    }

    long count(UUID userId, Boolean read) {
        return forList("SELECT count(*) " + FILTERED, userId, read).query(Long.class).single();
    }

    List<NotificationResponse> page(UUID userId, Boolean read, int limit, long offset) {
        return forList("SELECT " + COLUMNS + FILTERED + "ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset",
                userId, read).param("limit", limit).param("offset", offset)
                .query((row, index) -> notification(row)).list();
    }

    Optional<NotificationResponse> markRead(UUID userId, UUID id, Instant now) {
        return jdbc.sql("""
                UPDATE notifications SET read_at = COALESCE(read_at, :now)
                WHERE id = :id AND user_id = :userId
                RETURNING
                """ + COLUMNS).param("id", id).param("userId", userId)
                .param("now", timestamp(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .query((row, index) -> notification(row)).optional();
    }

    private JdbcClient.StatementSpec forList(String sql, UUID userId, Boolean read) {
        return jdbc.sql(sql).param("userId", userId).param("read", read, Types.BOOLEAN);
    }

    private static NotificationResponse notification(ResultSet row) throws SQLException {
        return new NotificationResponse(row.getObject("id", UUID.class), row.getString("type"),
                row.getObject("alert_id", UUID.class), row.getObject("product_id", UUID.class),
                row.getObject("offer_id", UUID.class), row.getInt("price_cents"), row.getInt("target_price_cents"),
                row.getString("currency"), instant(row, "observed_at"), instant(row, "created_at"), instant(row, "read_at"));
    }
}
