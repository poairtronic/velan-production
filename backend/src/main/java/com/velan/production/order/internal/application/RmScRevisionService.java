package com.velan.production.order.internal.application;

import com.velan.production.integration.api.RmScContractDtos.RmScContractItem;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.RmScContractDtos.RmScContractTombstone;
import com.velan.production.integration.api.RmScInboxPort;
import com.velan.production.integration.api.RmScInboxPort.RmIntakeConfig;
import com.velan.production.integration.api.RmScInboxPort.RmPendingScEvent;
import com.velan.production.integration.api.RmScInboxPort.RmScSyncCursorState;
import com.velan.production.integration.api.RmScPollCompletedEvent;
import com.velan.production.integration.api.domain.RmTombstoneType;
import com.velan.production.order.internal.application.OrderRepository.ProductExtensionRow;
import com.velan.production.order.internal.application.OrderRepository.QuantityUpdate;
import com.velan.production.order.internal.application.OrderRepository.RelinkUpdate;
import com.velan.production.order.internal.application.OrderRepository.RmRevisionInsert;
import com.velan.production.order.internal.application.OrderRepository.RmRevisionScHeader;
import com.velan.production.order.internal.application.OrderRepository.RmSizeCardProductInsert;
import com.velan.production.order.internal.application.RmIntakeRepository.ActiveImportedRegistryRow;
import com.velan.production.order.internal.application.RmIntakeRepository.RmIntakeAttentionInsert;
import com.velan.production.order.internal.application.RmIntakeRepository.RmScRegistryEntry;
import com.velan.production.order.internal.application.RmIntakeRepository.RmScRegistryUpsert;
import com.velan.production.order.internal.application.RmRevisionPlanner.AppliedChange;
import com.velan.production.order.internal.application.RmRevisionPlanner.ApplyAutoConvertToSet;
import com.velan.production.order.internal.application.RmRevisionPlanner.ApplyNewItem;
import com.velan.production.order.internal.application.RmRevisionPlanner.ApplyPlan;
import com.velan.production.order.internal.application.RmRevisionPlanner.ApplyQuantityUpdate;
import com.velan.production.order.internal.application.RmRevisionPlanner.ApplyRelink;
import com.velan.production.order.internal.application.RmRevisionPlanner.FlaggedChange;
import com.velan.production.order.internal.application.RmRevisionPlanner.ProductMasterInfo;
import com.velan.production.order.internal.application.RmRevisionPlanner.ProductionScSnapshot;
import com.velan.production.order.internal.application.RmRevisionPlanner.StoredProductGroup;
import com.velan.production.order.internal.application.RmRevisionPlanner.StoredScProductRow;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import com.velan.production.order.internal.domain.RmAttentionFingerprint;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmAttentionSeverity;
import com.velan.production.order.internal.domain.RmRevisionSource;
import com.velan.production.order.internal.domain.RmRevisionStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.domain.SetHalf;
import com.velan.production.order.internal.domain.SizeCardHeader;
import com.velan.production.order.internal.domain.SizeCardProduct;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Applies Phase 18.5 diff-based RM revisions to already-imported Size Cards, records
 * {@code sc_revisions} proposals/history, and runs tombstone + LEGACY full-poll absence flagging.
 */
@Service
public class RmScRevisionService {

    public enum RevisionOutcome {
        APPLIED,
        PARTIAL_APPLIED,
        PROPOSED,
        HEADER_ONLY,
        NO_OP
    }

