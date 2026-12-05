package com.pricewatch.api.shared.http;

/** Response DTO; controllers expose data explicitly instead of serializing persistence entities. */
public record DataEnvelope<T>(T data) {}
