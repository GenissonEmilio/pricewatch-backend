package com.pricewatch.api.persistence;

import org.testcontainers.postgresql.PostgreSQLContainer;

/** Um PostgreSQL descartável por JVM de teste, iniciado no primeiro uso e removido pelo Testcontainers no fim. */
public final class TestDatabase {
    public static final String POSTGRES_IMAGE = "postgres:17.11";

    private TestDatabase() {
    }

    public static PostgreSQLContainer shared() {
        return Holder.CONTAINER;
    }

    private static final class Holder {
        private static final PostgreSQLContainer CONTAINER = start();

        private static PostgreSQLContainer start() {
            var container = new PostgreSQLContainer(POSTGRES_IMAGE);
            container.start();
            return container;
        }
    }
}
