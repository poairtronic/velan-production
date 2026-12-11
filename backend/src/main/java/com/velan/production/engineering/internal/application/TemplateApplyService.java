package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.TemplateApplyPreviewRequest;
import com.velan.production.engineering.api.TemplateApplyPreviewResponse;
import com.velan.production.engineering.api.TemplateApplyReportResponse;
import com.velan.production.engineering.api.TemplateApplySaveRequest;
import com.velan.production.engineering.internal.domain.InProgressProductSnapshot;
import com.velan.production.engineering.internal.domain.InProgressProductSnapshot.ProductOpStep;
import com.velan.production.engineering.internal.domain.OperationValidationInfo;
import com.velan.production.engineering.internal.domain.ProcessTemplate;
import com.velan.production.engineering.internal.domain.ProcessTemplateRepository;
import com.velan.production.engineering.internal.domain.ProcessTemplateStatus;
import com.velan.production.engineering.internal.domain.ProcessTemplateStep;
import com.velan.production.engineering.internal.domain.ProcessTemplateSummaryRecord;
import com.velan.production.engineering.internal.domain.TemplateApplyOutcome;
import com.velan.production.engineering.internal.domain.TemplateApplyReportItemRecord;
import com.velan.production.engineering.internal.domain.TemplateApplyReportRecord;
import com.velan.production.engineering.internal.domain.TemplateApplyRepository;
import com.velan.production.engineering.internal.domain.TemplateApplyVerdict;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.audit.MasterDataAuditSupport;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class TemplateApplyService {

    private static final String ENTITY_TEMPLATE = "PROCESS_TEMPLATE";
    private static final String ENTITY_SC_PRODUCT_FLOW = "SC_PRODUCT_FLOW";
    private static final Set<String> REPORT_SORT_FIELDS = Set.of("appliedAt");

    private final ProcessTemplateRepository templateRepository;
    private final TemplateApplyRepository applyRepository;
    private final AuditService auditService;
    private final Clock utcClock;
    private final TransactionTemplate requiresNewTx;

    public TemplateApplyService(
            ProcessTemplateRepository templateRepository,
            TemplateApplyRepository applyRepository,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider) {
        this.templateRepository = templateRepository;
        this.applyRepository = applyRepository;
        this.auditService = auditService;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
        PlatformTransactionManager txManager = txManagerProvider.getIfAvailable();
        if (txManager != null) {
            TransactionTemplate tt = new TransactionTemplate(txManager);
            tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.requiresNewTx = tt;
        } else {
            this.requiresNewTx = null;
        }
    }

    @Transactional(readOnly = true)
    public TemplateApplyPreviewResponse preview(UUID templateId, TemplateApplyPreviewRequest request) {
        ProcessTemplate current = requireTemplate(templateId).toDomain();
        if (!Objects.equals(current.version(), request.version())) {
            throw MasterDataErrors.staleVersion("ProcessTemplate", templateId);
        }
        validateOperations(current.status(), request.operationIds());

        List<InProgressProductSnapshot> snapshots = applyRepository.findInProgressProductsForTemplate(templateId);
        return buildPreview(templateId, current.version(), request.operationIds(), snapshots);
    }

    public TemplateApplyReportResponse saveWithApply(UUID templateId, TemplateApplySaveRequest request) {
        // Idempotent re-run check: if applyToExisting=true and this exact (templateId, previewToken) already succeeded, return saved report
        if (request.applyToExisting() && request.previewToken() != null && !request.previewToken().isBlank()) {
            Optional<TemplateApplyReportRecord> existing =
                    applyRepository.findReportByTemplateAndToken(templateId, request.previewToken().trim());
            if (existing.isPresent()) {
                return toReportResponse(existing.get(), true);
            }
        }

        ProcessTemplate current = requireTemplate(templateId).toDomain();
        if (!Objects.equals(current.version(), request.version())) {
            throw MasterDataErrors.staleVersion("ProcessTemplate", templateId);
        }

        String newName = request.name().trim();
        if (templateRepository.existsByNameIgnoreCase(newName, templateId)) {
            throw MasterDataErrors.duplicateName("ProcessTemplate", newName);
        }
        validateOperations(current.status(), request.operationIds());

        if (!request.applyToExisting()) {
            Instant now = utcClock.instant();
            ProcessTemplate updated = current.updateMetadata(newName, request.description(), now);
            List<ProcessTemplateStep> newSteps = buildSteps(templateId, request.operationIds());
            inNewTx(() -> {
                if (!templateRepository.updateTemplateWithVersion(updated, current.version())) {
                    throw MasterDataErrors.staleVersion("ProcessTemplate", templateId);
                }
                templateRepository.replaceAllSteps(templateId, newSteps);
                MasterDataAuditSupport.recordUpdate(
                        auditService,
                        ENTITY_TEMPLATE,
                        templateId,
                        Map.of("name", current.name(), "version", current.version()),
                        Map.of("name", updated.name(), "version", updated.version(),
                                "applyToExisting", false, "stepCount", newSteps.size()));
            });
            return new TemplateApplyReportResponse(
                    null, templateId, updated.version(), false, null,
                    currentActorId(), now, 0, 0, 0, 0, List.of());
        }

        if (request.previewToken() == null || request.previewToken().isBlank()) {
            throw MasterDataErrors.businessRule("previewToken is required when applyToExisting is true");
        }

        List<InProgressProductSnapshot> snapshots = applyRepository.findInProgressProductsForTemplate(templateId);
        TemplateApplyPreviewResponse preview = buildPreview(
                templateId, current.version(), request.operationIds(), snapshots);

        if (!preview.previewToken().equals(request.previewToken().trim())) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Preview is stale (template or product progress changed); re-run preview before applying");
        }

        for (InProgressProductSnapshot snap : snapshots) {
            if (applyRepository.hasPhase33OperationControls(snap.scProductId())) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Product " + snap.scProductId()
                                + " has Phase 33 operation controls (ADD/RESEQUENCE); use Phase 33 controls instead");
            }
        }

        Instant now = utcClock.instant();
        UUID actorId = currentActorId();
        UUID reportId = UUID.randomUUID();
        ProcessTemplate updatedTemplate = current.updateMetadata(newName, request.description(), now);
        List<ProcessTemplateStep> newSteps = buildSteps(templateId, request.operationIds());

        // Short tx 1: save template + steps + report header
        inNewTx(() -> {
            if (!templateRepository.updateTemplateWithVersion(updatedTemplate, current.version())) {
                throw MasterDataErrors.staleVersion("ProcessTemplate", templateId);
            }
            templateRepository.replaceAllSteps(templateId, newSteps);
            applyRepository.insertReportHeader(new TemplateApplyReportRecord(
                    reportId, templateId, updatedTemplate.version(), preview.previewToken(),
                    actorId, now, preview.totalCount(), 0, 0, 0, List.of()));
        });

        int updatedCount = 0;
        int skippedCount = 0;
        int failedCount = 0;
        List<TemplateApplyReportItemRecord> items = new ArrayList<>(preview.items().size());
        List<TemplateApplyReportItemRecord> preSkippedItems = new ArrayList<>();

        for (TemplateApplyPreviewResponse.Item pItem : preview.items()) {
            if (pItem.verdict() == TemplateApplyVerdict.SKIPPED) {
                TemplateApplyReportItemRecord rec = new TemplateApplyReportItemRecord(
                        UUID.randomUUID(), reportId, pItem.scId(), pItem.scNumber(),
                        pItem.scProductId(), pItem.productId(), pItem.productName(),
                        TemplateApplyOutcome.SKIPPED, pItem.maxStartedStepOrder(), pItem.reason());
                preSkippedItems.add(rec);
                items.add(rec);
                skippedCount++;
            }
        }
        if (!preSkippedItems.isEmpty()) {
            inNewTx(() -> applyRepository.batchInsertReportItems(preSkippedItems));
        }

        for (TemplateApplyPreviewResponse.Item pItem : preview.items()) {
            if (pItem.verdict() == TemplateApplyVerdict.SKIPPED) {
                continue;
            }

            try {
                TemplateApplyReportItemRecord rec = applySingleProductInShortTx(
                        reportId, templateId, pItem, newSteps);
                items.add(rec);
                if (rec.outcome() == TemplateApplyOutcome.UPDATED) {
                    updatedCount++;
                } else {
                    skippedCount++;
                }
            } catch (Exception ex) {
                String errReason = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                TemplateApplyReportItemRecord failRec = new TemplateApplyReportItemRecord(
                        UUID.randomUUID(), reportId, pItem.scId(), pItem.scNumber(),
                        pItem.scProductId(), pItem.productId(), pItem.productName(),
                        TemplateApplyOutcome.FAILED, pItem.maxStartedStepOrder(), errReason);
                inNewTx(() -> applyRepository.insertReportItem(failRec));
                items.add(failRec);
                failedCount++;
            }
        }

        final int finalUpdated = updatedCount;
        final int finalSkipped = skippedCount;
        final int finalFailed = failedCount;
        inNewTx(() -> {
            applyRepository.updateReportCounts(reportId, finalUpdated, finalSkipped, finalFailed);
            auditService.record(AuditEvent.of(
                    AuditAction.UPDATE,
                    ENTITY_TEMPLATE,
                    templateId.toString(),
                    null,
                    Map.of("version", current.version()),
                    Map.of("version", updatedTemplate.version(),
                            "reportId", reportId.toString(),
                            "totalCount", preview.totalCount(),
                            "updatedCount", finalUpdated,
                            "skippedCount", finalSkipped,
                            "failedCount", finalFailed),
                    "Applied template edit to existing in-progress products"));
        });

        return new TemplateApplyReportResponse(
                reportId,
                templateId,
                updatedTemplate.version(),
                true,
                preview.previewToken(),
                actorId,
                now,
                preview.totalCount(),
                updatedCount,
                skippedCount,
                failedCount,
                items.stream().map(TemplateApplyService::toReportItemResponse).toList());
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<TemplateApplyReportResponse> listReports(
            UUID templateId, Integer page, Integer size) {
        requireTemplate(templateId);
        PageQuery pq = MasterDataQuerySupport.buildPageQuery(page, size, null, REPORT_SORT_FIELDS);
        PageQuery.PageResult<TemplateApplyReportRecord> res = applyRepository.findReportsPage(templateId, pq);
        return new PageQuery.PageResult<>(
                res.items().stream().map(r -> toReportResponse(r, true)).toList(),
                res.page(), res.size(), res.totalElements(), res.totalPages());
    }

    @Transactional(readOnly = true)
    public TemplateApplyReportResponse getReport(UUID templateId, UUID reportId) {
        requireTemplate(templateId);
        TemplateApplyReportRecord rec = applyRepository.findReportById(templateId, reportId)
                .orElseThrow(() -> MasterDataErrors.notFound("TemplateApplyReport", reportId));
        return toReportResponse(rec, true);
    }

    private TemplateApplyReportItemRecord applySingleProductInShortTx(
            UUID reportId,
            UUID templateId,
            TemplateApplyPreviewResponse.Item pItem,
            List<ProcessTemplateStep> newSteps) {
        return inNewTxResult(() -> {
            Optional<InProgressProductSnapshot> lockedOpt =
                    applyRepository.lockAndLoadInProgressProduct(pItem.scProductId(), templateId);
            if (lockedOpt.isEmpty()) {
                TemplateApplyReportItemRecord skipRec = new TemplateApplyReportItemRecord(
                        UUID.randomUUID(), reportId, pItem.scId(), pItem.scNumber(),
                        pItem.scProductId(), pItem.productId(), pItem.productName(),
                        TemplateApplyOutcome.SKIPPED, pItem.maxStartedStepOrder(),
                        "Product completed or no longer in progress");
                applyRepository.insertReportItem(skipRec);
                return skipRec;
            }

            InProgressProductSnapshot snap = lockedOpt.get();
            List<UUID> newOpIds = newSteps.stream().map(s -> s.operationId()).toList();
            Evaluation eval = evaluateProduct(snap, newOpIds);
            if (eval.verdict() == TemplateApplyVerdict.SKIPPED) {
                TemplateApplyReportItemRecord skipRec = new TemplateApplyReportItemRecord(
                        UUID.randomUUID(), reportId, snap.scId(), snap.scNumber(),
                        snap.scProductId(), snap.productId(), snap.productName(),
                        TemplateApplyOutcome.SKIPPED, eval.maxStartedOrdinal(), eval.reason());
                applyRepository.insertReportItem(skipRec);
                return skipRec;
            }

            List<String> beforeOps = snap.operationSteps().stream()
                    .map(s -> s.operationOrdinal() + ":" + s.operationCode())
                    .toList();

            applyRepository.applyUnlockedTailToProduct(
                    snap.scId(), snap.scProductId(), templateId, eval.maxStartedOrdinal(), newSteps);

            auditService.record(AuditEvent.of(
                    AuditAction.UPDATE,
                    ENTITY_SC_PRODUCT_FLOW,
                    snap.scProductId().toString(),
                    snap.scId(),
                    Map.of("steps", beforeOps, "maxStartedStepOrder", eval.maxStartedOrdinal()),
                    Map.of("templateId", templateId.toString(),
                            "newStepCount", newSteps.size(),
                            "maxStartedStepOrder", eval.maxStartedOrdinal()),
                    "Template edit applied to unlocked steps"));

            TemplateApplyReportItemRecord okRec = new TemplateApplyReportItemRecord(
                    UUID.randomUUID(), reportId, snap.scId(), snap.scNumber(),
                    snap.scProductId(), snap.productId(), snap.productName(),
                    TemplateApplyOutcome.UPDATED, eval.maxStartedOrdinal(),
                    eval.maxStartedOrdinal() == 0
                            ? "All operation steps replaced (not started)"
                            : "Updated steps after locked prefix 1.." + eval.maxStartedOrdinal());
            applyRepository.insertReportItem(okRec);
            return okRec;
        });
    }

    public static TemplateApplyPreviewResponse buildPreview(
            UUID templateId,
            long templateVersion,
            List<UUID> newOperationIds,
            List<InProgressProductSnapshot> snapshots) {
        List<TemplateApplyPreviewResponse.Item> items = new ArrayList<>(snapshots.size());
        int applicableCount = 0;
        int skippedCount = 0;
        StringBuilder tokenInput = new StringBuilder();
        tokenInput.append(templateId).append('|').append(templateVersion).append('|');
        for (UUID opId : newOperationIds) {
            tokenInput.append(opId).append(',');
        }

        for (InProgressProductSnapshot snap : snapshots) {
            Evaluation eval = evaluateProduct(snap, newOperationIds);
            if (eval.verdict() == TemplateApplyVerdict.APPLICABLE) {
                applicableCount++;
            } else {
                skippedCount++;
            }
            items.add(new TemplateApplyPreviewResponse.Item(
                    snap.scId(),
                    snap.scNumber(),
                    snap.scProductId(),
                    snap.productId(),
                    snap.productName(),
                    eval.maxStartedOrdinal(),
                    eval.verdict(),
                    eval.reason()));

            tokenInput.append('|').append(snap.scProductId()).append(':').append(eval.maxStartedOrdinal())
                    .append(':').append(snap.hasPieces()).append(':');
            for (ProductOpStep s : snap.operationSteps()) {
                tokenInput.append(s.operationId()).append(',');
            }
        }

        String token = sha256Hex(tokenInput.toString());
        return new TemplateApplyPreviewResponse(
                templateId,
                templateVersion,
                token,
                items.size(),
                applicableCount,
                skippedCount,
                items);
    }

    public static Evaluation evaluateProduct(InProgressProductSnapshot snap, List<UUID> newOperationIds) {
        if (snap.hasPieces()) {
            return new Evaluation(0, TemplateApplyVerdict.SKIPPED, "PIECES_GENERATED");
        }
        List<ProductOpStep> opSteps = snap.operationSteps();
        int maxStarted = 0;
        for (ProductOpStep step : opSteps) {
            if (step.started() && step.operationOrdinal() > maxStarted) {
                maxStarted = step.operationOrdinal();
            }
        }
        if (maxStarted == 0) {
            return new Evaluation(0, TemplateApplyVerdict.APPLICABLE,
                    "Not started; all operation steps will be replaced");
        }
        if (newOperationIds.size() < maxStarted) {
            return new Evaluation(maxStarted, TemplateApplyVerdict.SKIPPED,
                    "New template has " + newOperationIds.size()
                            + " steps, fewer than max started step " + maxStarted);
        }
        for (int i = 0; i < maxStarted; i++) {
            UUID existingOp = opSteps.get(i).operationId();
            UUID proposedOp = newOperationIds.get(i);
            if (!Objects.equals(existingOp, proposedOp)) {
                return new Evaluation(maxStarted, TemplateApplyVerdict.SKIPPED,
                        "Locked prefix mismatch at position " + (i + 1)
                                + " (max started step: " + maxStarted + ")");
            }
        }
        return new Evaluation(maxStarted, TemplateApplyVerdict.APPLICABLE,
                "Locked prefix 1.." + maxStarted + " unchanged; only subsequent steps updated");
    }

    public record Evaluation(int maxStartedOrdinal, TemplateApplyVerdict verdict, String reason) {
    }

    private ProcessTemplateSummaryRecord requireTemplate(UUID templateId) {
        return templateRepository.findById(templateId)
                .orElseThrow(() -> MasterDataErrors.notFound("ProcessTemplate", templateId));
    }

    private void validateOperations(ProcessTemplateStatus status, List<UUID> operationIds) {
        if (status == ProcessTemplateStatus.ACTIVE && operationIds.isEmpty()) {
            throw MasterDataErrors.businessRule("An ACTIVE process template must have at least one step");
        }
        if (operationIds.isEmpty()) {
            return;
        }
        Set<UUID> uniqueIds = new HashSet<>(operationIds);
        Map<UUID, OperationValidationInfo> infos = templateRepository.findOperationValidationInfos(uniqueIds);
        for (UUID opId : uniqueIds) {
            OperationValidationInfo info = infos.get(opId);
            if (info == null) {
                throw MasterDataErrors.businessRule("Operation not found: " + opId);
            }
            if (!info.active()) {
                throw MasterDataErrors.businessRule("Operation is inactive and cannot be added: " + info.code());
            }
            if (info.effectiveParameterCount() <= 0) {
                throw MasterDataErrors.businessRule(
                        "Operation has no effective parameters (empty checklist): " + info.code());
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

    private void inNewTx(Runnable action) {
        if (requiresNewTx != null) {
            requiresNewTx.executeWithoutResult(status -> action.run());
        } else {
            action.run();
        }
    }

    private <T> T inNewTxResult(java.util.function.Supplier<T> action) {
        if (requiresNewTx != null) {
            return requiresNewTx.execute(status -> action.get());
        }
        return action.get();
    }

    private static UUID currentActorId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user.userId();
        }
        return new UUID(0L, 0L);
    }

    private static String sha256Hex(String input) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static TemplateApplyReportResponse toReportResponse(TemplateApplyReportRecord r, boolean applyToExisting) {
        return new TemplateApplyReportResponse(
                r.id(),
                r.templateId(),
                r.templateVersion(),
                applyToExisting,
                r.previewToken(),
                r.appliedBy(),
                r.appliedAt(),
                r.totalCount(),
                r.updatedCount(),
                r.skippedCount(),
                r.failedCount(),
                r.items().stream().map(TemplateApplyService::toReportItemResponse).toList());
    }

    private static TemplateApplyReportResponse.Item toReportItemResponse(TemplateApplyReportItemRecord i) {
        return new TemplateApplyReportResponse.Item(
                i.scId(),
                i.scNumber(),
                i.scProductId(),
                i.productId(),
                i.productName(),
                i.outcome(),
                i.maxStartedStepOrder(),
                i.reason());
    }
}
