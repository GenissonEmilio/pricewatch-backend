package com.pricewatch.api.push;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PushOutbox {
    static final int MAX_SEND_ATTEMPTS = 5;
    static final int MAX_RECEIPT_ATTEMPTS = 5;
    static final Duration LEASE = Duration.ofMinutes(1);

    private final NamedParameterJdbcTemplate jdbc;

    PushOutbox(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Claim> claim(Instant now) {
        UUID claimId = UUID.randomUUID();
        return jdbc.query("""
                WITH next AS (
                    SELECT id, CASE WHEN state = 'pending' THEN send_attempts < :maxSend
                                    ELSE receipt_attempts < :maxReceipt END AS can_attempt
                      FROM push_outbox
                     WHERE state IN ('pending', 'accepted') AND available_at <= :now
                     ORDER BY available_at, id
                     LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE push_outbox q
                   SET available_at = :leaseUntil, claim_id = :claimId,
                       send_attempts = q.send_attempts
                           + CASE WHEN q.state = 'pending' AND next.can_attempt THEN 1 ELSE 0 END,
                       receipt_attempts = q.receipt_attempts
                           + CASE WHEN q.state = 'accepted' AND next.can_attempt THEN 1 ELSE 0 END
                  FROM next WHERE q.id = next.id
                RETURNING q.id, q.ticket_id, q.send_attempts, q.receipt_attempts, next.can_attempt
                """, Map.of("now", Timestamp.from(now), "leaseUntil", Timestamp.from(now.plus(LEASE)),
                        "claimId", claimId, "maxSend", MAX_SEND_ATTEMPTS, "maxReceipt", MAX_RECEIPT_ATTEMPTS),
                (row, index) -> new Claim(row.getObject("id", UUID.class), claimId,
                        row.getString("ticket_id"), row.getInt("send_attempts"), row.getInt("receipt_attempts"),
                        row.getBoolean("can_attempt"))).stream().findFirst();
    }

    Optional<Target> target(Claim claim) {
        return jdbc.query("""
                SELECT d.expo_token, n.id AS notification_id, n.product_id, n.type
                  FROM push_outbox q
                  JOIN push_devices d ON d.id = q.device_id AND d.session_id = q.session_id
                  JOIN notifications n ON n.id = q.notification_id
                  JOIN auth_sessions s ON s.id = q.session_id AND s.user_id = n.user_id
                 WHERE q.id = :id AND q.claim_id = :claimId AND q.available_at > statement_timestamp()
                   AND d.expo_token IS NOT NULL AND s.revoked_at IS NULL AND s.expires_at > statement_timestamp()
                """, Map.of("id", claim.id(), "claimId", claim.claimId()), (row, index) -> new Target(
                        row.getString("expo_token"), row.getObject("notification_id", UUID.class),
                        row.getObject("product_id", UUID.class), row.getString("type"))).stream().findFirst();
    }

    void finish(Claim claim, State state, Instant availableAt, String ticketId) {
        jdbc.update("""
                UPDATE push_outbox SET state = :state, available_at = :availableAt, ticket_id = :ticketId,
                       receipt_attempts = CASE WHEN :state = 'pending' THEN 0 ELSE receipt_attempts END,
                       claim_id = NULL
                 WHERE id = :id AND claim_id = :claimId
                """, claimParameters(claim).addValue("state", state.name())
                        .addValue("availableAt", Timestamp.from(availableAt)).addValue("ticketId", ticketId));
    }

    @Transactional
    public void invalidateDevice(Claim claim, Instant now) {
        jdbc.update("""
                WITH rejected AS (
                    UPDATE push_outbox SET state = 'failed', available_at = :now, claim_id = NULL
                     WHERE id = :id AND claim_id = :claimId
                    RETURNING device_id, session_id
                )
                UPDATE push_devices d SET expo_token = NULL
                  FROM rejected r
                 WHERE d.id = r.device_id AND d.session_id = r.session_id AND d.expo_token IS NOT NULL
                """, claimParameters(claim).addValue("now", Timestamp.from(now)));
    }

    private static MapSqlParameterSource claimParameters(Claim claim) {
        return new MapSqlParameterSource("id", claim.id()).addValue("claimId", claim.claimId());
    }

    enum State { pending, accepted, handed_off, failed, cancelled }

    record Claim(UUID id, UUID claimId, String ticketId, int sendAttempts, int receiptAttempts, boolean canAttempt) {}

    record Target(String expoToken, UUID notificationId, UUID productId, String type) {
        @Override
        public String toString() {
            return "Target[notificationId=" + notificationId + ", productId=" + productId + ", type=" + type + "]";
        }
    }
}
