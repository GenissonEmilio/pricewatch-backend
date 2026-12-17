package com.pricewatch.api.alerts;

import com.pricewatch.api.alerts.AlertPolicy.Decision;
import com.pricewatch.api.alerts.AlertPolicy.EligiblePrice;
import com.pricewatch.api.catalog.EligiblePriceReader;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AlertEvaluationService {
    private final AlertRepository alerts;
    private final NotificationRepository notifications;
    private final EligiblePriceReader prices;
    private final AlertPolicy policy;

    AlertEvaluationService(AlertRepository alerts, NotificationRepository notifications, EligiblePriceReader prices,
                           @Value("${ALERT_MINIMUM_TRIGGER_INTERVAL:}") String interval) {
        this.alerts = alerts;
        this.notifications = notifications;
        this.prices = prices;
        this.policy = new AlertPolicy(interval.isEmpty() ? AlertPolicy.DEFAULT_MINIMUM_TRIGGER_INTERVAL
                : Duration.parse(interval));
    }

    /** A captura mantém o bloqueio da variante e chama este método ao promover uma nova observação corrente. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void evaluate(UUID productId, UUID triggerSnapshotId, Instant evaluatedAt) {
        Optional<EligiblePrice> bestPrice = prices.lowestEligiblePrice(productId, evaluatedAt)
                .map(price -> new EligiblePrice(productId, price.offerId(), price.priceCents(), price.currency(),
                        price.observedAt(), price.validUntil()));
        if (bestPrice.isEmpty()) {
            return;
        }

        for (AlertRepository.ActiveAlert alert : alerts.activeForProduct(productId)) {
            Decision decision = policy.evaluate(alert.state(), triggerSnapshotId, evaluatedAt, bestPrice);
            if (decision.state() != alert.state()
                    && decision.trigger().map(trigger -> notifications.insert(alert.userId(), trigger)).orElse(true)) {
                alerts.update(decision.state());
            }
        }
    }
}
