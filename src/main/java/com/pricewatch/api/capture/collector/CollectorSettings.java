package com.pricewatch.api.capture.collector;

import com.pricewatch.api.catalog.ListingKey;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("pricewatch.collector")
public record CollectorSettings(Map<String, Source> sources) {
    public CollectorSettings {
        sources = sources == null ? Map.of() : Map.copyOf(sources);
        if (sources.keySet().stream().anyMatch(code -> !ListingKey.SOURCE_CODE.matcher(code).matches())) {
            throw new IllegalArgumentException("Código da fonte do coletor inválido");
        }
    }

    public record Source(Duration interval, Duration maxRunDuration, Duration requestTimeout,
                         Duration minRequestInterval, Duration retryBaseDelay, Duration retryMaxDelay,
                         int maxPages, int maxItems, int maxAttempts) {
        public Source {
            requireDuration(interval, Duration.ofDays(365));
            requireDuration(maxRunDuration, Duration.ofMinutes(10));
            requireDuration(requestTimeout, maxRunDuration);
            requireDuration(minRequestInterval, Duration.ofDays(365));
            requireDuration(retryMaxDelay, Duration.ofDays(365));
            requireDuration(retryBaseDelay, retryMaxDelay);
            if (maxPages < 1 || maxPages > 1000 || maxItems < 1 || maxItems > 1000
                    || maxAttempts < 1 || maxAttempts > 20) {
                throw new IllegalArgumentException("Limites de páginas, itens ou tentativas do coletor inválidos");
            }
        }

        private static void requireDuration(Duration value, Duration maximum) {
            if (value == null || value.compareTo(Duration.ofMillis(1)) < 0 || value.compareTo(maximum) > 0) {
                throw new IllegalArgumentException("Duração ausente ou fora dos limites do coletor");
            }
        }
    }
}
