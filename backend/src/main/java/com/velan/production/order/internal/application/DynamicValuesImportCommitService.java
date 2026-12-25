package com.velan.production.order.internal.application;

import com.velan.production.order.api.DynamicValuesCommitRequest;
import com.velan.production.order.api.DynamicValuesCommitResponse;
import com.velan.production.order.api.DynamicValuesPreviewResponse;
import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
public class DynamicValuesImportCommitService {

    private static final String EXPIRED_OR_MISSING_MSG =
            "preview expired or not found, upload the file again";

    private final ImportBatchRepository repository;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public DynamicValuesImportCommitService(
            ImportBatchRepository repository,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectMapper objectMapper,
            ObjectProvider<Clock> clockProvider) {
        this(repository, idempotencyServiceProvider.getIfAvailable(), auditService, objectMapper, clockProvider);
    }

    public DynamicValuesImportCommitService(
            ImportBatchRepository repository,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            ObjectProvider<Clock> clockProvider) {
        this.repository = repository;
        this.idempotencyService = idempotencyService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional
    public DynamicValuesCommitResponse commit(DynamicValuesCommitRequest request, String idempotencyKey) {
        if (idempotencyService == null) {
            throw new IllegalStateException("IdempotencyService bean is required");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ValidationException("Idempotency-Key header is required");
        }

        AuthenticatedUser actor = currentUser();
        String trimmedKey = idempotencyKey.trim();
        String scopedKey = sha256Hex(actor.userId() + ":" + trimmedKey);
        String requestHash = sha256Hex(actor.userId() + ":COMMIT:" + request.importBatchId());

        Optional<String> cached = idempotencyService.begin(scopedKey, requestHash);
        if (cached.isPresent()) {
            return fromJson(cached.get(), DynamicValuesCommitResponse.class);
        }

        // 1. Canonical Lock Order Step 1: import_batches row (SELECT ... FOR UPDATE)
        ImportBatchRepository.LockedImportBatchRow batch = repository.lockImportBatchForUpdate(request.importBatchId())
                .orElseThrow(() -> MasterDataErrors.businessRule(EXPIRED_OR_MISSING_MSG));

        boolean isAdmin = actor.roles() != null && actor.roles().contains("ADMIN");
        if (!batch.createdBy().equals(actor.userId()) && !isAdmin) {
            throw new AccessDeniedException("Only the uploader or an Admin can commit this import preview");
        }

        // Two concurrent commits of the same preview token serialize on import_batches FOR UPDATE;
        // the second sees status='COMMITTED' and returns the first result idempotently.
        if ("COMMITTED".equals(batch.status())) {
            DynamicValuesCommitResponse alreadyCommitted = rebuildCommittedResponse(batch);
            idempotencyService.complete(scopedKey, toJson(alreadyCommitted));
            return alreadyCommitted;
        }

        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        if (batch.previewExpiresAt().isBefore(now)) {
            throw MasterDataErrors.businessRule(EXPIRED_OR_MISSING_MSG);
        }

        DynamicValuesImportPreviewService.ParsedBatchPayload payload =
                fromJson(batch.parsedPayloadJson(), DynamicValuesImportPreviewService.ParsedBatchPayload.class);
        List<DynamicValuesPreviewResponse.ProductPreview> previewProducts =
                fromJson(batch.rowResultsJson(), new TypeReference<>() {
                });

        if (payload.validItems() == null || payload.validItems().isEmpty()) {
            throw MasterDataErrors.businessRule("Cannot commit preview with 0 valid products");
        }

        // Re-check scope status
        if (batch.scopeType() == DynamicValuesScopeType.PO) {
            ImportBatchRepository.PurchaseOrderScopeRow po = repository.findPurchaseOrderScope(batch.scopeId())
                    .orElseThrow(() -> MasterDataErrors.businessRule("Purchase Order no longer exists"));
            if (po.status() != PurchaseOrderStatus.ACTIVE) {
                throw MasterDataErrors.businessRule("Cannot commit dynamic values for cancelled Purchase Order");
            }
        } else {
            ImportBatchRepository.SizeCardScopeRow sc = repository.findSizeCardScope(batch.scopeId())
                    .orElseThrow(() -> MasterDataErrors.businessRule("Size Card no longer exists"));
            if (sc.status() != ScStatus.DRAFT_INTAKE && sc.status() != ScStatus.ACTIVE) {
                throw MasterDataErrors.businessRule(
                        "Cannot commit dynamic values for Size Card in status " + sc.status());
            }
        }

        // 2. Canonical Lock Order Step 2 & 3: sc_products (ORDER BY id ASC FOR UPDATE OF sp) -> sc_headers (ORDER BY id ASC FOR UPDATE)
        Set<UUID> candidateScProductIds = new LinkedHashSet<>();
        for (DynamicValuesImportPreviewService.ValidatedValueItem item : payload.validItems()) {
            candidateScProductIds.add(item.scProductId());
        }
        List<ImportBatchRepository.LockedScProductDetailRow> lockedProducts =
                repository.lockScProductsOrdered(candidateScProductIds);
        Map<UUID, ImportBatchRepository.LockedScProductDetailRow> lockedProductById = new HashMap<>();
        Set<UUID> candidateScIds = new LinkedHashSet<>();
        for (ImportBatchRepository.LockedScProductDetailRow lp : lockedProducts) {
            lockedProductById.put(lp.scProductId(), lp);
            candidateScIds.add(lp.scId());
        }
        repository.lockScHeadersOrdered(candidateScIds);

        Map<UUID, String> lockReasonsByScProductId = repository.findProductionLockReasons(candidateScProductIds);

        List<ImportBatchRepository.FrozenOperationStepRow> frozenSteps =
                repository.findFrozenOperationStepsForProducts(candidateScProductIds);
        Map<UUID, ImportBatchRepository.FrozenOperationStepRow> stepById = new HashMap<>();
        Set<UUID> allOpIds = new HashSet<>();
        for (ImportBatchRepository.FrozenOperationStepRow st : frozenSteps) {
            stepById.put(st.snapshotStepId(), st);
            allOpIds.add(st.operationId());
        }

        List<ImportBatchRepository.OperationParamLinkRow> opParams =
                repository.findOperationParametersForOperations(allOpIds);
        Map<UUID, Map<UUID, ImportBatchRepository.OperationParamLinkRow>> opParamByOpAndParam = new HashMap<>();
        for (ImportBatchRepository.OperationParamLinkRow link : opParams) {
            opParamByOpAndParam
                    .computeIfAbsent(link.operationId(), k -> new HashMap<>())
                    .put(link.parameterId(), link);
        }

        // Group candidate items by productCode (all-or-nothing per productCode)
        Map<String, List<DynamicValuesImportPreviewService.ValidatedValueItem>> itemsByProductCode = new LinkedHashMap<>();
        for (DynamicValuesImportPreviewService.ValidatedValueItem item : payload.validItems()) {
            itemsByProductCode.computeIfAbsent(item.productCode(), k -> new ArrayList<>()).add(item);
        }

        Map<String, List<DynamicValuesPreviewResponse.RowError>> commitErrorsByProductCode = new LinkedHashMap<>();
        List<DynamicValuesImportPreviewService.ValidatedValueItem> survivingItems = new ArrayList<>();
        Set<UUID> survivingStepIds = new LinkedHashSet<>();
        Set<UUID> survivingOpIds = new LinkedHashSet<>();
        Set<UUID> survivingScProductIds = new LinkedHashSet<>();
        Set<UUID> survivingScIds = new LinkedHashSet<>();

        for (Map.Entry<String, List<DynamicValuesImportPreviewService.ValidatedValueItem>> entry :
                itemsByProductCode.entrySet()) {
            String productCode = entry.getKey();
            List<DynamicValuesImportPreviewService.ValidatedValueItem> items = entry.getValue();
            List<DynamicValuesPreviewResponse.RowError> errs = new ArrayList<>();

            for (DynamicValuesImportPreviewService.ValidatedValueItem item : items) {
                ImportBatchRepository.LockedScProductDetailRow lp = lockedProductById.get(item.scProductId());
                if (lp == null) {
                    errs.add(new DynamicValuesPreviewResponse.RowError(
                            item.rowNumber(), productCode, DynamicValuesExcelTemplate.COL_PRODUCT_CODE,
                            "DYNAMIC_PRODUCT_REMOVED", "Size Card product no longer exists"));
                    continue;
                }
                if (lp.scStatus() != ScStatus.DRAFT_INTAKE && lp.scStatus() != ScStatus.ACTIVE) {
                    errs.add(new DynamicValuesPreviewResponse.RowError(
                            item.rowNumber(), productCode, DynamicValuesExcelTemplate.COL_PRODUCT_CODE,
                            "DYNAMIC_SC_NOT_EDITABLE",
                            "Size Card " + lp.scNumber() + " is in status " + lp.scStatus()));
                    continue;
                }
                if (lockReasonsByScProductId.containsKey(lp.scProductId())) {
                    String lockReason = lockReasonsByScProductId.get(lp.scProductId());
                    errs.add(new DynamicValuesPreviewResponse.RowError(
                            item.rowNumber(), productCode, DynamicValuesExcelTemplate.COL_PRODUCT_CODE,
                            "DYNAMIC_PRODUCTION_ALREADY_STARTED",
                            "Cannot modify dynamic values after pieces/operations started on '"
                                    + lp.productName() + "' (" + lockReason + ")"));
                    continue;
                }
                ImportBatchRepository.FrozenOperationStepRow step = stepById.get(item.snapshotStepId());
                if (step == null || !step.scProductId().equals(lp.scProductId()) || !step.operationId().equals(item.operationId())) {
                    errs.add(new DynamicValuesPreviewResponse.RowError(
                            item.rowNumber(), productCode, DynamicValuesExcelTemplate.COL_OPERATION_CODE,
                            "DYNAMIC_TEMPLATE_CHANGED",
                            "Selected template changed since preview for '" + lp.productName() + "'"));
                    continue;
                }
                if (!step.operationActive()) {
                    errs.add(new DynamicValuesPreviewResponse.RowError(
                            item.rowNumber(), productCode, DynamicValuesExcelTemplate.COL_OPERATION_CODE,
                            "DYNAMIC_OPERATION_INACTIVE",
                            "Operation is no longer active: " + step.operationCode()));
                    continue;
                }
                if (item.parameterId() != null) {
                    ImportBatchRepository.OperationParamLinkRow link = opParamByOpAndParam
                            .getOrDefault(item.operationId(), Map.of())
                            .get(item.parameterId());
                    if (link == null || !link.parameterActive()
                            || !"DYNAMIC".equals(link.kind())
                            || !"NUMERIC".equals(link.dataType())) {
                        errs.add(new DynamicValuesPreviewResponse.RowError(
                                item.rowNumber(), productCode, DynamicValuesExcelTemplate.COL_PARAMETERS_NAME,
                                "DYNAMIC_PARAMETER_INVALID",
                                "Parameter is no longer active/dynamic/numeric on operation " + item.operationCode()));
                    }
                }
            }

            if (errs.isEmpty()) {
                survivingItems.addAll(items);
                for (DynamicValuesImportPreviewService.ValidatedValueItem item : items) {
                    survivingStepIds.add(item.snapshotStepId());
                    survivingOpIds.add(item.operationId());
                    survivingScProductIds.add(item.scProductId());
                    survivingScIds.add(item.scId());
                }
            } else {
                commitErrorsByProductCode.put(productCode, errs);
            }
        }

        if (survivingItems.isEmpty()) {
            String details = commitErrorsByProductCode.values().stream()
                    .flatMap(list -> list.stream())
                    .map(e -> e.message())
                    .distinct()
                    .collect(java.util.stream.Collectors.joining("; "));
            throw MasterDataErrors.businessRule(
                    "Cannot commit dynamic values: 0 valid products remain after re-validation"
                            + (details.isBlank() ? "" : " (" + details + ")"));
        }

        // 3. Ensure sc_product_step_parameters snapshot exists for all frozen OPERATION steps of surviving products (in batch)
        Set<UUID> allStepsForSurvivingProducts = new LinkedHashSet<>();
        Set<UUID> opsForSurvivingProducts = new LinkedHashSet<>();
        Map<UUID, List<ImportBatchRepository.FrozenOperationStepRow>> stepsBySurvivingProduct = new HashMap<>();
        for (UUID spId : survivingScProductIds) {
            for (ImportBatchRepository.FrozenOperationStepRow st : frozenSteps) {
                if (st.scProductId().equals(spId)) {
                    allStepsForSurvivingProducts.add(st.snapshotStepId());
                    opsForSurvivingProducts.add(st.operationId());
                    stepsBySurvivingProduct.computeIfAbsent(spId, k -> new ArrayList<>()).add(st);
                }
            }
        }

        List<ImportBatchRepository.ScProductStepParamRow> existingStepParams =
                repository.findStepParametersForSteps(allStepsForSurvivingProducts);
        Map<UUID, Map<UUID, UUID>> stepParamIdByStepAndSourceParam = new HashMap<>();
        Map<UUID, Map<String, UUID>> scOnlyStepParamIdByStepAndName = new HashMap<>();
        Map<UUID, Integer> countByStep = new HashMap<>();
        Set<UUID> stepsAlreadySnapshotted = new HashSet<>();
        for (ImportBatchRepository.ScProductStepParamRow spParam : existingStepParams) {
            stepsAlreadySnapshotted.add(spParam.snapshotStepId());
            countByStep.put(spParam.snapshotStepId(), countByStep.getOrDefault(spParam.snapshotStepId(), 0) + 1);
            if (spParam.sourceParameterId() != null) {
                stepParamIdByStepAndSourceParam
                        .computeIfAbsent(spParam.snapshotStepId(), k -> new HashMap<>())
                        .put(spParam.sourceParameterId(), spParam.id());
            } else if (spParam.name() != null && !spParam.name().isBlank()) {
                scOnlyStepParamIdByStepAndName
                        .computeIfAbsent(spParam.snapshotStepId(), k -> new HashMap<>())
                        .put(spParam.name().trim().toLowerCase(java.util.Locale.ROOT), spParam.id());
            }
        }

        List<UUID> missingSnapshotStepIds = allStepsForSurvivingProducts.stream()
                .filter(id -> !stepsAlreadySnapshotted.contains(id))
                .toList();

        if (!missingSnapshotStepIds.isEmpty()) {
            List<ImportBatchRepository.OperationParamSnapshotSource> opParamSources =
                    repository.findOperationParamSnapshotSources(opsForSurvivingProducts);
            Map<UUID, List<ImportBatchRepository.OperationParamSnapshotSource>> sourcesByOp = new HashMap<>();
            for (ImportBatchRepository.OperationParamSnapshotSource src : opParamSources) {
                sourcesByOp.computeIfAbsent(src.operationId(), k -> new ArrayList<>()).add(src);
            }

            List<ImportBatchRepository.StepParameterInsert> stepParamInserts = new ArrayList<>();
            for (UUID spId : survivingScProductIds) {
                ImportBatchRepository.LockedScProductDetailRow lp = lockedProductById.get(spId);
                for (ImportBatchRepository.FrozenOperationStepRow step :
                        stepsBySurvivingProduct.getOrDefault(spId, List.of())) {
                    if (stepsAlreadySnapshotted.contains(step.snapshotStepId())) {
                        continue;
                    }
                    for (ImportBatchRepository.OperationParamSnapshotSource src :
                            sourcesByOp.getOrDefault(step.operationId(), List.of())) {
                        if ("DYNAMIC".equals(src.kind())) {
                            continue; // Dynamic parameters come ONLY from the tolerance sheet
                        }
                        UUID newStepParamId = UUID.randomUUID();
                        stepParamInserts.add(new ImportBatchRepository.StepParameterInsert(
                                newStepParamId,
                                lp.scId(),
                                spId,
                                step.snapshotStepId(),
                                src.sourceParameterId(),
                                src.code(),
                                src.name(),
                                src.kind(),
                                src.dataType(),
                                src.unit(),
                                src.optionsJson(),
                                src.expectedNumeric(),
                                src.expectedBool(),
                                src.expectedOptionCode(),
                                src.expectedOptionLabel(),
                                src.paramOrder(),
                                src.isOptional()));
                        stepParamIdByStepAndSourceParam
                                .computeIfAbsent(step.snapshotStepId(), k -> new HashMap<>())
                                .put(src.sourceParameterId(), newStepParamId);
                    }
                }
            }
            repository.batchInsertStepParameters(stepParamInserts);
        }

        // 3b. Create missing SC-only DYNAMIC NUMERIC parameters (source_parameter_id = NULL)
        List<ImportBatchRepository.StepParameterInsert> scOnlyInserts = new ArrayList<>();
        for (DynamicValuesImportPreviewService.ValidatedValueItem item : survivingItems) {
            if (item.parameterId() != null) {
                continue;
            }
            String paramName = (item.parameterName() == null || item.parameterName().isBlank())
                    ? "Tolerance"
                    : item.parameterName().trim();
            String normName = paramName.toLowerCase(java.util.Locale.ROOT);
            Map<String, UUID> stepScOnlyMap = scOnlyStepParamIdByStepAndName
                    .computeIfAbsent(item.snapshotStepId(), k -> new HashMap<>());
            if (stepScOnlyMap.containsKey(normName)) {
                continue; // Re-upload: reuse existing SC-only parameter, no duplicates
            }
            int nextOrder = countByStep.getOrDefault(item.snapshotStepId(), 0) + 1;
            countByStep.put(item.snapshotStepId(), nextOrder);
            UUID newStepParamId = UUID.randomUUID();
            scOnlyInserts.add(new ImportBatchRepository.StepParameterInsert(
                    newStepParamId,
                    item.scId(),
                    item.scProductId(),
                    item.snapshotStepId(),
                    null,
                    "TOLERANCE",
                    paramName,
                    "DYNAMIC",
                    "NUMERIC",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    nextOrder,
                    false));
            stepScOnlyMap.put(normName, newStepParamId);
        }
        if (!scOnlyInserts.isEmpty()) {
            repository.batchInsertStepParameters(scOnlyInserts);
        }

        // 4. Batch upsert sc_product_dynamic_values
        List<ImportBatchRepository.DynamicValueUpsert> upserts = new ArrayList<>(survivingItems.size());
        Set<String> incomingStepParamKeys = new HashSet<>();
        for (DynamicValuesImportPreviewService.ValidatedValueItem item : survivingItems) {
            String pNameKey = ((item.parameterName() == null || item.parameterName().isBlank())
                    ? "Tolerance"
                    : item.parameterName().trim()).toLowerCase(java.util.Locale.ROOT);
            incomingStepParamKeys.add(item.snapshotStepId() + "|" + pNameKey);
        }
        List<ImportBatchRepository.ScProductStepParamRow> removedScOnlyParams = new ArrayList<>();
        for (ImportBatchRepository.ScProductStepParamRow existing : existingStepParams) {
            if (existing.sourceParameterId() != null) {
                continue;
            }
            if (!"DYNAMIC".equals(existing.kind())) {
                continue;
            }
            if (!survivingScProductIds.contains(existing.scProductId())) {
                continue;
            }
            String existingNameKey = (existing.name() == null ? "" : existing.name().trim()).toLowerCase(java.util.Locale.ROOT);
            if (!incomingStepParamKeys.contains(existing.snapshotStepId() + "|" + existingNameKey)) {
                removedScOnlyParams.add(existing);
            }
        }
        if (!removedScOnlyParams.isEmpty()) {
            List<UUID> removedIds = removedScOnlyParams.stream().map(ImportBatchRepository.ScProductStepParamRow::id).toList();
            Set<UUID> blockedIds = repository.findStepParameterIdsWithOperatorValues(removedIds);
            if (!blockedIds.isEmpty()) {
                List<String> blockedDetails = new ArrayList<>();
                for (ImportBatchRepository.ScProductStepParamRow r : removedScOnlyParams) {
                    if (blockedIds.contains(r.id())) {
                        ImportBatchRepository.LockedScProductDetailRow lp = lockedProductById.get(r.scProductId());
                        String prodLabel = lp != null ? lp.productName() : r.scProductId().toString();
                        blockedDetails.add(prodLabel + " / " + r.name());
                    }
                }
                throw com.velan.production.shared.error.MasterDataErrors.businessRule(
                        "Cannot remove parameter(s) with saved operator values: " + String.join(", ", blockedDetails));
            }
            repository.deleteScOnlyDynamicValuesAndParameters(removedIds);
        }
        for (DynamicValuesImportPreviewService.ValidatedValueItem item : survivingItems) {
            UUID stepParamId;
            if (item.parameterId() != null) {
                stepParamId = stepParamIdByStepAndSourceParam
                        .getOrDefault(item.snapshotStepId(), Map.of())
                        .get(item.parameterId());
            } else {
                String paramName = (item.parameterName() == null || item.parameterName().isBlank())
                        ? "Tolerance"
                        : item.parameterName().trim();
                stepParamId = scOnlyStepParamIdByStepAndName
                        .getOrDefault(item.snapshotStepId(), Map.of())
                        .get(paramName.toLowerCase(java.util.Locale.ROOT));
            }
            if (stepParamId == null) {
                throw new IllegalStateException("Missing step parameter snapshot for parameter " + item.parameterCode());
            }
            upserts.add(new ImportBatchRepository.DynamicValueUpsert(
                    UUID.randomUUID(),
                    item.scId(),
                    item.scProductId(),
                    item.snapshotStepId(),
                    stepParamId,
                    item.minValue(),
                    item.maxValue(),
                    item.targetValue(),
                    actor.userId(),
                    now));
        }
        repository.batchUpsertDynamicValues(upserts);

        // 5. Mark DESIGN node COMPLETED for sc_products whose dynamic numeric parameters are all populated
        List<ImportBatchRepository.ProductDynamicCoverageRow> coverage =
                repository.findProductDynamicCoverage(survivingScProductIds);
        Set<UUID> completedScProductIds = new LinkedHashSet<>();
        for (ImportBatchRepository.ProductDynamicCoverageRow cov : coverage) {
            if (cov.totalDynamicNumericParams() > 0
                    && cov.populatedDynamicValues() >= cov.totalDynamicNumericParams()) {
                completedScProductIds.add(cov.scProductId());
            }
        }
        repository.batchCompleteDesignNodes(completedScProductIds, actor.userId(), now);
        repository.batchBumpScProductVersions(survivingScProductIds, now);

        // 6. Link affected SCs in import_records
        List<ImportBatchRepository.ImportRecordInsert> importRecordInserts = new ArrayList<>(survivingScIds.size());
        for (UUID scId : survivingScIds) {
            importRecordInserts.add(new ImportBatchRepository.ImportRecordInsert(
                    UUID.randomUUID(),
                    scId,
                    "EXCEL",
                    actor.userId(),
                    now,
                    batch.id()));
        }
        repository.batchInsertImportRecords(importRecordInserts);

        // 7. Build commit response & mark import_batches COMMITTED (clearing parsed_payload_json)
        List<DynamicValuesCommitResponse.ProductCommitResult> commitResults = new ArrayList<>(previewProducts.size());
        int succeededProducts = 0;
        int failedProducts = 0;
        int committedBindings = 0;
        Set<UUID> designNodesCompletedTotal = new HashSet<>();

        for (DynamicValuesPreviewResponse.ProductPreview pp : previewProducts) {
            if (!"VALID".equals(pp.status())) {
                failedProducts++;
                commitResults.add(new DynamicValuesCommitResponse.ProductCommitResult(
                        pp.productCode(), "FAILED", pp.targets(), 0, false, pp.errors()));
                continue;
            }
            List<DynamicValuesPreviewResponse.RowError> revalErrs = commitErrorsByProductCode.get(pp.productCode());
            if (revalErrs != null && !revalErrs.isEmpty()) {
                failedProducts++;
                commitResults.add(new DynamicValuesCommitResponse.ProductCommitResult(
                        pp.productCode(), "FAILED", pp.targets(), 0, false, revalErrs));
                continue;
            }
            succeededProducts++;
            int countForProd = itemsByProductCode.getOrDefault(pp.productCode(), List.of()).size();
            committedBindings += countForProd;
            boolean allTargetsCompleted = !pp.targets().isEmpty() && pp.targets().stream()
                    .allMatch(t -> completedScProductIds.contains(t.scProductId()));
            for (DynamicValuesPreviewResponse.TargetScProduct t : pp.targets()) {
                if (completedScProductIds.contains(t.scProductId())) {
                    designNodesCompletedTotal.add(t.scProductId());
                }
            }
            commitResults.add(new DynamicValuesCommitResponse.ProductCommitResult(
                    pp.productCode(), "COMMITTED", pp.targets(), countForProd, allTargetsCompleted, List.of()));
        }

        DynamicValuesCommitResponse.Summary commitSummary = new DynamicValuesCommitResponse.Summary(
                batch.totalRows(),
                batch.totalProducts(),
                succeededProducts,
                failedProducts,
                committedBindings,
                designNodesCompletedTotal.size());

        repository.markImportBatchCommitted(
                batch.id(),
                succeededProducts,
                failedProducts,
                toJson(commitSummary),
                toJson(commitResults),
                actor.userId(),
                now);

        // 8. AuditService entries
        auditService.record(AuditEvent.of(
                AuditAction.CREATE,
                "dynamic_values_import",
                batch.id().toString(),
                batch.scopeType() == DynamicValuesScopeType.SC ? batch.scopeId() : null,
                null,
                Map.of(
                        "scopeType", batch.scopeType().name(),
                        "scopeId", batch.scopeId().toString(),
                        "succeededProducts", succeededProducts,
                        "failedProducts", failedProducts,
                        "committedBindings", committedBindings,
                        "completedDesignNodes", designNodesCompletedTotal.size()),
                null));

        for (UUID scId : survivingScIds) {
            long scBindings = survivingItems.stream().filter(i -> i.scId().equals(scId)).count();
            auditService.record(AuditEvent.of(
                    AuditAction.UPDATE,
                    "sc_product_dynamic_values",
                    scId.toString(),
                    scId,
                    null,
                    Map.of("importBatchId", batch.id().toString(), "upsertedCount", scBindings),
                    null));
        }

        DynamicValuesCommitResponse response = new DynamicValuesCommitResponse(
                batch.id(),
                batch.scopeType(),
                batch.scopeId(),
                "COMMITTED",
                commitSummary,
                commitResults,
                now);
        idempotencyService.complete(scopedKey, toJson(response));
        return response;
    }

    private DynamicValuesCommitResponse rebuildCommittedResponse(ImportBatchRepository.LockedImportBatchRow batch) {
        DynamicValuesCommitResponse.Summary summary =
                fromJson(batch.summaryJson(), DynamicValuesCommitResponse.Summary.class);
        List<DynamicValuesCommitResponse.ProductCommitResult> products =
                fromJson(batch.rowResultsJson(), new TypeReference<>() {
                });
        return new DynamicValuesCommitResponse(
                batch.id(),
                batch.scopeType(),
                batch.scopeId(),
                "COMMITTED",
                summary,
                products,
                batch.committedAt());
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize commit payload", ex);
        }
    }

    private <T> T fromJson(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize import batch JSON", ex);
        }
    }

    private <T> T fromJson(String json, TypeReference<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize import batch JSON", ex);
        }
    }

    private static String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static AuthenticatedUser currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        throw new IllegalStateException("Authenticated user not found in SecurityContext");
    }
}
