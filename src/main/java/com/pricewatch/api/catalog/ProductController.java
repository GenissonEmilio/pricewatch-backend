package com.pricewatch.api.catalog;

import com.pricewatch.api.shared.dto.PageRequest;
import com.pricewatch.api.shared.http.PageEnvelope;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
        ProductCatalogService.Result result = catalog.search(search, page);
        return new PageEnvelope<>(result.items().stream().map(ProductResponse::from).toList(),
                new PageEnvelope.Meta(page.page(), page.pageSize(), result.total()));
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
        static LowestEligiblePrice from(ProductSummary.LowestPrice price) {
            return new LowestEligiblePrice(price.offerId(), price.priceCents(), price.currency(), price.observedAt(),
                    price.validUntil());
        }
    }
}
