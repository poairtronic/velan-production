package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.OperationChecklistResponse;
import com.velan.production.engineering.api.OperationMachineResponse;
import com.velan.production.engineering.api.OperationParameterResponse;
import com.velan.production.engineering.internal.domain.ChecklistParameterRecord;
import com.velan.production.engineering.internal.domain.ChecklistParameterRepository;
import com.velan.production.engineering.internal.domain.ChecklistRecord;
import com.velan.production.engineering.internal.domain.ChecklistRepository;
import com.velan.production.engineering.internal.domain.OperationChecklistRecord;
import com.velan.production.engineering.internal.domain.OperationKind;
import com.velan.production.engineering.internal.domain.OperationLinkRepository;
import com.velan.production.engineering.internal.domain.OperationMachineRecord;
import com.velan.production.engineering.internal.domain.OperationParameterRecord;
import com.velan.production.engineering.internal.domain.OperationRecord;
import com.velan.production.engineering.internal.domain.OperationRepository;
import com.velan.production.engineering.internal.domain.ParameterRecord;
import com.velan.production.engineering.internal.domain.ParameterRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.audit.MasterDataAuditSupport;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperationLinkService {

    private final OperationRepository operationRepository;
    private final OperationLinkRepository linkRepository;
    private final ChecklistRepository checklistRepository;
    private final ChecklistParameterRepository checklistParameterRepository;
    private final ParameterRepository parameterRepository;
    private final AuditService auditService;

    public OperationLinkService(
            OperationRepository operationRepository,
            OperationLinkRepository linkRepository,
            ChecklistRepository checklistRepository,
            ChecklistParameterRepository checklistParameterRepository,
            ParameterRepository parameterRepository,
            AuditService auditService) {
        this.operationRepository = operationRepository;
        this.linkRepository = linkRepository;
        this.checklistRepository = checklistRepository;
        this.checklistParameterRepository = checklistParameterRepository;
        this.parameterRepository = parameterRepository;
        this.auditService = auditService;
    }

    // --- Checklists ---

    @Transactional(readOnly = true)
    public List<OperationChecklistResponse> listChecklists(UUID operationId) {
        requireOperation(operationId);
        return linkRepository.findChecklists(operationId).stream()
                .map(OperationService::toChecklistResponse)
                .toList();
    }

    @Transactional
    public OperationChecklistResponse addChecklist(UUID operationId, UUID checklistId) {
        requireOperation(operationId);
        ChecklistRecord checklist = checklistRepository.findById(checklistId)
                .orElseThrow(() -> MasterDataErrors.notFound("Checklist", checklistId));
        if (!checklist.active()) {
            throw MasterDataErrors.businessRule("Cannot link inactive checklist: " + checklist.code());
        }
        if (checklist.parameterCount() == 0) {
            throw MasterDataErrors.businessRule("Cannot link empty checklist (parameterCount = 0): " + checklist.code());
        }
        if (linkRepository.findChecklistLink(operationId, checklistId).isPresent()) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Checklist is already linked to this operation");
        }

        Set<UUID> effectiveParamIds = linkRepository.findEffectiveParameterIds(operationId);
        List<ChecklistParameterRecord> checklistParams = checklistParameterRepository.findByChecklistId(checklistId);
        for (ChecklistParameterRecord cp : checklistParams) {
            if (effectiveParamIds.contains(cp.parameterId())) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Checklist contains parameter already effective on this operation: " + cp.code());
            }
        }

        int nextPos = linkRepository.maxChecklistPosition(operationId) + 1;
        UUID linkId = UUID.randomUUID();
        OperationChecklistRecord created;
        try {
            created = linkRepository.insertChecklist(linkId, operationId, checklistId, nextPos);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Checklist is already linked to this operation");
        }
        MasterDataAuditSupport.recordCreate(
                auditService, "OPERATION_CHECKLIST", linkId,
                Map.of("operationId", operationId.toString(), "checklistId", checklistId.toString(), "position", created.position()));
        return OperationService.toChecklistResponse(created);
    }

    @Transactional
    public void removeChecklist(UUID operationId, UUID checklistId) {
        requireOperation(operationId);
        OperationChecklistRecord existing = linkRepository.findChecklistLink(operationId, checklistId)
                .orElseThrow(() -> MasterDataErrors.notFound("OperationChecklist", checklistId));
        linkRepository.deleteChecklistAndCompact(operationId, checklistId);
        auditService.record(AuditEvent.of(
                AuditAction.DELETE,
                "OPERATION_CHECKLIST",
                existing.id().toString(),
                null,
                Map.of("operationId", operationId.toString(), "checklistId", checklistId.toString(), "position", existing.position()),
                null,
                null));
    }

    @Transactional
    public List<OperationChecklistResponse> reorderChecklists(UUID operationId, List<UUID> orderedChecklistIds) {
        requireOperation(operationId);
        List<OperationChecklistRecord> existing = linkRepository.findChecklists(operationId);
        if (existing.isEmpty()) {
            throw MasterDataErrors.businessRule("Operation has no checklists to reorder");
        }
        Set<UUID> existingIds = new HashSet<>();
        for (OperationChecklistRecord item : existing) {
            existingIds.add(item.checklistId());
        }
        if (orderedChecklistIds.size() != existingIds.size() || !new HashSet<>(orderedChecklistIds).equals(existingIds)) {
            throw MasterDataErrors.businessRule("checklistIds must contain every checklist of the operation exactly once");
        }
        List<UUID> beforeOrder = existing.stream().map(item -> item.checklistId()).toList();
        linkRepository.reorderChecklists(operationId, orderedChecklistIds);
        MasterDataAuditSupport.recordUpdate(
                auditService, "OPERATION", operationId,
                Map.of("checklistOrder", beforeOrder),
                Map.of("checklistOrder", orderedChecklistIds));
        return linkRepository.findChecklists(operationId).stream()
                .map(OperationService::toChecklistResponse)
                .toList();
    }

    // --- Direct Parameters ---

    @Transactional(readOnly = true)
    public List<OperationParameterResponse> listParameters(UUID operationId) {
        requireOperation(operationId);
        return linkRepository.findParameters(operationId).stream()
                .map(OperationService::toParameterResponse)
                .toList();
    }

    @Transactional
    public OperationParameterResponse addParameter(UUID operationId, UUID parameterId) {
        requireOperation(operationId);
        ParameterRecord parameter = parameterRepository.findById(parameterId)
                .orElseThrow(() -> MasterDataErrors.notFound("Parameter", parameterId));
        if (!parameter.active()) {
            throw MasterDataErrors.businessRule("Cannot link inactive parameter: " + parameter.code());
        }
        if (linkRepository.findEffectiveParameterIds(operationId).contains(parameterId)) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Parameter is already effective on this operation: " + parameter.code());
        }
        int nextPos = linkRepository.maxParameterPosition(operationId) + 1;
        UUID linkId = UUID.randomUUID();
        OperationParameterRecord created;
        try {
            created = linkRepository.insertParameter(linkId, operationId, parameterId, nextPos);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Parameter is already linked to this operation");
        }
        MasterDataAuditSupport.recordCreate(
                auditService, "OPERATION_PARAMETER", linkId,
                Map.of("operationId", operationId.toString(), "parameterId", parameterId.toString(), "position", created.position()));
        return OperationService.toParameterResponse(created);
    }

    @Transactional
    public void removeParameter(UUID operationId, UUID parameterId) {
        requireOperation(operationId);
        OperationParameterRecord existing = linkRepository.findParameterLink(operationId, parameterId)
                .orElseThrow(() -> MasterDataErrors.notFound("OperationParameter", parameterId));
        linkRepository.deleteParameterAndCompact(operationId, parameterId);
        auditService.record(AuditEvent.of(
                AuditAction.DELETE,
                "OPERATION_PARAMETER",
                existing.id().toString(),
                null,
                Map.of("operationId", operationId.toString(), "parameterId", parameterId.toString(), "position", existing.position()),
                null,
                null));
    }

    @Transactional
    public List<OperationParameterResponse> reorderParameters(UUID operationId, List<UUID> orderedParameterIds) {
        requireOperation(operationId);
        List<OperationParameterRecord> existing = linkRepository.findParameters(operationId);
        if (existing.isEmpty()) {
            throw MasterDataErrors.businessRule("Operation has no direct parameters to reorder");
        }
        Set<UUID> existingIds = new HashSet<>();
        for (OperationParameterRecord item : existing) {
            existingIds.add(item.parameterId());
        }
        if (orderedParameterIds.size() != existingIds.size() || !new HashSet<>(orderedParameterIds).equals(existingIds)) {
            throw MasterDataErrors.businessRule("parameterIds must contain every direct parameter of the operation exactly once");
        }
        List<UUID> beforeOrder = existing.stream().map(item -> item.parameterId()).toList();
        linkRepository.reorderParameters(operationId, orderedParameterIds);
        MasterDataAuditSupport.recordUpdate(
                auditService, "OPERATION", operationId,
                Map.of("parameterOrder", beforeOrder),
                Map.of("parameterOrder", orderedParameterIds));
        return linkRepository.findParameters(operationId).stream()
                .map(OperationService::toParameterResponse)
                .toList();
    }

    // --- Machines ---

    @Transactional(readOnly = true)
    public List<OperationMachineResponse> listMachines(UUID operationId) {
        requireOperation(operationId);
        return linkRepository.findMachines(operationId).stream()
                .map(OperationService::toMachineResponse)
                .toList();
    }

    @Transactional
    public OperationMachineResponse addMachine(UUID operationId, UUID machineId) {
        OperationRecord operation = requireOperation(operationId);
        if (operation.kind() == OperationKind.VENDOR) {
            throw MasterDataErrors.businessRule("VENDOR operations cannot have machines linked");
        }
        OperationLinkRepository.MachineSummary machine = linkRepository.findMachineSummary(machineId)
                .orElseThrow(() -> MasterDataErrors.notFound("Machine", machineId));
        if (!machine.active()) {
            throw MasterDataErrors.businessRule("Cannot link inactive machine: " + machineId);
        }
        if (!Objects.equals(machine.sectionId(), operation.sectionId())) {
            throw MasterDataErrors.businessRule(
                    "Machine must belong to the operation's own section");
        }
        if (linkRepository.findMachineLink(operationId, machineId).isPresent()) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Machine is already linked to this operation");
        }
        UUID linkId = UUID.randomUUID();
        OperationMachineRecord created;
        try {
            created = linkRepository.insertMachine(linkId, operationId, machineId);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Machine is already linked to this operation");
        }
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("operationId", operationId.toString());
        state.put("machineId", machineId.toString());
        MasterDataAuditSupport.recordCreate(auditService, "OPERATION_MACHINE", linkId, state);
        return OperationService.toMachineResponse(created);
    }

    @Transactional
    public void removeMachine(UUID operationId, UUID machineId) {
        requireOperation(operationId);
        OperationMachineRecord existing = linkRepository.findMachineLink(operationId, machineId)
                .orElseThrow(() -> MasterDataErrors.notFound("OperationMachine", machineId));
        linkRepository.deleteMachine(operationId, machineId);
        auditService.record(AuditEvent.of(
                AuditAction.DELETE,
                "OPERATION_MACHINE",
                existing.id().toString(),
                null,
                Map.of("operationId", operationId.toString(), "machineId", machineId.toString()),
                null,
                null));
    }

    private OperationRecord requireOperation(UUID operationId) {
        return operationRepository.findById(operationId)
                .orElseThrow(() -> MasterDataErrors.notFound("Operation", operationId));
    }
}
