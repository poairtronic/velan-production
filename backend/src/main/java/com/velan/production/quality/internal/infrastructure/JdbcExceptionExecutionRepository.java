package com.velan.production.quality.internal.infrastructure;

import com.velan.production.order.api.ReplacementSerialFormatter;
import com.velan.production.quality.api.AwaitingAssignmentItemResponse;
import com.velan.production.quality.api.AwaitingReplacementReleaseItemResponse;
import com.velan.production.quality.api.CustomToleranceRowInput;
import com.velan.production.quality.api.DynamicLimitInput;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.AwaitingAssignmentReasonCode;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.api.domain.ReturnMode;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.persistence.StepParameterCopySupport;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcExceptionExecutionRepository implements ExceptionExecutionRepository {

    private final ObjectProvider<JdbcTemplate> jdbcProvider;

    @Autowired
    public JdbcExceptionExecutionRepository(ObjectProvider<JdbcTemplate> jdbcProvider) {
        this.jdbcProvider = Objects.requireNonNull(jdbcProvider, "jdbcProvider must not be null");
    }

    private JdbcTemplate requireJdbc() {
        JdbcTemplate jdbc = jdbcProvider.getIfAvailable();
        if (jdbc == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbc;
    }

    @Override
    @SuppressWarnings("deprecation")
    public ExceptionExecutionResult executeExtraProcess(
            ExceptionExecutionCommand command,
            UUID actorId,
            Instant executedAt) {
        JdbcTemplate jdbc = requireJdbc();

        // 1. Load exception + failed step + piece context
        Map<String, Object> ctx = jdbc.queryForMap(
                """
                SELECT qe.id, qe.sc_id, qe.piece_id, qe.piece_operation_id, qe.version,
                       p.sc_product_id, p.status AS piece_status,
                       spts.step_order AS failed_step_order
                FROM qc_exceptions qe
                JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                JOIN piece_operations po ON po.id = qe.piece_operation_id AND po.sc_id = qe.sc_id
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                WHERE qe.id = ?
                """,
                command.exceptionId());

        String pieceStatus = (String) ctx.get("piece_status");
        if (!"ON_HOLD_QC_FAILED".equals(pieceStatus)) {
            throw new ConflictException("Piece must be ON_HOLD_QC_FAILED, was " + pieceStatus);
        }

        UUID scId = (UUID) ctx.get("sc_id");
        UUID pieceId = (UUID) ctx.get("piece_id");
        UUID scProductId = (UUID) ctx.get("sc_product_id");
        int failedStepOrder = ((Number) ctx.get("failed_step_order")).intValue();
        long currentVersion = ((Number) ctx.get("version")).longValue();

        UUID extraStepId = UUID.randomUUID();
        UUID createdPieceOpId = UUID.randomUUID();

        // 2. Insert piece-scoped extra step (same step_order as failed step, is_extra_process = TRUE)
        jdbc.update(
                """
                INSERT INTO sc_product_template_steps (
                    id, sc_id, sc_product_id, source_template_id, step_order,
                    node_type, operation_id, is_extra_process, scoped_piece_id, source_exception_id
                ) VALUES (?, ?, ?, NULL, ?, 'OPERATION', ?, TRUE, ?, ?)
                """,
                extraStepId,
                scId,
                scProductId,
                failedStepOrder,
                command.extraOperationId(),
                pieceId,
                command.exceptionId());

        // 3. Batch-insert sc_product_step_parameters and sc_product_dynamic_values for the extra operation
        List<Map<String, Object>> opParams = jdbc.queryForList(
                """
                SELECT p.id AS source_parameter_id, p.code, p.name, p.kind, p.data_type, p.unit,
                       (SELECT jsonb_agg(jsonb_build_object('code', po.code, 'label', po.label, 'position', po.position) ORDER BY po.position ASC)::text
                        FROM parameter_options po
                        WHERE po.parameter_id = p.id AND po.active = TRUE) AS options_json,
                       p.expected_numeric, p.expected_bool,
                       exp_opt.code AS expected_option_code, exp_opt.label AS expected_option_label,
                       op.position AS param_order,
                       p.is_optional
                FROM operation_parameters op
                JOIN parameters p ON p.id = op.parameter_id
                LEFT JOIN parameter_options exp_opt ON exp_opt.id = p.expected_option_id
                WHERE op.operation_id = ?
                ORDER BY op.position ASC
                """,
                command.extraOperationId());

        Map<UUID, DynamicLimitInput> limitsByParam = new HashMap<>();
        for (DynamicLimitInput l : command.dynamicLimits()) {
            limitsByParam.put(l.parameterId(), l);
        }

        List<UUID> stepParamIds = new ArrayList<>(opParams.size());
        for (int i = 0; i < opParams.size(); i++) {
            stepParamIds.add(UUID.randomUUID());
        }

        if (!opParams.isEmpty()) {
            jdbc.batchUpdate(
                    """
                    INSERT INTO sc_product_step_parameters (
                        id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id,
                        code, name, kind, data_type, unit, options_json,
                        expected_numeric, expected_bool, expected_option_code, expected_option_label,
                        param_order, is_optional
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?)
                    """,
                    opParams,
                    opParams.size(),
                    (ps, row) -> {
                        int idx = opParams.indexOf(row);
                        ps.setObject(1, stepParamIds.get(idx));
                        ps.setObject(2, scId);
                        ps.setObject(3, scProductId);
                        ps.setObject(4, extraStepId);
                        ps.setObject(5, row.get("source_parameter_id"));
                        ps.setString(6, (String) row.get("code"));
                        ps.setString(7, (String) row.get("name"));
                        ps.setString(8, (String) row.get("kind"));
                        ps.setString(9, (String) row.get("data_type"));
                        ps.setObject(10, row.get("unit"));
                        ps.setObject(11, row.get("options_json"));
                        ps.setObject(12, row.get("expected_numeric"));
                        ps.setObject(13, row.get("expected_bool"));
                        ps.setObject(14, row.get("expected_option_code"));
                        ps.setObject(15, row.get("expected_option_label"));
                        ps.setInt(16, ((Number) row.get("param_order")).intValue());
                        ps.setBoolean(17, Boolean.TRUE.equals(row.get("is_optional")));
                    });

            List<Object[]> dynamicRows = new ArrayList<>();
            for (int i = 0; i < opParams.size(); i++) {
                UUID sourceParamId = (UUID) opParams.get(i).get("source_parameter_id");
                DynamicLimitInput lim = limitsByParam.get(sourceParamId);
                if (lim != null) {
                    dynamicRows.add(new Object[]{
                            UUID.randomUUID(), scId, scProductId, extraStepId, stepParamIds.get(i),
                            lim.minValue(), lim.maxValue(), lim.targetValue(), actorId, Timestamp.from(executedAt)
                    });
                }
            }
            if (!dynamicRows.isEmpty()) {
                jdbc.batchUpdate(
                        """
                        INSERT INTO sc_product_dynamic_values (
                            id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id,
                            min_value, max_value, target_value, updated_by, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        dynamicRows);
            }
        }

        // 4. Insert READY piece_operations row for this piece only
        jdbc.update(
                """
                INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status)
                VALUES (?, ?, ?, ?, 1, 'READY')
                """,
                createdPieceOpId,
                scId,
                pieceId,
                extraStepId);

        // 5. Transition piece ON_HOLD_QC_FAILED -> IN_PRODUCTION_EXTRA_PROCESS
        jdbc.update(
                """
                UPDATE pieces
                SET status = 'IN_PRODUCTION_EXTRA_PROCESS', version = version + 1, updated_at = ?
                WHERE id = ? AND status = 'ON_HOLD_QC_FAILED'
                """,
                Timestamp.from(executedAt),
                pieceId);

        // 6. Transition qc_exceptions DECIDED -> EXECUTED
        int updated = jdbc.update(
                """
                UPDATE qc_exceptions
                SET status = 'EXECUTED',
                    executed_at = ?,
                    executed_by = ?,
                    extra_step_id = ?,
                    version = version + 1
                WHERE id = ? AND status = 'DECIDED' AND version = ?
                """,
                Timestamp.from(executedAt),
                actorId,
                extraStepId,
                command.exceptionId(),
                currentVersion);
        if (updated != 1) {
            throw new ConflictException("Concurrent modification on QC exception " + command.exceptionId());
        }

        // 7. Insert piece_events
        jdbc.update(
                """
                INSERT INTO piece_events (
                    id, sc_id, piece_id, piece_operation_id, event_type,
                    from_status, to_status, actor_id, occurred_at, note
                ) VALUES (?, ?, ?, ?, 'EXTRA_PROCESS_STARTED', 'ON_HOLD_QC_FAILED', 'IN_PRODUCTION_EXTRA_PROCESS', ?, ?, ?)
                """,
                UUID.randomUUID(),
                scId,
                pieceId,
                createdPieceOpId,
                actorId,
                Timestamp.from(executedAt),
                command.instructions());

        return new ExceptionExecutionResult(
                command.exceptionId(),
                pieceId,
                ExecutionType.EXTRA_PROCESS,
                QcExceptionStatus.EXECUTED,
                null,
                extraStepId,
                createdPieceOpId,
                actorId,
                executedAt,
                currentVersion + 1);
    }

    @Override
    public ExceptionExecutionResult executeReturn(
            ExceptionExecutionCommand command,
            UUID actorId,
            Instant executedAt) {
        return executeBulk(List.of(command), actorId, executedAt).get(0);
    }

    @Override
    public List<ExceptionExecutionResult> executeExtraProcessBulk(
            List<ExceptionExecutionCommand> commands,
            UUID actorId,
            Instant executedAt) {
        JdbcTemplate jdbc = requireJdbc();
        UUID[] exIds = commands.stream().map(cmd -> Objects.requireNonNull(cmd).exceptionId()).toArray(UUID[]::new);
        UUID extraOperationId = commands.get(0).extraOperationId();
        String instructions = commands.get(0).instructions();
        Timestamp executedTs = Timestamp.from(executedAt);

        // 1. Lock sc_products in ascending id order
        jdbc.queryForList(
                """
                SELECT sp.id
                FROM sc_products sp
                WHERE sp.id IN (
                    SELECT DISTINCT p.sc_product_id
                    FROM qc_exceptions qe
                    JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                    WHERE qe.id = ANY(?)
                )
                ORDER BY sp.id ASC
                FOR UPDATE
                """,
                UUID.class,
                (Object) exIds);

        // 2. Lock sc_headers in ascending id order
        jdbc.queryForList(
                """
                SELECT sh.id
                FROM sc_headers sh
                WHERE sh.id IN (SELECT DISTINCT qe.sc_id FROM qc_exceptions qe WHERE qe.id = ANY(?))
                ORDER BY sh.id ASC
                FOR UPDATE
                """,
                UUID.class,
                (Object) exIds);

        // 3. Load and lock qc_exceptions + pieces + failed step + disposition
        List<Map<String, Object>> rows = jdbc.queryForList(
                """
                SELECT qe.id AS ex_id, qe.sc_id, qe.piece_id, qe.status AS ex_status, qe.version,
                       p.sc_product_id, p.status AS piece_status,
                       spts.step_order AS failed_step_order,
                       (SELECT pd.disposition FROM pm_dispositions pd
                        WHERE pd.qc_exception_id = qe.id ORDER BY pd.decided_at DESC LIMIT 1) AS disposition
                FROM qc_exceptions qe
                JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                JOIN piece_operations po ON po.id = qe.piece_operation_id AND po.sc_id = qe.sc_id
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                WHERE qe.id = ANY(?)
                ORDER BY p.sc_product_id ASC, qe.id ASC
                FOR UPDATE OF qe, p
                """,
                (Object) exIds);
        if (rows.size() != commands.size()) {
            throw new ConflictException("One or more QC exceptions were not found");
        }

        Map<UUID, Long> expectedVersions = new HashMap<>();
        for (ExceptionExecutionCommand cmd : commands) {
            if (cmd.expectedVersion() != null) {
                expectedVersions.put(cmd.exceptionId(), cmd.expectedVersion());
            }
        }

        record PlannedExtra(
                UUID exId,
                UUID scId,
                UUID scProductId,
                UUID pieceId,
                int failedStepOrder,
                UUID extraStepId,
                UUID createdPieceOpId,
                long newExVersion) {
        }

        List<PlannedExtra> planned = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            UUID exId = (UUID) r.get("ex_id");
            if (!"DECIDED".equals(r.get("ex_status"))) {
                throw new ConflictException("QC exception " + exId + " must be DECIDED");
            }
            if (!"EXTRA_PROCESS".equals(r.get("disposition"))) {
                throw new ConflictException("QC exception " + exId + " disposition must be EXTRA_PROCESS");
            }
            if (!"ON_HOLD_QC_FAILED".equals(r.get("piece_status"))) {
                throw new ConflictException("Piece for exception " + exId + " must be ON_HOLD_QC_FAILED");
            }
            long ver = ((Number) r.get("version")).longValue();
            if (expectedVersions.containsKey(exId) && !expectedVersions.get(exId).equals(ver)) {
                throw new ConflictException("Version mismatch for QC exception " + exId);
            }
            planned.add(new PlannedExtra(
                    exId,
                    (UUID) r.get("sc_id"),
                    (UUID) r.get("sc_product_id"),
                    (UUID) r.get("piece_id"),
                    ((Number) r.get("failed_step_order")).intValue(),
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    ver + 1));
        }

        // 4. Load master operation parameters once
        List<CustomToleranceRowInput> customRows = commands.get(0).customToleranceRows();
        boolean useCustomRows = customRows != null && !customRows.isEmpty();
        List<Map<String, Object>> opParams = jdbc.queryForList(
                useCustomRows
                        ? """
                          SELECT p.id AS source_parameter_id, p.code, p.name, p.kind, p.data_type, p.unit,
                                 (SELECT jsonb_agg(jsonb_build_object('code', po.code, 'label', po.label, 'position', po.position) ORDER BY po.position ASC)::text
                                  FROM parameter_options po
                                  WHERE po.parameter_id = p.id AND po.active = TRUE) AS options_json,
                                 p.expected_numeric, p.expected_bool,
                                 exp_opt.code AS expected_option_code, exp_opt.label AS expected_option_label,
                                 op.position AS param_order,
                                 p.is_optional
                          FROM operation_parameters op
                          JOIN parameters p ON p.id = op.parameter_id
                          LEFT JOIN parameter_options exp_opt ON exp_opt.id = p.expected_option_id
                          WHERE op.operation_id = ?
                            AND p.kind = 'STATIC'
                          ORDER BY op.position ASC
                          """
                        : """
                          SELECT p.id AS source_parameter_id, p.code, p.name, p.kind, p.data_type, p.unit,
                                 (SELECT jsonb_agg(jsonb_build_object('code', po.code, 'label', po.label, 'position', po.position) ORDER BY po.position ASC)::text
                                  FROM parameter_options po
                                  WHERE po.parameter_id = p.id AND po.active = TRUE) AS options_json,
                                 p.expected_numeric, p.expected_bool,
                                 exp_opt.code AS expected_option_code, exp_opt.label AS expected_option_label,
                                 op.position AS param_order,
                                 p.is_optional
                          FROM operation_parameters op
                          JOIN parameters p ON p.id = op.parameter_id
                          LEFT JOIN parameter_options exp_opt ON exp_opt.id = p.expected_option_id
                          WHERE op.operation_id = ?
                          ORDER BY op.position ASC
                          """,
                extraOperationId);

        // 5. Multi-row INSERT piece-scoped extra steps
        StringBuilder stepsSql = new StringBuilder(
                "INSERT INTO sc_product_template_steps "
                        + "(id, sc_id, sc_product_id, source_template_id, step_order, "
                        + "node_type, operation_id, is_extra_process, scoped_piece_id, source_exception_id) VALUES ");
        Object[] cleanStepArgs = new Object[planned.size() * 7];
        for (int i = 0; i < planned.size(); i++) {
            if (i > 0) {
                stepsSql.append(", ");
            }
            stepsSql.append("(?, ?, ?, NULL, ?, 'OPERATION', ?, TRUE, ?, ?)");
            PlannedExtra p = planned.get(i);
            int base = i * 7;
            cleanStepArgs[base] = p.extraStepId();
            cleanStepArgs[base + 1] = p.scId();
            cleanStepArgs[base + 2] = p.scProductId();
            cleanStepArgs[base + 3] = p.failedStepOrder();
            cleanStepArgs[base + 4] = extraOperationId;
            cleanStepArgs[base + 5] = p.pieceId();
            cleanStepArgs[base + 6] = p.exId();
        }
        jdbc.update(stepsSql.toString(), cleanStepArgs);

        // 6. Set-based INSERT sc_product_step_parameters and sc_product_dynamic_values (shared helper)
        UUID[] extraStepIds = planned.stream().map(p -> p.extraStepId()).toArray(UUID[]::new);
        UUID[] extraScIds = planned.stream().map(p -> p.scId()).toArray(UUID[]::new);
        UUID[] extraProdIds = planned.stream().map(p -> p.scProductId()).toArray(UUID[]::new);
        List<StepParameterCopySupport.DynamicLimitSpec> dynLimits = useCustomRows
                ? List.of()
                : commands.get(0).dynamicLimits().stream()
                        .map(l -> new StepParameterCopySupport.DynamicLimitSpec(
                                l.parameterId(), l.minValue(), l.maxValue(), l.targetValue()))
                        .toList();
        StepParameterCopySupport.copyStepParametersAndDynamicValues(
                jdbc, opParams, extraStepIds, extraScIds, extraProdIds, dynLimits, actorId, executedAt);

        if (useCustomRows && customRows != null) {
            int baseOrder = opParams.stream()
                    .mapToInt(r -> ((Number) r.get("param_order")).intValue())
                    .max().orElse(0);
            for (PlannedExtra p : planned) {
                for (int i = 0; i < customRows.size(); i++) {
                    CustomToleranceRowInput row = customRows.get(i);
                    UUID stepParamId = UUID.randomUUID();
                    String code = "EXTRA_" + (i + 1);
                    jdbc.update(
                            """
                            INSERT INTO sc_product_step_parameters (
                                id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id,
                                code, name, kind, data_type, unit, options_json,
                                expected_numeric, expected_bool, expected_option_code, expected_option_label,
                                param_order, is_optional
                            ) VALUES (?, ?, ?, ?, NULL, ?, ?, 'DYNAMIC', 'NUMERIC', NULL, NULL, NULL, NULL, NULL, NULL, ?, FALSE)
                            """,
                            stepParamId, p.scId(), p.scProductId(), p.extraStepId(),
                            code, row.parameterName().trim(), baseOrder + i + 1);
                    jdbc.update(
                            """
                            INSERT INTO sc_product_dynamic_values (
                                id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id,
                                min_value, max_value, target_value, updated_by, updated_at
                            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                            UUID.randomUUID(), p.scId(), p.scProductId(), p.extraStepId(), stepParamId,
                            row.minValue(), row.maxValue(), row.targetValue(), actorId, executedTs);
                }
            }
        }

        // 7. Multi-row INSERT WAITING piece_operations (immediately visible in Waiting Hall)
        StringBuilder opsSql = new StringBuilder(
                "INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES ");
        Object[] opArgs = new Object[planned.size() * 4];
        for (int i = 0; i < planned.size(); i++) {
            if (i > 0) {
                opsSql.append(", ");
            }
            opsSql.append("(?, ?, ?, ?, 1, 'WAITING')");
            PlannedExtra p = planned.get(i);
            int base = i * 4;
            opArgs[base] = p.createdPieceOpId();
            opArgs[base + 1] = p.scId();
            opArgs[base + 2] = p.pieceId();
            opArgs[base + 3] = p.extraStepId();
        }
        jdbc.update(opsSql.toString(), opArgs);

        // 8. Transition pieces ON_HOLD_QC_FAILED -> IN_PRODUCTION_EXTRA_PROCESS
        jdbc.update(
                """
                UPDATE pieces p
                SET status = 'IN_PRODUCTION_EXTRA_PROCESS', version = p.version + 1, updated_at = ?
                FROM qc_exceptions qe
                WHERE qe.id = ANY(?) AND p.id = qe.piece_id AND p.sc_id = qe.sc_id AND p.status = 'ON_HOLD_QC_FAILED'
                """,
                executedTs,
                (Object) exIds);

        // 9. Transition qc_exceptions DECIDED -> EXECUTED with extra_step_id
        UUID[] plannedExIds = planned.stream().map(p -> p.exId()).toArray(UUID[]::new);
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE qc_exceptions qe
                    SET status = 'EXECUTED',
                        executed_at = ?,
                        executed_by = ?,
                        extra_step_id = m.extra_step_id,
                        version = qe.version + 1
                    FROM unnest(?::uuid[], ?::uuid[]) AS m(ex_id, extra_step_id)
                    WHERE qe.id = m.ex_id AND qe.status = 'DECIDED'
                    """);
            ps.setTimestamp(1, executedTs);
            ps.setObject(2, actorId);
            ps.setArray(3, con.createArrayOf("uuid", plannedExIds));
            ps.setArray(4, con.createArrayOf("uuid", extraStepIds));
            return ps;
        });

        // 10. Set-based INSERT piece_events
        UUID[] createdOpIds = planned.stream().map(p -> p.createdPieceOpId()).toArray(UUID[]::new);
        UUID[] pieceIds = planned.stream().map(p -> p.pieceId()).toArray(UUID[]::new);
        UUID[] scIds = planned.stream().map(p -> p.scId()).toArray(UUID[]::new);
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO piece_events (
                        id, sc_id, piece_id, piece_operation_id, event_type,
                        from_status, to_status, actor_id, occurred_at, note
                    )
                    SELECT gen_random_uuid(), e.sc_id, e.piece_id, e.op_id,
                           'EXTRA_PROCESS_STARTED', 'ON_HOLD_QC_FAILED', 'IN_PRODUCTION_EXTRA_PROCESS', ?, ?, ?
                    FROM unnest(?::uuid[], ?::uuid[], ?::uuid[]) AS e(sc_id, piece_id, op_id)
                    """);
            ps.setObject(1, actorId);
            ps.setTimestamp(2, executedTs);
            ps.setString(3, instructions);
            ps.setArray(4, con.createArrayOf("uuid", scIds));
            ps.setArray(5, con.createArrayOf("uuid", pieceIds));
            ps.setArray(6, con.createArrayOf("uuid", createdOpIds));
            return ps;
        });

        return planned.stream()
                .map(p -> new ExceptionExecutionResult(
                        p.exId(),
                        p.pieceId(),
                        ExecutionType.EXTRA_PROCESS,
                        QcExceptionStatus.EXECUTED,
                        null,
                        p.extraStepId(),
                        p.createdPieceOpId(),
                        null,
                        actorId,
                        executedAt,
                        p.newExVersion()))
                .toList();
    }

    @Override
    public PageQuery.PageResult<AwaitingAssignmentItemResponse> findAwaitingAssignment(
            UUID scId,
            UUID scProductId,
            AwaitingAssignmentReasonCode reasonCode,
            int page,
            int size) {
        JdbcTemplate jdbc = requireJdbc();
        String baseFrom = """
                FROM qc_exceptions qe
                JOIN LATERAL (
                    SELECT pd.disposition
                    FROM pm_dispositions pd
                    WHERE pd.qc_exception_id = qe.id
                    ORDER BY pd.decided_at DESC
                    LIMIT 1
                ) pd ON pd.disposition IN ('EXTRA_PROCESS', 'RETURN_TO_EARLIER_OPERATION')
                JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                JOIN sc_headers sh ON sh.id = qe.sc_id
                JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN piece_operations po
                  ON po.piece_id = qe.piece_id
                 AND po.sc_id = qe.sc_id
                 AND po.status = 'READY'
                 AND (
                     (pd.disposition = 'EXTRA_PROCESS' AND po.snapshot_step_id = qe.extra_step_id)
                     OR (pd.disposition = 'RETURN_TO_EARLIER_OPERATION' AND po.snapshot_step_id = qe.target_snapshot_step_id)
                 )
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                JOIN operations op ON op.id = spts.operation_id
                WHERE qe.status = 'EXECUTED'
                  AND NOT EXISTS (
                      SELECT 1 FROM daily_priority_entries d
                      WHERE d.sc_product_id = p.sc_product_id
                        AND d.snapshot_step_id = po.snapshot_step_id
                        AND d.status = 'ACTIVE'
                  )
                """;
        StringBuilder filters = new StringBuilder();
        List<Object> params = new ArrayList<>();
        if (scId != null) {
            filters.append(" AND qe.sc_id = ?");
            params.add(scId);
        }
        if (scProductId != null) {
            filters.append(" AND p.sc_product_id = ?");
            params.add(scProductId);
        }
        if (reasonCode != null) {
            String disp = reasonCode == AwaitingAssignmentReasonCode.EXTRA_PROCESS_AWAITING_ASSIGNMENT
                    ? "EXTRA_PROCESS"
                    : "RETURN_TO_EARLIER_OPERATION";
            filters.append(" AND pd.disposition = ?");
            params.add(disp);
        }

        Long totalObj = jdbc.queryForObject("SELECT COUNT(*) " + baseFrom + filters, Long.class, params.toArray());
        long total = totalObj == null ? 0L : totalObj;
        int totalPages = total == 0 ? 0 : (int) ((total + size - 1) / size);
        if (total == 0) {
            return new PageQuery.PageResult<>(List.of(), page, size, 0L, 0);
        }

        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(size);
        pageParams.add((long) page * size);
        List<AwaitingAssignmentItemResponse> items = jdbc.query(
                """
                SELECT qe.id AS exception_id,
                       qe.sc_id,
                       sh.sc_number,
                       p.sc_product_id,
                       pr.name AS product_name,
                       p.id AS piece_id,
                       p.serial_number,
                       po.id AS piece_operation_id,
                       po.snapshot_step_id,
                       op.name AS operation_name,
                       pd.disposition AS execute_type,
                       qe.executed_at,
                       qe.executed_by
                """ + baseFrom + filters + " ORDER BY qe.executed_at ASC, po.id ASC LIMIT ? OFFSET ?",
                (rs, rn) -> {
                    String disp = rs.getString("execute_type");
                    ExecutionType execType = "RETURN_TO_EARLIER_OPERATION".equals(disp)
                            ? ExecutionType.RETURN
                            : ExecutionType.valueOf(disp);
                    AwaitingAssignmentReasonCode rc = execType == ExecutionType.EXTRA_PROCESS
                            ? AwaitingAssignmentReasonCode.EXTRA_PROCESS_AWAITING_ASSIGNMENT
                            : AwaitingAssignmentReasonCode.RETURN_AWAITING_ASSIGNMENT;
                    Timestamp execAt = rs.getTimestamp("executed_at");
                    return new AwaitingAssignmentItemResponse(
                            rs.getObject("exception_id", UUID.class),
                            rs.getObject("sc_id", UUID.class),
                            rs.getString("sc_number"),
                            rs.getObject("sc_product_id", UUID.class),
                            rs.getString("product_name"),
                            rs.getObject("piece_id", UUID.class),
                            rs.getString("serial_number"),
                            rs.getObject("piece_operation_id", UUID.class),
                            rs.getObject("snapshot_step_id", UUID.class),
                            rs.getString("operation_name"),
                            execType,
                            rc,
                            execAt == null ? null : execAt.toInstant(),
                            rs.getObject("executed_by", UUID.class));
                },
                pageParams.toArray());

        return new PageQuery.PageResult<>(items, page, size, total, totalPages);
    }

    @Override
    public PageQuery.PageResult<AwaitingReplacementReleaseItemResponse> findAwaitingReplacementRelease(
            UUID scId,
            UUID scProductId,
            int page,
            int size) {
        JdbcTemplate jdbc = requireJdbc();
        String baseFrom = """
                FROM pieces rep
                JOIN piece_replacement_lineage prl
                  ON prl.replacement_piece_id = rep.id AND prl.sc_id = rep.sc_id
                JOIN pieces rej
                  ON rej.id = prl.original_piece_id AND rej.sc_id = prl.sc_id
                JOIN qc_exceptions qe
                  ON qe.id = prl.qc_exception_id AND qe.sc_id = prl.sc_id
                JOIN sc_headers sh ON sh.id = rep.sc_id
                LEFT JOIN purchase_orders pur ON pur.id = sh.po_id
                JOIN sc_products sp ON sp.id = rep.sc_product_id AND sp.sc_id = rep.sc_id
                JOIN products pr ON pr.id = sp.product_id
                WHERE rep.status = 'AWAITING_REPLACEMENT_RELEASE'
                  AND qe.status = 'EXECUTED'
                """;
        StringBuilder filters = new StringBuilder();
        List<Object> params = new ArrayList<>();
        if (scId != null) {
            filters.append(" AND rep.sc_id = ?");
            params.add(scId);
        }
        if (scProductId != null) {
            filters.append(" AND rep.sc_product_id = ?");
            params.add(scProductId);
        }

        Long totalObj = jdbc.queryForObject("SELECT COUNT(*) " + baseFrom + filters, Long.class, params.toArray());
        long total = totalObj == null ? 0L : totalObj;
        int totalPages = total == 0 ? 0 : (int) ((total + size - 1) / size);
        if (total == 0) {
            return new PageQuery.PageResult<>(List.of(), page, size, 0L, 0);
        }

        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(size);
        pageParams.add((long) page * size);
        List<AwaitingReplacementReleaseItemResponse> items = jdbc.query(
                """
                SELECT qe.id AS exception_id,
                       rep.sc_id,
                       sh.sc_number,
                       COALESCE(pur.po_number, '') AS po_number,
                       rep.sc_product_id,
                       pr.name AS product_name,
                       rej.id AS rejected_piece_id,
                       rej.serial_number AS rejected_serial_number,
                       rep.id AS replacement_piece_id,
                       rep.serial_number AS replacement_serial_number,
                       prl.lineage_depth,
                       qe.executed_at,
                       qe.executed_by
                """ + baseFrom + filters + " ORDER BY qe.executed_at ASC, rep.id ASC LIMIT ? OFFSET ?",
                (rs, rn) -> {
                    Timestamp execAt = rs.getTimestamp("executed_at");
                    return new AwaitingReplacementReleaseItemResponse(
                            rs.getObject("exception_id", UUID.class),
                            rs.getObject("sc_id", UUID.class),
                            rs.getString("sc_number"),
                            rs.getString("po_number"),
                            rs.getObject("sc_product_id", UUID.class),
                            rs.getString("product_name"),
                            rs.getObject("rejected_piece_id", UUID.class),
                            rs.getString("rejected_serial_number"),
                            rs.getObject("replacement_piece_id", UUID.class),
                            rs.getString("replacement_serial_number"),
                            rs.getInt("lineage_depth"),
                            execAt == null ? null : execAt.toInstant(),
                            rs.getObject("executed_by", UUID.class));
                },
                pageParams.toArray());

        return new PageQuery.PageResult<>(items, page, size, total, totalPages);
    }

    @Override
    public List<ExceptionExecutionResult> executeBulk(
            List<ExceptionExecutionCommand> commands,
            UUID actorId,
            Instant executedAt) {
        JdbcTemplate jdbc = requireJdbc();
        UUID[] exIds = commands.stream().map(cmd -> Objects.requireNonNull(cmd).exceptionId()).toArray(UUID[]::new);
        UUID targetStepId = commands.get(0).targetSnapshotStepId();
        ReturnMode returnMode = commands.get(0).returnMode() != null
                ? commands.get(0).returnMode()
                : ReturnMode.RANGE;

        // 1. Load exceptions + pieces + failed steps
        List<Map<String, Object>> rows = jdbc.queryForList(
                """
                SELECT qe.id AS ex_id, qe.sc_id, qe.piece_id, qe.status AS ex_status, qe.version,
                       p.sc_product_id, p.status AS piece_status,
                       spts.step_order AS failed_step_order,
                       (SELECT pd.disposition FROM pm_dispositions pd
                        WHERE pd.qc_exception_id = qe.id ORDER BY pd.decided_at DESC LIMIT 1) AS disposition
                FROM qc_exceptions qe
                JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                JOIN piece_operations po ON po.id = qe.piece_operation_id AND po.sc_id = qe.sc_id
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                WHERE qe.id = ANY(?)
                """,
                (Object) exIds);
        if (rows.size() != commands.size()) {
            throw new ConflictException("One or more QC exceptions were not found");
        }

        UUID sharedProductId = null;
        int minFailedOrder = Integer.MAX_VALUE;
        int maxFailedOrder = Integer.MIN_VALUE;
        Map<UUID, Long> expectedVersions = new HashMap<>();
        for (ExceptionExecutionCommand cmd : commands) {
            if (cmd.expectedVersion() != null) {
                expectedVersions.put(cmd.exceptionId(), cmd.expectedVersion());
            }
        }

        for (Map<String, Object> r : rows) {
            UUID exId = (UUID) r.get("ex_id");
            if (!"DECIDED".equals(r.get("ex_status"))) {
                throw new ConflictException("QC exception " + exId + " must be DECIDED");
            }
            if (!"RETURN_TO_EARLIER_OPERATION".equals(r.get("disposition"))) {
                throw new ConflictException("QC exception " + exId + " disposition must be RETURN_TO_EARLIER_OPERATION");
            }
            if (!"ON_HOLD_QC_FAILED".equals(r.get("piece_status"))) {
                throw new ConflictException("Piece for exception " + exId + " must be ON_HOLD_QC_FAILED");
            }
            long ver = ((Number) r.get("version")).longValue();
            if (expectedVersions.containsKey(exId) && !expectedVersions.get(exId).equals(ver)) {
                throw new ConflictException("Version mismatch for QC exception " + exId);
            }
            UUID prodId = (UUID) r.get("sc_product_id");
            if (sharedProductId == null) {
                sharedProductId = prodId;
            } else if (!sharedProductId.equals(prodId)) {
                throw new ConflictException("All exceptions in a bulk RETURN must belong to the same product");
            }
            int fo = ((Number) r.get("failed_step_order")).intValue();
            minFailedOrder = Math.min(minFailedOrder, fo);
            maxFailedOrder = Math.max(maxFailedOrder, fo);
        }

        // 2. Validate target step
        Map<String, Object> target = jdbc.queryForMap(
                """
                SELECT spts.sc_product_id, spts.step_order, o.kind
                FROM sc_product_template_steps spts
                JOIN operations o ON o.id = spts.operation_id
                WHERE spts.id = ? AND spts.scoped_piece_id IS NULL
                """,
                targetStepId);
        if (!Objects.requireNonNull(sharedProductId).equals(target.get("sc_product_id"))) {
            throw new ConflictException("Target step does not belong to the product routing");
        }
        int targetOrder = ((Number) target.get("step_order")).intValue();
        String targetKind = (String) target.get("kind");
        if (!"IN_HOUSE".equals(targetKind) && !"QC".equals(targetKind) && !"VENDOR".equals(targetKind)) {
            throw new ConflictException("Target step must be IN_HOUSE, QC, or VENDOR kind");
        }
        if (targetOrder > minFailedOrder) {
            throw new ConflictException("Target step cannot be after the failed step");
        }
        if ((returnMode == ReturnMode.SINGLE_SKIP || returnMode == ReturnMode.SINGLE_PLUS_FAILED)
                && targetOrder >= minFailedOrder) {
            throw new ConflictException(
                    "Target step must be earlier than the failed step for return mode " + returnMode);
        }

        // 3. All 3 return variants (RANGE, SINGLE_SKIP, SINGLE_PLUS_FAILED) now support VENDOR targets
        // and RANGE rewinds that include VENDOR steps (BUG-06).

        // 4. Supersede old piece_operations (kept as history) & insert attempt_no + 1 as WAITING / PENDING
        // Never touch already PASSED intermediate operations in SINGLE_SKIP (b) or SINGLE_PLUS_FAILED (c)!
        if (returnMode == ReturnMode.SINGLE_SKIP) {
            jdbc.update(
                    """
                    WITH target_ops AS (
                        SELECT po.id, po.sc_id, po.piece_id, po.snapshot_step_id, po.attempt_no
                        FROM piece_operations po
                        JOIN qc_exceptions qe ON qe.piece_id = po.piece_id AND qe.sc_id = po.sc_id
                        WHERE qe.id = ANY(?)
                          AND po.status <> 'SUPERSEDED'
                          AND po.snapshot_step_id = ?
                    ),
                    superseded AS (
                        UPDATE piece_operations po
                        SET status = 'SUPERSEDED', version = po.version + 1
                        FROM target_ops t
                        WHERE po.id = t.id
                        RETURNING t.sc_id, t.piece_id, t.snapshot_step_id, t.attempt_no
                    )
                    INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status)
                    SELECT gen_random_uuid(), s.sc_id, s.piece_id, s.snapshot_step_id, s.attempt_no + 1, 'WAITING'
                    FROM superseded s
                    """,
                    (Object) exIds,
                    targetStepId);
        } else if (returnMode == ReturnMode.SINGLE_PLUS_FAILED) {
            jdbc.update(
                    """
                    WITH target_ops AS (
                        SELECT po.id, po.sc_id, po.piece_id, po.snapshot_step_id, po.attempt_no
                        FROM piece_operations po
                        JOIN qc_exceptions qe ON qe.piece_id = po.piece_id AND qe.sc_id = po.sc_id
                        JOIN piece_operations failed_po ON failed_po.id = qe.piece_operation_id AND failed_po.sc_id = qe.sc_id
                        WHERE qe.id = ANY(?)
                          AND po.status <> 'SUPERSEDED'
                          AND (po.snapshot_step_id = ? OR po.snapshot_step_id = failed_po.snapshot_step_id)
                    ),
                    superseded AS (
                        UPDATE piece_operations po
                        SET status = 'SUPERSEDED', version = po.version + 1
                        FROM target_ops t
                        WHERE po.id = t.id
                        RETURNING t.sc_id, t.piece_id, t.snapshot_step_id, t.attempt_no
                    )
                    INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status)
                    SELECT gen_random_uuid(), s.sc_id, s.piece_id, s.snapshot_step_id, s.attempt_no + 1,
                           CASE WHEN s.snapshot_step_id = ? THEN 'WAITING' ELSE 'PENDING' END
                    FROM superseded s
                    """,
                    (Object) exIds,
                    targetStepId,
                    targetStepId);
        } else {
            jdbc.update(
                    """
                    WITH target_ops AS (
                        SELECT po.id, po.sc_id, po.piece_id, po.snapshot_step_id, po.attempt_no,
                               spts.step_order
                        FROM piece_operations po
                        JOIN qc_exceptions qe ON qe.piece_id = po.piece_id AND qe.sc_id = po.sc_id
                        JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                        WHERE qe.id = ANY(?)
                          AND po.status <> 'SUPERSEDED'
                          AND spts.is_extra_process = FALSE
                          AND spts.step_order BETWEEN ? AND ?
                    ),
                    superseded AS (
                        UPDATE piece_operations po
                        SET status = 'SUPERSEDED', version = po.version + 1
                        FROM target_ops t
                        WHERE po.id = t.id
                        RETURNING t.sc_id, t.piece_id, t.snapshot_step_id, t.attempt_no
                    )
                    INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status)
                    SELECT gen_random_uuid(), s.sc_id, s.piece_id, s.snapshot_step_id, s.attempt_no + 1,
                           CASE WHEN s.snapshot_step_id = ? THEN 'WAITING' ELSE 'PENDING' END
                    FROM superseded s
                    """,
                    (Object) exIds,
                    targetOrder,
                    maxFailedOrder,
                    targetStepId);
        }

        // 5. Transition pieces -> IN_PRODUCTION_REWORK
        jdbc.update(
                """
                UPDATE pieces p
                SET status = 'IN_PRODUCTION_REWORK', version = p.version + 1, updated_at = ?
                FROM qc_exceptions qe
                WHERE qe.id = ANY(?) AND p.id = qe.piece_id AND p.status = 'ON_HOLD_QC_FAILED'
                """,
                Timestamp.from(executedAt),
                (Object) exIds);

        // 6. Transition qc_exceptions -> EXECUTED (store return_mode)
        jdbc.update(
                """
                UPDATE qc_exceptions
                SET status = 'EXECUTED',
                    executed_at = ?,
                    executed_by = ?,
                    target_snapshot_step_id = ?,
                    return_mode = ?,
                    version = version + 1
                WHERE id = ANY(?) AND status = 'DECIDED'
                """,
                Timestamp.from(executedAt),
                actorId,
                targetStepId,
                returnMode.name(),
                (Object) exIds);

        // 7. Insert piece_events
        jdbc.update(
                """
                INSERT INTO piece_events (
                    id, sc_id, piece_id, piece_operation_id, event_type,
                    from_status, to_status, actor_id, occurred_at, note
                )
                SELECT gen_random_uuid(), qe.sc_id, qe.piece_id, qe.piece_operation_id,
                       'RETURN_TO_OPERATION_EXECUTED', 'ON_HOLD_QC_FAILED', 'IN_PRODUCTION_REWORK', ?, ?, NULL
                FROM qc_exceptions qe
                WHERE qe.id = ANY(?)
                """,
                actorId,
                Timestamp.from(executedAt),
                (Object) exIds);

        return rows.stream()
                .map(r -> new ExceptionExecutionResult(
                        (UUID) r.get("ex_id"),
                        (UUID) r.get("piece_id"),
                        ExecutionType.RETURN,
                        QcExceptionStatus.EXECUTED,
                        targetStepId,
                        null,
                        null,
                        actorId,
                        executedAt,
                        ((Number) r.get("version")).longValue() + 1))
                .toList();
    }

    @Override
    public int resolveExtraProcessOnQcPass(
            List<UUID> extraPieceOperationIds,
            UUID actorId,
            Instant occurredAt) {
        if (extraPieceOperationIds == null || extraPieceOperationIds.isEmpty()) {
            return 0;
        }
        JdbcTemplate jdbc = requireJdbc();
        UUID[] opIds = extraPieceOperationIds.toArray(UUID[]::new);

        // Walk the full chain of executed/resolved extra-process exceptions back to the original failed step
        // (handles chains of 2, 3+ extra ops, in-house and vendor) so every earlier failed op resolves to
        // RESOLVED_BY_EXTRA and the next main step (e.g. FQC) can open.
        jdbc.update(
                """
                WITH RECURSIVE extra_chain AS (
                    SELECT qe.piece_id,
                           qe.piece_operation_id AS failed_po_id,
                           1 AS depth
                    FROM qc_exceptions qe
                    JOIN piece_operations extra_po
                      ON extra_po.snapshot_step_id = qe.extra_step_id
                     AND extra_po.piece_id = qe.piece_id
                    WHERE extra_po.id = ANY(?)
                      AND qe.status = 'EXECUTED'
                      AND qe.extra_step_id IS NOT NULL
                    UNION
                    SELECT parent_qe.piece_id,
                           parent_qe.piece_operation_id AS failed_po_id,
                           ec.depth + 1
                    FROM extra_chain ec
                    JOIN piece_operations prev_po
                      ON prev_po.id = ec.failed_po_id
                     AND prev_po.piece_id = ec.piece_id
                    JOIN qc_exceptions parent_qe
                      ON parent_qe.extra_step_id = prev_po.snapshot_step_id
                     AND parent_qe.piece_id = prev_po.piece_id
                    WHERE parent_qe.status IN ('EXECUTED', 'RESOLVED')
                      AND parent_qe.extra_step_id IS NOT NULL
                      AND ec.depth < 25
                )
                UPDATE piece_operations failed_po
                SET status = 'RESOLVED_BY_EXTRA', version = failed_po.version + 1
                FROM (SELECT DISTINCT failed_po_id FROM extra_chain) ec
                WHERE failed_po.id = ec.failed_po_id
                  AND failed_po.status = 'FAILED'
                """,
                (Object) opIds);

        int resolved = jdbc.update(
                """
                UPDATE qc_exceptions qe
                SET status = 'RESOLVED', version = qe.version + 1
                FROM piece_operations extra_po
                WHERE extra_po.id = ANY(?)
                  AND qe.extra_step_id = extra_po.snapshot_step_id
                  AND qe.piece_id = extra_po.piece_id
                  AND qe.status = 'EXECUTED'
                """,
                (Object) opIds);

        jdbc.update(
                """
                INSERT INTO piece_events (
                    id, sc_id, piece_id, piece_operation_id, event_type,
                    from_status, to_status, actor_id, occurred_at, note
                )
                SELECT gen_random_uuid(), extra_po.sc_id, extra_po.piece_id, extra_po.id,
                       'EXTRA_PROCESS_RESOLVED', 'IN_PRODUCTION_EXTRA_PROCESS', 'IN_PRODUCTION', ?, ?, NULL
                FROM piece_operations extra_po
                WHERE extra_po.id = ANY(?)
                """,
                actorId,
                Timestamp.from(occurredAt),
                (Object) opIds);

        return resolved;
    }

    @Override
    public int resolveExecutedExtraExceptionsOnQcFail(
            List<UUID> extraPieceOperationIds,
            UUID actorId,
            Instant occurredAt) {
        if (extraPieceOperationIds == null || extraPieceOperationIds.isEmpty()) {
            return 0;
        }
        JdbcTemplate jdbc = requireJdbc();
        UUID[] opIds = extraPieceOperationIds.toArray(UUID[]::new);
        return jdbc.update(
                """
                UPDATE qc_exceptions qe
                SET status = 'RESOLVED', version = qe.version + 1
                FROM piece_operations extra_po
                WHERE extra_po.id = ANY(?)
                  AND qe.extra_step_id = extra_po.snapshot_step_id
                  AND qe.piece_id = extra_po.piece_id
                  AND qe.status = 'EXECUTED'
                """,
                (Object) opIds);
    }

    @Override
    public Set<UUID> resolveReturnOnQcPass(
            List<UUID> passedPieceOperationIds,
            UUID actorId,
            Instant occurredAt) {
        if (passedPieceOperationIds == null || passedPieceOperationIds.isEmpty()) {
            return Set.of();
        }
        JdbcTemplate jdbc = requireJdbc();
        UUID[] opIds = passedPieceOperationIds.toArray(UUID[]::new);
        // A4 mode b (SINGLE_SKIP): when target passes QC, mark the failed op RESOLVED_BY_RETURN (keep failed values!) and resolve exception.
        List<UUID> singleSkipPieceIds = jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    WITH resolved_skip AS (
                        UPDATE qc_exceptions qe
                        SET status = 'RESOLVED', version = qe.version + 1
                        FROM piece_operations passed_po
                        WHERE passed_po.id = ANY(?)
                          AND qe.piece_id = passed_po.piece_id
                          AND qe.sc_id = passed_po.sc_id
                          AND qe.status = 'EXECUTED'
                          AND qe.return_mode = 'SINGLE_SKIP'
                          AND qe.target_snapshot_step_id = passed_po.snapshot_step_id
                        RETURNING qe.piece_id, qe.piece_operation_id
                    ),
                    mark_failed AS (
                        UPDATE piece_operations failed_po
                        SET status = 'RESOLVED_BY_RETURN', version = failed_po.version + 1
                        FROM resolved_skip rs
                        WHERE failed_po.id = rs.piece_operation_id
                          AND failed_po.status = 'FAILED'
                    )
                    SELECT piece_id FROM resolved_skip
                    """);
            ps.setArray(1, con.createArrayOf("uuid", opIds));
            return ps;
        }, (rs, rowNum) -> rs.getObject("piece_id", UUID.class));

        List<UUID> resolvedPieceIds = jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE qc_exceptions qe
                    SET status = 'RESOLVED', version = qe.version + 1
                    FROM piece_operations passed_po
                    JOIN piece_operations failed_po
                      ON failed_po.piece_id = passed_po.piece_id
                     AND failed_po.sc_id = passed_po.sc_id
                    WHERE passed_po.id = ANY(?)
                      AND qe.piece_id = passed_po.piece_id
                      AND qe.sc_id = passed_po.sc_id
                      AND qe.status = 'EXECUTED'
                      AND COALESCE(qe.return_mode, 'RANGE') <> 'SINGLE_SKIP'
                      AND qe.target_snapshot_step_id IS NOT NULL
                      AND qe.piece_operation_id = failed_po.id
                      AND failed_po.snapshot_step_id = passed_po.snapshot_step_id
                      AND EXISTS (
                          SELECT 1 FROM pm_dispositions pd
                          WHERE pd.qc_exception_id = qe.id AND pd.disposition = 'RETURN_TO_EARLIER_OPERATION'
                      )
                    RETURNING qe.piece_id
                    """);
            ps.setArray(1, con.createArrayOf("uuid", opIds));
            return ps;
        }, (rs, rowNum) -> rs.getObject("piece_id", UUID.class));
        Set<UUID> allResolved = new LinkedHashSet<>(singleSkipPieceIds);
        allResolved.addAll(resolvedPieceIds);
        return allResolved;
    }

    @Override
    public int resolveReturnOnQcFail(
            List<UUID> failedPieceOperationIds,
            UUID actorId,
            Instant occurredAt) {
        if (failedPieceOperationIds == null || failedPieceOperationIds.isEmpty()) {
            return 0;
        }
        JdbcTemplate jdbc = requireJdbc();
        UUID[] opIds = failedPieceOperationIds.toArray(UUID[]::new);
        return jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE qc_exceptions qe
                    SET status = 'RESOLVED', version = qe.version + 1
                    FROM piece_operations po
                    WHERE po.id = ANY(?)
                      AND qe.piece_id = po.piece_id
                      AND qe.sc_id = po.sc_id
                      AND qe.status = 'EXECUTED'
                      AND qe.target_snapshot_step_id IS NOT NULL
                      AND EXISTS (
                          SELECT 1 FROM pm_dispositions pd
                          WHERE pd.qc_exception_id = qe.id AND pd.disposition = 'RETURN_TO_EARLIER_OPERATION'
                      )
                    """);
            ps.setArray(1, con.createArrayOf("uuid", opIds));
            return ps;
        });
    }

    @Override
    public List<RejectAndRestartOutcome> executeRejectAndRestartBulkWithContext(
            List<ExceptionExecutionCommand> commands,
            UUID actorId,
            Instant executedAt) {
        JdbcTemplate jdbc = requireJdbc();
        UUID[] exIds = commands.stream().map(cmd -> Objects.requireNonNull(cmd).exceptionId()).toArray(UUID[]::new);
        Timestamp executedTs = Timestamp.from(executedAt);

        // 1. Lock sc_products in ascending id order, then read current MAX(serial_no)
        // in a separate query so READ COMMITTED sees rows committed by prior lock holders.
        List<UUID> lockedProductIds = jdbc.queryForList(
                """
                SELECT sp.id
                FROM sc_products sp
                WHERE sp.id IN (
                    SELECT DISTINCT p.sc_product_id
                    FROM qc_exceptions qe
                    JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                    WHERE qe.id = ANY(?)
                )
                ORDER BY sp.id ASC
                FOR UPDATE
                """,
                UUID.class,
                (Object) exIds);
        Map<UUID, Integer> maxSerialByProduct = new HashMap<>();
        if (!lockedProductIds.isEmpty()) {
            UUID[] prodIdsArr = lockedProductIds.toArray(UUID[]::new);
            jdbc.query(
                    """
                    SELECT p2.sc_product_id, COALESCE(MAX(p2.serial_no), 0) AS max_serial_no
                    FROM pieces p2
                    WHERE p2.sc_product_id = ANY(?)
                    GROUP BY p2.sc_product_id
                    """,
                    rs -> {
                        maxSerialByProduct.put(
                                rs.getObject("sc_product_id", UUID.class),
                                rs.getInt("max_serial_no"));
                    },
                    (Object) prodIdsArr);
            for (UUID prodId : lockedProductIds) {
                maxSerialByProduct.putIfAbsent(prodId, 0);
            }
        }

        // 2. Lock sc_headers in ascending id order
        jdbc.queryForList(
                """
                SELECT sh.id
                FROM sc_headers sh
                WHERE sh.id IN (SELECT DISTINCT qe.sc_id FROM qc_exceptions qe WHERE qe.id = ANY(?))
                ORDER BY sh.id ASC
                FOR UPDATE
                """,
                UUID.class,
                (Object) exIds);

        // 3. Load and lock qc_exceptions + pieces + failed op + parent lineage + disposition + started op check
        List<Map<String, Object>> rows = jdbc.queryForList(
                """
                SELECT qe.id AS ex_id,
                       qe.sc_id,
                       qe.piece_id,
                       qe.status AS ex_status,
                       qe.version,
                       p.sc_product_id,
                       p.serial_number,
                       p.status AS piece_status,
                       sh.status AS sc_status,
                       po.snapshot_step_id,
                       COALESCE(parent.lineage_depth, 0) AS parent_depth,
                       (SELECT pd.disposition FROM pm_dispositions pd
                        WHERE pd.qc_exception_id = qe.id ORDER BY pd.decided_at DESC LIMIT 1) AS disposition,
                       EXISTS(
                           SELECT 1 FROM piece_operations active_po
                           WHERE active_po.piece_id = p.id
                             AND active_po.sc_id = p.sc_id
                             AND active_po.status IN ('OPENED', 'QC_PENDING', 'QC_IN_PROGRESS')
                       ) AS has_started_op
                FROM qc_exceptions qe
                JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                JOIN sc_headers sh ON sh.id = qe.sc_id
                JOIN piece_operations po ON po.id = qe.piece_operation_id AND po.sc_id = qe.sc_id
                LEFT JOIN piece_replacement_lineage parent ON parent.replacement_piece_id = p.id
                WHERE qe.id = ANY(?)
                ORDER BY p.sc_product_id ASC, qe.id ASC
                FOR UPDATE OF qe, p
                """,
                (Object) exIds);
        if (rows.size() != commands.size()) {
            throw new ConflictException("One or more QC exceptions were not found");
        }

        Map<UUID, Long> expectedVersions = new HashMap<>();
        for (ExceptionExecutionCommand cmd : commands) {
            if (cmd.expectedVersion() != null) {
                expectedVersions.put(cmd.exceptionId(), cmd.expectedVersion());
            }
        }

        record PlannedReplacement(
                UUID exId,
                UUID scId,
                UUID scProductId,
                UUID snapshotStepId,
                UUID originalPieceId,
                UUID replacementPieceId,
                int serialNo,
                String serialNumber,
                int lineageDepth,
                long newExVersion) {
        }

        List<PlannedReplacement> planned = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            UUID exId = (UUID) r.get("ex_id");
            if (!"DECIDED".equals(r.get("ex_status"))) {
                throw new ConflictException("QC exception " + exId + " must be DECIDED");
            }
            if (!"REJECT_AND_RESTART".equals(r.get("disposition"))) {
                throw new ConflictException("QC exception " + exId + " disposition must be REJECT_AND_RESTART");
            }
            if (!"ACTIVE".equals(r.get("sc_status"))) {
                throw new ConflictException("Size Card for QC exception " + exId + " must be ACTIVE");
            }
            if (!"ON_HOLD_QC_FAILED".equals(r.get("piece_status"))) {
                throw new ConflictException("Piece for exception " + exId + " must be ON_HOLD_QC_FAILED");
            }
            if (Boolean.TRUE.equals(r.get("has_started_op"))) {
                throw new ConflictException("Piece for exception " + exId + " has an active/started operation");
            }
            long ver = ((Number) r.get("version")).longValue();
            if (expectedVersions.containsKey(exId) && !expectedVersions.get(exId).equals(ver)) {
                throw new ConflictException("Version mismatch for QC exception " + exId);
            }

            UUID scId = (UUID) r.get("sc_id");
            UUID scProductId = (UUID) r.get("sc_product_id");
            UUID pieceId = (UUID) r.get("piece_id");
            UUID snapshotStepId = (UUID) r.get("snapshot_step_id");
            int depth = ((Number) r.get("parent_depth")).intValue() + 1;
            String replacementSerial = ReplacementSerialFormatter.formatReplacement((String) r.get("serial_number"), depth);
            int nextSerialNo = maxSerialByProduct.merge(scProductId, 1, (a, b) -> a + b);

            planned.add(new PlannedReplacement(
                    exId,
                    scId,
                    scProductId,
                    snapshotStepId,
                    pieceId,
                    UUID.randomUUID(),
                    nextSerialNo,
                    replacementSerial,
                    depth,
                    ver + 1));
        }

        // 4. Multi-row INSERT replacement pieces in AWAITING_REPLACEMENT_RELEASE
        StringBuilder piecesSql = new StringBuilder(
                "INSERT INTO pieces "
                        + "(id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement, version, created_at, updated_at) "
                        + "VALUES ");
        Object[] cleanPieceArgs = new Object[planned.size() * 7];
        for (int i = 0; i < planned.size(); i++) {
            if (i > 0) {
                piecesSql.append(", ");
            }
            piecesSql.append("(?, ?, ?, ?, ?, 'AWAITING_REPLACEMENT_RELEASE', TRUE, 0, ?, ?)");
            PlannedReplacement p = planned.get(i);
            int base = i * 7;
            cleanPieceArgs[base] = p.replacementPieceId();
            cleanPieceArgs[base + 1] = p.scId();
            cleanPieceArgs[base + 2] = p.scProductId();
            cleanPieceArgs[base + 3] = p.serialNo();
            cleanPieceArgs[base + 4] = p.serialNumber();
            cleanPieceArgs[base + 5] = executedTs;
            cleanPieceArgs[base + 6] = executedTs;
        }
        jdbc.update(piecesSql.toString(), cleanPieceArgs);

        // 5. Set-based INSERT piece_operations for replacement pieces from frozen OPERATION/QC template steps
        UUID[] replPieceIds = planned.stream().map(p -> p.replacementPieceId()).toArray(UUID[]::new);
        UUID[] replScIds = planned.stream().map(p -> p.scId()).toArray(UUID[]::new);
        UUID[] replProdIds = planned.stream().map(p -> p.scProductId()).toArray(UUID[]::new);
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version)
                    SELECT gen_random_uuid(), r.sc_id, r.replacement_piece_id, spts.id, 1, 'PENDING', 0
                    FROM unnest(?::uuid[], ?::uuid[], ?::uuid[]) AS r(replacement_piece_id, sc_id, sc_product_id)
                    JOIN sc_product_template_steps spts
                      ON spts.sc_id = r.sc_id AND spts.sc_product_id = r.sc_product_id
                    WHERE spts.node_type IN ('OPERATION', 'QC')
                      AND spts.is_extra_process = FALSE
                      AND spts.scoped_piece_id IS NULL
                    """);
            ps.setArray(1, con.createArrayOf("uuid", replPieceIds));
            ps.setArray(2, con.createArrayOf("uuid", replScIds));
            ps.setArray(3, con.createArrayOf("uuid", replProdIds));
            return ps;
        });

        // 6. Multi-row INSERT piece_replacement_lineage
        StringBuilder lineageSql = new StringBuilder(
                "INSERT INTO piece_replacement_lineage "
                        + "(id, sc_id, qc_exception_id, original_piece_id, replacement_piece_id, lineage_depth, created_by, created_at) "
                        + "VALUES ");
        Object[] lineageArgs = new Object[planned.size() * 8];
        for (int i = 0; i < planned.size(); i++) {
            if (i > 0) {
                lineageSql.append(", ");
            }
            lineageSql.append("(?, ?, ?, ?, ?, ?, ?, ?)");
            PlannedReplacement p = planned.get(i);
            int base = i * 8;
            lineageArgs[base] = UUID.randomUUID();
            lineageArgs[base + 1] = p.scId();
            lineageArgs[base + 2] = p.exId();
            lineageArgs[base + 3] = p.originalPieceId();
            lineageArgs[base + 4] = p.replacementPieceId();
            lineageArgs[base + 5] = p.lineageDepth();
            lineageArgs[base + 6] = actorId;
            lineageArgs[base + 7] = executedTs;
        }
        jdbc.update(lineageSql.toString(), lineageArgs);

        // 7. Cancel PENDING and READY piece_operations on rejected pieces (FAILED and PASSED untouched)
        jdbc.update(
                """
                UPDATE piece_operations po
                SET status = 'CANCELLED', version = po.version + 1
                FROM qc_exceptions qe
                WHERE qe.id = ANY(?)
                  AND po.piece_id = qe.piece_id
                  AND po.sc_id = qe.sc_id
                  AND po.status IN ('PENDING', 'READY')
                """,
                (Object) exIds);

        // 8. Transition rejected pieces ON_HOLD_QC_FAILED -> REJECTED
        jdbc.update(
                """
                UPDATE pieces p
                SET status = 'REJECTED', version = p.version + 1, updated_at = ?
                FROM qc_exceptions qe
                WHERE qe.id = ANY(?)
                  AND p.id = qe.piece_id
                  AND p.sc_id = qe.sc_id
                  AND p.status = 'ON_HOLD_QC_FAILED'
                """,
                executedTs,
                (Object) exIds);

        // 9. Transition qc_exceptions DECIDED -> EXECUTED with replacement_piece_id
        UUID[] plannedExIds = planned.stream().map(p -> p.exId()).toArray(UUID[]::new);
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE qc_exceptions qe
                    SET status = 'EXECUTED',
                        executed_at = ?,
                        executed_by = ?,
                        replacement_piece_id = m.replacement_piece_id,
                        version = qe.version + 1
                    FROM unnest(?::uuid[], ?::uuid[]) AS m(ex_id, replacement_piece_id)
                    WHERE qe.id = m.ex_id
                      AND qe.status = 'DECIDED'
                    """);
            ps.setTimestamp(1, executedTs);
            ps.setObject(2, actorId);
            ps.setArray(3, con.createArrayOf("uuid", plannedExIds));
            ps.setArray(4, con.createArrayOf("uuid", replPieceIds));
            return ps;
        });

        // 10. Set-based INSERT piece_events for rejection and replacement creation
        jdbc.update(
                """
                INSERT INTO piece_events (
                    id, sc_id, piece_id, piece_operation_id, event_type,
                    from_status, to_status, actor_id, occurred_at, note
                )
                SELECT gen_random_uuid(), qe.sc_id, qe.piece_id, qe.piece_operation_id,
                       'PIECE_REJECTED', 'ON_HOLD_QC_FAILED', 'REJECTED', ?::uuid, ?::timestamptz, NULL
                FROM qc_exceptions qe
                WHERE qe.id = ANY(?)
                UNION ALL
                SELECT gen_random_uuid(), qe.sc_id, qe.replacement_piece_id, NULL,
                       'REPLACEMENT_PIECE_CREATED', NULL, 'AWAITING_REPLACEMENT_RELEASE', ?::uuid, ?::timestamptz, NULL
                FROM qc_exceptions qe
                WHERE qe.id = ANY(?)
                """,
                actorId,
                executedTs,
                (Object) exIds,
                actorId,
                executedTs,
                (Object) exIds);

        return planned.stream()
                .map(p -> new RejectAndRestartOutcome(
                        new ExceptionExecutionResult(
                                p.exId(),
                                p.originalPieceId(),
                                ExecutionType.REJECT_AND_RESTART,
                                QcExceptionStatus.EXECUTED,
                                null,
                                null,
                                null,
                                p.replacementPieceId(),
                                actorId,
                                executedAt,
                                p.newExVersion()),
                        p.scId(),
                        p.scProductId(),
                        p.snapshotStepId()))
                .toList();
    }
}
