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

    public static PostgreSQLContainer isolated() {
        return new PostgreSQLContainer(POSTGRES_IMAGE)
                .withCreateContainerCmdModifier(command -> command.getHostConfig()
                        .withMemory(384L * 1024 * 1024)
                        .withMemorySwap(384L * 1024 * 1024)
                        .withNanoCPUs(1_000_000_000L));
    }

    private static final class Holder {
        private static final PostgreSQLContainer CONTAINER = start();

        private static PostgreSQLContainer start() {
            var container = isolated();
            container.start();
            return container;
        }
    }
}
