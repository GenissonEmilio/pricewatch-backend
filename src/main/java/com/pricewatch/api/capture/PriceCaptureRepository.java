package com.pricewatch.api.capture;

import com.pricewatch.api.catalog.Observation;
import com.pricewatch.api.catalog.ObservationRank;
import com.pricewatch.api.catalog.ObservationRows;
import com.pricewatch.api.catalog.PricePoint;
import com.pricewatch.api.catalog.ProductOffer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class PriceCaptureRepository {
    private static final String SNAPSHOT = """
            SELECT s.*, source.code AS source_code, source.name AS source_name
            FROM price_snapshots s JOIN sources source ON source.id = s.source_id
            """;

    private final JdbcClient jdbc;

    PriceCaptureRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<UUID> approvedProduct(UUID offerId) {
        return jdbc.sql("SELECT product_id FROM offers WHERE id = :id AND mapping_status = 'approved'")
                .param("id", offerId).query(UUID.class).optional();
    }

    boolean lockProduct(UUID productId) {
        return jdbc.sql("SELECT id FROM products WHERE id = :id FOR UPDATE")
                .param("id", productId).query(UUID.class).optional().isPresent();
    }

    Optional<OfferMapping> lockOffer(UUID offerId, UUID productId) {
        return jdbc.sql("""
                SELECT source.id AS source_id, source.code AS source_code, source.name AS source_name,
                       source.validity_seconds, source.allowed_hosts, seller.id AS seller_id, seller.name AS seller_name,
                       s.id AS current_id, s.observed_at, s.fetched_at
                FROM offers o
                JOIN sources source ON source.id = o.source_id
                JOIN sellers seller ON seller.id = o.seller_id AND seller.source_id = source.id
                LEFT JOIN price_snapshots s ON s.id = o.latest_snapshot_id AND s.offer_id = o.id
                WHERE o.id = :offer AND o.product_id = :product AND o.mapping_status = 'approved'
                FOR UPDATE OF o
                """)
                .param("offer", offerId).param("product", productId)
                .query((row, index) -> mapOffer(row, offerId, productId)).optional();
    }

    boolean lockLease(UUID sourceId, UUID ownerId, long fencingToken) {
        return jdbc.sql("""
                SELECT source_id FROM collector_leases
                WHERE source_id = :source AND owner_id = :owner AND fencing_token = :token
                FOR UPDATE
                """)
                .param("source", sourceId).param("owner", ownerId).param("token", fencingToken)
                .query(UUID.class).optional().isPresent();
    }

    boolean activeRun(UUID sourceId, UUID runId, long fencingToken) {
        // A linha do lease já está bloqueada. clock_timestamp() inclui o tempo de espera pelos locks.
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM collector_leases lease
                    JOIN sources source ON source.id = lease.source_id
                    JOIN collector_runs run ON run.source_id = lease.source_id
                    WHERE lease.source_id = :source AND source.enabled
                      AND lease.expires_at > clock_timestamp()
                      AND run.id = :run AND run.fencing_token = :token AND run.status = 'running'
                )
                """)
                .param("source", sourceId).param("run", runId).param("token", fencingToken)
                .query(Boolean.class).single();
    }

    Optional<StoredCapture> byKey(UUID offerId, String origin, String key) {
        return jdbc.sql(SNAPSHOT + " WHERE s.offer_id = :offer AND s.origin = :origin AND s.idempotency_key = :key")
                .param("offer", offerId).param("origin", origin).param("key", key)
                .query((row, index) -> mapSnapshot(row)).optional();
    }

    Optional<StoredCapture> byProviderId(UUID sourceId, String providerId) {
        return jdbc.sql(SNAPSHOT + " WHERE s.source_id = :source AND s.provider_observation_id = :providerId")
                .param("source", sourceId).param("providerId", providerId)
                .query((row, index) -> mapSnapshot(row)).optional();
    }

    void insert(OfferMapping offer, PricePoint snapshot, Provenance origin, String key, String digest,
            Instant validUntil, Instant recordedAt) {
        Observation observation = snapshot.observation();
        Observation.Shipping.Quoted quote =
                observation.shipping() instanceof Observation.Shipping.Quoted quoted ? quoted : null;
        jdbc.sql("""
                INSERT INTO price_snapshots (id, offer_id, product_id, source_id, seller_id, seller_name,
                    price_cents, currency, shipping_status, shipping_amount_cents, shipping_delivery_scope, availability,
                    source_url, observed_at, observed_at_basis, fetched_at, valid_until, origin, collector_run_id,
                    admin_user_id, admin_reason, idempotency_key, content_digest, provider_observation_id, recorded_at)
                VALUES (:id, :offer, :product, :source, :seller, :sellerName, :price, :currency, :shipping, :shippingAmount,
                    :shippingScope, :availability, :url, :observed, :basis, :fetched, :validUntil, :origin, :run,
                    :admin, :reason, :key, :digest, :providerId, :recorded)
                """)
                .param("id", snapshot.id()).param("offer", offer.id()).param("product", offer.productId())
                .param("source", offer.sourceId()).param("seller", snapshot.seller().id())
                .param("sellerName", snapshot.seller().name())
                .param("price", observation.priceCents().isPresent() ? observation.priceCents().getAsInt() : null)
                .param("currency", observation.currency().orElse(null))
                .param("shipping", quote == null ? "unknown" : "quoted")
                .param("shippingAmount", quote == null ? null : quote.amountCents())
                .param("shippingScope", quote == null ? null : quote.deliveryScope())
                .param("availability", observation.availability().name().toLowerCase(Locale.ROOT))
                .param("url", observation.sourceUrl().toString())
                .param("observed", observation.observedAt().atOffset(ZoneOffset.UTC))
                .param("basis", observation.observedAtBasis().name().toLowerCase(Locale.ROOT))
                .param("fetched", observation.fetchedAt().atOffset(ZoneOffset.UTC))
                .param("validUntil", validUntil.atOffset(ZoneOffset.UTC))
                .param("origin", origin.name()).param("run", origin.runId())
                .param("admin", origin.adminId()).param("reason", origin.reason())
                .param("key", key).param("digest", digest).param("providerId", origin.providerObservationId())
                .param("recorded", recordedAt.atOffset(ZoneOffset.UTC))
                .update();
    }

    void promote(UUID offerId, UUID snapshotId, Instant updatedAt) {
        jdbc.sql("UPDATE offers SET latest_snapshot_id = :snapshot, updated_at = :now WHERE id = :offer")
                .param("snapshot", snapshotId).param("now", updatedAt.atOffset(ZoneOffset.UTC))
                .param("offer", offerId).update();
    }

    private static OfferMapping mapOffer(ResultSet row, UUID offerId, UUID productId) throws SQLException {
        UUID currentId = row.getObject("current_id", UUID.class);
        ObservationRank current = currentId == null ? null : new ObservationRank(
                ObservationRows.instant(row, "observed_at"), ObservationRows.instant(row, "fetched_at"), currentId);
        var allowedHosts = row.getArray("allowed_hosts");
        try {
            return new OfferMapping(offerId, productId, row.getObject("source_id", UUID.class),
                    new ProductOffer.Source(row.getString("source_code"), row.getString("source_name")),
                    new ProductOffer.Seller(row.getObject("seller_id", UUID.class), row.getString("seller_name")),
                    row.getInt("validity_seconds"), (String[]) allowedHosts.getArray(), current);
        } finally {
            allowedHosts.free();
        }
    }

    private static StoredCapture mapSnapshot(ResultSet row) throws SQLException {
        var point = new PricePoint(row.getObject("id", UUID.class), row.getObject("offer_id", UUID.class),
                new ProductOffer.Seller(row.getObject("seller_id", UUID.class), row.getString("seller_name")),
                new ProductOffer.Source(row.getString("source_code"), row.getString("source_name")),
                ObservationRows.observation(row));
        return new StoredCapture(point, row.getString("content_digest"), row.getString("provider_observation_id"));
    }

    record OfferMapping(UUID id, UUID productId, UUID sourceId, ProductOffer.Source source,
                        ProductOffer.Seller seller, int validitySeconds, String[] allowedHosts,
                        ObservationRank current) {
        boolean allows(String host) {
            return Arrays.stream(allowedHosts).anyMatch(host::equalsIgnoreCase);
        }
    }

    record StoredCapture(PricePoint point, String digest, String providerObservationId) {}

    record Provenance(String name, UUID runId, UUID adminId, String reason, String providerObservationId) {
        static Provenance admin(UUID userId, String reason) {
            return new Provenance("admin", null, userId, reason, null);
        }

        static Provenance collector(UUID runId, String providerObservationId) {
            return new Provenance("collector", runId, null, null, providerObservationId);
        }
    }
}
