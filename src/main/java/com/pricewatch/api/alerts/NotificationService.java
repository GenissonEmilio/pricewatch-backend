package com.pricewatch.api.alerts;

import com.pricewatch.api.shared.dto.PageRequest;
import com.pricewatch.api.shared.http.PageEnvelope;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class NotificationService {
    private final NotificationRepository notifications;
    private final Clock clock;

    NotificationService(NotificationRepository notifications, Clock clock) {
        this.notifications = notifications;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageEnvelope<NotificationResponse> list(UUID userId, Boolean read, PageRequest page) {
        long total = notifications.count(userId, read);
        long offset = (long) (page.page() - 1) * page.pageSize();
        List<NotificationResponse> items = offset >= total ? List.of()
                : notifications.page(userId, read, page.pageSize(), offset);
        return new PageEnvelope<>(items, new PageEnvelope.Meta(page.page(), page.pageSize(), total));
    }

    @Transactional
    public NotificationResponse markRead(UUID userId, UUID id) {
        return notifications.markRead(userId, id, clock.instant())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
