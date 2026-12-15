package com.pricewatch.api.catalog;

import com.pricewatch.api.shared.dto.PageRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Leituras públicas do catálogo. Cada operação lê um único retrato do banco (REPEATABLE READ) com um único
 * instante de frescor, então uma captura gravada no meio da consulta não deixa total e itens divergentes.
 */
@Service
public class ProductCatalogService {
    private final ProductSearchRepository products;
    private final ProductOfferRepository offers;
    private final PriceHistoryRepository history;
    private final CategoryRepository categories;
    private final Clock clock;

    public ProductCatalogService(ProductSearchRepository products, ProductOfferRepository offers,
                                 PriceHistoryRepository history, CategoryRepository categories, Clock clock) {
        this.products = products;
        this.offers = offers;
        this.history = history;
        this.categories = categories;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CatalogPage<ProductSummary> search(ProductSearch search, PageRequest page) {
        Instant now = clock.instant();
        return CatalogPage.of(products.count(search, now), page,
                (limit, offset) -> products.page(search, now, limit, offset));
    }

    /** Vazio quando o ID não existe ou não está publicado. Sem oferta válida, o produto vem com preço vazio. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<ProductSummary> product(UUID id) {
        return products.findPublished(id, clock.instant());
    }

    /** Vazio quando a variante não existe ou não está publicada; com variante e sem ofertas, página vazia. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<CatalogPage<ProductOffer>> offers(UUID productId, PageRequest page) {
        Instant now = clock.instant();
        if (products.findPublished(productId, now).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(CatalogPage.of(offers.count(productId), page,
                (limit, offset) -> offers.page(productId, now, limit, offset)));
    }

    /**
     * Vazio quando a variante não existe ou não está publicada. Sem capturas na janela (ou de outra oferta
     * no filtro offerId), página vazia.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<CatalogPage<PricePoint>> history(UUID productId, PriceHistoryQuery query, PageRequest page) {
        Instant now = clock.instant();
        if (products.findPublished(productId, now).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(CatalogPage.of(history.count(productId, query, now), page,
                (limit, offset) -> history.page(productId, query, now, limit, offset)));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CatalogPage<Category> categories(PageRequest page) {
        return CatalogPage.of(categories.count(), page, (limit, offset) -> categories.findAllByOrderByNameAscIdAsc(
                org.springframework.data.domain.PageRequest.of(Math.toIntExact(offset / limit), limit)));
    }
}
