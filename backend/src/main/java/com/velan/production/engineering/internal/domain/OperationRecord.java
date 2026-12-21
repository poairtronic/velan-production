package com.velan.production.engineering.internal.domain;

import java.time.Instant;
import java.util.UUID;

public record OperationRecord(
        UUID id,
        String code,
        String name,
        UUID sectionId,
        String sectionName,
        OperationKind kind,
        boolean active,
        long usageCount,
        long checklistCount,
        long directParameterCount,
        long effectiveParameterCount,
        long machineCount,
        Instant createdAt,
        Instant updatedAt,
        Integer targetDays,
        UUID operationFamilyId,
        String operationFamilyName) {
    public OperationRecord(
            UUID id,
            String code,
            String name,
            UUID sectionId,
            String sectionName,
            OperationKind kind,
            boolean active,
            long usageCount,
            long checklistCount,
            long directParameterCount,
            long effectiveParameterCount,
            long machineCount,
            Instant createdAt,
            Instant updatedAt,
            Integer targetDays) {
        this(id, code, name, sectionId, sectionName, kind, active, usageCount, checklistCount,
                directParameterCount, effectiveParameterCount, machineCount, createdAt, updatedAt, targetDays,
                null, null);
    }

    public OperationRecord(
            UUID id,
            String code,
            String name,
            UUID sectionId,
            String sectionName,
            OperationKind kind,
            boolean active,
            long usageCount,
            long checklistCount,
            long directParameterCount,
            long effectiveParameterCount,
            long machineCount,
            Instant createdAt,
            Instant updatedAt) {
        this(id, code, name, sectionId, sectionName, kind, active, usageCount, checklistCount,
                directParameterCount, effectiveParameterCount, machineCount, createdAt, updatedAt, null,
                null, null);
    }
}
