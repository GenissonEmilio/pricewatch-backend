package com.pricewatch.api.catalog;

import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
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

    private static final String COUNT = "SELECT count(*) " + APPROVED_OFFERS;

    /** Elegíveis primeiro, por preço e ID; as demais depois, só por ID (preços de moedas diferentes não se comparam). */
    private static final String PAGE = """
            SELECT o.id, o.product_id, seller.id AS seller_id, seller.name AS seller_name,
                   source.code AS source_code, source.name AS source_name,
                   s.price_cents, s.currency, s.shipping_status, s.shipping_amount_cents, s.shipping_delivery_scope,
                   s.availability, s.source_url, s.observed_at, s.observed_at_basis, s.fetched_at, s.valid_until,
                   %s AS eligible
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
        Observation latest = observation(row);
        Instant validUntil = instant(row, "valid_until");
        boolean eligible = OfferEligibility.isEligible(OfferEligibility.MappingStatus.APPROVED, latest, validUntil, now);
        if (eligible != row.getBoolean("eligible")) {
            throw new IllegalStateException("Elegibilidade divergente entre banco e domínio na oferta "
                    + row.getObject("id", UUID.class));
        }
        return new ProductOffer(row.getObject("id", UUID.class), row.getObject("product_id", UUID.class),
                new ProductOffer.Seller(row.getObject("seller_id", UUID.class), row.getString("seller_name")),
                new ProductOffer.Source(row.getString("source_code"), row.getString("source_name")),
                latest, validUntil, OfferEligibility.freshness(validUntil, now), eligible);
    }

    private static Observation observation(ResultSet row) throws SQLException {
        int price = row.getInt("price_cents");
        OptionalInt priceCents = row.wasNull() ? OptionalInt.empty() : OptionalInt.of(price);
        Observation.Shipping shipping = "quoted".equals(row.getString("shipping_status"))
                ? new Observation.Shipping.Quoted(row.getInt("shipping_amount_cents"),
                        row.getString("shipping_delivery_scope"))
                : new Observation.Shipping.Unknown();
        return new Observation(priceCents, Optional.ofNullable(row.getString("currency")), shipping,
                Observation.Availability.valueOf(row.getString("availability").toUpperCase(Locale.ROOT)),
                URI.create(row.getString("source_url")), instant(row, "observed_at"),
                Observation.TimeBasis.valueOf(row.getString("observed_at_basis").toUpperCase(Locale.ROOT)),
                instant(row, "fetched_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }
}
