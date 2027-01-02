package com.velan.production.order.internal.application;

import com.velan.production.order.api.ScStageDtos.ScProductStageHistoryResponse;
import com.velan.production.order.api.ScStageDtos.ScStagePageResponse;
import com.velan.production.shared.error.NotFoundException;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only application service for the SC Stage tracker under 2. Intake &amp; Orders.
 */
@Service
public class ScStageService {

    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 100;

    private static final Set<String> VALID_STAGE_STATUSES = Set.of(
            "WAITING_RM",
            "DESIGN_PENDING",
            "WAITING",
            "ASSIGNED",
            "SCHEDULED",
            "TODAY",
            "IN_PROGRESS",
            "QC_PENDING",
            "QC_IN_PROGRESS",
            "QC_DONE",
            "QC_FAILED",
            "REJECTED_WAITING_RM",
            "REJECTED",
            "VENDOR_PENDING",
            "AT_VENDOR",
            "VENDOR_QC_PENDING",
            "VENDOR_QC_IN_PROGRESS",
            "COMPLETED",
            "PACKED",
            "DELIVERED",
            "CANCELLED",
            // Backwards-compatible aliases
            "AT_QC",
            "WAITING_HALL",
            "WAITING_MATERIAL",
            "DRAFT_INTAKE"
    );

    private static final Set<String> VALID_SC_STATUSES = Set.of(
            "ACTIVE",
            "DRAFT_INTAKE",
            "ARCHIVED",
            "CANCELLED"
    );

    private final ScStageRepository repository;

    public ScStageService(ScStageRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public ScStagePageResponse listStages(
            String query,
            String stageStatus,
            String scStatus,
            String stageName,
            Integer page,
            Integer size) {
        int safePage = page == null ? 0 : Math.max(0, page);
        int safeSize = size == null ? DEFAULT_PAGE_SIZE : Math.min(Math.max(1, size), MAX_PAGE_SIZE);

        String normalizedQuery = normalizeText(query);
        String normalizedStageStatus = normalizeFilter(stageStatus, VALID_STAGE_STATUSES);
        String normalizedScStatus = normalizeFilter(scStatus, VALID_SC_STATUSES);
        String normalizedStageName = normalizeText(stageName);

        return repository.findStages(
                normalizedQuery,
                normalizedStageStatus,
                normalizedScStatus,
                normalizedStageName,
                safePage,
                safeSize);
    }

    @Transactional(readOnly = true)
    public ScProductStageHistoryResponse getProductStageHistory(UUID scProductId) {
        Objects.requireNonNull(scProductId, "scProductId must not be null");
        ScProductStageHistoryResponse response = repository.findProductStageHistory(scProductId);
        if (response == null) {
            throw new NotFoundException("Size Card product line not found: " + scProductId);
        }
        return response;
    }

    /**
     * Formats the QC stage label for an operation, avoiding duplicate "QC QC" suffixes.
     */
    public static String formatQcLabel(String operationName, String operationKind) {
        if (operationName == null || operationName.isBlank()) {
            return "QC";
        }
        String trimmed = operationName.trim();
        if ("QC".equalsIgnoreCase(operationKind)
                || trimmed.toUpperCase(Locale.ROOT).endsWith(" QC")) {
            return trimmed;
        }
        return trimmed + " QC";
    }

    private static String normalizeText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String normalizeFilter(String value, Set<String> allowed) {
        if (value == null) {
            return null;
        }
        String upper = value.trim().toUpperCase(Locale.ROOT);
        if (upper.isEmpty() || "ALL".equals(upper)) {
            return null;
        }
        return allowed.contains(upper) ? upper : null;
    }
}
