package com.pricewatch.api.catalog;

import com.pricewatch.api.shared.dto.PageRequest;
import com.pricewatch.api.shared.http.PageEnvelope;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/categories")
public class CategoryController {
    private final ProductCatalogService catalog;

    public CategoryController(ProductCatalogService catalog) {
        this.catalog = catalog;
    }

    /** Categorias por nome e ID crescentes. */
    @GetMapping
    public PageEnvelope<CategoryResponse> list(@Valid @ModelAttribute PageRequest page) {
        return ProductController.envelope(catalog.categories(page), page, CategoryResponse::from);
    }

    /** Schema Category do contrato; a entidade JPA não é serializada. */
    public record CategoryResponse(UUID id, String name) {
        static CategoryResponse from(Category category) {
            return new CategoryResponse(category.getId(), category.getName());
        }
    }
}
