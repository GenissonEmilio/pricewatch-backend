package com.pricewatch.api.catalog;

import com.pricewatch.api.shared.dto.PageRequest;
import java.util.List;

/** Itens de uma página e o total depois dos filtros. */
public record CatalogPage<T>(List<T> items, long total) {
    public CatalogPage {
        items = List.copyOf(items);
    }

    /** Página além do fim não consulta itens: devolve lista vazia com o total. */
    static <T> CatalogPage<T> of(long total, PageRequest page, PageQuery<T> query) {
        long offset = (long) (page.page() - 1) * page.pageSize();
        return new CatalogPage<>(offset >= total ? List.of() : query.load(page.pageSize(), offset), total);
    }

    @FunctionalInterface
    interface PageQuery<T> {
        List<T> load(int limit, long offset);
    }
}
