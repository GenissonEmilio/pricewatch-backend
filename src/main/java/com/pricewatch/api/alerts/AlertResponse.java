package com.pricewatch.api.alerts;

import java.time.Instant;
import java.util.UUID;

record AlertResponse(UUID id, UUID productId, int targetPriceCents, String currency, String status,
                     Instant lastTriggeredAt, Instant createdAt, Instant updatedAt) {
    static AlertResponse from(AlertPolicy.State state) {
        return new AlertResponse(state.alertId(), state.productId(), state.targetPriceCents(), "BRL",
                state.status().value(), state.lastTriggeredAt().orElse(null), state.createdAt(), state.updatedAt());
    }
}
