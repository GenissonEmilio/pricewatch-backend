package com.pricewatch.api.catalog;

import com.pricewatch.api.shared.dto.PageRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductCatalogService {
    private final ProductSearchRepository products;
    private final Clock clock;

    public ProductCatalogService(ProductSearchRepository products, Clock clock) {
        this.products = products;
        this.clock = clock;
    }

    /**
     * Total e página leem o mesmo retrato do banco (REPEATABLE READ) e o mesmo instante de frescor,
     * então uma captura gravada no meio da consulta não deixa total e itens divergentes.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result search(ProductSearch search, PageRequest page) {
        Instant now = clock.instant();
        long total = products.count(search, now);
        long offset = (long) (page.page() - 1) * page.pageSize();
        List<ProductSummary> items = offset >= total ? List.of() : products.page(search, now, page.pageSize(), offset);
        return new Result(items, total);
    }

    public record Result(List<ProductSummary> items, long total) {}
}
