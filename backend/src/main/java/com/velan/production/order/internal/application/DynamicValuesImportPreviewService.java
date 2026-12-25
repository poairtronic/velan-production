package com.velan.production.order.internal.application;

import com.velan.production.order.api.DynamicValuesPreviewResponse;
import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class DynamicValuesImportPreviewService {

    public record ValidatedValueItem(
            String productCode,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID operationId,
            String operationCode,
            UUID parameterId,
            String parameterCode,
            String parameterName,
            BigDecimal minValue,
            BigDecimal maxValue,
            BigDecimal targetValue,
            int rowNumber) {
    }

    public record ParsedBatchPayload(
            DynamicValuesScopeType scopeType,
            UUID scopeId,
            List<ValidatedValueItem> validItems) {
    }

    private final ImportBatchRepository repository;
    private final DynamicValuesExcelParser parser;
    private final DynamicValuesTemplateGenerator templateGenerator;
    private final ExcelImportProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public DynamicValuesImportPreviewService(
            ImportBatchRepository repository,
            DynamicValuesExcelParser parser,
            DynamicValuesTemplateGenerator templateGenerator,
            ExcelImportProperties properties,
            ObjectMapper objectMapper,
            ObjectProvider<Clock> clockProvider) {
        this.repository = repository;
        this.parser = parser;
        this.templateGenerator = templateGenerator;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    public byte[] generateTemplate() {
        return templateGenerator.generateTemplate();
    }

    @Transactional
    public DynamicValuesPreviewResponse preview(
            DynamicValuesScopeType scopeType,
            UUID scopeId,
            MultipartFile file) {
        if (scopeType == null || scopeId == null) {
            throw new ValidationException("scopeType and scopeId are required");
        }
        if (file == null || file.isEmpty()) {
            throw new ValidationException("Uploaded file is empty");
        }
        if (file.getSize() > DynamicValuesExcelTemplate.MAX_FILE_SIZE_BYTES) {
            throw new ValidationException("Uploaded file exceeds maximum allowed size of 2 MB");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ValidationException("Failed to read uploaded file");
        }

        List<ImportBatchRepository.ScopedProductRow> scopedProducts = loadAndValidateScope(scopeType, scopeId);
        DynamicValuesExcelParser.ParseResult parsed = parser.parse(bytes, file.getOriginalFilename());
        if (!parsed.fileValid()) {
            throw mapFileError(parsed.fileErrorCode(), parsed.fileErrorMessage());
        }

        Map<String, List<ImportBatchRepository.ScopedProductRow>> scopedByNorm = new LinkedHashMap<>();
        List<UUID> allScProductIds = new ArrayList<>(scopedProducts.size());
        for (ImportBatchRepository.ScopedProductRow sp : scopedProducts) {
            scopedByNorm.computeIfAbsent(ProductNameNormalizer.normalize(sp.productName()), k -> new ArrayList<>())
                    .add(sp);
            allScProductIds.add(sp.scProductId());
        }

        List<ImportBatchRepository.FrozenOperationStepRow> frozenSteps =
                repository.findFrozenOperationStepsForProducts(allScProductIds);
        Map<UUID, String> lockReasonsByScProductId = repository.findProductionLockReasons(allScProductIds);
        Map<UUID, List<ImportBatchRepository.FrozenOperationStepRow>> stepsByScProduct = new HashMap<>();
        Set<UUID> allOperationIds = new HashSet<>();
        for (ImportBatchRepository.FrozenOperationStepRow step : frozenSteps) {
            stepsByScProduct.computeIfAbsent(step.scProductId(), k -> new ArrayList<>()).add(step);
            allOperationIds.add(step.operationId());
        }

        Set<String> opCodesLower = new HashSet<>();
        for (DynamicValuesExcelParser.ParsedRow row : parsed.rows()) {
            if (row.operationCode() != null && !row.operationCode().isBlank()) {
                opCodesLower.add(row.operationCode().trim().toLowerCase(Locale.ROOT));
            }
        }
        List<ImportBatchRepository.MasterOperationRow> masterOps = repository.findOperationsByCodesLower(opCodesLower);
        Map<String, ImportBatchRepository.MasterOperationRow> masterOpByCodeLower = new HashMap<>();
        for (ImportBatchRepository.MasterOperationRow op : masterOps) {
            masterOpByCodeLower.put(op.code().toLowerCase(Locale.ROOT), op);
            masterOpByCodeLower.put(op.name().trim().toLowerCase(Locale.ROOT), op);
            allOperationIds.add(op.id());
        }

        List<ImportBatchRepository.MasterParameterRow> allParams = repository.findAllParameters();
        Map<String, ImportBatchRepository.MasterParameterRow> paramByNormCode = new HashMap<>();
        Map<String, List<ImportBatchRepository.MasterParameterRow>> paramsByNormName = new HashMap<>();
        for (ImportBatchRepository.MasterParameterRow p : allParams) {
            paramByNormCode.put(ProductNameNormalizer.normalize(p.code()), p);
            paramsByNormName.computeIfAbsent(ProductNameNormalizer.normalize(p.name()), k -> new ArrayList<>()).add(p);
        }

        List<ImportBatchRepository.OperationParamLinkRow> opParams =
                repository.findOperationParametersForOperations(allOperationIds);
        Map<UUID, List<ImportBatchRepository.OperationParamLinkRow>> paramsByOpId = new HashMap<>();
        for (ImportBatchRepository.OperationParamLinkRow link : opParams) {
            paramsByOpId.computeIfAbsent(link.operationId(), k -> new ArrayList<>()).add(link);
        }

        // Group parsed rows by normalized Product Code (or blank placeholder)
        Map<String, List<DynamicValuesExcelParser.ParsedRow>> rowsByProductNorm = new LinkedHashMap<>();
        Map<String, String> displayProductCodeByNorm = new LinkedHashMap<>();
        for (DynamicValuesExcelParser.ParsedRow row : parsed.rows()) {
            String key = row.productCode() != null
                    ? ProductNameNormalizer.normalize(row.productCode())
                    : "__BLANK_ROW_" + row.rowNumber();
            rowsByProductNorm.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
            displayProductCodeByNorm.putIfAbsent(
                    key, row.productCode() != null ? row.productCode() : "(blank)");
        }

        List<DynamicValuesPreviewResponse.ProductPreview> productPreviews = new ArrayList<>();
        List<DynamicValuesPreviewResponse.RowError> allRowErrors = new ArrayList<>();
        List<ValidatedValueItem> validCommitItems = new ArrayList<>();
        int validProductCount = 0;
        int failedProductCount = 0;
        int totalTargetBindings = 0;

        for (Map.Entry<String, List<DynamicValuesExcelParser.ParsedRow>> entry : rowsByProductNorm.entrySet()) {
            String prodNorm = entry.getKey();
            String displayCode = displayProductCodeByNorm.get(prodNorm);
            List<DynamicValuesExcelParser.ParsedRow> prodRows = entry.getValue();
            List<DynamicValuesPreviewResponse.RowError> prodErrors = new ArrayList<>();

            for (DynamicValuesExcelParser.ParsedRow row : prodRows) {
                for (DynamicValuesExcelParser.CellError ce : row.errors()) {
                    prodErrors.add(new DynamicValuesPreviewResponse.RowError(
                            ce.rowNumber(), displayCode, ce.column(), ce.code(), ce.message()));
                }
            }

            List<ImportBatchRepository.ScopedProductRow> matchedTargets =
                    prodNorm.startsWith("__BLANK_ROW_") ? List.of() : scopedByNorm.getOrDefault(prodNorm, List.of());

            if (!prodNorm.startsWith("__BLANK_ROW_") && matchedTargets.isEmpty()) {
                for (DynamicValuesExcelParser.ParsedRow row : prodRows) {
                    prodErrors.add(new DynamicValuesPreviewResponse.RowError(
                            row.rowNumber(),
                            displayCode,
                            DynamicValuesExcelTemplate.COL_PRODUCT_CODE,
                            "DYNAMIC_PRODUCT_NOT_IN_SCOPE",
                            "Product '" + displayCode + "' was not found in the selected " + scopeType + " scope"));
                }
            }

            List<ImportBatchRepository.ScopedProductRow> eligibleTargets = new ArrayList<>();
            for (ImportBatchRepository.ScopedProductRow sp : matchedTargets) {
                String lockReason = lockReasonsByScProductId.get(sp.scProductId());
                if (lockReason != null) {
                    prodErrors.add(new DynamicValuesPreviewResponse.RowError(
                            prodRows.getFirst().rowNumber(),
                            displayCode,
                            DynamicValuesExcelTemplate.COL_PRODUCT_CODE,
                            "DYNAMIC_PRODUCTION_ALREADY_STARTED",
                            "Cannot modify dynamic values after pieces/operations started on '"
                                    + sp.productName() + "' (" + lockReason + ")"));
                    continue;
                }
                List<ImportBatchRepository.FrozenOperationStepRow> spSteps =
                        stepsByScProduct.getOrDefault(sp.scProductId(), List.of());
                if (spSteps.isEmpty()) {
                    prodErrors.add(new DynamicValuesPreviewResponse.RowError(
                            prodRows.getFirst().rowNumber(),
                            displayCode,
                            DynamicValuesExcelTemplate.COL_PRODUCT_CODE,
                            "DYNAMIC_TEMPLATE_NOT_SELECTED",
                            "No process template selected for '" + sp.productName()
                                    + "' on Size Card " + sp.scNumber() + "; Designer must select a template first"));
                    continue;
                }
                boolean hasAnyDynamicNumericParam = spSteps.stream()
                        .flatMap(st -> paramsByOpId.getOrDefault(st.operationId(), List.of()).stream())
                        .anyMatch(l -> l.parameterActive()
                                && "DYNAMIC".equals(l.kind())
                                && "NUMERIC".equals(l.dataType()));
                if (!hasAnyDynamicNumericParam) {
                    // Allowed: missing DYNAMIC NUMERIC parameter will be created on the SC step only at commit
                }
                eligibleTargets.add(sp);
            }

            List<DynamicValuesPreviewResponse.PreviewValueRow> previewRows = new ArrayList<>();
            List<ValidatedValueItem> candidateItems = new ArrayList<>();
            Map<String, Set<String>> seenDescByOpNorm = new HashMap<>();
            List<UUID> eligibleStepIds = eligibleTargets.stream()
                    .flatMap(sp -> stepsByScProduct.getOrDefault(sp.scProductId(), List.of()).stream())
                    .map(ImportBatchRepository.FrozenOperationStepRow::snapshotStepId)
                    .toList();
            List<ImportBatchRepository.ScProductStepParamRow> existingStepParams = eligibleStepIds.isEmpty()
                    ? List.of()
                    : repository.findStepParametersForSteps(eligibleStepIds);
            Set<String> existingScOnlyKeys = new HashSet<>();
            Map<UUID, ImportBatchRepository.FrozenOperationStepRow> stepById = new HashMap<>();
            for (ImportBatchRepository.ScopedProductRow sp : eligibleTargets) {
                for (ImportBatchRepository.FrozenOperationStepRow st : stepsByScProduct.getOrDefault(sp.scProductId(), List.of())) {
                    stepById.put(st.snapshotStepId(), st);
                }
            }
            for (ImportBatchRepository.ScProductStepParamRow existing : existingStepParams) {
                if (existing.sourceParameterId() == null && "DYNAMIC".equals(existing.kind())) {
                    String existingNameKey = (existing.name() == null ? "" : existing.name().trim()).toLowerCase(Locale.ROOT);
                    existingScOnlyKeys.add(existing.snapshotStepId() + "|" + existingNameKey);
                }
            }
            Set<String> incomingStepParamKeys = new HashSet<>();

            for (DynamicValuesExcelParser.ParsedRow row : prodRows) {
                if (!row.valid()) {
                    continue;
                }
                String rawDesc = row.parameterName() == null ? "" : row.parameterName().trim();
                if (rawDesc.isEmpty()) {
                    prodErrors.add(new DynamicValuesPreviewResponse.RowError(
                            row.rowNumber(), displayCode, DynamicValuesExcelTemplate.COL_PARAMETERS_NAME,
                            "DYNAMIC_BLANK_DESCRIPTION",
                            "Parameter Description is blank on row " + row.rowNumber()));
                    continue;
                }
                String opKey = row.operationCode().trim().toLowerCase(Locale.ROOT);
                String descNorm = rawDesc.toLowerCase(Locale.ROOT);
                if (!seenDescByOpNorm.computeIfAbsent(opKey, k -> new HashSet<>()).add(descNorm)) {
                    prodErrors.add(new DynamicValuesPreviewResponse.RowError(
                            row.rowNumber(), displayCode, DynamicValuesExcelTemplate.COL_PARAMETERS_NAME,
                            "DYNAMIC_DUPLICATE_DESCRIPTION",
                            "Duplicate Parameter Description '" + rawDesc + "' for operation '" + row.operationCode() + "' on product '" + displayCode + "'"));
                    continue;
                }
                ImportBatchRepository.MasterOperationRow masterOp = masterOpByCodeLower.get(opKey);
                if (masterOp == null) {
                    prodErrors.add(new DynamicValuesPreviewResponse.RowError(
                            row.rowNumber(), displayCode, DynamicValuesExcelTemplate.COL_OPERATION_CODE,
                            "DYNAMIC_OPERATION_NOT_FOUND",
                            "Operation code not found in master data: " + row.operationCode()));
                    continue;
                }
                if (!masterOp.active()) {
                    prodErrors.add(new DynamicValuesPreviewResponse.RowError(
                            row.rowNumber(), displayCode, DynamicValuesExcelTemplate.COL_OPERATION_CODE,
                            "DYNAMIC_OPERATION_INACTIVE",
                            "Operation is inactive: " + masterOp.code()));
                    continue;
                }

                boolean isUpdated = false;
                for (ImportBatchRepository.ScopedProductRow sp : eligibleTargets) {
                    List<ImportBatchRepository.FrozenOperationStepRow> spSteps =
                            stepsByScProduct.getOrDefault(sp.scProductId(), List.of());
                    List<ImportBatchRepository.FrozenOperationStepRow> matchingSteps = spSteps.stream()
                            .filter(st -> st.operationId().equals(masterOp.id()))
                            .toList();
                    if (matchingSteps.isEmpty()) {
                        prodErrors.add(new DynamicValuesPreviewResponse.RowError(
                                row.rowNumber(), displayCode, DynamicValuesExcelTemplate.COL_OPERATION_CODE,
                                "DYNAMIC_OPERATION_NOT_IN_TEMPLATE",
                                "Operation '" + masterOp.code() + "' is not in the selected template for '"
                                        + sp.productName() + "' on Size Card " + sp.scNumber()));
                        continue;
                    }
                    for (ImportBatchRepository.FrozenOperationStepRow step : matchingSteps) {
                        String key = step.snapshotStepId() + "|" + descNorm;
                        incomingStepParamKeys.add(key);
                        if (existingScOnlyKeys.contains(key)) {
                            isUpdated = true;
                        }
                        candidateItems.add(new ValidatedValueItem(
                                displayCode,
                                sp.scId(),
                                sp.scProductId(),
                                step.snapshotStepId(),
                                masterOp.id(),
                                masterOp.code(),
                                null,
                                "TOLERANCE",
                                rawDesc,
                                row.minValue(),
                                row.maxValue(),
                                row.targetValue(),
                                row.rowNumber()));
                    }
                }

                previewRows.add(new DynamicValuesPreviewResponse.PreviewValueRow(
                        row.rowNumber(),
                        masterOp.code(),
                        "TOLERANCE",
                        rawDesc,
                        row.minValue(),
                        row.maxValue(),
                        row.targetValue(),
                        isUpdated ? "UPDATED" : "ADDED"));
            }

            List<ImportBatchRepository.ScProductStepParamRow> droppedParams = existingStepParams.stream()
                    .filter(existing -> existing.sourceParameterId() == null && "DYNAMIC".equals(existing.kind()))
                    .filter(existing -> {
                        String existingNameKey = (existing.name() == null ? "" : existing.name().trim()).toLowerCase(Locale.ROOT);
                        return !incomingStepParamKeys.contains(existing.snapshotStepId() + "|" + existingNameKey);
                    })
                    .toList();
            if (!droppedParams.isEmpty()) {
                Set<UUID> blockedIds = repository.findStepParameterIdsWithOperatorValues(
                        droppedParams.stream().map(ImportBatchRepository.ScProductStepParamRow::id).toList());
                for (ImportBatchRepository.ScProductStepParamRow dropped : droppedParams) {
                    ImportBatchRepository.FrozenOperationStepRow st = stepById.get(dropped.snapshotStepId());
                    String opCode = st != null ? st.operationCode() : "OP";
                    boolean isBlocked = blockedIds.contains(dropped.id());
                    previewRows.add(new DynamicValuesPreviewResponse.PreviewValueRow(
                            0,
                            opCode,
                            "TOLERANCE",
                            dropped.name(),
                            null,
                            null,
                            null,
                            isBlocked ? "BLOCKED" : "REMOVED"));
                    if (isBlocked) {
                        prodErrors.add(new DynamicValuesPreviewResponse.RowError(
                                0,
                                displayCode,
                                DynamicValuesExcelTemplate.COL_PARAMETERS_NAME,
                                "DYNAMIC_REMOVED_PARAM_HAS_VALUES",
                                "Cannot remove '" + dropped.name() + "' on " + opCode
                                        + " for '" + displayCode + "' because saved/draft operator values exist"));
                    }
                }
            }

            List<DynamicValuesPreviewResponse.TargetScProduct> targetDtos = matchedTargets.stream()
                    .map(sp -> new DynamicValuesPreviewResponse.TargetScProduct(
                            sp.scId(), sp.scNumber(), sp.scProductId(), sp.productName(), sp.quantity()))
                    .toList();

            boolean productValid = prodErrors.isEmpty() && !eligibleTargets.isEmpty();
            if (productValid) {
                validProductCount++;
                totalTargetBindings += candidateItems.size();
                validCommitItems.addAll(candidateItems);
                productPreviews.add(new DynamicValuesPreviewResponse.ProductPreview(
                        displayCode, "VALID", targetDtos, previewRows, List.of()));
            } else {
                failedProductCount++;
                allRowErrors.addAll(prodErrors);
                productPreviews.add(new DynamicValuesPreviewResponse.ProductPreview(
                        displayCode, "FAILED", targetDtos, List.of(), prodErrors));
            }
        }

        Instant now = Instant.now(clock);
        Instant expiresAt = now.plus(properties.previewExpiry());
        UUID importBatchId = UUID.randomUUID();
        String safeFileName = sanitizeFileName(file.getOriginalFilename());

        DynamicValuesPreviewResponse.Summary summary = new DynamicValuesPreviewResponse.Summary(
                parsed.totalDataRows(),
                productPreviews.size(),
                validProductCount,
                failedProductCount,
                totalTargetBindings);

        String parsedPayloadJson = toJson(new ParsedBatchPayload(scopeType, scopeId, validCommitItems));
        String summaryJson = toJson(summary);
        String rowResultsJson = toJson(productPreviews);

        repository.insertPreviewBatch(new ImportBatchRepository.PreviewBatchInsert(
                importBatchId,
                "EXCEL",
                scopeType,
                scopeId,
                safeFileName,
                sha256Hex(bytes),
                bytes.length,
                parsed.totalDataRows(),
                productPreviews.size(),
                0,
                failedProductCount,
                parsedPayloadJson,
                summaryJson,
                rowResultsJson,
                expiresAt,
                currentUserId(),
                now));

        return new DynamicValuesPreviewResponse(
                importBatchId,
                scopeType,
                scopeId,
                safeFileName,
                expiresAt,
                summary,
                productPreviews,
                allRowErrors);
    }

    private List<ImportBatchRepository.ScopedProductRow> loadAndValidateScope(
            DynamicValuesScopeType scopeType, UUID scopeId) {
        if (scopeType == DynamicValuesScopeType.SC) {
            ImportBatchRepository.SizeCardScopeRow sc = repository.findSizeCardScope(scopeId)
                    .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scopeId));
            if (sc.status() != ScStatus.DRAFT_INTAKE && sc.status() != ScStatus.ACTIVE) {
                throw MasterDataErrors.businessRule(
                        "Cannot upload dynamic values for Size Card in status " + sc.status());
            }
            List<ImportBatchRepository.ScopedProductRow> rows = repository.findScopedProductsBySizeCard(scopeId);
            if (rows.isEmpty()) {
                throw MasterDataErrors.businessRule("Size Card has no products");
            }
            return rows;
        }

        ImportBatchRepository.PurchaseOrderScopeRow po = repository.findPurchaseOrderScope(scopeId)
                .orElseThrow(() -> MasterDataErrors.notFound("PurchaseOrder", scopeId));
        if (po.status() != PurchaseOrderStatus.ACTIVE) {
            throw MasterDataErrors.businessRule(
                    "Cannot upload dynamic values for cancelled Purchase Order");
        }
        List<ImportBatchRepository.ScopedProductRow> rows = repository.findScopedProductsByPurchaseOrder(scopeId);
        if (rows.isEmpty()) {
            throw MasterDataErrors.businessRule("Purchase Order has no non-cancelled Size Cards with products");
        }
        return rows;
    }

    private record ParamMatchResult(
            boolean valid,
            ImportBatchRepository.OperationParamLinkRow link,
            String errorCode,
            String errorMessage) {
    }

    @SuppressWarnings("unused")
    private ParamMatchResult matchParameterInOperation(
            String rawParameterName,
            String operationCode,
            List<ImportBatchRepository.OperationParamLinkRow> opLinks,
            Map<String, ImportBatchRepository.MasterParameterRow> paramByNormCode,
            Map<String, List<ImportBatchRepository.MasterParameterRow>> paramsByNormName) {

        String norm = ProductNameNormalizer.normalize(rawParameterName);
        List<ImportBatchRepository.OperationParamLinkRow> codeMatches = opLinks.stream()
                .filter(l -> ProductNameNormalizer.normalize(l.parameterCode()).equals(norm))
                .toList();
        ImportBatchRepository.OperationParamLinkRow matched = null;
        if (codeMatches.size() == 1) {
            matched = codeMatches.getFirst();
        } else {
            List<ImportBatchRepository.OperationParamLinkRow> nameMatches = opLinks.stream()
                    .filter(l -> ProductNameNormalizer.normalize(l.parameterName()).equals(norm))
                    .toList();
            if (nameMatches.size() == 1) {
                matched = nameMatches.getFirst();
            } else if (nameMatches.size() > 1) {
                return new ParamMatchResult(false, null, "DYNAMIC_PARAMETER_NAME_AMBIGUOUS",
                        "Multiple parameters share name '" + rawParameterName + "' on operation "
                                + operationCode + "; specify the exact parameter code");
            }
        }

        if (matched != null) {
            if (!matched.parameterActive()) {
                return new ParamMatchResult(false, null, "DYNAMIC_PARAMETER_INACTIVE",
                        "Parameter is inactive: " + matched.parameterCode());
            }
            if (!"DYNAMIC".equals(matched.kind())) {
                return new ParamMatchResult(false, null, "DYNAMIC_STATIC_PARAMETER_NOT_ALLOWED",
                        "Static parameter '" + matched.parameterCode()
                                + "' is pre-fixed in the operation and must not be in the Excel file");
            }
            if (!"NUMERIC".equals(matched.dataType())) {
                return new ParamMatchResult(false, null, "DYNAMIC_NON_NUMERIC_PARAMETER_NOT_ALLOWED",
                        "Parameter '" + matched.parameterCode() + "' has data type " + matched.dataType()
                                + "; only NUMERIC dynamic parameters can be imported");
            }
            return new ParamMatchResult(true, matched, null, null);
        }

        ImportBatchRepository.MasterParameterRow masterMatch = paramByNormCode.get(norm);
        if (masterMatch == null) {
            List<ImportBatchRepository.MasterParameterRow> byName = paramsByNormName.getOrDefault(norm, List.of());
            if (!byName.isEmpty()) {
                masterMatch = byName.getFirst();
            }
        }
        if (masterMatch == null) {
            return new ParamMatchResult(false, null, "DYNAMIC_PARAMETER_NOT_FOUND",
                    "Parameter not found in master data: " + rawParameterName);
        }
        if (!masterMatch.active()) {
            return new ParamMatchResult(false, null, "DYNAMIC_PARAMETER_INACTIVE",
                    "Parameter is inactive: " + masterMatch.code());
        }
        if (!"DYNAMIC".equals(masterMatch.kind())) {
            return new ParamMatchResult(false, null, "DYNAMIC_STATIC_PARAMETER_NOT_ALLOWED",
                    "Static parameter '" + masterMatch.code()
                            + "' is pre-fixed in the operation and must not be in the Excel file");
        }
        return new ParamMatchResult(false, null, "DYNAMIC_PARAMETER_NOT_IN_OPERATION",
                "Parameter '" + masterMatch.code() + "' is not linked to operation " + operationCode);
    }

    private static RuntimeException mapFileError(String code, String message) {
        return switch (code) {
            case "IMPORT_MISSING_COLUMN", "IMPORT_UNKNOWN_COLUMN",
                 "IMPORT_DUPLICATE_COLUMN", "IMPORT_ROW_LIMIT_EXCEEDED",
                 "IMPORT_NO_DATA_ROWS" -> MasterDataErrors.businessRule(code + ": " + message);
            default -> new ValidationException(code + ": " + message);
        };
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize dynamic values preview payload", ex);
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String sanitizeFileName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "dynamic-values.xlsx";
        }
        String name = raw.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = new String(name.trim().getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        return name.length() > 255 ? name.substring(0, 255) : name;
    }

    private static UUID currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user.userId();
        }
        throw new IllegalStateException("Authenticated user not found in SecurityContext");
    }
}
