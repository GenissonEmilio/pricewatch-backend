package com.pricewatch.api.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pricewatch.api.catalog.VariantAttributes;
import com.pricewatch.api.catalog.VariantIdentity;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.jar.JarFile;
import java.util.regex.Pattern;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.json.JsonMapper;

/** Migrações e dados de teste contra PostgreSQL real. Cada teste usa um banco novo no mesmo servidor. */
class DatabaseMigrationsIT {
    private static final String MIGRATIONS = "classpath:db/migration";
    private static final String FIXTURES = "classpath:db/fixtures";
    private static final String PROMOTE_SCRIPT = "/tmp/promover-admin.sql";
    private static final Pattern DOCUMENTED_INDEX = Pattern.compile("^\\| `([a-z_]+_idx)` \\|");
    private static final List<String> FIXTURE_TABLES = List.of(
            "users", "categories", "brands", "products", "sources", "sellers", "offers", "price_snapshots", "alerts");

    private static PostgreSQLContainer postgres;

    @BeforeAll
    static void startPostgres() {
        postgres = TestDatabase.isolated();
        postgres.start();
        postgres.copyFileToContainer(MountableFile.forHostPath(Path.of("tools/db/promover-admin.sql")), PROMOTE_SCRIPT);
    }

    @AfterAll
    static void stopPostgres() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    @Test
    void emptyDatabaseReachesTheLatestVersion() throws SQLException {
        String database = newDatabase();

        var result = migrations(database).load().migrate();

        assertThat(result.success).isTrue();
        assertThat(result.migrationsExecuted).isEqualTo(8);
        assertThat(result.targetSchemaVersion).isEqualTo("8");
        migrations(database).load().validate();
        assertThat(tables(database)).containsExactlyInAnyOrder(
                "users", "auth_sessions", "refresh_tokens", "categories", "brands", "products", "sources", "sellers",
                "offers", "offer_mapping_events", "price_snapshots", "alerts", "notifications", "collector_leases",
                "collector_runs", "collector_pages", "collector_checkpoints", "collector_item_issues",
                "push_devices", "push_outbox", "flyway_schema_history");
        assertThat(count(database, "users")).isZero();
    }

    @Test
    void upgradeFromThePreviousVersionPreservesData() throws SQLException {
        String database = newDatabase();
        migrations(database).target(MigrationVersion.fromVersion("1")).load().migrate();
        execute(database, """
                INSERT INTO users VALUES ('00000000-0000-0000-0000-0000000000a1', 'Ana', 'ana@example.com', 'h',
                    'consumer', now(), now());
                INSERT INTO categories VALUES ('00000000-0000-0000-0000-0000000000c1', 'Celulares', now(), now());
                INSERT INTO products (id, category_id, name, model, equivalence_key, status, created_at, updated_at)
                    VALUES ('00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000c1', 'X',
                    'X1', repeat('a', 64), 'published', now(), now());
                INSERT INTO sources (id, code, name, validity_seconds, created_at, updated_at)
                    VALUES ('00000000-0000-0000-0000-0000000000e1', 'fonte', 'Fonte', 3600, now(), now());
                INSERT INTO sellers VALUES ('00000000-0000-0000-0000-0000000000f1',
                    '00000000-0000-0000-0000-0000000000e1', 's1', 'Loja', now(), now());
                INSERT INTO offers (id, source_id, listing_external_id, seller_external_id, seller_id, product_id,
                    mapping_status, created_at, updated_at) VALUES ('00000000-0000-0000-0000-000000000001',
                    '00000000-0000-0000-0000-0000000000e1', 'L1', 's1', '00000000-0000-0000-0000-0000000000f1',
                    '00000000-0000-0000-0000-0000000000d1', 'approved', now(), now());
                INSERT INTO price_snapshots (id, offer_id, product_id, source_id, seller_id, seller_name, price_cents,
                    currency, shipping_status, availability, source_url, observed_at, observed_at_basis, fetched_at,
                    valid_until, origin, collector_run_id, idempotency_key, content_digest)
                    VALUES ('00000000-0000-0000-0000-000000000101', '00000000-0000-0000-0000-000000000001',
                    '00000000-0000-0000-0000-0000000000d1', '00000000-0000-0000-0000-0000000000e1',
                    '00000000-0000-0000-0000-0000000000f1', 'Loja', 9990, 'BRL', 'unknown', 'in_stock',
                    'https://loja.example/p', '2026-01-01T12:00:00Z', 'fetched', '2026-01-01T12:00:00Z',
                    '2026-01-01T13:00:00Z', 'collector', null, 'k1', repeat('0', 64));
                """);

        var result = migrations(database).load().migrate();

        assertThat(result.migrationsExecuted).isEqualTo(7);
        assertThat(result.targetSchemaVersion).isEqualTo("8");
        assertThat(queryString(database, "SELECT email FROM users")).isEqualTo("ana@example.com");
        assertThat(queryString(database, "SELECT price_cents || ' ' || currency FROM price_snapshots"))
                .isEqualTo("9990 BRL");
        execute(database, """
                INSERT INTO collector_runs (id, source_id, fencing_token, started_at, status)
                    VALUES ('00000000-0000-0000-0000-000000000011', '00000000-0000-0000-0000-0000000000e1', 1,
                    now(), 'running');
                UPDATE price_snapshots SET collector_run_id = '00000000-0000-0000-0000-000000000011';
                """);
        assertThatThrownBy(() -> execute(database,
                "UPDATE price_snapshots SET collector_run_id = '00000000-0000-0000-0000-000000000099'"))
                .isInstanceOf(SQLException.class).hasMessageContaining("price_snapshots_collector_run_fk");
    }

