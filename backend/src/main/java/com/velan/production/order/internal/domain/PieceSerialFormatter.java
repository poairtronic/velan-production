package com.velan.production.order.internal.domain;

import com.velan.production.shared.error.BusinessRuleException;
import java.util.regex.Pattern;

/**
 * Pure formatter for deterministic piece serial labels: {@code <SC number>/<product name>/<NNN>}
 * and replacement suffixes {@code -R<depth>}.
 */
public final class PieceSerialFormatter {

    private static final Pattern TRAILING_REPLACEMENT_SUFFIX = Pattern.compile("-R\\d+$");

    private PieceSerialFormatter() {
    }

    public static String format(String scNumber, String productName, int serialNo) {
        String trimmedSc = scNumber == null ? "" : scNumber.trim();
        if (trimmedSc.isEmpty()) {
            throw new IllegalArgumentException("scNumber must not be blank");
        }
        String trimmedProduct = productName == null ? "" : productName.trim();
        if (trimmedProduct.isEmpty()) {
            throw new IllegalArgumentException("productName must not be blank");
        }
        if (serialNo < 1 || serialNo > IntakeConstraints.MAX_PRODUCT_QUANTITY) {
            throw new IllegalArgumentException(
                    "serialNo must be between 1 and " + IntakeConstraints.MAX_PRODUCT_QUANTITY + " (got " + serialNo + ")");
        }
        String label = trimmedSc + "/" + trimmedProduct + "/" + String.format("%03d", serialNo);
        if (label.length() > PieceGenerationConstants.MAX_SERIAL_NUMBER_LENGTH) {
            throw new IllegalArgumentException(
                    "Formatted serial label exceeds " + PieceGenerationConstants.MAX_SERIAL_NUMBER_LENGTH
                            + " characters (got " + label.length() + ")");
        }
        return label;
    }

    /**
     * Formats a replacement serial label by stripping any trailing {@code -R<digits>} suffix
     * from {@code currentSerialLabel} and appending {@code -R<lineageDepth>}.
     */
    public static String formatReplacement(String currentSerialLabel, int lineageDepth) {
        String trimmed = currentSerialLabel == null ? "" : currentSerialLabel.trim();
        if (trimmed.isEmpty()) {
            throw new BusinessRuleException("currentSerialLabel must not be blank");
        }
        if (lineageDepth < 1) {
            throw new BusinessRuleException("lineageDepth must be >= 1 (got " + lineageDepth + ")");
        }
        String base = TRAILING_REPLACEMENT_SUFFIX.matcher(trimmed).replaceFirst("");
        String label = base + "-R" + lineageDepth;
        if (label.length() > PieceGenerationConstants.MAX_SERIAL_NUMBER_LENGTH) {
            throw new BusinessRuleException(
                    "Formatted replacement serial label exceeds " + PieceGenerationConstants.MAX_SERIAL_NUMBER_LENGTH
                            + " characters (got " + label.length() + ")");
        }
        return label;
    }
}
