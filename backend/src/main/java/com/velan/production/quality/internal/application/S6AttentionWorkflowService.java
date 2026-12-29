package com.velan.production.quality.internal.application;

import com.velan.production.order.api.ToleranceExcelParsePort;
import com.velan.production.quality.api.AttentionItemResponse;
import com.velan.production.quality.api.DecideAndExecuteRequest;
import com.velan.production.quality.api.DecideQcExceptionCommand;
import com.velan.production.quality.api.DecideQcExceptionResponse;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.ReleaseReplacementCommand;
import com.velan.production.quality.api.ReleaseReplacementResult;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.api.domain.ReturnMode;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.vendor.api.VendorReturnQcBridgePort;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * S6 orchestration service reusing Phase 28-32 disposition and replacement services:
 * - Rich Attention list (OPEN failed QC pieces with operator/QC values & fail description)
 * - One-click bulk Decide & Execute (validates same SC + product + operation)
 * - Marks rm_intake_attention QC_FAILED_PENDING_DISPOSITION rows RESOLVED on execute
 * - A7 RM for Rejection Excel tolerance preview & remade-piece-only release
 */
@Service
public class S6AttentionWorkflowService {

    private final ObjectProvider<JdbcTemplate> jdbcProvider;
    private final QcExceptionService exceptionService;
    private final ExceptionExecutionDispatcherService dispatcher;
    private final ReplacementReleaseService replacementReleaseService;
    private final ToleranceExcelParsePort excelParsePort;
    private final PermissionService permissionService;
    private final Clock clock;
    private final VendorReturnQcBridgePort vendorReturnQcBridgePort;

    @Autowired
    public S6AttentionWorkflowService(
            ObjectProvider<JdbcTemplate> jdbcProvider,
            QcExceptionService exceptionService,
            ExceptionExecutionDispatcherService dispatcher,
            ReplacementReleaseService replacementReleaseService,
            ObjectProvider<ToleranceExcelParsePort> excelParsePortProvider,
            ObjectProvider<PermissionService> permissionServiceProvider,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<VendorReturnQcBridgePort> vendorReturnQcBridgePortProvider) {
        this.jdbcProvider = Objects.requireNonNull(jdbcProvider, "jdbcProvider must not be null");
        this.exceptionService = Objects.requireNonNull(exceptionService, "exceptionService must not be null");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        this.replacementReleaseService = Objects.requireNonNull(
                replacementReleaseService, "replacementReleaseService must not be null");
        this.excelParsePort = excelParsePortProvider != null ? excelParsePortProvider.getIfAvailable() : null;
        this.permissionService = permissionServiceProvider != null ? permissionServiceProvider.getIfAvailable() : null;
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
        this.vendorReturnQcBridgePort = vendorReturnQcBridgePortProvider != null
                ? vendorReturnQcBridgePortProvider.getIfAvailable()
                : null;
    }

