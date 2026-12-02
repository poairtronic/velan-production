package com.velan.production.order.internal.domain;

/**
 * Canonical intake limits and cancellation constraints for POs and Size Cards.
 */
public final class IntakeConstraints {

    public static final int MAX_SIZE_CARDS_PER_PO = 100;
    public static final int MAX_PRODUCTS_PER_SIZE_CARD = 16;
    public static final int MAX_PRODUCT_QUANTITY = 150;
    public static final int MAX_SET_TOTAL_QUANTITY = MAX_PRODUCT_QUANTITY * 2;
    public static final int CANCEL_REASON_MIN_LENGTH = 11;

    private IntakeConstraints() {
    }
}
