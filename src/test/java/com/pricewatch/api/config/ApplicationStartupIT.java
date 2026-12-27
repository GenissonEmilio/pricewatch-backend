package com.pricewatch.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.pricewatch.api.persistence.TestDatabase;
import com.pricewatch.api.persistence.TestDatabaseInitializer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ApplicationStartupIT {
    @Test
    void packagedJarReadsDotEnvMigratesTheDatabaseAndServesHttp() throws Exception {
        var database = TestDatabase.shared();
        Path directory = Path.of(System.getProperty("test.working.directory"), "valid-config").toAbsolutePath();
        Files.createDirectories(directory);
        Files.writeString(directory.resolve(".env"), """
                APP_ENV=test
                DATABASE_URL=%s
                DATABASE_USERNAME=%s
                DATABASE_PASSWORD=%s
                JWT_SIGNING_KEY=%s
                PORT=0
                HOST=127.0.0.1
                CORS_ORIGINS=
                """.formatted(database.getJdbcUrl(), database.getUsername(), database.getPassword(),
                        TestDatabaseInitializer.JWT_TEST_KEY));
        Path log = directory.resolve("application.log");
        var builder = new ProcessBuilder(javaCommand())
                .directory(directory.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        isolateEnvironment(builder);
        Process process = builder.start();
        String healthRequestId;
        try (var client = HttpClient.newHttpClient()) {
            var portPattern = Pattern.compile("Tomcat started on port (\\d+)");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            int port = 0;
            while (System.nanoTime() < deadline && process.isAlive()) {
                var match = portPattern.matcher(Files.readString(log));
                if (match.find()) {
                    port = Integer.parseInt(match.group(1));
                    break;
                }
                Thread.sleep(100);
            }
            assertThat(port).as("HTTP port from packaged JAR log").isPositive();
            URI uri = URI.create("http://127.0.0.1:" + port + "/api/v1/health");
            var response = client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("{\"data\":{\"status\":\"ok\"}}");
            healthRequestId = response.headers().firstValue("X-Request-Id").orElseThrow();
            var preflight = client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5))
                    .header("Origin", "https://unexpected.example")
                    .header("Access-Control-Request-Method", "GET")
                    .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(preflight.statusCode()).isEqualTo(403);
        } finally {
            process.destroy();
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
            }
        }
        var mapper = JsonMapper.builder().build();
        var healthEvent = Files.readAllLines(log).stream()
                .filter(line -> line.contains(healthRequestId))
                .map(mapper::readTree)
                .findFirst().orElseThrow();
        assertThat(healthEvent.path("message").asString()).isEqualTo("http_request_completed");
        assertThat(healthEvent.path("request_id").asString()).isEqualTo(healthRequestId);
        assertThat(healthEvent.path("route").asString()).isEqualTo("/health");
        assertThat(healthEvent.path("http_status").asInt()).isEqualTo(200);
        assertThat(healthEvent.path("duration_ms").isIntegralNumber()).isTrue();
        try (var connection = DriverManager.getConnection(
                database.getJdbcUrl(), database.getUsername(), database.getPassword());
             var rows = connection.createStatement().executeQuery(
                     "SELECT string_agg(version, ',' ORDER BY installed_rank) FROM flyway_schema_history")) {
            rows.next();
            assertThat(rows.getString(1)).as("migrações aplicadas pelo JAR na inicialização").isEqualTo("1,2,3,4,5,6,7,8");
        }
    }

    @Test
    void packagedJarStopsBeforeServingWhenTheDatabaseIsUnreachable() throws Exception {
        Path directory = Path.of(System.getProperty("test.working.directory")).toAbsolutePath();
        Files.createDirectories(directory);
        Path log = directory.resolve("unreachable-database.log");
        var command = new ArrayList<>(javaCommand());
        command.addAll(List.of("--spring.config.import=", "--APP_ENV=test", "--PORT=0",
                "--DATABASE_URL=jdbc:postgresql://127.0.0.1:1/pricewatch", "--DATABASE_USERNAME=pricewatch",
                "--DATABASE_PASSWORD=FAKE_SECRET", "--JWT_SIGNING_KEY=" + TestDatabaseInitializer.JWT_TEST_KEY));
        var builder = new ProcessBuilder(command).directory(directory.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile());
        isolateEnvironment(builder);
        Process process = builder.start();
        try {
            assertThat(process.waitFor(30, TimeUnit.SECONDS)).as("JAR should stop without a database").isTrue();
            assertThat(process.exitValue()).isNotZero();
            assertThat(Files.readString(log)).doesNotContain("FAKE_SECRET", "Tomcat started");
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "invalid-uri", "unresolved-placeholder"})
    void packagedJarFailsBeforeServingAndDoesNotPrintCredentials(String scenario) throws Exception {
        Path directory = Path.of(System.getProperty("test.working.directory")).toAbsolutePath();
        Files.createDirectories(directory);
        Path log = directory.resolve(scenario + ".log");
        var command = new ArrayList<>(javaCommand());
        command.addAll(List.of("--spring.config.import=", "--APP_ENV=test"));
        if (scenario.equals("invalid-uri")) {
            command.add("--DATABASE_URL=jdbc:postgresql://user:FAKE_SECRET@[bad/pricewatch");
        } else if (scenario.equals("unresolved-placeholder")) {
            command.add("--DATABASE_URL=jdbc:postgresql://db/pricewatch?password=FAKE_SECRET&user=${PRICEWATCH_UNDEFINED_FOR_TEST}");
        }
        var builder = new ProcessBuilder(command).directory(directory.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile());
        isolateEnvironment(builder);
        Process process = builder.start();
        try {
            assertThat(process.waitFor(20, TimeUnit.SECONDS)).as("JAR should stop on invalid configuration").isTrue();
            assertThat(process.exitValue()).isNotZero();
            assertThat(Files.readString(log)).contains("DATABASE_URL", ".env.example")
                    .doesNotContain("FAKE_SECRET", "Tomcat started");
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    private List<String> javaCommand() {
        return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx256m", "-XX:ActiveProcessorCount=2", "-jar",
                Path.of(System.getProperty("packaged.jar")).toAbsolutePath().toString());
    }

    private void isolateEnvironment(ProcessBuilder builder) {
        builder.environment().keySet().removeIf(key -> key.startsWith("SPRING_") || key.startsWith("LOGGING_")
                || List.of("APP_ENV", "DATABASE_URL", "DATABASE_USERNAME", "DATABASE_PASSWORD", "DATABASE_POOL_SIZE",
                        "PORT", "HOST", "CORS_ORIGINS", "SERVER_PORT", "JWT_SIGNING_KEY").contains(key));
    }
}
