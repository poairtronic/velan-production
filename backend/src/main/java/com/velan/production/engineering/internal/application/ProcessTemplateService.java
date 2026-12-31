package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.ProcessTemplateCloneRequest;
import com.velan.production.engineering.api.ProcessTemplateCreateRequest;
import com.velan.production.engineering.api.ProcessTemplateDetailResponse;
import com.velan.production.engineering.api.ProcessTemplateResponse;
import com.velan.production.engineering.api.ProcessTemplateStepAddRequest;
import com.velan.production.engineering.api.ProcessTemplateStepReplaceOperationRequest;
import com.velan.production.engineering.api.ProcessTemplateStepResponse;
import com.velan.production.engineering.api.ProcessTemplateStepsReorderRequest;
import com.velan.production.engineering.api.ProcessTemplateStepsReplaceRequest;
import com.velan.production.engineering.api.ProcessTemplateUpdateRequest;
import com.velan.production.engineering.api.ProcessTemplateVersionRequest;
import com.velan.production.engineering.api.ProductTemplateSnapshotService;
import com.velan.production.engineering.api.TemplateSelectionService;
import com.velan.production.engineering.api.TemplateStartabilityResponse;
import com.velan.production.engineering.api.TemplateUsageResponse;
import com.velan.production.engineering.internal.domain.OperationValidationInfo;
import com.velan.production.engineering.internal.domain.ProcessTemplate;
import com.velan.production.engineering.internal.domain.ProcessTemplateRepository;
import com.velan.production.engineering.internal.domain.ProcessTemplateStatus;
import com.velan.production.engineering.internal.domain.ProcessTemplateStep;
import com.velan.production.engineering.internal.domain.ProcessTemplateStepViewRecord;
import com.velan.production.engineering.internal.domain.ProcessTemplateSummaryRecord;
import com.velan.production.engineering.internal.domain.TemplateUsageItemRecord;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.audit.MasterDataAuditSupport;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProcessTemplateService implements TemplateSelectionService, ProductTemplateSnapshotService {

    private static final String ENTITY_TYPE = "PROCESS_TEMPLATE";
    private static final Set<String> ALLOWED_SORT_FIELDS =
            Set.of("code", "name", "status", "createdAt", "updatedAt");

    private final ProcessTemplateRepository repository;
    private final AuditService auditService;
    private final Clock utcClock;

    public ProcessTemplateService(
            ProcessTemplateRepository repository,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider) {
        this.repository = repository;
        this.auditService = auditService;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<ProcessTemplateResponse> list(
            Integer page,
            Integer size,
            String sort,
            ProcessTemplateStatus status,
            Boolean active,
            Boolean needsAttention,
            String q) {
        PageQuery pageQuery = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        PageQuery.PageResult<ProcessTemplateSummaryRecord> result =
                repository.findPage(pageQuery, status, active, needsAttention, q);
        return new PageQuery.PageResult<>(
                result.items().stream().map(ProcessTemplateService::toResponse).toList(),
                result.page(),
                result.size(),
                result.totalElements(),
                result.totalPages());
    }

    @Transactional(readOnly = true)
    public ProcessTemplateDetailResponse getById(UUID id) {
        ProcessTemplateSummaryRecord summary = requireSummary(id);
        List<ProcessTemplateStepViewRecord> steps = repository.findStepsByTemplateId(id);
        return toDetailResponse(summary, steps);
    }

    @Transactional
    public ProcessTemplateDetailResponse create(ProcessTemplateCreateRequest request) {
        String code = request.code().trim();
        String name = request.name().trim();
        if (repository.existsByCodeIgnoreCase(code, null)) {
            throw MasterDataErrors.duplicateCode("ProcessTemplate", code);
        }
        if (repository.existsByNameIgnoreCase(name, null)) {
            throw MasterDataErrors.duplicateName("ProcessTemplate", name);
        }

        List<UUID> operationIds = request.operationIds() == null ? List.of() : request.operationIds();
        validateOperationsForSteps(operationIds);

        Instant now = utcClock.instant();
        UUID id = UUID.randomUUID();
        ProcessTemplate draft = ProcessTemplate.createDraft(id, code, name, request.description(), now);
        List<ProcessTemplateStep> steps = buildSteps(id, operationIds);

        try {
            repository.insertTemplate(draft);
        } catch (DuplicateKeyException ex) {
            throw resolveDuplicateConflict(ex, code, name);
        }
        if (!steps.isEmpty()) {
            repository.replaceAllSteps(id, steps);
        }

        List<ProcessTemplateStepViewRecord> savedSteps = repository.findStepsByTemplateId(id);
        MasterDataAuditSupport.recordCreate(
                auditService, ENTITY_TYPE, id, auditState(draft, savedSteps));

        return toDetailResponse(requireSummary(id), savedSteps);
    }

    @Transactional
    public ProcessTemplateDetailResponse update(UUID id, ProcessTemplateUpdateRequest request) {
        ProcessTemplateSummaryRecord currentSummary = requireSummary(id);
        ProcessTemplate current = currentSummary.toDomain();
        assertMatchingVersion(id, current.version(), request.version());

        String newName = request.name().trim();
        if (repository.existsByNameIgnoreCase(newName, id)) {
            throw MasterDataErrors.duplicateName("ProcessTemplate", newName);
        }

        List<ProcessTemplateStepViewRecord> oldSteps = repository.findStepsByTemplateId(id);
        List<UUID> requestedOpIds = request.operationIds();
        if (requestedOpIds != null) {
            assertNoInProgressProductsForPlainStepEdit(id);
            if (current.status() == ProcessTemplateStatus.ACTIVE && requestedOpIds.isEmpty()) {
                throw MasterDataErrors.businessRule("An ACTIVE process template must have at least one step");
            }
            validateOperationsForSteps(requestedOpIds);
        }

        Instant now = utcClock.instant();
        ProcessTemplate updated = current.updateMetadata(newName, request.description(), now);
        try {
            if (!repository.updateTemplateWithVersion(updated, current.version())) {
                throw MasterDataErrors.staleVersion("ProcessTemplate", id);
            }
        } catch (DuplicateKeyException ex) {
            throw MasterDataErrors.duplicateName("ProcessTemplate", newName);
        }

        if (requestedOpIds != null) {
            repository.replaceAllSteps(id, buildSteps(id, requestedOpIds));
        }

        List<ProcessTemplateStepViewRecord> newSteps = repository.findStepsByTemplateId(id);
        MasterDataAuditSupport.recordUpdate(
                auditService,
                ENTITY_TYPE,
                id,
                auditState(current, oldSteps),
                auditState(updated, newSteps));

        return toDetailResponse(requireSummary(id), newSteps);
    }

    @Transactional
    public ProcessTemplateDetailResponse activate(UUID id, ProcessTemplateVersionRequest request) {
        ProcessTemplateSummaryRecord currentSummary = requireSummary(id);
        ProcessTemplate current = currentSummary.toDomain();
        assertMatchingVersion(id, current.version(), request.version());

        List<ProcessTemplateStepViewRecord> steps = repository.findStepsByTemplateId(id);
        Set<UUID> opIds = steps.stream().map(s -> s.operationId()).collect(Collectors.toSet());
        Map<UUID, OperationValidationInfo> opInfos = repository.findOperationValidationInfos(opIds);
        validateTemplateOperations(steps, opInfos, "activate");
        boolean allValid = true;

        Instant now = utcClock.instant();
        ProcessTemplate activated = current.activate(steps.size(), allValid, now);
        if (!repository.updateTemplateWithVersion(activated, current.version())) {
            throw MasterDataErrors.staleVersion("ProcessTemplate", id);
        }

        MasterDataAuditSupport.recordStatusChange(
                auditService,
                ENTITY_TYPE,
                id,
                auditState(current, steps),
                auditState(activated, steps),
                null);

        return toDetailResponse(requireSummary(id), steps);
    }

    @Transactional
    public ProcessTemplateDetailResponse deactivate(UUID id, ProcessTemplateVersionRequest request) {
        ProcessTemplateSummaryRecord currentSummary = requireSummary(id);
        ProcessTemplate current = currentSummary.toDomain();
        assertMatchingVersion(id, current.version(), request.version());

        List<ProcessTemplateStepViewRecord> steps = repository.findStepsByTemplateId(id);
        Instant now = utcClock.instant();
        ProcessTemplate deactivated = current.deactivate(now);
        if (!repository.updateTemplateWithVersion(deactivated, current.version())) {
            throw MasterDataErrors.staleVersion("ProcessTemplate", id);
        }

        MasterDataAuditSupport.recordStatusChange(
                auditService,
                ENTITY_TYPE,
                id,
                auditState(current, steps),
                auditState(deactivated, steps),
                null);

        return toDetailResponse(requireSummary(id), steps);
    }

    @Transactional
    public ProcessTemplateDetailResponse reactivate(UUID id, ProcessTemplateVersionRequest request) {
        ProcessTemplateSummaryRecord currentSummary = requireSummary(id);
        ProcessTemplate current = currentSummary.toDomain();
        assertMatchingVersion(id, current.version(), request.version());

        List<ProcessTemplateStepViewRecord> steps = repository.findStepsByTemplateId(id);
        Set<UUID> opIds = steps.stream().map(s -> s.operationId())
                .collect(Collectors.toSet());
        Map<UUID, OperationValidationInfo> opInfos = repository.findOperationValidationInfos(opIds);
        validateTemplateOperations(steps, opInfos, "reactivate");
        boolean allValid = true;

        Instant now = utcClock.instant();
        ProcessTemplate reactivated = current.reactivate(steps.size(), allValid, now);
        if (!repository.updateTemplateWithVersion(reactivated, current.version())) {
            throw MasterDataErrors.staleVersion("ProcessTemplate", id);
        }

        MasterDataAuditSupport.recordStatusChange(
                auditService,
                ENTITY_TYPE,
                id,
                auditState(current, steps),
                auditState(reactivated, steps),
                null);

        return toDetailResponse(requireSummary(id), steps);
    }

    private static void validateTemplateOperations(
            List<ProcessTemplateStepViewRecord> steps,
            Map<UUID, OperationValidationInfo> opInfos,
            String action) {
        List<String> inactiveOps = new ArrayList<>();
        List<String> missingParamOps = new ArrayList<>();
        Set<UUID> seen = new java.util.LinkedHashSet<>();
        for (ProcessTemplateStepViewRecord s : steps) {
            if (!seen.add(s.operationId())) {
                continue;
            }
            OperationValidationInfo info = opInfos.get(s.operationId());
            String label = s.operationCode() != null && !s.operationCode().isBlank()
                    ? s.operationCode()
                    : s.operationName();
            if (info == null || !info.active()) {
                inactiveOps.add(label);
            } else if (info.effectiveParameterCount() <= 0) {
                missingParamOps.add(label);
            }
        }
        if (!inactiveOps.isEmpty()) {
            throw MasterDataErrors.businessRule(
                    "Cannot " + action + " a process template that references inactive operations: "
                            + String.join(", ", inactiveOps));
        }
        if (!missingParamOps.isEmpty()) {
            throw MasterDataErrors.businessRule(
                    "Cannot " + action + " a process template because these operations have no parameters or checklists: "
                            + String.join(", ", missingParamOps));
        }
    }

    @Transactional
    public ProcessTemplateDetailResponse cloneTemplate(UUID sourceId, ProcessTemplateCloneRequest request) {
        ProcessTemplateSummaryRecord sourceSummary = requireSummary(sourceId);
        ProcessTemplate source = sourceSummary.toDomain();

        String newName = request.name().trim();
        if (repository.existsByNameIgnoreCase(newName, null)) {
            throw MasterDataErrors.duplicateName("ProcessTemplate", newName);
        }
        String newCode = (request.code() != null && !request.code().isBlank())
                ? request.code().trim()
                : generateUniqueCloneCode(source.code());
        if (repository.existsByCodeIgnoreCase(newCode, null)) {
            throw MasterDataErrors.duplicateCode("ProcessTemplate", newCode);
        }

        List<ProcessTemplateStepViewRecord> sourceSteps = repository.findStepsByTemplateId(sourceId);
        Instant now = utcClock.instant();
        UUID cloneId = UUID.randomUUID();
        ProcessTemplate cloned = source.cloneAsDraft(cloneId, newCode, newName, request.description(), now);
        List<ProcessTemplateStep> clonedSteps = new ArrayList<>(sourceSteps.size());
        for (ProcessTemplateStepViewRecord s : sourceSteps) {
            clonedSteps.add(ProcessTemplateStep.ofOperation(
                    UUID.randomUUID(), cloneId, s.position(), s.operationId()));
        }

        try {
            repository.insertTemplate(cloned);
        } catch (DuplicateKeyException ex) {
            throw resolveDuplicateConflict(ex, newCode, newName);
        }
        if (!clonedSteps.isEmpty()) {
            repository.replaceAllSteps(cloneId, clonedSteps);
        }

        List<ProcessTemplateStepViewRecord> savedSteps = repository.findStepsByTemplateId(cloneId);
        Map<String, Object> auditPayload = new LinkedHashMap<>(auditState(cloned, savedSteps));
        auditPayload.put("clonedFromTemplateId", sourceId.toString());
        MasterDataAuditSupport.recordCreate(auditService, ENTITY_TYPE, cloneId, auditPayload);

        return toDetailResponse(requireSummary(cloneId), savedSteps);
    }

    @Override
    @Transactional(readOnly = true)
    public TemplateStartabilityResponse checkStartability(UUID templateId) {
        ProcessTemplateSummaryRecord summary = requireSummary(templateId);
        List<ProcessTemplateStepViewRecord> steps = repository.findStepsByTemplateId(templateId);

        List<String> reasons = new ArrayList<>();
        if (summary.status() != ProcessTemplateStatus.ACTIVE) {
            reasons.add("Template status is " + summary.status() + "; only ACTIVE templates can start a Size Card");
        }
        if (steps.isEmpty()) {
            reasons.add("Template has zero steps");
        }
        List<String> inactiveOps = steps.stream()
                .filter(s -> !s.operationActive())
                .map(s -> s.operationCode())
                .distinct()
                .toList();
        if (!inactiveOps.isEmpty()) {
            reasons.add("Template references inactive operations: " + String.join(", ", inactiveOps));
        }

        return new TemplateStartabilityResponse(
                summary.id(),
                summary.status(),
                reasons.isEmpty(),
                summary.needsAttention(),
                steps.size(),
                reasons);
    }

    @Transactional(readOnly = true)
    public TemplateUsageResponse getUsage(UUID templateId, Integer page, Integer size) {
        ProcessTemplateSummaryRecord summary = requireSummary(templateId);
        PageQuery pq = MasterDataQuerySupport.buildPageQuery(page, size, null, Set.of("scNumber"));
        PageQuery.PageResult<TemplateUsageItemRecord> usagePage = repository.findUsagePage(templateId, pq);
        Map<String, Long> countsByStatus = repository.findUsageCountsByScStatus(templateId);

        PageQuery.PageResult<TemplateUsageResponse.Item> mappedPage = new PageQuery.PageResult<>(
                usagePage.items().stream().map(u -> new TemplateUsageResponse.Item(
                        u.scId(), u.scNumber(), u.scStatus(), u.scProductId(),
                        u.productId(), u.productName(), u.quantity())).toList(),
                usagePage.page(),
                usagePage.size(),
                usagePage.totalElements(),
                usagePage.totalPages());

        return new TemplateUsageResponse(templateId, summary.usageCount(), countsByStatus, mappedPage);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SelectableTemplateSummary> listSelectableTemplates() {
        List<ProcessTemplateSummaryRecord> templates = repository.findSelectableTemplates();
        if (templates.isEmpty()) {
            return List.of();
        }
        Set<UUID> ids = templates.stream().map(t -> t.id())
                .collect(Collectors.toSet());
        Map<UUID, List<ProcessTemplateStepViewRecord>> stepsByTpl = repository.findStepsByTemplateIds(ids);

        List<SelectableTemplateSummary> result = new ArrayList<>(templates.size());
        for (ProcessTemplateSummaryRecord t : templates) {
            List<ProcessTemplateStepResponse> stepResponses = stepsByTpl.getOrDefault(t.id(), List.of())
                    .stream()
                    .map(ProcessTemplateService::toStepResponse)
                    .toList();
            result.add(new SelectableTemplateSummary(
                    t.id(), t.code(), t.name(), t.description(), t.stepCount(), stepResponses));
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<FrozenTemplateStep> getStepsToFreezeForProduct(UUID templateId) {
        TemplateStartabilityResponse startability = checkStartability(templateId);
        if (!startability.startable()) {
            throw MasterDataErrors.businessRule(
                    "Template cannot be used for product/Size Card start: "
                            + String.join("; ", startability.reasons()));
        }
        List<ProcessTemplateStepViewRecord> steps = repository.findStepsByTemplateId(templateId);
        return steps.stream()
                .map(s -> new FrozenTemplateStep(
                        templateId,
                        s.id(),
                        s.position(),
                        s.operationId(),
                        s.operationCode(),
                        s.operationName(),
                        s.operationKind()))
                .toList();
    }

    private String generateUniqueCloneCode(String sourceCode) {
        String prefix = sourceCode.length() > 48 ? sourceCode.substring(0, 48) : sourceCode;
        for (int i = 0; i < 5; i++) {
            String suffix = "-COPY-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
            String candidate = prefix + suffix;
            if (!repository.existsByCodeIgnoreCase(candidate, null)) {
                return candidate;
            }
        }
        return "TPL-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
    }

    @Transactional
    public ProcessTemplateDetailResponse addStep(UUID id, ProcessTemplateStepAddRequest request) {
        ProcessTemplate current = requireSummary(id).toDomain();
        assertMatchingVersion(id, current.version(), request.version());
        assertNoInProgressProductsForPlainStepEdit(id);

        validateOperationsForSteps(List.of(request.operationId()));
        List<ProcessTemplateStepViewRecord> oldSteps = repository.findStepsByTemplateId(id);
        int maxPos = oldSteps.size() + 1;
        int position = request.position() == null ? maxPos : request.position();
        if (position < 1 || position > maxPos) {
            throw MasterDataErrors.businessRule(
                    "Step position must be between 1 and " + maxPos);
        }

        Instant now = utcClock.instant();
        if (!repository.bumpVersion(id, current.version(), now)) {
            throw MasterDataErrors.staleVersion("ProcessTemplate", id);
        }
        ProcessTemplateStep newStep = ProcessTemplateStep.ofOperation(
                UUID.randomUUID(), id, position, request.operationId());
        repository.insertStepAtPosition(newStep);

        ProcessTemplate updated = current.bumpVersion(now);
        List<ProcessTemplateStepViewRecord> newSteps = repository.findStepsByTemplateId(id);
        MasterDataAuditSupport.recordUpdate(
                auditService,
                ENTITY_TYPE,
                id,
                auditState(current, oldSteps),
                auditState(updated, newSteps));

        return toDetailResponse(requireSummary(id), newSteps);
    }

    @Transactional
    public ProcessTemplateDetailResponse replaceSteps(UUID id, ProcessTemplateStepsReplaceRequest request) {
        ProcessTemplate current = requireSummary(id).toDomain();
        assertMatchingVersion(id, current.version(), request.version());
        assertNoInProgressProductsForPlainStepEdit(id);

        List<UUID> operationIds = request.operationIds();
        if (current.status() == ProcessTemplateStatus.ACTIVE && operationIds.isEmpty()) {
            throw MasterDataErrors.businessRule("An ACTIVE process template must have at least one step");
        }
        validateOperationsForSteps(operationIds);

        List<ProcessTemplateStepViewRecord> oldSteps = repository.findStepsByTemplateId(id);
        Instant now = utcClock.instant();
        if (!repository.bumpVersion(id, current.version(), now)) {
            throw MasterDataErrors.staleVersion("ProcessTemplate", id);
        }
        repository.replaceAllSteps(id, buildSteps(id, operationIds));

        ProcessTemplate updated = current.bumpVersion(now);
        List<ProcessTemplateStepViewRecord> newSteps = repository.findStepsByTemplateId(id);
        MasterDataAuditSupport.recordUpdate(
                auditService,
                ENTITY_TYPE,
                id,
                auditState(current, oldSteps),
                auditState(updated, newSteps));

        return toDetailResponse(requireSummary(id), newSteps);
    }

    @Transactional
    public ProcessTemplateDetailResponse reorderSteps(UUID id, ProcessTemplateStepsReorderRequest request) {
        ProcessTemplate current = requireSummary(id).toDomain();
        assertMatchingVersion(id, current.version(), request.version());
        assertNoInProgressProductsForPlainStepEdit(id);

        List<ProcessTemplateStepViewRecord> oldSteps = repository.findStepsByTemplateId(id);
        List<UUID> requestedIds = request.stepIds();
        if (requestedIds.size() != oldSteps.size()) {
            throw MasterDataErrors.businessRule(
                    "Reorder must include the exact full set of " + oldSteps.size() + " step IDs");
        }
        Set<UUID> existingIds = oldSteps.stream()
                .map(s -> s.id())
                .collect(Collectors.toSet());
        Set<UUID> requestedSet = new HashSet<>(requestedIds);
        if (requestedSet.size() != requestedIds.size() || !existingIds.equals(requestedSet)) {
            throw MasterDataErrors.businessRule(
                    "Reorder stepIds must be an exact permutation of the template's current step IDs");
        }

        Instant now = utcClock.instant();
        if (!repository.bumpVersion(id, current.version(), now)) {
            throw MasterDataErrors.staleVersion("ProcessTemplate", id);
        }
        repository.reorderSteps(id, requestedIds);

        ProcessTemplate updated = current.bumpVersion(now);
        List<ProcessTemplateStepViewRecord> newSteps = repository.findStepsByTemplateId(id);
        MasterDataAuditSupport.recordUpdate(
                auditService,
                ENTITY_TYPE,
                id,
                auditState(current, oldSteps),
                auditState(updated, newSteps));

        return toDetailResponse(requireSummary(id), newSteps);
    }

    @Transactional
    public ProcessTemplateDetailResponse replaceStepOperation(
            UUID id, UUID stepId, ProcessTemplateStepReplaceOperationRequest request) {
        ProcessTemplate current = requireSummary(id).toDomain();
        assertMatchingVersion(id, current.version(), request.version());
        assertNoInProgressProductsForPlainStepEdit(id);

        List<ProcessTemplateStepViewRecord> oldSteps = repository.findStepsByTemplateId(id);
        boolean stepExists = oldSteps.stream().anyMatch(s -> s.id().equals(stepId));
        if (!stepExists) {
            throw MasterDataErrors.notFound("ProcessTemplateStep", stepId);
        }

        validateOperationsForSteps(List.of(request.operationId()));
        Instant now = utcClock.instant();
        if (!repository.bumpVersion(id, current.version(), now)) {
            throw MasterDataErrors.staleVersion("ProcessTemplate", id);
        }
        repository.updateStepOperation(id, stepId, request.operationId());

        ProcessTemplate updated = current.bumpVersion(now);
        List<ProcessTemplateStepViewRecord> newSteps = repository.findStepsByTemplateId(id);
        MasterDataAuditSupport.recordUpdate(
                auditService,
                ENTITY_TYPE,
                id,
                auditState(current, oldSteps),
                auditState(updated, newSteps));

        return toDetailResponse(requireSummary(id), newSteps);
    }

    @Transactional
    public ProcessTemplateDetailResponse removeStep(UUID id, UUID stepId, long version) {
        ProcessTemplate current = requireSummary(id).toDomain();
        assertMatchingVersion(id, current.version(), version);
        assertNoInProgressProductsForPlainStepEdit(id);

        List<ProcessTemplateStepViewRecord> oldSteps = repository.findStepsByTemplateId(id);
        boolean stepExists = oldSteps.stream().anyMatch(s -> s.id().equals(stepId));
        if (!stepExists) {
            throw MasterDataErrors.notFound("ProcessTemplateStep", stepId);
        }
        if (current.status() == ProcessTemplateStatus.ACTIVE && oldSteps.size() <= 1) {
            throw MasterDataErrors.businessRule("Cannot remove the last step of an ACTIVE process template");
        }

        Instant now = utcClock.instant();
        if (!repository.bumpVersion(id, current.version(), now)) {
            throw MasterDataErrors.staleVersion("ProcessTemplate", id);
        }
        if (!repository.deleteStepAndCompact(id, stepId)) {
            throw MasterDataErrors.notFound("ProcessTemplateStep", stepId);
        }

        ProcessTemplate updated = current.bumpVersion(now);
        List<ProcessTemplateStepViewRecord> newSteps = repository.findStepsByTemplateId(id);
        MasterDataAuditSupport.recordUpdate(
                auditService,
                ENTITY_TYPE,
                id,
                auditState(current, oldSteps),
                auditState(updated, newSteps));

        return toDetailResponse(requireSummary(id), newSteps);
    }

    private ProcessTemplateSummaryRecord requireSummary(UUID id) {
        return repository.findById(id).orElseThrow(() -> MasterDataErrors.notFound("ProcessTemplate", id));
    }

    private static void assertMatchingVersion(UUID id, long actualVersion, Long expectedVersion) {
        if (expectedVersion == null || !Objects.equals(actualVersion, expectedVersion)) {
            throw MasterDataErrors.staleVersion("ProcessTemplate", id);
        }
    }

    private void assertNoInProgressProductsForPlainStepEdit(UUID id) {
        if (repository.hasInProgressProducts(id)) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Template has in-progress products using it; use POST /api/v1/process-templates/"
                            + id + "/apply-preview and /apply to choose whether to update existing products");
        }
    }

    private void validateOperationsForSteps(List<UUID> operationIds) {
        if (operationIds.isEmpty()) {
            return;
        }
        for (UUID opId : operationIds) {
            if (opId == null) {
                throw MasterDataErrors.businessRule("Step operationId must not be null");
            }
        }
        Set<UUID> uniqueIds = new HashSet<>(operationIds);
        Map<UUID, OperationValidationInfo> infos = repository.findOperationValidationInfos(uniqueIds);
        for (UUID opId : uniqueIds) {
            OperationValidationInfo info = infos.get(opId);
            if (info == null) {
                throw MasterDataErrors.businessRule("Operation not found: " + opId);
            }
            if (!info.active()) {
                throw MasterDataErrors.businessRule("Operation is inactive and cannot be added: " + info.code());
            }
        }
    }

    private static List<ProcessTemplateStep> buildSteps(UUID templateId, List<UUID> operationIds) {
        List<ProcessTemplateStep> steps = new ArrayList<>(operationIds.size());
        for (int i = 0; i < operationIds.size(); i++) {
            steps.add(ProcessTemplateStep.ofOperation(UUID.randomUUID(), templateId, i + 1, operationIds.get(i)));
        }
        return steps;
    }

    private static RuntimeException resolveDuplicateConflict(DuplicateKeyException ex, String code, String name) {
        String msg = ex.getMessage() == null ? "" : ex.getMessage().toLowerCase();
        if (msg.contains("name")) {
            return MasterDataErrors.duplicateName("ProcessTemplate", name);
        }
        return MasterDataErrors.duplicateCode("ProcessTemplate", code);
    }

    private static Map<String, Object> auditState(
            ProcessTemplate template, List<ProcessTemplateStepViewRecord> steps) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("code", template.code());
        state.put("name", template.name());
        state.put("description", template.description());
        state.put("status", template.status().name());
        state.put("active", template.active());
        state.put("version", template.version());
        state.put("steps", steps.stream()
                .map(s -> s.position() + ":" + s.operationCode())
                .toList());
        return state;
    }

    private static ProcessTemplateResponse toResponse(ProcessTemplateSummaryRecord r) {
        return new ProcessTemplateResponse(
                r.id(),
                r.code(),
                r.name(),
                r.description(),
                r.status(),
                r.active(),
                r.version(),
                r.stepCount(),
                r.usageCount(),
                r.needsAttention(),
                r.createdAt(),
                r.updatedAt());
    }

    private static ProcessTemplateDetailResponse toDetailResponse(
            ProcessTemplateSummaryRecord r, List<ProcessTemplateStepViewRecord> steps) {
        return new ProcessTemplateDetailResponse(
                r.id(),
                r.code(),
                r.name(),
                r.description(),
                r.status(),
                r.active(),
                r.version(),
                r.stepCount(),
                r.usageCount(),
                r.needsAttention(),
                steps.stream().map(ProcessTemplateService::toStepResponse).toList(),
                r.createdAt(),
                r.updatedAt());
    }

    private static ProcessTemplateStepResponse toStepResponse(ProcessTemplateStepViewRecord s) {
        return new ProcessTemplateStepResponse(
                s.id(),
                s.position(),
                s.operationId(),
                s.operationCode(),
                s.operationName(),
                s.operationKind(),
                s.sectionId(),
                s.sectionName(),
                s.operationActive());
    }
}
