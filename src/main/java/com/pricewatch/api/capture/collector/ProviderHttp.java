package com.pricewatch.api.capture.collector;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Transporte dos provedores reais: respeita o prazo da página e o tamanho máximo da resposta. */
final class ProviderHttp {
    private static final int MAX_RESPONSE_BYTES = 1024 * 1024;

    private ProviderHttp() {
    }

    @FunctionalInterface
    interface Transport {
        Response send(HttpRequest request, long deadline) throws IOException, InterruptedException;
    }

    record Response(int status, Optional<String> retryAfter, byte[] body) {}

    static Transport transport(HttpClient client) {
        return (request, deadline) -> {
            var future = client.sendAsync(request, info -> info.statusCode() == 200
                    ? new LimitedBodySubscriber(MAX_RESPONSE_BYTES) : HttpResponse.BodySubscribers.replacing(new byte[0]));
            try {
                var response = future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                return new Response(response.statusCode(), response.headers().firstValue("Retry-After"), response.body());
            } catch (TimeoutException failure) {
                future.cancel(true);
                throw new IOException("Tempo limite de leitura do provedor.");
            } catch (InterruptedException interrupted) {
                future.cancel(true);
                throw interrupted;
            } catch (ExecutionException failure) {
                if (failure.getCause() instanceof LimitedBodySubscriber.LimitExceeded limitExceeded) {
                    throw limitExceeded;
                }
                throw new IOException("Falha de transporte do provedor.");
            }
        };
    }

    /** Aceita os dois formatos de Retry-After: segundos ou data HTTP. */
    static Optional<Duration> retryAfter(String value, Instant now) {
        if (value.matches("[0-9]{1,9}")) {
            return Optional.of(Duration.ofSeconds(Long.parseLong(value)));
        }
        try {
            Duration delay = Duration.between(now,
                    ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
            return Optional.of(delay.isNegative() ? Duration.ZERO : delay);
        } catch (DateTimeParseException failure) {
            return Optional.empty();
        }
    }
}
