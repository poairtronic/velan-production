package com.velan.production.shared.storage;

import java.util.Locale;
import java.util.UUID;

/**
 * Pure UUID-based storage key builder with zero user input in the key (Q20-10).
 */
public final class StorageKeyBuilder {

    private StorageKeyBuilder() {
    }

    public static String forSizeCardDrawing(UUID scId, String extension) {
        if (scId == null) {
            throw new IllegalArgumentException("scId must not be null");
        }
        return "sc/" + scId + "/drawings/" + UUID.randomUUID() + "." + normalizeExt(extension);
    }

    public static String forProductDrawing(UUID scId, UUID scProductId, String extension) {
        if (scId == null) {
            throw new IllegalArgumentException("scId must not be null");
        }
        if (scProductId == null) {
            throw new IllegalArgumentException("scProductId must not be null");
        }
        return "sc/" + scId + "/products/" + scProductId + "/drawings/" + UUID.randomUUID() + "." + normalizeExt(extension);
    }

    public static String forOperatorValueFile(UUID scId, UUID pieceOperationId, String extension) {
        if (scId == null) {
            throw new IllegalArgumentException("scId must not be null");
        }
        if (pieceOperationId == null) {
            throw new IllegalArgumentException("pieceOperationId must not be null");
        }
        return "sc/" + scId + "/piece-operations/" + pieceOperationId + "/values/"
                + UUID.randomUUID() + "." + normalizeExt(extension);
    }

    public static String forQcValueFile(UUID scId, UUID pieceOperationId, String extension) {
        if (scId == null) {
            throw new IllegalArgumentException("scId must not be null");
        }
        if (pieceOperationId == null) {
            throw new IllegalArgumentException("pieceOperationId must not be null");
        }
        return "sc/" + scId + "/piece-operations/" + pieceOperationId + "/qc-values/"
                + UUID.randomUUID() + "." + normalizeExt(extension);
    }

    public static String forDailyReport(java.time.LocalDate reportDate, String extension) {
        if (reportDate == null) {
            throw new IllegalArgumentException("reportDate must not be null");
        }
        return "reports/daily/" + reportDate + "/" + UUID.randomUUID() + "." + normalizeExt(extension);
    }

    private static String normalizeExt(String extension) {
        if (extension == null || extension.isBlank()) {
            throw new IllegalArgumentException("extension must not be blank");
        }
        String clean = extension.trim().toLowerCase(Locale.ROOT);
        if (clean.startsWith(".")) {
            clean = clean.substring(1);
        }
        if (!clean.matches("[a-z0-9]+")) {
            throw new IllegalArgumentException("Invalid extension: " + extension);
        }
        return clean;
    }
}
