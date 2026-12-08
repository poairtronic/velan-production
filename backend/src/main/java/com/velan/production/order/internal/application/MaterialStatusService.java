package com.velan.production.order.internal.application;

import com.velan.production.execution.api.DailyPriorityAutoClosePort;
import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.order.api.MaterialOverrideResponse;
import com.velan.production.order.api.MaterialReasonRequest;
import com.velan.production.order.api.MaterialRefreshResponse;
import com.velan.production.order.api.MaterialStatusResponse;
import com.velan.production.order.internal.domain.MaterialGateConstants;
import com.velan.production.order.internal.domain.MaterialReadinessEvaluator;
import com.velan.production.order.internal.domain.MaterialSource;
import com.velan.production.order.internal.domain.MaterialStatus;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.CorrelationIdFilter;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.ServiceUnavailableException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Service
public class MaterialStatusService {

    public record SnapshotApplyResult(int updatedProducts, int unblockedPieces) {
    }

    private final MaterialGateRepository repository;
    private final MaterialUnblockService unblockService;
    private final MaterialIssueGate materialIssueGate;
    private final DailyPriorityAutoClosePort dailyPriorityAutoClosePort;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public MaterialStatusService(
            MaterialGateRepository repository,
            MaterialUnblockService unblockService,
            MaterialIssueGate materialIssueGate,
            ObjectProvider<DailyPriorityAutoClosePort> dailyPriorityAutoClosePortProvider,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                repository,
                unblockService,
                materialIssueGate,
                dailyPriorityAutoClosePortProvider != null
                        ? dailyPriorityAutoClosePortProvider.getIfAvailable()
                        : null,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public MaterialStatusService(
            MaterialGateRepository repository,
            MaterialUnblockService unblockService,
            MaterialIssueGate materialIssueGate,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this(repository, unblockService, materialIssueGate, null,
                idempotencyService, auditService, objectMapper, clock);
    }

    public MaterialStatusService(
            MaterialGateRepository repository,
            MaterialUnblockService unblockService,
            MaterialIssueGate materialIssueGate,
            DailyPriorityAutoClosePort dailyPriorityAutoClosePort,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.unblockService = Objects.requireNonNull(unblockService, "unblockService must not be null");
        this.materialIssueGate = Objects.requireNonNull(materialIssueGate, "materialIssueGate must not be null");
        this.dailyPriorityAutoClosePort = dailyPriorityAutoClosePort;
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public SnapshotApplyResult applyRmSnapshot(UUID scId, List<MaterialIssueNotice> notices) {
        if (notices == null || notices.isEmpty()) {
            return new SnapshotApplyResult(0, 0);
        }
        List<MaterialGateRepository.LockedProductRow> products = repository.lockScProductsByIdOrder(scId);
        MaterialGateRepository.LockedSizeCardRow sc = repository.lockSizeCardHeader(scId).orElse(null);
        if (sc == null || sc.status() == ScStatus.CANCELLED || sc.status() == ScStatus.ARCHIVED) {
            return new SnapshotApplyResult(0, 0);
        }
        if (products.isEmpty()) {
            return new SnapshotApplyResult(0, 0);
        }

        List<UUID> allProductIds = products.stream().map(MaterialGateRepository.LockedProductRow::scProductId).toList();
        Map<UUID, MaterialGateRepository.MaterialStateRow> existingByProduct =
                repository.lockMaterialRowsByProductIds(allProductIds);

        Instant now = Instant.now(clock);
        List<MaterialGateRepository.MaterialUpsertRow> upserts = new ArrayList<>();
        List<UUID> issuedNodeIds = new ArrayList<>();
        List<UUID> pendingNodeIds = new ArrayList<>();
        int totalUnblocked = 0;

        for (MaterialIssueNotice notice : notices) {
            List<MaterialGateRepository.LockedProductRow> matched = matchProducts(products, notice);
            if (matched.isEmpty()) {
                continue;
            }
            BigDecimal requestedQty = resolveRequestedQty(notice, matched);
            String itemKey = nonBlankOr(notice.rmItemId(), matched.getFirst().productName());

            List<UUID> toUnblock = new ArrayList<>();
            boolean anyRmShowsLess = false;

            for (MaterialGateRepository.LockedProductRow prod : matched) {
                MaterialGateRepository.MaterialStateRow current = existingByProduct.get(prod.scProductId());
                MaterialStatus curStatus = current != null ? current.status() : null;
                MaterialSource curSource = current != null ? current.source() : null;

                MaterialReadinessEvaluator.EvaluationResult eval = MaterialReadinessEvaluator.evaluate(
                        requestedQty, notice.totalIssuedQty(), curStatus, curSource);

                boolean preserveManual = eval.status() == MaterialStatus.ISSUED
                        && eval.source() == MaterialSource.MANUAL;

                Instant issuedAt = preserveManual
                        ? current.issuedAt()
                        : (eval.status() == MaterialStatus.ISSUED
                                ? firstNonNull(notice.issuedAt(), current != null ? current.issuedAt() : null, now)
                                : null);

                upserts.add(new MaterialGateRepository.MaterialUpsertRow(
                        current != null ? current.id() : UUID.randomUUID(),
                        prod.scProductId(),
                        scId,
                        eval.status(),
                        eval.source(),
                        notice.issueRef(),
                        notice.totalIssuedQty(),
                        requestedQty,
                        issuedAt,
                        now,
                        preserveManual ? current.overrideBy() : null,
                        preserveManual ? current.overrideReason() : null,
                        current != null && preserveManual ? current.revokedBy() : null,
                        current != null && preserveManual ? current.revokedReason() : null,
                        current != null && preserveManual ? current.revokedAt() : null,
                        now));

                if (eval.status() == MaterialStatus.ISSUED) {
                    issuedNodeIds.add(prod.scProductId());
                    if (sc.status() == ScStatus.ACTIVE) {
                        toUnblock.add(prod.scProductId());
                    }
                } else {
                    pendingNodeIds.add(prod.scProductId());
                }

                if (eval.rmShowsLess()) {
                    anyRmShowsLess = true;
                }

                if (curStatus != eval.status() || curSource != eval.source()) {
                    AuditDiff.DiffResult diff = AuditDiff.of(
                            Map.of(
                                    "status", curStatus != null ? curStatus.name() : MaterialStatus.NOT_ISSUED.name(),
                                    "source", curSource != null ? curSource.name() : "NONE"),
                            Map.of(
                                    "status", eval.status().name(),
                                    "source", eval.source().name(),
                                    "issuedQty", notice.totalIssuedQty().toPlainString(),
                                    "requestedQty", requestedQty.toPlainString()));
                    auditService.record(AuditEvent.of(
                            AuditAction.STATUS_CHANGE,
                            "sc_product_material",
                            prod.scProductId().toString(),
                            scId,
                            diff.oldValue(),
                            diff.newValue(),
                            "RM material sync"));
                }
            }

            if (anyRmShowsLess) {
                String fp = sha256Hex("MATERIAL_REDUCED:" + scId + ":" + itemKey);
                String detailJson = toJson(Map.of(
                        "scId", scId.toString(),
                        "scNumber", sc.scNumber(),
                        "rmItemId", itemKey,
                        "issuedQty", notice.totalIssuedQty().toPlainString(),
                        "requestedQty", requestedQty.toPlainString()));
                repository.insertAttentionIfAbsent(
                        RmAttentionReasonCode.MATERIAL_REDUCED,
                        sc.rmScRef(),
                        scId,
                        notice.rmItemId(),
                        sc.scNumber(),
                        detailJson,
                        fp,
                        now);
            }

            if (!toUnblock.isEmpty()) {
                int unblocked = unblockService.unblockAlreadyLocked(
                        scId, toUnblock, AuditService.SYSTEM_ACTOR_ID, now, "RM material issued");
                totalUnblocked += unblocked;
                if (unblocked > 0) {
                    String fp = sha256Hex("MATERIAL_READY:" + scId + ":" + itemKey);
                    String detailJson = toJson(Map.of(
                            "scId", scId.toString(),
                            "scNumber", sc.scNumber(),
                            "rmItemId", itemKey,
                            "unblockedPieces", unblocked));
                    repository.insertAttentionIfAbsent(
                            RmAttentionReasonCode.MATERIAL_READY,
                            sc.rmScRef(),
                            scId,
                            notice.rmItemId(),
                            sc.scNumber(),
                            detailJson,
                            fp,
                            now);
                }
            }
        }

        if (!upserts.isEmpty()) {
            repository.upsertMaterialRows(upserts);
        }
        if (!issuedNodeIds.isEmpty()) {
            repository.syncRmNodeStatuses(scId, issuedNodeIds, "COMPLETED", AuditService.SYSTEM_ACTOR_ID, now);
        }
        if (!pendingNodeIds.isEmpty()) {
            repository.syncRmNodeStatuses(scId, pendingNodeIds, "PENDING", AuditService.SYSTEM_ACTOR_ID, now);
        }
        return new SnapshotApplyResult(upserts.size(), totalUnblocked);
    }

    @Transactional
    public MaterialOverrideResponse manualOverride(
            UUID scId, UUID scProductId, MaterialReasonRequest request, String idempotencyKey) {
        String key = requireIdempotencyKey(idempotencyKey);
        String reason = requireValidReason(request != null ? request.reason() : null);
        AuthenticatedUser actor = currentUser();
        String scopedKey = sha256Hex(actor.userId() + ":MAT_OVERRIDE:" + scId + ":" + scProductId + ":" + key);
        String requestHash = sha256Hex(scId + ":" + scProductId + ":" + reason);

        Optional<String> cached = beginIdempotency(scopedKey, requestHash);
        if (cached.isPresent()) {
            return fromJson(cached.get(), MaterialOverrideResponse.class);
        }

        List<MaterialGateRepository.LockedProductRow> products = repository.lockScProductsByIdOrder(scId);
        MaterialGateRepository.LockedSizeCardRow sc = repository.lockSizeCardHeader(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
        if (sc.status() == ScStatus.CANCELLED || sc.status() == ScStatus.ARCHIVED) {
            throw MasterDataErrors.businessRule(
                    "Cannot override material status for Size Card in status " + sc.status());
        }

        List<MaterialGateRepository.LockedProductRow> affected = findAffectedProducts(products, scProductId);
        List<UUID> affectedIds = affected.stream().map(MaterialGateRepository.LockedProductRow::scProductId).toList();
        Map<UUID, MaterialGateRepository.MaterialStateRow> existing = repository.lockMaterialRowsByProductIds(affectedIds);

        Instant now = Instant.now(clock);
        List<MaterialGateRepository.MaterialUpsertRow> upserts = new ArrayList<>(affected.size());
        for (MaterialGateRepository.LockedProductRow p : affected) {
            MaterialGateRepository.MaterialStateRow cur = existing.get(p.scProductId());
            upserts.add(new MaterialGateRepository.MaterialUpsertRow(
                    cur != null ? cur.id() : UUID.randomUUID(),
                    p.scProductId(),
                    scId,
                    MaterialStatus.ISSUED,
                    MaterialSource.MANUAL,
                    cur != null ? cur.rmIssueRef() : null,
                    cur != null ? cur.issuedQty() : null,
                    cur != null ? cur.requestedQty() : null,
                    now,
                    now,
                    actor.userId(),
                    reason,
                    null,
                    null,
                    null,
                    now));

            AuditDiff.DiffResult diff = AuditDiff.of(
                    Map.of("status", cur != null ? cur.status().name() : MaterialStatus.NOT_ISSUED.name()),
                    Map.of("status", MaterialStatus.ISSUED.name(), "source", MaterialSource.MANUAL.name()));
            auditService.record(AuditEvent.of(
                    AuditAction.STATUS_CHANGE,
                    "sc_product_material",
                    p.scProductId().toString(),
                    scId,
                    diff.oldValue(),
                    diff.newValue(),
                    reason));
        }
        repository.upsertMaterialRows(upserts);
        repository.syncRmNodeStatuses(scId, affectedIds, "COMPLETED", actor.userId(), now);

        int unblocked = 0;
        if (sc.status() == ScStatus.ACTIVE) {
            unblocked = unblockService.unblockForIssuedProducts(
                    scId, affectedIds, actor.userId(), now, "Manual material override: " + reason);
            if (unblocked > 0) {
                String itemKey = nonBlankOr(affected.getFirst().rmItemId(), affected.getFirst().scProductId().toString());
                repository.insertAttentionIfAbsent(
                        RmAttentionReasonCode.MATERIAL_READY,
                        sc.rmScRef(),
                        scId,
                        affected.getFirst().rmItemId(),
                        sc.scNumber(),
                        toJson(Map.of("scId", scId.toString(), "scNumber", sc.scNumber(), "unblockedPieces", unblocked)),
                        sha256Hex("MATERIAL_READY:" + scId + ":" + itemKey),
                        now);
            }
        }

        MaterialOverrideResponse response = new MaterialOverrideResponse(
                scId,
                affected.getFirst().rmItemId(),
                MaterialStatus.ISSUED.name(),
                MaterialSource.MANUAL.name(),
                unblocked,
                0,
                affected.stream()
                        .map(p -> new MaterialOverrideResponse.AffectedProductSummary(
                                p.scProductId(), p.productName(), p.setHalf()))
                        .toList());
        completeIdempotency(scopedKey, response);
        return response;
    }

    @Transactional
    public MaterialOverrideResponse revokeManualOverride(
            UUID scId, UUID scProductId, MaterialReasonRequest request, String idempotencyKey) {
        String key = requireIdempotencyKey(idempotencyKey);
        String reason = requireValidReason(request != null ? request.reason() : null);
        AuthenticatedUser actor = currentUser();
        String scopedKey = sha256Hex(actor.userId() + ":MAT_REVOKE:" + scId + ":" + scProductId + ":" + key);
        String requestHash = sha256Hex(scId + ":" + scProductId + ":" + reason);

        Optional<String> cached = beginIdempotency(scopedKey, requestHash);
        if (cached.isPresent()) {
            return fromJson(cached.get(), MaterialOverrideResponse.class);
        }

        List<MaterialGateRepository.LockedProductRow> products = repository.lockScProductsByIdOrder(scId);
        MaterialGateRepository.LockedSizeCardRow sc = repository.lockSizeCardHeader(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
        if (sc.status() != ScStatus.ACTIVE) {
            throw MasterDataErrors.businessRule(
                    "Manual material override revoke is only allowed on ACTIVE Size Cards (current: " + sc.status() + ")");
        }

        List<MaterialGateRepository.LockedProductRow> affected = findAffectedProducts(products, scProductId);
        List<UUID> affectedIds = affected.stream().map(MaterialGateRepository.LockedProductRow::scProductId).toList();
        Map<UUID, MaterialGateRepository.MaterialStateRow> existing = repository.lockMaterialRowsByProductIds(affectedIds);

        for (MaterialGateRepository.LockedProductRow p : affected) {
            MaterialGateRepository.MaterialStateRow cur = existing.get(p.scProductId());
            if (cur == null || cur.status() != MaterialStatus.ISSUED || cur.source() != MaterialSource.MANUAL) {
                throw MasterDataErrors.businessRule(
                        "Only MANUAL ISSUED material overrides can be revoked");
            }
        }
        if (repository.existsStartedOperationForProducts(scId, affectedIds)) {
            throw MasterDataErrors.businessRule(
                    "Cannot revoke material override because at least one operation has already started");
        }

        Instant now = Instant.now(clock);
        List<MaterialGateRepository.MaterialUpsertRow> upserts = new ArrayList<>(affected.size());
        for (MaterialGateRepository.LockedProductRow p : affected) {
            MaterialGateRepository.MaterialStateRow cur = existing.get(p.scProductId());
            upserts.add(new MaterialGateRepository.MaterialUpsertRow(
                    cur.id(),
                    p.scProductId(),
                    scId,
                    MaterialStatus.NOT_ISSUED,
                    MaterialSource.MANUAL,
                    cur.rmIssueRef(),
                    cur.issuedQty(),
                    cur.requestedQty(),
                    null,
                    now,
                    cur.overrideBy(),
                    cur.overrideReason(),
                    actor.userId(),
                    reason,
                    now,
                    now));

            AuditDiff.DiffResult diff = AuditDiff.of(
                    Map.of("status", MaterialStatus.ISSUED.name(), "source", MaterialSource.MANUAL.name()),
                    Map.of("status", MaterialStatus.NOT_ISSUED.name(), "revoked", true));
            auditService.record(AuditEvent.of(
                    AuditAction.STATUS_CHANGE,
                    "sc_product_material",
                    p.scProductId().toString(),
                    scId,
                    diff.oldValue(),
                    diff.newValue(),
                    "MATERIAL_GATE_REVOKED: " + reason));
        }
        repository.upsertMaterialRows(upserts);
        repository.syncRmNodeStatuses(scId, affectedIds, "PENDING", actor.userId(), now);

        List<UUID> revertedPieceIds = repository.revertInProductionPieces(scId, affectedIds, now);
        if (!revertedPieceIds.isEmpty()) {
            repository.insertPieceMaterialEventsBatch(
                    scId,
                    revertedPieceIds,
                    "MATERIAL_GATE_REVOKED",
                    "IN_PRODUCTION",
                    "AWAITING_MATERIAL",
                    actor.userId(),
                    now,
                    reason);
            repository.unreadyFirstOperations(scId, revertedPieceIds);
        }
        if (dailyPriorityAutoClosePort != null) {
            dailyPriorityAutoClosePort.closeForMaterialRevoke(
                    affectedIds, actor.userId(), MDC.get(CorrelationIdFilter.MDC_KEY));
        }

        MaterialOverrideResponse response = new MaterialOverrideResponse(
                scId,
                affected.getFirst().rmItemId(),
                MaterialStatus.NOT_ISSUED.name(),
                MaterialSource.MANUAL.name(),
                0,
                revertedPieceIds.size(),
                affected.stream()
                        .map(p -> new MaterialOverrideResponse.AffectedProductSummary(
                                p.scProductId(), p.productName(), p.setHalf()))
                        .toList());
        completeIdempotency(scopedKey, response);
        return response;
    }

    public MaterialRefreshResponse refreshFromRm(UUID scId) {
        MaterialGateRepository.LockedSizeCardRow sc = repository.findSizeCardHeaderReadOnly(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
        if (sc.status() == ScStatus.CANCELLED || sc.status() == ScStatus.ARCHIVED) {
            throw MasterDataErrors.businessRule(
                    "Cannot refresh material status for Size Card in status " + sc.status());
        }

        IntegrationResult<List<MaterialIssueNotice>> res = materialIssueGate.fetchMaterialIssuesSince(Instant.EPOCH);
        if (!res.isAvailable()) {
            throw new ServiceUnavailableException(
                    "RM material-issues endpoint is unavailable: " + res.message());
        }

        List<MaterialIssueNotice> matching = res.data().stream()
                .filter(n -> matchesSizeCard(sc, n))
                .toList();
        SnapshotApplyResult applied = applyRmSnapshot(scId, matching);
        return new MaterialRefreshResponse(
                scId, sc.scNumber(), matching.size(), applied.updatedProducts(), applied.unblockedPieces());
    }

    @Transactional(readOnly = true)
    public MaterialStatusResponse getMaterialStatus(UUID scId) {
        MaterialGateRepository.LockedSizeCardRow sc = repository.findSizeCardHeaderReadOnly(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
        List<MaterialGateRepository.MaterialReadRow> rows = repository.findMaterialReadRows(scId);
        Map<UUID, MaterialGateRepository.PieceGateCounts> countsByProduct = repository.countPiecesByGateStatus(scId);

        List<MaterialStatusResponse.ProductMaterialStatus> products = new ArrayList<>(rows.size());
        for (MaterialGateRepository.MaterialReadRow r : rows) {
            MaterialGateRepository.PieceGateCounts counts =
                    countsByProduct.getOrDefault(r.scProductId(), new MaterialGateRepository.PieceGateCounts(0, 0));
            boolean rmShowsLess = r.status() == MaterialStatus.ISSUED
                    && r.issuedQty() != null
                    && r.requestedQty() != null
                    && r.issuedQty().compareTo(r.requestedQty()) < 0;
            products.add(new MaterialStatusResponse.ProductMaterialStatus(
                    r.scProductId(),
                    r.productName(),
                    r.quantity(),
                    r.rmItemId(),
                    r.setHalf(),
                    r.status().name(),
                    r.source() != null ? r.source().name() : null,
                    r.issuedQty(),
                    r.requestedQty(),
                    r.rmIssueRef(),
                    r.issuedAt(),
                    r.lastCheckedAt(),
                    r.overrideBy(),
                    r.overrideByName(),
                    r.overrideReason(),
                    r.revokedBy(),
                    r.revokedByName(),
                    r.revokedReason(),
                    r.revokedAt(),
                    rmShowsLess,
                    counts.awaitingMaterial(),
                    counts.inProduction()));
        }
        return new MaterialStatusResponse(sc.scId(), sc.scNumber(), sc.status().name(), List.copyOf(products));
    }

    private static List<MaterialGateRepository.LockedProductRow> findAffectedProducts(
            List<MaterialGateRepository.LockedProductRow> products, UUID targetScProductId) {
        MaterialGateRepository.LockedProductRow target = products.stream()
                .filter(p -> p.scProductId().equals(targetScProductId))
                .findFirst()
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", targetScProductId));
        if (target.rmItemId() == null || target.rmItemId().isBlank()) {
            return List.of(target);
        }
        String rmItemId = target.rmItemId().trim();
        return products.stream()
                .filter(p -> p.rmItemId() != null && p.rmItemId().trim().equals(rmItemId))
                .toList();
    }

    private static List<MaterialGateRepository.LockedProductRow> matchProducts(
            List<MaterialGateRepository.LockedProductRow> products, MaterialIssueNotice notice) {
        if (notice.rmItemId() != null && !notice.rmItemId().isBlank()) {
            String rmItemId = notice.rmItemId().trim();
            List<MaterialGateRepository.LockedProductRow> byItemId = products.stream()
                    .filter(p -> p.rmItemId() != null && p.rmItemId().trim().equals(rmItemId))
                    .toList();
            if (!byItemId.isEmpty()) {
                return byItemId;
            }
        }
        String normName = notice.productName().trim().toLowerCase();
        return products.stream()
                .filter(p -> p.productName().trim().toLowerCase().equals(normName))
                .toList();
    }

    private static BigDecimal resolveRequestedQty(
            MaterialIssueNotice notice, List<MaterialGateRepository.LockedProductRow> matched) {
        if (notice.requestedQty() != null && notice.requestedQty().signum() > 0) {
            return notice.requestedQty();
        }
        int sum = matched.stream().mapToInt(MaterialGateRepository.LockedProductRow::quantity).sum();
        return BigDecimal.valueOf(Math.max(1, sum));
    }

    private static boolean matchesSizeCard(MaterialGateRepository.LockedSizeCardRow sc, MaterialIssueNotice n) {
        if (sc.rmScRef() != null && n.rmScId() != null && sc.rmScRef().equalsIgnoreCase(n.rmScId().trim())) {
            return true;
        }
        return sc.scNumber().trim().equalsIgnoreCase(n.scNumber().trim());
    }

    private static String requireIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
        return key.trim();
    }

    private static String requireValidReason(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.length() < MaterialGateConstants.MIN_REASON_LENGTH) {
            throw new ValidationException(
                    "reason must be at least " + MaterialGateConstants.MIN_REASON_LENGTH + " non-whitespace characters");
        }
        return trimmed;
    }

    private Optional<String> beginIdempotency(String scopedKey, String requestHash) {
        if (idempotencyService == null) {
            throw new IllegalStateException("IdempotencyService bean is required");
        }
        return idempotencyService.begin(scopedKey, requestHash);
    }

    private void completeIdempotency(String scopedKey, Object response) {
        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, toJson(response));
        }
    }

    private AuthenticatedUser currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser u) {
            return u;
        }
        return new AuthenticatedUser(AuditService.SYSTEM_ACTOR_ID, "SYSTEM", List.of("SYSTEM"), false);
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize JSON", ex);
        }
    }

    private <T> T fromJson(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize JSON", ex);
        }
    }

    private static String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String nonBlankOr(String primary, String fallback) {
        return (primary != null && !primary.isBlank()) ? primary.trim() : fallback;
    }

    private static Instant firstNonNull(Instant a, Instant b, Instant c) {
        if (a != null) {
            return a;
        }
        return b != null ? b : c;
    }
}
