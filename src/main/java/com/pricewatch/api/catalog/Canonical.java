package com.pricewatch.api.catalog;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/** Regras de texto compartilhadas pelas chaves de identidade do catálogo. */
final class Canonical {
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private Canonical() {
    }

    static String collapse(String value) {
        return WHITESPACE.matcher(value.strip()).replaceAll(" ");
    }

    /** Forma usada só para comparar: NFC, espaços únicos e minúsculas independentes de idioma. */
    static String fold(String value) {
        return collapse(Normalizer.normalize(value, Normalizer.Form.NFC)).toLowerCase(Locale.ROOT);
    }

    static String encode(String part) {
        return part.length() + ":" + part + ";";
    }

    static String sha256Hex(String canonical) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 indisponível.", exception);
        }
    }
}