    @Test
    void upgradeToTheSearchIndexesKeepsTheDataAndBuildsValidIndexes() throws SQLException {
        String database = newDatabase();
        migrations(database).target(MigrationVersion.fromVersion("3")).locations(MIGRATIONS, FIXTURES)
                .placeholders(Map.of("environment", "test")).load().migrate();
        Map<String, Long> before = fixtureCounts(database);
        String productsBefore = queryString(database, "SELECT string_agg(id || name, ',' ORDER BY id) FROM products");

        var result = migrationsWithTestData(database, "test").migrate();

        assertThat(result.migrationsExecuted).isEqualTo(5);
        assertThat(result.targetSchemaVersion).isEqualTo("8");
        assertThat(fixtureCounts(database)).isEqualTo(before);
        assertThat(queryString(database, "SELECT string_agg(id || name, ',' ORDER BY id) FROM products"))
                .isEqualTo(productsBefore);
        assertThat(queryString(database, """
                SELECT string_agg(i.relname || ':' || x.indisvalid, ',' ORDER BY i.relname)
                FROM pg_index x JOIN pg_class i ON i.oid = x.indexrelid
                WHERE i.relname IN ('products_search_trgm_idx', 'price_snapshots_eligible_idx',
                                    'price_snapshots_collector_run_idx')
                """)).isEqualTo("price_snapshots_collector_run_idx:true,price_snapshots_eligible_idx:true,"
                + "products_search_trgm_idx:true");
        assertThat(queryString(database, "SELECT catalog_search_text('Câmera ÉPSILON')")).isEqualTo("camera epsilon");
    }

    @Test
    void catalogHostingMigrationUpdatesOnlyTheExistingDemoAllowlist() throws SQLException {
        String database = newDatabase();
        migrations(database).target(MigrationVersion.fromVersion("6")).load().migrate();
        execute(database, """
                INSERT INTO sources (code, name, enabled, validity_seconds, allowed_hosts, created_at, updated_at)
                VALUES
                    ('catalogo-demo', 'Catálogo fictício', false, 86400,
                     ARRAY['pricewatch-catalogo-demo.officegenisson.chatgpt.site', 'example.org'], now(), now()),
                    ('outra-fonte', 'Outra fonte', true, 86400,
                     ARRAY['pricewatch-catalogo-demo.officegenisson.chatgpt.site'], now(), now());
                """);

        migrations(database).load().migrate();

        assertThat(queryString(database, """
                SELECT enabled::text || ':' || array_to_string(allowed_hosts, ',')
                FROM sources WHERE code = 'catalogo-demo'
                """)).isEqualTo("false:genissonemilio.github.io,example.org");
        assertThat(queryString(database, """
                SELECT enabled::text || ':' || array_to_string(allowed_hosts, ',')
                FROM sources WHERE code = 'outra-fonte'
                """)).isEqualTo("true:pricewatch-catalogo-demo.officegenisson.chatgpt.site");
    }

