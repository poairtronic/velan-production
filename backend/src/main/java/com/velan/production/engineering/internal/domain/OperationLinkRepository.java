package com.velan.production.engineering.internal.domain;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface OperationLinkRepository {

    // Checklists
    List<OperationChecklistRecord> findChecklists(UUID operationId);

    Optional<OperationChecklistRecord> findChecklistLink(UUID operationId, UUID checklistId);

    int maxChecklistPosition(UUID operationId);

    OperationChecklistRecord insertChecklist(UUID id, UUID operationId, UUID checklistId, int position);

    void deleteChecklistAndCompact(UUID operationId, UUID checklistId);

    void reorderChecklists(UUID operationId, List<UUID> orderedChecklistIds);

    // Direct Parameters
    List<OperationParameterRecord> findParameters(UUID operationId);

    Optional<OperationParameterRecord> findParameterLink(UUID operationId, UUID parameterId);

    int maxParameterPosition(UUID operationId);

    OperationParameterRecord insertParameter(UUID id, UUID operationId, UUID parameterId, int position);

    void deleteParameterAndCompact(UUID operationId, UUID parameterId);

    void reorderParameters(UUID operationId, List<UUID> orderedParameterIds);

    // Effective parameter helpers
    Set<UUID> findEffectiveParameterIds(UUID operationId);

    // Machines
    List<OperationMachineRecord> findMachines(UUID operationId);

    Optional<OperationMachineRecord> findMachineLink(UUID operationId, UUID machineId);

    Optional<MachineSummary> findMachineSummary(UUID machineId);

    OperationMachineRecord insertMachine(UUID id, UUID operationId, UUID machineId);

    void deleteMachine(UUID operationId, UUID machineId);

    record MachineSummary(UUID id, UUID sectionId, boolean active) {
    }
}
