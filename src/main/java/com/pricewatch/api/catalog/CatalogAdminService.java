package com.pricewatch.api.catalog;

import com.pricewatch.api.catalog.CatalogAdminRepository.CategoryRow;
import com.pricewatch.api.catalog.CatalogAdminRepository.OfferRow;
import com.pricewatch.api.catalog.CatalogAdminRepository.ProductRow;
import com.pricewatch.api.catalog.CatalogAdminRepository.SellerRow;
import com.pricewatch.api.shared.dto.PageRequest;
import com.pricewatch.api.shared.http.DomainConflictException;
import com.pricewatch.api.shared.http.DomainConflictException.Kind;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Manutenção do catálogo. Nenhuma operação apaga linhas nem altera capturas já gravadas. */
@Service
public class CatalogAdminService {
    private static final String APPROVED = "approved";
    private static final String PENDING = "pending_review";

    private final CatalogAdminRepository catalog;
    private final Clock clock;

    CatalogAdminService(CatalogAdminRepository catalog, Clock clock) {
        this.catalog = catalog;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    CatalogPage<CategoryRow> categories(PageRequest page) {
        return CatalogPage.of(catalog.countCategories(), page, catalog::categories);
    }

    @Transactional
    CategoryRow createCategory(String name, List<String> requiredAttributes) {
        return catalog.insertCategory(name.strip(), requiredKeys(requiredAttributes), now())
                .orElseThrow(() -> new DomainConflictException(Kind.CATEGORY_ALREADY_EXISTS));
    }

    /** Vale para as próximas variantes; as já cadastradas mantêm a identidade. */
    @Transactional
    CategoryRow requireAttributes(UUID id, List<String> requiredAttributes) {
        catalog.requireAttributes(id, requiredKeys(requiredAttributes), now());
        return catalog.category(id).orElseThrow(CatalogAdminService::notFound);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    CatalogPage<ProductRow> products(String status, String gtin, PageRequest page) {
        String stored = gtin == null ? null : valid(() -> Gtin.parse(gtin)).value();
        return CatalogPage.of(catalog.countProducts(status, stored), page,
                (limit, offset) -> catalog.products(status, stored, limit, offset));
    }

    @Transactional(readOnly = true)
    ProductRow product(UUID id) {
        return catalog.product(id).orElseThrow(CatalogAdminService::notFound);
    }

    @Transactional
    ProductRow createProduct(UUID categoryId, String name, String brand, String model, String gtin,
                             Map<String, String> attributes, String imageUrl, String status) {
        var category = catalog.category(categoryId).orElseThrow(CatalogAdminService::notFound);
        var identity = valid(() -> new VariantIdentity(categoryId, Optional.ofNullable(brand),
                Optional.ofNullable(model), VariantAttributes.of(attributes)));
        var code = valid(() -> Optional.ofNullable(gtin).map(Gtin::parse));
        // Sem o atributo que separa as variantes da categoria, 128 GB e 256 GB pareceriam o mesmo produto.
        if (!identity.attributes().asMap().keySet().containsAll(category.requiredAttributes())) {
            throw badRequest();
        }
        Instant now = now();
        UUID id = UUID.randomUUID();
        UUID brandId = identity.brand().map(value -> catalog.brand(value, now)).orElse(null);
        if (!catalog.insertProduct(id, identity, brandId, name.strip(), code, imageUrl, status, now)) {
            throw new DomainConflictException(Kind.PRODUCT_ALREADY_EXISTS);
        }
        return product(id);
    }

    @Transactional
    ProductRow updateProduct(UUID id, String name, String imageUrl, String status) {
        if (!catalog.updateProduct(id, name == null ? null : name.strip(), imageUrl, status, now())) {
            throw notFound();
        }
        return product(id);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    CatalogPage<SellerRow> sellers(String sourceCode, PageRequest page) {
        return CatalogPage.of(catalog.countSellers(sourceCode), page,
                (limit, offset) -> catalog.sellers(sourceCode, limit, offset));
    }

    @Transactional
    SellerRow createSeller(String sourceCode, String externalId, String name) {
        UUID source = catalog.source(sourceCode).orElseThrow(CatalogAdminService::notFound);
        UUID id = catalog.insertSeller(source, externalId, name.strip(), now())
                .orElseThrow(() -> new DomainConflictException(Kind.SELLER_ALREADY_EXISTS));
        return catalog.seller(id).orElseThrow();
    }

    /** O histórico guarda o nome da loja em cada captura, então o novo nome só vale daqui para frente. */
    @Transactional
    SellerRow renameSeller(UUID id, String name) {
        if (!catalog.renameSeller(id, name.strip(), now())) {
            throw notFound();
        }
        return catalog.seller(id).orElseThrow();
    }

    /** Anúncio com a variante sugerida pelo GTIN, quando nada informado pela fonte contradiz o cadastro. */
    record ReviewedOffer(OfferRow offer, UUID suggestedProductId) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    CatalogPage<ReviewedOffer> offers(String mappingStatus, PageRequest page) {
        return CatalogPage.of(catalog.countOffers(mappingStatus), page,
                (limit, offset) -> catalog.offers(mappingStatus, limit, offset).stream().map(this::reviewed).toList());
    }

    @Transactional
    ReviewedOffer createOffer(UUID adminId, String sourceCode, String listingExternalId, UUID sellerId, String gtin,
                              String model, Map<String, String> attributes) {
        UUID source = catalog.source(sourceCode).orElseThrow(CatalogAdminService::notFound);
        var seller = catalog.seller(sellerId).filter(found -> found.sourceId().equals(source))
                .orElseThrow(CatalogAdminService::notFound);
        var key = valid(() -> ListingKey.of(sourceCode, listingExternalId, Optional.ofNullable(seller.externalId())));
        var evidence = valid(() -> new ListingEvidence(Optional.ofNullable(gtin).map(Gtin::parse),
                Optional.ofNullable(model).map(Canonical::collapse), VariantAttributes.of(attributes)));
        if (!key.hasSellerIdentity() && catalog.sellerAlreadyHasListing(sellerId)) {
            throw new DomainConflictException(Kind.OFFER_ALREADY_EXISTS);
        }
        Instant now = now();
        UUID id = catalog.insertPendingOffer(source, key.listingExternalId(), key.sellerExternalId(), sellerId,
                evidence, now).orElseThrow(() -> new DomainConflictException(Kind.OFFER_ALREADY_EXISTS));
        catalog.recordEvent(id, null, PENDING, null, null, adminId, "Anúncio cadastrado para revisão", now);
        return reviewed(catalog.offer(id).orElseThrow());
    }

    /**
     * O coletor encontrou um anúncio sem vínculo aprovado. Ele entra na fila de revisão uma única vez, sem
     * variante e sem captura; um anúncio já revisado ou rejeitado não é alterado.
     */
    @Transactional
    public void discoverOffer(UUID sourceId, String listingExternalId, String sellerExternalId, String sellerName,
                              ListingEvidence evidence) {
        if (catalog.offerExists(sourceId, listingExternalId, sellerExternalId)) {
            return;
        }
        Instant now = now();
        String externalId = sellerExternalId.isEmpty() ? null : sellerExternalId;
        UUID seller = catalog.insertSeller(sourceId, externalId, sellerName.strip(), now)
                .or(() -> catalog.sellerByExternalId(sourceId, externalId)).orElseThrow();
        catalog.insertPendingOffer(sourceId, listingExternalId, sellerExternalId, seller, evidence, now)
                .ifPresent(offer -> catalog.recordEvent(offer, null, PENDING, null, null, null,
                        "Anúncio encontrado pelo coletor", now));
    }

    /** Decide o vínculo. Capturas antigas continuam na variante em que foram gravadas. */
    @Transactional
    ReviewedOffer reviewMapping(UUID adminId, UUID offerId, String status, UUID productId, String reason,
                                boolean acceptDivergence) {
        if (APPROVED.equals(status) != (productId != null)) {
            throw badRequest();
        }
        var before = catalog.offer(offerId).orElseThrow(CatalogAdminService::notFound);
        var products = Stream.of(before.productId(), productId).filter(Objects::nonNull).distinct().toList();
        if (!products.isEmpty()) {
            catalog.lockProducts(products);
        }
        catalog.lockListing(before.sourceId(), before.listingExternalId());
        var offer = catalog.offer(offerId).orElseThrow();
        if (!Objects.equals(offer.productId(), before.productId())) {
            throw new DomainConflictException(Kind.OFFER_MAPPING_CONFLICT);
        }
        if (offer.mappingStatus().equals(status) && Objects.equals(offer.productId(), productId)) {
            return reviewed(offer);
        }
        if (productId != null) {
            var product = catalog.product(productId).filter(found -> !"retired".equals(found.status()))
                    .orElseThrow(CatalogAdminService::notFound);
            if (catalog.approvedUnderOtherSellerIdentity(offer)
                    || !acceptDivergence && product.contradicts(offer.evidence())) {
                throw new DomainConflictException(Kind.OFFER_MAPPING_CONFLICT);
            }
        }
        Instant now = now();
        catalog.updateMapping(offerId, status, productId, adminId, now);
        catalog.recordEvent(offerId, offer.mappingStatus(), status, offer.productId(), productId, adminId,
                reason.strip(), now);
        return reviewed(catalog.offer(offerId).orElseThrow());
    }

    private ReviewedOffer reviewed(OfferRow offer) {
        UUID suggestion = offer.productId() != null ? null : offer.evidence().gtin().flatMap(catalog::productByGtin)
                .filter(product -> !product.contradicts(offer.evidence()))
                // Um atributo que a variante não declara (condição, kit) deixa a correspondência incerta.
                .filter(product -> product.variantAttributes().keySet()
                        .containsAll(offer.evidence().attributes().asMap().keySet()))
                .map(ProductRow::id).orElse(null);
        return new ReviewedOffer(offer, suggestion);
    }

    /** Usa a mesma normalização de nomes dos atributos da variante. */
    private static List<String> requiredKeys(List<String> keys) {
        return valid(() -> {
            var attributes = new LinkedHashMap<String, String>();
            keys.forEach(key -> attributes.put(key, "x"));
            return List.copyOf(VariantAttributes.of(attributes).asMap().keySet());
        });
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static <T> T valid(Supplier<T> input) {
        try {
            return input.get();
        } catch (IllegalArgumentException invalid) {
            throw badRequest();
        }
    }

    private static ResponseStatusException badRequest() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
