package com.pricewatch.api.catalog;

import java.util.Objects;
import java.util.regex.Pattern;

/** GTIN-8, 12, 13 ou 14 com dígito verificador válido, guardado com 14 dígitos. */
public record Gtin(String value) {
    private static final Pattern DIGITS = Pattern.compile("\\d{8}|\\d{12,14}");
    private static final Pattern STORED = Pattern.compile("\\d{14}");
    private static final int STORED_LENGTH = 14;

    public Gtin {
        Objects.requireNonNull(value, "value");
        if (!STORED.matcher(value).matches() || !hasValidCheckDigit(value)) {
            throw new IllegalArgumentException("GTIN inválido.");
        }
    }

    public static Gtin parse(String raw) {
        String digits = raw == null ? "" : raw.strip();
        if (!DIGITS.matcher(digits).matches() || !hasValidCheckDigit(digits)) {
            throw new IllegalArgumentException("GTIN inválido.");
        }
        return new Gtin("0".repeat(STORED_LENGTH - digits.length()) + digits);
    }

    private static boolean hasValidCheckDigit(String digits) {
        int sum = 0;
        int last = digits.length() - 1;
        for (int index = 0; index < last; index++) {
            int digit = digits.charAt(last - 1 - index) - '0';
            sum += index % 2 == 0 ? digit * 3 : digit;
        }
        return (10 - sum % 10) % 10 == digits.charAt(last) - '0';
    }
}
