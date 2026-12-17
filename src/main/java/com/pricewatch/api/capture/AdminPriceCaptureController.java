package com.pricewatch.api.capture;

import com.pricewatch.api.catalog.Observation;
import com.pricewatch.api.catalog.ProductController.SnapshotResponse;
import com.pricewatch.api.shared.http.DataEnvelope;
import jakarta.validation.Valid;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/admin/offers/{id}/price-snapshots")
public class AdminPriceCaptureController {
    private final PriceCaptureService captures;

    public AdminPriceCaptureController(PriceCaptureService captures) {
        this.captures = captures;
    }

    @PostMapping
    public ResponseEntity<DataEnvelope<SnapshotResponse>> capture(@AuthenticationPrincipal UUID adminId,
            @PathVariable UUID id, @RequestHeader("Idempotency-Key") String key,
            @Valid @RequestBody SnapshotInput input) {
        Observation observation;
        try {
            observation = input.observation().toObservation();
        } catch (IllegalArgumentException | DateTimeParseException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            var result = captures.captureAdmin(adminId, id, key, input.reason(), observation);
            var status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
            return ResponseEntity.status(status).body(new DataEnvelope<>(SnapshotResponse.from(result.snapshot())));
        } catch (CannotCreateTransactionException | DataAccessResourceFailureException
                | TransientDataAccessException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