    @Test
    void catalogMaintenanceMigrationKeepsOffersAndStartsWithoutEvidenceOrRequiredAttributes() throws SQLException {
        String database = newDatabase();
        migrations(database).target(MigrationVersion.fromVersion("7")).locations(MIGRATIONS, FIXTURES)
                .placeholders(Map.of("environment", "test")).load().migrate();
        Map<String, Long> before = fixtureCounts(database);
        String offers = "SELECT string_agg(id || mapping_status || coalesce(product_id::text, '-')"
                + " || coalesce(latest_snapshot_id::text, '-'), ',' ORDER BY id) FROM offers";
        String offersBefore = queryString(database, offers);

        var result = migrationsWithTestData(database, "test").migrate();

        assertThat(result.migrationsExecuted).isEqualTo(1);
        assertThat(fixtureCounts(database)).isEqualTo(before);
        assertThat(queryString(database, offers)).isEqualTo(offersBefore);
        assertThat(queryString(database, """
                SELECT count(*) FROM offers
                WHERE listing_gtin IS NULL AND listing_model IS NULL AND listing_attributes = '{}'
                """)).isEqualTo(String.valueOf(before.get("offers")));
        assertThat(queryString(database, "SELECT count(*) FROM categories WHERE required_attributes <> '{}'"))
                .isEqualTo("0");
    }

    @Test
    void backupRestoresIntoAnEmptyDatabaseAtTheSameVersion() throws Exception {
        String original = newDatabase();
        migrationsWithTestData(original, "test").migrate();
        String restored = newDatabase();
        String dump = "/tmp/" + original + ".dump";

        ExecResult backup = postgres.execInContainer("pg_dump", "-U", postgres.getUsername(), "--format=custom",
                "--file=" + dump, original);
        ExecResult restore = postgres.execInContainer("pg_restore", "-U", postgres.getUsername(), "--no-owner",
                "--exit-on-error", "--dbname=" + restored, dump);

        assertThat(backup.getExitCode()).as(backup.getStderr()).isZero();
        assertThat(restore.getExitCode()).as(restore.getStderr()).isZero();
        assertThat(fixtureCounts(restored)).isEqualTo(fixtureCounts(original));
        migrations(restored).load().validate();
        assertThat(migrations(restored).load().info().current().getVersion().getVersion()).isEqualTo("8");
        assertThat(queryString(restored, "SELECT catalog_search_text('Câmera')")).isEqualTo("camera");
        assertThat(queryString(restored, "SELECT count(*) FROM offers WHERE latest_snapshot_id IS NOT NULL"))
                .isEqualTo(queryString(original, "SELECT count(*) FROM offers WHERE latest_snapshot_id IS NOT NULL"));
    }

    @Test
    void documentedIndexesAreExactlyTheOnesTheMigrationsCreate() throws Exception {
        String database = newDatabase();
        migrations(database).load().migrate();
        // Índices que não sustentam PRIMARY KEY nem UNIQUE declarados como restrição.
        String created = queryString(database, """
                SELECT string_agg(i.relname, ',' ORDER BY i.relname)
                FROM pg_index x
                JOIN pg_class i ON i.oid = x.indexrelid
                JOIN pg_namespace n ON n.oid = i.relnamespace
                WHERE n.nspname = 'public' AND i.relname <> 'flyway_schema_history_s_idx'
                  AND NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.conindid = x.indexrelid)
                """);

        assertThat(String.join(",", documentedIndexes())).isEqualTo(created);
    }

