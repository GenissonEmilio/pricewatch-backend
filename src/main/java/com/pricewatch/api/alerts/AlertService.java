package com.pricewatch.api.alerts;

import com.pricewatch.api.alerts.AlertPolicy.State;
import com.pricewatch.api.alerts.AlertPolicy.Status;
import com.pricewatch.api.shared.dto.PageRequest;
import com.pricewatch.api.shared.http.DomainConflictException;
import com.pricewatch.api.shared.http.PageEnvelope;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class AlertService {
    private final AlertRepository alerts;
    private final Clock clock;

    AlertService(AlertRepository alerts, Clock clock) {
        this.alerts = alerts;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageEnvelope<AlertResponse> list(UUID userId, String status, PageRequest page) {
        long total = alerts.count(userId, status);
        long offset = (long) (page.page() - 1) * page.pageSize();
        List<AlertResponse> items = offset >= total ? List.of() : alerts.page(userId, status, page.pageSize(), offset)
                .stream().map(AlertResponse::from).toList();
        return new PageEnvelope<>(items, new PageEnvelope.Meta(page.page(), page.pageSize(), total));
    }

    @Transactional(readOnly = true)
    public State get(UUID userId, UUID id) {
        return alerts.find(userId, id).orElseThrow(AlertService::notFound);
    }

    @Transactional
    public State create(UUID userId, UUID productId, int targetPriceCents) {
        alerts.lockProduct(productId).filter("published"::equals).orElseThrow(AlertService::notFound);
        State initial = AlertPolicy.create(UUID.randomUUID(), productId, targetPriceCents, clock.instant());
        return alerts.insert(userId, initial)
                .orElseThrow(() -> new DomainConflictException(DomainConflictException.Kind.ALERT_ALREADY_EXISTS));
    }

    @Transactional
    public State update(UUID userId, UUID id, OptionalInt targetPriceCents, Optional<Status> status) {
        lockOwnedProduct(userId, id);
        State current = get(userId, id);
        State next = AlertPolicy.patch(current, targetPriceCents, status, clock.instant());
        return next == current ? current : alerts.update(next);
    }

    @Transactional
    public void delete(UUID userId, UUID id) {
        lockOwnedProduct(userId, id);
        if (!alerts.delete(userId, id, clock.instant())) {
            throw notFound();
        }
    }

    private void lockOwnedProduct(UUID userId, UUID id) {
        UUID productId = alerts.findProductId(userId, id).orElseThrow(AlertService::notFound);
        alerts.lockProduct(productId).orElseThrow(AlertService::notFound);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
