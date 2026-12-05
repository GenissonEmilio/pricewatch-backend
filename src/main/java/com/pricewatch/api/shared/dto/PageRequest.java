package com.pricewatch.api.shared.dto;

import com.pricewatch.api.shared.validation.PageSize;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Bind with @Valid @ModelAttribute; absent parameters use the OpenAPI defaults. */
public record PageRequest(@NotNull @Min(1) Integer page, @NotNull @PageSize Integer pageSize) {
    public PageRequest {
        page = page == null ? 1 : page;
        pageSize = pageSize == null ? 20 : pageSize;
    }
}
