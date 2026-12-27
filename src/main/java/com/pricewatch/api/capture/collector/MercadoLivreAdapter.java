package com.pricewatch.api.capture.collector;

import com.pricewatch.api.catalog.Observation;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Read-only access to an explicit set of Brazilian listings owned by the authorized account. */
final class MercadoLivreAdapter implements PriceSourceAdapter {
    private static final String API_HOST = "api.mercadolibre.com";
    private static final String LISTING_HOST = "produto.mercadolivre.com.br";
    private static final int MAX_RESPONSE_BYTES = 1024 * 1024;
    private static final int MAX_TOKEN_BYTES = 4096;
    private static final BigDecimal MAX_PRICE = new BigDecimal("21474836.47");
    private static final Pattern ITEM_ID = Pattern.compile("MLB[1-9][0-9]{0,19}");
    private static final Pattern SELLER_ID = Pattern.compile("[1-9][0-9]{0,19}");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9._~+/=-]{1," + MAX_TOKEN_BYTES + "}");
    private static final Map<String, String> VARIANT_ATTRIBUTES =
            Map.of("COLOR", "color", "INTERNAL_MEMORY", "storage", "RAM", "ram");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final String sellerId;
    private final List<String> listingIds;
    private final Path tokenFile;
    private final Clock clock;
    private final Transport transport;
    private final String cursorPrefix;

    MercadoLivreAdapter(String sellerId, List<String> listingIds, Path tokenFile, Clock clock, Transport transport) {
        if (!SELLER_ID.matcher(sellerId).matches() || listingIds.isEmpty() || listingIds.size() > 1000
                || listingIds.stream().anyMatch(id -> !ITEM_ID.matcher(id).matches())
                || new HashSet<>(listingIds).size() != listingIds.size() || !tokenFile.isAbsolute()) {
            throw new IllegalArgumentException("Configuração da fonte Mercado Livre inválida.");
        }
        this.sellerId = sellerId;
        this.listingIds = List.copyOf(listingIds);
        this.tokenFile = tokenFile;
        this.clock = clock;
        this.transport = transport;
        this.cursorPrefix = CollectedItem.digest(sellerId + ":" + String.join(",", listingIds)) + ":";
    }

    @Override
    public String sourceCode() {
        return "mercado-livre";
    }

    @Override
    public Result fetchPage(FetchRequest request) throws InterruptedException {
        int index = nextIndex(request.cursor());
        if (request.limit() < 1 || index < 0) {
            return new Result.InvalidResponse();
        }
        if (!request.allowedHosts().contains(API_HOST) || !request.allowedHosts().contains(LISTING_HOST)) {
            return new Result.AccessDenied();
        }
        long deadline = System.nanoTime() + request.timeout().toNanos();
        String listing = listingIds.get(index);
        Optional<String> next = index + 1 < listingIds.size()
                ? Optional.of(cursorPrefix + listingIds.get(index + 1)) : Optional.empty();
        try {
            String token = accessToken();
            JsonNode account = read("/users/me", token, deadline);
            if (!sellerId.equals(numericId(account.path("id")))) {
                return new Result.AccessDenied();
            }
            String sellerName = requiredText(account.path("nickname"));
            if (sellerName.isBlank() || sellerName.length() > 160 || sellerName.chars().anyMatch(Character::isISOControl)) {
                return new Result.InvalidResponse();
            }
            JsonNode item = read("/items/" + listing, token, deadline);
            if (!listing.equals(requiredText(item.path("id"))) || !"MLB".equals(requiredText(item.path("site_id")))) {
                return new Result.InvalidResponse();
            }
            if (!sellerId.equals(numericId(item.path("seller_id")))) {
                return new Result.AccessDenied();
            }
            URI url = listingUrl(item.path("permalink"), listing);
            Observation.Availability availability = availability(item);
            OptionalInt cents = OptionalInt.empty();
            if (availability != Observation.Availability.OUT_OF_STOCK) {
                JsonNode price = read("/items/" + listing + "/sale_price?context=channel_marketplace", token, deadline);
                cents = OptionalInt.of(priceCents(price));
            }
            var fetchedAt = clock.instant();
            var observation = new Observation(cents, cents.isPresent() ? Optional.of("BRL") : Optional.empty(),
                    new Observation.Shipping.Unknown(), availability, url, fetchedAt, Observation.TimeBasis.FETCHED,
                    fetchedAt);
            return new Result.Page(List.of(new Item.Offer(listing, sellerId, sellerName, null,
                    attribute(item, "GTIN"), attribute(item, "MODEL"), variantAttributes(item), observation)), next);
        } catch (FetchFailure failure) {
            return failure.result;
        } catch (InvalidItem failure) {
            return new Result.Page(List.of(new Item.Invalid(listing)), next);
        }
    }

    private int nextIndex(Optional<String> cursor) {
        if (cursor.isEmpty()) {
            return 0;
        }
        String value = cursor.get();
        return value.startsWith(cursorPrefix) ? listingIds.indexOf(value.substring(cursorPrefix.length())) : -1;
    }

    private String accessToken() throws FetchFailure {
        if (!Files.isRegularFile(tokenFile, LinkOption.NOFOLLOW_LINKS)) {
            throw new FetchFailure(new Result.AccessDenied());
        }
        try (var input = Files.newInputStream(tokenFile, LinkOption.NOFOLLOW_LINKS)) {
            // Allow an optional LF or CRLF at the end of an atomically replaced token file.
            byte[] bytes = input.readNBytes(MAX_TOKEN_BYTES + 3);
            String token = new String(bytes, StandardCharsets.US_ASCII).replaceFirst("\\r?\\n$", "");
            if (bytes.length > MAX_TOKEN_BYTES + 2 || !TOKEN.matcher(token).matches()) {
                throw new FetchFailure(new Result.AccessDenied());
            }
            return token;
        } catch (IOException failure) {
            throw new FetchFailure(new Result.AccessDenied());
        }
    }

    private JsonNode read(String resource, String token, long deadline)
            throws FetchFailure, InvalidItem, InterruptedException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
            throw new FetchFailure(new Result.Unavailable(true));
        }
        var request = HttpRequest.newBuilder(URI.create("https://" + API_HOST + resource))
                .timeout(Duration.ofNanos(remaining))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + token)
                .GET().build();
        Response response;
        try {
            response = transport.send(request, deadline);
        } catch (LimitedBodySubscriber.LimitExceeded failure) {
            throw new FetchFailure(new Result.InvalidResponse());
        } catch (IOException failure) {
            throw new FetchFailure(new Result.Unavailable(true));
        }
        int status = response.status();
        if (status == 401 || status == 403) {
            throw new FetchFailure(new Result.AccessDenied());
        }
        if (status == 429) {
            throw new FetchFailure(new Result.RateLimited(response.retryAfter().flatMap(this::retryAfter)));
        }
        if (status == 408 || status >= 500) {
            throw new FetchFailure(new Result.Unavailable(true));
        }
        if (status == 404 && resource.startsWith("/items/")) {
            throw new InvalidItem();
        }
        if (status >= 400 && status < 500) {
            throw new FetchFailure(new Result.Unavailable(false));
        }
        if (status != 200) {
            throw new FetchFailure(new Result.InvalidResponse());
        }
        try {
            JsonNode node = JSON.readTree(response.body());
            if (node == null || !node.isObject()) {
                throw new FetchFailure(new Result.InvalidResponse());
            }
            return node;
        } catch (JacksonException failure) {
            throw new FetchFailure(new Result.InvalidResponse());
        }
    }

    private Optional<Duration> retryAfter(String value) {
        if (value.matches("[0-9]{1,9}")) {
            return Optional.of(Duration.ofSeconds(Long.parseLong(value)));
        }
        try {
            Duration delay = Duration.between(clock.instant(),
                    ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
            return Optional.of(delay.isNegative() ? Duration.ZERO : delay);
        } catch (DateTimeParseException failure) {
            return Optional.empty();
        }
    }

    private static String requiredText(JsonNode node) {
        return node.isString() ? node.asString() : "";
    }

    private static String numericId(JsonNode node) {
        return node.isIntegralNumber() ? node.bigIntegerValue().toString() : "";
    }

    private static URI listingUrl(JsonNode permalink, String listing) throws InvalidItem {
        String value = requiredText(permalink);
        try {
            URI url = URI.create(value);
            String path = url.getRawPath();
            if (!"https".equalsIgnoreCase(url.getScheme()) || url.getRawUserInfo() != null
                    || url.getPort() != -1 || url.getHost() == null
                    || !LISTING_HOST.equals(url.getHost().toLowerCase(Locale.ROOT))
                    || path == null || !path.matches("/MLB-?" + listing.substring(3) + "(?:[-_][^/]*)?")
                    || (LISTING_HOST.length() + path.length() + 8) > 2048) {
                throw new InvalidItem();
            }
            // Only the canonical listing path belongs in provenance, never query parameters.
            return URI.create("https://" + LISTING_HOST + path);
        } catch (IllegalArgumentException failure) {
            throw new InvalidItem();
        }
    }

    /** Dados do anúncio que ajudam a revisão do vínculo. A ausência deles não invalida o preço. */
    private static Map<String, String> variantAttributes(JsonNode item) {
        var values = new HashMap<String, String>();
        VARIANT_ATTRIBUTES.forEach((id, name) -> {
            String value = attribute(item, id);
            if (value != null) {
                values.put(name, value);
            }
        });
        switch (requiredText(item.path("condition"))) {
            case "new" -> values.put("condition", "novo");
            case "used" -> values.put("condition", "usado");
            default -> { }
        }
        return values;
    }

    private static String attribute(JsonNode item, String id) {
        for (JsonNode attribute : item.path("attributes")) {
            String value = requiredText(attribute.path("value_name"));
            if (id.equals(requiredText(attribute.path("id"))) && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static Observation.Availability availability(JsonNode item) {
        String status = requiredText(item.path("status"));
        if (status.equals("paused") || status.equals("closed")) {
            return Observation.Availability.OUT_OF_STOCK;
        }
        JsonNode stock = item.path("available_quantity");
        if (!status.equals("active") || !stock.isIntegralNumber() || stock.bigIntegerValue().signum() < 0) {
            return Observation.Availability.UNKNOWN;
        }
        return stock.bigIntegerValue().signum() > 0
                ? Observation.Availability.IN_STOCK : Observation.Availability.OUT_OF_STOCK;
    }

    private static int priceCents(JsonNode price) throws InvalidItem {
        JsonNode amount = price.path("amount");
        if (!"BRL".equals(requiredText(price.path("currency_id"))) || !amount.isNumber()) {
            throw new InvalidItem();
        }
        BigDecimal value = amount.decimalValue();
        if (value.signum() <= 0 || value.compareTo(MAX_PRICE) > 0 || value.stripTrailingZeros().scale() > 2) {
            throw new InvalidItem();
        }
        try {
            return value.movePointRight(2).intValueExact();
        } catch (ArithmeticException failure) {
            throw new InvalidItem();
        }
    }

    static Transport httpTransport(HttpClient client) {
        return (request, deadline) -> {
            var future = client.sendAsync(request, info -> info.statusCode() == 200
                    ? new LimitedBodySubscriber(MAX_RESPONSE_BYTES) : HttpResponse.BodySubscribers.replacing(new byte[0]));
            try {
                var response = future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                return new Response(response.statusCode(), response.headers().firstValue("Retry-After"), response.body());
            } catch (TimeoutException failure) {
                future.cancel(true);
                throw new IOException("Tempo limite de leitura do Mercado Livre.");
            } catch (InterruptedException interrupted) {
                future.cancel(true);
                throw interrupted;
            } catch (ExecutionException failure) {
                if (failure.getCause() instanceof LimitedBodySubscriber.LimitExceeded limitExceeded) {
                    throw limitExceeded;
                }
                throw new IOException("Falha de transporte do Mercado Livre.");
            }
        };
    }

    @FunctionalInterface
    interface Transport {
        Response send(HttpRequest request, long deadline) throws IOException, InterruptedException;
    }

    record Response(int status, Optional<String> retryAfter, byte[] body) {}

    private static final class InvalidItem extends Exception {}

    private static final class FetchFailure extends Exception {
        private final Result result;

        private FetchFailure(Result result) {
            this.result = result;
        }
    }
}
