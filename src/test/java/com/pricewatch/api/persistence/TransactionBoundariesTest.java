package com.pricewatch.api.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pricewatch.api.catalog.Category;
import com.pricewatch.api.catalog.CategoryRepository;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Commit, rollback e transação compartilhada contra PostgreSQL real. Os dois serviços de teste
 * reproduzem o padrão da captura: o serviço externo abre a transação e o interno exige participar dela.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "APP_ENV=test", "DATABASE_URL=jdbc:postgresql://localhost:5432/pricewatch_test", "spring.config.import="
})
class TransactionBoundariesTest {
    private static final String PREFIX = "tx-test-";

    @Autowired
    private OuterService outer;
    @Autowired
    private InnerService inner;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private List<DataSource> dataSources;

    @AfterEach
    void removeTestRows() {
        jdbc.update("DELETE FROM categories WHERE name LIKE ?", PREFIX + "%");
    }

    @Test
    void startupAppliedTheMigrationsAndValidatedTheMapping() {
        assertThat(jdbc.queryForObject("SELECT max(version::int) FROM flyway_schema_history WHERE success",
                Integer.class)).isEqualTo(3);
        assertThat(dataSources).hasSize(1).first().isInstanceOf(HikariDataSource.class);
        assertThat(((HikariDataSource) dataSources.getFirst()).getPoolName()).isEqualTo("pricewatch");
    }

    @Test
    void outerAndInnerServicesShareOneTransactionAndOneConnection() {
        String first = name();
        String second = name();

        Observed observed = outer.writeBoth(first, second, false);

        assertThat(observed.innerTransactionId()).isEqualTo(observed.outerTransactionId());
        assertThat(observed.activeConnectionsInside()).isEqualTo(1);
        assertThat(storedNames()).containsExactlyInAnyOrder(first, second);
    }

    @Test
    void failureAfterBothWritesRollsBackEverything() {
        assertThatThrownBy(() -> outer.writeBoth(name(), name(), true)).isInstanceOf(IllegalStateException.class);

        assertThat(storedNames()).isEmpty();
    }

    @Test
    void constraintViolationInTheInnerServiceRollsBackTheOuterWrite() {
        String existing = name();
        outer.writeBoth(existing, name(), false);
        String outerOnly = name();

        assertThatThrownBy(() -> outer.writeBoth(outerOnly, existing.toUpperCase(), false))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(storedNames()).doesNotContain(outerOnly).hasSize(2);
    }

    @Test
    void internalOperationRefusesToRunWithoutTheCallersTransaction() {
        assertThatThrownBy(() -> inner.write(name())).isInstanceOf(IllegalTransactionStateException.class);

        assertThat(storedNames()).isEmpty();
    }

    @Test
    void repositoryCommitsWithoutAnExplicitServiceTransaction(@Autowired CategoryRepository repository) {
        var category = new Category(UUID.randomUUID(), name(), Instant.parse("2026-01-01T00:00:00Z"));

        repository.save(category);

        assertThat(repository.findById(category.getId())).get()
                .extracting(Category::getName, Category::getCreatedAt)
                .containsExactly(category.getName(), Instant.parse("2026-01-01T00:00:00Z"));
    }

    private List<String> storedNames() {
        return jdbc.queryForList("SELECT name FROM categories WHERE name LIKE ?", String.class, PREFIX + "%");
    }

    private static String name() {
        return PREFIX + UUID.randomUUID();
    }

    record Observed(long outerTransactionId, long innerTransactionId, int activeConnectionsInside) {
    }

    @TestConfiguration
    static class Services {
        @Bean
        InnerService innerService(CategoryRepository repository, JdbcTemplate jdbc, DataSource dataSource) {
            return new InnerService(repository, jdbc, (HikariDataSource) dataSource);
        }

        @Bean
        OuterService outerService(CategoryRepository repository, JdbcTemplate jdbc, InnerService inner) {
            return new OuterService(repository, jdbc, inner);
        }
    }

    static class OuterService {
        private final CategoryRepository repository;
        private final JdbcTemplate jdbc;
        private final InnerService inner;

        OuterService(CategoryRepository repository, JdbcTemplate jdbc, InnerService inner) {
            this.repository = repository;
            this.jdbc = jdbc;
            this.inner = inner;
        }

        @Transactional
        public Observed writeBoth(String outerName, String innerName, boolean failAfterWrites) {
            repository.save(new Category(UUID.randomUUID(), outerName, Instant.now()));
            long outerTransaction = currentTransaction(jdbc);
            InnerService.Result result = inner.write(innerName);
            if (failAfterWrites) {
                throw new IllegalStateException("Falha simulada depois das duas gravações.");
            }
            return new Observed(outerTransaction, result.transactionId(), result.activeConnections());
        }
    }

    static class InnerService {
        private final CategoryRepository repository;
        private final JdbcTemplate jdbc;
        private final HikariDataSource pool;

        InnerService(CategoryRepository repository, JdbcTemplate jdbc, HikariDataSource pool) {
            this.repository = repository;
            this.jdbc = jdbc;
            this.pool = pool;
        }

        /** Operação interna: participa da transação de quem chama e nunca abre uma própria. */
        @Transactional(propagation = Propagation.MANDATORY)
        public Result write(String name) {
            repository.saveAndFlush(new Category(UUID.randomUUID(), name, Instant.now()));
            return new Result(currentTransaction(jdbc), pool.getHikariPoolMXBean().getActiveConnections());
        }

        record Result(long transactionId, int activeConnections) {
        }
    }

    private static long currentTransaction(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT txid_current()", Long.class);
    }
}
