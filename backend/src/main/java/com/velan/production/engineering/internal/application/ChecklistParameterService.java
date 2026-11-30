package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.ChecklistParameterResponse;
import com.velan.production.engineering.internal.domain.ChecklistParameterRecord;
import com.velan.production.engineering.internal.domain.ChecklistParameterRepository;
import com.velan.production.engineering.internal.domain.ChecklistRepository;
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
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChecklistParameterService {

    private static final String LINK_ENTITY_TYPE = "CHECKLIST_PARAMETER";

    private final ChecklistRepository checklistRepository;
    private final ChecklistParameterRepository linkRepository;
    private final ParameterRepository parameterRepository;
    private final AuditService auditService;

    public ChecklistParameterService(
            ChecklistRepository checklistRepository,
            ChecklistParameterRepository linkRepository,
            ParameterRepository parameterRepository,
            AuditService auditService) {
        this.checklistRepository = checklistRepository;
        this.linkRepository = linkRepository;
        this.parameterRepository = parameterRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<ChecklistParameterResponse> list(UUID checklistId) {
        requireChecklist(checklistId);
        return linkRepository.findByChecklistId(checklistId).stream()
                .map(ChecklistService::toParameterResponse)
                .toList();
    }

    @Transactional
    public ChecklistParameterResponse addParameter(UUID checklistId, UUID parameterId) {
        requireChecklist(checklistId);
        ParameterRecord parameter = parameterRepository.findById(parameterId)
                .orElseThrow(() -> MasterDataErrors.notFound("Parameter", parameterId));
        if (!parameter.active()) {
            throw MasterDataErrors.businessRule("Cannot add inactive parameter to checklist: " + parameter.code());
        }
        if (linkRepository.existsByChecklistIdAndParameterId(checklistId, parameterId)) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Parameter is already linked to this checklist");
        }
        if (linkRepository.isParameterAlreadyEffectiveOnAnyOperationUsingChecklist(checklistId, parameterId)) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Parameter is already effective on an operation using this checklist");
        }
        int nextPos = linkRepository.maxPosition(checklistId) + 1;
        UUID linkId = UUID.randomUUID();
        ChecklistParameterRecord created;
        try {
            created = linkRepository.insert(linkId, checklistId, parameterId, nextPos);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Parameter is already linked to this checklist");
        }
        MasterDataAuditSupport.recordCreate(auditService, LINK_ENTITY_TYPE, linkId, linkAuditState(created));
        return ChecklistService.toParameterResponse(created);
    }

    @Transactional
    public void removeParameter(UUID checklistId, UUID parameterId) {
        requireChecklist(checklistId);
        ChecklistParameterRecord existing = linkRepository
                .findByChecklistIdAndParameterId(checklistId, parameterId)
                .orElseThrow(() -> MasterDataErrors.notFound("ChecklistParameter", parameterId));
        linkRepository.deleteAndCompact(checklistId, parameterId);
        auditService.record(AuditEvent.of(
                AuditAction.DELETE,
                LINK_ENTITY_TYPE,
                existing.id().toString(),
                null,
                linkAuditState(existing),
                null,
                null));
    }

    @Transactional
    public List<ChecklistParameterResponse> reorder(UUID checklistId, List<UUID> orderedParameterIds) {
        requireChecklist(checklistId);
        List<ChecklistParameterRecord> existing = linkRepository.findByChecklistId(checklistId);
        if (existing.isEmpty()) {
            throw MasterDataErrors.businessRule("Checklist has no parameters to reorder");
        }
        Set<UUID> existingIds = new HashSet<>();
        for (ChecklistParameterRecord item : existing) {
            existingIds.add(item.parameterId());
        }
        Set<UUID> requestedIds = new HashSet<>(orderedParameterIds);
        if (orderedParameterIds.size() != existingIds.size() || !requestedIds.equals(existingIds)) {
            throw MasterDataErrors.businessRule(
                    "parameterIds must contain every parameter of the checklist exactly once");
        }

        List<UUID> beforeOrder = existing.stream().map(item -> item.parameterId()).toList();
        linkRepository.reorder(checklistId, orderedParameterIds);
        MasterDataAuditSupport.recordUpdate(
                auditService,
                "CHECKLIST",
                checklistId,
                Map.of("parameterOrder", beforeOrder),
                Map.of("parameterOrder", orderedParameterIds));

        return linkRepository.findByChecklistId(checklistId).stream()
                .map(ChecklistService::toParameterResponse)
                .toList();
    }

    private void requireChecklist(UUID checklistId) {
        checklistRepository.findById(checklistId)
                .orElseThrow(() -> MasterDataErrors.notFound("Checklist", checklistId));
    }

    private static Map<String, Object> linkAuditState(ChecklistParameterRecord record) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("checklistId", record.checklistId().toString());
        state.put("parameterId", record.parameterId().toString());
        state.put("position", record.position());
        return state;
    }
}
