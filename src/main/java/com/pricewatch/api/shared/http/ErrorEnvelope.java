package com.pricewatch.api.shared.http;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** The public error contract; never add exception messages or rejected values here. */
public record ErrorEnvelope(ErrorDetail error) {
    public record ErrorDetail(String code, String message,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FieldError> fields) {
        public ErrorDetail {
            fields = fields == null ? List.of() : List.copyOf(fields);
        }
    }

    public record FieldError(String field, String message) {}
}
