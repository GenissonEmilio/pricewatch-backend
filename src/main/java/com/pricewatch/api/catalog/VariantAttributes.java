package com.pricewatch.api.catalog;

import java.text.Normalizer;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Atributos que distinguem uma variante (cor, armazenamento, condição, kit).
 * A forma canônica ignora ordem, caixa e espaços repetidos, mas preserva o texto exibido.
 */
public final class VariantAttributes {
    public static final VariantAttributes NONE = new VariantAttributes(new TreeMap<>());

    private static final Pattern KEY = Pattern.compile("[a-z][a-z0-9_]{0,63}");
    private static final int MAX_VALUE_LENGTH = 120;

    private final SortedMap<String, String> values;

    private VariantAttributes(SortedMap<String, String> values) {
        this.values = Collections.unmodifiableSortedMap(values);
    }

    public static VariantAttributes of(Map<String, String> raw) {
        Objects.requireNonNull(raw, "raw");
        var normalized = new TreeMap<String, String>();
        raw.forEach((key, value) -> {
            String normalizedKey = normalizeKey(key);
            if (normalized.put(normalizedKey, normalizeValue(normalizedKey, value)) != null) {
                throw new IllegalArgumentException("Atributo de variante repetido: " + normalizedKey + ".");
            }
        });
        return normalized.isEmpty() ? NONE : new VariantAttributes(normalized);
    }

    /** Texto para exibição e para a coluna jsonb, com chaves em ordem alfabética. */
    public SortedMap<String, String> asMap() {
        return values;
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    /** Codificação sem ambiguidade: cada parte leva o próprio tamanho antes do conteúdo. */
    String canonicalForm() {
        var canonical = new StringBuilder();
        values.forEach((key, value) -> canonical
                .append(Canonical.encode(key))
                .append(Canonical.encode(Canonical.fold(value))));
        return canonical.toString();
    }

    private static String normalizeKey(String key) {
        if (key == null) {
            throw new IllegalArgumentException("Atributo de variante sem nome.");
        }
        String normalized = key.strip().toLowerCase(Locale.ROOT);
        if (!KEY.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Nome de atributo de variante inválido.");
        }
        return normalized;
    }

    private static String normalizeValue(String key, String value) {
        String normalized = value == null ? "" : Canonical.collapse(Normalizer.normalize(value, Normalizer.Form.NFC));
        if (normalized.isEmpty() || normalized.length() > MAX_VALUE_LENGTH) {
            throw new IllegalArgumentException("Valor do atributo " + key + " deve ter de 1 a 120 caracteres.");
        }
        return normalized;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof VariantAttributes attributes && canonicalForm().equals(attributes.canonicalForm());
    }

    @Override
    public int hashCode() {
        return canonicalForm().hashCode();
    }

    @Override
    public String toString() {
        return "VariantAttributes" + values;
    }
}
