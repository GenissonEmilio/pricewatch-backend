package com.pricewatch.api.catalog;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Ofertas aprovadas de uma variante, cada uma com a última observação aceita. Ofertas pendentes,
 * rejeitadas ou ainda sem captura não aparecem. A ordem e a paginação acontecem no banco.
 */
@Repository
public class ProductOfferRepository {
    private static final String APPROVED_OFFERS = """
            FROM offers o
            JOIN price_snapshots s ON s.id = o.latest_snapshot_id
            JOIN sellers seller ON seller.id = o.seller_id
            JOIN sources source ON source.id = o.source_id
            WHERE o.product_id = :productId AND o.mapping_status = 'approved'
            """;

    static final String COUNT = "SELECT count(*) " + APPROVED_OFFERS;

    /** Elegíveis primeiro, por preço e ID; as demais depois, só por ID (preços de moedas diferentes não se comparam). */
    static final String PAGE = """
            SELECT o.id, o.product_id, seller.id AS seller_id, seller.name AS seller_name,
                   source.code AS source_code, source.name AS source_name,
                   s.price_cents, s.currency, s.shipping_status, s.shipping_amount_cents, s.shipping_delivery_scope,
                   s.availability, s.source_url, s.observed_at, s.observed_at_basis, s.fetched_at, s.valid_until,
                   %s AS eligible,
                   (SELECT CASE WHEN lease.suspended_at IS NOT NULL THEN 'suspended'
                                WHEN run.status = 'succeeded' THEN 'ok' ELSE 'failed' END
                    FROM collector_runs run LEFT JOIN collector_leases lease ON lease.source_id = run.source_id
                    WHERE run.source_id = o.source_id AND run.status <> 'running'
                    ORDER BY run.started_at DESC LIMIT 1) AS collection_status,
                   (SELECT run.finished_at FROM collector_runs run
                    WHERE run.source_id = o.source_id AND run.status = 'succeeded'
                    ORDER BY run.started_at DESC LIMIT 1) AS last_success_at
            %s
            ORDER BY eligible DESC, CASE WHEN %s THEN s.price_cents END ASC, o.id ASC
            LIMIT :limit OFFSET :offset
            """.formatted(ProductSearchRepository.ELIGIBLE, APPROVED_OFFERS, ProductSearchRepository.ELIGIBLE);

    private final NamedParameterJdbcTemplate jdbc;

    public ProductOfferRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long count(UUID productId) {
        return jdbc.queryForObject(COUNT, new MapSqlParameterSource().addValue("productId", productId, Types.OTHER),
                Long.class);
    }

    public List<ProductOffer> page(UUID productId, Instant now, int limit, long offset) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("productId", productId, Types.OTHER)
                .addValue("now", ProductSearchRepository.timestamp(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("limit", limit, Types.INTEGER)
                .addValue("offset", offset, Types.BIGINT);
        return jdbc.query(PAGE, parameters, (row, index) -> toOffer(row, now));
    }

    /**
     * A observação passa pelo modelo de domínio, que revalida URL, moeda, frete e datas; o selo de
     * elegível vem de {@link OfferEligibility} e precisa coincidir com a ordem calculada no banco.
     */
    private static ProductOffer toOffer(ResultSet row, Instant now) throws SQLException {
        Observation latest = ObservationRows.observation(row);
        Instant validUntil = ObservationRows.instant(row, "valid_until");
        boolean eligible = OfferEligibility.isEligible(OfferEligibility.MappingStatus.APPROVED, latest, validUntil, now);
        if (eligible != row.getBoolean("eligible")) {
            throw new IllegalStateException("Elegibilidade divergente entre banco e domínio na oferta "
                    + row.getObject("id", UUID.class));
        }
        return new ProductOffer(row.getObject("id", UUID.class), row.getObject("product_id", UUID.class),
                new ProductOffer.Seller(row.getObject("seller_id", UUID.class), row.getString("seller_name")),
                new ProductOffer.Source(row.getString("source_code"), row.getString("source_name")),
                latest, validUntil, OfferEligibility.freshness(validUntil, now), eligible, collection(row));
    }

    private static ProductOffer.Collection collection(ResultSet row) throws SQLException {
        String status = row.getString("collection_status");
        Optional<Instant> lastSuccess = row.getObject("last_success_at") == null
                ? Optional.empty() : Optional.of(ObservationRows.instant(row, "last_success_at"));
        return new ProductOffer.Collection(status == null ? ProductOffer.CollectionStatus.NOT_COLLECTED
                : ProductOffer.CollectionStatus.valueOf(status.toUpperCase(Locale.ROOT)), lastSuccess);
    }
}
