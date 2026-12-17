package com.pricewatch.api.capture;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.pricewatch.api.catalog.Observation;
import com.pricewatch.api.shared.validation.AmountCents;
import com.pricewatch.api.shared.validation.PriceCents;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;

record SnapshotInput(@NotNull @Valid ObservationInput observation, @NotBlank @Size(max = 240) String reason) {
    private static final String UTC_TIMESTAMP = "[0-9]{4}-[0-9]{2}-[0-9]{2}[Tt][0-9]{2}:[0-9]{2}:[0-9]{2}"
            + "(?:\\.[0-9]{1,9})?Z";

    record ObservationInput(
            @JsonProperty(value = "priceCents", required = true) @PriceCents Integer priceCents,
            @JsonProperty(value = "currency", required = true) @Pattern(regexp = "[A-Z]{3}") String currency,
            @NotNull @Valid ShippingInput shipping,
            @NotNull @Pattern(regexp = "in_stock|out_of_stock|unknown") String availability,
            @NotNull @Pattern(regexp = "https://.+") @Size(max = 2048) String sourceUrl,
            @NotNull @Pattern(regexp = UTC_TIMESTAMP) String observedAt,
            @NotNull @Pattern(regexp = "provider|fetched") String observedAtBasis,
            @NotNull @Pattern(regexp = UTC_TIMESTAMP) String fetchedAt) {
        Observation toObservation() {
            var observation = new Observation(priceCents == null ? OptionalInt.empty() : OptionalInt.of(priceCents),
                    Optional.ofNullable(currency), shipping.toShipping(),
                    Observation.Availability.valueOf(availability.toUpperCase(Locale.ROOT)), URI.create(sourceUrl),
                    Instant.parse(observedAt), Observation.TimeBasis.valueOf(observedAtBasis.toUpperCase(Locale.ROOT)),
                    Instant.parse(fetchedAt));
            if (shipping instanceof ShippingInput.Quoted quote
                    && observation.totalCents().orElseThrow() != quote.totalCents()) {
                throw new IllegalArgumentException("O total deve corresponder à soma do preço e do frete.");
            }
            return observation;
        }
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "status")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = ShippingInput.Unknown.class, name = "unknown"),
            @JsonSubTypes.Type(value = ShippingInput.Quoted.class, name = "quoted")
    })
    sealed interface ShippingInput {
        Observation.Shipping toShipping();

        record Unknown() implements ShippingInput {
            @Override
            public Observation.Shipping toShipping() {
                return new Observation.Shipping.Unknown();
            }
        }

        record Quoted(@NotNull @AmountCents Integer amountCents, @NotNull @PriceCents Integer totalCents,
                      @NotBlank @Size(max = 240) String deliveryScope) implements ShippingInput {
            @Override
            public Observation.Shipping toShipping() {
                return new Observation.Shipping.Quoted(amountCents, deliveryScope);
            }
        }
    }
}
