package com.velan.production.vendor.internal.application;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.RmVendorDto;
import com.velan.production.integration.api.RmVendorRequestDtos.CreateVendorDcRequestPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallOutcome;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.vendor.api.VendorMarkRmAssignmentPort;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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

@Service
public class VendorRequestService implements VendorMarkRmAssignmentPort {

    private static final Logger log = LoggerFactory.getLogger(VendorRequestService.class);
    private static final String EVENT_TYPE = "RM_VENDOR_DC_REQUEST_CREATE";
    private static final int MAX_ERROR_LENGTH = 500;
    private static final Duration STALE_IN_FLIGHT_AFTER = Duration.ofMinutes(2);
    private static final List<Duration> RETRY_DELAYS = List.of(
            Duration.ofSeconds(10),
            Duration.ofSeconds(30),
            Duration.ofMinutes(2),
            Duration.ofMinutes(5));

    private final NamedParameterJdbcTemplate jdbc;
    private final RmVendorRequestPort rmPort;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;
    private final VendorReturnQcService vendorReturnQcService;

    public VendorRequestService(
            NamedParameterJdbcTemplate jdbc,
            ObjectProvider<RmVendorRequestPort> rmPortProvider,
            ObjectMapper objectMapper,
            ObjectProvider<PlatformTransactionManager> txManagerProvider,
            ObjectProvider<VendorReturnQcService> vendorReturnQcServiceProvider) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc must not be null");
        this.rmPort = rmPortProvider.getIfAvailable();
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        PlatformTransactionManager tm = txManagerProvider.getIfAvailable();
        this.txTemplate = tm != null ? new TransactionTemplate(tm) : null;
        this.vendorReturnQcService = vendorReturnQcServiceProvider.getIfAvailable();
    }

    public boolean isReturnQcEnabled() {
        return rmPort != null && rmPort.isReturnQcEnabled();
    }

    public boolean isV2Enabled() {
        return rmPort != null && rmPort.isV2Enabled();
    }

    @Override
    public boolean isVendorRequestEnabled() {
        return rmPort != null && rmPort.isEnabled();
    }

    public IntegrationResult<List<RmVendorDto>> listRmVendors() {
        if (!isVendorRequestEnabled()) {
            return IntegrationResult.disabled();
        }
        return rmPort.listVendors();
    }

    @Transactional(readOnly = true)
    public boolean getSingleVerificationSetting() {
        List<Boolean> rows = jdbc.queryForList(
                "SELECT single_verification FROM vendor_request_settings WHERE id = 1",
                new MapSqlParameterSource(),
                Boolean.class);
        return rows.isEmpty() ? true : Boolean.TRUE.equals(rows.getFirst());
    }

    @Transactional(readOnly = true)
    public String getQcModeSetting() {
        if (!isV2Enabled()) {
            return getSingleVerificationSetting() ? "RM" : "BOTH";
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT qc_mode, single_verification FROM vendor_request_settings WHERE id = 1",
                new MapSqlParameterSource());
        if (rows.isEmpty()) {
            return "RM";
        }
        Map<String, Object> r = rows.getFirst();
        String mode = r.get("qc_mode") != null ? String.valueOf(r.get("qc_mode")).trim().toUpperCase() : "";
        if ("RM".equals(mode) || "PRODUCTION".equals(mode) || "BOTH".equals(mode)) {
            return mode;
        }
        return Boolean.TRUE.equals(r.get("single_verification")) ? "RM" : "BOTH";
    }

    @Override
    @Transactional(readOnly = true)
    public String getCurrentVerificationMode() {
        if (isV2Enabled()) {
            return getQcModeSetting();
        }
        return getSingleVerificationSetting() ? "SINGLE" : "DUAL";
    }

    @Transactional
    public String updateQcModeSetting(String qcMode, UUID actorId) {
        String normalized = qcMode == null ? "" : qcMode.trim().toUpperCase();
        if (!"RM".equals(normalized) && !"PRODUCTION".equals(normalized) && !"BOTH".equals(normalized)) {
            throw new ValidationException("qcMode must be RM, PRODUCTION, or BOTH");
        }
        boolean singleCompat = "RM".equals(normalized);
        jdbc.update("""
                INSERT INTO vendor_request_settings (id, single_verification, qc_mode, updated_by, updated_at)
                VALUES (1, :singleVal, :qcMode, :actorId, NOW())
                ON CONFLICT (id) DO UPDATE
                SET single_verification = EXCLUDED.single_verification,
                    qc_mode = EXCLUDED.qc_mode,
                    updated_by = EXCLUDED.updated_by,
                    updated_at = NOW()
                """, new MapSqlParameterSource()
                .addValue("singleVal", singleCompat)
                .addValue("qcMode", normalized)
                .addValue("actorId", actorId));
        return normalized;
    }

    @Transactional
    public boolean updateSingleVerificationSetting(boolean singleVerification, UUID actorId) {
        jdbc.update("""
                INSERT INTO vendor_request_settings (id, single_verification, updated_by, updated_at)
                VALUES (1, :val, :actorId, NOW())
                ON CONFLICT (id) DO UPDATE
                SET single_verification = EXCLUDED.single_verification,
                    updated_by = EXCLUDED.updated_by,
                    updated_at = NOW()
                """, new MapSqlParameterSource()
                .addValue("val", singleVerification)
                .addValue("actorId", actorId));
        return singleVerification;
    }

    /**
     * Upserts an RM vendor into local {@code vendors} table strictly matching by {@code rm_vendor_id} (never by name).
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public UUID upsertRmVendor(String rmVendorId, String code, String name, boolean active) {
        if (rmVendorId == null || rmVendorId.isBlank()) {
            throw new ValidationException("rmVendorId is required");
        }
        String trimmedRmId = rmVendorId.trim();
        String safeName = (name == null || name.isBlank()) ? ("RM Vendor " + trimmedRmId.substring(0, Math.min(8, trimmedRmId.length()))) : name.trim();
        if (safeName.length() > 150) {
            safeName = safeName.substring(0, 150);
        }

        List<UUID> existing = jdbc.queryForList(
                "SELECT id FROM vendors WHERE rm_vendor_id = :rmVendorId",
                new MapSqlParameterSource("rmVendorId", trimmedRmId),
                UUID.class);
        if (!existing.isEmpty()) {
            UUID localId = existing.getFirst();
            jdbc.update("""
                    UPDATE vendors
                    SET name = :name,
                        active = :active,
                        updated_at = NOW()
                    WHERE id = :id
                    """, new MapSqlParameterSource()
                    .addValue("id", localId)
                    .addValue("name", safeName)
                    .addValue("active", active));
            return localId;
        }

        // Never match or hijack an existing local vendor by code or name; disambiguate code on collision
        String baseCode = (code == null || code.isBlank())
                ? ("RM-" + trimmedRmId.substring(0, Math.min(12, trimmedRmId.length())))
                : code.trim();
        if (baseCode.length() > 64) {
            baseCode = baseCode.substring(0, 64);
        }
        Integer codeExists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM vendors WHERE UPPER(code) = UPPER(:code)",
                new MapSqlParameterSource("code", baseCode),
                Integer.class);
        String finalCode = (codeExists != null && codeExists > 0)
                ? ("RM-" + trimmedRmId.replace("-", "").substring(0, Math.min(16, trimmedRmId.replace("-", "").length())))
                : baseCode;
        if (finalCode.length() > 64) {
            finalCode = finalCode.substring(0, 64);
        }

        UUID newId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO vendors (id, code, name, active, rm_vendor_id, created_at, updated_at)
                VALUES (:id, :code, :name, :active, :rmVendorId, NOW(), NOW())
                ON CONFLICT (rm_vendor_id) WHERE rm_vendor_id IS NOT NULL DO UPDATE
                SET name = EXCLUDED.name,
                    active = EXCLUDED.active,
                    updated_at = NOW()
                """, new MapSqlParameterSource()
                .addValue("id", newId)
                .addValue("code", finalCode)
                .addValue("name", safeName)
                .addValue("active", active)
                .addValue("rmVendorId", trimmedRmId));

        return jdbc.queryForObject(
                "SELECT id FROM vendors WHERE rm_vendor_id = :rmVendorId",
                new MapSqlParameterSource("rmVendorId", trimmedRmId),
                UUID.class);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void enqueueVendorDcRequest(
            UUID markId,
            UUID scId,
            String rmVendorId,
            String scNumber,
            String poNumber,
            String productName,
            String operationName,
            int quantity,
            String verificationMode,
            UUID requestId) {
        if (rmPort == null) {
            throw new IllegalStateException("RmVendorRequestPort is not available");
        }
        String rmScRef = null;
        List<String> refs = jdbc.queryForList(
                "SELECT rm_sc_ref FROM sc_headers WHERE id = :scId",
                new MapSqlParameterSource("scId", scId),
                String.class);
        if (!refs.isEmpty()) {
            String candidate = refs.getFirst();
            // RM expects a valid UUID for rmScId; pass null if sc_headers.rm_sc_ref is absent or non-UUID
            if (candidate != null && !candidate.isBlank()) {
                try {
                    UUID.fromString(candidate.trim());
                    rmScRef = candidate.trim();
                } catch (IllegalArgumentException ignored) {
                    rmScRef = null;
                }
            }
        }
        boolean v2On = isV2Enabled();
        String compatVerificationMode;
        String qcModeToSend = null;
        if (v2On && ("RM".equals(verificationMode) || "PRODUCTION".equals(verificationMode) || "BOTH".equals(verificationMode))) {
            qcModeToSend = verificationMode;
            compatVerificationMode = "RM".equals(verificationMode) ? "SINGLE" : "DUAL";
        } else {
            compatVerificationMode = verificationMode;
        }
        CreateVendorDcRequestPayload payload = new CreateVendorDcRequestPayload(
                requestId,
                rmVendorId,
                rmScRef,
                scNumber,
                poNumber,
                productName,
                operationName,
                BigDecimal.valueOf(quantity),
                compatVerificationMode,
                null,
                qcModeToSend);
        rmPort.enqueueCreateRequest(payload, scId, markId);
    }

    /**
     * Outbox worker: sends pending/retryable {@code RM_VENDOR_DC_REQUEST_CREATE} events strictly outside DB transactions.
     * Skips cancelled marks so a cancelled mark is NEVER sent to RM.
     */
    public int dispatchOutboxBatch() {
        if (!isVendorRequestEnabled() || txTemplate == null) {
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
                .addValue("eventType", EVENT_TYPE)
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
                        .addValue("eventType", EVENT_TYPE)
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
            processOutboxRow(row);
        }
        return claimed.size();
    }

    private void processOutboxRow(OutboxRow row) {
        UUID markId;
        CreateVendorDcRequestPayload payload;
        try {
            markId = UUID.fromString(row.aggregateId());
            payload = parsePayload(row.payloadJson());
        } catch (Exception ex) {
            String err = truncate("Invalid outbox payload: " + ex.getMessage());
            UUID maybeMarkId = null;
            try {
                maybeMarkId = UUID.fromString(row.aggregateId());
            } catch (IllegalArgumentException ignored) {
            }
            UUID finalMarkId = maybeMarkId;
            txTemplate.executeWithoutResult(status -> {
                markOutboxStatus(row.id(), "DEAD_LETTER", row.attempts() + 1, Instant.now(), null, err);
                if (finalMarkId != null) {
                    jdbc.update("""
                            UPDATE vendor_marks
                            SET send_status = 'FAILED', last_error = :err, version = version + 1
                            WHERE id = :markId AND status <> 'CANCELLED'
                            """, new MapSqlParameterSource("markId", finalMarkId).addValue("err", err));
                }
            });
            return;
        }

        // Guard: NEVER send a cancelled mark to RM
        Boolean cancelled = txTemplate.execute(status -> {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT status, cancelled_at FROM vendor_marks WHERE id = :id",
                    new MapSqlParameterSource("id", markId));
            if (rows.isEmpty()) {
                return true;
            }
            Map<String, Object> m = rows.getFirst();
            return "CANCELLED".equals(m.get("status")) || m.get("cancelled_at") != null;
        });
        if (Boolean.TRUE.equals(cancelled)) {
            txTemplate.executeWithoutResult(status ->
                    markOutboxStatus(row.id(), "PUBLISHED", row.attempts(), Instant.now(), null,
                            "Skipped: vendor mark cancelled before send"));
            return;
        }

        // Strictly outside any DB transaction
        RemoteCallResult<VendorDcRequestRemoteResponse> result = rmPort.createRequest(payload);
        Instant doneAt = Instant.now();

        txTemplate.executeWithoutResult(status -> {
            if (result.isOk()) {
                markOutboxStatus(row.id(), "PUBLISHED", row.attempts(), doneAt, result.httpStatus(), null);
                jdbc.update("""
                        UPDATE vendor_marks
                        SET send_status = 'SENT',
                            last_error = NULL,
                            version = version + 1
                        WHERE id = :markId
                          AND status <> 'CANCELLED'
                        """, new MapSqlParameterSource("markId", markId));
                // If RM already had a DC linked (idempotent resend after DC raised), sync it right away
                if (result.data() != null) {
                    applyRemoteStatus(markId, result.data());
                }
            } else if (result.outcome() == RemoteCallOutcome.CONFLICT
                    || result.outcome() == RemoteCallOutcome.FEATURE_DISABLED
                    || (result.httpStatus() != null && result.httpStatus() >= 400
                        && result.httpStatus() < 500 && result.httpStatus() != 429)) {
                String err = truncate(result.errorCode() + ": " + result.message());
                markOutboxStatus(row.id(), "DEAD_LETTER", row.attempts() + 1, doneAt, result.httpStatus(), err);
                jdbc.update("""
                        UPDATE vendor_marks
                        SET send_status = 'FAILED',
                            last_error = :err,
                            version = version + 1
                        WHERE id = :markId
                          AND status <> 'CANCELLED'
                        """, new MapSqlParameterSource("markId", markId).addValue("err", err));
            } else {
                String err = truncate((result.errorCode() != null ? result.errorCode() + ": " : "") + result.message());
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
                            .addValue("httpStatus", result.httpStatus())
                            .addValue("err", err));
                    jdbc.update("""
                            UPDATE vendor_marks
                            SET send_status = 'RETRY_SCHEDULED',
                                last_error = :err,
                                version = version + 1
                            WHERE id = :markId
                              AND status <> 'CANCELLED'
                            """, new MapSqlParameterSource("markId", markId).addValue("err", err));
                } else {
                    markOutboxStatus(row.id(), "DEAD_LETTER", row.attempts() + 1, doneAt, result.httpStatus(), err);
                    jdbc.update("""
                            UPDATE vendor_marks
                            SET send_status = 'FAILED',
                                last_error = :err,
                                version = version + 1
                            WHERE id = :markId
                              AND status <> 'CANCELLED'
                            """, new MapSqlParameterSource("markId", markId).addValue("err", err));
                }
            }
        });
    }

    /**
     * Polls RM every ~60s for request-based marks in {@code WAITING_FOR_DC} or {@code AT_VENDOR}.
     * No FIFO or name matching — strictly keyed by {@code request_id}.
     */
    public int pollStatusOnce() {
        if (!isVendorRequestEnabled() || txTemplate == null) {
            return 0;
        }
        List<PollTarget> targets = txTemplate.execute(status -> jdbc.query("""
                WITH candidates AS (
                    SELECT vm.id,
                           vm.request_id,
                           vm.status,
                           vm.send_status,
                           vm.created_at,
                           vm.verification_mode,
                           vm.rm_record_at,
                           (
                               :v2Enabled = TRUE
                               AND vm.verification_mode IN ('PRODUCTION', 'BOTH')
                               AND vm.status = 'RETURNED'
                               AND vm.return_anomaly IS NULL
                               AND vm.settled_prod_passed_qty + vm.settled_prod_rejected_qty >= GREATEST(0, vm.quantity - vm.cancelled_quantity)
                               AND vm.verdict_send_status = 'SENT'
                               AND NOT EXISTS (
                                   SELECT 1 FROM vendor_rework_cycles vrc
                                   WHERE vrc.vendor_mark_id = vm.id
                                     AND vrc.status NOT IN ('CLOSED', 'PASSED')
                               )
                               AND (
                                   vm.settled_prod_rejected_qty = 0
                                   OR vm.rm_dc_line_closed = TRUE
                                   OR (
                                       EXISTS (
                                           SELECT 1 FROM vendor_rework_cycles vrc
                                           WHERE vrc.vendor_mark_id = vm.id
                                       )
                                       AND NOT EXISTS (
                                           SELECT 1 FROM vendor_rework_cycles vrc
                                           WHERE vrc.vendor_mark_id = vm.id
                                             AND vrc.rework_dc_number IS NULL
                                             AND vrc.status NOT IN ('CLOSED', 'PASSED')
                                       )
                                   )
                               )
                           ) AS prod_both_stop_met,
                           GREATEST(
                               COALESCE((
                                   SELECT MAX(o.sent_at)
                                   FROM outbox_events o
                                   WHERE o.event_type = 'RM_VENDOR_QC_VERDICT'
                                     AND o.aggregate_id = CAST(vm.id AS text)
                                     AND o.status = 'PUBLISHED'
                               ), vm.created_at),
                               COALESCE((
                                   SELECT MAX(vrc.updated_at)
                                   FROM vendor_rework_cycles vrc
                                   WHERE vrc.vendor_mark_id = vm.id
                               ), vm.created_at),
                               COALESCE((
                                   SELECT MAX(vqv.applied_at)
                                   FROM vendor_qc_verdicts vqv
                                   WHERE vqv.vendor_mark_id = vm.id
                               ), vm.created_at)
                           ) AS stop_met_at
                    FROM vendor_marks vm
                    WHERE vm.request_id IS NOT NULL
                      AND vm.status IN ('WAITING_FOR_DC', 'AT_VENDOR', 'PARTIALLY_RETURNED', 'RETURNED')
                      AND (vm.status IN ('WAITING_FOR_DC', 'AT_VENDOR') OR :returnQcEnabled = TRUE OR :v2Enabled = TRUE)
                      AND NOT (
                          vm.verification_mode = 'SINGLE'
                          AND vm.status = 'RETURNED'
                          AND vm.return_anomaly IS NULL
                          AND vm.settled_rm_passed_qty + vm.settled_rm_rejected_qty >= GREATEST(0, vm.quantity - vm.cancelled_quantity)
                      )
                      AND NOT (
                          :v2Enabled = TRUE
                          AND vm.verification_mode = 'RM'
                          AND vm.status = 'RETURNED'
                          AND vm.return_anomaly IS NULL
                          AND vm.settled_rm_passed_qty + vm.settled_rm_rejected_qty >= GREATEST(0, vm.quantity - vm.cancelled_quantity)
                          AND NOT EXISTS (
                              SELECT 1 FROM vendor_rework_cycles vrc
                              WHERE vrc.vendor_mark_id = vm.id
                                AND vrc.status NOT IN ('CLOSED', 'PASSED')
                          )
                      )
                )
                SELECT id, request_id, status, send_status
                FROM candidates
                WHERE NOT (
                    prod_both_stop_met = TRUE
                    AND (
                        verification_mode = 'PRODUCTION'
                        OR rm_record_at IS NOT NULL
                        OR stop_met_at <= NOW() - INTERVAL '7 days'
                    )
                )
                ORDER BY
                    CASE WHEN prod_both_stop_met = TRUE THEN 1 ELSE 0 END ASC,
                    created_at ASC
                LIMIT 200
                """,
                new MapSqlParameterSource()
                        .addValue("returnQcEnabled", isReturnQcEnabled())
                        .addValue("v2Enabled", isV2Enabled()),
                (rs, i) -> new PollTarget(
                        rs.getObject("id", UUID.class),
                        rs.getObject("request_id", UUID.class),
                        rs.getString("status"),
                        rs.getString("send_status"))));
        if (targets == null || targets.isEmpty()) {
            return 0;
        }
        int updated = 0;
        for (PollTarget target : targets) {
            try {
                RemoteCallResult<VendorDcRequestRemoteResponse> res = rmPort.getRequest(target.requestId());
                if (!res.isOk() || res.data() == null) {
                    if (res.outcome() != RemoteCallOutcome.NOT_FOUND_REQUEST) {
                        log.warn("Poll for vendor DC request {} failed: {} {}",
                                target.requestId(), res.errorCode(), res.message());
                    }
                    continue;
                }
                Boolean changed = txTemplate.execute(status -> {
                    boolean linkChanged = applyRemoteStatus(target.markId(), res.data());
                    if (vendorReturnQcService != null
                            && (vendorReturnQcService.isReturnQcEnabled() || vendorReturnQcService.isV2Enabled())) {
                        vendorReturnQcService.processPolledReturnAndDualMatch(target.markId(), res.data());
                    }
                    return linkChanged;
                });
                if (Boolean.TRUE.equals(changed)) {
                    updated++;
                }
            } catch (Exception ex) {
                log.error("Poll/process failed for vendor DC request {} (mark {}); continuing with remaining marks",
                        target.requestId(), target.markId(), ex);
            }
        }
        return updated;
    }

    private boolean applyRemoteStatus(UUID markId, VendorDcRequestRemoteResponse remote) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, status, quantity, cancelled_quantity, returned_quantity, rm_returned_qty_seen,
                       dc_number, rm_dc_id, return_anomaly
                FROM vendor_marks
                WHERE id = :id
                FOR UPDATE
                """, new MapSqlParameterSource("id", markId));
        if (rows.isEmpty()) {
            return false;
        }
        Map<String, Object> m = rows.getFirst();
        String currentStatus = String.valueOf(m.get("status"));
        if ("CANCELLED".equals(currentStatus)) {
            return false;
        }
        int qty = ((Number) m.get("quantity")).intValue();
        int cancelledQty = ((Number) m.get("cancelled_quantity")).intValue();
        int effectiveQty = Math.max(0, qty - cancelledQty);
        int returnedQty = ((Number) m.get("returned_quantity")).intValue();
        int returnedSeen = ((Number) m.get("rm_returned_qty_seen")).intValue();
        boolean hasReturns = returnedQty > 0 || returnedSeen > 0;
        String existingAnomaly = (String) m.get("return_anomaly");

        if (remote.dcNumber() != null && !remote.dcNumber().isBlank()
                && !"PENDING".equals(remote.status())
                && !"CANCELLED".equals(remote.status())) {
            Timestamp raisedAt = parseTimestamp(remote.dcRaisedAt());
            String existingDc = (String) m.get("dc_number");
            boolean needsStatusToAtVendor = "WAITING_FOR_DC".equals(currentStatus);
            boolean needsDcUpdate = !remote.dcNumber().equals(existingDc);
            boolean qtyMismatch = remote.quantity() != null
                    && remote.quantity().compareTo(BigDecimal.valueOf(effectiveQty)) != 0;
            String qtyAnomaly = qtyMismatch
                    ? "RM linked DC quantity (" + remote.quantity().stripTrailingZeros().toPlainString()
                        + ") differs from Production request quantity (" + effectiveQty
                        + "). dc_linked_quantity kept at " + effectiveQty + "; Admin review required."
                    : null;
            boolean needsAnomalyUpdate = qtyMismatch && !Objects.equals(existingAnomaly, qtyAnomaly);
            if (needsStatusToAtVendor || needsDcUpdate || needsAnomalyUpdate) {
                jdbc.update("""
                        UPDATE vendor_marks
                        SET status = CASE WHEN status IN ('PARTIALLY_RETURNED', 'RETURNED') THEN status ELSE 'AT_VENDOR' END,
                            rm_dc_id = :rmDcId,
                            dc_number = :dcNumber,
                            dc_linked_quantity = :dcLinkedQty,
                            dc_raised_at = COALESCE(:raisedAt, dc_raised_at, NOW()),
                            send_status = 'SENT',
                            last_error = NULL,
                            return_anomaly = CASE WHEN :qtyMismatch = TRUE THEN :qtyAnomaly ELSE return_anomaly END,
                            version = version + 1
                        WHERE id = :id
                        """, new MapSqlParameterSource()
                        .addValue("id", markId)
                        .addValue("rmDcId", remote.dcId())
                        .addValue("dcNumber", remote.dcNumber())
                        .addValue("dcLinkedQty", effectiveQty)
                        .addValue("raisedAt", raisedAt)
                        .addValue("qtyMismatch", qtyMismatch)
                        .addValue("qtyAnomaly", qtyAnomaly));
                return true;
            }
            return false;
        }

        // If DC was deleted in RM and RM reverted request to PENDING:
        // - If any pieces were already returned, hold for Admin WITHOUT clearing DC or moving anything.
        // - Only clear DC number and revert to WAITING_FOR_DC when no pieces have been returned.
        if ("PENDING".equals(remote.status())) {
            if (hasReturns) {
                String msg = "RM DC was deleted/reverted to PENDING after " + Math.max(returnedQty, returnedSeen)
                        + " piece(s) were returned. Held for Admin review; nothing cleared or moved.";
                jdbc.update("""
                        UPDATE vendor_marks
                        SET return_anomaly = :msg,
                            version = version + 1
                        WHERE id = :id
                        """, new MapSqlParameterSource("id", markId).addValue("msg", msg));
                return true;
            }
            if ("AT_VENDOR".equals(currentStatus)) {
                jdbc.update("""
                        UPDATE vendor_marks
                        SET status = 'WAITING_FOR_DC',
                            rm_dc_id = NULL,
                            dc_number = NULL,
                            dc_linked_quantity = 0,
                            dc_raised_at = NULL,
                            version = version + 1
                        WHERE id = :id
                        """, new MapSqlParameterSource("id", markId));
                return true;
            }
        }
        return false;
    }

    /**
     * Cancels a vendor mark, calling RM first (strictly outside any DB transaction) when {@code request_id} is set.
     * Refuses cancellation if RM is unreachable, disabled, or already raised a DC.
     * Cancels locally if RM returns {@code OK} or distinct {@code REQUEST_NOT_FOUND}.
     */
    public Map<String, Object> cancelMarkWithRm(UUID markId, UUID actorId) {
        if (txTemplate == null) {
            throw new IllegalStateException("PlatformTransactionManager is not available");
        }
        Map<String, Object> initial = txTemplate.execute(status -> {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    SELECT id, quantity, dc_linked_quantity, cancelled_quantity, request_id, status
                    FROM vendor_marks
                    WHERE id = :id
                    """, new MapSqlParameterSource("id", markId));
            if (rows.isEmpty()) {
                throw new NotFoundException("Vendor mark not found");
            }
            return rows.getFirst();
        });

        int initialQty = ((Number) initial.get("quantity")).intValue();
        int initialDcLinked = ((Number) initial.get("dc_linked_quantity")).intValue();
        int initialCancelled = ((Number) initial.get("cancelled_quantity")).intValue();
        if (initialQty - initialDcLinked - initialCancelled <= 0) {
            throw new ValidationException("No unlinked quantity remaining to cancel");
        }

        UUID requestId = (UUID) initial.get("request_id");
        if (requestId != null) {
            if (!isVendorRequestEnabled()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Cannot cancel RM-linked vendor mark while VENDOR_REQUEST_ENABLED is off");
            }
            // Strictly outside any DB transaction
            RemoteCallResult<VendorDcRequestRemoteResponse> rmRes = rmPort.cancelRequest(requestId);
            if (rmRes.outcome() == RemoteCallOutcome.CONFLICT) {
                // Best-effort refresh so the raised DC number displays in Production
                RemoteCallResult<VendorDcRequestRemoteResponse> latest = rmPort.getRequest(requestId);
                if (latest.isOk() && latest.data() != null) {
                    txTemplate.executeWithoutResult(s -> applyRemoteStatus(markId, latest.data()));
                }
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Cannot cancel: DC has already been raised in RM (" + rmRes.message() + ")");
            }
            if (rmRes.outcome() != RemoteCallOutcome.OK
                    && rmRes.outcome() != RemoteCallOutcome.NOT_FOUND_REQUEST) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Cannot cancel: RM did not confirm cancellation (" + rmRes.errorCode() + ": " + rmRes.message() + ")");
            }
        }

        return txTemplate.execute(status -> {
            List<Map<String, Object>> lockedRows = jdbc.queryForList("""
                    SELECT id, quantity, dc_linked_quantity, cancelled_quantity, request_id
                    FROM vendor_marks
                    WHERE id = :id
                    FOR UPDATE
                    """, new MapSqlParameterSource("id", markId));
            if (lockedRows.isEmpty()) {
                throw new NotFoundException("Vendor mark not found");
            }
            Map<String, Object> row = lockedRows.getFirst();
            int qty = ((Number) row.get("quantity")).intValue();
            int dcLinked = ((Number) row.get("dc_linked_quantity")).intValue();
            int cancelled = ((Number) row.get("cancelled_quantity")).intValue();
            int unlinked = qty - dcLinked - cancelled;
            if (unlinked <= 0) {
                throw new ValidationException("No unlinked quantity remaining to cancel");
            }

            String nextStatus = dcLinked == 0 ? "CANCELLED" : "AT_VENDOR";
            jdbc.update("""
                    UPDATE vendor_marks
                    SET cancelled_quantity = cancelled_quantity + :unlinked,
                        status = :status,
                        cancelled_by = :actorId,
                        cancelled_at = NOW(),
                        version = version + 1
                    WHERE id = :id
                    """, new MapSqlParameterSource()
                    .addValue("id", markId)
                    .addValue("unlinked", unlinked)
                    .addValue("status", nextStatus)
                    .addValue("actorId", actorId));

            jdbc.update("""
                    UPDATE piece_operations
                    SET route_type = NULL,
                        routed_by = NULL,
                        routed_at = NULL,
                        vendor_mark_id = NULL,
                        version = version + 1
                    WHERE id IN (
                        SELECT po.id
                        FROM piece_operations po
                        JOIN pieces p ON p.id = po.piece_id
                        WHERE po.vendor_mark_id = :markId
                          AND po.status IN ('WAITING', 'READY')
                        ORDER BY p.serial_no DESC
                        LIMIT :unlinked
                    )
                    """, new MapSqlParameterSource()
                    .addValue("markId", markId)
                    .addValue("unlinked", unlinked));

            // Mark any still-pending outbox event for this mark so it is never sent
            jdbc.update("""
                    UPDATE outbox_events
                    SET status = 'PUBLISHED',
                        last_error = 'Skipped: vendor mark cancelled',
                        sent_at = NOW()
                    WHERE event_type = :eventType
                      AND aggregate_id = :aggregateId
                      AND status IN ('PENDING', 'RETRY_SCHEDULED')
                    """, new MapSqlParameterSource()
                    .addValue("eventType", EVENT_TYPE)
                    .addValue("aggregateId", markId.toString()));

            return Map.<String, Object>of(
                    "markId", markId,
                    "cancelledQuantity", unlinked,
                    "status", nextStatus);
        });
    }

    @Transactional
    public void retryFailedSend(UUID markId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, request_id, status, send_status
                FROM vendor_marks
                WHERE id = :id
                FOR UPDATE
                """, new MapSqlParameterSource("id", markId));
        if (rows.isEmpty()) {
            throw new NotFoundException("Vendor mark not found");
        }
        Map<String, Object> m = rows.getFirst();
        if ("CANCELLED".equals(m.get("status"))) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Cannot retry a cancelled vendor mark");
        }
        if (m.get("request_id") == null) {
            throw new ValidationException("Vendor mark is not an RM vendor DC request");
        }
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
                .addValue("eventType", EVENT_TYPE)
                .addValue("aggregateId", markId.toString()));
        if (updated == 0) {
            throw new ValidationException("No failed outbox event found to retry");
        }
        jdbc.update("""
                UPDATE vendor_marks
                SET send_status = 'PENDING',
                    last_error = NULL,
                    version = version + 1
                WHERE id = :id
                """, new MapSqlParameterSource("id", markId));
    }

    private void markOutboxStatus(
            UUID id,
            String status,
            int attempts,
            Instant sentAt,
            Integer httpStatus,
            String error) {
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

    private CreateVendorDcRequestPayload parsePayload(String json) {
        JsonNode node = objectMapper.readTree(json);
        return new CreateVendorDcRequestPayload(
                UUID.fromString(node.get("requestId").asString()),
                node.get("vendorId").asString(),
                node.hasNonNull("rmScId") ? node.get("rmScId").asString() : null,
                node.get("scNumber").asString(),
                node.hasNonNull("poNumber") ? node.get("poNumber").asString() : null,
                node.get("productName").asString(),
                node.get("operationName").asString(),
                node.get("quantity").decimalValue(),
                node.hasNonNull("verificationMode") ? node.get("verificationMode").asString() : "SINGLE",
                node.hasNonNull("notes") ? node.get("notes").asString() : null,
                node.hasNonNull("qcMode") ? node.get("qcMode").asString() : null);
    }

    private static Timestamp parseTimestamp(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            return Timestamp.from(Instant.parse(iso));
        } catch (Exception ex) {
            return null;
        }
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

    private record PollTarget(UUID markId, UUID requestId, String status, String sendStatus) {
    }
}
