package com.velan.production.vendor.internal.application;

import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallOutcome;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteDcLine;
import com.velan.production.integration.api.RmVendorRequestDtos.RmReworkCycleRemote;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.quality.api.VendorQcFinalizerPort;
import com.velan.production.quality.api.VendorQcFinalizerPort.FinalizedPieceVerdict;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.vendor.api.VendorReturnQcBridgePort;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service("vendorRequestReturnQcService")
public class VendorReturnQcService implements VendorReturnQcBridgePort {

    private static final Logger log = LoggerFactory.getLogger(VendorReturnQcService.class);
    private static final String VERDICT_EVENT_TYPE = "RM_VENDOR_QC_VERDICT";
    private static final int MAX_ERROR_LENGTH = 500;
    private static final Duration STALE_IN_FLIGHT_AFTER = Duration.ofMinutes(2);
    private static final List<Duration> RETRY_DELAYS = List.of(
            Duration.ofSeconds(10),
            Duration.ofSeconds(30),
            Duration.ofMinutes(2),
            Duration.ofMinutes(5));

    private final NamedParameterJdbcTemplate jdbc;
    private final RmVendorRequestPort rmPort;
    private final ObjectProvider<VendorQcFinalizerPort> finalizerProvider;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;

    public VendorReturnQcService(
            NamedParameterJdbcTemplate jdbc,
            ObjectProvider<RmVendorRequestPort> rmPortProvider,
            ObjectProvider<VendorQcFinalizerPort> finalizerProvider,
            ObjectMapper objectMapper,
            ObjectProvider<PlatformTransactionManager> txManagerProvider) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc must not be null");
        this.rmPort = rmPortProvider.getIfAvailable();
        this.finalizerProvider = finalizerProvider;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        PlatformTransactionManager tm = txManagerProvider.getIfAvailable();
        this.txTemplate = tm != null ? new TransactionTemplate(tm) : null;
    }

    @Override
    public boolean isReturnQcEnabled() {
        return rmPort != null && rmPort.isReturnQcEnabled();
    }

    @Override
    public boolean isV2Enabled() {
        return rmPort != null && rmPort.isV2Enabled();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, VendorOpInfo> lookupVendorOpInfo(List<UUID> pieceOperationIds) {
        if (pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return Map.of();
        }
        List<VendorOpInfo> rows = jdbc.query("""
                SELECT po.id AS piece_operation_id,
                       vm.id AS vendor_mark_id,
                       vm.request_id,
                       vm.verification_mode,
                       COALESCE(vrdl.dc_number, vm.dc_number) AS dc_number,
                       COALESCE(vrdl.vendor_name, v.name) AS vendor_name,
                       vqv.apply_status,
                       vqv.verdict,
                       vqv.remark,
                       COALESCE(vqv.differs_from_rm, FALSE) AS differs_from_rm
                FROM piece_operations po
                JOIN vendor_marks vm ON vm.id = po.vendor_mark_id
                JOIN vendors v ON v.id = vm.vendor_id
                LEFT JOIN vendor_return_trip_pieces vrtp ON vrtp.piece_operation_id = po.id
                LEFT JOIN vendor_return_trips vrt ON vrt.id = vrtp.trip_id
                LEFT JOIN vendor_request_dc_lines vrdl
                  ON vrdl.request_id = vm.request_id
                 AND vrdl.dc_item_id = vrt.dc_item_id
                LEFT JOIN vendor_qc_verdicts vqv
                  ON vqv.piece_operation_id = po.id
                 AND vqv.apply_status <> 'CLEARED'
                WHERE po.id IN (:ids)
                  AND vm.request_id IS NOT NULL
                """, new MapSqlParameterSource("ids", pieceOperationIds),
                (rs, i) -> new VendorOpInfo(
                        rs.getObject("piece_operation_id", UUID.class),
                        rs.getObject("vendor_mark_id", UUID.class),
                        rs.getObject("request_id", UUID.class),
                        rs.getString("verification_mode"),
                        rs.getString("dc_number"),
                        rs.getString("vendor_name"),
                        rs.getString("apply_status"),
                        rs.getString("verdict"),
                        rs.getString("remark"),
                        rs.getBoolean("differs_from_rm")));
        Map<UUID, VendorOpInfo> map = new LinkedHashMap<>();
        for (VendorOpInfo r : rows) {
            map.put(r.pieceOperationId(), r);
        }
        return map;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, VendorOpInfo> lookupVendorOpInfoForStep(UUID scProductId, UUID snapshotStepId) {
        if (scProductId == null || snapshotStepId == null) {
            return Map.of();
        }
        List<UUID> ids = jdbc.queryForList("""
                SELECT po.id
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                WHERE p.sc_product_id = :scProductId
                  AND po.snapshot_step_id = :snapshotStepId
                  AND po.vendor_mark_id IS NOT NULL
                """, new MapSqlParameterSource()
                .addValue("scProductId", scProductId)
                .addValue("snapshotStepId", snapshotStepId), UUID.class);
        return lookupVendorOpInfo(ids);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void recordSingleSubmission(
            UUID vendorMarkId,
            UUID requestId,
            UUID scId,
            UUID pieceOperationId,
            UUID pieceId,
            String verdict,
            String remark,
            UUID actorId,
            Instant now) {
        // B2: SINGLE verification QC happens only in RM; Production never submits or sends a verdict to RM.
        throw new ValidationException("QC for Single verification vendor requests is performed in RM only.");
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void recordDualSubmission(
            UUID vendorMarkId,
            UUID requestId,
            UUID scId,
            UUID pieceOperationId,
            UUID pieceId,
            String verdict,
            String remark,
            UUID actorId,
            Instant now) {
        throw new ValidationException("DUAL mode has been removed. Use Production QC (ON) or RM QC (OFF).");
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void recordV2BatchSubmissions(
            UUID vendorMarkId,
            UUID requestId,
            UUID scId,
            String qcMode,
            List<V2PieceVerdictSubmission> submissions,
            UUID actorId,
            Instant now) {
        if (submissions == null || submissions.isEmpty()) {
            return;
        }
        if (!isV2Enabled()) {
            throw new IllegalStateException(
                    "VENDOR_DC_V2_ENABLED is false; cannot record or send Production QC verdict to RM.");
        }
        String mode = qcMode == null ? "" : qcMode.trim().toUpperCase();
        if (!"PRODUCTION".equals(mode)) {
            throw new ValidationException("Production QC verdict submission requires PRODUCTION (ON) mode");
        }

        int origPassedCount = 0;
        int origFailedCount = 0;
        int enqueuedPassCount = 0;
        List<V2PieceVerdictSubmission> failedSubs = new ArrayList<>();
        StringBuilder combinedRemarks = new StringBuilder();
        Map<String, List<V2PieceVerdictSubmission>> subsByDcItem = new LinkedHashMap<>();
        Map<String, UUID> tripByPoId = new LinkedHashMap<>();
        java.util.Set<UUID> reworkPoIds = new java.util.HashSet<>();
        java.util.Set<UUID> duplicateReworkPoIds = new java.util.HashSet<>();

        for (V2PieceVerdictSubmission sub : submissions) {
            Map<String, Object> tripInfo = findTripInfoForPieceOp(sub.pieceOperationId());
            UUID tripId = tripInfo != null ? (UUID) tripInfo.get("trip_id") : null;
            String rawDcItemId = tripInfo != null ? (String) tripInfo.get("dc_item_id") : null;
            String dcItemId = resolveDcItemIdForVerdict(requestId, rawDcItemId);
            if (dcItemId == null) {
                throw new ValidationException(
                        "Cannot record/send QC verdict without dcItemId for request " + requestId
                                + " (pieceOperationId=" + sub.pieceOperationId() + ")");
            }
            tripByPoId.put(sub.pieceOperationId().toString(), tripId);

            boolean isPass = "PASS".equalsIgnoreCase(sub.verdict());
            String remark = blankToNull(sub.remark());

            // S3 C6 (3A): If this piece came back from a rework cycle, update that cycle piece only.
            int rwUpdated = jdbc.update("""
                    UPDATE vendor_rework_cycle_pieces
                    SET verdict = :verdict,
                        remark = COALESCE(:remark, remark),
                        decided_by = :actorId,
                        decided_at = :now
                    WHERE piece_operation_id = :poId
                      AND verdict IS NULL
                    """, new MapSqlParameterSource()
                    .addValue("poId", sub.pieceOperationId())
                    .addValue("verdict", isPass ? "PASS" : "FAIL")
                    .addValue("remark", remark)
                    .addValue("actorId", actorId)
                    .addValue("now", Timestamp.from(now)));
            boolean isRework = rwUpdated > 0;
            if (isRework) {
                reworkPoIds.add(sub.pieceOperationId());
            } else {
                Integer existingRw = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM vendor_rework_cycle_pieces WHERE piece_operation_id = :poId",
                        new MapSqlParameterSource("poId", sub.pieceOperationId()),
                        Integer.class);
                if (existingRw != null && existingRw > 0) {
                    // Duplicate submission on an already-decided rework piece: do not double-count or re-send PASS.
                    duplicateReworkPoIds.add(sub.pieceOperationId());
                    continue;
                }
            }

            subsByDcItem.computeIfAbsent(dcItemId, k -> new ArrayList<>()).add(sub);

            if (isRework) {
                // Keep prior verdict history while satisfying uq_vqv_active_piece_op (apply_status <> 'CLEARED').
                jdbc.update("""
                        UPDATE vendor_qc_verdicts
                        SET apply_status = 'CLEARED'
                        WHERE piece_operation_id = :poId
                          AND apply_status <> 'CLEARED'
                        """, new MapSqlParameterSource("poId", sub.pieceOperationId()));
            }

            jdbc.update("""
                    INSERT INTO vendor_qc_verdicts (
                        id, piece_operation_id, piece_id, vendor_mark_id, request_id, trip_id,
                        verification_mode, verdict, remark, rm_verdict_id,
                        apply_status, differs_from_rm, submitted_by, submitted_at, applied_at, dc_item_id,
                        rm_verdict_action, rm_verdict_sent_at
                    ) VALUES (
                        :id, :poId, :pieceId, :markId, :reqId, :tripId,
                        :mode, :verdict, :remark, NULL,
                        'APPLIED', FALSE, :actorId, :now, :now, :dcItemId,
                        :rmAction, :rmSentAt
                    )
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("poId", sub.pieceOperationId())
                    .addValue("pieceId", sub.pieceId())
                    .addValue("markId", vendorMarkId)
                    .addValue("reqId", requestId)
                    .addValue("tripId", tripId)
                    .addValue("mode", mode)
                    .addValue("verdict", isPass ? "PASS" : "FAIL")
                    .addValue("remark", remark)
                    .addValue("actorId", actorId)
                    .addValue("now", Timestamp.from(now))
                    .addValue("dcItemId", dcItemId)
                    // S4: PASS sends immediately; FAIL is held (NULL) until PM picks one of the 4 options.
                    .addValue("rmAction", isPass ? "PASS" : null)
                    .addValue("rmSentAt", isPass ? Timestamp.from(now) : null));

            if (isPass) {
                enqueuedPassCount++;
                if (!isRework) {
                    origPassedCount++;
                }
            } else {
                if (!isRework) {
                    origFailedCount++;
                }
                failedSubs.add(sub);
                if (remark != null) {
                    if (combinedRemarks.length() > 0) {
                        combinedRemarks.append("; ");
                    }
                    combinedRemarks.append(remark);
                }
            }
        }

        if (origPassedCount > 0 || origFailedCount > 0 || enqueuedPassCount > 0) {
            // S3 C6 (3A): Rework cycle verdicts never increment original settled_prod_* counts.
            jdbc.update("""
                    UPDATE vendor_marks
                    SET settled_prod_passed_qty = settled_prod_passed_qty + :pp,
                        settled_prod_rejected_qty = settled_prod_rejected_qty + :pr,
                        verdict_send_status = CASE WHEN :ep > 0 THEN 'PENDING' ELSE verdict_send_status END,
                        verdict_send_error = CASE WHEN :ep > 0 THEN NULL ELSE verdict_send_error END,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource()
                    .addValue("markId", vendorMarkId)
                    .addValue("pp", origPassedCount)
                    .addValue("pr", origFailedCount)
                    .addValue("ep", enqueuedPassCount));
        }

        // S4: Enqueue PASS verdict event(s) immediately per DC line (action=PASS, quantity=grpPass).
        // R2-BUG-16: Send rework PASS verdicts individually with reworkRef so RM settles the exact cycle.
        for (Map.Entry<String, List<V2PieceVerdictSubmission>> entry : subsByDcItem.entrySet()) {
            String dcItemId = entry.getKey().isEmpty() ? null : entry.getKey();
            int origGrpPass = 0;
            for (V2PieceVerdictSubmission sub : entry.getValue()) {
                if (duplicateReworkPoIds.contains(sub.pieceOperationId())) {
                    continue;
                }
                if (!"PASS".equalsIgnoreCase(sub.verdict())) {
                    continue;
                }
                if (reworkPoIds.contains(sub.pieceOperationId())) {
                    UUID reworkRef = findLatestReworkRefForPieceOp(sub.pieceOperationId());
                    if (rmPort != null) {
                        rmPort.enqueueQcVerdict(
                                new VendorQcVerdictPayload(
                                        UUID.randomUUID(),
                                        requestId,
                                        1,
                                        0,
                                        blankToNull(sub.remark()),
                                        mode,
                                        Boolean.TRUE,
                                        reworkRef,
                                        null,
                                        dcItemId,
                                        "PASS",
                                        1,
                                        null),
                                scId,
                                vendorMarkId);
                    }
                } else {
                    origGrpPass++;
                }
            }
            if (origGrpPass <= 0) {
                continue;
            }
            if (dcItemId != null) {
                jdbc.update("""
                        UPDATE vendor_request_dc_lines
                        SET settled_prod_passed_qty = settled_prod_passed_qty + :pp,
                            updated_at = NOW()
                        WHERE request_id = :reqId AND dc_item_id = :dcItemId
                        """, new MapSqlParameterSource()
                        .addValue("reqId", requestId)
                        .addValue("dcItemId", dcItemId)
                        .addValue("pp", origGrpPass));
            }
            if (rmPort != null) {
                rmPort.enqueueQcVerdict(
                        new VendorQcVerdictPayload(
                                UUID.randomUUID(),
                                requestId,
                                origGrpPass,
                                0,
                                null,
                                mode,
                                Boolean.TRUE,
                                null,
                                null,
                                dcItemId,
                                "PASS",
                                origGrpPass,
                                null),
                        scId,
                        vendorMarkId);
            }
        }
        // Record settled_prod_rejected_qty per DC line for original held failures only (no rework double-count)
        for (Map.Entry<String, List<V2PieceVerdictSubmission>> entry : subsByDcItem.entrySet()) {
            String dcItemId = entry.getKey().isEmpty() ? null : entry.getKey();
            if (dcItemId == null) continue;
            int origGrpFail = 0;
            for (V2PieceVerdictSubmission sub : entry.getValue()) {
                if (duplicateReworkPoIds.contains(sub.pieceOperationId())) {
                    continue;
                }
                if (!"PASS".equalsIgnoreCase(sub.verdict()) && !reworkPoIds.contains(sub.pieceOperationId())) {
                    origGrpFail++;
                }
            }
            if (origGrpFail > 0) {
                jdbc.update("""
                        UPDATE vendor_request_dc_lines
                        SET settled_prod_rejected_qty = settled_prod_rejected_qty + :pr,
                            updated_at = NOW()
                        WHERE request_id = :reqId AND dc_item_id = :dcItemId
                        """, new MapSqlParameterSource()
                        .addValue("reqId", requestId)
                        .addValue("dcItemId", dcItemId)
                        .addValue("pr", origGrpFail));
            }
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void onPmDispositionExecuted(
            UUID pieceOperationId,
            UUID pieceId,
            String disposition,
            String reason,
            UUID actorId,
            Instant now) {
        if (pieceOperationId == null || disposition == null || disposition.isBlank()) {
            return;
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT vqv.id AS verdict_id,
                       vqv.vendor_mark_id,
                       vqv.request_id,
                       vqv.dc_item_id,
                       vm.sc_id
                FROM vendor_qc_verdicts vqv
                JOIN vendor_marks vm ON vm.id = vqv.vendor_mark_id
                WHERE vqv.piece_operation_id = :poId
                  AND vqv.verification_mode = 'PRODUCTION'
                  AND vqv.verdict = 'FAIL'
                  AND vqv.rm_verdict_action IS NULL
                FOR UPDATE OF vqv
                """, new MapSqlParameterSource("poId", pieceOperationId));
        if (rows.isEmpty()) {
            return;
        }
        Map<String, Object> r = rows.getFirst();
        UUID verdictRowId = (UUID) r.get("verdict_id");
        UUID markId = (UUID) r.get("vendor_mark_id");
        UUID requestId = (UUID) r.get("request_id");
        UUID scId = (UUID) r.get("sc_id");
        String dcItemId = resolveDcItemIdForVerdict(requestId, (String) r.get("dc_item_id"));
        String normDisp = disposition.trim().toUpperCase();
        String trimmedReason = blankToNull(reason);

        if ("CONTINUE".equals(normDisp)) {
            if (dcItemId == null) {
                throw new ValidationException(
                        "Cannot send PASS verdict without dcItemId for request " + requestId);
            }
            // S3 H1 (3A): Accept as is counts as passed. On a rework failure, update the latest cycle
            // verdict without changing original settled_prod_* counts twice.
            Integer rwCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM vendor_rework_cycle_pieces WHERE piece_operation_id = :poId",
                    new MapSqlParameterSource("poId", pieceOperationId),
                    Integer.class);
            boolean isReworkPiece = rwCount != null && rwCount > 0;
            UUID continueReworkRef = null;
            if (isReworkPiece) {
                continueReworkRef = findLatestReworkRefForPieceOp(pieceOperationId);
                jdbc.update("""
                        UPDATE vendor_rework_cycle_pieces vrcp
                        SET verdict = 'PASS',
                            remark = COALESCE(:remark, remark),
                            decided_by = :actorId,
                            decided_at = :now
                        WHERE vrcp.piece_operation_id = :poId
                          AND vrcp.rework_cycle_id = (
                              SELECT c.id
                              FROM vendor_rework_cycles c
                              JOIN vendor_rework_cycle_pieces p2 ON p2.rework_cycle_id = c.id
                              WHERE p2.piece_operation_id = :poId
                              ORDER BY c.cycle_no DESC, c.created_at DESC
                              LIMIT 1
                          )
                        """, new MapSqlParameterSource()
                        .addValue("poId", pieceOperationId)
                        .addValue("remark", trimmedReason)
                        .addValue("actorId", actorId)
                        .addValue("now", Timestamp.from(now)));
            } else {
                jdbc.update("""
                        UPDATE vendor_marks
                        SET settled_prod_passed_qty = settled_prod_passed_qty + 1,
                            settled_prod_rejected_qty = GREATEST(0, settled_prod_rejected_qty - 1),
                            version = version + 1
                        WHERE id = :markId
                        """, new MapSqlParameterSource("markId", markId));
                jdbc.update("""
                        UPDATE vendor_request_dc_lines
                        SET settled_prod_passed_qty = settled_prod_passed_qty + 1,
                            settled_prod_rejected_qty = GREATEST(0, settled_prod_rejected_qty - 1),
                            updated_at = NOW()
                        WHERE request_id = :reqId AND dc_item_id = :dcItemId
                        """, new MapSqlParameterSource()
                        .addValue("reqId", requestId)
                        .addValue("dcItemId", dcItemId));
            }
            // Accept as is -> send PASS to RM immediately
            jdbc.update("""
                    UPDATE vendor_qc_verdicts
                    SET pm_disposition = 'CONTINUE',
                        rm_verdict_action = 'PASS',
                        rm_verdict_sent_at = :now,
                        resolved_by = :actorId,
                        resolved_at = :now,
                        resolution_reason = :reason
                    WHERE id = :id
                    """, new MapSqlParameterSource()
                    .addValue("id", verdictRowId)
                    .addValue("actorId", actorId)
                    .addValue("now", Timestamp.from(now))
                    .addValue("reason", trimmedReason));
            jdbc.update("""
                    UPDATE vendor_marks
                    SET verdict_send_status = 'PENDING',
                        verdict_send_error = NULL,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource("markId", markId));
            if (rmPort != null) {
                rmPort.enqueueQcVerdict(
                        new VendorQcVerdictPayload(
                                UUID.randomUUID(), requestId, 1, 0, trimmedReason,
                                "PRODUCTION", Boolean.TRUE, continueReworkRef, null, dcItemId, "PASS", 1, null),
                        scId, markId);
            }
        } else if ("REJECT_AND_RESTART".equals(normDisp)) {
            if (dcItemId == null) {
                throw new ValidationException(
                        "Cannot send CLOSE_NO_REWORK verdict without dcItemId for request " + requestId);
            }
            // Reject and remake -> send CLOSE_NO_REWORK to RM at once
            jdbc.update("""
                    UPDATE vendor_qc_verdicts
                    SET pm_disposition = 'REJECT_AND_RESTART',
                        rm_verdict_action = 'CLOSE_NO_REWORK',
                        rm_verdict_sent_at = :now,
                        resolved_by = :actorId,
                        resolved_at = :now,
                        resolution_reason = :reason
                    WHERE id = :id
                    """, new MapSqlParameterSource()
                    .addValue("id", verdictRowId)
                    .addValue("actorId", actorId)
                    .addValue("now", Timestamp.from(now))
                    .addValue("reason", trimmedReason));
            jdbc.update("""
                    UPDATE vendor_marks
                    SET verdict_send_status = 'PENDING',
                        verdict_send_error = NULL,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource("markId", markId));
            if (rmPort != null) {
                rmPort.enqueueQcVerdict(
                        new VendorQcVerdictPayload(
                                UUID.randomUUID(), requestId, 0, 1, trimmedReason,
                                "PRODUCTION", Boolean.TRUE, null, null, dcItemId, "CLOSE_NO_REWORK", 1, null),
                        scId, markId);
            }
        } else if ("EXTRA_PROCESS".equals(normDisp) || "RETURN".equals(normDisp)) {
            // Hold message to RM until PM assigns next step (vendor -> REWORK, in-house -> CLOSE_NO_REWORK)
            jdbc.update("""
                    UPDATE vendor_qc_verdicts
                    SET pm_disposition = :disp,
                        resolved_by = :actorId,
                        resolved_at = :now,
                        resolution_reason = :reason
                    WHERE id = :id
                    """, new MapSqlParameterSource()
                    .addValue("id", verdictRowId)
                    .addValue("disp", normDisp)
                    .addValue("actorId", actorId)
                    .addValue("now", Timestamp.from(now))
                    .addValue("reason", trimmedReason));
        }
    }

    @Transactional(readOnly = true)
    public java.util.Optional<com.velan.production.vendor.api.VendorMarkRmAssignmentPort.PendingVendorReworkDecision>
            findPendingReworkDecisionForPiece(UUID pieceId) {
        if (pieceId == null) {
            return java.util.Optional.empty();
        }
        List<com.velan.production.vendor.api.VendorMarkRmAssignmentPort.PendingVendorReworkDecision> rows = jdbc.query("""
                SELECT vqv.id AS verdict_id,
                       vqv.piece_id,
                       vqv.piece_operation_id,
                       vqv.vendor_mark_id,
                       vqv.request_id,
                       vm.sc_id,
                       vqv.dc_item_id,
                       vqv.pm_disposition,
                       vqv.remark
                FROM vendor_qc_verdicts vqv
                JOIN vendor_marks vm ON vm.id = vqv.vendor_mark_id
                WHERE vqv.piece_id = :pieceId
                  AND vqv.verification_mode = 'PRODUCTION'
                  AND vqv.verdict = 'FAIL'
                  AND vqv.rm_verdict_action IS NULL
                  AND vqv.pm_disposition IN ('EXTRA_PROCESS', 'RETURN')
                ORDER BY vqv.submitted_at DESC
                LIMIT 1
                """, new MapSqlParameterSource("pieceId", pieceId),
                (rs, i) -> new com.velan.production.vendor.api.VendorMarkRmAssignmentPort.PendingVendorReworkDecision(
                        rs.getObject("verdict_id", UUID.class),
                        rs.getObject("piece_id", UUID.class),
                        rs.getObject("piece_operation_id", UUID.class),
                        rs.getObject("vendor_mark_id", UUID.class),
                        rs.getObject("request_id", UUID.class),
                        rs.getObject("sc_id", UUID.class),
                        rs.getString("dc_item_id"),
                        rs.getString("pm_disposition"),
                        rs.getString("remark")));
        return rows.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(rows.getFirst());
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void sendVendorReworkDecision(
            List<com.velan.production.vendor.api.VendorMarkRmAssignmentPort.PendingVendorReworkDecision> decisions,
            UUID assignedPieceOperationId,
            String rmVendorId,
            String rmVendorName,
            UUID actorId) {
        if (decisions == null || decisions.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        for (var dec : decisions) {
            List<Map<String, Object>> priorCycles = jdbc.queryForList("""
                    SELECT vrc.id, vrc.rework_ref, vrc.cycle_no
                    FROM vendor_rework_cycle_pieces vrcp
                    JOIN vendor_rework_cycles vrc ON vrc.id = vrcp.rework_cycle_id
                    WHERE vrcp.piece_id = :pieceId
                    ORDER BY vrc.cycle_no DESC, vrc.created_at DESC
                    LIMIT 1
                    """, new MapSqlParameterSource("pieceId", dec.pieceId()));
            UUID parentReworkId = null;
            UUID parentReworkRef = null;
            int cycleNo;
            if (!priorCycles.isEmpty()) {
                parentReworkId = (UUID) priorCycles.getFirst().get("id");
                parentReworkRef = (UUID) priorCycles.getFirst().get("rework_ref");
                cycleNo = ((Number) priorCycles.getFirst().get("cycle_no")).intValue() + 1;
            } else {
                Integer maxCycle = jdbc.queryForObject(
                        "SELECT COALESCE(MAX(cycle_no), 0) FROM vendor_rework_cycles WHERE vendor_mark_id = :markId",
                        new MapSqlParameterSource("markId", dec.vendorMarkId()),
                        Integer.class);
                cycleNo = (maxCycle != null ? maxCycle : 0) + 1;
            }

            UUID cycleId = UUID.randomUUID();
            UUID reworkRef = UUID.randomUUID();
            String safeVendorName = rmVendorName != null && rmVendorName.length() > 150
                    ? rmVendorName.substring(0, 150)
                    : rmVendorName;
            jdbc.update("""
                    INSERT INTO vendor_rework_cycles (
                        id, vendor_mark_id, request_id, parent_rework_id, cycle_no, rework_ref,
                        origin, qc_mode, quantity, remarks, status, created_by, created_at, updated_at,
                        suggested_rm_vendor_id, suggested_vendor_name
                    ) VALUES (
                        :id, :markId, :reqId, :parentId, :cycleNo, :reworkRef,
                        'PRODUCTION', 'PRODUCTION', 1, :remarks, 'PENDING_SEND', :actorId, :now, :now,
                        :suggestedVendorId, :suggestedVendorName
                    )
                    """, new MapSqlParameterSource()
                    .addValue("id", cycleId)
                    .addValue("markId", dec.vendorMarkId())
                    .addValue("reqId", dec.requestId())
                    .addValue("parentId", parentReworkId)
                    .addValue("cycleNo", cycleNo)
                    .addValue("reworkRef", reworkRef)
                    .addValue("remarks", blankToNull(dec.remark()))
                    .addValue("actorId", actorId)
                    .addValue("now", Timestamp.from(now))
                    .addValue("suggestedVendorId", blankToNull(rmVendorId))
                    .addValue("suggestedVendorName", blankToNull(safeVendorName)));

            jdbc.update("""
                    INSERT INTO vendor_rework_cycle_pieces (
                        rework_cycle_id, piece_operation_id, piece_id, verdict, remark, decided_by, decided_at
                    ) VALUES (
                        :cycleId, :poId, :pieceId, NULL, :remark, NULL, NULL
                    )
                    """, new MapSqlParameterSource()
                    .addValue("cycleId", cycleId)
                    .addValue("poId", assignedPieceOperationId)
                    .addValue("pieceId", dec.pieceId())
                    .addValue("remark", blankToNull(dec.remark())));

            jdbc.update("""
                    UPDATE vendor_qc_verdicts
                    SET rm_verdict_action = 'REWORK',
                        rm_verdict_sent_at = :now
                    WHERE id = :id
                    """, new MapSqlParameterSource("id", dec.verdictId()).addValue("now", Timestamp.from(now)));
            jdbc.update("""
                    UPDATE vendor_marks
                    SET verdict_send_status = 'PENDING',
                        verdict_send_error = NULL,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource("markId", dec.vendorMarkId()));

            if (rmPort != null) {
                String reworkDcItemId = resolveDcItemIdForVerdict(dec.requestId(), dec.dcItemId());
                if (reworkDcItemId == null) {
                    throw new ValidationException(
                            "Cannot send REWORK verdict without dcItemId for request " + dec.requestId());
                }
                rmPort.enqueueQcVerdict(
                        new VendorQcVerdictPayload(
                                UUID.randomUUID(),
                                dec.requestId(),
                                0,
                                1,
                                blankToNull(dec.remark()),
                                "PRODUCTION",
                                Boolean.TRUE,
                                reworkRef,
                                parentReworkRef,
                                reworkDcItemId,
                                "REWORK",
                                1,
                                blankToNull(rmVendorId)),
                        dec.scId(),
                        dec.vendorMarkId());
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void sendInHouseCloseNoRework(
            List<com.velan.production.vendor.api.VendorMarkRmAssignmentPort.PendingVendorReworkDecision> decisions,
            UUID actorId) {
        if (decisions == null || decisions.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        for (var dec : decisions) {
            jdbc.update("""
                    UPDATE vendor_qc_verdicts
                    SET rm_verdict_action = 'CLOSE_NO_REWORK',
                        rm_verdict_sent_at = :now
                    WHERE id = :id
                    """, new MapSqlParameterSource("id", dec.verdictId()).addValue("now", Timestamp.from(now)));
            jdbc.update("""
                    UPDATE vendor_marks
                    SET verdict_send_status = 'PENDING',
                        verdict_send_error = NULL,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource("markId", dec.vendorMarkId()));
            if (rmPort != null) {
                String closeDcItemId = resolveDcItemIdForVerdict(dec.requestId(), dec.dcItemId());
                if (closeDcItemId == null) {
                    throw new ValidationException(
                            "Cannot send CLOSE_NO_REWORK verdict without dcItemId for request " + dec.requestId());
                }
                rmPort.enqueueQcVerdict(
                        new VendorQcVerdictPayload(
                                UUID.randomUUID(),
                                dec.requestId(),
                                0,
                                1,
                                blankToNull(dec.remark()),
                                "PRODUCTION",
                                Boolean.TRUE,
                                null,
                                null,
                                closeDcItemId,
                                "CLOSE_NO_REWORK",
                                1,
                                null),
                        dec.scId(),
                        dec.vendorMarkId());
            }
        }
    }

    private String resolveDcItemIdForVerdict(UUID requestId, String candidate) {
        String trimmed = blankToNull(candidate);
        if (trimmed != null) {
            return trimmed;
        }
        if (requestId == null) {
            return null;
        }
        List<String> lines = jdbc.queryForList("""
                SELECT dc_item_id
                FROM vendor_request_dc_lines
                WHERE request_id = :reqId
                ORDER BY created_at ASC
                LIMIT 2
                """, new MapSqlParameterSource("reqId", requestId), String.class);
        if (lines != null && lines.size() == 1) {
            return blankToNull(lines.getFirst());
        }
        return null;
    }

    private Integer loadCurrentRmQcPendingQty(UUID markId, UUID requestId, String dcItemId) {
        if (dcItemId != null && !dcItemId.isBlank()) {
            List<Integer> linePend = jdbc.queryForList("""
                    SELECT rm_qc_pending_qty
                    FROM vendor_request_dc_lines
                    WHERE request_id = :reqId AND dc_item_id = :dcItemId
                    """, new MapSqlParameterSource()
                    .addValue("reqId", requestId)
                    .addValue("dcItemId", dcItemId), Integer.class);
            if (linePend != null && !linePend.isEmpty() && linePend.getFirst() != null) {
                return linePend.getFirst();
            }
        }
        List<Integer> markPend = jdbc.queryForList(
                "SELECT rm_qc_pending_qty FROM vendor_marks WHERE id = :markId",
                new MapSqlParameterSource("markId", markId),
                Integer.class);
        return (markPend != null && !markPend.isEmpty()) ? markPend.getFirst() : null;
    }

    private void flagPendingVerdictsWhenV2Disabled() {
        List<String> aggregateIds = txTemplate.execute(status -> jdbc.queryForList("""
                SELECT DISTINCT aggregate_id
                FROM outbox_events
                WHERE event_type = :eventType
                  AND status IN ('PENDING', 'RETRY_SCHEDULED')
                """, new MapSqlParameterSource("eventType", VERDICT_EVENT_TYPE), String.class));
        if (aggregateIds == null || aggregateIds.isEmpty()) {
            return;
        }
        String err = "VENDOR_DC_V2_ENABLED is false; QC verdict cannot be sent to RM.";
        log.error("{} Pending verdict mark(s): {}", err, aggregateIds.size());
        txTemplate.executeWithoutResult(status -> {
            jdbc.update("""
                    UPDATE outbox_events
                    SET last_error = :err
                    WHERE event_type = :eventType
                      AND status IN ('PENDING', 'RETRY_SCHEDULED')
                    """, new MapSqlParameterSource()
                    .addValue("eventType", VERDICT_EVENT_TYPE)
                    .addValue("err", err));
            for (String agg : aggregateIds) {
                try {
                    UUID markId = UUID.fromString(agg);
                    jdbc.update("""
                            UPDATE vendor_marks
                            SET verdict_send_status = 'FAILED',
                                verdict_send_error = :err,
                                version = version + 1
                            WHERE id = :markId
                            """, new MapSqlParameterSource("markId", markId).addValue("err", err));
                } catch (IllegalArgumentException ignored) {
                }
            }
        });
    }

    private Map<String, Object> findTripInfoForPieceOp(UUID pieceOperationId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT t.id AS trip_id, t.dc_item_id
                FROM vendor_return_trip_pieces tp
                JOIN vendor_return_trips t ON t.id = tp.trip_id
                WHERE tp.piece_operation_id = :poId
                LIMIT 1
                """, new MapSqlParameterSource("poId", pieceOperationId));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /**
     * Called inside the ~60s poll transaction after D2 DC-link sync.
     * Detects monotonic return increases (lowest {@code serial_no} AT_VENDOR -> QC_PENDING),
     * records anomalies without moving pieces back if RM qty decreases or exceeds request qty,
     * and evaluates legacy SINGLE/DUAL or V2 RM/PRODUCTION/BOTH rules.
     */
    @Transactional
    public void processPolledReturnAndDualMatch(UUID markId, VendorDcRequestRemoteResponse remote) {
        if ((!isReturnQcEnabled() && !isV2Enabled()) || remote == null) {
            return;
        }
        Integer rmTotal = resolveTotalReturnedQty(remote);
        Integer rmPending = toIntOrNull(remote.qcPendingQty());
        Integer rmPassed = toIntOrNull(remote.qcPassedQty());
        Integer rmRejected = toIntOrNull(remote.qcRejectedQty());
        boolean hasQtyFields = rmTotal != null || rmPending != null || rmPassed != null || rmRejected != null;
        boolean hasV2Fields = isV2Enabled()
                && (remote.dcLineClosed() != null
                    || (remote.dcLines() != null && !remote.dcLines().isEmpty())
                    || (remote.reworkCycles() != null && !remote.reworkCycles().isEmpty()));
        if (!hasQtyFields && !hasV2Fields) {
            return;
        }

        List<Map<String, Object>> lockedRows = jdbc.queryForList("""
                SELECT id, sc_id, request_id, quantity, cancelled_quantity, status, verification_mode, dc_number,
                       rm_returned_qty_seen, rm_qc_pending_qty, rm_qc_passed_qty, rm_qc_rejected_qty,
                       settled_prod_passed_qty, settled_prod_rejected_qty,
                       settled_rm_passed_qty, settled_rm_rejected_qty
                FROM vendor_marks
                WHERE id = :id
                FOR UPDATE
                """, new MapSqlParameterSource("id", markId));
        if (lockedRows.isEmpty()) {
            return;
        }
        Map<String, Object> m = lockedRows.getFirst();
        String status = String.valueOf(m.get("status"));
        if ("CANCELLED".equals(status) || m.get("request_id") == null) {
            return;
        }
        UUID scId = (UUID) m.get("sc_id");
        UUID requestId = (UUID) m.get("request_id");
        int qty = ((Number) m.get("quantity")).intValue();
        int cancelledQty = ((Number) m.get("cancelled_quantity")).intValue();
        int effectiveQty = Math.max(0, qty - cancelledQty);
        int prevSeen = ((Number) m.get("rm_returned_qty_seen")).intValue();
        String verificationMode = (String) m.get("verification_mode");
        String dcNumber = (String) m.get("dc_number");

        boolean hasReworkCycles = isV2Enabled()
                && remote.reworkCycles() != null
                && !remote.reworkCycles().isEmpty();

        // S2 multi-DC-line return & QC tracking
        if (remote.dcLines() != null && !remote.dcLines().isEmpty()) {
            processMultiLineReturnAndQc(markId, scId, requestId, effectiveQty, verificationMode, remote, hasReworkCycles);
            if (isV2Enabled() && remote.dcLineClosed() != null) {
                jdbc.update("UPDATE vendor_marks SET rm_dc_line_closed = :closed, version = version + 1 WHERE id = :id",
                        new MapSqlParameterSource("id", markId).addValue("closed", remote.dcLineClosed()));
            }
            if (hasReworkCycles) {
                syncRemoteReworkCycles(markId, requestId, verificationMode, remote.reworkCycles());
            }
            return;
        }

        if ("PENDING".equals(remote.status()) && prevSeen > 0) {
            // DC was deleted/reverted after return: hold for Admin without clearing or moving anything
            return;
        }

        if (rmTotal != null) {
            if (rmTotal < prevSeen) {
                String msg = "RM returned qty decreased from " + prevSeen + " to " + rmTotal
                        + ". No pieces moved back; Admin review required.";
                jdbc.update("""
                        UPDATE vendor_marks
                        SET return_anomaly = :msg,
                            rm_qc_pending_qty = COALESCE(:pend, rm_qc_pending_qty),
                            rm_qc_passed_qty = COALESCE(:pass, rm_qc_passed_qty),
                            rm_qc_rejected_qty = COALESCE(:rej, rm_qc_rejected_qty),
                            version = version + 1
                        WHERE id = :id
                        """, new MapSqlParameterSource()
                        .addValue("id", markId)
                        .addValue("msg", msg)
                        .addValue("pend", rmPending)
                        .addValue("pass", rmPassed)
                        .addValue("rej", rmRejected));
                return;
            }
            if (rmTotal > effectiveQty) {
                String msg = "RM returned qty (" + rmTotal + ") exceeds request quantity (" + effectiveQty
                        + "). No pieces moved; Admin review required.";
                jdbc.update("""
                        UPDATE vendor_marks
                        SET return_anomaly = :msg,
                            rm_qc_pending_qty = COALESCE(:pend, rm_qc_pending_qty),
                            rm_qc_passed_qty = COALESCE(:pass, rm_qc_passed_qty),
                            rm_qc_rejected_qty = COALESCE(:rej, rm_qc_rejected_qty),
                            version = version + 1
                        WHERE id = :id
                        """, new MapSqlParameterSource()
                        .addValue("id", markId)
                        .addValue("msg", msg)
                        .addValue("pend", rmPending)
                        .addValue("pass", rmPassed)
                        .addValue("rej", rmRejected));
                return;
            }

            if (rmTotal > prevSeen) {
                int delta = rmTotal - prevSeen;
                List<Map<String, Object>> candidates = jdbc.queryForList("""
                        SELECT po.id AS po_id, po.piece_id, po.status AS op_status
                        FROM piece_operations po
                        JOIN pieces p ON p.id = po.piece_id
                        WHERE po.vendor_mark_id = :markId
                          AND po.status IN ('WAITING', 'READY', 'PENDING')
                          AND NOT EXISTS (
                              SELECT 1 FROM vendor_return_trip_pieces tp
                              WHERE tp.piece_operation_id = po.id
                          )
                        ORDER BY p.serial_no ASC
                        LIMIT :delta
                        FOR UPDATE OF po
                        """, new MapSqlParameterSource()
                        .addValue("markId", markId)
                        .addValue("delta", delta));

                if (candidates.size() < delta) {
                    String msg = "RM reported " + delta + " newly returned piece(s) (" + prevSeen + " -> " + rmTotal
                            + "), but only " + candidates.size() + " AT_VENDOR piece(s) found in Production.";
                    jdbc.update("UPDATE vendor_marks SET return_anomaly = :msg, version = version + 1 WHERE id = :id",
                            new MapSqlParameterSource("id", markId).addValue("msg", msg));
                    if (hasReworkCycles) {
                        syncRemoteReworkCycles(markId, requestId, verificationMode, remote.reworkCycles());
                    }
                    return;
                }

                Integer maxTrip = jdbc.queryForObject(
                        "SELECT COALESCE(MAX(trip_no), 0) FROM vendor_return_trips WHERE vendor_mark_id = :markId",
                        new MapSqlParameterSource("markId", markId),
                        Integer.class);
                int tripNo = (maxTrip != null ? maxTrip : 0) + 1;
                UUID tripId = UUID.randomUUID();
                String singleDcItemId = resolveDcItemIdForVerdict(requestId, remote.dcItemId());
                jdbc.update("""
                        INSERT INTO vendor_return_trips (
                            id, vendor_mark_id, request_id, trip_no, prev_qty_seen, new_qty_seen, returned_qty, dc_item_id
                        ) VALUES (
                            :id, :markId, :reqId, :tripNo, :prevSeen, :newSeen, :retQty, :dcItemId
                        )
                        """, new MapSqlParameterSource()
                        .addValue("id", tripId)
                        .addValue("markId", markId)
                        .addValue("reqId", requestId)
                        .addValue("tripNo", tripNo)
                        .addValue("prevSeen", prevSeen)
                        .addValue("newSeen", rmTotal)
                        .addValue("retQty", delta)
                        .addValue("dcItemId", singleDcItemId));

                Instant now = Instant.now();
                String note = "{\"requestId\":\"" + requestId + "\",\"tripNo\":" + tripNo
                        + (dcNumber != null ? ",\"dcNumber\":\"" + dcNumber + "\"" : "") + "}";
                for (Map<String, Object> row : candidates) {
                    UUID poId = (UUID) row.get("po_id");
                    UUID pieceId = (UUID) row.get("piece_id");
                    String fromOpStatus = String.valueOf(row.get("op_status"));
                    jdbc.update("""
                            INSERT INTO vendor_return_trip_pieces (trip_id, piece_operation_id, piece_id)
                            VALUES (:tripId, :poId, :pieceId)
                            """, new MapSqlParameterSource()
                            .addValue("tripId", tripId)
                            .addValue("poId", poId)
                            .addValue("pieceId", pieceId));
                    jdbc.update("""
                            UPDATE piece_operations
                            SET status = 'QC_PENDING',
                                version = version + 1
                            WHERE id = :poId
                            """, new MapSqlParameterSource("poId", poId));
                    jdbc.update("""
                            INSERT INTO piece_events (
                                id, sc_id, piece_id, piece_operation_id, event_type,
                                from_status, to_status, actor_id, occurred_at, note
                            ) VALUES (
                                :id, :scId, :pieceId, :poId, 'VENDOR_RETURNED',
                                :fromStatus, 'QC_PENDING', :actorId, :now, :note
                            )
                            """, new MapSqlParameterSource()
                            .addValue("id", UUID.randomUUID())
                            .addValue("scId", scId)
                            .addValue("pieceId", pieceId)
                            .addValue("poId", poId)
                            .addValue("fromStatus", fromOpStatus)
                            .addValue("actorId", AuditService.SYSTEM_ACTOR_ID)
                            .addValue("now", Timestamp.from(now))
                            .addValue("note", note));
                }

                String nextStatus = rmTotal >= effectiveQty ? "RETURNED" : "PARTIALLY_RETURNED";
                jdbc.update("""
                        UPDATE vendor_marks
                        SET rm_returned_qty_seen = :newSeen,
                            returned_quantity = :newSeen,
                            status = :status,
                            return_anomaly = CASE WHEN return_anomaly LIKE 'RM linked DC quantity%' THEN return_anomaly ELSE NULL END,
                            rm_qc_pending_qty = COALESCE(:pend, rm_qc_pending_qty),
                            rm_qc_passed_qty = COALESCE(:pass, rm_qc_passed_qty),
                            rm_qc_rejected_qty = COALESCE(:rej, rm_qc_rejected_qty),
                            version = version + 1
                        WHERE id = :id
                        """, new MapSqlParameterSource()
                        .addValue("id", markId)
                        .addValue("newSeen", rmTotal)
                        .addValue("status", nextStatus)
                        .addValue("pend", rmPending)
                        .addValue("pass", rmPassed)
                        .addValue("rej", rmRejected));
            } else {
                // Keep RM QC counters refreshed even when no new return delta.
                // Do not clear return_anomaly for SINGLE here; evaluateSingleRmVerdicts manages it.
                jdbc.update("""
                        UPDATE vendor_marks
                        SET rm_qc_pending_qty = COALESCE(:pend, rm_qc_pending_qty),
                            rm_qc_passed_qty = COALESCE(:pass, rm_qc_passed_qty),
                            rm_qc_rejected_qty = COALESCE(:rej, rm_qc_rejected_qty),
                            return_anomaly = CASE WHEN verification_mode IN ('SINGLE', 'RM') OR return_anomaly LIKE 'RM linked DC quantity%' THEN return_anomaly ELSE NULL END,
                            version = version + 1
                        WHERE id = :id
                        """, new MapSqlParameterSource()
                        .addValue("id", markId)
                        .addValue("pend", rmPending)
                        .addValue("pass", rmPassed)
                        .addValue("rej", rmRejected));
            }
        }

        if (isV2Enabled() && remote.dcLineClosed() != null) {
            jdbc.update("""
                    UPDATE vendor_marks
                    SET rm_dc_line_closed = :closed,
                        version = version + 1
                    WHERE id = :id
                    """, new MapSqlParameterSource()
                    .addValue("id", markId)
                    .addValue("closed", remote.dcLineClosed()));
        }

        if ("SINGLE".equals(verificationMode) && rmPassed != null && rmRejected != null) {
            evaluateSingleRmVerdicts(markId, requestId, "SINGLE", rmPassed, rmRejected,
                    ((Number) m.get("settled_rm_passed_qty")).intValue(),
                    ((Number) m.get("settled_rm_rejected_qty")).intValue(),
                    hasReworkCycles);
        } else if (isV2Enabled() && "RM".equals(verificationMode) && rmPassed != null && rmRejected != null) {
            evaluateSingleRmVerdicts(markId, requestId, "RM", rmPassed, rmRejected,
                    ((Number) m.get("settled_rm_passed_qty")).intValue(),
                    ((Number) m.get("settled_rm_rejected_qty")).intValue(),
                    hasReworkCycles);
        }

        if (hasReworkCycles) {
            syncRemoteReworkCycles(markId, requestId, verificationMode, remote.reworkCycles());
        }
    }

    private void processMultiLineReturnAndQc(
            UUID markId,
            UUID scId,
            UUID requestId,
            int effectiveQty,
            String verificationMode,
            VendorDcRequestRemoteResponse remote,
            boolean hasReworkCycles) {
        int aggReturned = 0;
        int aggPending = 0;
        int aggPassed = 0;
        int aggRejected = 0;
        int aggSettledRmPassed = 0;
        int aggSettledRmRejected = 0;

        for (RemoteDcLine line : remote.dcLines()) {
            if (line == null || line.dcItemId() == null || line.dcItemId().isBlank()) {
                continue;
            }
            String dcItemId = line.dcItemId().trim();
            List<Map<String, Object>> lineRows = jdbc.queryForList("""
                    SELECT id, dc_number, quantity, rm_returned_qty_seen,
                           rm_qc_pending_qty, rm_qc_passed_qty, rm_qc_rejected_qty,
                           settled_rm_passed_qty, settled_rm_rejected_qty,
                           actual_received_qty, admin_closed, admin_closed_qty,
                           admin_closed_applied_qty
                    FROM vendor_request_dc_lines
                    WHERE request_id = :reqId AND dc_item_id = :dcItemId
                    FOR UPDATE
                    """, new MapSqlParameterSource("reqId", requestId).addValue("dcItemId", dcItemId));
            if (lineRows.isEmpty()) {
                continue;
            }
            Map<String, Object> lr = lineRows.getFirst();
            int lineQty = ((Number) lr.get("quantity")).intValue();
            int linePrevSeen = ((Number) lr.get("rm_returned_qty_seen")).intValue();
            String lineDcNo = String.valueOf(lr.get("dc_number"));
            int lineRet;
            int linePend;
            int linePass;
            int lineRej;
            Integer lineActualReceived;
            Integer lineAdminClosedQty;
            try {
                lineRet = line.returnedQty() != null
                        ? VendorQuantitySupport.requireNonNegativeWholeInt(line.returnedQty(), "returnedQty")
                        : linePrevSeen;
                linePend = line.qcPendingQty() != null
                        ? VendorQuantitySupport.requireNonNegativeWholeInt(line.qcPendingQty(), "qcPendingQty")
                        : ((Number) lr.get("rm_qc_pending_qty")).intValue();
                linePass = line.qcPassedQty() != null
                        ? VendorQuantitySupport.requireNonNegativeWholeInt(line.qcPassedQty(), "qcPassedQty")
                        : ((Number) lr.get("rm_qc_passed_qty")).intValue();
                lineRej = line.qcRejectedQty() != null
                        ? VendorQuantitySupport.requireNonNegativeWholeInt(line.qcRejectedQty(), "qcRejectedQty")
                        : ((Number) lr.get("rm_qc_rejected_qty")).intValue();
                Integer prevActualReceived = lr.get("actual_received_qty") instanceof Number n ? n.intValue() : null;
                lineActualReceived = line.actualReceivedQty() != null
                        ? Integer.valueOf(VendorQuantitySupport.requireNonNegativeWholeInt(line.actualReceivedQty(), "actualReceivedQty"))
                        : prevActualReceived;
                Integer prevAdminClosedQty = lr.get("admin_closed_qty") instanceof Number n ? n.intValue() : null;
                lineAdminClosedQty = line.adminClosedQty() != null
                        ? Integer.valueOf(VendorQuantitySupport.requireNonNegativeWholeInt(line.adminClosedQty(), "adminClosedQty"))
                        : prevAdminClosedQty;
            } catch (IllegalArgumentException ex) {
                String fracMsg = truncate("DC " + lineDcNo + ": " + ex.getMessage());
                log.error(fracMsg);
                jdbc.update("UPDATE vendor_marks SET return_anomaly = :msg, version = version + 1 WHERE id = :id",
                        new MapSqlParameterSource("id", markId).addValue("msg", fracMsg));
                continue;
            }
            int lineSettledRmPass = ((Number) lr.get("settled_rm_passed_qty")).intValue();
            int lineSettledRmRej = ((Number) lr.get("settled_rm_rejected_qty")).intValue();
            int prevAdminClosedApplied = lr.get("admin_closed_applied_qty") != null
                    ? ((Number) lr.get("admin_closed_applied_qty")).intValue()
                    : 0;
            boolean lineAdminClosed = Boolean.TRUE.equals(line.adminClosed())
                    || Boolean.TRUE.equals(lr.get("admin_closed"));
            Timestamp lineAdminClosedAt = parseTimestampOrNull(line.adminClosedAt());
            String lineAdminClosedBy = blankToNull(line.adminClosedBy());
            if (lineAdminClosedBy != null && lineAdminClosedBy.length() > 150) {
                lineAdminClosedBy = lineAdminClosedBy.substring(0, 150);
            }
            String lineAdminCloseReason = blankToNull(line.adminCloseReason());

            if (lineRet < linePrevSeen) {
                String msg = "DC " + lineDcNo + ": RM returned qty decreased from " + linePrevSeen + " to " + lineRet
                        + ". No pieces moved back; Admin review required.";
                jdbc.update("UPDATE vendor_marks SET return_anomaly = :msg, version = version + 1 WHERE id = :id",
                        new MapSqlParameterSource("id", markId).addValue("msg", msg));
                lineRet = linePrevSeen;
            } else if (lineRet > lineQty) {
                String msg = "DC " + lineDcNo + ": RM returned qty (" + lineRet + ") exceeds DC line qty (" + lineQty
                        + "). No pieces moved; Admin review required.";
                jdbc.update("UPDATE vendor_marks SET return_anomaly = :msg, version = version + 1 WHERE id = :id",
                        new MapSqlParameterSource("id", markId).addValue("msg", msg));
                lineRet = linePrevSeen;
            } else if (lineRet > linePrevSeen) {
                int delta = lineRet - linePrevSeen;
                List<Map<String, Object>> candidates = jdbc.queryForList("""
                        SELECT po.id AS po_id, po.piece_id, po.status AS op_status
                        FROM piece_operations po
                        JOIN pieces p ON p.id = po.piece_id
                        WHERE po.vendor_mark_id = :markId
                          AND po.status IN ('WAITING', 'READY', 'PENDING')
                          AND NOT EXISTS (
                              SELECT 1 FROM vendor_return_trip_pieces tp
                              WHERE tp.piece_operation_id = po.id
                          )
                        ORDER BY p.serial_no ASC
                        LIMIT :delta
                        FOR UPDATE OF po
                        """, new MapSqlParameterSource("markId", markId).addValue("delta", delta));
                if (candidates.size() < delta) {
                    String msg = "DC " + lineDcNo + ": RM reported " + delta + " newly returned piece(s), but only "
                            + candidates.size() + " AT_VENDOR piece(s) found.";
                    jdbc.update("UPDATE vendor_marks SET return_anomaly = :msg, version = version + 1 WHERE id = :id",
                            new MapSqlParameterSource("id", markId).addValue("msg", msg));
                    lineRet = linePrevSeen;
                } else {
                    Integer maxTrip = jdbc.queryForObject(
                            "SELECT COALESCE(MAX(trip_no), 0) FROM vendor_return_trips WHERE vendor_mark_id = :markId",
                            new MapSqlParameterSource("markId", markId),
                            Integer.class);
                    int tripNo = (maxTrip != null ? maxTrip : 0) + 1;
                    UUID tripId = UUID.randomUUID();
                    Integer maxGlobalSeen = jdbc.queryForObject(
                            "SELECT COALESCE(MAX(new_qty_seen), 0) FROM vendor_return_trips WHERE vendor_mark_id = :markId",
                            new MapSqlParameterSource("markId", markId),
                            Integer.class);
                    int prevGlobal = maxGlobalSeen != null ? maxGlobalSeen : 0;
                    jdbc.update("""
                            INSERT INTO vendor_return_trips (
                                id, vendor_mark_id, request_id, trip_no, prev_qty_seen, new_qty_seen, returned_qty, dc_item_id
                            ) VALUES (
                                :id, :markId, :reqId, :tripNo, :prevSeen, :newSeen, :retQty, :dcItemId
                            )
                            """, new MapSqlParameterSource()
                            .addValue("id", tripId)
                            .addValue("markId", markId)
                            .addValue("reqId", requestId)
                            .addValue("tripNo", tripNo)
                            .addValue("prevSeen", prevGlobal)
                            .addValue("newSeen", prevGlobal + delta)
                            .addValue("retQty", delta)
                            .addValue("dcItemId", dcItemId));

                    Instant now = Instant.now();
                    String note = "{\"requestId\":\"" + requestId + "\",\"tripNo\":" + tripNo
                            + ",\"dcNumber\":\"" + lineDcNo + "\",\"dcItemId\":\"" + dcItemId + "\"}";
                    for (Map<String, Object> row : candidates) {
                        UUID poId = (UUID) row.get("po_id");
                        UUID pieceId = (UUID) row.get("piece_id");
                        String fromOpStatus = String.valueOf(row.get("op_status"));
                        jdbc.update("""
                                INSERT INTO vendor_return_trip_pieces (trip_id, piece_operation_id, piece_id)
                                VALUES (:tripId, :poId, :pieceId)
                                """, new MapSqlParameterSource()
                                .addValue("tripId", tripId)
                                .addValue("poId", poId)
                                .addValue("pieceId", pieceId));
                        jdbc.update("""
                                UPDATE piece_operations
                                SET status = 'QC_PENDING',
                                    version = version + 1
                                WHERE id = :poId
                                """, new MapSqlParameterSource("poId", poId));
                        jdbc.update("""
                                INSERT INTO piece_events (
                                    id, sc_id, piece_id, piece_operation_id, event_type,
                                    from_status, to_status, actor_id, occurred_at, note
                                ) VALUES (
                                    :id, :scId, :pieceId, :poId, 'VENDOR_RETURNED',
                                    :fromStatus, 'QC_PENDING', :actorId, :now, :note
                                )
                                """, new MapSqlParameterSource()
                                .addValue("id", UUID.randomUUID())
                                .addValue("scId", scId)
                                .addValue("pieceId", pieceId)
                                .addValue("poId", poId)
                                .addValue("fromStatus", fromOpStatus)
                                .addValue("actorId", AuditService.SYSTEM_ACTOR_ID)
                                .addValue("now", Timestamp.from(now))
                                .addValue("note", note));
                    }
                }
            }

            jdbc.update("""
                    UPDATE vendor_request_dc_lines
                    SET dc_status = COALESCE(:dcStatus, dc_status),
                        rm_returned_qty_seen = :ret,
                        rm_qc_pending_qty = :pend,
                        rm_qc_passed_qty = :pass,
                        rm_qc_rejected_qty = :rej,
                        rm_dc_line_closed = COALESCE(:dcLineClosed, rm_dc_line_closed),
                        actual_received_qty = COALESCE(:actualReceivedQty, actual_received_qty),
                        admin_closed = :adminClosed,
                        admin_closed_qty = COALESCE(:adminClosedQty, admin_closed_qty),
                        admin_closed_at = COALESCE(:adminClosedAt, admin_closed_at),
                        admin_closed_by = COALESCE(:adminClosedBy, admin_closed_by),
                        admin_close_reason = COALESCE(:adminCloseReason, admin_close_reason),
                        updated_at = NOW()
                    WHERE request_id = :reqId AND dc_item_id = :dcItemId
                    """, new MapSqlParameterSource()
                    .addValue("reqId", requestId)
                    .addValue("dcItemId", dcItemId)
                    .addValue("dcStatus", line.dcStatus())
                    .addValue("ret", lineRet)
                    .addValue("pend", linePend)
                    .addValue("pass", linePass)
                    .addValue("rej", lineRej)
                    .addValue("dcLineClosed", line.dcLineClosed())
                    .addValue("actualReceivedQty", lineActualReceived)
                    .addValue("adminClosed", lineAdminClosed)
                    .addValue("adminClosedQty", lineAdminClosedQty)
                    .addValue("adminClosedAt", lineAdminClosedAt)
                    .addValue("adminClosedBy", lineAdminClosedBy)
                    .addValue("adminCloseReason", lineAdminCloseReason));

            // S4.1: PRODUCTION lines with adminClosed pass only inwarded un-judged (QC_PENDING) pieces,
            // lowest serial_no first, once per targetQty, and send PASS per dcItemId.
            // Failed pieces stay untouched for PM/Admin; line stays open until dcLineClosed is true.
            if ("PRODUCTION".equals(verificationMode) && lineAdminClosed && lineAdminClosedQty != null) {
                int targetQty = lineActualReceived != null
                        ? Math.min(lineAdminClosedQty, lineActualReceived)
                        : lineAdminClosedQty;
                if (targetQty > prevAdminClosedApplied) {
                    applyProductionAdminClosureForLine(
                            markId, requestId, scId, dcItemId, lineDcNo,
                            targetQty, prevAdminClosedApplied, lineAdminCloseReason);
                }
            }

            if (("SINGLE".equals(verificationMode) || "RM".equals(verificationMode))
                    && (linePass != lineSettledRmPass || lineRej != lineSettledRmRej)) {
                int[] updatedSettled = evaluateSingleRmVerdictsForLine(
                        markId, requestId, dcItemId, lineDcNo, verificationMode,
                        linePass, lineRej, lineSettledRmPass, lineSettledRmRej, hasReworkCycles);
                lineSettledRmPass = updatedSettled[0];
                lineSettledRmRej = updatedSettled[1];
            }

            aggReturned += lineRet;
            aggPending += linePend;
            aggPassed += linePass;
            aggRejected += lineRej;
            aggSettledRmPassed += lineSettledRmPass;
            aggSettledRmRejected += lineSettledRmRej;
        }

        String nextStatus = aggReturned >= effectiveQty
                ? "RETURNED"
                : (aggReturned > 0 ? "PARTIALLY_RETURNED" : null);
        jdbc.update("""
                UPDATE vendor_marks
                SET rm_returned_qty_seen = :ret,
                    returned_quantity = :ret,
                    rm_qc_pending_qty = :pend,
                    rm_qc_passed_qty = :pass,
                    rm_qc_rejected_qty = :rej,
                    settled_rm_passed_qty = GREATEST(settled_rm_passed_qty, :srp),
                    settled_rm_rejected_qty = GREATEST(settled_rm_rejected_qty, :srr),
                    status = COALESCE(:status, status),
                    version = version + 1
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("id", markId)
                .addValue("ret", aggReturned)
                .addValue("pend", aggPending)
                .addValue("pass", aggPassed)
                .addValue("rej", aggRejected)
                .addValue("srp", aggSettledRmPassed)
                .addValue("srr", aggSettledRmRejected)
                .addValue("status", nextStatus));
    }

    private int[] evaluateSingleRmVerdictsForLine(
            UUID markId,
            UUID requestId,
            String dcItemId,
            String dcNumber,
            String verificationMode,
            int rmPassedTotal,
            int rmRejectedTotal,
            int settledRmPassed,
            int settledRmRejected,
            boolean hasReworkCycles) {
        int passDelta = rmPassedTotal - settledRmPassed;
        int rejDelta = rmRejectedTotal - settledRmRejected;
        if (passDelta == 0 && rejDelta == 0) {
            return new int[]{settledRmPassed, settledRmRejected};
        }
        if (passDelta < 0 || rejDelta < 0) {
            if (hasReworkCycles) {
                // Rework results come from reworkCycles; line counters shifting after rework are not an anomaly.
                return new int[]{settledRmPassed, settledRmRejected};
            }
            String msg = "DC " + dcNumber + ": RM QC counters decreased. No pieces moved back; Admin review required.";
            jdbc.update("UPDATE vendor_marks SET return_anomaly = :msg, version = version + 1 WHERE id = :id",
                    new MapSqlParameterSource("id", markId).addValue("msg", msg));
            return new int[]{settledRmPassed, settledRmRejected};
        }
        int totalDelta = passDelta + rejDelta;
        List<Map<String, Object>> candidates = jdbc.queryForList("""
                SELECT po.id AS piece_operation_id, po.piece_id, po.sc_id,
                       p.sc_product_id, po.snapshot_step_id, p.serial_number,
                       po.status AS op_status, p.status AS piece_status,
                       tp.trip_id
                FROM vendor_return_trip_pieces tp
                JOIN vendor_return_trips t ON t.id = tp.trip_id
                JOIN piece_operations po ON po.id = tp.piece_operation_id
                JOIN pieces p ON p.id = tp.piece_id
                WHERE t.vendor_mark_id = :markId
                  AND t.dc_item_id = :dcItemId
                  AND po.status = 'QC_PENDING'
                  AND NOT EXISTS (
                      SELECT 1 FROM vendor_qc_verdicts v
                      WHERE v.piece_operation_id = po.id
                        AND v.apply_status <> 'CLEARED'
                  )
                ORDER BY p.serial_no ASC
                FOR UPDATE OF po
                """, new MapSqlParameterSource("markId", markId).addValue("dcItemId", dcItemId));
        if (candidates.size() < totalDelta) {
            if (hasReworkCycles) {
                // Rework re-inspections can advance a line from rejected -> passed or bump RM counters
                // past original qty; rework outcomes are driven from reworkCycles[], not flagged as anomalies.
                return new int[]{settledRmPassed, settledRmRejected};
            }
            String msg = "DC " + dcNumber + ": RM reported " + passDelta + " pass / " + rejDelta
                    + " reject delta, but only " + candidates.size() + " unsettled piece(s) pending.";
            jdbc.update("UPDATE vendor_marks SET return_anomaly = :msg, version = version + 1 WHERE id = :id",
                    new MapSqlParameterSource("id", markId).addValue("msg", msg));
            return new int[]{settledRmPassed, settledRmRejected};
        }
        if (passDelta > 0 && rejDelta > 0 && !"RM".equals(verificationMode)) {
            String msg = "DC " + dcNumber + ": Mixed RM QC batch held (" + passDelta + " pass / " + rejDelta
                    + " reject). Select failed serial(s) in OFF Mixed RM QC Batches.";
            jdbc.update("UPDATE vendor_marks SET return_anomaly = :msg, version = version + 1 WHERE id = :id",
                    new MapSqlParameterSource("id", markId).addValue("msg", msg));
            return new int[]{settledRmPassed, settledRmRejected};
        }
        List<Map<String, Object>> batch = candidates.subList(0, totalDelta);

        VendorQcFinalizerPort finalizer = finalizerProvider.getIfAvailable();
        if (finalizer == null) {
            throw new IllegalStateException("VendorQcFinalizerPort is not available");
        }
        Instant now = Instant.now();
        String failRemark = "Rejected in RM QC (" + dcNumber + ")";
        List<FinalizedPieceVerdict> toFinalize = new ArrayList<>(totalDelta);
        List<String> verdictByIndex = new ArrayList<>(totalDelta);
        for (int idx = 0; idx < totalDelta; idx++) {
            Map<String, Object> w = batch.get(idx);
            String verdict = idx < passDelta ? "PASS" : "FAIL";
            String remark = "PASS".equals(verdict) ? null : failRemark;
            verdictByIndex.add(verdict);
            toFinalize.add(new FinalizedPieceVerdict(
                    (UUID) w.get("piece_operation_id"),
                    (UUID) w.get("piece_id"),
                    (UUID) w.get("sc_id"),
                    (UUID) w.get("sc_product_id"),
                    (UUID) w.get("snapshot_step_id"),
                    String.valueOf(w.get("serial_number")),
                    String.valueOf(w.get("op_status")),
                    String.valueOf(w.get("piece_status")),
                    verdict,
                    remark));
        }
        finalizer.finalizeApprovedPieceVerdicts(toFinalize, AuditService.SYSTEM_ACTOR_ID, now, false);

        for (int idx = 0; idx < totalDelta; idx++) {
            Map<String, Object> w = batch.get(idx);
            String verdict = verdictByIndex.get(idx);
            String remark = "PASS".equals(verdict) ? null : failRemark;
            jdbc.update("""
                    INSERT INTO vendor_qc_verdicts (
                        id, piece_operation_id, piece_id, vendor_mark_id, request_id, trip_id,
                        verification_mode, verdict, remark, rm_verdict_id,
                        apply_status, differs_from_rm, submitted_by, submitted_at, applied_at, dc_item_id
                    ) VALUES (
                        :id, :poId, :pieceId, :markId, :reqId, :tripId,
                        :mode, :verdict, :remark, NULL,
                        'APPLIED', FALSE, :actorId, :now, :now, :dcItemId
                    )
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("poId", w.get("piece_operation_id"))
                    .addValue("pieceId", w.get("piece_id"))
                    .addValue("markId", markId)
                    .addValue("reqId", requestId)
                    .addValue("tripId", w.get("trip_id"))
                    .addValue("mode", verificationMode)
                    .addValue("verdict", verdict)
                    .addValue("remark", remark)
                    .addValue("actorId", AuditService.SYSTEM_ACTOR_ID)
                    .addValue("now", Timestamp.from(now))
                    .addValue("dcItemId", dcItemId));
        }

        jdbc.update("""
                UPDATE vendor_request_dc_lines
                SET settled_rm_passed_qty = :rp,
                    settled_rm_rejected_qty = :rr,
                    updated_at = NOW()
                WHERE request_id = :reqId AND dc_item_id = :dcItemId
                """, new MapSqlParameterSource()
                .addValue("reqId", requestId)
                .addValue("dcItemId", dcItemId)
                .addValue("rp", rmPassedTotal)
                .addValue("rr", rmRejectedTotal));
        return new int[]{rmPassedTotal, rmRejectedTotal};
    }

    int applyProductionAdminClosureForLine(
            UUID markId,
            UUID requestId,
            UUID scId,
            String dcItemId,
            String dcNumber,
            int targetQty,
            int prevAppliedQty,
            String adminCloseReason) {
        int delta = targetQty - prevAppliedQty;
        if (delta <= 0) {
            return 0;
        }
        List<Map<String, Object>> candidates = jdbc.queryForList("""
                SELECT po.id AS piece_operation_id, po.piece_id, po.sc_id,
                       p.sc_product_id, po.snapshot_step_id, p.serial_number,
                       po.status AS op_status, p.status AS piece_status,
                       tp.trip_id
                FROM vendor_return_trip_pieces tp
                JOIN vendor_return_trips t ON t.id = tp.trip_id
                JOIN piece_operations po ON po.id = tp.piece_operation_id
                JOIN pieces p ON p.id = tp.piece_id
                WHERE t.vendor_mark_id = :markId
                  AND t.dc_item_id = :dcItemId
                  AND po.status = 'QC_PENDING'
                  AND NOT EXISTS (
                      SELECT 1 FROM vendor_qc_verdicts v
                      WHERE v.piece_operation_id = po.id
                        AND v.apply_status <> 'CLEARED'
                  )
                ORDER BY p.serial_no ASC
                LIMIT :delta
                FOR UPDATE OF po
                """, new MapSqlParameterSource()
                .addValue("markId", markId)
                .addValue("dcItemId", dcItemId)
                .addValue("delta", delta));

        int passedCount = candidates.size();
        if (passedCount > 0) {
            VendorQcFinalizerPort finalizer = finalizerProvider.getIfAvailable();
            if (finalizer == null) {
                throw new IllegalStateException("VendorQcFinalizerPort is not available");
            }
            Instant now = Instant.now();
            String remark = adminCloseReason != null && !adminCloseReason.isBlank()
                    ? "Admin Closure: " + adminCloseReason.trim()
                    : "Admin Closure (" + dcNumber + ")";
            List<FinalizedPieceVerdict> toFinalize = candidates.stream()
                    .map(w -> new FinalizedPieceVerdict(
                            (UUID) w.get("piece_operation_id"),
                            (UUID) w.get("piece_id"),
                            (UUID) w.get("sc_id"),
                            (UUID) w.get("sc_product_id"),
                            (UUID) w.get("snapshot_step_id"),
                            String.valueOf(w.get("serial_number")),
                            String.valueOf(w.get("op_status")),
                            String.valueOf(w.get("piece_status")),
                            "PASS",
                            remark))
                    .toList();
            finalizer.finalizeApprovedPieceVerdicts(toFinalize, AuditService.SYSTEM_ACTOR_ID, now, false);

            for (Map<String, Object> w : candidates) {
                jdbc.update("""
                        INSERT INTO vendor_qc_verdicts (
                            id, piece_operation_id, piece_id, vendor_mark_id, request_id, trip_id,
                            verification_mode, verdict, remark, rm_verdict_id,
                            apply_status, differs_from_rm, submitted_by, submitted_at, applied_at, dc_item_id,
                            rm_verdict_action, rm_verdict_sent_at
                        ) VALUES (
                            :id, :poId, :pieceId, :markId, :reqId, :tripId,
                            'PRODUCTION', 'PASS', :remark, NULL,
                            'APPLIED', FALSE, :actorId, :now, :now, :dcItemId,
                            'PASS', :now
                        )
                        """, new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID())
                        .addValue("poId", w.get("piece_operation_id"))
                        .addValue("pieceId", w.get("piece_id"))
                        .addValue("markId", markId)
                        .addValue("reqId", requestId)
                        .addValue("tripId", w.get("trip_id"))
                        .addValue("remark", remark)
                        .addValue("actorId", AuditService.SYSTEM_ACTOR_ID)
                        .addValue("now", Timestamp.from(now))
                        .addValue("dcItemId", dcItemId));
            }

            jdbc.update("""
                    UPDATE vendor_request_dc_lines
                    SET settled_prod_passed_qty = settled_prod_passed_qty + :pp,
                        admin_closed_applied_qty = :targetQty,
                        updated_at = NOW()
                    WHERE request_id = :reqId AND dc_item_id = :dcItemId
                    """, new MapSqlParameterSource()
                    .addValue("reqId", requestId)
                    .addValue("dcItemId", dcItemId)
                    .addValue("pp", passedCount)
                    .addValue("targetQty", targetQty));

            jdbc.update("""
                    UPDATE vendor_marks
                    SET settled_prod_passed_qty = settled_prod_passed_qty + :pp,
                        verdict_send_status = 'PENDING',
                        verdict_send_error = NULL,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource()
                    .addValue("markId", markId)
                    .addValue("pp", passedCount));

            if (rmPort != null) {
                rmPort.enqueueQcVerdict(
                        new VendorQcVerdictPayload(
                                UUID.randomUUID(),
                                requestId,
                                passedCount,
                                0,
                                remark,
                                "PRODUCTION",
                                Boolean.TRUE,
                                null,
                                null,
                                dcItemId,
                                "PASS",
                                passedCount,
                                null),
                        scId,
                        markId);
            }
        } else {
            // Approved S4 decision: record targetQty as applied even when fewer QC_PENDING pieces exist,
            // so later inwards go through normal QC flow instead of being auto-passed by the old closure.
            jdbc.update("""
                    UPDATE vendor_request_dc_lines
                    SET admin_closed_applied_qty = :targetQty,
                        updated_at = NOW()
                    WHERE request_id = :reqId AND dc_item_id = :dcItemId
                    """, new MapSqlParameterSource()
                    .addValue("reqId", requestId)
                    .addValue("dcItemId", dcItemId)
                    .addValue("targetQty", targetQty));
        }
        return passedCount;
    }

    void syncRemoteReworkCycles(
            UUID markId,
            UUID requestId,
            String verificationMode,
            List<RmReworkCycleRemote> remoteCycles) {
        for (RmReworkCycleRemote c : remoteCycles) {
            if (c == null || c.reworkRef() == null || c.reworkRef().isBlank()) {
                log.warn("Skipping reworkCycles entry missing reworkRef for vendor mark {} (request {})", markId, requestId);
                continue;
            }
            UUID reworkRef;
            try {
                reworkRef = UUID.fromString(c.reworkRef().trim());
            } catch (IllegalArgumentException ex) {
                log.warn("Skipping reworkCycles entry with invalid reworkRef '{}' for vendor mark {}", c.reworkRef(), markId);
                continue;
            }

            UUID parentReworkId = null;
            if (c.parentReworkRef() != null && !c.parentReworkRef().isBlank()) {
                try {
                    UUID parentRef = UUID.fromString(c.parentReworkRef().trim());
                    List<UUID> parentIds = jdbc.queryForList(
                            "SELECT id FROM vendor_rework_cycles WHERE rework_ref = :ref",
                            new MapSqlParameterSource("ref", parentRef),
                            UUID.class);
                    if (!parentIds.isEmpty()) {
                        parentReworkId = parentIds.getFirst();
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }

            String mappedStatus = mapRemoteReworkStatus(c.status(), c.reworkDcNumber());
            int qty;
            int retSeen;
            int qcPend;
            int qcPass;
            int qcRej;
            try {
                qty = c.quantity() != null
                        ? Math.max(1, VendorQuantitySupport.requireWholeInt(c.quantity(), "rework.quantity"))
                        : 1;
                retSeen = c.totalReturnedQty() != null
                        ? VendorQuantitySupport.requireNonNegativeWholeInt(c.totalReturnedQty(), "rework.totalReturnedQty")
                        : 0;
                qcPend = c.qcPendingQty() != null
                        ? VendorQuantitySupport.requireNonNegativeWholeInt(c.qcPendingQty(), "rework.qcPendingQty")
                        : 0;
                qcPass = c.qcPassedQty() != null
                        ? VendorQuantitySupport.requireNonNegativeWholeInt(c.qcPassedQty(), "rework.qcPassedQty")
                        : 0;
                qcRej = c.qcRejectedQty() != null
                        ? VendorQuantitySupport.requireNonNegativeWholeInt(c.qcRejectedQty(), "rework.qcRejectedQty")
                        : 0;
            } catch (IllegalArgumentException ex) {
                String fracMsg = truncate("Rework " + reworkRef + ": " + ex.getMessage());
                log.error(fracMsg);
                jdbc.update("UPDATE vendor_marks SET return_anomaly = :msg, version = version + 1 WHERE id = :id",
                        new MapSqlParameterSource("id", markId).addValue("msg", fracMsg));
                continue;
            }
            Timestamp dispatchedAt = parseTimestampOrNull(c.dispatchedAt());

            List<Map<String, Object>> markVendorRows = jdbc.queryForList("""
                    SELECT vm.rm_vendor_id, COALESCE(vm.requested_vendor_name, v.name) AS vendor_name
                    FROM vendor_marks vm
                    LEFT JOIN vendors v ON v.id = vm.vendor_id
                    WHERE vm.id = :markId
                    """, new MapSqlParameterSource("markId", markId));
            String markRmVendorId = markVendorRows.isEmpty() ? null : blankToNull((String) markVendorRows.getFirst().get("rm_vendor_id"));
            String markVendorName = markVendorRows.isEmpty() ? null : blankToNull((String) markVendorRows.getFirst().get("vendor_name"));

            String parentVendorId = null;
            String parentVendorName = null;
            if (parentReworkId != null) {
                List<Map<String, Object>> pRows = jdbc.queryForList("""
                        SELECT rework_vendor_id, rework_vendor_name
                        FROM vendor_rework_cycles
                        WHERE id = :pid
                        """, new MapSqlParameterSource("pid", parentReworkId));
                if (!pRows.isEmpty()) {
                    parentVendorId = blankToNull((String) pRows.getFirst().get("rework_vendor_id"));
                    parentVendorName = blankToNull((String) pRows.getFirst().get("rework_vendor_name"));
                }
            }

            List<Map<String, Object>> existing = jdbc.queryForList("""
                    SELECT id, rm_returned_qty_seen, suggested_rm_vendor_id, suggested_vendor_name
                    FROM vendor_rework_cycles
                    WHERE rework_ref = :ref
                    FOR UPDATE
                    """, new MapSqlParameterSource("ref", reworkRef));

            UUID cycleId;
            if (existing.isEmpty()) {
                // RM mode: RM creates the reworkRef itself; save it on first sight.
                Integer maxCycle = jdbc.queryForObject(
                        "SELECT COALESCE(MAX(cycle_no), 0) FROM vendor_rework_cycles WHERE vendor_mark_id = :markId",
                        new MapSqlParameterSource("markId", markId),
                        Integer.class);
                int cycleNo = (maxCycle != null ? maxCycle : 0) + 1;
                cycleId = UUID.randomUUID();
                String actualVendorId = blankToNull(c.reworkVendorId());
                String actualVendorName = blankToNull(c.reworkVendorName());
                String expectedVendorId = parentVendorId != null ? parentVendorId : markRmVendorId;
                String expectedVendorName = parentVendorId != null ? parentVendorName : markVendorName;
                boolean rwVendorChanged = expectedVendorId != null && actualVendorId != null
                        && !expectedVendorId.equalsIgnoreCase(actualVendorId);
                String rwVendorNote = rwVendorChanged
                        ? "Vendor changed from " + (expectedVendorName != null ? expectedVendorName : expectedVendorId)
                            + " to " + (actualVendorName != null ? actualVendorName : actualVendorId)
                        : null;
                jdbc.update("""
                        INSERT INTO vendor_rework_cycles (
                            id, vendor_mark_id, request_id, parent_rework_id, cycle_no, rework_ref,
                            origin, qc_mode, quantity, rm_rework_item_id, rework_dc_id, rework_dc_number,
                            rework_vendor_id, rework_vendor_name, dispatched_at,
                            rm_returned_qty_seen, rm_qc_pending_qty, rm_qc_passed_qty, rm_qc_rejected_qty,
                            status, rework_vendor_changed, rework_vendor_change_note, created_at, updated_at
                        ) VALUES (
                            :id, :markId, :reqId, :parentId, :cycleNo, :reworkRef,
                            'RM', :qcMode, :qty, :rmItemId, :dcId, :dcNo,
                            :vId, :vName, :dispatchedAt,
                            :retSeen, :qcPend, :qcPass, :qcRej,
                            :status, :rwVendorChanged, :rwVendorNote, NOW(), NOW()
                        )
                        """, new MapSqlParameterSource()
                        .addValue("id", cycleId)
                        .addValue("markId", markId)
                        .addValue("reqId", requestId)
                        .addValue("parentId", parentReworkId)
                        .addValue("cycleNo", cycleNo)
                        .addValue("reworkRef", reworkRef)
                        .addValue("qcMode", verificationMode != null ? verificationMode : "RM")
                        .addValue("qty", qty)
                        .addValue("rmItemId", blankToNull(c.rmReworkItemId()))
                        .addValue("dcId", blankToNull(c.reworkDcId()))
                        .addValue("dcNo", blankToNull(c.reworkDcNumber()))
                        .addValue("vId", actualVendorId)
                        .addValue("vName", actualVendorName)
                        .addValue("dispatchedAt", dispatchedAt)
                        .addValue("retSeen", retSeen)
                        .addValue("qcPend", qcPend)
                        .addValue("qcPass", qcPass)
                        .addValue("qcRej", qcRej)
                        .addValue("status", mappedStatus)
                        .addValue("rwVendorChanged", rwVendorChanged)
                        .addValue("rwVendorNote", rwVendorNote));
            } else {
                cycleId = (UUID) existing.getFirst().get("id");
                int prevRetSeen = existing.getFirst().get("rm_returned_qty_seen") != null
                        ? ((Number) existing.getFirst().get("rm_returned_qty_seen")).intValue()
                        : 0;
                String suggestedVendorId = blankToNull((String) existing.getFirst().get("suggested_rm_vendor_id"));
                String suggestedVendorName = blankToNull((String) existing.getFirst().get("suggested_vendor_name"));
                String actualVendorId = blankToNull(c.reworkVendorId());
                String actualVendorName = blankToNull(c.reworkVendorName());
                String expectedVendorId = suggestedVendorId != null
                        ? suggestedVendorId
                        : (parentVendorId != null ? parentVendorId : markRmVendorId);
                String expectedVendorName = suggestedVendorId != null
                        ? suggestedVendorName
                        : (parentVendorId != null ? parentVendorName : markVendorName);
                boolean rwVendorChanged = expectedVendorId != null && actualVendorId != null
                        && !expectedVendorId.equalsIgnoreCase(actualVendorId);
                String rwVendorNote = rwVendorChanged
                        ? "Vendor changed from " + (expectedVendorName != null ? expectedVendorName : expectedVendorId)
                            + " to " + (actualVendorName != null ? actualVendorName : actualVendorId)
                        : null;

                jdbc.update("""
                        UPDATE vendor_rework_cycles
                        SET parent_rework_id = COALESCE(:parentId, parent_rework_id),
                            rm_rework_item_id = COALESCE(:rmItemId, rm_rework_item_id),
                            rework_dc_id = COALESCE(:dcId, rework_dc_id),
                            rework_dc_number = COALESCE(:dcNo, rework_dc_number),
                            rework_vendor_id = COALESCE(:vId, rework_vendor_id),
                            rework_vendor_name = COALESCE(:vName, rework_vendor_name),
                            dispatched_at = COALESCE(:dispatchedAt, dispatched_at),
                            rm_returned_qty_seen = GREATEST(rm_returned_qty_seen, :retSeen),
                            rm_qc_pending_qty = :qcPend,
                            rm_qc_passed_qty = GREATEST(rm_qc_passed_qty, :qcPass),
                            rm_qc_rejected_qty = GREATEST(rm_qc_rejected_qty, :qcRej),
                            status = :status,
                            send_error = CASE WHEN CAST(:dcNo AS text) IS NOT NULL THEN NULL ELSE send_error END,
                            rework_vendor_changed = CASE WHEN :rwVendorChanged = TRUE THEN TRUE ELSE rework_vendor_changed END,
                            rework_vendor_change_note = CASE WHEN :rwVendorChanged = TRUE THEN :rwVendorNote ELSE rework_vendor_change_note END,
                            updated_at = NOW()
                        WHERE id = :id
                        """, new MapSqlParameterSource()
                        .addValue("id", cycleId)
                        .addValue("parentId", parentReworkId)
                        .addValue("rmItemId", blankToNull(c.rmReworkItemId()))
                        .addValue("dcId", blankToNull(c.reworkDcId()))
                        .addValue("dcNo", blankToNull(c.reworkDcNumber()))
                        .addValue("vId", actualVendorId)
                        .addValue("vName", actualVendorName)
                        .addValue("dispatchedAt", dispatchedAt)
                        .addValue("retSeen", retSeen)
                        .addValue("qcPend", qcPend)
                        .addValue("qcPass", qcPass)
                        .addValue("qcRej", qcRej)
                        .addValue("status", mappedStatus)
                        .addValue("rwVendorChanged", rwVendorChanged)
                        .addValue("rwVendorNote", rwVendorNote));

                // S4: ON (PRODUCTION) rework return -> move rework piece(s) to QC_PENDING for Production re-inspection
                if ("PRODUCTION".equals(verificationMode) && retSeen > prevRetSeen) {
                    int delta = retSeen - prevRetSeen;
                    List<Map<String, Object>> rwOps = jdbc.queryForList("""
                            SELECT po.id AS po_id, po.piece_id, po.sc_id, po.status AS op_status
                            FROM vendor_rework_cycle_pieces vrcp
                            JOIN piece_operations po ON po.id = vrcp.piece_operation_id
                            JOIN pieces p ON p.id = po.piece_id
                            WHERE vrcp.rework_cycle_id = :cycleId
                              AND po.status IN ('WAITING', 'READY', 'PENDING')
                              AND NOT EXISTS (
                                  SELECT 1 FROM vendor_return_trip_pieces tp
                                  WHERE tp.piece_operation_id = po.id
                              )
                            ORDER BY p.serial_no ASC
                            LIMIT :delta
                            FOR UPDATE OF po
                            """, new MapSqlParameterSource("cycleId", cycleId).addValue("delta", delta));
                    if (!rwOps.isEmpty()) {
                        Integer maxTrip = jdbc.queryForObject(
                                "SELECT COALESCE(MAX(trip_no), 0) FROM vendor_return_trips WHERE vendor_mark_id = :markId",
                                new MapSqlParameterSource("markId", markId), Integer.class);
                        int tripNo = (maxTrip != null ? maxTrip : 0) + 1;
                        Integer maxGlobalSeen = jdbc.queryForObject(
                                "SELECT COALESCE(MAX(new_qty_seen), 0) FROM vendor_return_trips WHERE vendor_mark_id = :markId",
                                new MapSqlParameterSource("markId", markId), Integer.class);
                        int prevGlobal = maxGlobalSeen != null ? maxGlobalSeen : 0;
                        UUID tripId = UUID.randomUUID();
                        // R2-BUG-16: Store the actual delivery_challan_items.id (never dc_rework_items.id / rmReworkItemId)
                        // so subsequent PASS verdicts target a valid RM DC line instead of failing with HTTP 409.
                        String rwDcItemId = resolveReworkReturnDcItemId(requestId, cycleId, c.reworkDcId());
                        jdbc.update("""
                                INSERT INTO vendor_return_trips (
                                    id, vendor_mark_id, request_id, trip_no, prev_qty_seen, new_qty_seen, returned_qty, dc_item_id
                                ) VALUES (
                                    :id, :markId, :reqId, :tripNo, :prevSeen, :newSeen, :retQty, :dcItemId
                                )
                                """, new MapSqlParameterSource()
                                .addValue("id", tripId)
                                .addValue("markId", markId)
                                .addValue("reqId", requestId)
                                .addValue("tripNo", tripNo)
                                .addValue("prevSeen", prevGlobal)
                                .addValue("newSeen", prevGlobal + rwOps.size())
                                .addValue("retQty", rwOps.size())
                                .addValue("dcItemId", rwDcItemId));
                        Instant now = Instant.now();
                        for (Map<String, Object> ro : rwOps) {
                            UUID poId = (UUID) ro.get("po_id");
                            UUID pieceId = (UUID) ro.get("piece_id");
                            UUID scId = (UUID) ro.get("sc_id");
                            jdbc.update("""
                                    INSERT INTO vendor_return_trip_pieces (trip_id, piece_operation_id, piece_id)
                                    VALUES (:tripId, :poId, :pieceId)
                                    """, new MapSqlParameterSource()
                                    .addValue("tripId", tripId).addValue("poId", poId).addValue("pieceId", pieceId));
                            jdbc.update("UPDATE piece_operations SET status = 'QC_PENDING', version = version + 1 WHERE id = :poId",
                                    new MapSqlParameterSource("poId", poId));
                            jdbc.update("""
                                    INSERT INTO piece_events (
                                        id, sc_id, piece_id, piece_operation_id, event_type,
                                        from_status, to_status, actor_id, occurred_at, note
                                    ) VALUES (
                                        :id, :scId, :pieceId, :poId, 'VENDOR_RETURNED',
                                        :fromStatus, 'QC_PENDING', :actorId, :now, :note
                                    )
                                    """, new MapSqlParameterSource()
                                    .addValue("id", UUID.randomUUID())
                                    .addValue("scId", scId)
                                    .addValue("pieceId", pieceId)
                                    .addValue("poId", poId)
                                    .addValue("fromStatus", String.valueOf(ro.get("op_status")))
                                    .addValue("actorId", AuditService.SYSTEM_ACTOR_ID)
                                    .addValue("now", Timestamp.from(now))
                                    .addValue("note", "Rework returned" + (c.reworkDcNumber() != null ? " (DC " + c.reworkDcNumber() + ")" : "")));
                        }
                    }
                }
            }

            // Ensure RM/SINGLE-origin rework cycles link their failed piece(s) into vendor_rework_cycle_pieces
            if ("RM".equals(verificationMode) || "SINGLE".equals(verificationMode)) {
                linkRmReworkCyclePiecesIfMissing(markId, cycleId, parentReworkId, qty);
            }
            // S4.0b / R2-BUG-14: OFF (RM/SINGLE) rework advances ONLY on PASSED (or qcPass >= qty).
            // MARKED_OKAY alone never moves pieces or closes the line.
            if (("RM".equals(verificationMode) || "SINGLE".equals(verificationMode))
                    && ("PASSED".equals(mappedStatus) || qcPass >= qty)) {
                advanceRmReworkPassedPieces(markId, cycleId, c.reworkDcNumber());
            }
            // S3 C4: OFF (RM/SINGLE) closed without rework -> surface in Production Attention
            if (("RM".equals(verificationMode) || "SINGLE".equals(verificationMode))
                    && "CLOSED_NO_REWORK".equals(mappedStatus)) {
                surfaceClosedNoReworkAttention(markId, cycleId, c.reworkDcNumber());
            }
        }
    }

    private String resolveReworkReturnDcItemId(UUID requestId, UUID cycleId, String reworkDcId) {
        String trimmedDcId = blankToNull(reworkDcId);
        if (requestId != null && trimmedDcId != null) {
            List<String> dcLineIds = jdbc.queryForList("""
                    SELECT dc_item_id
                    FROM vendor_request_dc_lines
                    WHERE request_id = :reqId
                      AND dc_id = :dcId
                      AND dc_item_id IS NOT NULL
                    ORDER BY created_at ASC
                    LIMIT 1
                    """, new MapSqlParameterSource()
                    .addValue("reqId", requestId)
                    .addValue("dcId", trimmedDcId), String.class);
            if (dcLineIds != null && !dcLineIds.isEmpty()) {
                String found = blankToNull(dcLineIds.getFirst());
                if (found != null) {
                    return found;
                }
            }
        }
        if (cycleId != null) {
            List<String> verdictLineIds = jdbc.queryForList("""
                    SELECT vqv.dc_item_id
                    FROM vendor_rework_cycle_pieces vrcp
                    JOIN vendor_qc_verdicts vqv ON vqv.piece_id = vrcp.piece_id
                    WHERE vrcp.rework_cycle_id = :cycleId
                      AND vqv.request_id = :reqId
                      AND vqv.dc_item_id IS NOT NULL
                    ORDER BY vqv.submitted_at DESC
                    LIMIT 1
                    """, new MapSqlParameterSource()
                    .addValue("cycleId", cycleId)
                    .addValue("reqId", requestId), String.class);
            if (verdictLineIds != null && !verdictLineIds.isEmpty()) {
                String found = blankToNull(verdictLineIds.getFirst());
                if (found != null) {
                    return found;
                }
            }
        }
        return resolveDcItemIdForVerdict(requestId, null);
    }

    private UUID findLatestReworkRefForPieceOp(UUID pieceOperationId) {
        if (pieceOperationId == null) {
            return null;
        }
        List<UUID> refs = jdbc.queryForList("""
                SELECT vrc.rework_ref
                FROM vendor_rework_cycle_pieces vrcp
                JOIN vendor_rework_cycles vrc ON vrc.id = vrcp.rework_cycle_id
                WHERE vrcp.piece_operation_id = :poId
                  AND vrc.rework_ref IS NOT NULL
                ORDER BY vrc.cycle_no DESC, vrc.created_at DESC
                LIMIT 1
                """, new MapSqlParameterSource("poId", pieceOperationId), UUID.class);
        return (refs != null && !refs.isEmpty()) ? refs.getFirst() : null;
    }

    private void linkRmReworkCyclePiecesIfMissing(UUID markId, UUID reworkCycleId, UUID parentReworkId, int qty) {
        Integer existingLinks = jdbc.queryForObject(
                "SELECT COUNT(*) FROM vendor_rework_cycle_pieces WHERE rework_cycle_id = :cycleId",
                new MapSqlParameterSource("cycleId", reworkCycleId),
                Integer.class);
        if (existingLinks != null && existingLinks > 0) {
            return;
        }
        if (parentReworkId != null) {
            List<Map<String, Object>> parentPieces = jdbc.queryForList("""
                    SELECT piece_operation_id, piece_id
                    FROM vendor_rework_cycle_pieces
                    WHERE rework_cycle_id = :parentId
                    """, new MapSqlParameterSource("parentId", parentReworkId));
            for (Map<String, Object> pp : parentPieces) {
                jdbc.update("""
                        INSERT INTO vendor_rework_cycle_pieces (rework_cycle_id, piece_operation_id, piece_id)
                        VALUES (:cycleId, :poId, :pieceId)
                        ON CONFLICT DO NOTHING
                        """, new MapSqlParameterSource()
                        .addValue("cycleId", reworkCycleId)
                        .addValue("poId", pp.get("piece_operation_id"))
                        .addValue("pieceId", pp.get("piece_id")));
            }
            if (!parentPieces.isEmpty()) {
                return;
            }
        }
        List<Map<String, Object>> failedOps = jdbc.queryForList("""
                SELECT po.id AS piece_operation_id, po.piece_id
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                WHERE po.vendor_mark_id = :markId
                  AND po.status = 'FAILED'
                  AND p.status = 'ON_HOLD_QC_FAILED'
                  AND NOT EXISTS (
                      SELECT 1 FROM vendor_rework_cycle_pieces vrcp
                      JOIN vendor_rework_cycles vrc ON vrc.id = vrcp.rework_cycle_id
                      WHERE vrcp.piece_operation_id = po.id
                        AND vrc.vendor_mark_id = :markId
                  )
                ORDER BY p.serial_no ASC
                LIMIT :qty
                """, new MapSqlParameterSource("markId", markId).addValue("qty", Math.max(1, qty)));
        for (Map<String, Object> fo : failedOps) {
            jdbc.update("""
                    INSERT INTO vendor_rework_cycle_pieces (rework_cycle_id, piece_operation_id, piece_id)
                    VALUES (:cycleId, :poId, :pieceId)
                    ON CONFLICT DO NOTHING
                    """, new MapSqlParameterSource()
                    .addValue("cycleId", reworkCycleId)
                    .addValue("poId", fo.get("piece_operation_id"))
                    .addValue("pieceId", fo.get("piece_id")));
        }
    }

    private void advanceRmReworkPassedPieces(UUID markId, UUID reworkCycleId, String reworkDcNumber) {
        List<Map<String, Object>> failedOps = jdbc.queryForList("""
                SELECT po.id AS piece_operation_id, po.piece_id, po.sc_id,
                       p.sc_product_id, po.snapshot_step_id, p.serial_number,
                       po.status AS op_status, p.status AS piece_status
                FROM vendor_rework_cycle_pieces vrcp
                JOIN piece_operations po ON po.id = vrcp.piece_operation_id
                JOIN pieces p ON p.id = po.piece_id
                WHERE vrcp.rework_cycle_id = :cycleId
                  AND po.status = 'FAILED'
                  AND p.status = 'ON_HOLD_QC_FAILED'
                ORDER BY p.serial_no ASC
                FOR UPDATE OF po
                """, new MapSqlParameterSource("cycleId", reworkCycleId).addValue("markId", markId));
        if (failedOps.isEmpty()) {
            return;
        }
        VendorQcFinalizerPort finalizer = finalizerProvider.getIfAvailable();
        if (finalizer == null) {
            return;
        }
        Instant now = Instant.now();
        String note = "Passed after rework in RM" + (reworkDcNumber != null ? " (DC " + reworkDcNumber + ")" : "");
        List<UUID> poIds = failedOps.stream().map(r -> (UUID) r.get("piece_operation_id")).toList();
        jdbc.update("""
                UPDATE piece_operations
                SET status = 'QC_PENDING', version = version + 1
                WHERE id IN (:ids)
                """, new MapSqlParameterSource("ids", poIds));
        jdbc.update("""
                UPDATE pieces
                SET status = 'IN_PRODUCTION', updated_at = :now
                WHERE id IN (
                    SELECT piece_id FROM piece_operations WHERE id IN (:ids)
                )
                """, new MapSqlParameterSource("ids", poIds).addValue("now", Timestamp.from(now)));
        List<FinalizedPieceVerdict> toPass = failedOps.stream()
                .map(r -> new FinalizedPieceVerdict(
                        (UUID) r.get("piece_operation_id"),
                        (UUID) r.get("piece_id"),
                        (UUID) r.get("sc_id"),
                        (UUID) r.get("sc_product_id"),
                        (UUID) r.get("snapshot_step_id"),
                        String.valueOf(r.get("serial_number")),
                        "QC_PENDING",
                        "IN_PRODUCTION",
                        "PASS",
                        note))
                .toList();
        finalizer.finalizeApprovedPieceVerdicts(toPass, AuditService.SYSTEM_ACTOR_ID, now, false);
    }

    private void surfaceClosedNoReworkAttention(UUID markId, UUID reworkCycleId, String reworkDcNumber) {
        String note = "Rework closed without rework in RM"
                + (reworkDcNumber != null && !reworkDcNumber.isBlank() ? " (DC " + reworkDcNumber + ")" : "");
        List<Map<String, Object>> failedOps = jdbc.queryForList("""
                SELECT po.id AS piece_operation_id, po.piece_id, po.sc_id
                FROM vendor_rework_cycle_pieces vrcp
                JOIN piece_operations po ON po.id = vrcp.piece_operation_id
                WHERE vrcp.rework_cycle_id = :cycleId
                  AND po.status = 'FAILED'
                  AND NOT EXISTS (
                      SELECT 1 FROM qc_exceptions qe
                      WHERE qe.piece_id = po.piece_id
                        AND qe.status IN ('OPEN', 'DECIDED')
                  )
                """, new MapSqlParameterSource("cycleId", reworkCycleId));
        if (failedOps.isEmpty()) {
            jdbc.update("""
                    UPDATE vendor_marks
                    SET return_anomaly = CASE
                            WHEN return_anomaly IS NULL THEN :note
                            WHEN return_anomaly LIKE '%' || :note || '%' THEN return_anomaly
                            ELSE LEFT(return_anomaly || '; ' || :note, 500)
                        END,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource("markId", markId).addValue("note", note));
            return;
        }
        Timestamp nowTs = Timestamp.from(Instant.now());
        for (Map<String, Object> r : failedOps) {
            jdbc.update("""
                    INSERT INTO qc_exceptions (
                        id, sc_id, piece_id, piece_operation_id, exception_type,
                        reason, status, ecr_status, raised_by, raised_at, attempt_no, version
                    ) VALUES (
                        :id, :scId, :pieceId, :poId, 'OTHER',
                        :reason, 'OPEN', NULL, :raisedBy, :raisedAt, 1, 1
                    )
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("scId", r.get("sc_id"))
                    .addValue("pieceId", r.get("piece_id"))
                    .addValue("poId", r.get("piece_operation_id"))
                    .addValue("reason", note)
                    .addValue("raisedBy", AuditService.SYSTEM_ACTOR_ID)
                    .addValue("raisedAt", nowTs));
        }
    }

    static String mapRemoteReworkStatus(String rawStatus, String reworkDcNumber) {
        if (rawStatus != null && !rawStatus.isBlank()) {
            String s = rawStatus.trim().toUpperCase();
            return switch (s) {
                case "PENDING_ACK" -> "PENDING_ACK";
                case "MARKED_OKAY" -> "MARKED_OKAY";
                case "RE_DISPATCHED", "REWORK_DC_RAISED", "DISPATCHED" -> "RE_DISPATCHED";
                case "CLOSED_NO_REWORK" -> "CLOSED_NO_REWORK";
                case "PARTIALLY_RETURNED" -> "PARTIALLY_RETURNED";
                case "QC_PENDING" -> "QC_PENDING";
                case "PASSED" -> "PASSED";
                case "FAILED_REWORK" -> "FAILED_REWORK";
                default -> (reworkDcNumber != null && !reworkDcNumber.isBlank()) ? "RE_DISPATCHED" : "PENDING_ACK";
            };
        }
        return (reworkDcNumber != null && !reworkDcNumber.isBlank()) ? "RE_DISPATCHED" : "PENDING_ACK";
    }

    private static Timestamp parseTimestampOrNull(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            return Timestamp.from(Instant.parse(iso.trim()));
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * B2 SINGLE mode: RM is the sole QC authority.
     * Applies all-pass or all-reject deltas automatically to lowest serial_no unsettled returned pieces.
     * If one delta contains both pass and reject, holds the batch for Admin to select failed serial(s).
     * Never sends a verdict back to RM.
     */
    private void evaluateSingleRmVerdicts(
            UUID markId,
            UUID requestId,
            String verificationMode,
            int rmPassedTotal,
            int rmRejectedTotal,
            int settledRmPassed,
            int settledRmRejected,
            boolean hasReworkCycles) {
        int rmPassedDelta = rmPassedTotal - settledRmPassed;
        int rmRejectedDelta = rmRejectedTotal - settledRmRejected;

        if (rmPassedDelta == 0 && rmRejectedDelta == 0) {
            return;
        }
        if (rmPassedDelta < 0 || rmRejectedDelta < 0) {
            if (hasReworkCycles) {
                return;
            }
            String msg = "RM QC counters decreased (passed " + settledRmPassed + " -> " + rmPassedTotal
                    + ", rejected " + settledRmRejected + " -> " + rmRejectedTotal
                    + "). No pieces moved back; Admin review required.";
            jdbc.update("""
                    UPDATE vendor_marks
                    SET return_anomaly = :msg,
                        version = version + 1
                    WHERE id = :id
                    """, new MapSqlParameterSource("id", markId).addValue("msg", msg));
            return;
        }

        int totalDelta = rmPassedDelta + rmRejectedDelta;
        List<Map<String, Object>> candidates = jdbc.queryForList("""
                SELECT po.id AS piece_operation_id, po.piece_id, po.sc_id,
                       p.sc_product_id, po.snapshot_step_id, p.serial_number,
                       po.status AS op_status, p.status AS piece_status,
                       tp.trip_id
                FROM vendor_return_trip_pieces tp
                JOIN vendor_return_trips t ON t.id = tp.trip_id
                JOIN piece_operations po ON po.id = tp.piece_operation_id
                JOIN pieces p ON p.id = tp.piece_id
                WHERE t.vendor_mark_id = :markId
                  AND po.status = 'QC_PENDING'
                  AND NOT EXISTS (
                      SELECT 1 FROM vendor_qc_verdicts v
                      WHERE v.piece_operation_id = po.id
                        AND v.apply_status <> 'CLEARED'
                  )
                ORDER BY p.serial_no ASC
                FOR UPDATE OF po
                """, new MapSqlParameterSource("markId", markId));

        if (candidates.size() < totalDelta) {
            if (hasReworkCycles) {
                return;
            }
            String msg = "RM reported " + rmPassedDelta + " pass / " + rmRejectedDelta
                    + " reject delta, but only " + candidates.size()
                    + " unsettled returned piece(s) are pending in Production. Admin review required.";
            jdbc.update("""
                    UPDATE vendor_marks
                    SET return_anomaly = :msg,
                        version = version + 1
                    WHERE id = :id
                    """, new MapSqlParameterSource("id", markId).addValue("msg", msg));
            return;
        }

        if (rmPassedDelta > 0 && rmRejectedDelta > 0 && !"RM".equals(verificationMode)) {
            String msg = "Mixed RM QC batch held (" + rmPassedDelta + " pass / " + rmRejectedDelta
                    + " reject). Select which serial(s) failed in SINGLE Mixed RM QC Batches.";
            jdbc.update("""
                    UPDATE vendor_marks
                    SET return_anomaly = :msg,
                        version = version + 1
                    WHERE id = :id
                    """, new MapSqlParameterSource("id", markId).addValue("msg", msg));
            return;
        }

        List<Map<String, Object>> batch = candidates.subList(0, totalDelta);

        VendorQcFinalizerPort finalizer = finalizerProvider.getIfAvailable();
        if (finalizer == null) {
            throw new IllegalStateException("VendorQcFinalizerPort is not available");
        }
        Instant now = Instant.now();
        String failRemark = "Rejected in RM QC";
        List<FinalizedPieceVerdict> toFinalize = new ArrayList<>(totalDelta);
        List<String> verdictByIndex = new ArrayList<>(totalDelta);
        for (int idx = 0; idx < totalDelta; idx++) {
            Map<String, Object> w = batch.get(idx);
            String verdict = idx < rmPassedDelta ? "PASS" : "FAIL";
            String remark = "PASS".equals(verdict) ? null : failRemark;
            verdictByIndex.add(verdict);
            toFinalize.add(new FinalizedPieceVerdict(
                    (UUID) w.get("piece_operation_id"),
                    (UUID) w.get("piece_id"),
                    (UUID) w.get("sc_id"),
                    (UUID) w.get("sc_product_id"),
                    (UUID) w.get("snapshot_step_id"),
                    String.valueOf(w.get("serial_number")),
                    String.valueOf(w.get("op_status")),
                    String.valueOf(w.get("piece_status")),
                    verdict,
                    remark));
        }
        finalizer.finalizeApprovedPieceVerdicts(toFinalize, AuditService.SYSTEM_ACTOR_ID, now, false);

        for (int idx = 0; idx < totalDelta; idx++) {
            Map<String, Object> w = batch.get(idx);
            String verdict = verdictByIndex.get(idx);
            String remark = "PASS".equals(verdict) ? null : failRemark;
            jdbc.update("""
                    INSERT INTO vendor_qc_verdicts (
                        id, piece_operation_id, piece_id, vendor_mark_id, request_id, trip_id,
                        verification_mode, verdict, remark, rm_verdict_id,
                        apply_status, differs_from_rm, submitted_by, submitted_at, applied_at
                    ) VALUES (
                        :id, :poId, :pieceId, :markId, :reqId, :tripId,
                        :mode, :verdict, :remark, NULL,
                        'APPLIED', FALSE, :actorId, :now, :now
                    )
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("poId", w.get("piece_operation_id"))
                    .addValue("pieceId", w.get("piece_id"))
                    .addValue("markId", markId)
                    .addValue("reqId", requestId)
                    .addValue("tripId", w.get("trip_id"))
                    .addValue("mode", verificationMode)
                    .addValue("verdict", verdict)
                    .addValue("remark", remark)
                    .addValue("actorId", AuditService.SYSTEM_ACTOR_ID)
                    .addValue("now", Timestamp.from(now)));
        }

        jdbc.update("""
                UPDATE vendor_marks
                SET settled_rm_passed_qty = :rp,
                    settled_rm_rejected_qty = :rr,
                    return_anomaly = NULL,
                    verdict_send_status = NULL,
                    verdict_send_error = NULL,
                    version = version + 1
                WHERE id = :markId
                """, new MapSqlParameterSource()
                .addValue("markId", markId)
                .addValue("rp", rmPassedTotal)
                .addValue("rr", rmRejectedTotal));
    }

    /**
     * Outbox worker for PRODUCTION (ON) {@code RM_VENDOR_QC_VERDICT} sends.
     * Legacy SINGLE/DUAL/BOTH verdicts are never dispatched.
     * On 409 CONFLICT, stops retrying and surfaces conflict to Admin.
     */
    public int dispatchVerdictOutboxBatch() {
        if (!isV2Enabled()) {
            if (txTemplate != null) {
                flagPendingVerdictsWhenV2Disabled();
            }
            return 0;
        }
        if (rmPort == null || txTemplate == null) {
            return 0;
        }
        Instant now = Instant.now();
        Instant staleBefore = now.minus(STALE_IN_FLIGHT_AFTER);
        txTemplate.executeWithoutResult(status -> jdbc.update("""
                UPDATE outbox_events
                SET status = 'RETRY_SCHEDULED',
                    last_error = 'Recovered stale IN_FLIGHT for idempotent retry'
                WHERE event_type = :eventType
                  AND status = 'IN_FLIGHT'
                  AND attempt_started_at IS NOT NULL
                  AND attempt_started_at < :staleBefore
                """, new MapSqlParameterSource()
                .addValue("eventType", VERDICT_EVENT_TYPE)
                .addValue("staleBefore", Timestamp.from(staleBefore))));

        List<OutboxRow> claimed = txTemplate.execute(status -> jdbc.query("""
                WITH claimed AS (
                    SELECT id
                    FROM outbox_events
                    WHERE event_type = :eventType
                      AND status IN ('PENDING', 'RETRY_SCHEDULED')
                      AND next_retry_at <= :now
                    ORDER BY created_at ASC
                    LIMIT 10
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE outbox_events o
                SET status = 'IN_FLIGHT',
                    attempt_started_at = :now
                FROM claimed
                WHERE o.id = claimed.id
                RETURNING o.id, o.aggregate_id, o.payload::text AS payload_text, o.attempts
                """,
                new MapSqlParameterSource()
                        .addValue("eventType", VERDICT_EVENT_TYPE)
                        .addValue("now", Timestamp.from(now)),
                (rs, i) -> new OutboxRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("aggregate_id"),
                        rs.getString("payload_text"),
                        rs.getInt("attempts"))));

        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }
        for (OutboxRow row : claimed) {
            processVerdictOutboxRow(row);
        }
        return claimed.size();
    }

    private void processVerdictOutboxRow(OutboxRow row) {
        UUID markId;
        VendorQcVerdictPayload payload;
        try {
            markId = UUID.fromString(row.aggregateId());
            JsonNode n = objectMapper.readTree(row.payloadJson());
            String qcMode = n.hasNonNull("qcMode") ? n.get("qcMode").asString() : null;
            if (!"PRODUCTION".equals(qcMode)) {
                txTemplate.executeWithoutResult(s -> markOutbox(
                        row.id(), "PUBLISHED", row.attempts(), Instant.now(), null,
                        "Skipped: non-PRODUCTION verdict event"));
                return;
            }
            payload = new VendorQcVerdictPayload(
                    UUID.fromString(n.get("verdictId").asString()),
                    UUID.fromString(n.get("requestId").asString()),
                    n.get("passedQty").intValue(),
                    n.get("rejectedQty").intValue(),
                    n.hasNonNull("remarks") ? n.get("remarks").asString() : null,
                    qcMode,
                    n.hasNonNull("isFinal") ? n.get("isFinal").asBoolean() : Boolean.TRUE,
                    n.hasNonNull("reworkRef") ? UUID.fromString(n.get("reworkRef").asString()) : null,
                    n.hasNonNull("parentReworkRef") ? UUID.fromString(n.get("parentReworkRef").asString()) : null,
                    n.hasNonNull("dcItemId") ? n.get("dcItemId").asString() : null,
                    n.hasNonNull("action") ? n.get("action").asString() : null,
                    n.hasNonNull("quantity") ? n.get("quantity").intValue() : null,
                    n.hasNonNull("rmVendorId") ? n.get("rmVendorId").asString() : null);
        } catch (Exception ex) {
            String err = truncate("Invalid verdict outbox payload: " + ex.getMessage());
            txTemplate.executeWithoutResult(s -> markOutbox(row.id(), "DEAD_LETTER", row.attempts() + 1, Instant.now(), null, err));
            return;
        }

        String resolvedDcItemId = txTemplate.execute(s ->
                resolveDcItemIdForVerdict(payload.requestId(), payload.dcItemId()));
        // R2-BUG-16: For verdicts against a distinct new-vendor rework DC (whose items are not in
        // vendor_request_dc_lines because RM leaves requestId=null on the new rework DC line),
        // resolve the actual delivery_challan_items.id via GET /api/integration/dcs outside the DB tx.
        UUID targetCycleRef = "REWORK".equalsIgnoreCase(payload.action())
                ? payload.parentReworkRef()
                : payload.reworkRef();
        if (targetCycleRef != null) {
            Map<String, Object> distinctRwDc = txTemplate.execute(s -> {
                List<Map<String, Object>> rwRows = jdbc.queryForList("""
                        SELECT vrc.rework_dc_id, vrc.rework_dc_number, sh.sc_number, pr.name AS product_name
                        FROM vendor_rework_cycles vrc
                        JOIN vendor_marks vm ON vm.id = vrc.vendor_mark_id
                        JOIN sc_headers sh ON sh.id = vm.sc_id
                        JOIN sc_products sp ON sp.id = vm.sc_product_id
                        JOIN products pr ON pr.id = sp.product_id
                        WHERE vrc.rework_ref = :rwRef
                          AND vrc.rework_dc_id IS NOT NULL
                          AND NOT EXISTS (
                              SELECT 1 FROM vendor_request_dc_lines vrdl
                              WHERE vrdl.request_id = :reqId
                                AND vrdl.dc_id = vrc.rework_dc_id
                          )
                        LIMIT 1
                        """, new MapSqlParameterSource()
                        .addValue("rwRef", targetCycleRef)
                        .addValue("reqId", payload.requestId()));
                return rwRows.isEmpty() ? null : rwRows.getFirst();
            });
            if (distinctRwDc != null && rmPort != null) {
                var rwDcItemId = rmPort.findReworkDcItemId(
                        blankToNull((String) distinctRwDc.get("rework_dc_id")),
                        blankToNull((String) distinctRwDc.get("rework_dc_number")),
                        blankToNull((String) distinctRwDc.get("sc_number")),
                        blankToNull((String) distinctRwDc.get("product_name")));
                if (rwDcItemId.isPresent() && !rwDcItemId.get().isBlank()) {
                    resolvedDcItemId = rwDcItemId.get();
                }
            }
        }
        if (resolvedDcItemId == null) {
            String err = "Missing required dcItemId on QC verdict payload; cannot send to RM.";
            log.error("Verdict {} for mark {} (request {}) rejected before send: {}",
                    payload.verdictId(), markId, payload.requestId(), err);
            txTemplate.executeWithoutResult(s -> {
                markOutbox(row.id(), "DEAD_LETTER", row.attempts() + 1, Instant.now(), null, err);
                jdbc.update("""
                        UPDATE vendor_marks
                        SET verdict_send_status = 'FAILED',
                            verdict_send_error = :err,
                            version = version + 1
                        WHERE id = :markId
                        """, new MapSqlParameterSource("markId", markId).addValue("err", err));
            });
            return;
        }
        VendorQcVerdictPayload payloadToSend = resolvedDcItemId.equals(payload.dcItemId())
                ? payload
                : new VendorQcVerdictPayload(
                        payload.verdictId(),
                        payload.requestId(),
                        payload.passedQty(),
                        payload.rejectedQty(),
                        payload.remarks(),
                        payload.qcMode(),
                        payload.isFinal(),
                        payload.reworkRef(),
                        payload.parentReworkRef(),
                        resolvedDcItemId,
                        payload.action(),
                        payload.quantity(),
                        payload.rmVendorId());

        Integer prevPending = txTemplate.execute(s ->
                loadCurrentRmQcPendingQty(markId, payloadToSend.requestId(), payloadToSend.dcItemId()));

        // Strictly outside DB transaction
        RemoteCallResult<VendorQcVerdictRemoteResponse> res = rmPort.sendQcVerdict(payloadToSend);
        Instant doneAt = Instant.now();

        txTemplate.executeWithoutResult(s -> {
            if (res.isOk()) {
                Integer rPend = res.data() != null ? toIntOrNull(res.data().qcPendingQty()) : null;
                String pendingWarning = null;
                if (prevPending != null && prevPending > 0) {
                    if (rPend == null) {
                        pendingWarning = truncate(
                                "delivered; RM pending count not confirmed (before: "
                                        + prevPending + ", after: missing)");
                    } else if (rPend >= prevPending) {
                        pendingWarning = truncate(
                                "delivered; RM pending count not confirmed (before: "
                                        + prevPending + ", after: " + rPend + ")");
                    }
                }
                if (pendingWarning != null) {
                    log.warn("Verdict {} for mark {} (dcItemId={}): {}",
                            payloadToSend.verdictId(), markId, payloadToSend.dcItemId(), pendingWarning);
                }
                markOutbox(row.id(), "PUBLISHED", row.attempts(), doneAt, res.httpStatus(), pendingWarning);
                // S3 H3: Never let one verdict's success hide another verdict's DEAD_LETTER failure on the same mark.
                Integer otherDeadLetters = jdbc.queryForObject("""
                        SELECT COUNT(*)
                        FROM outbox_events
                        WHERE event_type = :eventType
                          AND aggregate_id = :agg
                          AND id <> :rowId
                          AND status = 'DEAD_LETTER'
                        """, new MapSqlParameterSource()
                        .addValue("eventType", VERDICT_EVENT_TYPE)
                        .addValue("agg", row.aggregateId())
                        .addValue("rowId", row.id()),
                        Integer.class);
                boolean hasOtherFailure = otherDeadLetters != null && otherDeadLetters > 0;
                if (!hasOtherFailure) {
                    jdbc.update("""
                            UPDATE vendor_marks
                            SET verdict_send_status = 'SENT',
                                verdict_send_error = :warn,
                                version = version + 1
                            WHERE id = :markId
                            """, new MapSqlParameterSource("markId", markId).addValue("warn", pendingWarning));
                }
                // Part A fix: immediately refresh RM QC counters from the verdict response snapshot
                if (res.data() != null) {
                    Integer rPass = toIntOrNull(res.data().qcPassedQty());
                    Integer rRej = toIntOrNull(res.data().qcRejectedQty());
                    if (payloadToSend.dcItemId() != null && !payloadToSend.dcItemId().isBlank()) {
                        jdbc.update("""
                                UPDATE vendor_request_dc_lines
                                SET rm_qc_pending_qty = COALESCE(:pend, rm_qc_pending_qty),
                                    rm_qc_passed_qty = COALESCE(:pass, rm_qc_passed_qty),
                                    rm_qc_rejected_qty = COALESCE(:rej, rm_qc_rejected_qty),
                                    dc_status = COALESCE(:dcStatus, dc_status),
                                    updated_at = NOW()
                                WHERE request_id = :reqId AND dc_item_id = :dcItemId
                                """, new MapSqlParameterSource()
                                .addValue("reqId", payloadToSend.requestId())
                                .addValue("dcItemId", payloadToSend.dcItemId())
                                .addValue("pend", rPend)
                                .addValue("pass", rPass)
                                .addValue("rej", rRej)
                                .addValue("dcStatus", blankToNull(res.data().dcStatus())));
                        jdbc.update("""
                                UPDATE vendor_marks vm
                                SET rm_qc_pending_qty = sub.sum_pend,
                                    rm_qc_passed_qty = sub.sum_pass,
                                    rm_qc_rejected_qty = sub.sum_rej
                                FROM (
                                    SELECT COALESCE(SUM(rm_qc_pending_qty), 0) AS sum_pend,
                                           COALESCE(SUM(rm_qc_passed_qty), 0) AS sum_pass,
                                           COALESCE(SUM(rm_qc_rejected_qty), 0) AS sum_rej
                                    FROM vendor_request_dc_lines
                                    WHERE vendor_mark_id = :markId
                                ) sub
                                WHERE vm.id = :markId
                                """, new MapSqlParameterSource()
                                .addValue("markId", markId));
                    } else if (rPend != null || rPass != null || rRej != null) {
                        jdbc.update("""
                                UPDATE vendor_marks
                                SET rm_qc_pending_qty = COALESCE(:pend, rm_qc_pending_qty),
                                    rm_qc_passed_qty = COALESCE(:pass, rm_qc_passed_qty),
                                    rm_qc_rejected_qty = COALESCE(:rej, rm_qc_rejected_qty)
                                WHERE id = :markId
                                """, new MapSqlParameterSource()
                                .addValue("markId", markId)
                                .addValue("pend", rPend)
                                .addValue("pass", rPass)
                                .addValue("rej", rRej));
                    }
                }
                if (payloadToSend.reworkRef() != null) {
                    jdbc.update("""
                            UPDATE vendor_rework_cycles
                            SET status = CASE WHEN status = 'PENDING_SEND' THEN 'SENT_TO_RM' ELSE status END,
                                send_error = NULL,
                                updated_at = NOW()
                            WHERE rework_ref = :reworkRef
                            """, new MapSqlParameterSource("reworkRef", payload.reworkRef()));
                }
            } else if (res.outcome() == RemoteCallOutcome.CONFLICT) {
                String err = truncate((res.errorCode() != null ? res.errorCode() + ": " : "") + res.message());
                markOutbox(row.id(), "DEAD_LETTER", row.attempts() + 1, doneAt, res.httpStatus(), err);
                jdbc.update("""
                        UPDATE vendor_marks
                        SET verdict_send_status = 'CONFLICT',
                            verdict_send_error = :err,
                            version = version + 1
                        WHERE id = :markId
                        """, new MapSqlParameterSource("markId", markId).addValue("err", err));
                if (payload.reworkRef() != null) {
                    jdbc.update("""
                            UPDATE vendor_rework_cycles
                            SET status = 'CONFLICT',
                                send_error = :err,
                                updated_at = NOW()
                            WHERE rework_ref = :reworkRef
                            """, new MapSqlParameterSource("reworkRef", payload.reworkRef()).addValue("err", err));
                }
            } else if (res.outcome() == RemoteCallOutcome.FEATURE_DISABLED
                    || (res.httpStatus() != null && res.httpStatus() >= 400
                        && res.httpStatus() < 500 && res.httpStatus() != 429)) {
                String err = truncate((res.errorCode() != null ? res.errorCode() + ": " : "") + res.message());
                markOutbox(row.id(), "DEAD_LETTER", row.attempts() + 1, doneAt, res.httpStatus(), err);
                jdbc.update("""
                        UPDATE vendor_marks
                        SET verdict_send_status = 'FAILED',
                            verdict_send_error = :err,
                            version = version + 1
                        WHERE id = :markId
                        """, new MapSqlParameterSource("markId", markId).addValue("err", err));
                if (payload.reworkRef() != null) {
                    jdbc.update("""
                            UPDATE vendor_rework_cycles
                            SET status = 'FAILED_SEND',
                                send_error = :err,
                                updated_at = NOW()
                            WHERE rework_ref = :reworkRef
                            """, new MapSqlParameterSource("reworkRef", payload.reworkRef()).addValue("err", err));
                }
            } else {
                String err = truncate((res.errorCode() != null ? res.errorCode() + ": " : "") + res.message());
                if (row.attempts() < RETRY_DELAYS.size()) {
                    Instant nextRetry = doneAt.plus(RETRY_DELAYS.get(row.attempts()));
                    jdbc.update("""
                            UPDATE outbox_events
                            SET status = 'RETRY_SCHEDULED',
                                attempts = :attempts,
                                next_retry_at = :nextRetry,
                                last_http_status = :httpStatus,
                                last_error = :err
                            WHERE id = :id
                            """, new MapSqlParameterSource()
                            .addValue("id", row.id())
                            .addValue("attempts", row.attempts() + 1)
                            .addValue("nextRetry", Timestamp.from(nextRetry))
                            .addValue("httpStatus", res.httpStatus())
                            .addValue("err", err));
                    jdbc.update("""
                            UPDATE vendor_marks
                            SET verdict_send_status = 'RETRY_SCHEDULED',
                                verdict_send_error = :err,
                                version = version + 1
                            WHERE id = :markId
                            """, new MapSqlParameterSource("markId", markId).addValue("err", err));
                } else {
                    markOutbox(row.id(), "DEAD_LETTER", row.attempts() + 1, doneAt, res.httpStatus(), err);
                    jdbc.update("""
                            UPDATE vendor_marks
                            SET verdict_send_status = 'FAILED',
                                verdict_send_error = :err,
                                version = version + 1
                            WHERE id = :markId
                            """, new MapSqlParameterSource("markId", markId).addValue("err", err));
                    if (payload.reworkRef() != null) {
                        jdbc.update("""
                                UPDATE vendor_rework_cycles
                                SET status = 'FAILED_SEND',
                                    send_error = :err,
                                    updated_at = NOW()
                                WHERE rework_ref = :reworkRef
                                """, new MapSqlParameterSource("reworkRef", payload.reworkRef()).addValue("err", err));
                    }
                }
            }
        });
    }

    @Transactional(readOnly = true)
    public List<SingleMixedBatchItem> listSingleMixedBatches() {
        MapSqlParameterSource params = new MapSqlParameterSource("v2Enabled", isV2Enabled());
        // S3 C3: Scope mixed RM QC batches per DC line (fallback to mark level when no dc lines exist).
        List<Map<String, Object>> lineRows = jdbc.queryForList("""
                SELECT vm.id, vm.request_id, sh.sc_number, pr.name AS product_name,
                       o.name AS operation_name, COALESCE(vrdl.vendor_name, v.name) AS vendor_name,
                       vrdl.dc_number, vrdl.dc_item_id,
                       vrdl.rm_qc_passed_qty - vrdl.settled_rm_passed_qty AS rm_passed_delta,
                       vrdl.rm_qc_rejected_qty - vrdl.settled_rm_rejected_qty AS rm_rejected_delta
                FROM vendor_request_dc_lines vrdl
                JOIN vendor_marks vm ON vm.id = vrdl.vendor_mark_id
                JOIN sc_headers sh ON sh.id = vm.sc_id
                JOIN sc_products sp ON sp.id = vm.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN operations o ON o.id = vm.operation_id
                JOIN vendors v ON v.id = vm.vendor_id
                WHERE (vm.verification_mode = 'SINGLE' OR (:v2Enabled = TRUE AND vm.verification_mode = 'RM'))
                  AND vm.status <> 'CANCELLED'
                  AND (vrdl.rm_qc_passed_qty - vrdl.settled_rm_passed_qty) > 0
                  AND (vrdl.rm_qc_rejected_qty - vrdl.settled_rm_rejected_qty) > 0
                ORDER BY vrdl.created_at ASC
                LIMIT 100
                """, params);
        List<Map<String, Object>> legacyMarkRows = jdbc.queryForList("""
                SELECT vm.id, vm.request_id, sh.sc_number, pr.name AS product_name,
                       o.name AS operation_name, v.name AS vendor_name, vm.dc_number,
                       NULL::VARCHAR AS dc_item_id,
                       vm.rm_qc_passed_qty - vm.settled_rm_passed_qty AS rm_passed_delta,
                       vm.rm_qc_rejected_qty - vm.settled_rm_rejected_qty AS rm_rejected_delta
                FROM vendor_marks vm
                JOIN sc_headers sh ON sh.id = vm.sc_id
                JOIN sc_products sp ON sp.id = vm.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN operations o ON o.id = vm.operation_id
                JOIN vendors v ON v.id = vm.vendor_id
                WHERE (vm.verification_mode = 'SINGLE' OR (:v2Enabled = TRUE AND vm.verification_mode = 'RM'))
                  AND vm.status <> 'CANCELLED'
                  AND NOT EXISTS (
                      SELECT 1 FROM vendor_request_dc_lines l WHERE l.vendor_mark_id = vm.id
                  )
                  AND (vm.rm_qc_passed_qty - vm.settled_rm_passed_qty) > 0
                  AND (vm.rm_qc_rejected_qty - vm.settled_rm_rejected_qty) > 0
                ORDER BY vm.created_at ASC
                LIMIT 100
                """, params);
        List<Map<String, Object>> rows = new ArrayList<>(lineRows.size() + legacyMarkRows.size());
        rows.addAll(lineRows);
        rows.addAll(legacyMarkRows);
        List<SingleMixedBatchItem> result = new ArrayList<>();
        for (Map<String, Object> m : rows) {
            UUID markId = (UUID) m.get("id");
            String dcItemId = blankToNull((String) m.get("dc_item_id"));
            int passDelta = ((Number) m.get("rm_passed_delta")).intValue();
            int rejDelta = ((Number) m.get("rm_rejected_delta")).intValue();
            int totalDelta = passDelta + rejDelta;
            String pieceSql = dcItemId != null ? """
                    SELECT po.id AS piece_operation_id, po.piece_id, p.serial_number, p.serial_no
                    FROM vendor_return_trip_pieces tp
                    JOIN vendor_return_trips t ON t.id = tp.trip_id
                    JOIN piece_operations po ON po.id = tp.piece_operation_id
                    JOIN pieces p ON p.id = tp.piece_id
                    WHERE t.vendor_mark_id = :markId
                      AND t.dc_item_id = :dcItemId
                      AND po.status = 'QC_PENDING'
                      AND NOT EXISTS (
                          SELECT 1 FROM vendor_qc_verdicts v
                          WHERE v.piece_operation_id = po.id
                            AND v.apply_status <> 'CLEARED'
                      )
                    ORDER BY p.serial_no ASC
                    LIMIT :totalDelta
                    """ : """
                    SELECT po.id AS piece_operation_id, po.piece_id, p.serial_number, p.serial_no
                    FROM vendor_return_trip_pieces tp
                    JOIN vendor_return_trips t ON t.id = tp.trip_id
                    JOIN piece_operations po ON po.id = tp.piece_operation_id
                    JOIN pieces p ON p.id = tp.piece_id
                    WHERE t.vendor_mark_id = :markId
                      AND po.status = 'QC_PENDING'
                      AND NOT EXISTS (
                          SELECT 1 FROM vendor_qc_verdicts v
                          WHERE v.piece_operation_id = po.id
                            AND v.apply_status <> 'CLEARED'
                      )
                    ORDER BY p.serial_no ASC
                    LIMIT :totalDelta
                    """;
            List<SingleMixedBatchPiece> pieces = jdbc.query(
                    pieceSql,
                    new MapSqlParameterSource("markId", markId)
                            .addValue("dcItemId", dcItemId)
                            .addValue("totalDelta", totalDelta),
                    (rs, i) -> new SingleMixedBatchPiece(
                            rs.getObject("piece_operation_id", UUID.class),
                            rs.getObject("piece_id", UUID.class),
                            rs.getString("serial_number"),
                            rs.getInt("serial_no")));
            result.add(new SingleMixedBatchItem(
                    markId,
                    (UUID) m.get("request_id"),
                    (String) m.get("sc_number"),
                    (String) m.get("product_name"),
                    (String) m.get("operation_name"),
                    (String) m.get("vendor_name"),
                    (String) m.get("dc_number"),
                    dcItemId,
                    passDelta,
                    rejDelta,
                    pieces));
        }
        return result;
    }

    @Transactional
    public SingleMixedBatchResolveResponse resolveSingleMixedBatch(
            UUID markId,
            List<UUID> failedPieceOperationIds,
            String reason,
            UUID actorId) {
        return resolveSingleMixedBatch(markId, null, failedPieceOperationIds, reason, actorId);
    }

    @Transactional
    public SingleMixedBatchResolveResponse resolveSingleMixedBatch(
            UUID markId,
            String dcItemId,
            List<UUID> failedPieceOperationIds,
            String reason,
            UUID actorId) {
        if (markId == null) {
            throw new ValidationException("vendorMarkId is required");
        }
        String scopedDcItemId = blankToNull(dcItemId);
        List<Map<String, Object>> markRows = jdbc.queryForList("""
                SELECT id, request_id, verification_mode, status,
                       rm_qc_passed_qty, rm_qc_rejected_qty,
                       settled_rm_passed_qty, settled_rm_rejected_qty
                FROM vendor_marks
                WHERE id = :id
                FOR UPDATE
                """, new MapSqlParameterSource("id", markId));
        if (markRows.isEmpty()) {
            throw new NotFoundException("Vendor mark not found: " + markId);
        }
        Map<String, Object> m = markRows.getFirst();
        String vmMode = String.valueOf(m.get("verification_mode"));
        if (!"SINGLE".equals(vmMode) && !(isV2Enabled() && "RM".equals(vmMode))) {
            throw new ValidationException("Vendor mark is not in SINGLE / RM verification mode");
        }

        int rmPassedTotal;
        int rmRejectedTotal;
        int settledRmPassed;
        int settledRmRejected;
        if (scopedDcItemId != null) {
            List<Map<String, Object>> lineRows = jdbc.queryForList("""
                    SELECT rm_qc_passed_qty, rm_qc_rejected_qty,
                           settled_rm_passed_qty, settled_rm_rejected_qty
                    FROM vendor_request_dc_lines
                    WHERE vendor_mark_id = :markId AND dc_item_id = :dcItemId
                    FOR UPDATE
                    """, new MapSqlParameterSource("markId", markId).addValue("dcItemId", scopedDcItemId));
            if (lineRows.isEmpty()) {
                throw new NotFoundException("DC line not found for mark " + markId + " and dcItemId " + scopedDcItemId);
            }
            Map<String, Object> line = lineRows.getFirst();
            rmPassedTotal = ((Number) line.get("rm_qc_passed_qty")).intValue();
            rmRejectedTotal = ((Number) line.get("rm_qc_rejected_qty")).intValue();
            settledRmPassed = ((Number) line.get("settled_rm_passed_qty")).intValue();
            settledRmRejected = ((Number) line.get("settled_rm_rejected_qty")).intValue();
        } else {
            rmPassedTotal = ((Number) m.get("rm_qc_passed_qty")).intValue();
            rmRejectedTotal = ((Number) m.get("rm_qc_rejected_qty")).intValue();
            settledRmPassed = ((Number) m.get("settled_rm_passed_qty")).intValue();
            settledRmRejected = ((Number) m.get("settled_rm_rejected_qty")).intValue();
        }

        int passDelta = rmPassedTotal - settledRmPassed;
        int rejDelta = rmRejectedTotal - settledRmRejected;
        if (passDelta <= 0 || rejDelta <= 0) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "No open mixed RM QC batch found for this mark/line");
        }
        int totalDelta = passDelta + rejDelta;

        java.util.Set<UUID> failedSet = new java.util.LinkedHashSet<>();
        if (failedPieceOperationIds != null) {
            failedSet.addAll(failedPieceOperationIds);
        }
        if (failedSet.size() != rejDelta) {
            throw new ValidationException("Select exactly " + rejDelta + " failed serial(s) (got " + failedSet.size() + ")");
        }

        String candSql = scopedDcItemId != null ? """
                SELECT po.id AS piece_operation_id, po.piece_id, po.sc_id,
                       p.sc_product_id, po.snapshot_step_id, p.serial_number,
                       po.status AS op_status, p.status AS piece_status,
                       tp.trip_id
                FROM vendor_return_trip_pieces tp
                JOIN vendor_return_trips t ON t.id = tp.trip_id
                JOIN piece_operations po ON po.id = tp.piece_operation_id
                JOIN pieces p ON p.id = tp.piece_id
                WHERE t.vendor_mark_id = :markId
                  AND t.dc_item_id = :dcItemId
                  AND po.status = 'QC_PENDING'
                  AND NOT EXISTS (
                      SELECT 1 FROM vendor_qc_verdicts v
                      WHERE v.piece_operation_id = po.id
                        AND v.apply_status <> 'CLEARED'
                  )
                ORDER BY p.serial_no ASC
                LIMIT :totalDelta
                FOR UPDATE OF po
                """ : """
                SELECT po.id AS piece_operation_id, po.piece_id, po.sc_id,
                       p.sc_product_id, po.snapshot_step_id, p.serial_number,
                       po.status AS op_status, p.status AS piece_status,
                       tp.trip_id
                FROM vendor_return_trip_pieces tp
                JOIN vendor_return_trips t ON t.id = tp.trip_id
                JOIN piece_operations po ON po.id = tp.piece_operation_id
                JOIN pieces p ON p.id = tp.piece_id
                WHERE t.vendor_mark_id = :markId
                  AND po.status = 'QC_PENDING'
                  AND NOT EXISTS (
                      SELECT 1 FROM vendor_qc_verdicts v
                      WHERE v.piece_operation_id = po.id
                        AND v.apply_status <> 'CLEARED'
                  )
                ORDER BY p.serial_no ASC
                LIMIT :totalDelta
                FOR UPDATE OF po
                """;
        List<Map<String, Object>> candidates = jdbc.queryForList(
                candSql,
                new MapSqlParameterSource("markId", markId)
                        .addValue("dcItemId", scopedDcItemId)
                        .addValue("totalDelta", totalDelta));
        if (candidates.size() < totalDelta) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT,
                    "Expected " + totalDelta + " unsettled returned piece(s), found " + candidates.size());
        }

        java.util.Set<UUID> candidateIds = new java.util.HashSet<>();
        for (Map<String, Object> c : candidates) {
            candidateIds.add((UUID) c.get("piece_operation_id"));
        }
        for (UUID fid : failedSet) {
            if (!candidateIds.contains(fid)) {
                throw new ValidationException("Selected pieceOperationId is not in this held batch: " + fid);
            }
        }

        VendorQcFinalizerPort finalizer = finalizerProvider.getIfAvailable();
        if (finalizer == null) {
            throw new IllegalStateException("VendorQcFinalizerPort is not available");
        }
        Instant now = Instant.now();
        String trimmedReason = blankToNull(reason);
        UUID requestId = (UUID) m.get("request_id");
        UUID resolvedBy = actorId != null ? actorId : AuditService.SYSTEM_ACTOR_ID;

        List<FinalizedPieceVerdict> toFinalize = new ArrayList<>(candidates.size());
        for (Map<String, Object> w : candidates) {
            UUID poId = (UUID) w.get("piece_operation_id");
            boolean isFail = failedSet.contains(poId);
            String verdict = isFail ? "FAIL" : "PASS";
            String remark = isFail
                    ? (trimmedReason != null ? trimmedReason : "Rejected in RM QC")
                    : trimmedReason;
            toFinalize.add(new FinalizedPieceVerdict(
                    poId,
                    (UUID) w.get("piece_id"),
                    (UUID) w.get("sc_id"),
                    (UUID) w.get("sc_product_id"),
                    (UUID) w.get("snapshot_step_id"),
                    String.valueOf(w.get("serial_number")),
                    String.valueOf(w.get("op_status")),
                    String.valueOf(w.get("piece_status")),
                    verdict,
                    remark));
        }
        finalizer.finalizeApprovedPieceVerdicts(toFinalize, resolvedBy, now, false);

        for (Map<String, Object> w : candidates) {
            UUID poId = (UUID) w.get("piece_operation_id");
            boolean isFail = failedSet.contains(poId);
            String verdict = isFail ? "FAIL" : "PASS";
            String remark = isFail
                    ? (trimmedReason != null ? trimmedReason : "Rejected in RM QC")
                    : trimmedReason;
            jdbc.update("""
                    INSERT INTO vendor_qc_verdicts (
                        id, piece_operation_id, piece_id, vendor_mark_id, request_id, trip_id,
                        verification_mode, verdict, remark, rm_verdict_id,
                        apply_status, differs_from_rm, submitted_by, submitted_at, applied_at,
                        resolved_by, resolved_at, resolution_reason, dc_item_id
                    ) VALUES (
                        :id, :poId, :pieceId, :markId, :reqId, :tripId,
                        :mode, :verdict, :remark, NULL,
                        'APPLIED', FALSE, :sysActorId, :now, :now,
                        :resolvedBy, :now, :reason, :dcItemId
                    )
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("poId", poId)
                    .addValue("pieceId", w.get("piece_id"))
                    .addValue("markId", markId)
                    .addValue("reqId", requestId)
                    .addValue("tripId", w.get("trip_id"))
                    .addValue("mode", vmMode)
                    .addValue("verdict", verdict)
                    .addValue("remark", remark)
                    .addValue("sysActorId", AuditService.SYSTEM_ACTOR_ID)
                    .addValue("resolvedBy", resolvedBy)
                    .addValue("now", Timestamp.from(now))
                    .addValue("reason", trimmedReason)
                    .addValue("dcItemId", scopedDcItemId));
        }

        if (scopedDcItemId != null) {
            jdbc.update("""
                    UPDATE vendor_request_dc_lines
                    SET settled_rm_passed_qty = :rp,
                        settled_rm_rejected_qty = :rr,
                        updated_at = NOW()
                    WHERE vendor_mark_id = :markId AND dc_item_id = :dcItemId
                    """, new MapSqlParameterSource()
                    .addValue("markId", markId)
                    .addValue("dcItemId", scopedDcItemId)
                    .addValue("rp", rmPassedTotal)
                    .addValue("rr", rmRejectedTotal));
            jdbc.update("""
                    UPDATE vendor_marks vm
                    SET settled_rm_passed_qty = sub.sum_rp,
                        settled_rm_rejected_qty = sub.sum_rr,
                        return_anomaly = NULL,
                        verdict_send_status = NULL,
                        verdict_send_error = NULL,
                        version = version + 1
                    FROM (
                        SELECT COALESCE(SUM(settled_rm_passed_qty), 0) AS sum_rp,
                               COALESCE(SUM(settled_rm_rejected_qty), 0) AS sum_rr
                        FROM vendor_request_dc_lines
                        WHERE vendor_mark_id = :markId
                    ) sub
                    WHERE vm.id = :markId
                    """, new MapSqlParameterSource("markId", markId));
        } else {
            jdbc.update("""
                    UPDATE vendor_marks
                    SET settled_rm_passed_qty = :rp,
                        settled_rm_rejected_qty = :rr,
                        return_anomaly = NULL,
                        verdict_send_status = NULL,
                        verdict_send_error = NULL,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource()
                    .addValue("markId", markId)
                    .addValue("rp", rmPassedTotal)
                    .addValue("rr", rmRejectedTotal));
        }

        return new SingleMixedBatchResolveResponse(markId, passDelta, rejDelta, "RESOLVED");
    }

    public record SingleMixedBatchPiece(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            int serialNo) {
    }

    public record SingleMixedBatchItem(
            UUID vendorMarkId,
            UUID requestId,
            String scNumber,
            String productName,
            String operationName,
            String vendorName,
            String dcNumber,
            String dcItemId,
            int rmPassedDelta,
            int rmRejectedDelta,
            List<SingleMixedBatchPiece> pieces) {
        public SingleMixedBatchItem(
                UUID vendorMarkId,
                UUID requestId,
                String scNumber,
                String productName,
                String operationName,
                String vendorName,
                String dcNumber,
                int rmPassedDelta,
                int rmRejectedDelta,
                List<SingleMixedBatchPiece> pieces) {
            this(vendorMarkId, requestId, scNumber, productName, operationName, vendorName,
                    dcNumber, null, rmPassedDelta, rmRejectedDelta, pieces);
        }
    }

    public record SingleMixedBatchResolveResponse(
            UUID vendorMarkId,
            int passedApplied,
            int rejectedApplied,
            String status) {
    }

    @Transactional(readOnly = true)
    public List<AnomalyItem> listAnomalies() {
        return jdbc.query("""
                SELECT vm.id, vm.request_id, sh.sc_number, pr.name AS product_name,
                       o.name AS operation_name, v.name AS vendor_name, vm.dc_number,
                       vm.return_anomaly, vm.last_poll_error, vm.last_poll_error_at,
                       vm.verdict_send_status, vm.verdict_send_error
                FROM vendor_marks vm
                JOIN sc_headers sh ON sh.id = vm.sc_id
                JOIN sc_products sp ON sp.id = vm.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN operations o ON o.id = vm.operation_id
                JOIN vendors v ON v.id = vm.vendor_id
                WHERE vm.return_anomaly IS NOT NULL
                   OR vm.last_poll_error IS NOT NULL
                   OR vm.verdict_send_status IN ('CONFLICT', 'FAILED')
                   OR (vm.verdict_send_status = 'SENT' AND vm.verdict_send_error IS NOT NULL)
                ORDER BY vm.created_at DESC
                LIMIT 100
                """, (rs, i) -> {
            Timestamp pollErrTs = rs.getTimestamp("last_poll_error_at");
            return new AnomalyItem(
                    rs.getObject("id", UUID.class),
                    rs.getObject("request_id", UUID.class),
                    rs.getString("sc_number"),
                    rs.getString("product_name"),
                    rs.getString("operation_name"),
                    rs.getString("vendor_name"),
                    rs.getString("dc_number"),
                    rs.getString("return_anomaly"),
                    rs.getString("last_poll_error"),
                    pollErrTs != null ? pollErrTs.toInstant().toString() : null,
                    rs.getString("verdict_send_status"),
                    rs.getString("verdict_send_error"));
        });
    }

    @Transactional
    public void retryFailedVerdictSend(UUID markId) {
        int updated = jdbc.update("""
                UPDATE outbox_events
                SET status = 'PENDING',
                    attempts = 0,
                    next_retry_at = NOW(),
                    last_error = NULL
                WHERE event_type = :eventType
                  AND aggregate_id = :aggregateId
                  AND status IN ('DEAD_LETTER', 'RETRY_SCHEDULED', 'AMBIGUOUS_TIMEOUT')
                """, new MapSqlParameterSource()
                .addValue("eventType", VERDICT_EVENT_TYPE)
                .addValue("aggregateId", markId.toString()));
        if (updated == 0) {
            throw new ValidationException("No failed verdict outbox event found to retry");
        }
        jdbc.update("""
                UPDATE vendor_marks
                SET verdict_send_status = 'PENDING',
                    verdict_send_error = NULL,
                    version = version + 1
                WHERE id = :markId
                """, new MapSqlParameterSource("markId", markId));
    }

    private void markOutbox(UUID id, String status, int attempts, Instant sentAt, Integer httpStatus, String error) {
        jdbc.update("""
                UPDATE outbox_events
                SET status = :status,
                    attempts = :attempts,
                    sent_at = :sentAt,
                    last_http_status = :httpStatus,
                    last_error = :error
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("status", status)
                .addValue("attempts", attempts)
                .addValue("sentAt", Timestamp.from(sentAt))
                .addValue("httpStatus", httpStatus)
                .addValue("error", error));
    }

    private static Integer resolveTotalReturnedQty(VendorDcRequestRemoteResponse r) {
        if (r.totalReturnedQty() != null) {
            return VendorQuantitySupport.requireNonNegativeWholeInt(r.totalReturnedQty(), "totalReturnedQty");
        }
        if (r.qcPendingQty() != null && r.qcPassedQty() != null && r.qcRejectedQty() != null) {
            BigDecimal sum = r.qcPendingQty().add(r.qcPassedQty()).add(r.qcRejectedQty());
            return VendorQuantitySupport.requireNonNegativeWholeInt(sum, "sum(qcPending+qcPassed+qcRejected)");
        }
        return null;
    }

    private static Integer toIntOrNull(BigDecimal d) {
        return VendorQuantitySupport.requireNonNegativeWholeIntOrNull(d, "qcCounter");
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private static String truncate(String msg) {
        if (msg == null || msg.isBlank()) {
            return "Unknown error";
        }
        String trimmed = msg.trim();
        return trimmed.length() <= MAX_ERROR_LENGTH ? trimmed : trimmed.substring(0, MAX_ERROR_LENGTH - 3) + "...";
    }

    private record OutboxRow(UUID id, String aggregateId, String payloadJson, int attempts) {
    }

    @Transactional(readOnly = true)
    public List<ReworkCycleItem> listReworkCycles() {
        if (!isV2Enabled()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT vrc.id, vrc.vendor_mark_id, vrc.request_id, vrc.parent_rework_id,
                       vrc.cycle_no, vrc.rework_ref, vrc.origin, vrc.qc_mode, vrc.quantity,
                       vrc.remarks, vrc.rm_rework_item_id, vrc.rework_dc_id, vrc.rework_dc_number,
                       vrc.rework_vendor_name, vrc.rework_vendor_changed, vrc.rework_vendor_change_note,
                       vrc.rm_returned_qty_seen,
                       vrc.rm_qc_pending_qty, vrc.rm_qc_passed_qty, vrc.rm_qc_rejected_qty,
                       vrc.status, vrc.send_error, vrc.created_at, vrc.updated_at,
                       sh.sc_number, pr.name AS product_name, o.name AS operation_name,
                       v.name AS original_vendor_name, vm.dc_number AS original_dc_number,
                       (
                           SELECT ARRAY_AGG(p.serial_number ORDER BY p.serial_no ASC)
                           FROM vendor_rework_cycle_pieces vrcp
                           JOIN pieces p ON p.id = vrcp.piece_id
                           WHERE vrcp.rework_cycle_id = vrc.id
                       ) AS piece_serials
                FROM vendor_rework_cycles vrc
                JOIN vendor_marks vm ON vm.id = vrc.vendor_mark_id
                JOIN sc_headers sh ON sh.id = vm.sc_id
                JOIN sc_products sp ON sp.id = vm.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN operations o ON o.id = vm.operation_id
                JOIN vendors v ON v.id = vm.vendor_id
                ORDER BY vrc.created_at DESC
                LIMIT 100
                """, (rs, i) -> {
            List<String> serials = new ArrayList<>();
            java.sql.Array arr = rs.getArray("piece_serials");
            if (arr != null) {
                for (String s : (String[]) arr.getArray()) {
                    serials.add(s);
                }
            }
            Timestamp createdTs = rs.getTimestamp("created_at");
            Timestamp updatedTs = rs.getTimestamp("updated_at");
            return new ReworkCycleItem(
                    rs.getObject("id", UUID.class),
                    rs.getObject("vendor_mark_id", UUID.class),
                    rs.getObject("request_id", UUID.class),
                    rs.getObject("parent_rework_id", UUID.class),
                    rs.getInt("cycle_no"),
                    rs.getObject("rework_ref", UUID.class),
                    rs.getString("origin"),
                    rs.getString("qc_mode"),
                    rs.getInt("quantity"),
                    rs.getString("remarks"),
                    rs.getString("rm_rework_item_id"),
                    rs.getString("rework_dc_number"),
                    rs.getString("rework_vendor_name"),
                    rs.getBoolean("rework_vendor_changed"),
                    rs.getString("rework_vendor_change_note"),
                    rs.getInt("rm_returned_qty_seen"),
                    rs.getInt("rm_qc_pending_qty"),
                    rs.getInt("rm_qc_passed_qty"),
                    rs.getInt("rm_qc_rejected_qty"),
                    rs.getString("status"),
                    rs.getString("send_error"),
                    rs.getString("sc_number"),
                    rs.getString("product_name"),
                    rs.getString("operation_name"),
                    rs.getString("original_vendor_name"),
                    rs.getString("original_dc_number"),
                    serials,
                    createdTs != null ? createdTs.toInstant().toString() : null,
                    updatedTs != null ? updatedTs.toInstant().toString() : null);
        });
    }

    @Transactional(readOnly = true)
    public List<RmReworkItem> listRmReworkItems() {
        // S3 C4: Read-only RM rework view when Production QC switch is OFF (no Production QC actions).
        return jdbc.query("""
                SELECT vrc.id, vrc.vendor_mark_id, vrc.request_id, vrc.cycle_no, vrc.rework_ref,
                       vrc.qc_mode, vrc.quantity, vrc.rm_rework_item_id, vrc.rework_dc_number,
                       vrc.rework_vendor_name, vrc.rm_returned_qty_seen, vrc.rm_qc_pending_qty,
                       vrc.rm_qc_passed_qty, vrc.rm_qc_rejected_qty, vrc.status,
                       vrc.created_at, vrc.updated_at,
                       sh.sc_number, pr.name AS product_name, o.name AS operation_name,
                       v.name AS original_vendor_name, vm.dc_number AS original_dc_number,
                       (
                           SELECT ARRAY_AGG(p.serial_number ORDER BY p.serial_no ASC)
                           FROM vendor_rework_cycle_pieces vrcp
                           JOIN pieces p ON p.id = vrcp.piece_id
                           WHERE vrcp.rework_cycle_id = vrc.id
                       ) AS piece_serials
                FROM vendor_rework_cycles vrc
                JOIN vendor_marks vm ON vm.id = vrc.vendor_mark_id
                JOIN sc_headers sh ON sh.id = vm.sc_id
                JOIN sc_products sp ON sp.id = vm.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN operations o ON o.id = vm.operation_id
                JOIN vendors v ON v.id = vm.vendor_id
                WHERE vrc.qc_mode IN ('RM', 'SINGLE')
                   OR vm.verification_mode IN ('RM', 'SINGLE')
                ORDER BY vrc.updated_at DESC, vrc.created_at DESC
                LIMIT 100
                """, (rs, i) -> {
            List<String> serials = new ArrayList<>();
            java.sql.Array arr = rs.getArray("piece_serials");
            if (arr != null) {
                for (String s : (String[]) arr.getArray()) {
                    serials.add(s);
                }
            }
            Timestamp createdTs = rs.getTimestamp("created_at");
            Timestamp updatedTs = rs.getTimestamp("updated_at");
            return new RmReworkItem(
                    rs.getObject("id", UUID.class),
                    rs.getObject("vendor_mark_id", UUID.class),
                    rs.getObject("request_id", UUID.class),
                    rs.getInt("cycle_no"),
                    rs.getObject("rework_ref", UUID.class),
                    rs.getString("qc_mode"),
                    rs.getInt("quantity"),
                    rs.getString("rm_rework_item_id"),
                    rs.getString("rework_dc_number"),
                    rs.getString("rework_vendor_name"),
                    rs.getString("original_vendor_name"),
                    rs.getString("original_dc_number"),
                    rs.getString("sc_number"),
                    rs.getString("product_name"),
                    rs.getString("operation_name"),
                    rs.getInt("rm_returned_qty_seen"),
                    rs.getInt("rm_qc_pending_qty"),
                    rs.getInt("rm_qc_passed_qty"),
                    rs.getInt("rm_qc_rejected_qty"),
                    rs.getString("status"),
                    serials,
                    createdTs != null ? createdTs.toInstant().toString() : null,
                    updatedTs != null ? updatedTs.toInstant().toString() : null);
        });
    }

    public record RmReworkItem(
            UUID id,
            UUID vendorMarkId,
            UUID requestId,
            int cycleNo,
            UUID reworkRef,
            String qcMode,
            int quantity,
            String rmReworkItemId,
            String reworkDcNumber,
            String reworkVendorName,
            String originalVendorName,
            String originalDcNumber,
            String scNumber,
            String productName,
            String operationName,
            int returnedQty,
            int qcPendingQty,
            int qcPassedQty,
            int qcRejectedQty,
            String status,
            List<String> pieceSerials,
            String createdAt,
            String updatedAt) {
    }

    public record ReworkCycleItem(
            UUID id,
            UUID vendorMarkId,
            UUID requestId,
            UUID parentReworkId,
            int cycleNo,
            UUID reworkRef,
            String origin,
            String qcMode,
            int quantity,
            String remarks,
            String rmReworkItemId,
            String reworkDcNumber,
            String reworkVendorName,
            boolean reworkVendorChanged,
            String reworkVendorChangeNote,
            int returnedQty,
            int qcPendingQty,
            int qcPassedQty,
            int qcRejectedQty,
            String status,
            String sendError,
            String scNumber,
            String productName,
            String operationName,
            String originalVendorName,
            String originalDcNumber,
            List<String> pieceSerials,
            String createdAt,
            String updatedAt) {
    }

    public record AnomalyItem(
            UUID vendorMarkId,
            UUID requestId,
            String scNumber,
            String productName,
            String operationName,
            String vendorName,
            String dcNumber,
            String returnAnomaly,
            String lastPollError,
            String lastPollErrorAt,
            String verdictSendStatus,
            String verdictSendError) {
    }
}
