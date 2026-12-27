package com.pricewatch.api.catalog;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.pricewatch.api.catalog.CatalogAdminRepository.CategoryRow;
import com.pricewatch.api.catalog.CatalogAdminRepository.ProductRow;
import com.pricewatch.api.catalog.CatalogAdminRepository.SellerRow;
import com.pricewatch.api.catalog.CatalogAdminService.ReviewedOffer;
import com.pricewatch.api.shared.dto.PageRequest;
import com.pricewatch.api.shared.http.DataEnvelope;
import com.pricewatch.api.shared.http.PageEnvelope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Manutenção do catálogo. O caminho /admin exige papel administrativo em ApiSecurity. */
@RestController
@RequestMapping("/admin")
class CatalogAdminController {
    private static final String PRINTABLE = "\\P{Cntrl}*";
    private static final String PRODUCT_STATUS = "draft|published|retired";
    private static final String MAPPING_STATUS = "pending_review|approved|rejected";
    private static final String HTTPS = "https://\\S+";

    private final CatalogAdminService catalog;

    CatalogAdminController(CatalogAdminService catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/categories")
    PageEnvelope<CategoryRow> categories(@Valid @ModelAttribute PageRequest page) {
        return ProductController.envelope(catalog.categories(page), page, category -> category);
    }

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    DataEnvelope<CategoryRow> createCategory(@Valid @RequestBody CategoryInput input) {
        return new DataEnvelope<>(catalog.createCategory(input.name(), input.requiredAttributes()));
    }

    @PutMapping("/categories/{id}/required-attributes")
    DataEnvelope<CategoryRow> requireAttributes(@PathVariable UUID id, @Valid @RequestBody RequiredAttributes input) {
        return new DataEnvelope<>(catalog.requireAttributes(id, input.requiredAttributes()));
    }

    @GetMapping("/products")
    PageEnvelope<ProductRow> products(
            @RequestParam(required = false) @Pattern(regexp = PRODUCT_STATUS) String status,
            @RequestParam(required = false) String gtin, @Valid @ModelAttribute PageRequest page) {
        return ProductController.envelope(catalog.products(status, gtin, page), page, product -> product);
    }

    @GetMapping("/products/{id}")
    DataEnvelope<ProductRow> product(@PathVariable UUID id) {
        return new DataEnvelope<>(catalog.product(id));
    }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    DataEnvelope<ProductRow> createProduct(@Valid @RequestBody ProductInput input) {
        requireUrl(input.imageUrl());
        return new DataEnvelope<>(catalog.createProduct(input.categoryId(), input.name(), input.brand(), input.model(),
                input.gtin(), input.variantAttributes(), input.imageUrl(), input.status()));
    }

    @PatchMapping("/products/{id}")
    DataEnvelope<ProductRow> updateProduct(@PathVariable UUID id, @Valid @RequestBody ProductUpdate input) {
        if (input.name == null && input.imageUrl == null && input.status == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        requireUrl(input.imageUrl);
        return new DataEnvelope<>(catalog.updateProduct(id, input.name, input.imageUrl, input.status));
    }

    @GetMapping("/sellers")
    PageEnvelope<SellerResponse> sellers(@RequestParam(required = false) @Size(max = 64) String sourceCode,
                                         @Valid @ModelAttribute PageRequest page) {
        return ProductController.envelope(catalog.sellers(sourceCode, page), page, SellerResponse::from);
    }

    @PostMapping("/sellers")
    @ResponseStatus(HttpStatus.CREATED)
    DataEnvelope<SellerResponse> createSeller(@Valid @RequestBody SellerInput input) {
        return new DataEnvelope<>(SellerResponse.from(
                catalog.createSeller(input.sourceCode(), input.externalId(), input.name())));
    }

    @PatchMapping("/sellers/{id}")
    DataEnvelope<SellerResponse> renameSeller(@PathVariable UUID id, @Valid @RequestBody SellerUpdate input) {
        return new DataEnvelope<>(SellerResponse.from(catalog.renameSeller(id, input.name())));
    }

    @GetMapping("/offers")
    PageEnvelope<OfferResponse> offers(
            @RequestParam(required = false) @Pattern(regexp = MAPPING_STATUS) String mappingStatus,
            @Valid @ModelAttribute PageRequest page) {
        return ProductController.envelope(catalog.offers(mappingStatus, page), page, OfferResponse::from);
    }

    @PostMapping("/offers")
    @ResponseStatus(HttpStatus.CREATED)
    DataEnvelope<OfferResponse> createOffer(@AuthenticationPrincipal UUID adminId, @Valid @RequestBody OfferInput input) {
        return new DataEnvelope<>(OfferResponse.from(catalog.createOffer(adminId, input.sourceCode(),
                input.listingExternalId(), input.sellerId(), input.gtin(), input.model(),
                input.variantAttributes() == null ? Map.of() : input.variantAttributes())));
    }

    @PutMapping("/offers/{id}/mapping")
    DataEnvelope<OfferResponse> reviewMapping(@AuthenticationPrincipal UUID adminId, @PathVariable UUID id,
                                              @Valid @RequestBody MappingInput input) {
        return new DataEnvelope<>(OfferResponse.from(catalog.reviewMapping(adminId, id, input.status(),
                input.productId(), input.reason(), Boolean.TRUE.equals(input.acceptDivergence()))));
    }

    private static void requireUrl(String value) {
        try {
            if (value != null && URI.create(value).getHost() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    record CategoryInput(@NotBlank @Size(max = 120) @Pattern(regexp = PRINTABLE) String name,
                         @NotNull @Size(max = 30) List<@NotNull String> requiredAttributes) {}

    record RequiredAttributes(@NotNull @Size(max = 30) List<@NotNull String> requiredAttributes) {}

    record ProductInput(@NotNull UUID categoryId,
                        @NotBlank @Size(max = 240) @Pattern(regexp = PRINTABLE) String name,
                        @Size(max = 120) @Pattern(regexp = PRINTABLE) String brand,
                        @Size(max = 160) @Pattern(regexp = PRINTABLE) String model,
                        String gtin,
                        @NotNull @Size(max = 30)
                        Map<String, @NotNull @Pattern(regexp = PRINTABLE) String> variantAttributes,
                        @Size(max = 2048) @Pattern(regexp = HTTPS) String imageUrl,
                        @NotNull @Pattern(regexp = "draft|published") String status) {}

    static final class ProductUpdate {
        @Size(max = 240)
        @Pattern(regexp = "(?=.*\\S)" + PRINTABLE)
        private String name;

        @Size(max = 2048)
        @Pattern(regexp = HTTPS)
        private String imageUrl;

        @Pattern(regexp = PRODUCT_STATUS)
        private String status;

        @JsonSetter(nulls = Nulls.FAIL)
        public void setName(String name) {
            this.name = name;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setImageUrl(String imageUrl) {
            this.imageUrl = imageUrl;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setStatus(String status) {
            this.status = status;
        }
    }

    record SellerInput(@NotNull @Size(max = 64) String sourceCode,
                       @Size(min = 1, max = 255) @Pattern(regexp = "(?=.*\\S)" + PRINTABLE) String externalId,
                       @NotBlank @Size(max = 160) @Pattern(regexp = PRINTABLE) String name) {}

    record SellerUpdate(@NotBlank @Size(max = 160) @Pattern(regexp = PRINTABLE) String name) {}

    record OfferInput(@NotNull @Size(max = 64) String sourceCode, @NotNull String listingExternalId,
                      @NotNull UUID sellerId, String gtin,
                      @Size(max = 160) @Pattern(regexp = "(?=.*\\S)" + PRINTABLE) String model,
                      @Size(max = 30) Map<String, @NotNull @Pattern(regexp = PRINTABLE) String> variantAttributes) {}

    record MappingInput(@NotNull @Pattern(regexp = MAPPING_STATUS) String status, UUID productId,
                        @NotBlank @Size(max = 240) @Pattern(regexp = PRINTABLE) String reason,
                        Boolean acceptDivergence) {}

    record SellerResponse(UUID id, String sourceCode, String externalId, String name) {
        static SellerResponse from(SellerRow seller) {
            return new SellerResponse(seller.id(), seller.sourceCode(), seller.externalId(), seller.name());
        }
    }

    record OfferResponse(UUID id, String sourceCode, String listingExternalId, ProductOffer.Seller seller,
                         UUID productId, String mappingStatus, UUID reviewedBy, Instant reviewedAt, String gtin,
                         String model, Map<String, String> variantAttributes, UUID suggestedProductId) {
        static OfferResponse from(ReviewedOffer reviewed) {
            var offer = reviewed.offer();
            return new OfferResponse(offer.id(), offer.sourceCode(), offer.listingExternalId(),
                    new ProductOffer.Seller(offer.sellerId(), offer.sellerName()), offer.productId(),
                    offer.mappingStatus(), offer.reviewedBy(), offer.reviewedAt(),
                    offer.evidence().gtin().map(Gtin::value).orElse(null), offer.evidence().model().orElse(null),
                    offer.evidence().attributes().asMap(), reviewed.suggestedProductId());
        }
    }
}
