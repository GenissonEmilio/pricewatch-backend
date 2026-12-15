package com.pricewatch.api.catalog;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CategoryRepository extends JpaRepository<Category, UUID> {
    /** Página sem contagem embutida; o total vem de count() na mesma transação. */
    List<Category> findAllByOrderByNameAscIdAsc(Pageable page);
}
