package com.velan.production.quality.internal.infrastructure;

import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.QcExceptionRecord;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.domain.QcExceptionRepository;
import java.sql.Array;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcQcExceptionRepository implements QcExceptionRepository {

    private final ObjectProvider<JdbcTemplate> jdbcProvider;

    @Autowired
    public JdbcQcExceptionRepository(ObjectProvider<JdbcTemplate> jdbcProvider) {
        this.jdbcProvider = Objects.requireNonNull(jdbcProvider, "jdbcProvider must not be null");
    }

    private JdbcTemplate jdbc() {
        JdbcTemplate jdbc = jdbcProvider.getIfAvailable();
        if (jdbc == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbc;
    }

    @Override
    public List<FailedPieceOpContext> loadFailedPieceOpContexts(List<UUID> pieceOperationIds) {
        if (pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return List.of();
        }
        String sql = """
                SELECT po.id AS piece_operation_id,
                       po.piece_id,
                       p.sc_id,
                       p.sc_product_id,
                       po.snapshot_step_id,
                       po.attempt_no,
                       EXISTS (
                           SELECT 1 FROM qc_exceptions qe
                           WHERE qe.piece_id = po.piece_id
                             AND qe.status IN ('OPEN', 'DECIDED')
                       ) AS has_open_exception
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                WHERE po.id = ANY(?)
                ORDER BY po.id
                """;
        return jdbc().query(con -> {
            var ps = con.prepareStatement(sql);
            Array arr = con.createArrayOf("uuid", pieceOperationIds.toArray());
            ps.setArray(1, arr);
            return ps;
        }, (rs, rowNum) -> new FailedPieceOpContext(
                rs.getObject("piece_operation_id", UUID.class),
                rs.getObject("piece_id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getObject("sc_product_id", UUID.class),
                rs.getObject("snapshot_step_id", UUID.class),
                rs.getInt("attempt_no"),
                rs.getBoolean("has_open_exception")));
    }

    @Override
    public List<UUID> createExceptionsForFailedPieceOperations(
            List<FailedPieceOpContext> contexts,
            String reason,
            UUID raisedBy,
            Instant raisedAt) {
        if (contexts == null || contexts.isEmpty()) {
            return List.of();
        }
        UUID[] opIds = contexts.stream()
                .filter(ctx -> ctx != null)
                .map(ctx -> ctx.pieceOperationId())
                .toArray(UUID[]::new);
        String sql = """
                INSERT INTO qc_exceptions (
                    id, sc_id, piece_id, piece_operation_id, attempt_no,
                    exception_type, reason, status, ecr_status, raised_by, raised_at, version
                )
                SELECT gen_random_uuid(),
                       p.sc_id,
                       po.piece_id,
                       po.id,
                       GREATEST(
                               po.attempt_no,
                               COALESCE((SELECT MAX(prev.attempt_no) FROM qc_exceptions prev WHERE prev.piece_id = po.piece_id), 0) + 1),
                       'QC_FAIL',
                       ?,
                       'OPEN',
                       NULL,
                       ?,
                       ?,
                       1
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                WHERE po.id = ANY(?)
                RETURNING id
                """;
        return jdbc().query(con -> {
            var ps = con.prepareStatement(sql);
            ps.setString(1, reason);
            ps.setObject(2, raisedBy);
            ps.setTimestamp(3, Timestamp.from(raisedAt));
            ps.setArray(4, con.createArrayOf("uuid", opIds));
            return ps;
        }, (rs, rowNum) -> rs.getObject("id", UUID.class));
    }

    @Override
    public List<UUID> createExceptionsForFailedPieceOperationsWithReasons(
            List<FailedPieceOpContext> contexts,
            java.util.Map<UUID, String> reasonsByPieceOpId,
            String defaultReason,
            UUID raisedBy,
            Instant raisedAt) {
        if (contexts == null || contexts.isEmpty()) {
            return List.of();
        }
        int n = contexts.size();
        UUID[] opIds = new UUID[n];
        String[] reasons = new String[n];
        for (int i = 0; i < n; i++) {
            UUID opId = contexts.get(i).pieceOperationId();
            opIds[i] = opId;
            String custom = reasonsByPieceOpId != null ? reasonsByPieceOpId.get(opId) : null;
            reasons[i] = (custom != null && !custom.isBlank()) ? custom.trim() : defaultReason;
        }
        String sql = """
                INSERT INTO qc_exceptions (
                    id, sc_id, piece_id, piece_operation_id, attempt_no,
                    exception_type, reason, status, ecr_status, raised_by, raised_at, version
                )
                SELECT gen_random_uuid(),
                       p.sc_id,
                       po.piece_id,
                       po.id,
                       GREATEST(
                               po.attempt_no,
                               COALESCE((SELECT MAX(prev.attempt_no) FROM qc_exceptions prev WHERE prev.piece_id = po.piece_id), 0) + 1),
                       'QC_FAIL',
                       u.reason,
                       'OPEN',
                       NULL,
                       ?,
                       ?,
                       1
                FROM UNNEST(?::uuid[], ?::text[]) AS u(piece_operation_id, reason)
                JOIN piece_operations po ON po.id = u.piece_operation_id
                JOIN pieces p ON p.id = po.piece_id
                RETURNING id
                """;
        return jdbc().query(con -> {
            var ps = con.prepareStatement(sql);
            ps.setObject(1, raisedBy);
            ps.setTimestamp(2, Timestamp.from(raisedAt));
            ps.setArray(3, con.createArrayOf("uuid", opIds));
            ps.setArray(4, con.createArrayOf("text", reasons));
            return ps;
        }, (rs, rowNum) -> rs.getObject("id", UUID.class));
    }

    @Override
    public int insertAttentionItemsForExceptions(
            List<UUID> exceptionIds,
            List<FailedPieceOpContext> contexts,
            UUID raisedBy,
            Instant raisedAt) {
        if (exceptionIds == null || exceptionIds.isEmpty()) {
            return 0;
        }
        String sql = """
                INSERT INTO rm_intake_attention (
                    id, reason_code, severity, sc_id, sc_number, detail_json, fingerprint, status, created_at
                )
                SELECT gen_random_uuid(),
                       'QC_FAILED_PENDING_DISPOSITION',
                       'WARN',
                       qe.sc_id,
                       sh.sc_number,
                       jsonb_build_object(
                           'exceptionId', qe.id,
                           'pieceId', qe.piece_id,
                           'serialNumber', p.serial_number,
                           'pieceOperationId', qe.piece_operation_id,
                           'raisedBy', ?::text,
                           'message', 'Piece ' || p.serial_number || ' failed QC: ' || COALESCE(NULLIF(qe.reason, ''), 'awaiting PM disposition')
                       ),
                       encode(sha256(('QC_FAILED_PENDING_DISPOSITION:' || qe.id::text)::bytea), 'hex'),
                       'OPEN',
                       ?
                FROM qc_exceptions qe
                JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                JOIN sc_headers sh ON sh.id = qe.sc_id
                WHERE qe.id = ANY(?)
                ON CONFLICT DO NOTHING
                """;
        return jdbc().update(con -> {
            var ps = con.prepareStatement(sql);
            ps.setString(1, raisedBy != null ? raisedBy.toString() : null);
            ps.setTimestamp(2, Timestamp.from(raisedAt));
            ps.setArray(3, con.createArrayOf("uuid", exceptionIds.toArray()));
            return ps;
        });
    }

    @Override
    public List<QuarantinedPieceItem> findQuarantinedForPm(
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            QcExceptionStatus status,
            int offset,
            int limit) {
        String sql = """
                SELECT qe.id AS exception_id,
                       qe.sc_id,
                       sh.sc_number,
                       p.sc_product_id,
                       po.snapshot_step_id,
                       qe.piece_id,
                       p.serial_number,
                       qe.piece_operation_id,
                       qe.attempt_no,
                       qe.status,
                       latest_disp.disposition AS current_disposition,
                       COALESCE(latest_disp.reason, qe.reason) AS reason,
                       qe.raised_by,
                       qe.raised_at,
                       qe.version,
                       qe.ecr_status,
                       qe.ecr_report_number,
                       qe.ecr_sent_at
                FROM qc_exceptions qe
                JOIN sc_headers sh ON sh.id = qe.sc_id
                JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                JOIN piece_operations po ON po.id = qe.piece_operation_id AND po.piece_id = qe.piece_id
                LEFT JOIN LATERAL (
                    SELECT pd.disposition, pd.reason
                    FROM pm_dispositions pd
                    WHERE pd.qc_exception_id = qe.id
                    ORDER BY pd.decided_at DESC, pd.id DESC
                    LIMIT 1
                ) latest_disp ON TRUE
                WHERE (?::uuid IS NULL OR qe.sc_id = ?::uuid)
                  AND (?::uuid IS NULL OR p.sc_product_id = ?::uuid)
                  AND (?::uuid IS NULL OR po.snapshot_step_id = ?::uuid)
                  AND (?::varchar IS NULL OR qe.status = ?::varchar)
                ORDER BY qe.raised_at DESC, qe.id DESC
                OFFSET ? LIMIT ?
                """;
        String statusStr = status != null ? status.name() : null;
        return jdbc().query(
                sql,
                (rs, rowNum) -> {
                    String dispStr = rs.getString("current_disposition");
                    Timestamp ecrSentTs = rs.getTimestamp("ecr_sent_at");
                    return new QuarantinedPieceItem(
                            rs.getObject("exception_id", UUID.class),
                            rs.getObject("sc_id", UUID.class),
                            rs.getString("sc_number"),
                            rs.getObject("sc_product_id", UUID.class),
                            rs.getObject("snapshot_step_id", UUID.class),
                            rs.getObject("piece_id", UUID.class),
                            rs.getString("serial_number"),
                            rs.getObject("piece_operation_id", UUID.class),
                            rs.getInt("attempt_no"),
                            QcExceptionStatus.valueOf(rs.getString("status")),
                            dispStr != null ? fromDbDisposition(dispStr) : null,
                            rs.getString("reason"),
                            rs.getObject("raised_by", UUID.class),
                            rs.getTimestamp("raised_at").toInstant(),
                            rs.getLong("version"),
                            rs.getString("ecr_status"),
                            rs.getString("ecr_report_number"),
                            ecrSentTs != null ? ecrSentTs.toInstant() : null);
                },
                scId, scId, scProductId, scProductId, snapshotStepId, snapshotStepId, statusStr, statusStr, offset, limit);
    }

    @Override
    public Optional<QcExceptionRecord> lockExceptionForDecision(UUID exceptionId) {
        String sql = """
                SELECT qe.id,
                       qe.sc_id,
                       qe.piece_id,
                       qe.piece_operation_id,
                       qe.attempt_no,
                       qe.exception_type,
                       qe.reason,
                       qe.status,
                       qe.ecr_status,
                       qe.ecr_report_number,
                       qe.ecr_sent_at,
                       qe.raised_by,
                       qe.raised_at,
                       qe.version,
                       latest_disp.disposition AS current_disposition,
                       latest_disp.decided_by,
                       latest_disp.decided_at
                FROM qc_exceptions qe
                LEFT JOIN LATERAL (
                    SELECT pd.disposition, pd.decided_by, pd.decided_at
                    FROM pm_dispositions pd
                    WHERE pd.qc_exception_id = qe.id
                    ORDER BY pd.decided_at DESC, pd.id DESC
                    LIMIT 1
                ) latest_disp ON TRUE
                WHERE qe.id = ?
                FOR UPDATE OF qe
                """;
        List<QcExceptionRecord> rows = jdbc().query(sql, (rs, rowNum) -> {
            String dispStr = rs.getString("current_disposition");
            Timestamp decidedTs = rs.getTimestamp("decided_at");
            Timestamp ecrSentTs = rs.getTimestamp("ecr_sent_at");
            return new QcExceptionRecord(
                    rs.getObject("id", UUID.class),
                    rs.getObject("sc_id", UUID.class),
                    rs.getObject("piece_id", UUID.class),
                    rs.getObject("piece_operation_id", UUID.class),
                    rs.getInt("attempt_no"),
                    rs.getString("exception_type"),
                    rs.getString("reason"),
                    QcExceptionStatus.valueOf(rs.getString("status")),
                    rs.getString("ecr_status"),
                    rs.getString("ecr_report_number"),
                    ecrSentTs != null ? ecrSentTs.toInstant() : null,
                    rs.getObject("raised_by", UUID.class),
                    rs.getTimestamp("raised_at").toInstant(),
                    rs.getLong("version"),
                    dispStr != null ? fromDbDisposition(dispStr) : null,
                    rs.getObject("decided_by", UUID.class),
                    decidedTs != null ? decidedTs.toInstant() : null);
        }, exceptionId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public int appendDispositionHistory(
            UUID dispositionId,
            UUID scId,
            UUID exceptionId,
            UUID pieceId,
            UUID pieceOperationId,
            PmDispositionType disposition,
            String reason,
            UUID decidedBy,
            Instant decidedAt) {
        String sql = """
                INSERT INTO pm_dispositions (
                    id, sc_id, qc_exception_id, piece_id, piece_operation_id,
                    disposition, reason, decided_by, decided_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        return jdbc().update(sql, dispositionId, scId, exceptionId, pieceId, pieceOperationId,
                toDbDisposition(disposition), reason, decidedBy, Timestamp.from(decidedAt));
    }

    private static String toDbDisposition(PmDispositionType disposition) {
        return disposition == PmDispositionType.RETURN
                ? "RETURN_TO_EARLIER_OPERATION"
                : disposition.name();
    }

    private static PmDispositionType fromDbDisposition(String dbValue) {
        return "RETURN_TO_EARLIER_OPERATION".equals(dbValue)
                ? PmDispositionType.RETURN
                : PmDispositionType.valueOf(dbValue);
    }

    @Override
    public int recordDisposition(UUID exceptionId, long expectedVersion) {
        String sql = """
                UPDATE qc_exceptions
                SET status = 'DECIDED',
                    version = version + 1
                WHERE id = ?
                  AND version = ?
                  AND status IN ('OPEN', 'DECIDED')
                """;
        return jdbc().update(sql, exceptionId, expectedVersion);
    }

    @Override
    public int countDispositionHistory(UUID exceptionId) {
        Integer count = jdbc().queryForObject(
                "SELECT COUNT(*) FROM pm_dispositions WHERE qc_exception_id = ?",
                Integer.class,
                exceptionId);
        return count != null ? count : 0;
    }
}
