package com.pricewatch.api.alerts;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.pricewatch.api.alerts.AlertPolicy.Status;
import com.pricewatch.api.shared.dto.PageRequest;
import com.pricewatch.api.shared.http.DataEnvelope;
import com.pricewatch.api.shared.http.PageEnvelope;
import com.pricewatch.api.shared.validation.PriceCents;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/alerts")
class AlertController {
    private static final String STATUS = "active|paused";

    private final AlertService alerts;

    AlertController(AlertService alerts) {
        this.alerts = alerts;
    }

    @GetMapping
    PageEnvelope<AlertResponse> list(@AuthenticationPrincipal UUID userId,
                                    @RequestParam(required = false) @Pattern(regexp = STATUS) String status,
                                    @Valid @ModelAttribute PageRequest page) {
        return alerts.list(userId, status, page);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    DataEnvelope<AlertResponse> create(@AuthenticationPrincipal UUID userId, @Valid @RequestBody CreateAlert request) {
        var alert = alerts.create(userId, request.productId(), request.targetPriceCents());
        return new DataEnvelope<>(AlertResponse.from(alert));
    }

    @GetMapping("/{id}")
    DataEnvelope<AlertResponse> get(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        return new DataEnvelope<>(AlertResponse.from(alerts.get(userId, id)));
    }

    @PatchMapping("/{id}")
    DataEnvelope<AlertResponse> update(@AuthenticationPrincipal UUID userId, @PathVariable UUID id,
                                       @Valid @RequestBody UpdateAlert request) {
        if (request.targetPriceCents == null && request.status == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        OptionalInt target = request.targetPriceCents == null ? OptionalInt.empty()
                : OptionalInt.of(request.targetPriceCents);
        Optional<Status> status = Optional.ofNullable(request.status).map(Status::fromValue);
        return new DataEnvelope<>(AlertResponse.from(alerts.update(userId, id, target, status)));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        alerts.delete(userId, id);
    }

    record CreateAlert(@NotNull UUID productId, @NotNull @PriceCents Integer targetPriceCents) {}

    static final class UpdateAlert {
        @PriceCents
        private Integer targetPriceCents;

        @Pattern(regexp = STATUS)
        private String status;

        @JsonSetter(nulls = Nulls.FAIL)
        public void setTargetPriceCents(Integer targetPriceCents) {
            this.targetPriceCents = targetPriceCents;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setStatus(String status) {
            this.status = status;
        }
    }
}
