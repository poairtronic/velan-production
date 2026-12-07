package com.velan.production.order.internal.domain;

/**
 * Pure formatter for deterministic piece serial labels: {@code <SC number>/<product name>/<NNN>}.
 */
public final class PieceSerialFormatter {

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
}
