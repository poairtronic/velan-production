package com.velan.production.quality.internal.application;

import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.SectionScope;
import com.velan.production.shared.security.SectionScopeResolver;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;
import org.springframework.security.access.AccessDeniedException;

final class QcExecutionSupport {

    static final Set<String> ALLOWED_PIECE_STATUSES = Set.of(
            "IN_PRODUCTION",
            "IN_PRODUCTION_REWORK",
            "IN_PRODUCTION_EXTRA_PROCESS");
    static final Set<String> SUPPORTED_OPERATION_KINDS = Set.of(
            "IN_HOUSE",
            "QC",
            "VENDOR");
    static final Set<String> ALLOWED_VENDOR_RETURN_STATUSES = Set.of(
            "RECEIVED",
            "PARTIAL");

    static final String STATUS_PENDING = "PENDING";
    static final String STATUS_READY = "READY";
    static final String STATUS_QC_PENDING = "QC_PENDING";
    static final String STATUS_QC_IN_PROGRESS = "QC_IN_PROGRESS";
    static final String STATUS_PASSED = "PASSED";
    static final String STATUS_FAILED = "FAILED";

    static final String EVENT_QC_CLAIM_RELEASED = "QC_CLAIM_RELEASED";
    static final String EVENT_VENDOR_RETURNED_FOR_QC = "VENDOR_RETURNED_FOR_QC";

    private QcExecutionSupport() {
    }

    static SectionScope resolveFailClosedScope(SectionScopeResolver resolver, AuthenticatedUser actor) {
        SectionScope scope = resolver.resolve(actor.userId(), actor.roles());
        if (!scope.allSections() && scope.sectionIds().isEmpty()) {
            throw new AccessDeniedException("User has no assigned sections for QC inspection");
        }
        return scope;
    }

    static void enforceSectionAccess(SectionScope scope, QcExecutionRepository.QcStepContextRow stepCtx) {
        if (!scope.allSections() && (stepCtx.sectionId() == null || !scope.sectionIds().contains(stepCtx.sectionId()))) {
            throw new AccessDeniedException("User does not have access to operation section " + stepCtx.sectionId());
        }
    }

    static void requireSupportedActiveStep(QcExecutionRepository.QcStepContextRow stepCtx) {
        if (!"ACTIVE".equals(stepCtx.scStatus())) {
            throw new BusinessRuleException("Size Card is not ACTIVE (status: " + stepCtx.scStatus() + ")");
        }
        if (stepCtx.operationKind() == null || !SUPPORTED_OPERATION_KINDS.contains(stepCtx.operationKind())) {
            throw new BusinessRuleException(
                    "Operation kind " + stepCtx.operationKind() + " is not supported for QC execution");
        }
    }

    static boolean isVendorTrackerReturned(String vendorDcStatus) {
        return vendorDcStatus != null && ALLOWED_VENDOR_RETURN_STATUSES.contains(vendorDcStatus);
    }

    static String label(QcExecutionRepository.QcPieceOperationRow row) {
        return row.serialNumber() != null ? row.serialNumber() + " (" + row.id() + ")" : row.id().toString();
    }

    static String holderLabel(QcExecutionRepository.QcPieceOperationRow row) {
        if (row.qcStartedByName() != null && !row.qcStartedByName().isBlank()) {
            return row.qcStartedByName() + " (" + row.qcStartedBy() + ")";
        }
        return Objects.toString(row.qcStartedBy(), "unknown");
    }

    static String primaryRole(AuthenticatedUser actor) {
        return actor.roles() != null && !actor.roles().isEmpty() ? actor.roles().getFirst() : null;
    }

    static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