    private final RmScInboxPort inboxPort;
    private final RmIntakeRepository intakeRepository;
    private final OrderRepository orderRepository;
    private final RmProductResolver productResolver;
    private final RmScDiff rmScDiff;
    private final SetProductSplitter setProductSplitter;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RmScRevisionService(
            RmScInboxPort inboxPort,
            RmIntakeRepository intakeRepository,
            OrderRepository orderRepository,
            RmProductResolver productResolver,
            RmScDiff rmScDiff,
            SetProductSplitter setProductSplitter,
            AuditService auditService,
            ObjectProvider<TransactionTemplate> txTemplateProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this.inboxPort = Objects.requireNonNull(inboxPort, "inboxPort must not be null");
        this.intakeRepository = Objects.requireNonNull(intakeRepository, "intakeRepository must not be null");
        this.orderRepository = Objects.requireNonNull(orderRepository, "orderRepository must not be null");
        this.productResolver = Objects.requireNonNull(productResolver, "productResolver must not be null");
        this.rmScDiff = Objects.requireNonNull(rmScDiff, "rmScDiff must not be null");
        this.setProductSplitter = Objects.requireNonNull(setProductSplitter, "setProductSplitter must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.transactionTemplate = txTemplateProvider != null ? txTemplateProvider.getIfAvailable() : null;
        this.objectMapper = objectMapperProvider != null
                ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                : JsonMapper.builder().build();
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
    }

    public RevisionOutcome applyRevision(
            RmPendingScEvent event,
            RmScContractPayload payload,
            UUID importedScId) {
        Objects.requireNonNull(event, "event must not be null");
        Objects.requireNonNull(payload, "payload must not be null");
        Objects.requireNonNull(importedScId, "importedScId must not be null");
        return executeInTx(() -> applyRevisionInTx(event, payload, importedScId));
    }

    /**
     * Handles V1 deletion tombstones and LEGACY full-poll {@code last_seen_at} refresh + absence flagging.
     */
    public int handlePollCompletion(RmScPollCompletedEvent event) {
        if (event == null) {
            return 0;
        }
        return executeInTx(() -> {
            Instant now = clock.instant();
            int flagged = 0;

            if (!event.tombstones().isEmpty()) {
                flagged += processTombstones(event.tombstones(), now);
            }

            if (event.fullSnapshot()) {
                RmScSyncCursorState cursor = inboxPort.getSizeCardCursorState().orElse(null);
                if (cursor != null && cursor.baselineCompletedAt() != null) {
                    if (!event.seenRmScIds().isEmpty()) {
                        intakeRepository.refreshRegistryLastSeenBatch(event.seenRmScIds(), event.completedAt());
                    }
                    RmIntakeConfig config = inboxPort.getIntakeConfig();
                    List<ActiveImportedRegistryRow> imported = intakeRepository.findActiveImportedRegistryEntries();
                    List<RmIntakeAttentionInsert> absenceAlerts = new ArrayList<>();
                    for (ActiveImportedRegistryRow row : imported) {
                        if (RmAbsencePolicy.isAbsentBeyondGrace(
                                row.lastSeenAt(), event.pollStartedAt(), config.absenceGracePeriod())) {
                            Map<String, Object> detail = new LinkedHashMap<>();
                            detail.put("message", "Imported Size Card absent from RM full snapshot past grace period");
                            detail.put("lastSeenAt", row.lastSeenAt() != null ? row.lastSeenAt().toString() : null);
                            detail.put("fullPollStartedAt", event.pollStartedAt().toString());
                            detail.put("gracePeriodSeconds", config.absenceGracePeriod().toSeconds());
                            absenceAlerts.add(buildAttentionInsert(
                                    RmAttentionReasonCode.RM_SC_DELETED,
                                    RmAttentionSeverity.ERROR,
                                    row.rmScId(),
                                    row.importedScId(),
                                    null,
                                    row.scNumber(),
                                    detail,
                                    "ABSENT:" + row.rmScId(),
                                    now));
                        }
                    }
                    if (!absenceAlerts.isEmpty()) {
                        flagged += intakeRepository.insertAttentionBatchIgnoreConflicts(absenceAlerts);
                    }
                }
            }
            return flagged;
        });
    }

    private int processTombstones(List<RmScContractTombstone> tombstones, Instant now) {
        Set<String> rmScIds = new LinkedHashSet<>();
        for (RmScContractTombstone t : tombstones) {
            if (t.rmScId() != null && !t.rmScId().isBlank()) {
                rmScIds.add(t.rmScId());
            }
        }
        Map<String, RmScRegistryEntry> registryById = intakeRepository.findRegistryByRmScIds(rmScIds);
        List<RmIntakeAttentionInsert> inserts = new ArrayList<>();
        for (RmScContractTombstone t : tombstones) {
            RmScRegistryEntry reg = registryById.get(t.rmScId());
            if (reg == null || reg.importedScId() == null) {
                continue;
            }
            RmAttentionReasonCode code = t.tombstoneType() == RmTombstoneType.SC_DELETED
                    ? RmAttentionReasonCode.RM_SC_DELETED
                    : RmAttentionReasonCode.RM_ITEM_DELETED;
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("message", "RM tombstone " + t.tombstoneType() + " received");
            detail.put("deletedAt", t.deletedAt().toString());
            if (t.partName() != null) detail.put("partName", t.partName());
            if (t.reason() != null) detail.put("reason", t.reason());
            String detailKey = t.tombstoneType().name() + ":" + (t.rmItemId() != null ? t.rmItemId() : t.rmScId());
            inserts.add(buildAttentionInsert(
                    code,
                    RmAttentionSeverity.ERROR,
                    t.rmScId(),
                    reg.importedScId(),
                    t.rmItemId(),
                    t.scNumber() != null ? t.scNumber() : reg.scNumber(),
                    detail,
                    detailKey,
                    now));
        }
        return inserts.isEmpty() ? 0 : intakeRepository.insertAttentionBatchIgnoreConflicts(inserts);
    }

    private RevisionOutcome applyRevisionInTx(
            RmPendingScEvent event,
            RmScContractPayload payload,
            UUID scId) {
        Instant now = clock.instant();

        // Canonical lock order (Q5): sc_products ASC id -> sc_headers
        orderRepository.findScProductsOrdered(scId, true);
        SizeCardHeader sc = orderRepository.lockSizeCardForUpdate(scId).orElse(null);
        RmRevisionScHeader header = orderRepository.findRmRevisionScHeader(scId).orElse(null);
        if (sc == null || header == null) {
            inboxPort.markEventsConsumedBatch(List.of(event.id()), now);
            return RevisionOutcome.NO_OP;
        }

        if (sc.status() == ScStatus.CANCELLED || sc.status() == ScStatus.ARCHIVED) {
            upsertRegistryAndConsume(event, payload, scId, now);
            return RevisionOutcome.NO_OP;
        }

        // Q3: If hash already matches sc_headers.rm_content_hash, do not re-trigger
        if (header.rmContentHash() != null && header.rmContentHash().equals(event.payloadHash())) {
            upsertRegistryAndConsume(event, payload, scId, now);
            return RevisionOutcome.NO_OP;
        }

        // Q5: Re-read production start state under locks
        boolean productionStarted = sc.status() == ScStatus.ACTIVE
                && (orderRepository.hasPiecesForSizeCard(scId)
                        || orderRepository.hasStartedOperationsOnSizeCard(scId));

        List<StoredScProductRow> storedRows = orderRepository.findStoredScProductsForRevision(scId);
        ProductionScSnapshot snapshot = RmRevisionPlanner.buildSnapshot(
                scId,
                payload.rmScId(),
                header.scNumber(),
                header.poNumber() != null ? header.poNumber() : payload.poNumber(),
                productionStarted,
                storedRows);

        // Batch-load & lock product master rows for all incoming / derived hm/lm names
        Map<String, ProductMasterInfo> productMasterByNorm = loadProductMasterInfo(snapshot, payload);

        ApplyPlan plan = RmRevisionPlanner.plan(
                snapshot, payload, productMasterByNorm, rmScDiff, setProductSplitter);

        // Always update sc_headers RM metadata (Q1 line 9, Q3, Q4, Q6)
        orderRepository.updateRmSizeCardHeaderMetadata(
                scId, event.payloadHash(), payload.revisionNumber(), payload.status(), now);

        if (plan.headerOnly()) {
            upsertRegistryAndConsume(event, payload, scId, now);
            return RevisionOutcome.HEADER_ONLY;
        }

        if (plan.hasApplied()) {
            executeAppliedChanges(scId, payload, plan.appliedChanges(), now);
        }

        if (plan.hasFlagged()) {
            executeProposalAndAttention(scId, payload, plan.postStartProposal(), plan.flaggedChanges(), now);
        }

        upsertRegistryAndConsume(event, payload, scId, now);

        if (plan.hasApplied() && plan.hasFlagged()) {
            return RevisionOutcome.PARTIAL_APPLIED;
        }
        if (plan.hasApplied()) {
            return RevisionOutcome.APPLIED;
        }
        return RevisionOutcome.PROPOSED;
    }

    private void executeAppliedChanges(
            UUID scId,
            RmScContractPayload payload,
            List<AppliedChange> appliedChanges,
            Instant now) {
        List<RelinkUpdate> relinkUpdates = new ArrayList<>();
        List<QuantityUpdate> qtyUpdates = new ArrayList<>();
        List<UUID> rowsToDeleteForConvert = new ArrayList<>();
        List<RmIntakeValidator.ExpandedLine> linesToInsert = new ArrayList<>();
        List<Map<String, Object>> appliedDiffList = new ArrayList<>();

        for (AppliedChange change : appliedChanges) {
            switch (change) {
                case ApplyRelink relink -> {
                    for (StoredScProductRow row : relink.storedGroup().rows()) {
                        relinkUpdates.add(new RelinkUpdate(row.scProductId(), relink.newRmItemId()));
                    }
                    appliedDiffList.add(Map.of(
                            "changeType", "ITEM_RELINKED",
                            "productName", relink.storedGroup().baseProductName(),
                            "oldRmItemId", relink.storedGroup().rmItemId(),
                            "newRmItemId", relink.newRmItemId()));
                    auditService.record(
                            AuditEvent.of(
                                    AuditAction.UPDATE,
                                    "size_card_product",
                                    relink.storedGroup().rows().getFirst().scProductId().toString(),
                                    scId,
                                    Map.of("rmItemId", relink.storedGroup().rmItemId()),
                                    Map.of("rmItemId", relink.newRmItemId()),
                                    "RM item re-linked by normalized product name"),
                            AuditService.SYSTEM_ACTOR_ID,
                            "SYSTEM");
                }
                case ApplyQuantityUpdate qty -> {
                    StoredProductGroup g = qty.storedGroup();
                    if (g.isSet()) {
                        int halfQty = qty.newTotalQuantity() / 2;
                        for (StoredScProductRow row : g.rows()) {
                            qtyUpdates.add(new QuantityUpdate(row.scProductId(), halfQty));
                        }
                    } else {
                        qtyUpdates.add(new QuantityUpdate(g.rows().getFirst().scProductId(), qty.newTotalQuantity()));
                    }
                    appliedDiffList.add(Map.of(
                            "changeType", "ITEM_QUANTITY_CHANGED",
                            "rmItemId", qty.effectiveRmItemId(),
                            "productName", g.baseProductName(),
                            "oldQuantity", qty.oldTotalQuantity(),
                            "newQuantity", qty.newTotalQuantity()));
                    auditService.record(
                            AuditEvent.of(
                                    AuditAction.UPDATE,
                                    "size_card_product",
                                    g.rows().getFirst().scProductId().toString(),
                                    scId,
                                    Map.of("quantity", qty.oldTotalQuantity()),
                                    Map.of("quantity", qty.newTotalQuantity()),
                                    "RM revision quantity update"),
                            AuditService.SYSTEM_ACTOR_ID,
                            "SYSTEM");
                }
                case ApplyAutoConvertToSet convert -> {
                    for (StoredScProductRow row : convert.storedGroup().rows()) {
                        rowsToDeleteForConvert.add(row.scProductId());
                    }
                    linesToInsert.addAll(convert.splitLines());
                    appliedDiffList.add(Map.of(
                            "changeType", "ITEM_AUTO_CONVERTED_TO_SET",
                            "rmItemId", convert.effectiveRmItemId(),
                            "productName", convert.storedGroup().baseProductName(),
                            "oldQuantity", convert.oldQuantity(),
                            "newQuantity", convert.newTotalQuantity()));
                    auditService.record(
                            AuditEvent.of(
                                    AuditAction.DELETE,
                                    "size_card_product",
                                    convert.storedGroup().rows().getFirst().scProductId().toString(),
                                    scId,
                                    Map.of(
                                            "productName", convert.storedGroup().baseProductName(),
                                            "quantity", convert.oldQuantity(),
                                            "rmItemId", convert.effectiveRmItemId()),
                                    null,
                                    "Auto-converted plain RM item to set (HM/LM)"),
                            AuditService.SYSTEM_ACTOR_ID,
                            "SYSTEM");
                }
                case ApplyNewItem added -> {
                    linesToInsert.addAll(added.expandedLines());
                    appliedDiffList.add(Map.of(
                            "changeType", "ITEM_ADDED",
                            "rmItemId", added.rmItemId(),
                            "partName", added.partName(),
                            "isSet", added.isSet(),
                            "isExtension", added.isExtension()));
                }
            }
        }

        if (!relinkUpdates.isEmpty()) {
            orderRepository.updateScProductsRmItemIdBatch(scId, relinkUpdates, now);
        }
        if (!qtyUpdates.isEmpty()) {
            orderRepository.updateScProductsQuantityBatch(scId, qtyUpdates, now);
        }
        if (!rowsToDeleteForConvert.isEmpty()) {
            orderRepository.deleteScProductsByIdsBatch(scId, rowsToDeleteForConvert);
        }
        if (!linesToInsert.isEmpty()) {
            Map<String, ProductExtensionRow> prechecked = Map.of();
            Set<String> norms = new LinkedHashSet<>();
            for (RmIntakeValidator.ExpandedLine line : linesToInsert) {
                norms.add(line.normalizedName());
            }
            List<ProductExtensionRow> existing = orderRepository.lockProductsByNormalizedNamesForUpdate(norms);
            Map<String, ProductExtensionRow> existingByNorm = new LinkedHashMap<>();
            for (ProductExtensionRow row : existing) {
                existingByNorm.put(ProductNameNormalizer.normalize(row.name()), row);
            }
            prechecked = existingByNorm;
            Map<String, UUID> productIdsByNorm = productResolver.resolveAndCreateMissing(
                    payload.rmScId(), payload.scNumber(), scId, linesToInsert, prechecked, now);

            List<RmSizeCardProductInsert> inserts = new ArrayList<>(linesToInsert.size());
            for (RmIntakeValidator.ExpandedLine line : linesToInsert) {
                UUID productId = productIdsByNorm.get(line.normalizedName());
                SizeCardProduct scp = new SizeCardProduct(
                        UUID.randomUUID(), scId, productId, line.quantity(), 0L, now, now);
                inserts.add(new RmSizeCardProductInsert(scp, line.rmItemId(), line.setHalf()));
            }
            orderRepository.insertRmSizeCardProductsBatch(inserts);

            for (RmSizeCardProductInsert ins : inserts) {
                Map<String, Object> newVals = new LinkedHashMap<>();
                newVals.put("productId", ins.product().productId().toString());
                newVals.put("quantity", ins.product().quantity());
                newVals.put("rmItemId", ins.rmItemId());
                if (ins.setHalf() != null) {
                    newVals.put("setHalf", ins.setHalf().name());
                }
                AuditDiff.DiffResult diff = AuditDiff.of(null, newVals);
                auditService.record(
                        AuditEvent.of(
                                AuditAction.CREATE,
                                "size_card_product",
                                ins.product().id().toString(),
                                scId,
                                diff.oldValue(),
                                diff.newValue(),
                                "Applied from RM SC revision"),
                        AuditService.SYSTEM_ACTOR_ID,
                        "SYSTEM");
            }
        }

        int revNo = orderRepository.nextRevisionNumber(scId);
        String diffJson = objectMapper.writeValueAsString(Map.of(
                "applied", appliedDiffList,
                "rmStatus", payload.status()));
        orderRepository.insertRmRevision(new RmRevisionInsert(
                UUID.randomUUID(),
                scId,
                revNo,
                "Applied " + appliedChanges.size() + " RM revision change(s)",
                AuditService.SYSTEM_ACTOR_ID,
                now,
                payload.version(),
                RmRevisionSource.RM,
                RmRevisionStatus.APPLIED,
                diffJson,
                AuditService.SYSTEM_ACTOR_ID,
                now));
    }

    private void executeProposalAndAttention(
            UUID scId,
            RmScContractPayload payload,
            boolean postStartProposal,
            List<FlaggedChange> flaggedChanges,
            Instant now) {
        orderRepository.supersedeProposedRevisions(scId, AuditService.SYSTEM_ACTOR_ID, now);

        List<Map<String, Object>> proposedDiffList = new ArrayList<>(flaggedChanges.size());
        List<RmIntakeAttentionInsert> attentionInserts = new ArrayList<>(flaggedChanges.size());
        for (FlaggedChange fc : flaggedChanges) {
            Map<String, Object> diffEntry = new LinkedHashMap<>(fc.diffMetadata());
            diffEntry.put("reasonCode", fc.reasonCode().name());
            diffEntry.put("changeType", fc.changeType());
            diffEntry.put("detail", fc.detail());
            proposedDiffList.add(diffEntry);

            attentionInserts.add(buildAttentionInsert(
                    fc.reasonCode(),
                    RmAttentionSeverity.ERROR,
                    payload.rmScId(),
                    scId,
                    fc.rmItemId(),
                    fc.scNumber(),
                    diffEntry,
                    fc.changeType() + ":" + fc.detail(),
                    now));
        }

        int revNo = orderRepository.nextRevisionNumber(scId);
        String summary = postStartProposal
                ? "Post-start RM revision proposal (" + flaggedChanges.size() + " change(s))"
                : "RM revision changes requiring PM review (" + flaggedChanges.size() + " item(s))";
        String diffJson = objectMapper.writeValueAsString(Map.of(
                "postStart", postStartProposal,
                "rmStatus", payload.status(),
                "changes", proposedDiffList));

        orderRepository.insertRmRevision(new RmRevisionInsert(
                UUID.randomUUID(),
                scId,
                revNo,
                summary,
                AuditService.SYSTEM_ACTOR_ID,
                now,
                payload.version(),
                RmRevisionSource.RM,
                RmRevisionStatus.PROPOSED,
                diffJson,
                null,
                null));

        intakeRepository.insertAttentionBatchIgnoreConflicts(attentionInserts);
    }

    private Map<String, ProductMasterInfo> loadProductMasterInfo(
            ProductionScSnapshot snapshot,
            RmScContractPayload payload) {
        Set<String> candidateNorms = new LinkedHashSet<>();
        for (RmScContractItem item : payload.rmItems()) {
            if (item == null || item.partName() == null || item.partName().isBlank()) {
                continue;
            }
            String trimmed = item.partName().trim();
            candidateNorms.add(ProductNameNormalizer.normalize(trimmed));
            candidateNorms.add(ProductNameNormalizer.normalize(trimmed + " hm"));
            candidateNorms.add(ProductNameNormalizer.normalize(trimmed + " lm"));
        }
        for (StoredProductGroup g : snapshot.rmGroups()) {
            candidateNorms.add(ProductNameNormalizer.normalize(g.baseProductName()));
            candidateNorms.add(ProductNameNormalizer.normalize(g.baseProductName() + " hm"));
            candidateNorms.add(ProductNameNormalizer.normalize(g.baseProductName() + " lm"));
        }
        if (candidateNorms.isEmpty()) {
            return Map.of();
        }
        List<ProductExtensionRow> locked = orderRepository.lockProductsByNormalizedNamesForUpdate(candidateNorms);
        if (locked.isEmpty()) {
            return Map.of();
        }
        List<UUID> productIds = locked.stream().map(ProductExtensionRow::id).toList();
        Set<UUID> dynamicProductIds = orderRepository.findProductIdsWithDynamicValues(productIds);
        Map<String, ProductMasterInfo> map = new LinkedHashMap<>(locked.size());
        for (ProductExtensionRow row : locked) {
            map.put(
                    ProductNameNormalizer.normalize(row.name()),
                    new ProductMasterInfo(
                            row.id(), row.name(), row.active(), row.isExtension(),
                            dynamicProductIds.contains(row.id())));
        }
        return map;
    }

    private void upsertRegistryAndConsume(
            RmPendingScEvent event,
            RmScContractPayload payload,
            UUID importedScId,
            Instant now) {
        intakeRepository.upsertRegistryBatch(List.of(new RmScRegistryUpsert(
                payload.rmScId(),
                payload.scNumber(),
                payload.poNumber(),
                payload.status(),
                payload.version(),
                payload.updatedAt(),
                false,
                importedScId,
                event.payloadHash(),
                now)));
        inboxPort.markEventsConsumedBatch(List.of(event.id()), now);
    }

    private RmIntakeAttentionInsert buildAttentionInsert(
            RmAttentionReasonCode reasonCode,
            RmAttentionSeverity severity,
            String rmScId,
            UUID scId,
            String rmItemId,
            String scNumber,
            Map<String, Object> detailMap,
            String detailKey,
            Instant now) {
        String detailJson = objectMapper.writeValueAsString(detailMap == null ? Map.of() : detailMap);
        String fingerprint = RmAttentionFingerprint.compute(reasonCode, rmScId, rmItemId, scNumber, detailKey);
        return new RmIntakeAttentionInsert(
                UUID.randomUUID(),
                reasonCode,
                severity,
                rmScId,
                scId,
                rmItemId,
                scNumber,
                detailJson,
                fingerprint,
                now);
    }

    private <T> T executeInTx(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }
}
