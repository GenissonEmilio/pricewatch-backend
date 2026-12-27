package com.pricewatch.api.catalog;

import com.pricewatch.api.shared.dto.PageRequest;
import com.pricewatch.api.shared.http.DataEnvelope;
import com.pricewatch.api.shared.http.PageEnvelope;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/products")
public class ProductController {
    private final ProductCatalogService catalog;

    public ProductController(ProductCatalogService catalog) {
        this.catalog = catalog;
    }

    @GetMapping
    public PageEnvelope<ProductResponse> list(@Valid @ModelAttribute ProductSearch search,
                                              @Valid @ModelAttribute PageRequest page) {
        return envelope(catalog.search(search, page), page, ProductResponse::from);
    }

    /** 404 para ID inexistente ou não publicado; 200 com lowestEligiblePrice null para variante sem oferta válida. */
    @GetMapping("/{id}")
    public DataEnvelope<ProductResponse> get(@PathVariable UUID id) {
        return catalog.product(id).map(ProductResponse::from).map(DataEnvelope::new)
                .orElseThrow(ProductController::notFound);
    }

    @GetMapping("/{id}/offers")
    public PageEnvelope<OfferResponse> offers(@PathVariable UUID id, @Valid @ModelAttribute PageRequest page) {
        return catalog.offers(id, page).map(offers -> envelope(offers, page, OfferResponse::from))
                .orElseThrow(ProductController::notFound);
    }

    /** Capturas por observedAt e ID decrescentes; cada ponto traz sua oferta e loja para o app separar séries. */
    @GetMapping("/{id}/price-history")
    public PageEnvelope<SnapshotResponse> history(@PathVariable UUID id, @Valid @ModelAttribute PriceHistoryQuery query,
                                                  @Valid @ModelAttribute PageRequest page) {
        return catalog.history(id, query, page).map(points -> envelope(points, page, SnapshotResponse::from))
                .orElseThrow(ProductController::notFound);
    }

    static <T, R> PageEnvelope<R> envelope(CatalogPage<T> result, PageRequest page, Function<T, R> mapper) {
        return new PageEnvelope<>(result.items().stream().map(mapper).toList(),
                new PageEnvelope.Meta(page.page(), page.pageSize(), result.total()));
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    /** Campos do schema Product do contrato; ausência é null, nunca campo omitido. */
    public record ProductResponse(UUID id, String name, String brand, String imageUrl, UUID categoryId,
                                  Map<String, String> variantAttributes, LowestEligiblePrice lowestEligiblePrice) {
        static ProductResponse from(ProductSummary product) {
            return new ProductResponse(product.id(), product.name(), product.brand().orElse(null),
                    product.imageUrl().orElse(null), product.categoryId(), product.variantAttributes(),
                    product.lowestEligiblePrice().map(LowestEligiblePrice::from).orElse(null));
        }
    }

    public record LowestEligiblePrice(UUID offerId, int priceCents, String currency, Instant observedAt,
                                      Instant validUntil) {
        static LowestEligiblePrice from(EligiblePrice price) {
            return new LowestEligiblePrice(price.offerId(), price.priceCents(), price.currency(), price.observedAt(),
                    price.validUntil());
        }
    }

    /** Schema Offer: vendedor e fonte separados, última observação, validade e selo de elegível. */
    public record OfferResponse(UUID id, UUID productId, ProductOffer.Seller seller, ProductOffer.Source source,
                                ObservationResponse latest, Instant validUntil, String freshness, boolean eligible,
                                CollectionResponse collection) {
        static OfferResponse from(ProductOffer offer) {
            return new OfferResponse(offer.id(), offer.productId(), offer.seller(), offer.source(),
                    ObservationResponse.from(offer.latest()), offer.validUntil(), lower(offer.freshness()),
                    offer.eligible(), new CollectionResponse(lower(offer.collection().status()),
                            offer.collection().lastSuccessAt().orElse(null)));
        }
    }

    /** Situação da coleta da fonte: ok, failed, suspended ou not_collected (só captura administrativa). */
    public record CollectionResponse(String status, Instant lastSuccessAt) {}

    /** Schema Snapshot: um ponto do histórico com a loja e a fonte registradas na captura. */
    public record SnapshotResponse(UUID id, UUID offerId, ProductOffer.Seller seller, ProductOffer.Source source,
                                   ObservationResponse observation) {
        public static SnapshotResponse from(PricePoint point) {
            return new SnapshotResponse(point.id(), point.offerId(), point.seller(), point.source(),
                    ObservationResponse.from(point.observation()));
        }
    }

    /** Schema Observation. Preço e moeda ausentes são null; a moeda original nunca é convertida. */
    public record ObservationResponse(Integer priceCents, String currency, ShippingResponse shipping,
                                      String availability, String sourceUrl, Instant observedAt,
                                      String observedAtBasis, Instant fetchedAt) {
        static ObservationResponse from(Observation observation) {
            return new ObservationResponse(
                    observation.priceCents().isPresent() ? observation.priceCents().getAsInt() : null,
                    observation.currency().orElse(null), ShippingResponse.from(observation),
                    lower(observation.availability()), observation.sourceUrl().toString(), observation.observedAt(),
                    lower(observation.observedAtBasis()), observation.fetchedAt());
        }
    }

    /** Frete desconhecido só traz o status; frete cotado traz valor, total com o preço e a condição de entrega. */
    public sealed interface ShippingResponse {
        record Unknown(String status) implements ShippingResponse {}

        record Quoted(String status, int amountCents, int totalCents, String deliveryScope)
                implements ShippingResponse {}

        static ShippingResponse from(Observation observation) {
            if (observation.shipping() instanceof Observation.Shipping.Quoted quoted) {
                return new Quoted("quoted", quoted.amountCents(), observation.totalCents().orElseThrow(),
                        quoted.deliveryScope());
            }
            return new Unknown("unknown");
        }
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
