package com.pricewatch.api.catalog;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Capturas reais de uma variante em [desde, agora]. O filtro usa price_snapshots.product_id, a variante no
 * momento da captura: um remapeamento posterior não reescreve o histórico. Capturas sem preço também entram,
 * com preço nulo; nenhum ponto é inventado ou preenchido.
 */
@Repository
public class PriceHistoryRepository {
    private static final String WINDOW = """
            FROM price_snapshots s
            JOIN sources source ON source.id = s.source_id
            WHERE s.product_id = :productId
              AND s.observed_at >= :since AND s.observed_at <= :now
              AND (CAST(:offerId AS uuid) IS NULL OR s.offer_id = CAST(:offerId AS uuid))
            """;

    private static final String COUNT = "SELECT count(*) " + WINDOW;

    /** Mais recente primeiro; o ID desempata capturas no mesmo instante e estabiliza a paginação. */
    private static final String PAGE = """
            SELECT s.id, s.offer_id, s.seller_id, s.seller_name, source.code AS source_code,
                   source.name AS source_name, s.price_cents, s.currency, s.shipping_status,
                   s.shipping_amount_cents, s.shipping_delivery_scope, s.availability, s.source_url,
                   s.observed_at, s.observed_at_basis, s.fetched_at
            %s
            ORDER BY s.observed_at DESC, s.id DESC
            LIMIT :limit OFFSET :offset
            """.formatted(WINDOW);

    private final NamedParameterJdbcTemplate jdbc;

    public PriceHistoryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long count(UUID productId, PriceHistoryQuery query, Instant now) {
        return jdbc.queryForObject(COUNT, parameters(productId, query, now), Long.class);
    }

    public List<PricePoint> page(UUID productId, PriceHistoryQuery query, Instant now, int limit, long offset) {
        MapSqlParameterSource parameters = parameters(productId, query, now)
                .addValue("limit", limit, Types.INTEGER)
                .addValue("offset", offset, Types.BIGINT);
        return jdbc.query(PAGE, parameters, (row, index) -> toPoint(row));
    }

    private static MapSqlParameterSource parameters(UUID productId, PriceHistoryQuery query, Instant now) {
        return new MapSqlParameterSource()
                .addValue("productId", productId, Types.OTHER)
                .addValue("offerId", query.offerId(), Types.OTHER)
                .addValue("since", ProductSearchRepository.timestamp(now.minus(query.window())),
                        Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("now", ProductSearchRepository.timestamp(now), Types.TIMESTAMP_WITH_TIMEZONE);
    }

    private static PricePoint toPoint(ResultSet row) throws SQLException {
        return new PricePoint(row.getObject("id", UUID.class), row.getObject("offer_id", UUID.class),
                new ProductOffer.Seller(row.getObject("seller_id", UUID.class), row.getString("seller_name")),
                new ProductOffer.Source(row.getString("source_code"), row.getString("source_name")),
                ObservationRows.observation(row));
    }
}
