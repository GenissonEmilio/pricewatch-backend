package com.pricewatch.api.persistence;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/**
 * Aponta toda aplicação de teste (APP_ENV=test) para o PostgreSQL descartável de {@link TestDatabase}.
 * Registrado em src/test/resources/META-INF/spring.factories, por isso os testes HTTP não precisam
 * declarar banco. A validação de DATABASE_URL continua acontecendo antes, com o valor do próprio teste.
 */
public final class TestDatabaseInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    public static final String JWT_TEST_KEY = newJwtTestKey();

    private static String newJwtTestKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        var environment = context.getEnvironment();
        if (!"test".equals(environment.getProperty("APP_ENV"))) {
            return;
        }
        var database = TestDatabase.shared();
        environment.getPropertySources().addFirst(new MapPropertySource("testDatabase", Map.of(
                "spring.datasource.url", database.getJdbcUrl(),
                "spring.datasource.username", database.getUsername(),
                "spring.datasource.password", database.getPassword(),
                "spring.datasource.hikari.maximum-pool-size", 4,
                "spring.datasource.hikari.minimum-idle", 0,
                "JWT_SIGNING_KEY", JWT_TEST_KEY)));
    }
}
