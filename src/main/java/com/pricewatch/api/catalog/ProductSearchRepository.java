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
 * Busca de variantes no PostgreSQL. Filtro, menor preço, contagem e paginação acontecem no banco, com
 * parâmetros nomeados (nenhum valor do cliente é concatenado ao SQL).
 */
@Repository
public class ProductSearchRepository {
    /**
     * Menor preço elegível por variante: última observação de cada oferta aprovada, em estoque, com preço,
     * em BRL e fresca (agora < valid_until). Empate de preço escolhe o menor ID de oferta.
     */
    private static final String FILTERED_PRODUCTS = """
            WITH eligible AS (
                SELECT DISTINCT ON (o.product_id)
                       o.product_id, o.id AS offer_id, s.price_cents, s.currency, s.observed_at, s.valid_until
                FROM offers o
                JOIN price_snapshots s ON s.id = o.latest_snapshot_id
                WHERE o.mapping_status = 'approved'
                  AND s.availability = 'in_stock'
                  AND s.price_cents IS NOT NULL
                  AND s.currency = 'BRL'
                  AND s.valid_until > :now
                ORDER BY o.product_id, s.price_cents, o.id
            )
            SELECT p.id, p.name, b.name AS brand, p.image_url, p.category_id,
                   p.variant_attributes::text AS variant_attributes,
                   e.offer_id, e.price_cents, e.currency, e.observed_at, e.valid_until
            FROM products p
            LEFT JOIN brands b ON b.id = p.brand_id
            LEFT JOIN eligible e ON e.product_id = p.id
            WHERE p.status = 'published'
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

    private static final TypeReference<TreeMap<String, String>> ATTRIBUTES = new TypeReference<>() {};

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper json;

    public ProductSearchRepository(NamedParameterJdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public long count(ProductSearch search, Instant now) {
        return jdbc.queryForObject(COUNT, parameters(search, now), Long.class);
    }

    public List<ProductSummary> page(ProductSearch search, Instant now, int limit, long offset) {
        MapSqlParameterSource parameters = parameters(search, now)
                .addValue("limit", limit, Types.INTEGER)
                .addValue("offset", offset, Types.BIGINT);
        return jdbc.query(PAGE, parameters, (row, index) -> toSummary(row));
    }

    private static MapSqlParameterSource parameters(ProductSearch search, Instant now) {
        return new MapSqlParameterSource()
                .addValue("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("pattern", search.likePattern(), Types.VARCHAR)
                .addValue("categoryId", search.categoryId(), Types.OTHER)
                .addValue("minPrice", search.minPriceCents(), Types.INTEGER)
                .addValue("maxPrice", search.maxPriceCents(), Types.INTEGER);
    }

    private ProductSummary toSummary(ResultSet row) throws SQLException {
        Optional<ProductSummary.LowestPrice> lowest = Optional.ofNullable(row.getObject("offer_id", UUID.class))
                .map(offerId -> lowestPrice(row, offerId));
        return new ProductSummary(row.getObject("id", UUID.class), row.getString("name"),
                Optional.ofNullable(row.getString("brand")), Optional.ofNullable(row.getString("image_url")),
                row.getObject("category_id", UUID.class),
                json.readValue(row.getString("variant_attributes"), ATTRIBUTES), lowest);
    }

    private static ProductSummary.LowestPrice lowestPrice(ResultSet row, UUID offerId) {
        try {
            return new ProductSummary.LowestPrice(offerId, row.getInt("price_cents"), row.getString("currency"),
                    row.getObject("observed_at", OffsetDateTime.class).toInstant(),
                    row.getObject("valid_until", OffsetDateTime.class).toInstant());
        } catch (SQLException exception) {
            throw new IllegalStateException("Falha ao ler o menor preço elegível.", exception);
        }
    }
}
