package com.pricewatch.api.capture.collector;

import com.pricewatch.api.catalog.Observation;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads the team's public demonstration feed, which explicitly labels its offers fictitious. */
@Component
@ConditionalOnProperty(name = "pricewatch.catalogo-demo.enabled", havingValue = "true")
final class DemoCatalogAdapter implements PriceSourceAdapter {
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final Pattern HOSTNAME = Pattern.compile("[a-zA-Z0-9.-]+");
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,79}");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final Clock clock;
    private final URI feed;
    private final String host;
    private final HttpClient client;

    DemoCatalogAdapter(Clock clock, @Value("${pricewatch.catalogo-demo.url}") String feedUrl) {
        this.clock = clock;
        this.feed = parseFeedUrl(feedUrl);
        this.host = this.feed.getHost().toLowerCase(Locale.ROOT);
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    private static URI parseFeedUrl(String value) {
        String invalid = "Configure uma URL HTTPS do catálogo fictício sem credenciais, consulta, fragmento ou porta não padrão.";
        URI url;
        try {
            url = URI.create(value);
        } catch (IllegalArgumentException malformed) {
            throw new IllegalArgumentException(invalid);
        }
        String hostname = url.getHost();
        if (!"https".equalsIgnoreCase(url.getScheme()) || hostname == null
                || !HOSTNAME.matcher(hostname).matches() || url.getRawUserInfo() != null
                || url.getRawQuery() != null || url.getRawFragment() != null
                || (!url.getRawAuthority().equals(hostname) && !url.getRawAuthority().equals(hostname + ":443"))
                || value.length() > 2048) {
            throw new IllegalArgumentException(invalid);
        }
        return url;
    }

    @PreDestroy
    void close() {
        client.shutdownNow();
    }

    @Override
    public String sourceCode() {
        return "catalogo-demo";
    }

    @Override
    public Result fetchPage(FetchRequest request) throws InterruptedException {
        if (!request.allowedHosts().contains(host)) {
            return new Result.AccessDenied();
        }
        if (request.cursor().isPresent() || request.limit() < 1) {
            return new Result.InvalidResponse();
        }
        long deadline = System.nanoTime() + request.timeout().toNanos();
        var get = HttpRequest.newBuilder(feed)
                .timeout(request.timeout())
                .header("Accept", "application/json")
                .GET().build();
        var future = client.sendAsync(get, info -> info.statusCode() == 200
                ? new LimitedBodySubscriber(MAX_RESPONSE_BYTES)
                : HttpResponse.BodySubscribers.replacing(new byte[0]));
        try {
            var response = future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            return switch (response.statusCode()) {
                case 200 -> parse(response.body(), request.limit());
                case 401, 403 -> new Result.AccessDenied();
                case 429 -> new Result.RateLimited(response.headers().firstValue("Retry-After").flatMap(this::retryAfter));
                default -> new Result.Unavailable(response.statusCode() == 408 || response.statusCode() >= 500);
            };
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            throw interrupted;
        } catch (TimeoutException timedOut) {
            future.cancel(true);
            return new Result.Unavailable(true);
        } catch (ExecutionException failed) {
            return failed.getCause() instanceof LimitedBodySubscriber.LimitExceeded
                    ? new Result.InvalidResponse() : new Result.Unavailable(true);
        }
    }

    Result parse(byte[] payload, int limit) {
        try {
            var feed = JSON.readTree(payload);
            if (feed == null || !feed.isObject() || !feed.path("schemaVersion").isInt()
                    || feed.path("schemaVersion").intValue() != 1 || !feed.path("synthetic").isBoolean()
                    || !feed.path("synthetic").booleanValue()) {
                return new Result.InvalidResponse();
            }
            var offers = feed.path("offers");
            if (!offers.isArray() || offers.isEmpty() || offers.size() > limit) {
                return new Result.InvalidResponse();
            }
            var seen = new HashSet<String>();
            var items = new ArrayList<Item>();
            for (JsonNode offer : offers) {
                var item = readOffer(offer);
                if (!seen.add(item.listingExternalId())) {
                    return new Result.InvalidResponse();
                }
                items.add(item);
            }
            return new Result.Page(items, Optional.empty());
        } catch (JacksonException | IllegalArgumentException malformed) {
            return new Result.InvalidResponse();
        }
    }

    private Item.Offer readOffer(JsonNode offer) {
        String id = text(offer.path("id"));
        String sellerId = text(offer.path("sellerId"));
        String sellerName = text(offer.path("sellerName"));
        var cents = offer.path("priceCents");
        if (!ID.matcher(id).matches() || !ID.matcher(sellerId).matches() || sellerName.isBlank()
                || sellerName.length() > 160 || sellerName.chars().anyMatch(Character::isISOControl)
                || !cents.isIntegralNumber() || !cents.canConvertToInt() || cents.intValue() < 1
                || !"BRL".equals(text(offer.path("currency")))
                || !"in_stock".equals(text(offer.path("availability")))) {
            throw new IllegalArgumentException("Oferta fictícia inválida.");
        }
        var fetched = clock.instant();
        var observation = new Observation(OptionalInt.of(cents.intValue()), Optional.of("BRL"),
                new Observation.Shipping.Unknown(), Observation.Availability.IN_STOCK,
                feed, fetched, Observation.TimeBasis.FETCHED, fetched);
        return new Item.Offer(id, sellerId, sellerName, null, null, null, Map.of(), observation);
    }

    private Optional<Duration> retryAfter(String value) {
        if (value.matches("[0-9]{1,9}")) {
            return Optional.of(Duration.ofSeconds(Long.parseLong(value)));
        }
        try {
            var delay = Duration.between(clock.instant(),
                    ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
            return Optional.of(delay.isNegative() ? Duration.ZERO : delay);
        } catch (DateTimeParseException malformed) {
            return Optional.empty();
        }
    }

    private static String text(JsonNode value) {
        return value.isString() ? value.asString() : "";
    }
}
