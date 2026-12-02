package com.velan.production.integration.api;

import com.velan.production.integration.api.domain.RmMappingIssueCode;
import java.util.Objects;

/**
 * Non-silent mapping issue produced when an RM SC or item violates structural or contract requirements.
 */
public record RmMappingIssue(
        RmMappingIssueCode reasonCode,
        String rmScId,
        String rmItemId,
        String scNumber,
        String poNumber,
        String detail,
        String rawReference) {

    public RmMappingIssue {
        Objects.requireNonNull(reasonCode, "reasonCode must not be null");
    }
}
