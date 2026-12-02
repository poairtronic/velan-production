package com.velan.production.order.internal.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Deterministic 64-character SHA-256 fingerprint generator for {@code rm_intake_attention} deduplication.
 * Matches {@code V026__rm_sc_intake_foundation.sql} {@code uq_rm_intake_attention_active_fp}.
 */
public final class RmAttentionFingerprint {

    private RmAttentionFingerprint() {
    }

    public static String compute(
            RmAttentionReasonCode reasonCode,
            String rmScId,
            String rmItemId,
            String scNumber,
            String detailKey) {
        Objects.requireNonNull(reasonCode, "reasonCode must not be null");
        String canonical = reasonCode.name()
                + "|" + norm(rmScId)
                + "|" + norm(rmItemId)
                + "|" + norm(scNumber)
                + "|" + norm(detailKey);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim();
    }
}
