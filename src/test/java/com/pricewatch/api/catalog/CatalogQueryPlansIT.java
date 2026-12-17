package com.pricewatch.api.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.pricewatch.api.persistence.TestDatabase;
import com.pricewatch.api.shared.dto.PageRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Planos das consultas reais do catálogo sobre um catálogo sintético em volume (BE-018): 20 mil variantes,
 * 80 mil ofertas e 480 mil capturas. Os planos e tempos ficam no relatório do failsafe.
 */
class CatalogQueryPlansIT {
    private static PostgreSQLContainer postgres;
    private static SingleConnectionDataSource dataSource;
    private static NamedParameterJdbcTemplate jdbc;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static Instant now;

    @BeforeAll
    static void loadVolume() throws SQLException, IOException {
        // Dados em memória: o volume não depende do disco da máquina ou do runner de CI.
        postgres = TestDatabase.isolated()
                .withCreateContainerCmdModifier(command -> command.getHostConfig()
                        .withMemory(768L * 1024 * 1024)
                        .withMemorySwap(768L * 1024 * 1024))
                .withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));
        postgres.start();
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration").load().migrate();
        String script;
        try (var input = CatalogQueryPlansIT.class.getResourceAsStream("/db/volume/catalogo_em_volume.sql")) {
            script = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (Connection connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
                postgres.getPassword()); Statement statement = connection.createStatement()) {
            statement.execute(script);
        }
        dataSource = new SingleConnectionDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
                postgres.getPassword(), true);
        jdbc = new NamedParameterJdbcTemplate(dataSource);
        now = Instant.now();
        System.out.println(jdbc.queryForObject("""
                SELECT format('### tamanho de price_snapshots: %s linhas, tabela %s, índices %s, %s bytes por captura',
                    count(*), pg_size_pretty(pg_table_size('price_snapshots')),
                    pg_size_pretty(pg_indexes_size('price_snapshots')),
                    pg_total_relation_size('price_snapshots') / count(*))
                FROM price_snapshots
                """, new MapSqlParameterSource(), String.class));
    }

    @AfterAll
    static void stop() {
        if (dataSource != null) {
            dataSource.destroy();
        }
        if (postgres != null) {
            postgres.stop();
        }
    }

    @Test
    void searchUsesTheMeasuredIndexesAndNeverScansAllCaptures() {
        UUID category = categoryWithPublishedProducts();
        PageRequest first = new PageRequest(1, 20);

        assertUses(search("busca sem filtro", new ProductSearch(null, null, null, null), first),
                "price_snapshots_eligible_idx");
        assertUses(search("busca sem filtro, página 900", new ProductSearch(null, null, null, null),
                new PageRequest(900, 20)), "price_snapshots_eligible_idx");
        assertUses(search("busca por faixa de preço", new ProductSearch(null, null, 100000, 120000), first),
                "price_snapshots_eligible_idx");
        assertUses(search("busca q=camera alfa", new ProductSearch("camera alfa 1", null, null, null), first),
                "products_search_trgm_idx", "offers_approved_product_idx");
        assertUses(search("busca q=12345", new ProductSearch("12345", null, null, null), first),
                "products_search_trgm_idx");
        assertUses(search("busca por categoria", new ProductSearch(null, category, null, null), first),
                "products_category_status_idx", "offers_approved_product_idx");
        assertUses(search("busca por categoria e preço", new ProductSearch(null, category, 100000, 200000), first),
                "products_category_status_idx", "offers_approved_product_idx");
        assertUses(explain("busca total sem filtro", ProductSearchRepository.strategyFor(
                new ProductSearch(null, null, null, null)).count,
                ProductSearchRepository.filters(new ProductSearch(null, null, null, null), now)));
        assertUses(explain("busca total com q", ProductSearchRepository.strategyFor(
                new ProductSearch("camera", null, null, null)).count,
                ProductSearchRepository.filters(new ProductSearch("camera", null, null, null), now)),
                "products_search_trgm_idx");
    }

    @Test
    void detailOffersAndHistoryReadOnlyTheProductRows() {
        UUID product = productWithApprovedOffers();
        UUID offer = jdbc.queryForObject("SELECT id FROM offers WHERE product_id = :p ORDER BY id LIMIT 1",
                new MapSqlParameterSource("p", product), UUID.class);
        PageRequest first = new PageRequest(1, 20);

        assertUses(explain("detalhe", ProductSearchRepository.ONE, new MapSqlParameterSource()
                .addValue("now", ProductSearchRepository.timestamp(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("id", product, Types.OTHER)), "products_pkey", "offers_approved_product_idx");
        assertUses(explain("ofertas", ProductOfferRepository.PAGE, page(new MapSqlParameterSource()
                .addValue("productId", product, Types.OTHER)
                .addValue("now", ProductSearchRepository.timestamp(now), Types.TIMESTAMP_WITH_TIMEZONE), first)),
                "offers_approved_product_idx");
        for (int days : new int[]{30, 90}) {
            assertUses(explain("histórico " + days + " dias", PriceHistoryRepository.PAGE,
                    page(PriceHistoryRepository.parameters(product, new PriceHistoryQuery(days, null), now), first)),
                    "price_snapshots_product_history_idx");
        }
        assertUses(explain("histórico total 90 dias", PriceHistoryRepository.COUNT,
                PriceHistoryRepository.parameters(product, new PriceHistoryQuery(90, null), now)),
                "price_snapshots_product_history_idx");
        assertUses(explain("histórico por oferta", PriceHistoryRepository.PAGE,
                page(PriceHistoryRepository.parameters(product, new PriceHistoryQuery(90, offer), now), first)),
                "price_snapshots_product_history_idx");
    }

    @Test
    void bothLowestPriceStrategiesReturnTheSamePagesAndTotals() {
        UUID category = categoryWithPublishedProducts();
        List<ProductSearch> searches = List.of(
                new ProductSearch(null, null, null, null),
                new ProductSearch(null, null, 100000, 120000),
                new ProductSearch("camera", null, null, null),
                new ProductSearch("épsilon 1", null, 60000, 250000),
                new ProductSearch("ab", null, null, null),
                new ProductSearch(null, category, null, null),
                new ProductSearch(null, category, 150000, null));
        for (ProductSearch search : searches) {
            for (PageRequest page : List.of(new PageRequest(1, 50), new PageRequest(7, 50), new PageRequest(1, 1))) {
                MapSqlParameterSource parameters = page(ProductSearchRepository.filters(search, now), page);
                assertThat(rows(ProductSearchRepository.Strategy.PER_PRODUCT.page, parameters))
                        .as(search + " " + page)
                        .isEqualTo(rows(ProductSearchRepository.Strategy.GLOBAL.page, parameters));
            }
            MapSqlParameterSource filters = ProductSearchRepository.filters(search, now);
            assertThat(jdbc.queryForObject(ProductSearchRepository.Strategy.PER_PRODUCT.count, filters, Long.class))
                    .as(search.toString())
                    .isEqualTo(jdbc.queryForObject(ProductSearchRepository.Strategy.GLOBAL.count, filters, Long.class));
        }
    }

    private static Plan search(String name, ProductSearch search, PageRequest page) {
        return explain(name + " (" + ProductSearchRepository.strategyFor(search) + ")",
                ProductSearchRepository.strategyFor(search).page,
                page(ProductSearchRepository.filters(search, now), page));
    }

    private static List<String> rows(String sql, MapSqlParameterSource parameters) {
        return jdbc.query(sql, parameters, (row, index) -> row.getString("id") + " " + row.getString("offer_id")
                + " " + row.getString("price_cents"));
    }

    private static UUID categoryWithPublishedProducts() {
        return jdbc.queryForObject("""
                SELECT category_id FROM products WHERE status = 'published'
                GROUP BY category_id ORDER BY count(*) DESC, category_id LIMIT 1
                """, new MapSqlParameterSource(), UUID.class);
    }

    private static UUID productWithApprovedOffers() {
        return jdbc.queryForObject("""
                SELECT o.product_id FROM offers o JOIN products p ON p.id = o.product_id
                WHERE o.mapping_status = 'approved' AND p.status = 'published' ORDER BY o.id LIMIT 1
                """, new MapSqlParameterSource(), UUID.class);
    }

    /** O plano usa os índices esperados e nunca varre price_snapshots inteira, a tabela que cresce. */
    private static void assertUses(Plan plan, String... indexes) {
        assertThat(plan.nodes()).as(plan.name()).noneMatch(node -> node.startsWith("Seq Scan on price_snapshots"));
        for (String index : indexes) {
            assertThat(plan.nodes()).as(plan.name()).anyMatch(node -> node.endsWith("using " + index));
        }
    }

    private static MapSqlParameterSource page(MapSqlParameterSource parameters, PageRequest page) {
        return parameters.addValue("limit", page.pageSize(), Types.INTEGER)
                .addValue("offset", (long) (page.page() - 1) * page.pageSize(), Types.BIGINT);
    }

    private static Plan explain(String name, String sql, MapSqlParameterSource parameters) {
        String plan = jdbc.queryForObject("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + sql, parameters, String.class);
        JsonNode root = JSON.readTree(plan).get(0);
        List<String> lines = new ArrayList<>();
        List<String> nodes = new ArrayList<>();
        collect(root.path("Plan"), lines, nodes, 0);
        System.out.printf("%n### %s: %.1f ms%n%s%n", name, root.path("Execution Time").asDouble(),
                String.join("\n", lines));
        return new Plan(name, nodes);
    }

    private record Plan(String name, List<String> nodes) {}

    private static void collect(JsonNode node, List<String> lines, List<String> nodes, int depth) {
        String relation = node.path("Relation Name").asString("");
        String index = node.path("Index Name").asString("");
        String description = node.path("Node Type").asString() + (relation.isEmpty() ? "" : " on " + relation)
                + (index.isEmpty() ? "" : " using " + index);
        nodes.add(description);
        lines.add("  ".repeat(depth) + description + " rows=" + node.path("Actual Rows").asLong());
        node.path("Plans").forEach(child -> collect(child, lines, nodes, depth + 1));
    }
}
