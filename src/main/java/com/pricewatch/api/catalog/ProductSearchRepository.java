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

    private static final String COLUMNS = """
            SELECT p.id, p.name, b.name AS brand, p.image_url, p.category_id,
                   p.variant_attributes::text AS variant_attributes,
                   e.offer_id, e.price_cents, e.currency, e.observed_at, e.valid_until
            """;

    /**
     * Estratégia global: o menor preço de todas as variantes de uma vez, a partir das capturas elegíveis
     * (índice price_snapshots_eligible_idx). Melhor quando o filtro não restringe as variantes.
     */
    private static final String GLOBAL_PRODUCTS = """
            WITH eligible AS (
                SELECT DISTINCT ON (o.product_id)
                       o.product_id, o.id AS offer_id, s.price_cents, s.currency, s.observed_at, s.valid_until
                FROM offers o
                JOIN price_snapshots s ON s.id = o.latest_snapshot_id
                WHERE %s
                ORDER BY o.product_id, s.price_cents, o.id
            )
            %s
            FROM products p
            LEFT JOIN brands b ON b.id = p.brand_id
            LEFT JOIN eligible e ON e.product_id = p.id
            WHERE p.status = 'published'
            """.formatted(ELIGIBLE, COLUMNS);

    /**
     * Estratégia por variante: o menor preço só das variantes que passaram nos filtros, pelo índice de ofertas
     * aprovadas. Melhor com categoria ou termo de busca, que reduzem as variantes antes do cálculo.
     */
    private static final String PER_PRODUCT = """
            %s
            FROM products p
            LEFT JOIN brands b ON b.id = p.brand_id
            LEFT JOIN LATERAL (
                SELECT o.id AS offer_id, s.price_cents, s.currency, s.observed_at, s.valid_until
                FROM offers o
                JOIN price_snapshots s ON s.id = o.latest_snapshot_id
                WHERE o.product_id = p.id AND %s
                ORDER BY s.price_cents, o.id
                LIMIT 1
            ) e ON true
            WHERE p.status = 'published'
            """.formatted(COLUMNS, ELIGIBLE);

    /** Mesmos filtros nas duas estratégias; o menor preço (e) tem as mesmas colunas e o mesmo desempate. */
    private static final String FILTERS = """
              AND (CAST(:pattern AS text) IS NULL
                   OR catalog_search_text(p.name) LIKE catalog_search_text(CAST(:pattern AS text)) ESCAPE '\\')
              AND (CAST(:categoryId AS uuid) IS NULL OR p.category_id = CAST(:categoryId AS uuid))
              AND (CAST(:minPrice AS integer) IS NULL OR e.price_cents >= CAST(:minPrice AS integer))
              AND (CAST(:maxPrice AS integer) IS NULL OR e.price_cents <= CAST(:maxPrice AS integer))
            """;

    /** Sem preço elegível vai para o fim; o ID desempata e torna a paginação estável. */
    private static final String ORDER_AND_PAGE = """
            ORDER BY e.price_cents ASC NULLS LAST, p.id ASC
            LIMIT :limit OFFSET :offset
            """;

    static final String ONE = PER_PRODUCT + "  AND p.id = :id\n";

    /** Termo mais curto que um trigrama não usa o índice de busca e quase não reduz as variantes. */
    private static final int SELECTIVE_TERM_LENGTH = 3;

    enum Strategy {
        GLOBAL(GLOBAL_PRODUCTS), PER_PRODUCT(ProductSearchRepository.PER_PRODUCT);

        final String count;
        final String page;

        Strategy(String products) {
            this.count = "SELECT count(*) FROM (" + products + FILTERS + ") AS filtered";
            this.page = products + FILTERS + ORDER_AND_PAGE;
        }
    }

    /** Escolha medida na BE-018 (docs/MODELO_DADOS.md, "Planos de consulta"); as duas dão o mesmo resultado. */
    static Strategy strategyFor(ProductSearch search) {
        boolean selectiveTerm = search.q() != null && search.q().length() >= SELECTIVE_TERM_LENGTH;
        return search.categoryId() != null || selectiveTerm ? Strategy.PER_PRODUCT : Strategy.GLOBAL;
    }

    private static final TypeReference<TreeMap<String, String>> ATTRIBUTES = new TypeReference<>() {};

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper json;

    public ProductSearchRepository(NamedParameterJdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public long count(ProductSearch search, Instant now) {
        return jdbc.queryForObject(strategyFor(search).count, filters(search, now), Long.class);
    }

    public List<ProductSummary> page(ProductSearch search, Instant now, int limit, long offset) {
        MapSqlParameterSource parameters = filters(search, now)
                .addValue("limit", limit, Types.INTEGER)
                .addValue("offset", offset, Types.BIGINT);
        return jdbc.query(strategyFor(search).page, parameters, (row, index) -> toSummary(row));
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

    static MapSqlParameterSource filters(ProductSearch search, Instant now) {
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
