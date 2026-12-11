package com.velan.production.vendor.internal.application;

import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.vendor.api.RmVendorDcConsumerPort;
import com.velan.production.vendor.api.domain.RmDcAttentionCode;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.RmDcLine;
import com.velan.production.vendor.internal.domain.RmDcLineResolver;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ProductCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ResolutionContext;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ScCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.StepCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.VendorCandidate;
import com.velan.production.vendor.internal.domain.RmDcResolution;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.AttentionItemPayload;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.RmTrackerInsert;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 35.5 PM resolution actions for RM {@code VENDOR_DC} attention items.
 */
@Service
public class RmVendorDcResolveService {

    private static final int MIN_DISMISS_NOTE_LENGTH = 10;
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private final RmVendorDcConsumerRepository repository;
    private final RmVendorDcConsumerPort consumerPort;
    private final RmDcLineResolver resolver;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Autowired
    public RmVendorDcResolveService(
            RmVendorDcConsumerRepository repository,
            RmVendorDcConsumerPort consumerPort,
            AuditService auditService,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                repository,
                consumerPort,
                new RmDcLineResolver(),
                auditService,
                transactionTemplateProvider != null ? transactionTemplateProvider.getIfAvailable() : null,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public RmVendorDcResolveService(
            RmVendorDcConsumerRepository repository,
            RmVendorDcConsumerPort consumerPort,
            RmDcLineResolver resolver,
            AuditService auditService,
            TransactionTemplate transactionTemplate,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.consumerPort = Objects.requireNonNull(consumerPort, "consumerPort must not be null");
        this.resolver = Objects.requireNonNull(resolver, "resolver must not be null");
        this.auditService = auditService;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public List<UUID> pickStep(UUID attentionId, UUID snapshotStepId, UUID actorId) {
        Objects.requireNonNull(snapshotStepId, "snapshotStepId must not be null");
        AttentionItemPayload item = loadOpenAttention(attentionId, RmDcAttentionCode.RM_DC_STEP_AMBIGUOUS);
        RmDcLine line = parseLine(item);
        Instant now = clock.instant();

        return runInTransaction(() -> {
            ResolutionContext ctx = loadContextForLine(line);
            ScCandidate sc = matchScOrThrow(line, ctx);
            ProductCandidate product = matchProductOrThrow(line, sc, ctx);
            StepCandidate step = ctx.vendorSteps().stream()
                    .filter(s -> Objects.equals(s.scProductId(), product.scProductId())
                            && Objects.equals(s.snapshotStepId(), snapshotStepId))
                    .findFirst()
                    .orElseThrow(() -> new BusinessRuleException(
                            "Step " + snapshotStepId + " is not a VENDOR step on product " + product.productName()));
            UUID vendorId = resolveOrCreateVendor(line, ctx, now);
            UUID trackerId = UUID.randomUUID();
            repository.insertRmTrackersBatch(List.of(buildTrackerInsert(
                    trackerId, sc.scId(), product.scProductId(), step.snapshotStepId(),
                    vendorId, line, line.dispatchedQuantity(), now)));
            repository.markAttentionResolved(attentionId, actorId, "PM picked VENDOR step " + step.operationName(), now);
            recordAudit(AuditAction.APPROVAL, "VENDOR_DC_ATTENTION", attentionId,
                    "PM picked step " + step.snapshotStepId() + " for DC " + line.dcNumber());
            return List.of(trackerId);
        });
    }

    public List<UUID> splitSet(
            UUID attentionId,
            int hmQty,
            int lmQty,
            UUID hmStepId,
            UUID lmStepId,
            UUID actorId) {
        AttentionItemPayload item = loadOpenAttention(attentionId, RmDcAttentionCode.RM_DC_SET_SPLIT_REQUIRED);
        RmDcLine line = parseLine(item);
        if (hmQty < 0 || lmQty < 0 || (hmQty + lmQty) != line.dispatchedQuantity()) {
            throw new BusinessRuleException(
                    "hmQty (" + hmQty + ") + lmQty (" + lmQty + ") must equal dispatchedQuantity ("
                            + line.dispatchedQuantity() + ")");
        }
        if (hmQty == 0 && lmQty == 0) {
            throw new BusinessRuleException("At least one set half quantity must be positive");
        }
        Instant now = clock.instant();

        return runInTransaction(() -> {
            ResolutionContext ctx = loadContextForLine(line);
            ScCandidate sc = matchScOrThrow(line, ctx);
            UUID vendorId = resolveOrCreateVendor(line, ctx, now);

            List<RmTrackerInsert> inserts = new ArrayList<>();
            List<UUID> createdIds = new ArrayList<>();

            if (hmQty > 0) {
                ProductCandidate hmProd = findSetHalf(sc.scId(), line.normalizedProductName() + "hm", ctx);
                UUID stepId = resolveSetHalfStep(hmProd, hmStepId, line, ctx);
                UUID id = UUID.randomUUID();
                inserts.add(buildTrackerInsert(id, sc.scId(), hmProd.scProductId(), stepId, vendorId, line, hmQty, now));
                createdIds.add(id);
            }
            if (lmQty > 0) {
                ProductCandidate lmProd = findSetHalf(sc.scId(), line.normalizedProductName() + "lm", ctx);
                UUID stepId = resolveSetHalfStep(lmProd, lmStepId, line, ctx);
                UUID id = UUID.randomUUID();
                inserts.add(buildTrackerInsert(id, sc.scId(), lmProd.scProductId(), stepId, vendorId, line, lmQty, now));
                createdIds.add(id);
            }

            repository.insertRmTrackersBatch(inserts);
            repository.markAttentionResolved(
                    attentionId, actorId, "PM split set DC: hm=" + hmQty + ", lm=" + lmQty, now);
            recordAudit(AuditAction.APPROVAL, "VENDOR_DC_ATTENTION", attentionId,
                    "PM split set DC " + line.dcNumber() + " (hm=" + hmQty + ", lm=" + lmQty + ")");
            return List.copyOf(createdIds);
        });
    }

    public List<UUID> importPreCutover(UUID attentionId, UUID actorId) {
        AttentionItemPayload item = loadOpenAttention(attentionId, RmDcAttentionCode.RM_DC_PRE_CUTOVER);
        RmDcLine line = parseLine(item);
        Instant now = clock.instant();

        return runInTransaction(() -> {
            ResolutionContext ctx = loadContextForLine(line);
            RmDcResolution res = resolver.resolve(line, ctx);
            if (!res.resolved()) {
                throw new BusinessRuleException(
                        "Cannot import pre-cutover DC: " + res.detail());
            }
            UUID vendorId = res.vendorAutoCreateNeeded()
                    ? repository.getOrCreateVendor(line.vendorCode(), line.vendorName(), now).vendorId()
                    : res.vendorId();
            UUID trackerId = UUID.randomUUID();
            repository.insertRmTrackersBatch(List.of(buildTrackerInsert(
                    trackerId, res.scId(), res.scProductId(), res.snapshotStepId(),
                    vendorId, line, line.dispatchedQuantity(), now)));
            repository.markAttentionResolved(attentionId, actorId, "PM imported pre-cutover DC", now);
            recordAudit(AuditAction.APPROVAL, "VENDOR_DC_ATTENTION", attentionId,
                    "PM imported pre-cutover DC " + line.dcNumber());
            return List.of(trackerId);
        });
    }

    public List<UUID> linkSc(UUID attentionId, UUID scId, UUID actorId) {
        Objects.requireNonNull(scId, "scId must not be null");
        AttentionItemPayload item = loadOpenAttention(attentionId, RmDcAttentionCode.RM_DC_SC_MATCH_NON_RM);
        RmDcLine line = parseLine(item);
        Instant now = clock.instant();

        return runInTransaction(() -> {
            ResolutionContext baseCtx = loadContextForLine(line);
            ScCandidate targetSc = baseCtx.scCandidates().stream()
                    .filter(s -> Objects.equals(s.scId(), scId))
                    .findFirst()
                    .orElseThrow(() -> new NotFoundException("Size Card not found: " + scId));
            ResolutionContext linkedCtx = new ResolutionContext(
                    List.of(new ScCandidate(targetSc.scId(), line.rmScId() != null ? line.rmScId() : "LINKED", targetSc.scNumber(), targetSc.cancelled())),
                    baseCtx.products(),
                    baseCtx.vendorSteps(),
                    baseCtx.vendors(),
                    baseCtx.openManualDcs());
            RmDcResolution res = resolver.resolve(line, linkedCtx);
            if (!res.resolved()) {
                throw new BusinessRuleException("Cannot link DC to SC " + targetSc.scNumber() + ": " + res.detail());
            }
            UUID vendorId = res.vendorAutoCreateNeeded()
                    ? repository.getOrCreateVendor(line.vendorCode(), line.vendorName(), now).vendorId()
                    : res.vendorId();
            UUID trackerId = UUID.randomUUID();
            repository.insertRmTrackersBatch(List.of(buildTrackerInsert(
                    trackerId, res.scId(), res.scProductId(), res.snapshotStepId(),
                    vendorId, line, line.dispatchedQuantity(), now)));
            repository.markAttentionResolved(attentionId, actorId, "PM linked DC to SC " + targetSc.scNumber(), now);
            recordAudit(AuditAction.APPROVAL, "VENDOR_DC_ATTENTION", attentionId,
                    "PM linked DC " + line.dcNumber() + " to SC " + targetSc.scNumber());
            return List.of(trackerId);
        });
    }

    public void dismiss(UUID attentionId, String note, UUID actorId) {
        if (note == null || note.trim().length() < MIN_DISMISS_NOTE_LENGTH) {
            throw new BusinessRuleException("Dismiss note must be at least " + MIN_DISMISS_NOTE_LENGTH + " characters");
        }
        AttentionItemPayload item = repository.findAttentionById(attentionId)
                .orElseThrow(() -> new NotFoundException("Attention item not found: " + attentionId));
        if (!"OPEN".equals(item.status())) {
            throw new BusinessRuleException("Only OPEN attention items can be dismissed");
        }
        Instant now = clock.instant();
        repository.markAttentionDismissed(attentionId, actorId, note.trim(), now);
        recordAudit(AuditAction.CANCELLATION, "VENDOR_DC_ATTENTION", attentionId, note.trim());
    }

    public boolean reEvaluate(UUID attentionId, UUID actorId) {
        return consumerPort.reEvaluateAttentionItem(attentionId, actorId);
    }

    private AttentionItemPayload loadOpenAttention(UUID attentionId, RmDcAttentionCode expectedCode) {
        Objects.requireNonNull(attentionId, "attentionId must not be null");
        AttentionItemPayload item = repository.findAttentionById(attentionId)
                .orElseThrow(() -> new NotFoundException("Attention item not found: " + attentionId));
        if (!"OPEN".equals(item.status())) {
            throw new BusinessRuleException("Attention item " + attentionId + " is not OPEN (status: " + item.status() + ")");
        }
        if (!expectedCode.name().equals(item.reasonCode())) {
            throw new BusinessRuleException(
                    "Expected reason " + expectedCode + " but found " + item.reasonCode());
        }
        return item;
    }

    private ResolutionContext loadContextForLine(RmDcLine line) {
        return repository.loadBatchResolutionContext(
                line.rmScId() != null ? List.of(line.rmScId()) : List.of(),
                List.of(line.sizeCardNo()));
    }

    private ScCandidate matchScOrThrow(RmDcLine line, ResolutionContext ctx) {
        return ctx.scCandidates().stream()
                .filter(s -> (line.rmScId() != null && line.rmScId().equals(s.rmScRef()))
                        || (s.scNumber() != null && s.scNumber().equalsIgnoreCase(line.sizeCardNo())))
                .findFirst()
                .orElseThrow(() -> new BusinessRuleException("Size Card not found for DC " + line.dcNumber()));
    }

    private ProductCandidate matchProductOrThrow(RmDcLine line, ScCandidate sc, ResolutionContext ctx) {
        return ctx.products().stream()
                .filter(p -> Objects.equals(p.scId(), sc.scId())
                        && RmDcLine.normalizeName(p.productName()).equals(line.normalizedProductName()))
                .findFirst()
                .orElseThrow(() -> new BusinessRuleException(
                        "Product '" + line.productName() + "' not found on SC " + sc.scNumber()));
    }

    private ProductCandidate findSetHalf(UUID scId, String normalizedHalfName, ResolutionContext ctx) {
        return ctx.products().stream()
                .filter(p -> Objects.equals(p.scId(), scId)
                        && RmDcLine.normalizeName(p.productName()).equals(normalizedHalfName))
                .findFirst()
                .orElseThrow(() -> new BusinessRuleException("Set half product not found: " + normalizedHalfName));
    }

    private UUID resolveSetHalfStep(ProductCandidate product, UUID explicitStepId, RmDcLine line, ResolutionContext ctx) {
        List<StepCandidate> steps = ctx.vendorSteps().stream()
                .filter(s -> Objects.equals(s.scProductId(), product.scProductId()))
                .toList();
        if (explicitStepId != null) {
            return steps.stream()
                    .filter(s -> Objects.equals(s.snapshotStepId(), explicitStepId))
                    .findFirst()
                    .map(s -> s.snapshotStepId())
                    .orElseThrow(() -> new BusinessRuleException(
                            "Step " + explicitStepId + " does not belong to " + product.productName()));
        }
        List<StepCandidate> byName = steps.stream()
                .filter(s -> RmDcLine.normalizeName(s.operationName()).equals(line.normalizedProcessName()))
                .toList();
        if (byName.size() == 1) {
            return byName.getFirst().snapshotStepId();
        }
        List<StepCandidate> unresolved = steps.stream().filter(s -> s.unresolved()).toList();
        if (unresolved.size() == 1) {
            return unresolved.getFirst().snapshotStepId();
        }
        throw new BusinessRuleException("Step selection required for set half " + product.productName());
    }

    private UUID resolveOrCreateVendor(RmDcLine line, ResolutionContext ctx, Instant now) {
        if (line.vendorCode() != null) {
            for (VendorCandidate v : ctx.vendors()) {
                if (v.vendorCode() != null && v.vendorCode().trim().equalsIgnoreCase(line.vendorCode())) {
                    return v.vendorId();
                }
            }
        }
        return repository.getOrCreateVendor(line.vendorCode(), line.vendorName(), now).vendorId();
    }

    private RmTrackerInsert buildTrackerInsert(
            UUID id,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID vendorId,
            RmDcLine line,
            int quantitySent,
            Instant now) {
        return new RmTrackerInsert(
                id,
                scId,
                scProductId,
                snapshotStepId,
                vendorId,
                line.dcNumber(),
                quantitySent,
                VendorDcStatus.NOT_RECEIVED,
                line.key().rmDcId(),
                line.key().rmDcLineKey(),
                line.receivedQuantity(),
                line.returnStatus(),
                line.dispatchedQuantity(),
                line.batchNo(),
                line.processName(),
                line.rmCreatedAt(),
                line.payloadHash(),
                now);
    }

    private RmDcLine parseLine(AttentionItemPayload item) {
        if (item.detailJson() == null || item.detailJson().isBlank()) {
            throw new BusinessRuleException("Attention item has no DC line context");
        }
        JsonNode node = JSON.readTree(item.detailJson());
        VendorReturnNotice notice = new VendorReturnNotice(
                textOrNull(node, "rmDcId"),
                textOrNull(node, "dcNumber"),
                textOrNull(node, "rmScId"),
                textOrNull(node, "sizeCardNo"),
                textOrNull(node, "rmDcLineKey"),
                textOrNull(node, "productName"),
                textOrNull(node, "vendorCode"),
                textOrNull(node, "vendorName"),
                textOrNull(node, "processName"),
                textOrNull(node, "batchNo"),
                node.path("dispatchedQuantity").asInt(),
                node.path("receivedQuantity").asInt(),
                VendorDcStatus.valueOf(node.path("returnStatus").asString()),
                node.hasNonNull("rmCreatedAt") ? Instant.parse(node.get("rmCreatedAt").asString()) : null);
        return RmDcLine.from(notice, textOrNull(node, "payloadHash"));
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode child = node.get(field);
        return child == null || child.isNull() ? null : child.asString();
    }

    private void recordAudit(AuditAction action, String entityType, UUID entityId, String reason) {
        if (auditService == null) {
            return;
        }
        auditService.record(new AuditEvent(action, "vendor", entityType, entityId, null, null, reason));
    }

    private <T> T runInTransaction(java.util.function.Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }
}
