package com.velan.production.integration.api;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.UUID;

/**
 * Derived-on-read ECR attention query port for executed exceptions missing PO or stuck in
 * {@code DEAD_LETTER} / {@code AMBIGUOUS_TIMEOUT} (Q31-8).
 */
public interface EcrAttentionQueryPort {

    enum AttentionReason {
        MISSING_PO,
        DEAD_LETTER,
        AMBIGUOUS_TIMEOUT
    }

    record EcrAttentionItem(
            UUID exceptionId,
            AttentionReason reason,
            String scNumber,
            String productName,
            String pieceSerial,
            String executionType,
            Instant executedAt,
            String ecrStatus,
            String lastError) {
    }

    PageQuery.PageResult<EcrAttentionItem> findAttentionItems(int page, int size);
}
