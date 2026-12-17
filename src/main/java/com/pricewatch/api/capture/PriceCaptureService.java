package com.pricewatch.api.capture;

import com.pricewatch.api.alerts.AlertEvaluationService;
import com.pricewatch.api.capture.PriceCaptureRepository.OfferMapping;
import com.pricewatch.api.capture.PriceCaptureRepository.Provenance;
import com.pricewatch.api.capture.PriceCaptureRepository.StoredCapture;
import com.pricewatch.api.catalog.Observation;
import com.pricewatch.api.catalog.ObservationRank;
import com.pricewatch.api.catalog.PricePoint;
import com.pricewatch.api.catalog.ProductOffer;
import com.pricewatch.api.shared.http.DomainConflictException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PriceCaptureService {
    private static final Pattern ADMIN_KEY = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private static final Instant MIN_OBSERVED_AT = Instant.parse("0001-01-01T00:00:00Z");

    private final PriceCaptureRepository repository;
    private final AlertEvaluationService alerts;
    private final Clock clock;

    public PriceCaptureService(PriceCaptureRepository repository, AlertEvaluationService alerts, Clock clock) {
        this.repository = repository;
        this.alerts = alerts;
        this.clock = clock;
    }

    @Transactional
    public AdminOutcome captureAdmin(UUID adminId, UUID offerId, String key, String reason, Observation observation) {
        Objects.requireNonNull(adminId);
        if (key == null || !ADMIN_KEY.matcher(key).matches() || !validText(reason, 240)
                || !validObservation(observation)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var provenance = Provenance.admin(adminId, reason.strip());
        var normalized = databasePrecision(observation);
        var digest = digest(normalized, provenance.reason(), null);
        UUID productId = repository.approvedProduct(offerId).orElseThrow(PriceCaptureService::notFound);
        var offer = lockMapping(offerId, productId).orElseThrow(PriceCaptureService::notFound);
        var existing = repository.byKey(offerId, provenance.name(), key);
        if (existing.isPresent()) {
            var stored = existing.orElseThrow();
            if (!digest.equals(stored.digest())) {
                throw new DomainConflictException(DomainConflictException.Kind.IDEMPOTENCY_CONFLICT);
            }
            return new AdminOutcome(stored.point(), false);
        }
        if (!offer.allows(normalized.sourceUrl().getHost())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return new AdminOutcome(persist(offer, offer.seller(), provenance, key, digest, normalized), true);
    }

    @Transactional(timeout = 5)
    public CollectorOutcome captureCollector(UUID sourceId, UUID ownerId, long fencingToken, UUID runId,
            UUID productId, UUID offerId, String idempotencyKey, String providerObservationId, String sellerName,
            Observation observation) {
        if (!validText(idempotencyKey, 255) || !validText(sellerName, 160)
                || (providerObservationId != null && !validText(providerObservationId, 255))
                || !validObservation(observation)) {
            return CollectorOutcome.INVALID_OBSERVATION;
        }
        if (!repository.lockLease(sourceId, ownerId, fencingToken)) {
            return CollectorOutcome.LEASE_LOST;
        }

        var mapping = lockMapping(offerId, productId).filter(offer -> offer.sourceId().equals(sourceId));
        if (!repository.activeRun(sourceId, runId, fencingToken)) {
            return CollectorOutcome.LEASE_LOST;
        }
        if (mapping.isEmpty()) {
            return CollectorOutcome.INVALID_MAPPING;
        }
        var offer = mapping.orElseThrow();
        var provenance = Provenance.collector(runId, providerObservationId);
        var normalized = databasePrecision(observation);
        var seller = new ProductOffer.Seller(offer.seller().id(), sellerName.strip());
        var digest = digest(normalized, null, seller.name());

        var existing = repository.byKey(offerId, provenance.name(), idempotencyKey);
        if (existing.isEmpty() && providerObservationId != null) {
            existing = repository.byProviderId(sourceId, providerObservationId);
        }
        if (existing.isPresent()) {
            return replayCollector(existing.orElseThrow(), offerId, providerObservationId, seller.name(),
                    normalized, digest);
        }
        if (!offer.allows(normalized.sourceUrl().getHost())) {
            return CollectorOutcome.INVALID_OBSERVATION;
        }
        persist(offer, seller, provenance, idempotencyKey, digest, normalized);
        return CollectorOutcome.CREATED;
    }

    private Optional<OfferMapping> lockMapping(UUID offerId, UUID productId) {
        if (!repository.lockProduct(productId)) {
            return Optional.empty();
        }
        return repository.lockOffer(offerId, productId);
    }

    private PricePoint persist(OfferMapping offer, ProductOffer.Seller seller, Provenance provenance, String key,
            String digest, Observation observation) {
        UUID snapshotId = UUID.randomUUID();
        Instant recordedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var point = new PricePoint(snapshotId, offer.id(), seller, offer.source(), observation);
        Instant validUntil = observation.validUntil(Duration.ofSeconds(offer.validitySeconds()));
        repository.insert(offer, point, provenance, key, digest, validUntil, recordedAt);
        var rank = new ObservationRank(observation.observedAt(), observation.fetchedAt(), snapshotId);
        if (offer.current() == null || rank.supersedes(offer.current())) {
            repository.promote(offer.id(), snapshotId, recordedAt);
            alerts.evaluate(offer.productId(), snapshotId, recordedAt);
        }
        return point;
    }

    private boolean validObservation(Observation observation) {
        if (observation == null || !"https".equals(observation.sourceUrl().getScheme())
                || observation.observedAt().isBefore(MIN_OBSERVED_AT)
                || (observation.shipping() instanceof Observation.Shipping.Quoted quoted
                    && !validText(quoted.deliveryScope(), 240))) {
            return false;
        }
        try {
            observation.requireFetchedBy(clock.instant());
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static boolean validText(String value, int maxLength) {
        return value != null && !value.isBlank() && value.length() <= maxLength && value.indexOf(0) < 0;
    }

    private static Observation databasePrecision(Observation observation) {
        return new Observation(observation.priceCents(), observation.currency(), observation.shipping(),
                observation.availability(), observation.sourceUrl(),
                observation.observedAt().truncatedTo(ChronoUnit.MICROS), observation.observedAtBasis(),
                observation.fetchedAt().truncatedTo(ChronoUnit.MICROS));
    }

    private static CollectorOutcome replayCollector(StoredCapture existing, UUID offerId, String providerId,
            String sellerName, Observation observation, String digest) {
        if (!offerId.equals(existing.point().offerId())
                || !Objects.equals(providerId, existing.providerObservationId())) {
            return CollectorOutcome.CONFLICT;
        }
        if (digest.equals(existing.digest())) {
            return CollectorOutcome.REPLAYED;
        }
        if (providerId != null && sellerName.equals(existing.point().seller().name())) {
            Observation first = existing.point().observation();
            // O mesmo fato pode ser relido depois. O horário fornecido pelo provedor continua significativo.
            Instant observedAt = observation.observedAtBasis() == Observation.TimeBasis.FETCHED
                    ? first.observedAt() : observation.observedAt();
            if (observedAt.equals(first.observedAt()) && observation.observedAtBasis() == first.observedAtBasis()
                    && observation.priceCents().equals(first.priceCents()) && observation.currency().equals(first.currency())
                    && observation.shipping().equals(first.shipping()) && observation.availability() == first.availability()
                    && observation.sourceUrl().toString().equals(first.sourceUrl().toString())) {
                return CollectorOutcome.REPLAYED;
            }
        }
        return CollectorOutcome.CONFLICT;
    }

    private static String digest(Observation observation, String adminReason, String sellerName) {
        Observation.Shipping.Quoted quote =
                observation.shipping() instanceof Observation.Shipping.Quoted quoted ? quoted : null;
        String[] fields = {
                observation.priceCents().isPresent() ? Integer.toString(observation.priceCents().getAsInt()) : null,
                observation.currency().orElse(null), quote == null ? null : Integer.toString(quote.amountCents()),
                quote == null ? null : quote.deliveryScope(), observation.availability().name(),
                observation.sourceUrl().toString(), observation.observedAt().toString(),
                observation.observedAtBasis().name(), observation.fetchedAt().toString(), adminReason, sellerName
        };
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String field : fields) {
                byte[] bytes = field == null ? null : field.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes == null ? -1 : bytes.length).array());
                if (bytes != null) {
                    digest.update(bytes);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    public record AdminOutcome(PricePoint snapshot, boolean created) {}

    public enum CollectorOutcome {
        CREATED, REPLAYED, CONFLICT, INVALID_OBSERVATION, INVALID_MAPPING, LEASE_LOST
    }
}
