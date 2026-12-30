package com.velan.production.vendor.internal.application;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.RmDcLineDto;
import com.velan.production.integration.api.RmVendorDcReadPort;
import com.velan.production.integration.api.RmVendorDto;
import com.velan.production.integration.api.RmVendorRequestDtos.CreateVendorDcRequestPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallOutcome;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteDcLine;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
    private static final Pattern HM_LM_TAG_PATTERN = Pattern.compile("\\b(hm|lm)\\b", Pattern.CASE_INSENSITIVE);
    private static final List<Duration> RETRY_DELAYS = List.of(
            Duration.ofSeconds(10),
            Duration.ofSeconds(30),
            Duration.ofMinutes(2),
            Duration.ofMinutes(5));

    private final NamedParameterJdbcTemplate jdbc;
    private final RmVendorRequestPort rmPort;
    private final RmVendorDcReadPort rmDcReadPort;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;
    private final VendorReturnQcService vendorReturnQcService;
    private int pollBatchSize = 50;
    private Duration pollTimeBudget = Duration.ofMinutes(2);

    @org.springframework.beans.factory.annotation.Value("${app.integration.rm.vendor-request-poll-batch-size:50}")
    void setPollBatchSize(int pollBatchSize) {
        this.pollBatchSize = Math.max(1, Math.min(pollBatchSize, 200));
    }

    @org.springframework.beans.factory.annotation.Value("${app.integration.rm.vendor-request-poll-time-budget:PT2M}")
    void setPollTimeBudget(Duration pollTimeBudget) {
        this.pollTimeBudget = (pollTimeBudget == null || pollTimeBudget.isZero() || pollTimeBudget.isNegative())
                ? Duration.ofMinutes(2)
                : pollTimeBudget;
    }

    public VendorRequestService(
            NamedParameterJdbcTemplate jdbc,
            ObjectProvider<RmVendorRequestPort> rmPortProvider,
            ObjectProvider<RmVendorDcReadPort> rmDcReadPortProvider,
            ObjectMapper objectMapper,
            ObjectProvider<PlatformTransactionManager> txManagerProvider,
            ObjectProvider<VendorReturnQcService> vendorReturnQcServiceProvider) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc must not be null");
        this.rmPort = rmPortProvider.getIfAvailable();
        this.rmDcReadPort = rmDcReadPortProvider.getIfAvailable();
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        PlatformTransactionManager tm = txManagerProvider.getIfAvailable();
        this.txTemplate = tm != null ? new TransactionTemplate(tm) : null;
        this.vendorReturnQcService = vendorReturnQcServiceProvider.getIfAvailable();
    }

    public static String extractHmLmTag(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        Matcher m = HM_LM_TAG_PATTERN.matcher(raw);
        String tag = "";
        while (m.find()) {
            tag = m.group(1).toUpperCase(Locale.ROOT);
        }
        return tag;
    }

    public static String normalizeProductBase(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String withoutTag = HM_LM_TAG_PATTERN.matcher(raw).replaceAll(" ");
        return withoutTag.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** Exact product match enforcing HM === HM, LM === LM, untagged === untagged. */
    public static boolean productsMatchExactHmLm(String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank()) {
            return false;
        }
        if (!extractHmLmTag(a).equals(extractHmLmTag(b))) {
            return false;
        }
        String baseA = normalizeProductBase(a);
        String baseB = normalizeProductBase(b);
        return !baseA.isEmpty() && baseA.equals(baseB);
    }

    private static boolean scMatches(String rmScRef, String scNumber, RmDcLineDto line) {
        if (rmScRef != null && !rmScRef.isBlank() && line.scId() != null && !line.scId().isBlank()) {
            if (rmScRef.trim().equalsIgnoreCase(line.scId().trim())) {
                return true;
            }
        }
        if (scNumber != null && !scNumber.isBlank() && line.scNumber() != null && !line.scNumber().isBlank()) {
            return scNumber.trim().equalsIgnoreCase(line.scNumber().trim());
        }
        return false;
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
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT qc_mode, single_verification FROM vendor_request_settings WHERE id = 1",
                new MapSqlParameterSource());
        if (rows.isEmpty()) {
            return "RM";
        }
        Map<String, Object> r = rows.getFirst();
        String mode = r.get("qc_mode") != null ? String.valueOf(r.get("qc_mode")).trim().toUpperCase() : "";
        if ("RM".equals(mode) || "PRODUCTION".equals(mode)) {
            return mode;
        }
        // Legacy fallback when qc_mode is NULL or old 'BOTH'
        return Boolean.TRUE.equals(r.get("single_verification")) ? "RM" : "PRODUCTION";
    }

    @Override
    @Transactional(readOnly = true)
    public String getCurrentVerificationMode() {
        return getQcModeSetting();
    }

    @Transactional
    public String updateQcModeSetting(String qcMode, UUID actorId) {
        String normalized = qcMode == null ? "" : qcMode.trim().toUpperCase();
        if (!"RM".equals(normalized) && !"PRODUCTION".equals(normalized)) {
            throw new ValidationException("qcMode must be PRODUCTION (ON) or RM (OFF)");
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
    public java.util.Optional<PendingVendorReworkDecision> findPendingReworkDecisionForPiece(UUID pieceId) {
        if (vendorReturnQcService == null || pieceId == null) {
            return java.util.Optional.empty();
        }
        return vendorReturnQcService.findPendingReworkDecisionForPiece(pieceId);
    }

    @Override
    public void sendVendorReworkDecision(
            List<PendingVendorReworkDecision> decisions,
            UUID assignedPieceOperationId,
            String rmVendorId,
            String rmVendorName,
            UUID actorId) {
        if (vendorReturnQcService != null) {
            vendorReturnQcService.sendVendorReworkDecision(
                    decisions, assignedPieceOperationId, rmVendorId, rmVendorName, actorId);
        }
    }

    @Override
    public void sendInHouseCloseNoRework(List<PendingVendorReworkDecision> decisions, UUID actorId) {
        if (vendorReturnQcService != null) {
            vendorReturnQcService.sendInHouseCloseNoRework(decisions, actorId);
        }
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
        if ("RM".equals(verificationMode) || "PRODUCTION".equals(verificationMode)) {
            qcModeToSend = v2On ? verificationMode : null;
            compatVerificationMode = "RM".equals(verificationMode) ? "SINGLE" : "DUAL";
        } else {
            compatVerificationMode = verificationMode;
        }
        String hmLmTag = extractHmLmTag(productName);
        String setHalf = hmLmTag.isEmpty() ? null : hmLmTag;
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
                qcModeToSend,
                setHalf);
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
                           vm.last_poll_error,
                           (
                               :v2Enabled = TRUE
                               AND vm.verification_mode = 'PRODUCTION'
                               AND vm.status = 'RETURNED'
                               AND COALESCE(vm.pending_qty, GREATEST(0, vm.quantity - vm.cancelled_quantity - vm.dc_linked_quantity)) = 0
                               AND vm.return_anomaly IS NULL
                               AND COALESCE(vm.settled_prod_passed_qty, 0) + COALESCE(vm.settled_prod_rejected_qty, 0) >= GREATEST(0, vm.quantity - vm.cancelled_quantity)
                               AND COALESCE(vm.verdict_send_status, '') = 'SENT'
                               AND COALESCE(vm.rm_qc_pending_qty, -1) = 0
                               AND COALESCE(vm.rm_dc_line_closed, FALSE) = TRUE
                               AND NOT EXISTS (
                                   SELECT 1 FROM vendor_qc_verdicts vqv
                                   WHERE vqv.vendor_mark_id = vm.id
                                     AND vqv.verification_mode = 'PRODUCTION'
                                     AND vqv.verdict = 'FAIL'
                                     AND vqv.rm_verdict_action IS NULL
                               )
                               AND NOT EXISTS (
                                   SELECT 1 FROM vendor_rework_cycles vrc
                                   WHERE vrc.vendor_mark_id = vm.id
                                     AND COALESCE(vrc.status, '') NOT IN ('PASSED', 'MARKED_OKAY', 'CLOSED_NO_REWORK', 'CLOSED')
                                     AND NOT COALESCE((
                                         vrc.status = 'FAILED_REWORK'
                                         AND EXISTS (
                                             SELECT 1 FROM vendor_rework_cycles child
                                             WHERE child.parent_rework_id = vrc.id
                                         )
                                     ), FALSE)
                               )
                           ) AS prod_stop_met
                    FROM vendor_marks vm
                    WHERE vm.request_id IS NOT NULL
                      AND vm.status IN ('WAITING_FOR_DC', 'AT_VENDOR', 'PARTIALLY_RETURNED', 'RETURNED')
                      AND (vm.status IN ('WAITING_FOR_DC', 'AT_VENDOR') OR :returnQcEnabled = TRUE OR :v2Enabled = TRUE)
                      AND NOT COALESCE((
                          vm.verification_mode = 'SINGLE'
                          AND vm.status = 'RETURNED'
                          AND vm.return_anomaly IS NULL
                          AND COALESCE(vm.rm_dc_line_closed, FALSE) = TRUE
                          AND COALESCE(vm.settled_rm_passed_qty, 0) + COALESCE(vm.settled_rm_rejected_qty, 0) >= GREATEST(0, vm.quantity - vm.cancelled_quantity)
                      ), FALSE)
                      AND NOT COALESCE((
                          :v2Enabled = TRUE
                          AND vm.verification_mode = 'RM'
                          AND COALESCE(vm.rm_dc_line_closed, FALSE) = TRUE
                          AND vm.return_anomaly IS NULL
                          AND NOT EXISTS (
                              SELECT 1 FROM vendor_rework_cycles vrc
                              WHERE vrc.vendor_mark_id = vm.id
                                AND (
                                    COALESCE(vrc.status, '') NOT IN ('PASSED', 'MARKED_OKAY', 'CLOSED_NO_REWORK', 'CLOSED')
                                    OR (vrc.status = 'MARKED_OKAY' AND vrc.rework_dc_number IS NULL)
                                )
                                AND NOT COALESCE((
                                    vrc.status = 'FAILED_REWORK'
                                    AND EXISTS (
                                        SELECT 1 FROM vendor_rework_cycles child
                                        WHERE child.parent_rework_id = vrc.id
                                    )
                                ), FALSE)
                          )
                      ), FALSE)
                )
                SELECT id, request_id, status, send_status, last_poll_error
                FROM candidates
                WHERE NOT COALESCE(prod_stop_met, FALSE)
                ORDER BY created_at ASC
                LIMIT :batchSize
                """,
                new MapSqlParameterSource()
                        .addValue("returnQcEnabled", isReturnQcEnabled())
                        .addValue("v2Enabled", isV2Enabled())
                        .addValue("batchSize", pollBatchSize),
                (rs, i) -> new PollTarget(
                        rs.getObject("id", UUID.class),
                        rs.getObject("request_id", UUID.class),
                        rs.getString("status"),
                        rs.getString("send_status"),
                        rs.getString("last_poll_error"))));
        if (targets == null || targets.isEmpty()) {
            return 0;
        }
        int updated = 0;
        Instant deadline = Instant.now().plus(pollTimeBudget);
        for (int idx = 0; idx < targets.size(); idx++) {
            if (Instant.now().isAfter(deadline)) {
                log.warn("Vendor request poll reached time budget ({}) after {}/{} mark(s); remaining deferred to next run",
                        pollTimeBudget, idx, targets.size());
                break;
            }
            PollTarget target = targets.get(idx);
            try {
                RemoteCallResult<VendorDcRequestRemoteResponse> res = rmPort.getRequest(target.requestId());
                if (!res.isOk() || res.data() == null) {
                    if (res.outcome() == RemoteCallOutcome.NOT_FOUND_REQUEST) {
                        // S5 M5: Surface missing RM request visibly instead of silently ignoring 404.
                        String missingMsg = truncate(
                                "RM request not found (404): requestId=" + target.requestId()
                                        + ". Admin review or resend required.");
                        log.warn("Missing vendor DC request on RM: {}", missingMsg);
                        recordPollError(target.markId(), missingMsg);
                    } else {
                        String pollErr = truncate(
                                (res.errorCode() != null ? res.errorCode() + ": " : "") + res.message());
                        log.warn("Poll for vendor DC request {} failed: {}", target.requestId(), pollErr);
                        recordPollError(target.markId(), pollErr);
                    }
                    continue;
                }
                Boolean changed = txTemplate.execute(status -> {
                    boolean linkChanged = applyRemoteStatus(target.markId(), res.data());
                    if (vendorReturnQcService != null
                            && (vendorReturnQcService.isReturnQcEnabled() || vendorReturnQcService.isV2Enabled())) {
                        vendorReturnQcService.processPolledReturnAndDualMatch(target.markId(), res.data());
                    }
                    if (target.lastPollError() != null) {
                        clearPollError(target.markId());
                    }
                    return linkChanged;
                });
                if (Boolean.TRUE.equals(changed)) {
                    updated++;
                }
            } catch (Exception ex) {
                log.error("Poll/process failed for vendor DC request {} (mark {}); continuing with remaining marks",
                        target.requestId(), target.markId(), ex);
                recordPollError(target.markId(), truncate(ex.getClass().getSimpleName() + ": " + ex.getMessage()));
            }
        }
        return updated;
    }

    private void recordPollError(UUID markId, String error) {
        try {
            txTemplate.executeWithoutResult(status -> jdbc.update("""
                    UPDATE vendor_marks
                    SET last_poll_error = :err,
                        last_poll_error_at = NOW()
                    WHERE id = :id
                    """, new MapSqlParameterSource("id", markId).addValue("err", truncate(error))));
        } catch (Exception recordEx) {
            log.warn("Failed to record last_poll_error for mark {}: {}", markId, recordEx.getMessage());
        }
    }

    private void clearPollError(UUID markId) {
        jdbc.update("""
                UPDATE vendor_marks
                SET last_poll_error = NULL,
                    last_poll_error_at = NULL
                WHERE id = :id
                  AND last_poll_error IS NOT NULL
                """, new MapSqlParameterSource("id", markId));
    }

    private boolean applyRemoteStatus(UUID markId, VendorDcRequestRemoteResponse remote) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, request_id, vendor_id, rm_vendor_id, requested_rm_vendor_id, requested_vendor_name,
                       vendor_changed, vendor_change_note, status, quantity, cancelled_quantity,
                       returned_quantity, rm_returned_qty_seen, dc_number, rm_dc_id, dc_linked_quantity,
                       pending_qty, return_anomaly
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
        UUID requestId = (UUID) m.get("request_id");
        int qty = ((Number) m.get("quantity")).intValue();
        int cancelledQty = ((Number) m.get("cancelled_quantity")).intValue();
        int effectiveQty = Math.max(0, qty - cancelledQty);
        int returnedQty = ((Number) m.get("returned_quantity")).intValue();
        int returnedSeen = ((Number) m.get("rm_returned_qty_seen")).intValue();
        boolean hasReturns = returnedQty > 0 || returnedSeen > 0;
        String existingAnomaly = (String) m.get("return_anomaly");

        // S2 multi-DC-line sync when RM provides dcLines[]
        if (remote.dcLines() != null && !remote.dcLines().isEmpty() && requestId != null) {
            return applyMultiDcLinesStatus(markId, requestId, m, effectiveQty, remote);
        }

        if (remote.dcNumber() != null && !remote.dcNumber().isBlank()
                && !"PENDING".equals(remote.status())
                && !"CANCELLED".equals(remote.status())) {
            Timestamp raisedAt = parseTimestamp(remote.dcRaisedAt());
            String existingDc = (String) m.get("dc_number");
            boolean needsStatusToAtVendor = "WAITING_FOR_DC".equals(currentStatus);
            boolean needsDcUpdate = !remote.dcNumber().equals(existingDc);
            boolean overLinked = remote.quantity() != null
                    && remote.quantity().compareTo(BigDecimal.valueOf(effectiveQty)) > 0;
            boolean qtyMismatch = remote.quantity() != null
                    && remote.quantity().compareTo(BigDecimal.valueOf(effectiveQty)) != 0;
            String qtyAnomaly = qtyMismatch
                    ? (overLinked
                        ? "Over-linked: RM linked DC quantity (" + remote.quantity().stripTrailingZeros().toPlainString()
                            + ") exceeds Production request quantity (" + effectiveQty
                            + "). dc_linked_quantity kept at " + effectiveQty + "; Admin review required."
                        : "RM linked DC quantity (" + remote.quantity().stripTrailingZeros().toPlainString()
                            + ") differs from Production request quantity (" + effectiveQty
                            + "). dc_linked_quantity kept at " + effectiveQty + "; Admin review required.")
                    : null;
            boolean needsAnomalyUpdate = qtyMismatch && !Objects.equals(existingAnomaly, qtyAnomaly);
            boolean vendorChangedNow = applyVendorChangeIfNeeded(
                    markId,
                    (String) m.get("requested_rm_vendor_id"),
                    (String) m.get("requested_vendor_name"),
                    (String) m.get("rm_vendor_id"),
                    remote.vendorId(),
                    remote.vendorName()) != null;
            if (needsStatusToAtVendor || needsDcUpdate || needsAnomalyUpdate || vendorChangedNow) {
                jdbc.update("""
                        UPDATE vendor_marks
                        SET status = CASE WHEN status IN ('PARTIALLY_RETURNED', 'RETURNED') THEN status ELSE 'AT_VENDOR' END,
                            rm_dc_id = :rmDcId,
                            dc_number = :dcNumber,
                            dc_linked_quantity = :dcLinkedQty,
                            pending_qty = COALESCE(:pendingQty, 0),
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
                        .addValue("pendingQty", VendorQuantitySupport.requireNonNegativeWholeIntOrNull(remote.pendingQty(), "pendingQty"))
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
                            pending_qty = :effQty,
                            dc_raised_at = NULL,
                            version = version + 1
                        WHERE id = :id
                        """, new MapSqlParameterSource("id", markId).addValue("effQty", effectiveQty));
                return true;
            }
        }
        return false;
    }

    private boolean applyMultiDcLinesStatus(
            UUID markId,
            UUID requestId,
            Map<String, Object> markRow,
            int effectiveQty,
            VendorDcRequestRemoteResponse remote) {
        String currentStatus = String.valueOf(markRow.get("status"));
        String existingDc = (String) markRow.get("dc_number");
        int existingLinked = ((Number) markRow.get("dc_linked_quantity")).intValue();
        Integer existingPending = markRow.get("pending_qty") != null
                ? ((Number) markRow.get("pending_qty")).intValue()
                : null;
        String origRmVendorId = (String) markRow.get("requested_rm_vendor_id");
        String origVendorName = (String) markRow.get("requested_vendor_name");
        String currentRmVendorId = (String) markRow.get("rm_vendor_id");

        int sumLinked = 0;
        String firstDcId = null;
        String firstDcNumber = null;
        boolean anyVendorChanged = false;
        String lastChangedFrom = null;

        for (RemoteDcLine line : remote.dcLines()) {
            if (line == null || line.dcItemId() == null || line.dcItemId().isBlank()
                    || line.dcNumber() == null || line.dcNumber().isBlank()) {
                continue;
            }
            int lineQty;
            Integer actualReceivedQty;
            Integer adminClosedQty;
            try {
                lineQty = line.quantity() != null
                        ? VendorQuantitySupport.requireNonNegativeWholeInt(line.quantity(), "dcLine.quantity")
                        : 0;
                actualReceivedQty = VendorQuantitySupport.requireNonNegativeWholeIntOrNull(
                        line.actualReceivedQty(), "dcLine.actualReceivedQty");
                adminClosedQty = VendorQuantitySupport.requireNonNegativeWholeIntOrNull(
                        line.adminClosedQty(), "dcLine.adminClosedQty");
            } catch (IllegalArgumentException ex) {
                String fracMsg = truncate("DC " + line.dcNumber() + ": " + ex.getMessage());
                log.error(fracMsg);
                recordPollError(markId, fracMsg);
                continue;
            }
            if (lineQty <= 0) {
                continue;
            }
            sumLinked += lineQty;
            if (firstDcNumber == null) {
                firstDcId = line.dcId();
                firstDcNumber = line.dcNumber();
            }
            String changedFrom = applyVendorChangeIfNeeded(
                    markId, origRmVendorId, origVendorName, currentRmVendorId, line.vendorId(), line.vendorName());
            if (changedFrom != null) {
                anyVendorChanged = true;
                lastChangedFrom = changedFrom;
                currentRmVendorId = line.vendorId();
            }

            String safeVendorName = line.vendorName() != null && line.vendorName().length() > 150
                    ? line.vendorName().substring(0, 150)
                    : line.vendorName();
            String safeAdminClosedBy = line.adminClosedBy() != null && line.adminClosedBy().length() > 150
                    ? line.adminClosedBy().substring(0, 150)
                    : line.adminClosedBy();
            Timestamp adminClosedAt = parseTimestamp(line.adminClosedAt());
            boolean adminClosed = Boolean.TRUE.equals(line.adminClosed());

            jdbc.update("""
                    INSERT INTO vendor_request_dc_lines (
                        id, vendor_mark_id, request_id, dc_id, dc_number, dc_item_id,
                        vendor_id, vendor_name, vendor_changed_from, quantity, dc_status,
                        rm_dc_line_closed, actual_received_qty, admin_closed, admin_closed_qty,
                        admin_closed_at, admin_closed_by, admin_close_reason,
                        created_at, updated_at
                    ) VALUES (
                        :id, :markId, :reqId, :dcId, :dcNumber, :dcItemId,
                        :vendorId, :vendorName, :changedFrom, :qty, :dcStatus,
                        :dcLineClosed, :actualReceivedQty, :adminClosed, :adminClosedQty,
                        :adminClosedAt, :adminClosedBy, :adminCloseReason,
                        NOW(), NOW()
                    )
                    ON CONFLICT (request_id, dc_item_id) DO UPDATE
                    SET dc_id = EXCLUDED.dc_id,
                        dc_number = EXCLUDED.dc_number,
                        vendor_id = COALESCE(EXCLUDED.vendor_id, vendor_request_dc_lines.vendor_id),
                        vendor_name = COALESCE(EXCLUDED.vendor_name, vendor_request_dc_lines.vendor_name),
                        vendor_changed_from = COALESCE(vendor_request_dc_lines.vendor_changed_from, EXCLUDED.vendor_changed_from),
                        quantity = EXCLUDED.quantity,
                        dc_status = EXCLUDED.dc_status,
                        rm_dc_line_closed = EXCLUDED.rm_dc_line_closed,
                        actual_received_qty = COALESCE(EXCLUDED.actual_received_qty, vendor_request_dc_lines.actual_received_qty),
                        admin_closed = EXCLUDED.admin_closed OR vendor_request_dc_lines.admin_closed,
                        admin_closed_qty = COALESCE(EXCLUDED.admin_closed_qty, vendor_request_dc_lines.admin_closed_qty),
                        admin_closed_at = COALESCE(EXCLUDED.admin_closed_at, vendor_request_dc_lines.admin_closed_at),
                        admin_closed_by = COALESCE(EXCLUDED.admin_closed_by, vendor_request_dc_lines.admin_closed_by),
                        admin_close_reason = COALESCE(EXCLUDED.admin_close_reason, vendor_request_dc_lines.admin_close_reason),
                        updated_at = NOW()
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("markId", markId)
                    .addValue("reqId", requestId)
                    .addValue("dcId", line.dcId() != null ? line.dcId() : "")
                    .addValue("dcNumber", line.dcNumber())
                    .addValue("dcItemId", line.dcItemId())
                    .addValue("vendorId", line.vendorId())
                    .addValue("vendorName", safeVendorName)
                    .addValue("changedFrom", changedFrom != null ? changedFrom : lastChangedFrom)
                    .addValue("qty", lineQty)
                    .addValue("dcStatus", line.dcStatus())
                    .addValue("dcLineClosed", line.dcLineClosed())
                    .addValue("actualReceivedQty", actualReceivedQty)
                    .addValue("adminClosed", adminClosed)
                    .addValue("adminClosedQty", adminClosedQty)
                    .addValue("adminClosedAt", adminClosedAt)
                    .addValue("adminClosedBy", safeAdminClosedBy)
                    .addValue("adminCloseReason", line.adminCloseReason()));
        }

        String existingAnomaly = (String) markRow.get("return_anomaly");
        boolean overLinked = sumLinked > effectiveQty;
        String overLinkedAnomaly = overLinked
                ? "Over-linked: RM linked total DC quantity (" + sumLinked
                    + ") exceeds Production request quantity (" + effectiveQty
                    + "). dc_linked_quantity kept at " + effectiveQty + "; Admin review required."
                : null;
        int newLinked = Math.min(effectiveQty, sumLinked);
        int newPending = remote.pendingQty() != null
                ? VendorQuantitySupport.requireNonNegativeWholeInt(remote.pendingQty(), "pendingQty")
                : Math.max(0, effectiveQty - newLinked);
        Timestamp raisedAt = parseTimestamp(remote.dcRaisedAt());
        boolean needsAnomalyUpdate = overLinked && !Objects.equals(existingAnomaly, overLinkedAnomaly);
        boolean changed = "WAITING_FOR_DC".equals(currentStatus)
                || !Objects.equals(existingDc, firstDcNumber)
                || existingLinked != newLinked
                || !Objects.equals(existingPending, newPending)
                || anyVendorChanged
                || needsAnomalyUpdate;
        if (changed) {
            jdbc.update("""
                    UPDATE vendor_marks
                    SET status = CASE WHEN status IN ('PARTIALLY_RETURNED', 'RETURNED') THEN status ELSE 'AT_VENDOR' END,
                        rm_dc_id = COALESCE(:rmDcId, rm_dc_id),
                        dc_number = COALESCE(:dcNumber, dc_number),
                        dc_linked_quantity = :dcLinkedQty,
                        pending_qty = :pendingQty,
                        dc_raised_at = COALESCE(:raisedAt, dc_raised_at, NOW()),
                        send_status = 'SENT',
                        last_error = NULL,
                        return_anomaly = CASE WHEN :overLinked = TRUE THEN :overLinkedAnomaly ELSE return_anomaly END,
                        version = version + 1
                    WHERE id = :id
                    """, new MapSqlParameterSource()
                    .addValue("id", markId)
                    .addValue("rmDcId", firstDcId)
                    .addValue("dcNumber", firstDcNumber)
                    .addValue("dcLinkedQty", newLinked)
                    .addValue("pendingQty", newPending)
                    .addValue("raisedAt", raisedAt)
                    .addValue("overLinked", overLinked)
                    .addValue("overLinkedAnomaly", overLinkedAnomaly));
        }
        return changed;
    }

    /**
     * Checks whether RM used a different vendor than originally requested.
     * If so, upserts the actual RM vendor, updates {@code vendor_marks.vendor_id}/{@code rm_vendor_id},
     * sets {@code vendor_changed = TRUE} and {@code vendor_change_note = "Vendor changed from X to Y"},
     * and returns the original vendor name (X). Otherwise returns {@code null}.
     */
    private String applyVendorChangeIfNeeded(
            UUID markId,
            String origRmVendorId,
            String origVendorName,
            String currentRmVendorId,
            String actualRmVendorId,
            String actualVendorName) {
        if (actualRmVendorId == null || actualRmVendorId.isBlank()) {
            return null;
        }
        String baselineRmId = (origRmVendorId != null && !origRmVendorId.isBlank())
                ? origRmVendorId.trim()
                : (currentRmVendorId != null ? currentRmVendorId.trim() : "");
        if (baselineRmId.isEmpty() || baselineRmId.equals(actualRmVendorId.trim())) {
            return null;
        }
        String fromName = origVendorName;
        if (fromName == null || fromName.isBlank()) {
            List<String> names = jdbc.queryForList(
                    "SELECT name FROM vendors WHERE rm_vendor_id = :rmId",
                    new MapSqlParameterSource("rmId", baselineRmId),
                    String.class);
            fromName = !names.isEmpty() ? names.getFirst() : baselineRmId;
        }
        String toName = (actualVendorName != null && !actualVendorName.isBlank())
                ? actualVendorName.trim()
                : actualRmVendorId.trim();
        UUID actualLocalVendorId = upsertRmVendor(actualRmVendorId.trim(), null, toName, true);
        String note = "Vendor changed from " + fromName + " to " + toName;
        jdbc.update("""
                UPDATE vendor_marks
                SET vendor_id = :vendorId,
                    rm_vendor_id = :rmVendorId,
                    requested_rm_vendor_id = COALESCE(requested_rm_vendor_id, :baselineRmId),
                    requested_vendor_name = COALESCE(requested_vendor_name, :fromName),
                    vendor_changed = TRUE,
                    vendor_change_note = :note,
                    version = version + 1
                WHERE id = :markId
                """, new MapSqlParameterSource()
                .addValue("markId", markId)
                .addValue("vendorId", actualLocalVendorId)
                .addValue("rmVendorId", actualRmVendorId.trim())
                .addValue("baselineRmId", baselineRmId)
                .addValue("fromName", fromName)
                .addValue("note", note));
        return fromName;
    }

    /**
     * S2 Pre-assignment check (outside DB TX):
     * - Blocks if product already has an active vendor mark or linked non-CLOSED RM DC.
     * - Surfaces matching unlinked RM Type 1 DC lines ("Already out on DC X" + "Use this DC").
     */
    public List<AssignmentCheckResult> checkAssignment(List<AssignmentCheckInput> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<RmDcDto> liveDcs = List.of();
        if (isVendorRequestEnabled() && rmDcReadPort != null) {
            IntegrationResult<List<RmDcDto>> res = rmDcReadPort.fetchType1Dcs();
            if (res.isAvailable() && res.data() != null) {
                liveDcs = res.data();
            }
        }
        List<AssignmentCheckResult> results = new ArrayList<>(items.size());
        for (AssignmentCheckInput item : items) {
            boolean blocked = false;
            String blockReason = null;
            List<UnlinkedDcCandidate> unlinked = new ArrayList<>();

            List<Map<String, Object>> localMeta = jdbc.queryForList("""
                    SELECT sh.sc_number, sh.rm_sc_ref, pr.name AS product_name
                    FROM sc_products sp
                    JOIN sc_headers sh ON sh.id = sp.sc_id
                    JOIN products pr ON pr.id = sp.product_id
                    WHERE sp.id = :scProductId
                    """, new MapSqlParameterSource("scProductId", item.scProductId()));
            String scNumber = !localMeta.isEmpty() ? String.valueOf(localMeta.getFirst().get("sc_number")) : item.scNumber();
            String rmScRef = !localMeta.isEmpty() && localMeta.getFirst().get("rm_sc_ref") != null
                    ? String.valueOf(localMeta.getFirst().get("rm_sc_ref"))
                    : null;
            String productName = !localMeta.isEmpty() ? String.valueOf(localMeta.getFirst().get("product_name")) : item.productName();

            Integer unroutedCount = jdbc.queryForObject("""
                    SELECT COUNT(*)
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id
                    WHERE p.sc_product_id = :scProductId
                      AND po.snapshot_step_id = :snapshotStepId
                      AND po.status IN ('WAITING', 'READY', 'PENDING')
                      AND po.daily_priority_entry_id IS NULL
                      AND po.vendor_mark_id IS NULL
                      AND (po.route_type IS DISTINCT FROM 'VENDOR')
                      AND NOT EXISTS (
                          SELECT 1
                          FROM piece_operations po_existing
                          JOIN vendor_marks vm_ex ON vm_ex.id = po_existing.vendor_mark_id
                          WHERE po_existing.piece_id = po.piece_id
                            AND po_existing.snapshot_step_id = po.snapshot_step_id
                            AND vm_ex.status IN ('WAITING_FOR_DC', 'AT_VENDOR', 'PARTIALLY_RETURNED')
                      )
                    """, new MapSqlParameterSource()
                    .addValue("scProductId", item.scProductId())
                    .addValue("snapshotStepId", item.snapshotStepId()), Integer.class);
            int availableForStep = unroutedCount != null ? unroutedCount : 0;

            if (availableForStep <= 0) {
                List<Map<String, Object>> activeMarks = jdbc.queryForList("""
                        SELECT vm.id, vm.dc_number, vm.quantity, vm.status, v.name AS vendor_name
                        FROM vendor_marks vm
                        JOIN vendors v ON v.id = vm.vendor_id
                        WHERE vm.sc_product_id = :scProductId
                          AND vm.snapshot_step_id = :snapshotStepId
                          AND vm.status IN ('WAITING_FOR_DC', 'AT_VENDOR', 'PARTIALLY_RETURNED')
                        ORDER BY vm.created_at DESC
                        LIMIT 1
                        """, new MapSqlParameterSource()
                        .addValue("scProductId", item.scProductId())
                        .addValue("snapshotStepId", item.snapshotStepId()));
                if (!activeMarks.isEmpty()) {
                    Map<String, Object> m = activeMarks.getFirst();
                    String dcText = m.get("dc_number") != null && !String.valueOf(m.get("dc_number")).isBlank()
                            ? "DC " + m.get("dc_number")
                            : "Waiting for DC";
                    blocked = true;
                    blockReason = "All pieces for this operation are already out / assigned to " + m.get("vendor_name")
                            + " (" + dcText + ", qty " + m.get("quantity") + ").";
                }
            }

            for (RmDcDto dc : liveDcs) {
                for (RmDcLineDto line : dc.items()) {
                    if (!scMatches(rmScRef, scNumber, line)) {
                        continue;
                    }
                    if (!productsMatchExactHmLm(productName, line.productName())) {
                        continue;
                    }
                    boolean dcClosed = "CLOSED".equalsIgnoreCase(dc.status());
                    if (line.requestId() == null || line.requestId().isBlank()) {
                        if (!dcClosed) {
                            unlinked.add(new UnlinkedDcCandidate(
                                    dc.id(),
                                    dc.dcNumber(),
                                    line.dcItemId() != null ? line.dcItemId() : line.lineId(),
                                    dc.vendorId(),
                                    dc.vendorName(),
                                    line.qtySent(),
                                    dc.status(),
                                    line.actualReceivedQty()));
                        }
                    } else if (!dcClosed && !blocked && availableForStep <= 0) {
                        blocked = true;
                        blockReason = "Already out on DC " + dc.dcNumber()
                                + " (" + dc.vendorName() + ", qty " + line.qtySent() + ").";
                    }
                }
            }
            results.add(new AssignmentCheckResult(
                    item.scProductId(),
                    item.snapshotStepId(),
                    blocked,
                    blockReason,
                    unlinked));
        }
        return results;
    }

    /**
     * S2 "Use this DC": creates a Production vendor DC request in RM and immediately links it
     * to an existing unlinked RM Type 1 DC line (strictly outside DB transactions).
     */
    public UseExistingDcResult useExistingDc(UseExistingDcCommand cmd, UUID actorId) {
        if (!isVendorRequestEnabled()) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "VENDOR_REQUEST_ENABLED is off");
        }
        if (actorId == null) {
            throw new ValidationException("actorId is required");
        }
        if (cmd == null || cmd.scId() == null || cmd.scProductId() == null || cmd.snapshotStepId() == null
                || cmd.operationId() == null || cmd.dcItemId() == null || cmd.dcItemId().isBlank()
                || cmd.quantity() < 1) {
            throw new ValidationException("scId, scProductId, snapshotStepId, operationId, dcItemId, and quantity >= 1 are required");
        }
        if (cmd.rmVendorId() == null || cmd.rmVendorId().isBlank()) {
            throw new ValidationException("rmVendorId is required");
        }

        Map<String, Object> meta = txTemplate.execute(status -> {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    SELECT sh.sc_number,
                           sh.rm_sc_ref,
                           COALESCE(pur.po_number, '') AS po_number,
                           pr.name AS product_name,
                           o.name AS operation_name
                    FROM sc_headers sh
                    LEFT JOIN purchase_orders pur ON pur.id = sh.po_id
                    JOIN sc_products sp ON sp.id = :scProductId AND sp.sc_id = sh.id
                    JOIN products pr ON pr.id = sp.product_id
                    JOIN operations o ON o.id = :operationId
                    WHERE sh.id = :scId
                    """, new MapSqlParameterSource()
                    .addValue("scId", cmd.scId())
                    .addValue("scProductId", cmd.scProductId())
                    .addValue("operationId", cmd.operationId()));
            if (rows.isEmpty()) {
                throw new NotFoundException("SC product / operation not found");
            }
            return rows.getFirst();
        });

        String rmScRef = null;
        if (meta.get("rm_sc_ref") != null) {
            String candidate = String.valueOf(meta.get("rm_sc_ref")).trim();
            try {
                UUID.fromString(candidate);
                rmScRef = candidate;
            } catch (IllegalArgumentException ignored) {
            }
        }
        UUID requestId = UUID.randomUUID();
        UUID markId = UUID.randomUUID();
        String qcMode = getCurrentVerificationMode();
        String compatMode = "RM".equals(qcMode) ? "SINGLE" : "DUAL";
        String requestedRmVendorId = cmd.rmVendorId().trim();
        String requestedVendorName = cmd.rmVendorName() != null ? cmd.rmVendorName().trim() : null;

        String productName = String.valueOf(meta.get("product_name"));
        String hmLmTag = extractHmLmTag(productName);
        String setHalf = hmLmTag.isEmpty() ? null : hmLmTag;
        CreateVendorDcRequestPayload payload = new CreateVendorDcRequestPayload(
                requestId,
                requestedRmVendorId,
                rmScRef,
                String.valueOf(meta.get("sc_number")),
                String.valueOf(meta.get("po_number")),
                productName,
                String.valueOf(meta.get("operation_name")),
                BigDecimal.valueOf(cmd.quantity()),
                compatMode,
                null,
                isV2Enabled() ? qcMode : null,
                setHalf);

        // Strictly outside DB transaction
        RemoteCallResult<VendorDcRequestRemoteResponse> createRes = rmPort.createRequest(payload);
        if (!createRes.isOk()) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT,
                    "Failed to create request in RM: " + createRes.message());
        }
        RemoteCallResult<VendorDcRequestRemoteResponse> linkRes = rmPort.linkDcItem(requestId, cmd.dcItemId().trim());
        if (!linkRes.isOk() || linkRes.data() == null) {
            // Best-effort rollback of the orphan pending request in RM
            try {
                rmPort.cancelRequest(requestId);
            } catch (Exception cancelEx) {
                log.warn("Best-effort cancel after failed link-dc-item for request {} failed: {}",
                        requestId, cancelEx.getMessage());
            }
            throw new ConflictException(ErrorCode.ERR_CONFLICT,
                    "Failed to link DC line in RM: " + linkRes.message());
        }
        VendorDcRequestRemoteResponse linked = linkRes.data();

        return txTemplate.execute(status -> {
            List<UUID> availablePoIds = jdbc.query("""
                    SELECT po.id
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id
                    WHERE po.sc_id = :scId
                      AND p.sc_product_id = :scProductId
                      AND po.snapshot_step_id = :snapshotStepId
                      AND po.status IN ('WAITING', 'READY', 'PENDING')
                      AND po.daily_priority_entry_id IS NULL
                      AND po.vendor_mark_id IS NULL
                      AND (po.route_type IS DISTINCT FROM 'VENDOR')
                      AND NOT EXISTS (
                          SELECT 1
                          FROM piece_operations po_existing
                          JOIN vendor_marks vm_ex ON vm_ex.id = po_existing.vendor_mark_id
                          WHERE po_existing.piece_id = po.piece_id
                            AND po_existing.snapshot_step_id = po.snapshot_step_id
                            AND vm_ex.status IN ('WAITING_FOR_DC', 'AT_VENDOR', 'PARTIALLY_RETURNED')
                      )
                    ORDER BY p.serial_no ASC
                    LIMIT :qty
                    FOR UPDATE OF po
                    """, new MapSqlParameterSource()
                    .addValue("scId", cmd.scId())
                    .addValue("scProductId", cmd.scProductId())
                    .addValue("snapshotStepId", cmd.snapshotStepId())
                    .addValue("qty", cmd.quantity()),
                    (rs, i) -> rs.getObject("id", UUID.class));
            if (availablePoIds.size() < cmd.quantity()) {
                throw new ValidationException("Not enough available pieces: requested " + cmd.quantity()
                        + ", available " + availablePoIds.size());
            }

            UUID localVendorId = upsertRmVendor(requestedRmVendorId, cmd.rmVendorCode(), requestedVendorName, true);
            jdbc.update("""
                    INSERT INTO vendor_marks (
                        id, sc_id, sc_product_id, snapshot_step_id, operation_id,
                        vendor_id, quantity, status, created_by,
                        request_id, rm_vendor_id, verification_mode, send_status,
                        pending_qty, requested_rm_vendor_id, requested_vendor_name
                    ) VALUES (
                        :id, :scId, :scProductId, :snapshotStepId, :operationId,
                        :vendorId, :quantity, 'WAITING_FOR_DC', :createdBy,
                        :requestId, :rmVendorId, :verificationMode, 'SENT',
                        :pendingQty, :requestedRmVendorId, :requestedVendorName
                    )
                    """, new MapSqlParameterSource()
                    .addValue("id", markId)
                    .addValue("scId", cmd.scId())
                    .addValue("scProductId", cmd.scProductId())
                    .addValue("snapshotStepId", cmd.snapshotStepId())
                    .addValue("operationId", cmd.operationId())
                    .addValue("vendorId", localVendorId)
                    .addValue("quantity", cmd.quantity())
                    .addValue("createdBy", actorId)
                    .addValue("requestId", requestId)
                    .addValue("rmVendorId", requestedRmVendorId)
                    .addValue("verificationMode", qcMode)
                    .addValue("pendingQty", cmd.quantity())
                    .addValue("requestedRmVendorId", requestedRmVendorId)
                    .addValue("requestedVendorName", requestedVendorName));

            jdbc.update("""
                    UPDATE piece_operations
                    SET route_type = 'VENDOR',
                        routed_by = :routedBy,
                        routed_at = NOW(),
                        vendor_mark_id = :markId,
                        version = version + 1
                    WHERE id IN (:ids)
                    """, new MapSqlParameterSource()
                    .addValue("routedBy", actorId)
                    .addValue("markId", markId)
                    .addValue("ids", availablePoIds));

            applyRemoteStatus(markId, linked);
            if (vendorReturnQcService != null
                    && (vendorReturnQcService.isReturnQcEnabled() || vendorReturnQcService.isV2Enabled())) {
                vendorReturnQcService.processPolledReturnAndDualMatch(markId, linked);
            }

            Map<String, Object> saved = jdbc.queryForMap(
                    "SELECT dc_number, pending_qty, vendor_changed, vendor_change_note FROM vendor_marks WHERE id = :id",
                    new MapSqlParameterSource("id", markId));
            return new UseExistingDcResult(
                    markId,
                    requestId,
                    (String) saved.get("dc_number"),
                    saved.get("pending_qty") != null ? ((Number) saved.get("pending_qty")).intValue() : 0,
                    Boolean.TRUE.equals(saved.get("vendor_changed")),
                    (String) saved.get("vendor_change_note"));
        });
    }

    /**
     * Links an unlinked RM Type 1 DC line to an existing Production vendor mark request.
     */
    public Map<String, Object> linkDcItemToExistingMark(UUID markId, String dcItemId) {
        if (!isVendorRequestEnabled()) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "VENDOR_REQUEST_ENABLED is off");
        }
        if (dcItemId == null || dcItemId.isBlank()) {
            throw new ValidationException("dcItemId is required");
        }
        UUID requestId = txTemplate.execute(status -> {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT request_id, status FROM vendor_marks WHERE id = :id",
                    new MapSqlParameterSource("id", markId));
            if (rows.isEmpty()) {
                throw new NotFoundException("Vendor mark not found");
            }
            if ("CANCELLED".equals(rows.getFirst().get("status"))) {
                throw new ConflictException(ErrorCode.ERR_CONFLICT, "Vendor mark is cancelled");
            }
            UUID rid = (UUID) rows.getFirst().get("request_id");
            if (rid == null) {
                throw new ValidationException("Vendor mark is not an RM vendor DC request");
            }
            return rid;
        });

        RemoteCallResult<VendorDcRequestRemoteResponse> linkRes = rmPort.linkDcItem(requestId, dcItemId.trim());
        if (!linkRes.isOk() || linkRes.data() == null) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT,
                    "Failed to link DC line in RM: " + linkRes.message());
        }
        VendorDcRequestRemoteResponse linked = linkRes.data();
        return txTemplate.execute(status -> {
            applyRemoteStatus(markId, linked);
            if (vendorReturnQcService != null
                    && (vendorReturnQcService.isReturnQcEnabled() || vendorReturnQcService.isV2Enabled())) {
                vendorReturnQcService.processPolledReturnAndDualMatch(markId, linked);
            }
            Map<String, Object> saved = jdbc.queryForMap(
                    "SELECT status, dc_number, pending_qty, vendor_changed, vendor_change_note FROM vendor_marks WHERE id = :id",
                    new MapSqlParameterSource("id", markId));
            return Map.<String, Object>of(
                    "markId", markId,
                    "requestId", requestId,
                    "status", String.valueOf(saved.get("status")),
                    "dcNumber", saved.get("dc_number") != null ? saved.get("dc_number") : "",
                    "pendingQty", saved.get("pending_qty") != null ? ((Number) saved.get("pending_qty")).intValue() : 0,
                    "vendorChanged", Boolean.TRUE.equals(saved.get("vendor_changed")),
                    "vendorChangeNote", saved.get("vendor_change_note") != null ? saved.get("vendor_change_note") : "");
        });
    }

    public record AssignmentCheckInput(
            UUID scProductId,
            UUID snapshotStepId,
            String scNumber,
            String productName) {
    }

    public record UnlinkedDcCandidate(
            String dcId,
            String dcNumber,
            String dcItemId,
            String vendorId,
            String vendorName,
            int quantity,
            String dcStatus,
            int returnedQty) {
    }

    public record AssignmentCheckResult(
            UUID scProductId,
            UUID snapshotStepId,
            boolean blocked,
            String blockReason,
            List<UnlinkedDcCandidate> unlinkedDcs) {
    }

    public record UseExistingDcCommand(
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID operationId,
            int quantity,
            String rmVendorId,
            String rmVendorCode,
            String rmVendorName,
            String dcItemId) {
    }

    public record UseExistingDcResult(
            UUID markId,
            UUID requestId,
            String dcNumber,
            int pendingQty,
            boolean vendorChanged,
            String vendorChangeNote) {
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
                        pending_qty = 0,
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
                          AND po.status IN ('WAITING', 'READY', 'PENDING')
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
                node.hasNonNull("qcMode") ? node.get("qcMode").asString() : null,
                node.hasNonNull("setHalf") ? node.get("setHalf").asString() : null);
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

    private record PollTarget(UUID markId, UUID requestId, String status, String sendStatus, String lastPollError) {
    }
}
