package com.pricewatch.api.push;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ExpoPushGateway {
    private static final URI SEND_URL = URI.create("https://exp.host/--/api/v2/push/send");
    private static final URI RECEIPTS_URL = URI.create("https://exp.host/--/api/v2/push/getReceipts");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private final HttpClient http;
    private final JsonMapper json;
    private final String accessToken;

    ExpoPushGateway(HttpClient http, JsonMapper json, String accessToken) {
        this.http = http;
        this.json = json;
        this.accessToken = accessToken;
    }

    Result send(PushOutbox.Target target) {
        var payload = Map.of("to", target.expoToken(), "title", "PriceWatch",
                "body", "Você tem uma nova notificação.",
                "data", Map.of("type", target.type(), "notificationId", target.notificationId(),
                        "productId", target.productId()));
        return request(SEND_URL, payload, null);
    }

    Result receipt(String ticketId) {
        return request(RECEIPTS_URL, Map.of("ids", List.of(ticketId)), ticketId);
    }

    private Result request(URI url, Map<String, ?> payload, String ticketId) {
        var request = HttpRequest.newBuilder(url).timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json").header("Content-Type", "application/json");
        if (!accessToken.isBlank()) {
            request.header("Authorization", "Bearer " + accessToken);
        }
        var response = http.sendAsync(request.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
                .build(), HttpResponse.BodyHandlers.ofString());
        try {
            var received = response.get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            return parse(received.statusCode(), received.body(), ticketId);
        } catch (TimeoutException | ExecutionException exception) {
            response.cancel(true);
            return Result.of(Status.RETRY);
        } catch (InterruptedException exception) {
            response.cancel(true);
            Thread.currentThread().interrupt();
            return Result.of(Status.RETRY);
        }
    }

    Result parse(int httpStatus, String body, String ticketId) {
        if (httpStatus == 408 || httpStatus == 429 || httpStatus >= 500) {
            return Result.of(Status.RETRY);
        }
        if (httpStatus < 200 || httpStatus >= 300) {
            return Result.of(Status.REJECTED);
        }
        try {
            JsonNode response = json.readTree(body);
            JsonNode data = response.path("data");
            if (ticketId != null) {
                return status(data.path(ticketId), true);
            }
            return status(data.isArray() ? data.path(0) : data, false);
        } catch (JacksonException exception) {
            return Result.of(Status.RETRY);
        }
    }

    private static Result status(JsonNode result, boolean receipt) {
        return switch (result.path("status").asString()) {
            case "ok" -> receipt ? Result.of(Status.HANDED_OFF) : ticket(result.path("id"));
            case "error" -> switch (result.path("details").path("error").asString()) {
                case "DeviceNotRegistered" -> Result.of(Status.UNREGISTERED);
                case "MessageRateExceeded" -> Result.of(receipt ? Status.RESEND : Status.RETRY);
                default -> Result.of(Status.REJECTED);
            };
            default -> Result.of(Status.RETRY);
        };
    }

    private static Result ticket(JsonNode id) {
        String value = id.asString();
        return id.isString() && !value.isBlank() && value.length() <= 255
                ? new Result(Status.ACCEPTED, value) : Result.of(Status.RETRY);
    }

    enum Status { ACCEPTED, HANDED_OFF, RETRY, RESEND, REJECTED, UNREGISTERED }

    record Result(Status status, String ticketId) {
        static Result of(Status status) {
            return new Result(status, null);
        }
    }
}
