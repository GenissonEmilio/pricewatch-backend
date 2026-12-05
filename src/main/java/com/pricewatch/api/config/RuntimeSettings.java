package com.pricewatch.api.config;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.core.env.Environment;

public record RuntimeSettings(String environment, List<String> corsOrigins) {
    public RuntimeSettings {
        corsOrigins = List.copyOf(corsOrigins);
    }

    public static RuntimeSettings from(Environment properties) {
        String environment = read(properties, "APP_ENV", "");
        if (!Set.of("development", "test", "production").contains(environment)) {
            throw invalid("APP_ENV deve ser development, test ou production");
        }
        validateDatabaseUrl(read(properties, "DATABASE_URL", ""));
        validatePort(read(properties, "server.port", "3000"), environment);
        String cors = read(properties, "CORS_ORIGINS", "");
        List<String> origins = cors.isBlank() ? List.of()
                : Arrays.stream(cors.split(",", -1)).map(String::trim).toList();
        if (!origins.stream().allMatch(RuntimeSettings::isOrigin)) {
            throw invalid("CORS_ORIGINS deve conter apenas origens HTTP/HTTPS, sem caminho ou curinga");
        }
        return new RuntimeSettings(environment, origins.stream().map(RuntimeSettings::canonicalOrigin).distinct().toList());
    }

    private static String read(Environment properties, String key, String fallback) {
        try {
            return properties.getProperty(key, fallback);
        } catch (IllegalArgumentException | IllegalStateException ignored) {
            // Placeholder resolution errors can contain the complete value, including credentials.
            throw invalid(key + " não pôde ser resolvida");
        }
    }

    private static void validateDatabaseUrl(String value) {
        boolean valid = false;
        try {
            if (value.startsWith("jdbc:postgresql://")) {
                URI uri = URI.create(value.substring(5));
                valid = uri.getHost() != null && uri.getPath() != null && uri.getPath().length() > 1
                        && uri.getFragment() == null && validPort(uri.getPort());
            }
        } catch (IllegalArgumentException ignored) {
            // Do not retain the original exception: its message can contain credentials.
        }
        if (!valid) {
            throw invalid("DATABASE_URL deve ser uma URL JDBC PostgreSQL com host e banco");
        }
    }

    private static void validatePort(String value, String environment) {
        try {
            int port = Integer.parseInt(value);
            if (port >= (environment.equals("test") ? 0 : 1) && port <= 65535) {
                return;
            }
        } catch (NumberFormatException ignored) {
            // Values are deliberately omitted from configuration errors.
        }
        throw invalid("server.port/PORT deve ser inteiro entre 1 e 65535 (0 apenas em test)");
    }

    private static boolean isOrigin(String value) {
        try {
            URI uri = URI.create(value);
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null
                    && (uri.getPath() == null || uri.getPath().isEmpty())
                    && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && validPort(uri.getPort());
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static boolean validPort(int port) {
        return port == -1 || (port >= 1 && port <= 65535);
    }

    private static String canonicalOrigin(String value) {
        URI uri = URI.create(value);
        int port = uri.getPort();
        boolean defaultPort = port == -1 || (uri.getScheme().equals("https") ? port == 443 : port == 80);
        return uri.getScheme() + "://" + uri.getHost().toLowerCase(Locale.ROOT) + (defaultPort ? "" : ":" + port);
    }

    private static IllegalStateException invalid(String message) {
        return new IllegalStateException("Configuração inválida: " + message + ". Consulte .env.example.");
    }
}