    private JdbcTemplate requireJdbc() {
        JdbcTemplate jdbc = jdbcProvider.getIfAvailable();
        if (jdbc == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbc;
    }

    @Transactional(readOnly = true)
    public List<AttentionItemResponse> listAttention(QcExceptionStatus statusFilter, int page, int size) {
        JdbcTemplate jdbc = requireJdbc();
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 200);
        String statusStr = statusFilter != null ? statusFilter.name() : QcExceptionStatus.OPEN.name();

        List<Map<String, Object>> rows = jdbc.queryForList(
                """
                SELECT qe.id AS exception_id,
                       qe.sc_id,
                       sh.sc_number,
                       p.sc_product_id,
                       pr.name AS product_name,
                       po.snapshot_step_id,
                       spts.step_order,
                       spts.operation_id,
                       op.name AS operation_name,
                       qe.piece_id,
                       p.serial_number,
                       qe.piece_operation_id,
                       qe.attempt_no,
                       qe.status,
                       latest_disp.disposition AS current_disposition,
                       COALESCE(NULLIF(qi.notes, ''), qe.reason) AS fail_description,
                       qe.raised_by,
                       u.name AS raised_by_name,
                       qe.raised_at,
                       qe.version
                FROM qc_exceptions qe
                JOIN sc_headers sh ON sh.id = qe.sc_id
                JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN piece_operations po ON po.id = qe.piece_operation_id AND po.piece_id = qe.piece_id
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                JOIN operations op ON op.id = spts.operation_id
                LEFT JOIN users u ON u.id = qe.raised_by
                LEFT JOIN LATERAL (
                    SELECT q.notes FROM qc_inspections q
                    WHERE q.piece_operation_id = qe.piece_operation_id
                    ORDER BY q.inspected_at DESC NULLS LAST, q.id DESC
                    LIMIT 1
                ) qi ON TRUE
                LEFT JOIN LATERAL (
                    SELECT pd.disposition FROM pm_dispositions pd
                    WHERE pd.qc_exception_id = qe.id
                    ORDER BY pd.decided_at DESC, pd.id DESC
                    LIMIT 1
                ) latest_disp ON TRUE
                WHERE qe.status = ?
                ORDER BY qe.raised_at DESC, qe.id DESC
                OFFSET ? LIMIT ?
                """,
                statusStr, safePage * safeSize, safeSize);

        if (rows.isEmpty()) {
            return List.of();
        }

        UUID[] opIds = rows.stream()
                .map(r -> (UUID) r.get("piece_operation_id"))
                .distinct()
                .toArray(UUID[]::new);

        Map<UUID, List<AttentionItemResponse.FailedValueItem>> valuesByOp = loadFailedValues(jdbc, opIds);

        List<AttentionItemResponse> items = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            UUID opId = (UUID) r.get("piece_operation_id");
            String dispStr = (String) r.get("current_disposition");
            PmDispositionType disp = dispStr == null
                    ? null
                    : ("RETURN_TO_EARLIER_OPERATION".equals(dispStr)
                            ? PmDispositionType.RETURN
                            : PmDispositionType.valueOf(dispStr));
            Timestamp raisedTs = (Timestamp) r.get("raised_at");
            items.add(new AttentionItemResponse(
                    (UUID) r.get("exception_id"),
                    (UUID) r.get("sc_id"),
                    (String) r.get("sc_number"),
                    (UUID) r.get("sc_product_id"),
                    (String) r.get("product_name"),
                    (UUID) r.get("snapshot_step_id"),
                    ((Number) r.get("step_order")).intValue(),
                    (UUID) r.get("operation_id"),
                    (String) r.get("operation_name"),
                    (UUID) r.get("piece_id"),
                    (String) r.get("serial_number"),
                    opId,
                    ((Number) r.get("attempt_no")).intValue(),
                    QcExceptionStatus.valueOf((String) r.get("status")),
                    disp,
                    (String) r.get("fail_description"),
                    (UUID) r.get("raised_by"),
                    (String) r.get("raised_by_name"),
                    raisedTs != null ? raisedTs.toInstant() : null,
                    ((Number) r.get("version")).longValue(),
                    valuesByOp.getOrDefault(opId, List.of())));
        }
        return items;
    }

    private static Map<UUID, List<AttentionItemResponse.FailedValueItem>> loadFailedValues(
            JdbcTemplate jdbc, UUID[] opIds) {
        Map<UUID, List<AttentionItemResponse.FailedValueItem>> map = new HashMap<>();
        jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement("""
                            SELECT po.id AS piece_operation_id,
                                   sp.id AS step_parameter_id,
                                   sp.name AS parameter_name,
                                   sp.kind,
                                   sp.data_type,
                                   sp.unit,
                                   COALESCE(mv.judged_min, ov.judged_min, dv.min_value) AS min_value,
                                   COALESCE(mv.judged_max, ov.judged_max, dv.max_value) AS max_value,
                                   COALESCE(mv.judged_target, ov.judged_target, dv.target_value) AS target_value,
                                   ov.val_numeric AS op_num, ov.val_bool AS op_bool, ov.val_text AS op_text,
                                   ov.val_option_label AS op_opt, ov.result AS op_result,
                                   mv.val_numeric AS qc_num, mv.val_bool AS qc_bool, mv.val_text AS qc_text,
                                   mv.val_option_label AS qc_opt, mv.result AS qc_result
                            FROM piece_operations po
                            JOIN sc_product_step_parameters sp ON sp.snapshot_step_id = po.snapshot_step_id
                            LEFT JOIN sc_product_dynamic_values dv
                              ON dv.snapshot_step_id = sp.snapshot_step_id AND dv.step_parameter_id = sp.id
                            LEFT JOIN operator_values ov
                              ON ov.piece_operation_id = po.id AND ov.step_parameter_id = sp.id AND ov.status = 'SUBMITTED'
                            LEFT JOIN measurement_values mv
                              ON mv.piece_operation_id = po.id AND mv.step_parameter_id = sp.id AND mv.status = 'SUBMITTED'
                            WHERE po.id = ANY(?)
                              AND (ov.id IS NOT NULL OR mv.id IS NOT NULL)
                            ORDER BY po.id ASC, sp.param_order ASC, sp.id ASC
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", opIds));
                    return ps;
                },
                rs -> {
                    UUID opId = rs.getObject("piece_operation_id", UUID.class);
                    map.computeIfAbsent(opId, k -> new ArrayList<>())
                            .add(new AttentionItemResponse.FailedValueItem(
                                    rs.getObject("step_parameter_id", UUID.class),
                                    rs.getString("parameter_name"),
                                    rs.getString("kind"),
                                    rs.getString("data_type"),
                                    rs.getString("unit"),
                                    rs.getBigDecimal("min_value"),
                                    rs.getBigDecimal("max_value"),
                                    rs.getBigDecimal("target_value"),
                                    formatVal(rs.getBigDecimal("op_num"), rs.getObject("op_bool", Boolean.class),
                                            rs.getString("op_text"), rs.getString("op_opt")),
                                    formatVal(rs.getBigDecimal("qc_num"), rs.getObject("qc_bool", Boolean.class),
                                            rs.getString("qc_text"), rs.getString("qc_opt")),
                                    rs.getString("op_result"),
                                    rs.getString("qc_result")));
                });
        return map;
    }

    private static String formatVal(BigDecimal num, Boolean boolVal, String text, String opt) {
        if (num != null) return num.stripTrailingZeros().toPlainString();
        if (boolVal != null) return boolVal ? "Yes" : "No";
        if (opt != null && !opt.isBlank()) return opt;
        if (text != null && !text.isBlank()) return text;
        return null;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getAttentionOptions(UUID scProductId, UUID snapshotStepId) {
        JdbcTemplate jdbc = requireJdbc();
        Integer failedOrder = null;
        if (scProductId != null && snapshotStepId != null) {
            List<Integer> ords = jdbc.queryForList(
                    "SELECT step_order FROM sc_product_template_steps WHERE id = ? AND sc_product_id = ?",
                    Integer.class, snapshotStepId, scProductId);
            if (!ords.isEmpty()) {
                failedOrder = ords.get(0);
            }
        }
        List<Map<String, Object>> earlierOps = List.of();
        if (scProductId != null && failedOrder != null) {
            earlierOps = jdbc.queryForList(
                    """
                    SELECT spts.id AS snapshot_step_id,
                           spts.step_order,
                           op.id AS operation_id,
                           op.code AS operation_code,
                           op.name AS operation_name,
                           op.kind AS operation_kind
                    FROM sc_product_template_steps spts
                    JOIN operations op ON op.id = spts.operation_id
                    WHERE spts.sc_product_id = ?
                      AND spts.node_type IN ('OPERATION', 'QC')
                      AND spts.is_extra_process = FALSE
                      AND spts.scoped_piece_id IS NULL
                      AND spts.step_order < ?
                      AND op.kind IN ('IN_HOUSE', 'QC')
                    ORDER BY spts.step_order ASC
                    """,
                    scProductId, failedOrder);
        }
        List<Map<String, Object>> extraOps = jdbc.queryForList(
                """
                SELECT id AS operation_id,
                       code AS operation_code,
                       name AS operation_name,
                       kind AS operation_kind
                FROM operations
                WHERE active = TRUE
                  AND kind IN ('IN_HOUSE', 'QC')
                ORDER BY name ASC
                """);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("earlierOperations", earlierOps);
        res.put("extraOperations", extraOps);
        return res;
    }

    @Transactional
    public Map<String, Object> decideAndExecuteBulk(
            DecideAndExecuteRequest request,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has("QC_DISPOSITION_DECIDE")) {
            throw new AccessDeniedException("Missing permission: QC_DISPOSITION_DECIDE");
        }
        String trimmedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (trimmedKey.isEmpty()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
        String trimmedReason = request.reason() == null ? "" : request.reason().trim();
        if (request.action() == PmDispositionType.CONTINUE && trimmedReason.isEmpty()) {
            throw new ValidationException("Reason is required for Accept as is");
        }
        if (request.action() == PmDispositionType.EXTRA_PROCESS) {
            if (request.extraOperationId() == null) {
                throw new ValidationException("Please select an extra operation");
            }
            ExtraProcessExecutionService.validateCustomToleranceRows(request.customToleranceRows());
        }
        if (request.action() == PmDispositionType.RETURN) {
            if (request.targetSnapshotStepId() == null) {
                throw new ValidationException("Please select an earlier operation to return to");
            }
            if (request.returnMode() == null) {
                throw new ValidationException("Please select a return mode (a, b, or c)");
            }
        }

        JdbcTemplate jdbc = requireJdbc();
        UUID[] exIds = request.exceptions().stream()
                .map(r -> r.exceptionId())
                .distinct()
                .toArray(UUID[]::new);
        if (exIds.length != request.exceptions().size()) {
            throw new ValidationException("Duplicate exceptionId in selection");
        }

        // Verify all selected pieces belong to the same SC + product + operation, and are still OPEN
        List<Map<String, Object>> ctxRows = jdbc.queryForList(
                """
                SELECT qe.id, qe.sc_id, qe.piece_id, qe.piece_operation_id, qe.status, qe.version, p.sc_product_id, po.snapshot_step_id
                FROM qc_exceptions qe
                JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                JOIN piece_operations po ON po.id = qe.piece_operation_id AND po.sc_id = qe.sc_id
                WHERE qe.id = ANY(?)
                """,
                (Object) exIds);
        if (ctxRows.size() != exIds.length) {
            throw new NotFoundException("One or more Attention items were not found");
        }
        Map<UUID, Map<String, Object>> ctxByExId = new HashMap<>();
        UUID sharedSc = null;
        UUID sharedProd = null;
        UUID sharedStep = null;
        for (Map<String, Object> r : ctxRows) {
            UUID id = (UUID) r.get("id");
            ctxByExId.put(id, r);
            String st = (String) r.get("status");
            if (!"OPEN".equals(st)) {
                throw new ConflictException("Item " + id + " was already decided (status: " + st + ")");
            }
            UUID sc = (UUID) r.get("sc_id");
            UUID prod = (UUID) r.get("sc_product_id");
            UUID step = (UUID) r.get("snapshot_step_id");
            if (sharedSc == null) {
                sharedSc = sc;
                sharedProd = prod;
                sharedStep = step;
            } else if (!Objects.equals(sharedSc, sc) || !Objects.equals(sharedProd, prod) || !Objects.equals(sharedStep, step)) {
                throw new ValidationException("All selected pieces must belong to the same SC, product, and operation");
            }
        }

        // 1. Decide each exception (bumps version by 1)
        List<ExceptionExecutionCommand> execCommands = new ArrayList<>(request.exceptions().size());
        ExecutionType execType = switch (request.action()) {
            case CONTINUE -> ExecutionType.CONTINUE;
            case EXTRA_PROCESS -> ExecutionType.EXTRA_PROCESS;
            case RETURN -> ExecutionType.RETURN;
            case REJECT_AND_RESTART -> ExecutionType.REJECT_AND_RESTART;
            case ACCEPT_AS_IS -> throw new ValidationException(
                    "Unsupported action: ACCEPT_AS_IS. Use CONTINUE, EXTRA_PROCESS, RETURN, or REJECT_AND_RESTART.");
        };

        for (DecideAndExecuteRequest.ExceptionRef ref : request.exceptions()) {
            DecideQcExceptionResponse decided = exceptionService.decide(
                    new DecideQcExceptionCommand(
                            ref.exceptionId(),
                            request.action(),
                            trimmedReason,
                            ref.expectedVersion()),
                    trimmedKey + ":D:" + ref.exceptionId(),
                    actor);
            execCommands.add(new ExceptionExecutionCommand(
                    decided.exceptionId(),
                    execType,
                    request.action() == PmDispositionType.RETURN ? request.targetSnapshotStepId() : null,
                    request.action() == PmDispositionType.EXTRA_PROCESS ? request.extraOperationId() : null,
                    request.action() == PmDispositionType.EXTRA_PROCESS && !trimmedReason.isEmpty() ? trimmedReason : null,
                    decided.version(),
                    List.of(),
                    request.action() == PmDispositionType.EXTRA_PROCESS ? request.customToleranceRows() : List.of(),
                    request.action() == PmDispositionType.RETURN ? request.returnMode() : null));
        }

        // 2. Execute all in one bulk call
        List<ExceptionExecutionResult> results = dispatcher.executeBulk(execCommands, trimmedKey + ":E", actor);

        // 2b. S4: notify vendor integration for held PRODUCTION-mode QC failures
        Instant dispNow = Instant.now(clock);
        if (vendorReturnQcBridgePort != null) {
            for (DecideAndExecuteRequest.ExceptionRef ref : request.exceptions()) {
                Map<String, Object> ctx = ctxByExId.get(ref.exceptionId());
                if (ctx != null) {
                    vendorReturnQcBridgePort.onPmDispositionExecuted(
                            (UUID) ctx.get("piece_operation_id"),
                            (UUID) ctx.get("piece_id"),
                            request.action().name(),
                            trimmedReason.isEmpty() ? null : trimmedReason,
                            actor.userId(),
                            dispNow);
                }
            }
        }

        // 3. Mark matching rm_intake_attention QC_FAILED_PENDING_DISPOSITION items RESOLVED
        Timestamp nowTs = Timestamp.from(Instant.now(clock));
        String[] exIdStrings = request.exceptions().stream()
                .map(r -> r.exceptionId().toString())
                .toArray(String[]::new);
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    UPDATE rm_intake_attention
                    SET status = 'RESOLVED',
                        resolved_by = ?,
                        resolved_at = ?,
                        resolution_note = ?
                    WHERE reason_code = 'QC_FAILED_PENDING_DISPOSITION'
                      AND status = 'OPEN'
                      AND (detail_json->>'exceptionId') = ANY(?)
                    """);
            ps.setObject(1, actor.userId());
            ps.setTimestamp(2, nowTs);
            ps.setString(3, trimmedReason.isEmpty() ? "Resolved via " + request.action().name() : trimmedReason);
            ps.setArray(4, con.createArrayOf("varchar", exIdStrings));
            return ps;
        });

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("action", request.action().name());
        response.put("processedCount", results.size());
        response.put("results", results);
        return response;
    }

    // ---- A7: RM for Rejection tolerance Excel preview & remade-piece-only release ----

    @Transactional(readOnly = true)
    public Map<String, Object> previewReplacementTolerance(byte[] fileBytes, String filename, List<UUID> pieceIds) {
        if (excelParsePort == null) {
            throw new IllegalStateException("ToleranceExcelParsePort is not available");
        }
        if (pieceIds == null || pieceIds.isEmpty()) {
            throw new ValidationException("Select at least one replacement piece");
        }
        ToleranceExcelParsePort.ParsedSheet sheet = excelParsePort.parse(fileBytes, filename);
        if (!sheet.fileValid()) {
            throw new ValidationException(
                    sheet.fileErrorMessage() != null ? sheet.fileErrorMessage() : "Invalid Excel file");
        }

        JdbcTemplate jdbc = requireJdbc();
        List<Map<String, Object>> stepParams = loadPieceStepParams(jdbc, pieceIds.get(0));
        Map<String, Map<String, Object>> paramByOpAndName = new HashMap<>();
        for (Map<String, Object> sp : stepParams) {
            String key = normKey((String) sp.get("operation_code")) + "::" + normKey((String) sp.get("parameter_name"));
            paramByOpAndName.putIfAbsent(key, sp);
        }

        List<Map<String, Object>> previewRows = new ArrayList<>();
        int errorCount = 0;
        Map<String, Integer> validUploadCountByOpCode = new HashMap<>();
        for (ToleranceExcelParsePort.ParsedRow row : sheet.rows()) {
            List<String> errs = new ArrayList<>(row.errors());
            String key = normKey(row.operationCode()) + "::" + normKey(row.parameterName());
            Map<String, Object> match = paramByOpAndName.get(key);
            if (match == null) {
                errs.add("No matching dynamic parameter '" + row.parameterName() + "' on operation '" + row.operationCode() + "'");
            }
            if (row.minValue() == null || row.maxValue() == null || row.targetValue() == null) {
                errs.add("Min, Max, and Target are all required");
            } else if (row.minValue().compareTo(row.targetValue()) > 0 || row.targetValue().compareTo(row.maxValue()) > 0) {
                errs.add("Must satisfy Min <= Target <= Max");
            }
            if (!errs.isEmpty()) {
                errorCount++;
            } else {
                validUploadCountByOpCode.merge(normKey(row.operationCode()), 1, (a, b) -> a + b);
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rowNumber", row.rowNumber());
            item.put("productCode", row.productCode());
            item.put("operationCode", row.operationCode());
            item.put("parameterName", row.parameterName());
            item.put("minValue", row.minValue());
            item.put("maxValue", row.maxValue());
            item.put("targetValue", row.targetValue());
            item.put("matched", match != null);
            item.put("errors", errs);
            previewRows.add(item);
        }

        // Warn which routing operations on the replacement piece will have no tolerance fields after applying the sheet
        List<Map<String, Object>> opCoverage = jdbc.queryForList(
                """
                SELECT spts.step_order,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       COUNT(dv.id) FILTER (WHERE dv.target_value IS NOT NULL) AS existing_tolerance_count
                FROM piece_operations po
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id
                JOIN operations op ON op.id = spts.operation_id
                LEFT JOIN sc_product_step_parameters sp
                  ON sp.snapshot_step_id = po.snapshot_step_id AND sp.kind = 'DYNAMIC'
                LEFT JOIN sc_product_dynamic_values dv
                  ON dv.snapshot_step_id = po.snapshot_step_id AND dv.step_parameter_id = sp.id
                WHERE po.piece_id = ?
                  AND po.status = 'PENDING'
                  AND op.kind IN ('IN_HOUSE', 'QC')
                GROUP BY spts.step_order, op.code, op.name
                ORDER BY spts.step_order ASC
                """,
                pieceIds.get(0));
        List<Map<String, Object>> operationsWithoutTolerance = new ArrayList<>();
        for (Map<String, Object> opRow : opCoverage) {
            String opCode = (String) opRow.get("operation_code");
            long existingCount = ((Number) opRow.get("existing_tolerance_count")).longValue();
            int uploadedCount = validUploadCountByOpCode.getOrDefault(normKey(opCode), 0);
            if (existingCount == 0 && uploadedCount == 0) {
                Map<String, Object> warn = new LinkedHashMap<>();
                warn.put("stepOrder", opRow.get("step_order"));
                warn.put("operationCode", opCode);
                warn.put("operationName", opRow.get("operation_name"));
                operationsWithoutTolerance.add(warn);
            }
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("valid", errorCount == 0 && !previewRows.isEmpty());
        res.put("rowCount", previewRows.size());
        res.put("errorCount", errorCount);
        res.put("rows", previewRows);
        res.put("operationsWithoutTolerance", operationsWithoutTolerance);
        return res;
    }

    @Transactional
    public Map<String, Object> releaseWithTolerance(
            List<UUID> pieceIds,
            String mode,
            String note,
            byte[] fileBytes,
            String filename,
            String idempotencyKey,
            AuthenticatedUser actor) {
        if (pieceIds == null || pieceIds.isEmpty()) {
            throw new ValidationException("Select at least one replacement piece");
        }
        String normalizedMode = mode == null ? "SAME" : mode.trim().toUpperCase(Locale.ROOT);
        if (!"SAME".equals(normalizedMode) && !"UPLOAD_NEW".equals(normalizedMode)) {
            throw new ValidationException("mode must be SAME or UPLOAD_NEW");
        }
        if (permissionService != null && !permissionService.has("REPLACEMENT_PIECE_RELEASE")) {
            throw new AccessDeniedException("Missing permission: REPLACEMENT_PIECE_RELEASE");
        }

        List<UUID> uniquePieceIds = new ArrayList<>(new LinkedHashSet<>(pieceIds));
        if ("UPLOAD_NEW".equals(normalizedMode)) {
            if (fileBytes == null || fileBytes.length == 0) {
                throw new ValidationException("Excel file (.xlsx) is required when choosing 'upload new tolerance sheet'");
            }
            applyNewToleranceSheetToReplacementPieces(uniquePieceIds, fileBytes, filename, actor.userId());
        }

        String releaseNote = (note != null && !note.isBlank())
                ? note.trim()
                : ("UPLOAD_NEW".equals(normalizedMode)
                        ? "RM received with new tolerance sheet"
                        : "RM received with same tolerance sheet");
        List<ReleaseReplacementResult> released = replacementReleaseService.releaseBulk(
                new ReleaseReplacementCommand(uniquePieceIds, releaseNote),
                idempotencyKey,
                actor);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("mode", normalizedMode);
        res.put("releasedCount", released.size());
        res.put("releasedPieces", released);
        return res;
    }

    private void applyNewToleranceSheetToReplacementPieces(
            List<UUID> replacementPieceIds, byte[] fileBytes, String filename, UUID actorId) {
        if (excelParsePort == null) {
            throw new IllegalStateException("ToleranceExcelParsePort is not available");
        }
        ToleranceExcelParsePort.ParsedSheet sheet = excelParsePort.parse(fileBytes, filename);
        if (!sheet.fileValid()) {
            throw new ValidationException(
                    sheet.fileErrorMessage() != null ? sheet.fileErrorMessage() : "Invalid Excel file");
        }
        if (sheet.rows().isEmpty()) {
            throw new ValidationException("Uploaded tolerance sheet contains no data rows");
        }

        JdbcTemplate jdbc = requireJdbc();
        Instant now = Instant.now(clock);
        Timestamp nowTs = Timestamp.from(now);

        for (UUID pieceId : replacementPieceIds) {
            List<Map<String, Object>> pieceMeta = jdbc.queryForList(
                    "SELECT sc_id, sc_product_id, status, is_replacement FROM pieces WHERE id = ? FOR UPDATE",
                    pieceId);
            if (pieceMeta.isEmpty()) {
                throw new NotFoundException("Replacement piece not found: " + pieceId);
            }
            Map<String, Object> pm = pieceMeta.get(0);
            if (!Boolean.TRUE.equals(pm.get("is_replacement")) || !"AWAITING_REPLACEMENT_RELEASE".equals(pm.get("status"))) {
                throw new ConflictException("Piece " + pieceId + " is not awaiting RM release");
            }
            UUID scId = (UUID) pm.get("sc_id");
            UUID scProductId = (UUID) pm.get("sc_product_id");

            List<Map<String, Object>> stepParams = loadPieceStepParams(jdbc, pieceId);
            Map<String, List<Map<String, Object>>> byOpCode = new HashMap<>();
            Map<String, Map<String, Object>> paramByOpAndName = new HashMap<>();
            for (Map<String, Object> sp : stepParams) {
                String opCode = normKey((String) sp.get("operation_code"));
                byOpCode.computeIfAbsent(opCode, k -> new ArrayList<>()).add(sp);
                paramByOpAndName.putIfAbsent(opCode + "::" + normKey((String) sp.get("parameter_name")), sp);
            }

            // Collect overrides grouped by snapshot_step_id
            Map<UUID, Map<UUID, ToleranceExcelParsePort.ParsedRow>> overridesByStepAndParam = new LinkedHashMap<>();
            for (ToleranceExcelParsePort.ParsedRow row : sheet.rows()) {
                if (!row.valid()) {
                    throw new ValidationException("Row " + row.rowNumber() + ": " + String.join("; ", row.errors()));
                }
                if (row.minValue() == null || row.maxValue() == null || row.targetValue() == null
                        || row.minValue().compareTo(row.targetValue()) > 0
                        || row.targetValue().compareTo(row.maxValue()) > 0) {
                    throw new ValidationException(
                            "Row " + row.rowNumber() + " (" + row.parameterName() + "): must satisfy Min <= Target <= Max");
                }
                String key = normKey(row.operationCode()) + "::" + normKey(row.parameterName());
                Map<String, Object> match = paramByOpAndName.get(key);
                if (match == null) {
                    throw new ValidationException(
                            "Row " + row.rowNumber() + ": no dynamic parameter '" + row.parameterName()
                                    + "' found on operation '" + row.operationCode() + "'");
                }
                UUID stepId = (UUID) match.get("snapshot_step_id");
                UUID paramId = (UUID) match.get("step_parameter_id");
                overridesByStepAndParam
                        .computeIfAbsent(stepId, k -> new HashMap<>())
                        .put(paramId, row);
            }

            // Clone ONLY affected template steps as piece-scoped steps for this remade piece
            for (Map.Entry<UUID, Map<UUID, ToleranceExcelParsePort.ParsedRow>> entry : overridesByStepAndParam.entrySet()) {
                UUID origStepId = entry.getKey();
                Map<UUID, ToleranceExcelParsePort.ParsedRow> overrides = entry.getValue();
                UUID newStepId = UUID.randomUUID();

                jdbc.update(
                        """
                        INSERT INTO sc_product_template_steps (
                            id, sc_id, sc_product_id, source_template_id, step_order,
                            node_type, operation_id, is_extra_process, scoped_piece_id
                        )
                        SELECT ?, sc_id, sc_product_id, source_template_id, step_order,
                               node_type, operation_id, FALSE, ?
                        FROM sc_product_template_steps
                        WHERE id = ?
                        """,
                        newStepId, pieceId, origStepId);

                List<Map<String, Object>> paramsToCopy = jdbc.queryForList(
                        """
                        SELECT sp.id AS orig_param_id, sp.source_parameter_id, sp.code, sp.name, sp.kind,
                               sp.data_type, sp.unit, sp.options_json::text AS options_json,
                               sp.expected_numeric, sp.expected_bool, sp.expected_option_code,
                               sp.expected_option_label, sp.param_order, sp.is_optional,
                               dv.min_value, dv.max_value, dv.target_value
                        FROM sc_product_step_parameters sp
                        LEFT JOIN sc_product_dynamic_values dv
                          ON dv.snapshot_step_id = sp.snapshot_step_id AND dv.step_parameter_id = sp.id
                        WHERE sp.snapshot_step_id = ?
                        ORDER BY sp.param_order ASC
                        """,
                        origStepId);

                for (Map<String, Object> sp : paramsToCopy) {
                    UUID origParamId = (UUID) sp.get("orig_param_id");
                    UUID newParamId = UUID.randomUUID();
                    jdbc.update(
                            """
                            INSERT INTO sc_product_step_parameters (
                                id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id,
                                code, name, kind, data_type, unit, options_json,
                                expected_numeric, expected_bool, expected_option_code, expected_option_label,
                                param_order, is_optional
                            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?)
                            """,
                            newParamId, scId, scProductId, newStepId, sp.get("source_parameter_id"),
                            sp.get("code"), sp.get("name"), sp.get("kind"), sp.get("data_type"),
                            sp.get("unit"), sp.get("options_json"), sp.get("expected_numeric"),
                            sp.get("expected_bool"), sp.get("expected_option_code"),
                            sp.get("expected_option_label"), sp.get("param_order"),
                            Boolean.TRUE.equals(sp.get("is_optional")));

                    if ("DYNAMIC".equals(sp.get("kind"))) {
                        ToleranceExcelParsePort.ParsedRow ov = overrides.get(origParamId);
                        BigDecimal minV = ov != null ? ov.minValue() : (BigDecimal) sp.get("min_value");
                        BigDecimal maxV = ov != null ? ov.maxValue() : (BigDecimal) sp.get("max_value");
                        BigDecimal tgtV = ov != null ? ov.targetValue() : (BigDecimal) sp.get("target_value");
                        if (tgtV != null) {
                            jdbc.update(
                                    """
                                    INSERT INTO sc_product_dynamic_values (
                                        id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id,
                                        min_value, max_value, target_value, updated_by, updated_at
                                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                                    """,
                                    UUID.randomUUID(), scId, scProductId, newStepId, newParamId,
                                    minV, maxV, tgtV, actorId, nowTs);
                        }
                    }
                }

                // Re-point this replacement piece's PENDING piece_operation to the piece-scoped step
                jdbc.update(
                        """
                        UPDATE piece_operations
                        SET snapshot_step_id = ?, version = version + 1
                        WHERE piece_id = ? AND snapshot_step_id = ? AND status = 'PENDING'
                        """,
                        newStepId, pieceId, origStepId);
            }
        }
    }

    private static List<Map<String, Object>> loadPieceStepParams(JdbcTemplate jdbc, UUID pieceId) {
        return jdbc.queryForList(
                """
                SELECT po.snapshot_step_id,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       sp.id AS step_parameter_id,
                       sp.name AS parameter_name,
                       sp.kind
                FROM piece_operations po
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id
                JOIN operations op ON op.id = spts.operation_id
                JOIN sc_product_step_parameters sp ON sp.snapshot_step_id = po.snapshot_step_id
                WHERE po.piece_id = ?
                  AND po.status = 'PENDING'
                  AND sp.kind = 'DYNAMIC'
                ORDER BY spts.step_order ASC, sp.param_order ASC
                """,
                pieceId);
    }

    private static String normKey(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