    @Test
    void testDataLoadsOnceAndRepeatedMigrationsDoNotDuplicateIt() throws SQLException {
        String database = newDatabase();

        migrationsWithTestData(database, "test").migrate();
        Map<String, Long> afterFirstLoad = fixtureCounts(database);
        migrationsWithTestData(database, "test").migrate();
        migrationsWithTestData(database, "development").migrate();

        assertThat(afterFirstLoad).containsEntry("users", 1L).containsEntry("products", 3L)
                .containsEntry("offers", 5L).containsEntry("price_snapshots", 5L).containsEntry("alerts", 1L);
        assertThat(fixtureCounts(database)).isEqualTo(afterFirstLoad);
        assertThat(queryString(database, """
                SELECT string_agg(o.listing_external_id || '>' || coalesce(s.price_cents::text, '-'), ',' ORDER BY o.id)
                FROM offers o LEFT JOIN price_snapshots s ON s.id = o.latest_snapshot_id
                """)).isEqualTo("L-100>189900,L-200>35000,L-300>-,L-400>459900,L-500>-");
    }

    @Test
    void testDataIsRefusedOutsideDevelopmentAndTest() throws SQLException {
        String database = newDatabase();

        assertThatThrownBy(() -> migrationsWithTestData(database, "production").migrate())
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("só podem ser carregados em development ou test");
        Flyway withoutEnvironment = migrations(database).locations(MIGRATIONS, FIXTURES).load();
        assertThatThrownBy(withoutEnvironment::migrate).isInstanceOf(FlywayException.class)
                .hasMessageContaining("environment");

        for (String table : FIXTURE_TABLES) {
            assertThat(count(database, table)).as(table).isZero();
        }
    }

    @Test
    void cleanIsDisabledSoUpdatesNeverResetTheDatabase() throws SQLException {
        String database = newDatabase();
        migrationsWithTestData(database, "test").migrate();

        assertThatThrownBy(() -> migrations(database).load().clean()).isInstanceOf(FlywayException.class);
        assertThat(count(database, "products")).isEqualTo(3);
    }

    @Test
    void fixtureVariantKeysMatchTheDomainIdentity() throws Exception {
        String database = newDatabase();
        migrationsWithTestData(database, "test").migrate();
        var json = JsonMapper.builder().build();

        try (Connection connection = connect(database); Statement statement = connection.createStatement();
             var rows = statement.executeQuery("""
                     SELECT p.category_id, b.name, p.model, p.variant_attributes::text, p.equivalence_key
                     FROM products p LEFT JOIN brands b ON b.id = p.brand_id
                     """)) {
            int checked = 0;
            while (rows.next()) {
                Map<String, String> attributes = new LinkedHashMap<>();
                json.readTree(rows.getString(4)).properties()
                        .forEach(entry -> attributes.put(entry.getKey(), entry.getValue().asString()));
                var identity = new VariantIdentity(rows.getObject(1, UUID.class), Optional.ofNullable(rows.getString(2)),
                        Optional.ofNullable(rows.getString(3)), VariantAttributes.of(attributes));
                assertThat(rows.getString(5)).isEqualTo(identity.equivalenceKey());
                checked++;
            }
            assertThat(checked).isEqualTo(3);
        }
    }

    @Test
    void adminIsCreatedOnlyByPromotingAnExistingAccount() throws Exception {
        String database = newDatabase();
        migrationsWithTestData(database, "test").migrate();

        ExecResult promoted = promote(database, " Pessoa@Example.com ");
        ExecResult repeated = promote(database, "pessoa@example.com");
        ExecResult unknown = promote(database, "ninguem@example.com");
        ExecResult missingEmail = postgres.execInContainer("psql", "-U", postgres.getUsername(), "-d", database,
                "-f", PROMOTE_SCRIPT);

        assertThat(promoted.getExitCode()).as(promoted.getStderr()).isZero();
        assertThat(promoted.getStderr()).contains("promovida a administradora");
        assertThat(repeated.getExitCode()).isZero();
        assertThat(repeated.getStderr()).contains("já é administradora");
        assertThat(unknown.getExitCode()).isNotZero();
        assertThat(unknown.getStderr()).contains("Cadastre a conta pela API");
        assertThat(missingEmail.getExitCode()).isNotZero();
        assertThat(queryString(database, "SELECT string_agg(email || ':' || role, ',') FROM users"))
                .isEqualTo("pessoa@example.com:admin");
    }

