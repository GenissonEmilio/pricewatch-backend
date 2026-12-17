package com.pricewatch.api.alerts;

import java.time.Instant;
import java.util.UUID;

record NotificationResponse(UUID id, String type, UUID alertId, UUID productId, UUID offerId,
                            int priceCents, int targetPriceCents, String currency,
                            Instant observedAt, Instant createdAt, Instant readAt) {}
