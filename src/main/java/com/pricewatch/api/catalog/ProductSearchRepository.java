package com.pricewatch.api.catalog;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Leitura de variantes publicadas no PostgreSQL. Filtro, menor preço, contagem e paginação acontecem no
 * banco, com parâmetros nomeados (nenhum valor do cliente é concatenado ao SQL).
 */
@Repository
public class ProductSearchRepository {
    /**
     * Condição de elegibilidade da última observação de uma oferta (alias o) e sua captura (alias s).
     * Mesma regra de {@link OfferEligibility#isEligible}; aqui ela precisa existir em SQL para filtrar e ordenar.
     */
    static final String ELIGIBLE = """
            (o.mapping_status = 'approved'
             AND s.availability = 'in_stock'
             AND s.price_cents IS NOT NULL
             AND s.currency = 'BRL'
             AND s.valid_until > :now)""";

    /** Menor preço elegível por variante. Empate de preço escolhe o menor ID de oferta. */
    private static final String PUBLISHED_PRODUCTS = """
            WITH eligible AS (
                SELECT DISTINCT ON (o.product_id)
                       o.product_id, o.id AS offer_id, s.price_cents, s.currency, s.observed_at, s.valid_until
                FROM offers o
                JOIN price_snapshots s ON s.id = o.latest_snapshot_id
                WHERE %s
                ORDER BY o.product_id, s.price_cents, o.id
            )
            SELECT p.id, p.name, b.name AS brand, p.image_url, p.category_id,
                   p.variant_attributes::text AS variant_attributes,
                   e.offer_id, e.price_cents, e.currency, e.observed_at, e.valid_until
            FROM products p
            LEFT JOIN brands b ON b.id = p.brand_id
            LEFT JOIN eligible e ON e.product_id = p.id
            WHERE p.status = 'published'
            """.formatted(ELIGIBLE);

    private static final String FILTERED_PRODUCTS = PUBLISHED_PRODUCTS + """
              AND (CAST(:pattern AS text) IS NULL
                   OR unaccent(lower(p.name)) LIKE unaccent(lower(CAST(:pattern AS text))) ESCAPE '\\')
              AND (CAST(:categoryId AS uuid) IS NULL OR p.category_id = CAST(:categoryId AS uuid))
              AND (CAST(:minPrice AS integer) IS NULL OR e.price_cents >= CAST(:minPrice AS integer))
              AND (CAST(:maxPrice AS integer) IS NULL OR e.price_cents <= CAST(:maxPrice AS integer))
            """;

    private static final String COUNT = "SELECT count(*) FROM (" + FILTERED_PRODUCTS + ") AS filtered";

    /** Sem preço elegível vai para o fim; o ID desempata e torna a paginação estável. */
    private static final String PAGE = FILTERED_PRODUCTS + """
            ORDER BY e.price_cents ASC NULLS LAST, p.id ASC
            LIMIT :limit OFFSET :offset
            """;

    private static final String ONE = PUBLISHED_PRODUCTS + "  AND p.id = :id\n";

    private static final TypeReference<TreeMap<String, String>> ATTRIBUTES = new TypeReference<>() {};

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper json;

    public ProductSearchRepository(NamedParameterJdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public long count(ProductSearch search, Instant now) {
        return jdbc.queryForObject(COUNT, filters(search, now), Long.class);
    }

    public List<ProductSummary> page(ProductSearch search, Instant now, int limit, long offset) {
        MapSqlParameterSource parameters = filters(search, now)
                .addValue("limit", limit, Types.INTEGER)
                .addValue("offset", offset, Types.BIGINT);
        return jdbc.query(PAGE, parameters, (row, index) -> toSummary(row));
    }

    /** Vazio quando o ID não existe ou a variante não está publicada; nos dois casos o cliente vê 404. */
    public Optional<ProductSummary> findPublished(UUID id, Instant now) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("now", timestamp(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("id", id, Types.OTHER);
        return jdbc.query(ONE, parameters, (row, index) -> toSummary(row)).stream().findFirst();
    }

    static OffsetDateTime timestamp(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static MapSqlParameterSource filters(ProductSearch search, Instant now) {
        return new MapSqlParameterSource()
                .addValue("now", timestamp(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("pattern", search.likePattern(), Types.VARCHAR)
                .addValue("categoryId", search.categoryId(), Types.OTHER)
                .addValue("minPrice", search.minPriceCents(), Types.INTEGER)
                .addValue("maxPrice", search.maxPriceCents(), Types.INTEGER);
    }

    private ProductSummary toSummary(ResultSet row) throws SQLException {
        UUID offerId = row.getObject("offer_id", UUID.class);
        Optional<EligiblePrice> lowest = offerId == null ? Optional.empty() : Optional.of(new EligiblePrice(
                offerId, row.getInt("price_cents"), row.getString("currency"),
                row.getObject("observed_at", OffsetDateTime.class).toInstant(),
                row.getObject("valid_until", OffsetDateTime.class).toInstant()));
        return new ProductSummary(row.getObject("id", UUID.class), row.getString("name"),
                Optional.ofNullable(row.getString("brand")), Optional.ofNullable(row.getString("image_url")),
                row.getObject("category_id", UUID.class),
                json.readValue(row.getString("variant_attributes"), ATTRIBUTES), lowest);
    }
}
