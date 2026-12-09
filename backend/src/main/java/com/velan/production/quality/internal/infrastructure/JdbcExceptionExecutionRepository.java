package com.velan.production.quality.internal.infrastructure;

import com.velan.production.quality.api.DynamicLimitInput;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.shared.error.ConflictException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

        // 3. Batch-insert sc_product_step_parameters for the extra operation
        List<Map<String, Object>> opParams = jdbc.queryForList(
                """
                SELECT op.parameter_id, op.display_order, p.kind, p.data_type,
                       p.expected_numeric, p.expected_bool, p.expected_text, p.expected_option_code, p.is_optional
                FROM operation_parameters op
                JOIN parameters p ON p.id = op.parameter_id
                WHERE op.operation_id = ?
                ORDER BY op.display_order ASC
                """,
                command.extraOperationId());

        Map<UUID, DynamicLimitInput> limitsByParam = new HashMap<>();
        for (DynamicLimitInput l : command.dynamicLimits()) {
            limitsByParam.put(l.parameterId(), l);
        }

        jdbc.batchUpdate(
                """
                INSERT INTO sc_product_step_parameters (
                    id, sc_id, snapshot_step_id, parameter_id, display_order,
                    kind, data_type, expected_numeric, expected_bool, expected_text, expected_option_code,
                    is_optional, min_value, max_value, target_value
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                opParams,
                opParams.size(),
                (ps, row) -> {
                    UUID paramId = (UUID) row.get("parameter_id");
                    DynamicLimitInput lim = limitsByParam.get(paramId);
                    ps.setObject(1, UUID.randomUUID());
                    ps.setObject(2, scId);
                    ps.setObject(3, extraStepId);
                    ps.setObject(4, paramId);
                    ps.setInt(5, ((Number) row.get("display_order")).intValue());
                    ps.setString(6, (String) row.get("kind"));
                    ps.setString(7, (String) row.get("data_type"));
                    ps.setObject(8, row.get("expected_numeric"));
                    ps.setObject(9, row.get("expected_bool"));
                    ps.setObject(10, row.get("expected_text"));
                    ps.setObject(11, row.get("expected_option_code"));
                    ps.setBoolean(12, Boolean.TRUE.equals(row.get("is_optional")));
                    ps.setObject(13, lim != null ? lim.minValue() : null);
                    ps.setObject(14, lim != null ? lim.maxValue() : null);
                    ps.setObject(15, lim != null ? lim.targetValue() : null);
                });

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
    public List<ExceptionExecutionResult> executeBulk(
            List<ExceptionExecutionCommand> commands,
            UUID actorId,
            Instant executedAt) {
        JdbcTemplate jdbc = requireJdbc();
        UUID[] exIds = commands.stream().map(cmd -> Objects.requireNonNull(cmd).exceptionId()).toArray(UUID[]::new);
        UUID targetStepId = commands.get(0).targetSnapshotStepId();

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
            if (!"RETURN".equals(r.get("disposition"))) {
                throw new ConflictException("QC exception " + exId + " disposition must be RETURN");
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
        if (!"IN_HOUSE".equals(targetKind) && !"QC".equals(targetKind)) {
            throw new ConflictException("Target step must be IN_HOUSE or QC kind");
        }
        if (targetOrder > minFailedOrder) {
            throw new ConflictException("Target step cannot be after the failed step");
        }

        // 3. Check for VENDOR step in rewind range
        Boolean hasVendor = jdbc.queryForObject(
                """
                SELECT EXISTS(
                    SELECT 1 FROM sc_product_template_steps spts
                    JOIN operations o ON o.id = spts.operation_id
                    WHERE spts.sc_product_id = ?
                      AND spts.scoped_piece_id IS NULL
                      AND spts.is_extra_process = FALSE
                      AND spts.step_order BETWEEN ? AND ?
                      AND o.kind = 'VENDOR'
                )
                """,
                Boolean.class,
                sharedProductId,
                targetOrder,
                maxFailedOrder);
        if (Boolean.TRUE.equals(hasVendor)) {
            throw new ConflictException("RETURN_VENDOR_IN_PATH: VENDOR operation in rewind range");
        }

        // 4. Supersede latest normal piece_operations in rewind range & insert attempt_no + 1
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
                       CASE WHEN s.snapshot_step_id = ? THEN 'READY' ELSE 'PENDING' END
                FROM superseded s
                """,
                (Object) exIds,
                targetOrder,
                maxFailedOrder,
                targetStepId);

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

        // 6. Transition qc_exceptions -> EXECUTED
        jdbc.update(
                """
                UPDATE qc_exceptions
                SET status = 'EXECUTED',
                    executed_at = ?,
                    executed_by = ?,
                    target_snapshot_step_id = ?,
                    version = version + 1
                WHERE id = ANY(?) AND status = 'DECIDED'
                """,
                Timestamp.from(executedAt),
                actorId,
                targetStepId,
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

        jdbc.update(
                """
                UPDATE piece_operations failed_po
                SET status = 'RESOLVED_BY_EXTRA', version = failed_po.version + 1
                FROM qc_exceptions qe
                JOIN piece_operations extra_po ON extra_po.snapshot_step_id = qe.extra_step_id
                                               AND extra_po.piece_id = qe.piece_id
                WHERE extra_po.id = ANY(?)
                  AND qe.status = 'EXECUTED'
                  AND failed_po.id = qe.piece_operation_id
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
}
