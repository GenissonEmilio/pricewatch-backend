package com.pricewatch.api.shared.validation;

import java.util.UUID;
import java.util.regex.Pattern;

/** Explicit parsers shared by JSON and MVC; invalid data never gets normalized into another value. */
public final class StrictInputs {
    private static final Pattern UUID_TEXT = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern INTEGER_TEXT = Pattern.compile("(?:0|-?[1-9][0-9]*)");

    private StrictInputs() {}

    public static String singleValue(String[] values) {
        if (values == null || values.length != 1) {
            throw new IllegalArgumentException("Parâmetro escalar deve ocorrer uma única vez.");
        }
        return values[0];
    }

    public static UUID uuid(String value) {
        if (value == null || !UUID_TEXT.matcher(value).matches()) {
            throw new IllegalArgumentException("UUID inválido.");
        }
        return UUID.fromString(value);
    }

    public static Boolean bool(String value) {
        if ("true".equals(value)) return Boolean.TRUE;
        if ("false".equals(value)) return Boolean.FALSE;
        throw new IllegalArgumentException("Booleano inválido.");
    }

    public static Integer integer(String value) {
        requireInteger(value);
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException ignored) {
            throw new IllegalArgumentException("Inteiro fora do limite.");
        }
    }

    public static Long longInteger(String value) {
        requireInteger(value);
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException ignored) {
            throw new IllegalArgumentException("Inteiro fora do limite.");
        }
    }

    private static void requireInteger(String value) {
        if (value == null || !INTEGER_TEXT.matcher(value).matches()) {
            throw new IllegalArgumentException("Inteiro inválido.");
        }
    }
}
