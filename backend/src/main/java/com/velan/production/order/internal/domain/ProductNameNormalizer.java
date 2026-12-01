package com.velan.production.order.internal.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Normalizes product names by stripping all whitespace and lowercasing with {@link Locale#ROOT}.
 * Matches PostgreSQL {@code LOWER(REGEXP_REPLACE(name, '\s+', '', 'g'))} on {@code products.uq_products_name_norm}.
 */
public final class ProductNameNormalizer {

    private static final Pattern ALL_WHITESPACE = Pattern.compile("\\s+");

    private ProductNameNormalizer() {
    }

    public static String normalize(String name) {
        if (name == null) {
            return "";
        }
        return ALL_WHITESPACE.matcher(name).replaceAll("").toLowerCase(Locale.ROOT);
    }

    public static boolean matches(String first, String second) {
        String normFirst = normalize(first);
        return !normFirst.isEmpty() && normFirst.equals(normalize(second));
    }
}
