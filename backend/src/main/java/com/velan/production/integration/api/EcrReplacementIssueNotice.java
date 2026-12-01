package com.velan.production.integration.api;

import com.velan.production.integration.api.domain.EcrReplacementIssueStatus;
import java.time.Instant;
import java.util.Objects;

/**
 * Normalized ECR replacement material issue notice from RM ({@code ecr_material_pending}).
 * Matched against Production exceptions by {@code reportNumber}.
 */
public record EcrReplacementIssueNotice(
        String ecrId,
        String reportNumber,
        String scNumber,
        String component,
        int quantityAffected,
        EcrReplacementIssueStatus status,
        Instant issuedAt) {

    public EcrReplacementIssueNotice {
        if (reportNumber == null || reportNumber.isBlank()) {
            throw new IllegalArgumentException("reportNumber must not be blank");
        }
        if (scNumber == null || scNumber.isBlank()) {
            throw new IllegalArgumentException("scNumber must not be blank");
        }
        if (component == null || component.isBlank()) {
            throw new IllegalArgumentException("component must not be blank");
        }
        if (quantityAffected <= 0) {
            throw new IllegalArgumentException("quantityAffected must be positive");
        }
        Objects.requireNonNull(status, "status must not be null");
    }
}
