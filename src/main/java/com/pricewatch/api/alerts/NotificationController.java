package com.pricewatch.api.alerts;

import com.pricewatch.api.shared.dto.PageRequest;
import com.pricewatch.api.shared.http.DataEnvelope;
import com.pricewatch.api.shared.http.PageEnvelope;
import jakarta.validation.Valid;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/notifications")
class NotificationController {
    private final NotificationService notifications;

    NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping
    PageEnvelope<NotificationResponse> list(@AuthenticationPrincipal UUID userId,
                                           @RequestParam(required = false) Boolean read,
                                           @Valid @ModelAttribute PageRequest page) {
        return notifications.list(userId, read, page);
    }

    @PatchMapping("/{id}/read")
    DataEnvelope<NotificationResponse> markRead(@AuthenticationPrincipal UUID userId, @PathVariable UUID id,
                                                InputStream body) throws IOException {
        if (body.read() != -1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return new DataEnvelope<>(notifications.markRead(userId, id));
    }
}
