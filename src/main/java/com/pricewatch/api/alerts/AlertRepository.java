package com.pricewatch.api.alerts;

import com.pricewatch.api.alerts.AlertPolicy.State;
import com.pricewatch.api.alerts.AlertPolicy.Status;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class AlertRepository {
    private static final String COLUMNS = """
            id, product_id, target_price_cents, status, armed, last_triggered_at, created_at, updated_at
            """;
    private static final String OWNED = """
            FROM alerts WHERE user_id = :userId AND deleted_at IS NULL
            """;
    private static final String FILTERED = OWNED + "AND (CAST(:status AS text) IS NULL OR status = :status)\n";

    private final JdbcClient jdbc;

    AlertRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<String> lockProduct(UUID productId) {
        return jdbc.sql("SELECT status FROM products WHERE id = :id FOR UPDATE")
                .param("id", productId).query(String.class).optional();
    }

    Optional<State> insert(UUID userId, State state) {
        return jdbc.sql("""
                INSERT INTO alerts (id, user_id, product_id, target_price_cents, status, armed, created_at, updated_at)
                VALUES (:id, :userId, :productId, :target, :status, :armed, :createdAt, :createdAt)
                ON CONFLICT (user_id, product_id) WHERE deleted_at IS NULL DO NOTHING
                RETURNING
                """ + COLUMNS)
                .param("id", state.alertId())
                .param("userId", userId)
                .param("productId", state.productId())
                .param("target", state.targetPriceCents())
                .param("status", state.status().value())
                .param("armed", state.armed())
                .param("createdAt", timestamp(state.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .query((row, index) -> state(row)).optional();
    }

    Optional<State> find(UUID userId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + OWNED + "AND id = :id")
                .param("userId", userId).param("id", id).query((row, index) -> state(row)).optional();
    }

    Optional<UUID> findProductId(UUID userId, UUID id) {
        return jdbc.sql("SELECT product_id " + OWNED + "AND id = :id")
                .param("userId", userId).param("id", id).query(UUID.class).optional();
    }

    long count(UUID userId, String status) {
        return forList("SELECT count(*) " + FILTERED, userId, status).query(Long.class).single();
    }

    List<State> page(UUID userId, String status, int limit, long offset) {
        return forList("SELECT " + COLUMNS + FILTERED + "ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset",
                userId, status).param("limit", limit).param("offset", offset)
                .query((row, index) -> state(row)).list();
    }

    List<ActiveAlert> activeForProduct(UUID productId) {
        return jdbc.sql("""
                SELECT user_id,
                """ + COLUMNS + """
                FROM alerts WHERE product_id = :productId AND status = 'active' AND deleted_at IS NULL
                """).param("productId", productId)
                .query((row, index) -> new ActiveAlert(row.getObject("user_id", UUID.class), state(row))).list();
    }

    State update(State state) {
        return jdbc.sql("""
                UPDATE alerts SET target_price_cents = :target, status = :status, armed = :armed,
                                  last_triggered_at = :lastTriggeredAt, updated_at = :updatedAt
                WHERE id = :id AND deleted_at IS NULL
                RETURNING
                """ + COLUMNS)
                .param("id", state.alertId())
                .param("target", state.targetPriceCents())
                .param("status", state.status().value())
                .param("armed", state.armed())
                .param("lastTriggeredAt", state.lastTriggeredAt().map(AlertRepository::timestamp).orElse(null),
                        Types.TIMESTAMP_WITH_TIMEZONE)
                .param("updatedAt", timestamp(state.updatedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .query((row, index) -> state(row)).single();
    }

    boolean delete(UUID userId, UUID id, Instant now) {
        return jdbc.sql("""
                UPDATE alerts SET deleted_at = :now, updated_at = :now
                WHERE id = :id AND user_id = :userId AND deleted_at IS NULL
                """).param("id", id).param("userId", userId)
                .param("now", timestamp(now), Types.TIMESTAMP_WITH_TIMEZONE).update() == 1;
    }

    private JdbcClient.StatementSpec forList(String sql, UUID userId, String status) {
        return jdbc.sql(sql).param("userId", userId).param("status", status, Types.VARCHAR);
    }

    private static State state(ResultSet row) throws SQLException {
        return new State(row.getObject("id", UUID.class), row.getObject("product_id", UUID.class),
                row.getInt("target_price_cents"), Status.fromValue(row.getString("status")), row.getBoolean("armed"),
                Optional.ofNullable(instant(row, "last_triggered_at")), instant(row, "created_at"), instant(row, "updated_at"));
    }

    static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    static OffsetDateTime timestamp(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    record ActiveAlert(UUID userId, State state) {}
}
