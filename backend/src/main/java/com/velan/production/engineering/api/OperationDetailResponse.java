package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.OperationKind;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OperationDetailResponse(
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
        List<OperationChecklistResponse> checklists,
        List<OperationParameterResponse> directParameters,
        List<OperationEffectiveParameterResponse> effectiveParameters,
        List<OperationMachineResponse> machines,
        List<OperationTemplateUsageResponse> usedByTemplates,
        Instant createdAt,
        Instant updatedAt,
        Integer targetDays,
        UUID operationFamilyId,
        String operationFamilyName) {
    public OperationDetailResponse(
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
            List<OperationChecklistResponse> checklists,
            List<OperationParameterResponse> directParameters,
            List<OperationEffectiveParameterResponse> effectiveParameters,
            List<OperationMachineResponse> machines,
            List<OperationTemplateUsageResponse> usedByTemplates,
            Instant createdAt,
            Instant updatedAt,
            Integer targetDays) {
        this(id, code, name, sectionId, sectionName, kind, active, usageCount, checklistCount,
                directParameterCount, effectiveParameterCount, machineCount, checklists, directParameters,
                effectiveParameters, machines, usedByTemplates, createdAt, updatedAt, targetDays, null, null);
    }

    public OperationDetailResponse(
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
            List<OperationChecklistResponse> checklists,
            List<OperationParameterResponse> directParameters,
            List<OperationEffectiveParameterResponse> effectiveParameters,
            List<OperationMachineResponse> machines,
            List<OperationTemplateUsageResponse> usedByTemplates,
            Instant createdAt,
            Instant updatedAt) {
        this(id, code, name, sectionId, sectionName, kind, active, usageCount, checklistCount,
                directParameterCount, effectiveParameterCount, machineCount, checklists, directParameters,
                effectiveParameters, machines, usedByTemplates, createdAt, updatedAt, null, null, null);
    }
}
