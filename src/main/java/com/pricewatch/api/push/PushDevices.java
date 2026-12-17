package com.pricewatch.api.push;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class PushDevices {
    private final NamedParameterJdbcTemplate jdbc;

    PushDevices(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public UUID register(UUID userId, UUID sessionId, String token, String platform) {
        lockActiveSession(userId, sessionId);
        String canonicalToken = "Exponent" + token.substring(token.indexOf("PushToken"));
        return jdbc.query("""
                INSERT INTO push_devices (session_id, expo_token, platform)
                VALUES (:sessionId, :token, :platform)
                ON CONFLICT (expo_token) DO UPDATE
                   SET session_id = EXCLUDED.session_id, platform = EXCLUDED.platform
                 WHERE push_devices.session_id = EXCLUDED.session_id
                    OR NOT EXISTS (
                        SELECT 1 FROM auth_sessions previous
                         WHERE previous.id = push_devices.session_id
                           AND previous.revoked_at IS NULL AND previous.expires_at > statement_timestamp()
                    )
                RETURNING id
                """, Map.of("sessionId", sessionId, "token", canonicalToken, "platform", platform),
                (row, index) -> row.getObject("id", UUID.class))
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT));
    }

    @Transactional
    public void remove(UUID userId, UUID sessionId, UUID id) {
        lockActiveSession(userId, sessionId);
        jdbc.update("""
                UPDATE push_devices SET expo_token = NULL
                 WHERE id = :id AND session_id = :sessionId AND expo_token IS NOT NULL
                """, Map.of("id", id, "sessionId", sessionId));
    }

    private void lockActiveSession(UUID userId, UUID sessionId) {
        if (userId == null || jdbc.queryForList("""
                SELECT id FROM auth_sessions
                 WHERE id = :sessionId AND user_id = :userId
                   AND revoked_at IS NULL AND expires_at > statement_timestamp()
                 FOR UPDATE
                """, Map.of("sessionId", sessionId, "userId", userId), UUID.class).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }
}
