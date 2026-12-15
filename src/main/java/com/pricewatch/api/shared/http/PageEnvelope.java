package com.pricewatch.api.shared.http;

import java.util.List;

/** Lista paginada do contrato: data e meta com page, pageSize e total depois dos filtros. */
public record PageEnvelope<T>(List<T> data, Meta meta) {
    public PageEnvelope {
        data = List.copyOf(data);
    }

    public record Meta(int page, int pageSize, long total) {}
}