    @Test
    void packagedJarShipsMigrationsButNoTestData() throws Exception {
        try (var jar = new JarFile(System.getProperty("packaged.jar"))) {
            List<String> entries = new ArrayList<>();
            jar.stream().forEach(entry -> entries.add(entry.getName()));

            assertThat(entries).contains(
                    "BOOT-INF/classes/db/migration/V1__conta_catalogo_capturas_alertas.sql",
                    "BOOT-INF/classes/db/migration/V2__execucao_do_coletor.sql",
                    "BOOT-INF/classes/db/migration/V3__busca_sem_acentos.sql",
                    "BOOT-INF/classes/db/migration/V4__indices_de_busca_e_retencao.sql");
            assertThat(entries).noneMatch(name -> name.contains("fixtures") || name.contains("afterMigrate"));
        }
    }

    /** Nomes da tabela "Índices e acessos" de docs/MODELO_DADOS.md, em ordem alfabética. */
    private static List<String> documentedIndexes() throws IOException {
        List<String> lines = Files.readAllLines(Path.of("docs/MODELO_DADOS.md"));
        int start = lines.indexOf("## Índices e acessos");
        assertThat(start).as("seção Índices e acessos").isNotNegative();
        List<String> names = new ArrayList<>();
        for (String line : lines.subList(start + 1, lines.size())) {
            if (line.startsWith("## ")) {
                break;
            }
            var match = DOCUMENTED_INDEX.matcher(line);
            if (match.find()) {
                names.add(match.group(1));
            }
        }
        return names.stream().sorted().toList();
    }

    private static ExecResult promote(String database, String email) throws Exception {
        return postgres.execInContainer("psql", "-U", postgres.getUsername(), "-d", database,
                "-v", "email=" + email, "-f", PROMOTE_SCRIPT);
    }

    private static org.flywaydb.core.api.configuration.FluentConfiguration migrations(String database) {
        return Flyway.configure()
                .dataSource(jdbcUrl(database), postgres.getUsername(), postgres.getPassword())
                .locations(MIGRATIONS)
                .cleanDisabled(true)
                .validateMigrationNaming(true);
    }

    private static Flyway migrationsWithTestData(String database, String environment) {
        return migrations(database).locations(MIGRATIONS, FIXTURES)
                .placeholders(Map.of("environment", environment)).load();
    }

    private static String newDatabase() throws SQLException {
        String name = "pricewatch_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
        }
        return name;
    }

    private static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/" + database;
    }

    private static Connection connect(String database) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(database), postgres.getUsername(), postgres.getPassword());
    }

    private static void execute(String database, String sql) throws SQLException {
        try (Connection connection = connect(database); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static String queryString(String database, String sql) throws SQLException {
        try (Connection connection = connect(database); Statement statement = connection.createStatement();
             var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getString(1);
        }
    }

    private static long count(String database, String table) throws SQLException {
        return Long.parseLong(queryString(database, "SELECT count(*) FROM " + table));
    }

    private static Map<String, Long> fixtureCounts(String database) throws SQLException {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : FIXTURE_TABLES) {
            counts.put(table, count(database, table));
        }
        return counts;
    }

    private static List<String> tables(String database) throws SQLException {
        List<String> names = new ArrayList<>();
        try (Connection connection = connect(database); Statement statement = connection.createStatement();
             var rows = statement.executeQuery(
                     "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'")) {
            while (rows.next()) {
                names.add(rows.getString(1));
            }
        }
        return names;
    }
}
