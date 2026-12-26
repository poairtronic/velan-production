package com.velan.production.vendor.internal.application;

import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallOutcome;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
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
import java.math.RoundingMode;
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
                       vm.dc_number,
                       v.name AS vendor_name,
                       vqv.apply_status,
                       vqv.verdict,
                       vqv.remark,
                       COALESCE(vqv.differs_from_rm, FALSE) AS differs_from_rm
                FROM piece_operations po
                JOIN vendor_marks vm ON vm.id = po.vendor_mark_id
                JOIN vendors v ON v.id = vm.vendor_id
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
        UUID tripId = findTripIdForPieceOp(pieceOperationId);
        boolean isPass = "PASS".equalsIgnoreCase(verdict);

        jdbc.update("""
                INSERT INTO vendor_qc_verdicts (
                    id, piece_operation_id, piece_id, vendor_mark_id, request_id, trip_id,
                    verification_mode, verdict, remark, rm_verdict_id,
                    apply_status, differs_from_rm, submitted_by, submitted_at
                ) VALUES (
                    :id, :poId, :pieceId, :markId, :reqId, :tripId,
                    'DUAL', :verdict, :remark, NULL,
                    'WAITING_RM', FALSE, :actorId, :now
                )
                """, new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("poId", pieceOperationId)
                .addValue("pieceId", pieceId)
                .addValue("markId", vendorMarkId)
                .addValue("reqId", requestId)
                .addValue("tripId", tripId)
                .addValue("verdict", isPass ? "PASS" : "FAIL")
                .addValue("remark", blankToNull(remark))
                .addValue("actorId", actorId)
                .addValue("now", Timestamp.from(now)));
    }

    /**
     * Called inside the ~60s poll transaction after D2 DC-link sync.
     * Detects monotonic return increases (lowest {@code serial_no} AT_VENDOR -> QC_PENDING),
     * records anomalies without moving pieces back if RM qty decreases or exceeds request qty,
     * and evaluates DUAL mode matches when RM {@code qcPendingQty == 0}.
     */
    @Transactional
    public void processPolledReturnAndDualMatch(UUID markId, VendorDcRequestRemoteResponse remote) {
        if (!isReturnQcEnabled() || remote == null) {
            return;
        }
        Integer rmTotal = resolveTotalReturnedQty(remote);
        Integer rmPending = toIntOrNull(remote.qcPendingQty());
        Integer rmPassed = toIntOrNull(remote.qcPassedQty());
        Integer rmRejected = toIntOrNull(remote.qcRejectedQty());
        if (rmTotal == null && rmPending == null && rmPassed == null && rmRejected == null) {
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
                    return;
                }

                Integer maxTrip = jdbc.queryForObject(
                        "SELECT COALESCE(MAX(trip_no), 0) FROM vendor_return_trips WHERE vendor_mark_id = :markId",
                        new MapSqlParameterSource("markId", markId),
                        Integer.class);
                int tripNo = (maxTrip != null ? maxTrip : 0) + 1;
                UUID tripId = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO vendor_return_trips (
                            id, vendor_mark_id, request_id, trip_no, prev_qty_seen, new_qty_seen, returned_qty
                        ) VALUES (
                            :id, :markId, :reqId, :tripNo, :prevSeen, :newSeen, :retQty
                        )
                        """, new MapSqlParameterSource()
                        .addValue("id", tripId)
                        .addValue("markId", markId)
                        .addValue("reqId", requestId)
                        .addValue("tripNo", tripNo)
                        .addValue("prevSeen", prevSeen)
                        .addValue("newSeen", rmTotal)
                        .addValue("retQty", delta));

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
                            return_anomaly = NULL,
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
                            return_anomaly = CASE WHEN verification_mode = 'SINGLE' THEN return_anomaly ELSE NULL END,
                            version = version + 1
                        WHERE id = :id
                        """, new MapSqlParameterSource()
                        .addValue("id", markId)
                        .addValue("pend", rmPending)
                        .addValue("pass", rmPassed)
                        .addValue("rej", rmRejected));
            }
        }

        if ("SINGLE".equals(verificationMode) && rmPassed != null && rmRejected != null) {
            evaluateSingleRmVerdicts(markId, requestId, rmPassed, rmRejected,
                    ((Number) m.get("settled_rm_passed_qty")).intValue(),
                    ((Number) m.get("settled_rm_rejected_qty")).intValue());
        } else if ("DUAL".equals(verificationMode)
                && rmPending != null && rmPending == 0
                && rmPassed != null && rmRejected != null) {
            evaluateDualMatch(markId, requestId, rmPassed, rmRejected,
                    ((Number) m.get("settled_rm_passed_qty")).intValue(),
                    ((Number) m.get("settled_rm_rejected_qty")).intValue());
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
            int rmPassedTotal,
            int rmRejectedTotal,
            int settledRmPassed,
            int settledRmRejected) {
        int rmPassedDelta = rmPassedTotal - settledRmPassed;
        int rmRejectedDelta = rmRejectedTotal - settledRmRejected;

        if (rmPassedDelta == 0 && rmRejectedDelta == 0) {
            return;
        }
        if (rmPassedDelta < 0 || rmRejectedDelta < 0) {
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

        if (rmPassedDelta > 0 && rmRejectedDelta > 0) {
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

        boolean isAllPass = rmPassedDelta > 0;
        String verdict = isAllPass ? "PASS" : "FAIL";
        String remark = isAllPass ? null : "Rejected in RM QC";
        List<Map<String, Object>> batch = candidates.subList(0, totalDelta);

        VendorQcFinalizerPort finalizer = finalizerProvider.getIfAvailable();
        if (finalizer == null) {
            throw new IllegalStateException("VendorQcFinalizerPort is not available");
        }
        Instant now = Instant.now();
        List<FinalizedPieceVerdict> toFinalize = batch.stream()
                .map(w -> new FinalizedPieceVerdict(
                        (UUID) w.get("piece_operation_id"),
                        (UUID) w.get("piece_id"),
                        (UUID) w.get("sc_id"),
                        (UUID) w.get("sc_product_id"),
                        (UUID) w.get("snapshot_step_id"),
                        String.valueOf(w.get("serial_number")),
                        String.valueOf(w.get("op_status")),
                        String.valueOf(w.get("piece_status")),
                        verdict,
                        remark))
                .toList();
        finalizer.finalizeApprovedPieceVerdicts(toFinalize, AuditService.SYSTEM_ACTOR_ID, now);

        for (Map<String, Object> w : batch) {
            jdbc.update("""
                    INSERT INTO vendor_qc_verdicts (
                        id, piece_operation_id, piece_id, vendor_mark_id, request_id, trip_id,
                        verification_mode, verdict, remark, rm_verdict_id,
                        apply_status, differs_from_rm, submitted_by, submitted_at, applied_at
                    ) VALUES (
                        :id, :poId, :pieceId, :markId, :reqId, :tripId,
                        'SINGLE', :verdict, :remark, NULL,
                        'APPLIED', FALSE, :actorId, :now, :now
                    )
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("poId", w.get("piece_operation_id"))
                    .addValue("pieceId", w.get("piece_id"))
                    .addValue("markId", markId)
                    .addValue("reqId", requestId)
                    .addValue("tripId", w.get("trip_id"))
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

    private void evaluateDualMatch(
            UUID markId,
            UUID requestId,
            int rmPassedTotal,
            int rmRejectedTotal,
            int settledRmPassed,
            int settledRmRejected) {
        Integer openMismatch = jdbc.queryForObject(
                "SELECT COUNT(*) FROM vendor_qc_mismatches WHERE vendor_mark_id = :markId AND status = 'OPEN'",
                new MapSqlParameterSource("markId", markId),
                Integer.class);
        if (openMismatch != null && openMismatch > 0) {
            return;
        }

        // Ensure no returned piece for this mark is still waiting for Production QC verdict
        Integer uninspectedReturned = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM vendor_return_trip_pieces tp
                JOIN vendor_return_trips t ON t.id = tp.trip_id
                JOIN piece_operations po ON po.id = tp.piece_operation_id
                WHERE t.vendor_mark_id = :markId
                  AND po.status IN ('QC_PENDING', 'QC_IN_PROGRESS')
                  AND NOT EXISTS (
                      SELECT 1 FROM vendor_qc_verdicts v
                      WHERE v.piece_operation_id = po.id
                        AND v.apply_status = 'WAITING_RM'
                  )
                """, new MapSqlParameterSource("markId", markId), Integer.class);
        if (uninspectedReturned != null && uninspectedReturned > 0) {
            return;
        }

        List<Map<String, Object>> waiting = jdbc.queryForList("""
                SELECT v.id, v.piece_operation_id, v.piece_id, v.verdict, v.remark, v.submitted_by,
                       po.sc_id, p.sc_product_id, po.snapshot_step_id, p.serial_number,
                       po.status AS op_status, p.status AS piece_status
                FROM vendor_qc_verdicts v
                JOIN piece_operations po ON po.id = v.piece_operation_id
                JOIN pieces p ON p.id = v.piece_id
                WHERE v.vendor_mark_id = :markId
                  AND v.apply_status = 'WAITING_RM'
                ORDER BY p.serial_no ASC
                FOR UPDATE OF v
                """, new MapSqlParameterSource("markId", markId));
        if (waiting.isEmpty()) {
            return;
        }

        int prodPassedDelta = 0;
        int prodRejectedDelta = 0;
        for (Map<String, Object> w : waiting) {
            if ("PASS".equals(w.get("verdict"))) {
                prodPassedDelta++;
            } else {
                prodRejectedDelta++;
            }
        }
        int rmPassedDelta = rmPassedTotal - settledRmPassed;
        int rmRejectedDelta = rmRejectedTotal - settledRmRejected;

        // Wait until RM has inspected at least the same new batch quantity (total delta matches)
        if (rmPassedDelta + rmRejectedDelta != prodPassedDelta + prodRejectedDelta) {
            return;
        }

        Instant now = Instant.now();
        if (prodPassedDelta == rmPassedDelta && prodRejectedDelta == rmRejectedDelta) {
            VendorQcFinalizerPort finalizer = finalizerProvider.getIfAvailable();
            if (finalizer == null) {
                throw new IllegalStateException("VendorQcFinalizerPort is not available");
            }
            List<FinalizedPieceVerdict> toFinalize = waiting.stream()
                    .map(w -> new FinalizedPieceVerdict(
                            (UUID) w.get("piece_operation_id"),
                            (UUID) w.get("piece_id"),
                            (UUID) w.get("sc_id"),
                            (UUID) w.get("sc_product_id"),
                            (UUID) w.get("snapshot_step_id"),
                            String.valueOf(w.get("serial_number")),
                            String.valueOf(w.get("op_status")),
                            String.valueOf(w.get("piece_status")),
                            String.valueOf(w.get("verdict")),
                            (String) w.get("remark")))
                    .toList();
            UUID actorId = (UUID) waiting.getFirst().get("submitted_by");
            finalizer.finalizeApprovedPieceVerdicts(toFinalize, actorId, now);

            List<UUID> verdictIds = waiting.stream().map(w -> (UUID) w.get("id")).toList();
            jdbc.update("""
                    UPDATE vendor_qc_verdicts
                    SET apply_status = 'APPLIED',
                        applied_at = :now
                    WHERE id IN (:ids)
                    """, new MapSqlParameterSource("ids", verdictIds).addValue("now", Timestamp.from(now)));

            jdbc.update("""
                    UPDATE vendor_marks
                    SET settled_prod_passed_qty = settled_prod_passed_qty + :pp,
                        settled_prod_rejected_qty = settled_prod_rejected_qty + :pr,
                        settled_rm_passed_qty = :rp,
                        settled_rm_rejected_qty = :rr,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource()
                    .addValue("markId", markId)
                    .addValue("pp", prodPassedDelta)
                    .addValue("pr", prodRejectedDelta)
                    .addValue("rp", rmPassedTotal)
                    .addValue("rr", rmRejectedTotal));
        } else {
            List<UUID> verdictIds = waiting.stream().map(w -> (UUID) w.get("id")).toList();
            jdbc.update("""
                    UPDATE vendor_qc_verdicts
                    SET apply_status = 'DUAL_MISMATCH'
                    WHERE id IN (:ids)
                    """, new MapSqlParameterSource("ids", verdictIds));

            jdbc.update("""
                    INSERT INTO vendor_qc_mismatches (
                        id, vendor_mark_id, request_id,
                        prod_passed_delta, prod_rejected_delta,
                        rm_passed_delta, rm_rejected_delta, status
                    ) VALUES (
                        :id, :markId, :reqId, :pp, :pr, :rp, :rr, 'OPEN'
                    )
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("markId", markId)
                    .addValue("reqId", requestId)
                    .addValue("pp", prodPassedDelta)
                    .addValue("pr", prodRejectedDelta)
                    .addValue("rp", rmPassedDelta)
                    .addValue("rr", rmRejectedDelta));
        }
    }

    /**
     * Outbox worker for SINGLE mode {@code RM_VENDOR_QC_VERDICT} sends.
     * On 409 CONFLICT (e.g. RM already inspected), stops retrying and surfaces conflict to Admin.
     */
    public int dispatchVerdictOutboxBatch() {
        // B2: SINGLE verification QC happens only in RM; Production never sends verdicts to RM.
        return 0;
    }

    private void processVerdictOutboxRow(OutboxRow row) {
        UUID markId;
        VendorQcVerdictPayload payload;
        try {
            markId = UUID.fromString(row.aggregateId());
            JsonNode n = objectMapper.readTree(row.payloadJson());
            payload = new VendorQcVerdictPayload(
                    UUID.fromString(n.get("verdictId").asString()),
                    UUID.fromString(n.get("requestId").asString()),
                    n.get("passedQty").intValue(),
                    n.get("rejectedQty").intValue(),
                    n.hasNonNull("remarks") ? n.get("remarks").asString() : null);
        } catch (Exception ex) {
            String err = truncate("Invalid verdict outbox payload: " + ex.getMessage());
            txTemplate.executeWithoutResult(s -> markOutbox(row.id(), "DEAD_LETTER", row.attempts() + 1, Instant.now(), null, err));
            return;
        }

        // Strictly outside DB transaction
        RemoteCallResult<VendorQcVerdictRemoteResponse> res = rmPort.sendQcVerdict(payload);
        Instant doneAt = Instant.now();

        txTemplate.executeWithoutResult(s -> {
            if (res.isOk()) {
                markOutbox(row.id(), "PUBLISHED", row.attempts(), doneAt, res.httpStatus(), null);
                jdbc.update("""
                        UPDATE vendor_marks
                        SET verdict_send_status = 'SENT',
                            verdict_send_error = NULL,
                            version = version + 1
                        WHERE id = :markId
                        """, new MapSqlParameterSource("markId", markId));
            } else if (res.outcome() == RemoteCallOutcome.CONFLICT) {
                // Do NOT retry blindly on 409 conflict (e.g. RM already inspected) — surface to Admin
                String err = truncate((res.errorCode() != null ? res.errorCode() + ": " : "") + res.message());
                markOutbox(row.id(), "DEAD_LETTER", row.attempts() + 1, doneAt, res.httpStatus(), err);
                jdbc.update("""
                        UPDATE vendor_marks
                        SET verdict_send_status = 'CONFLICT',
                            verdict_send_error = :err,
                            version = version + 1
                        WHERE id = :markId
                        """, new MapSqlParameterSource("markId", markId).addValue("err", err));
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
                }
            }
        });
    }

    @Transactional(readOnly = true)
    public List<SingleMixedBatchItem> listSingleMixedBatches() {
        List<Map<String, Object>> marks = jdbc.queryForList("""
                SELECT vm.id, vm.request_id, sh.sc_number, pr.name AS product_name,
                       o.name AS operation_name, v.name AS vendor_name, vm.dc_number,
                       vm.rm_qc_passed_qty - vm.settled_rm_passed_qty AS rm_passed_delta,
                       vm.rm_qc_rejected_qty - vm.settled_rm_rejected_qty AS rm_rejected_delta
                FROM vendor_marks vm
                JOIN sc_headers sh ON sh.id = vm.sc_id
                JOIN sc_products sp ON sp.id = vm.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN operations o ON o.id = vm.operation_id
                JOIN vendors v ON v.id = vm.vendor_id
                WHERE vm.verification_mode = 'SINGLE'
                  AND vm.status <> 'CANCELLED'
                  AND (vm.rm_qc_passed_qty - vm.settled_rm_passed_qty) > 0
                  AND (vm.rm_qc_rejected_qty - vm.settled_rm_rejected_qty) > 0
                ORDER BY vm.created_at ASC
                LIMIT 100
                """, new MapSqlParameterSource());
        List<SingleMixedBatchItem> result = new ArrayList<>();
        for (Map<String, Object> m : marks) {
            UUID markId = (UUID) m.get("id");
            int passDelta = ((Number) m.get("rm_passed_delta")).intValue();
            int rejDelta = ((Number) m.get("rm_rejected_delta")).intValue();
            int totalDelta = passDelta + rejDelta;
            List<SingleMixedBatchPiece> pieces = jdbc.query("""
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
                    """, new MapSqlParameterSource("markId", markId).addValue("totalDelta", totalDelta),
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
        if (markId == null) {
            throw new ValidationException("vendorMarkId is required");
        }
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
        if (!"SINGLE".equals(m.get("verification_mode"))) {
            throw new ValidationException("Vendor mark is not in SINGLE verification mode");
        }
        int rmPassedTotal = ((Number) m.get("rm_qc_passed_qty")).intValue();
        int rmRejectedTotal = ((Number) m.get("rm_qc_rejected_qty")).intValue();
        int settledRmPassed = ((Number) m.get("settled_rm_passed_qty")).intValue();
        int settledRmRejected = ((Number) m.get("settled_rm_rejected_qty")).intValue();
        int passDelta = rmPassedTotal - settledRmPassed;
        int rejDelta = rmRejectedTotal - settledRmRejected;
        if (passDelta <= 0 || rejDelta <= 0) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "No open mixed RM QC batch found for this mark");
        }
        int totalDelta = passDelta + rejDelta;

        java.util.Set<UUID> failedSet = new java.util.LinkedHashSet<>();
        if (failedPieceOperationIds != null) {
            failedSet.addAll(failedPieceOperationIds);
        }
        if (failedSet.size() != rejDelta) {
            throw new ValidationException("Select exactly " + rejDelta + " failed serial(s) (got " + failedSet.size() + ")");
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
                  AND po.status = 'QC_PENDING'
                  AND NOT EXISTS (
                      SELECT 1 FROM vendor_qc_verdicts v
                      WHERE v.piece_operation_id = po.id
                        AND v.apply_status <> 'CLEARED'
                  )
                ORDER BY p.serial_no ASC
                LIMIT :totalDelta
                FOR UPDATE OF po
                """, new MapSqlParameterSource("markId", markId).addValue("totalDelta", totalDelta));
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
        finalizer.finalizeApprovedPieceVerdicts(toFinalize, resolvedBy, now);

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
                        resolved_by, resolved_at, resolution_reason
                    ) VALUES (
                        :id, :poId, :pieceId, :markId, :reqId, :tripId,
                        'SINGLE', :verdict, :remark, NULL,
                        'APPLIED', FALSE, :sysActorId, :now, :now,
                        :resolvedBy, :now, :reason
                    )
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("poId", poId)
                    .addValue("pieceId", w.get("piece_id"))
                    .addValue("markId", markId)
                    .addValue("reqId", requestId)
                    .addValue("tripId", w.get("trip_id"))
                    .addValue("verdict", verdict)
                    .addValue("remark", remark)
                    .addValue("sysActorId", AuditService.SYSTEM_ACTOR_ID)
                    .addValue("resolvedBy", resolvedBy)
                    .addValue("now", Timestamp.from(now))
                    .addValue("reason", trimmedReason));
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
            int rmPassedDelta,
            int rmRejectedDelta,
            List<SingleMixedBatchPiece> pieces) {
    }

    public record SingleMixedBatchResolveResponse(
            UUID vendorMarkId,
            int passedApplied,
            int rejectedApplied,
            String status) {
    }

    @Transactional(readOnly = true)
    public List<MismatchItem> listMismatches() {
        return jdbc.query("""
                SELECT mm.id, mm.vendor_mark_id, mm.request_id,
                       sh.sc_number, pr.name AS product_name, o.name AS operation_name,
                       v.name AS vendor_name, vm.dc_number,
                       mm.prod_passed_delta, mm.prod_rejected_delta,
                       mm.rm_passed_delta, mm.rm_rejected_delta,
                       mm.status, mm.resolution_action, mm.resolution_reason,
                       mm.created_at, mm.resolved_at
                FROM vendor_qc_mismatches mm
                JOIN vendor_marks vm ON vm.id = mm.vendor_mark_id
                JOIN sc_headers sh ON sh.id = vm.sc_id
                JOIN sc_products sp ON sp.id = vm.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN operations o ON o.id = vm.operation_id
                JOIN vendors v ON v.id = vm.vendor_id
                ORDER BY CASE WHEN mm.status = 'OPEN' THEN 0 ELSE 1 END, mm.created_at DESC
                LIMIT 100
                """, (rs, i) -> new MismatchItem(
                rs.getObject("id", UUID.class),
                rs.getObject("vendor_mark_id", UUID.class),
                rs.getObject("request_id", UUID.class),
                rs.getString("sc_number"),
                rs.getString("product_name"),
                rs.getString("operation_name"),
                rs.getString("vendor_name"),
                rs.getString("dc_number"),
                rs.getInt("prod_passed_delta"),
                rs.getInt("prod_rejected_delta"),
                rs.getInt("rm_passed_delta"),
                rs.getInt("rm_rejected_delta"),
                rs.getString("status"),
                rs.getString("resolution_action"),
                rs.getString("resolution_reason"),
                rs.getTimestamp("created_at").toInstant().toString(),
                rs.getTimestamp("resolved_at") != null ? rs.getTimestamp("resolved_at").toInstant().toString() : null));
    }

    @Transactional
    public MismatchResolveResponse resolveMismatch(UUID mismatchId, String action, String reason, UUID actorId) {
        if (reason == null || reason.trim().isEmpty()) {
            throw new ValidationException("Mandatory reason is required to resolve a DUAL mismatch");
        }
        String normalizedAction = action == null ? "" : action.trim().toUpperCase();
        if (!"ACCEPT_PRODUCTION".equals(normalizedAction) && !"RE_INSPECT".equals(normalizedAction)) {
            throw new ValidationException("action must be ACCEPT_PRODUCTION or RE_INSPECT");
        }
        String trimmedReason = reason.trim();

        List<Map<String, Object>> mmRows = jdbc.queryForList("""
                SELECT id, vendor_mark_id, status, prod_passed_delta, prod_rejected_delta
                FROM vendor_qc_mismatches
                WHERE id = :id
                FOR UPDATE
                """, new MapSqlParameterSource("id", mismatchId));
        if (mmRows.isEmpty()) {
            throw new NotFoundException("Mismatch not found: " + mismatchId);
        }
        Map<String, Object> mm = mmRows.getFirst();
        if (!"OPEN".equals(mm.get("status"))) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Mismatch is already resolved");
        }
        UUID markId = (UUID) mm.get("vendor_mark_id");
        Map<String, Object> mark = jdbc.queryForMap("""
                SELECT id, rm_qc_passed_qty, rm_qc_rejected_qty
                FROM vendor_marks
                WHERE id = :id
                FOR UPDATE
                """, new MapSqlParameterSource("id", markId));

        List<Map<String, Object>> verdicts = jdbc.queryForList("""
                SELECT v.id, v.piece_operation_id, v.piece_id, v.verdict, v.remark,
                       po.sc_id, p.sc_product_id, po.snapshot_step_id, p.serial_number,
                       po.status AS op_status, p.status AS piece_status
                FROM vendor_qc_verdicts v
                JOIN piece_operations po ON po.id = v.piece_operation_id
                JOIN pieces p ON p.id = v.piece_id
                WHERE v.vendor_mark_id = :markId
                  AND v.apply_status = 'DUAL_MISMATCH'
                ORDER BY p.serial_no ASC
                FOR UPDATE OF v
                """, new MapSqlParameterSource("markId", markId));

        VendorQcFinalizerPort finalizer = finalizerProvider.getIfAvailable();
        if (finalizer == null) {
            throw new IllegalStateException("VendorQcFinalizerPort is not available");
        }
        Instant now = Instant.now();

        if ("ACCEPT_PRODUCTION".equals(normalizedAction)) {
            List<FinalizedPieceVerdict> toFinalize = verdicts.stream()
                    .map(w -> new FinalizedPieceVerdict(
                            (UUID) w.get("piece_operation_id"),
                            (UUID) w.get("piece_id"),
                            (UUID) w.get("sc_id"),
                            (UUID) w.get("sc_product_id"),
                            (UUID) w.get("snapshot_step_id"),
                            String.valueOf(w.get("serial_number")),
                            String.valueOf(w.get("op_status")),
                            String.valueOf(w.get("piece_status")),
                            String.valueOf(w.get("verdict")),
                            (String) w.get("remark")))
                    .toList();
            finalizer.finalizeApprovedPieceVerdicts(toFinalize, actorId, now);

            if (!verdicts.isEmpty()) {
                List<UUID> verdictIds = verdicts.stream().map(w -> (UUID) w.get("id")).toList();
                jdbc.update("""
                        UPDATE vendor_qc_verdicts
                        SET apply_status = 'RESOLVED_ACCEPTED',
                            differs_from_rm = TRUE,
                            applied_at = :now,
                            resolved_by = :actorId,
                            resolved_at = :now,
                            resolution_reason = :reason
                        WHERE id IN (:ids)
                        """, new MapSqlParameterSource()
                        .addValue("ids", verdictIds)
                        .addValue("now", Timestamp.from(now))
                        .addValue("actorId", actorId)
                        .addValue("reason", trimmedReason));
            }
            // Advance settled baseline to current totals (do NOT overwrite RM)
            jdbc.update("""
                    UPDATE vendor_marks
                    SET settled_prod_passed_qty = settled_prod_passed_qty + :pp,
                        settled_prod_rejected_qty = settled_prod_rejected_qty + :pr,
                        settled_rm_passed_qty = :rp,
                        settled_rm_rejected_qty = :rr,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource()
                    .addValue("markId", markId)
                    .addValue("pp", ((Number) mm.get("prod_passed_delta")).intValue())
                    .addValue("pr", ((Number) mm.get("prod_rejected_delta")).intValue())
                    .addValue("rp", ((Number) mark.get("rm_qc_passed_qty")).intValue())
                    .addValue("rr", ((Number) mark.get("rm_qc_rejected_qty")).intValue()));
        } else {
            // RE_INSPECT: clear verdicts and reopen piece ops; do NOT advance settled baseline
            List<UUID> poIds = verdicts.stream().map(w -> (UUID) w.get("piece_operation_id")).toList();
            if (!verdicts.isEmpty()) {
                List<UUID> verdictIds = verdicts.stream().map(w -> (UUID) w.get("id")).toList();
                jdbc.update("""
                        UPDATE vendor_qc_verdicts
                        SET apply_status = 'CLEARED',
                            resolved_by = :actorId,
                            resolved_at = :now,
                            resolution_reason = :reason
                        WHERE id IN (:ids)
                        """, new MapSqlParameterSource()
                        .addValue("ids", verdictIds)
                        .addValue("now", Timestamp.from(now))
                        .addValue("actorId", actorId)
                        .addValue("reason", trimmedReason));
                finalizer.reopenForReinspection(poIds, actorId, now);
            }
        }

        jdbc.update("""
                UPDATE vendor_qc_mismatches
                SET status = 'RESOLVED',
                    resolution_action = :action,
                    resolution_reason = :reason,
                    resolved_by = :actorId,
                    resolved_at = :now
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("id", mismatchId)
                .addValue("action", normalizedAction)
                .addValue("reason", trimmedReason)
                .addValue("actorId", actorId)
                .addValue("now", Timestamp.from(now)));

        return new MismatchResolveResponse(mismatchId, normalizedAction, "RESOLVED", verdicts.size());
    }

    @Transactional(readOnly = true)
    public List<AnomalyItem> listAnomalies() {
        return jdbc.query("""
                SELECT vm.id, vm.request_id, sh.sc_number, pr.name AS product_name,
                       o.name AS operation_name, v.name AS vendor_name, vm.dc_number,
                       vm.return_anomaly, vm.verdict_send_status, vm.verdict_send_error
                FROM vendor_marks vm
                JOIN sc_headers sh ON sh.id = vm.sc_id
                JOIN sc_products sp ON sp.id = vm.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN operations o ON o.id = vm.operation_id
                JOIN vendors v ON v.id = vm.vendor_id
                WHERE vm.return_anomaly IS NOT NULL
                   OR vm.verdict_send_status IN ('CONFLICT', 'FAILED')
                ORDER BY vm.created_at DESC
                LIMIT 100
                """, (rs, i) -> new AnomalyItem(
                rs.getObject("id", UUID.class),
                rs.getObject("request_id", UUID.class),
                rs.getString("sc_number"),
                rs.getString("product_name"),
                rs.getString("operation_name"),
                rs.getString("vendor_name"),
                rs.getString("dc_number"),
                rs.getString("return_anomaly"),
                rs.getString("verdict_send_status"),
                rs.getString("verdict_send_error")));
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

    private UUID findTripIdForPieceOp(UUID pieceOperationId) {
        List<UUID> rows = jdbc.queryForList(
                "SELECT trip_id FROM vendor_return_trip_pieces WHERE piece_operation_id = :poId",
                new MapSqlParameterSource("poId", pieceOperationId),
                UUID.class);
        return rows.isEmpty() ? null : rows.getFirst();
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
            return r.totalReturnedQty().setScale(0, RoundingMode.HALF_UP).intValue();
        }
        if (r.qcPendingQty() != null && r.qcPassedQty() != null && r.qcRejectedQty() != null) {
            BigDecimal sum = r.qcPendingQty().add(r.qcPassedQty()).add(r.qcRejectedQty());
            return sum.setScale(0, RoundingMode.HALF_UP).intValue();
        }
        return null;
    }

    private static Integer toIntOrNull(BigDecimal d) {
        return d == null ? null : d.setScale(0, RoundingMode.HALF_UP).intValue();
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

    public record MismatchItem(
            UUID id,
            UUID vendorMarkId,
            UUID requestId,
            String scNumber,
            String productName,
            String operationName,
            String vendorName,
            String dcNumber,
            int prodPassedDelta,
            int prodRejectedDelta,
            int rmPassedDelta,
            int rmRejectedDelta,
            String status,
            String resolutionAction,
            String resolutionReason,
            String createdAt,
            String resolvedAt) {
    }

    public record MismatchResolveResponse(
            UUID mismatchId,
            String action,
            String status,
            int piecesAffected) {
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
            String verdictSendStatus,
            String verdictSendError) {
    }
}
