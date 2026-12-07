package com.velan.production.order.internal.domain;

/**
 * Constants used by Phase 19 piece generation.
 */
public final class PieceGenerationConstants {

    public static final int PIECE_BATCH_CHUNK = 500;
    public static final int MAX_SERIAL_NUMBER_LENGTH = 255;
    public static final String INITIAL_PIECE_STATUS = "AWAITING_MATERIAL";
    public static final String INITIAL_PIECE_OPERATION_STATUS = "PENDING";
    public static final int INITIAL_ATTEMPT_NO = 1;
    public static final long INITIAL_VERSION = 0L;

    private PieceGenerationConstants() {
    }
}
