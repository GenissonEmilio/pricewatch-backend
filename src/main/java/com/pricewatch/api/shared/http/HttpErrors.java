package com.pricewatch.api.shared.http;

import java.util.List;

public final class HttpErrors {
    private HttpErrors() {}

    public static ErrorEnvelope forStatus(int status) {
        return switch (status) {
            case 400 -> validation(List.of());
            case 401 -> of("UNAUTHORIZED", "Autenticação necessária.");
            case 403 -> of("FORBIDDEN", "Acesso não permitido.");
            case 404 -> of("NOT_FOUND", "Recurso não encontrado.");
            case 405 -> of("METHOD_NOT_ALLOWED", "Método HTTP não permitido.");
            case 406 -> of("NOT_ACCEPTABLE", "Formato de resposta não aceito.");
            case 409 -> of("CONFLICT", "A operação conflita com o estado atual.");
            case 413 -> of("PAYLOAD_TOO_LARGE", "Corpo da requisição excede o limite.");
            case 415 -> of("UNSUPPORTED_MEDIA_TYPE", "Tipo de conteúdo não suportado.");
            case 429 -> of("RATE_LIMITED", "Limite de requisições atingido.");
            case 503 -> of("SERVICE_UNAVAILABLE", "Serviço temporariamente indisponível.");
            default -> status >= 500 ? of("INTERNAL_ERROR", "Não foi possível concluir a operação.")
                    : of("REQUEST_ERROR", "Requisição não permitida.");
        };
    }

    static ErrorEnvelope validation(List<ErrorEnvelope.FieldError> fields) {
        return new ErrorEnvelope(new ErrorEnvelope.ErrorDetail(
                "VALIDATION_ERROR", "Entrada inválida.", fields));
    }

    public static ErrorEnvelope of(String code, String message) {
        return new ErrorEnvelope(new ErrorEnvelope.ErrorDetail(code, message, List.of()));
    }
}
