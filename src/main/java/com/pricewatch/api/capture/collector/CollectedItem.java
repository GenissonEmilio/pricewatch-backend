package com.pricewatch.api.capture.collector;

import com.pricewatch.api.catalog.ListingEvidence;
import com.pricewatch.api.catalog.ListingKey;
import com.pricewatch.api.catalog.Observation;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/** Campos normalizados necessários para reprocessar a página sem consultar o provedor novamente. */
record CollectedItem(String listingExternalId, String sellerExternalId, String sellerName,
                     String providerObservationId, String idempotencyKey, Price price,
                     String gtin, String model, Map<String, String> variantAttributes) {
    static CollectedItem prepare(PriceSourceAdapter.Item item, String sourceCode, Set<String> allowedHosts, UUID pageId) {
        if (item instanceof PriceSourceAdapter.Item.Invalid invalid) {
            return invalid(sourceCode, invalid.listingExternalId());
        }
        var offer = (PriceSourceAdapter.Item.Offer) item;
        try {
            var key = ListingKey.of(sourceCode, offer.listingExternalId(), Optional.ofNullable(offer.sellerExternalId()));
            Observation price = offer.observation();
            if (price == null || !allowedHosts.contains(price.sourceUrl().getHost().toLowerCase(java.util.Locale.ROOT))
                    || !validText(offer.sellerName(), 160)
                    || offer.observationExternalId() != null && !validText(offer.observationExternalId(), 255)) {
                return invalid(sourceCode, offer.listingExternalId());
            }
            String providerId = offer.observationExternalId();
            String idempotencyKey = providerId == null
                    ? "page:" + pageId + ":" + digest(key.listingExternalId() + "\0" + key.sellerExternalId())
                    : "provider:" + digest(providerId);
            return new CollectedItem(key.listingExternalId(), key.sellerExternalId(), offer.sellerName(),
                    providerId, idempotencyKey, Price.of(price),
                    offer.gtin(), offer.model(), offer.variantAttributes());
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return invalid(sourceCode, offer.listingExternalId());
        }
    }

    /** Uma página pendente gravada antes da V8 não tem estes campos e volta sem evidência. */
    ListingEvidence evidence() {
        return ListingEvidence.lenient(gtin, model, variantAttributes);
    }

    private static CollectedItem invalid(String sourceCode, String candidateId) {
        String listingId = validText(candidateId, 255) ? new ListingKey(sourceCode, candidateId, "").listingExternalId() : null;
        return new CollectedItem(listingId, null, null, null, null, null, null, null, null);
    }

    private static boolean validText(String text, int maxLength) {
        return text != null && !text.isBlank() && text.length() <= maxLength
                && text.chars().noneMatch(Character::isISOControl);
    }

    static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    record Price(Integer cents, String currency, Integer shippingCents, String deliveryScope,
                 Observation.Availability availability, String sourceUrl, String observedAt,
                 Observation.TimeBasis observedAtBasis, String fetchedAt) {
        static Price of(Observation observation) {
            var shipping = observation.shipping() instanceof Observation.Shipping.Quoted quoted ? quoted : null;
            return new Price(observation.priceCents().isPresent() ? observation.priceCents().getAsInt() : null,
                    observation.currency().orElse(null), shipping == null ? null : shipping.amountCents(),
                    shipping == null ? null : shipping.deliveryScope(), observation.availability(),
                    observation.sourceUrl().toString(), observation.observedAt().toString(),
                    observation.observedAtBasis(), observation.fetchedAt().toString());
        }

        Observation toObservation() {
            Observation.Shipping shipping = shippingCents == null ? new Observation.Shipping.Unknown()
                    : new Observation.Shipping.Quoted(shippingCents, deliveryScope);
            return new Observation(cents == null ? OptionalInt.empty() : OptionalInt.of(cents),
                    Optional.ofNullable(currency), shipping, availability, URI.create(sourceUrl),
                    Instant.parse(observedAt), observedAtBasis, Instant.parse(fetchedAt));
        }
    }
}
