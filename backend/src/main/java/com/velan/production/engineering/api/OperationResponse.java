package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.OperationKind;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OperationResponse(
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
        List<OperationTemplateUsageResponse> flaggedActiveTemplates,
        Integer targetDays,
        UUID operationFamilyId,
        String operationFamilyName) {

    public OperationResponse(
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
            List<OperationTemplateUsageResponse> flaggedActiveTemplates,
            Integer targetDays) {
        this(
                id, code, name, sectionId, sectionName, kind, active,
                usageCount, checklistCount, directParameterCount, effectiveParameterCount, machineCount,
                createdAt, updatedAt, flaggedActiveTemplates, targetDays, null, null);
    }

    public OperationResponse(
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
        this(
                id, code, name, sectionId, sectionName, kind, active,
                usageCount, checklistCount, directParameterCount, effectiveParameterCount, machineCount,
                createdAt, updatedAt, List.of(), null, null, null);
    }

    public OperationResponse(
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
            List<OperationTemplateUsageResponse> flaggedActiveTemplates) {
        this(
                id, code, name, sectionId, sectionName, kind, active,
                usageCount, checklistCount, directParameterCount, effectiveParameterCount, machineCount,
                createdAt, updatedAt, flaggedActiveTemplates, null, null, null);
    }
}
