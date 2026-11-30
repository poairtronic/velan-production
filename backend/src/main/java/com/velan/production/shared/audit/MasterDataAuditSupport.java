package com.velan.production.shared.audit;

import java.util.Map;
import java.util.UUID;

/**
 * Standard audit event helpers for master-data create, update, and status-change operations.
 */
public final class MasterDataAuditSupport {

    private MasterDataAuditSupport() {
    }

    public static void recordCreate(AuditService auditService, String entityType, UUID id, Map<String, Object> newState) {
        AuditDiff.DiffResult diff = AuditDiff.of(null, newState);
        auditService.record(AuditEvent.of(
                AuditAction.CREATE,
                entityType,
                id.toString(),
                null,
                diff.oldValue(),
                diff.newValue(),
                null));
    }

    public static void recordUpdate(
            AuditService auditService,
            String entityType,
            UUID id,
            Map<String, Object> oldState,
            Map<String, Object> newState) {
        AuditDiff.DiffResult diff = AuditDiff.of(oldState, newState);
        if (!diff.newValue().isEmpty()) {
            auditService.record(AuditEvent.of(
                    AuditAction.UPDATE,
                    entityType,
                    id.toString(),
                    null,
                    diff.oldValue(),
                    diff.newValue(),
                    null));
        }
    }

    public static void recordStatusChange(
            AuditService auditService,
            String entityType,
            UUID id,
            Map<String, Object> oldState,
            Map<String, Object> newState,
            String reason) {
        AuditDiff.DiffResult diff = AuditDiff.of(oldState, newState);
        auditService.record(AuditEvent.of(
                AuditAction.STATUS_CHANGE,
                entityType,
                id.toString(),
                null,
                diff.oldValue(),
                diff.newValue(),
                reason));
    }
}
