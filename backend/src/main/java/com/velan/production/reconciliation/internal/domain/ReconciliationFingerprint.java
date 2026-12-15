package com.velan.production.reconciliation.internal.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Deterministic 64-character SHA-256 fingerprint and value-hash helpers for reconciliation items.
 */
public final class ReconciliationFingerprint {

    private ReconciliationFingerprint() {
    }

    public static String computeFingerprint(
            ReconciliationMismatchType mismatchType,
            String entityKey,
            String detailKey) {
        Objects.requireNonNull(mismatchType, "mismatchType must not be null");
        String canonical = mismatchType.name()
                + "|" + norm(entityKey)
                + "|" + norm(detailKey);
        return sha256(canonical);
    }

    public static String computeValueHash(String... values) {
        if (values == null || values.length == 0) {
            return sha256("");
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                sb.append('|');
            }
            sb.append(norm(values[i]));
        }
        return sha256(sb.toString());
    }

    private static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim();
    }
}
