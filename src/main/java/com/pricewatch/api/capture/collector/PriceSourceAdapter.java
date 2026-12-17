package com.pricewatch.api.capture.collector;

import com.pricewatch.api.catalog.Observation;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Adaptador autorizado de uma fonte. As chamadas e redirecionamentos devem respeitar allowedHosts e o
 * timeout. O cursor e os campos normalizados destinados à persistência não podem carregar credenciais.
 */
public interface PriceSourceAdapter {
    String sourceCode();

    Result fetchPage(FetchRequest request) throws InterruptedException;

    record FetchRequest(Optional<String> cursor, int limit, Duration timeout, Set<String> allowedHosts) {}

    sealed interface Item {
        record Offer(String listingExternalId, String sellerExternalId, String sellerName,
                     String observationExternalId, String gtin, String model, Map<String, String> variantAttributes,
                     Observation observation) implements Item {
            public Offer {
                variantAttributes = Map.copyOf(variantAttributes);
            }
        }

        record Invalid(String listingExternalId) implements Item {}
    }

    sealed interface Result {
        record Page(List<Item> items, Optional<String> nextCursor) implements Result {
            public Page {
                items = List.copyOf(items);
            }
        }

        record RateLimited(Optional<Duration> retryAfter) implements Result {}

        record Unavailable(boolean retryable) implements Result {}

        record AccessDenied() implements Result {}

        record InvalidResponse() implements Result {}
    }
}
