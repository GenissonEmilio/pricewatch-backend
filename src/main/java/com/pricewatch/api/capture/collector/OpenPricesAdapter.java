package com.pricewatch.api.capture.collector;

import com.pricewatch.api.catalog.Observation;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Preços reais em BRL registrados pela comunidade no Open Prices, do Open Food Facts (licença ODbL). O anúncio é o
 * código de barras do produto e o vendedor é a loja física. Quem registrou o preço não é lido nem guardado.
 */
@Component
@ConditionalOnProperty(name = "pricewatch.open-prices.enabled", havingValue = "true")
final class OpenPricesAdapter implements PriceSourceAdapter {
    static final String HOST = "prices.openfoodfacts.org";
    private static final int MAX_PAGE_SIZE = 50;
    private static final int HISTORY_DAYS = 90;
    private static final ZoneId BRAZIL = ZoneId.of("America/Sao_Paulo");
    private static final BigDecimal MAX_PRICE = new BigDecimal("21474836.47");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final Clock clock;
    private final String userAgent;
    private final ProviderHttp.Transport transport;
    private final HttpClient client;

    @Autowired
    OpenPricesAdapter(Clock clock, @Value("${pricewatch.open-prices.user-agent}") String userAgent) {
        this.clock = clock;
        this.userAgent = userAgent;
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        this.transport = ProviderHttp.transport(client);
    }

    OpenPricesAdapter(Clock clock, ProviderHttp.Transport transport) {
        this.clock = clock;
        this.userAgent = "academic-price-monitor/1.0";
        this.client = null;
        this.transport = transport;
    }

    @PreDestroy
    void close() {
        if (client != null) {
            client.shutdownNow();
        }
    }

    @Override
    public String sourceCode() {
        return "open-prices";
    }

    @Override
    public Result fetchPage(FetchRequest request) throws InterruptedException {
        if (!request.allowedHosts().contains(HOST)) {
            return new Result.AccessDenied();
        }
        int offset = offset(request.cursor());
        if (offset < 0 || request.limit() < 1) {
            return new Result.InvalidResponse();
        }
        int size = pageSize(offset, request.limit());
        long deadline = System.nanoTime() + request.timeout().toNanos();
        LocalDate since = LocalDate.ofInstant(clock.instant(), BRAZIL).minusDays(HISTORY_DAYS);
        var get = HttpRequest.newBuilder(URI.create("https://" + HOST + "/api/v1/prices?currency=BRL&type=PRODUCT"
                        + "&order_by=id&date__gte=" + since + "&page=" + (offset / size + 1) + "&size=" + size))
                .timeout(request.timeout()).header("Accept", "application/json").header("User-Agent", userAgent)
                .GET().build();
        try {
            var response = transport.send(get, deadline);
            return switch (response.status()) {
                case 200 -> parse(response.body(), offset, size);
                case 401, 403 -> new Result.AccessDenied();
                case 429 -> new Result.RateLimited(response.retryAfter()
                        .flatMap(value -> ProviderHttp.retryAfter(value, clock.instant())));
                default -> response.status() < 400 ? new Result.InvalidResponse()
                        : new Result.Unavailable(response.status() == 408 || response.status() >= 500);
            };
        } catch (LimitedBodySubscriber.LimitExceeded tooLarge) {
            return new Result.InvalidResponse();
        } catch (IOException failure) {
            return new Result.Unavailable(true);
        }
    }

    private Result parse(byte[] body, int offset, int size) {
        try {
            JsonNode page = JSON.readTree(body);
            if (page == null || !page.path("items").isArray() || page.path("items").size() > size
                    || !page.path("total").canConvertToInt()) {
                return new Result.InvalidResponse();
            }
            var items = new ArrayList<Item>();
            page.path("items").forEach(price -> items.add(item(price)));
            int next = offset + size;
            boolean more = next < page.path("total").intValue() && !items.isEmpty();
            return new Result.Page(items, more ? Optional.of(Integer.toString(next)) : Optional.empty());
        } catch (JacksonException malformed) {
            return new Result.InvalidResponse();
        }
    }

    private Item item(JsonNode price) {
        String code = text(price.path("product_code"));
        try {
            var location = price.path("location");
            // Preço por quilo e registro duplicado não são o preço de uma unidade do produto nesta loja.
            if (code.isBlank() || !price.path("price_per").isNull() || !price.path("duplicate_of").isNull()
                    || !"BRL".equals(text(price.path("currency"))) || !price.path("id").isIntegralNumber()
                    || !location.path("id").isIntegralNumber()) {
                return new Item.Invalid(code);
            }
            String id = price.path("id").asString();
            var fetchedAt = clock.instant();
            // A fonte informa só o dia. O início do dia no Brasil evita declarar o preço mais novo do que é.
            var observedAt = LocalDate.parse(text(price.path("date"))).atStartOfDay(BRAZIL).toInstant();
            // Um cupom fiscal prova que o produto foi vendido. A etiqueta da prateleira não prova estoque.
            var availability = "RECEIPT".equals(text(price.path("proof").path("type")))
                    ? Observation.Availability.IN_STOCK : Observation.Availability.UNKNOWN;
            var observation = new Observation(OptionalInt.of(cents(price.path("price"))), Optional.of("BRL"),
                    new Observation.Shipping.Unknown(), availability, URI.create("https://" + HOST + "/prices/" + id),
                    observedAt, Observation.TimeBasis.PROVIDER, fetchedAt);
            return new Item.Offer(code, location.path("id").asString(), text(location.path("osm_name")), "price:" + id,
                    code, null, quantity(price.path("product")), observation);
        } catch (IllegalArgumentException | DateTimeException invalid) {
            return new Item.Invalid(code);
        }
    }

    private static Map<String, String> quantity(JsonNode product) {
        String unit = text(product.path("product_quantity_unit"));
        return product.path("product_quantity").isNumber() && !unit.isBlank()
                ? Map.of("quantity", product.path("product_quantity").decimalValue().stripTrailingZeros().toPlainString()
                        + " " + unit) : Map.of();
    }

    private static int cents(JsonNode price) {
        if (!price.isNumber() || price.decimalValue().signum() <= 0 || price.decimalValue().compareTo(MAX_PRICE) > 0) {
            throw new IllegalArgumentException("Preço inválido.");
        }
        try {
            return price.decimalValue().movePointRight(2).intValueExact();
        } catch (ArithmeticException fraction) {
            throw new IllegalArgumentException("Preço com fração de centavo.");
        }
    }

    private static int offset(Optional<String> cursor) {
        return cursor.isEmpty() ? 0 : cursor.get().matches("[0-9]{1,7}") ? Integer.parseInt(cursor.get()) : -1;
    }

    /** A API pagina por número. O tamanho precisa dividir a posição para nenhum registro ser pulado. */
    private static int pageSize(int offset, int limit) {
        int size = Math.min(limit, MAX_PAGE_SIZE);
        while (offset % size != 0) {
            size--;
        }
        return size;
    }

    private static String text(JsonNode value) {
        return value.isString() ? value.asString() : "";
    }
}
