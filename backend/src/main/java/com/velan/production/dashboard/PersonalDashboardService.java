package com.velan.production.dashboard;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PersonalDashboardService {

    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");
    private final ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider;

    public PersonalDashboardService(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
        this.jdbcProvider = jdbcProvider;
    }

    private NamedParameterJdbcTemplate jdbc() {
        return jdbcProvider.getIfAvailable();
    }

    @Transactional(readOnly = true)
    public PersonalDashboardResponse getPersonalDashboard(UUID userId, Set<String> roles) {
        LocalDate today = LocalDate.now(IST_ZONE);
        LocalDate weekStart = PersonalDashboardMetrics.startOfWeekMonday(today);
        LocalDate monthStart = PersonalDashboardMetrics.startOfMonth(today);

        OperatorStats operator = roles.contains("OPERATOR") ? loadOperatorStats(userId, today, weekStart, monthStart) : null;
        QcStats qc = roles.contains("QC") ? loadQcStats(userId, today, weekStart, monthStart) : null;
        PmStats pm = roles.contains("PM") ? loadPmStats(userId, today, weekStart, monthStart) : null;
        DesignerStats designer = roles.contains("DESIGNER") ? loadDesignerStats(userId, today, weekStart, monthStart) : null;

        boolean adminOnly = roles.contains("ADMIN") && roles.size() == 1;
        return new PersonalDashboardResponse(Instant.now(), adminOnly, operator, qc, pm, designer);
    }

    private OperatorStats loadOperatorStats(UUID userId, LocalDate today, LocalDate weekStart, LocalDate monthStart) {
        NamedParameterJdbcTemplate db = jdbc();
        if (db == null) {
            return new OperatorStats(0, 0, 0, 0, 0);
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("today", Date.valueOf(today))
                .addValue("weekStart", Date.valueOf(weekStart))
                .addValue("monthStart", Date.valueOf(monthStart));

        long opsToday = queryCount(db, """
                SELECT COUNT(*) FROM piece_operations
                WHERE scheduled_operator_id = :userId AND status IN ('SUBMITTED','QC_PASS','QC_FAIL','COMPLETED')
                  AND submitted_at IS NOT NULL AND DATE(submitted_at AT TIME ZONE 'Asia/Kolkata') = :today
                """, params);
        long opsWeek = queryCount(db, """
                SELECT COUNT(*) FROM piece_operations
                WHERE scheduled_operator_id = :userId AND status IN ('SUBMITTED','QC_PASS','QC_FAIL','COMPLETED')
                  AND submitted_at IS NOT NULL AND DATE(submitted_at AT TIME ZONE 'Asia/Kolkata') >= :weekStart
                """, params);
        long opsMonth = queryCount(db, """
                SELECT COUNT(*) FROM piece_operations
                WHERE scheduled_operator_id = :userId AND status IN ('SUBMITTED','QC_PASS','QC_FAIL','COMPLETED')
                  AND submitted_at IS NOT NULL AND DATE(submitted_at AT TIME ZONE 'Asia/Kolkata') >= :monthStart
                """, params);
        long piecesSubmitted = queryCount(db, """
                SELECT COUNT(DISTINCT piece_id) FROM piece_operations
                WHERE scheduled_operator_id = :userId AND submitted_at IS NOT NULL
                  AND DATE(submitted_at AT TIME ZONE 'Asia/Kolkata') = :today
                """, params);
        long qcFailed = queryCount(db, """
                SELECT COUNT(DISTINCT po.piece_id)
                FROM qc_inspections qi
                JOIN piece_operations po ON po.id = qi.piece_operation_id
                WHERE po.scheduled_operator_id = :userId
                  AND qi.decision = 'FAIL'
                  AND DATE(qi.inspected_at AT TIME ZONE 'Asia/Kolkata') = :today
                """, params);

        return new OperatorStats(opsToday, opsWeek, opsMonth, piecesSubmitted, qcFailed);
    }

    private QcStats loadQcStats(UUID userId, LocalDate today, LocalDate weekStart, LocalDate monthStart) {
        NamedParameterJdbcTemplate db = jdbc();
        if (db == null) {
            return new QcStats(0, 0, 0, 0.0, 0, 0, 0);
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("today", Date.valueOf(today))
                .addValue("weekStart", Date.valueOf(weekStart))
                .addValue("monthStart", Date.valueOf(monthStart));
        long passed = queryCount(db, "SELECT COUNT(*) FROM qc_inspections WHERE inspector_id = :userId AND decision = 'PASS' AND DATE(inspected_at AT TIME ZONE 'Asia/Kolkata') = :today", params);
        long failed = queryCount(db, "SELECT COUNT(*) FROM qc_inspections WHERE inspector_id = :userId AND decision = 'FAIL' AND DATE(inspected_at AT TIME ZONE 'Asia/Kolkata') = :today", params);
        long weekDone = queryCount(db, "SELECT COUNT(*) FROM qc_inspections WHERE inspector_id = :userId AND DATE(inspected_at AT TIME ZONE 'Asia/Kolkata') >= :weekStart", params);
        long monthDone = queryCount(db, "SELECT COUNT(*) FROM qc_inspections WHERE inspector_id = :userId AND DATE(inspected_at AT TIME ZONE 'Asia/Kolkata') >= :monthStart", params);
        long total = passed + failed;
        return new QcStats(total, passed, failed, PersonalDashboardMetrics.rejectRate(failed, total), total, weekDone, monthDone);
    }

    private PmStats loadPmStats(UUID userId, LocalDate today, LocalDate weekStart, LocalDate monthStart) {
        NamedParameterJdbcTemplate db = jdbc();
        if (db == null) {
            return new PmStats(0, 0, 0, 0);
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("today", Date.valueOf(today))
                .addValue("weekStart", Date.valueOf(weekStart))
                .addValue("monthStart", Date.valueOf(monthStart));
        long scsHandled = queryCount(db, "SELECT COUNT(DISTINCT sc_id) FROM pm_dispositions WHERE decided_by = :userId", params);
        long dispositionsDecided = queryCount(db, "SELECT COUNT(*) FROM pm_dispositions WHERE decided_by = :userId", params);
        long decidedToday = queryCount(db, "SELECT COUNT(*) FROM pm_dispositions WHERE decided_by = :userId AND DATE(created_at AT TIME ZONE 'Asia/Kolkata') = :today", params);
        long decidedWeek = queryCount(db, "SELECT COUNT(*) FROM pm_dispositions WHERE decided_by = :userId AND DATE(created_at AT TIME ZONE 'Asia/Kolkata') >= :weekStart", params);
        return new PmStats(scsHandled, dispositionsDecided, decidedToday, decidedWeek);
    }

    private DesignerStats loadDesignerStats(UUID userId, LocalDate today, LocalDate weekStart, LocalDate monthStart) {
        NamedParameterJdbcTemplate db = jdbc();
        if (db == null) {
            return new DesignerStats(0, 0, 0, 0);
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("today", Date.valueOf(today))
                .addValue("weekStart", Date.valueOf(weekStart))
                .addValue("monthStart", Date.valueOf(monthStart));
        long templatesCreated = queryCount(db, "SELECT COUNT(*) FROM process_templates WHERE created_by = :userId", params);
        long drawingsUploaded = queryCount(db, "SELECT COUNT(*) FROM drawing_documents WHERE created_by = :userId", params);
        long drawingsToday = queryCount(db, "SELECT COUNT(*) FROM drawing_documents WHERE created_by = :userId AND DATE(created_at AT TIME ZONE 'Asia/Kolkata') = :today", params);
        long drawingsWeek = queryCount(db, "SELECT COUNT(*) FROM drawing_documents WHERE created_by = :userId AND DATE(created_at AT TIME ZONE 'Asia/Kolkata') >= :weekStart", params);
        return new DesignerStats(templatesCreated, drawingsUploaded, drawingsToday, drawingsWeek);
    }

    @Transactional(readOnly = true)
    public PagedQcFailedDrillResponse getQcFailedDrill(UUID userId, int page, int size) {
        NamedParameterJdbcTemplate db = jdbc();
        if (db == null) {
            return new PagedQcFailedDrillResponse(List.of(), page, size, 0);
        }
        LocalDate today = LocalDate.now(IST_ZONE);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("today", Date.valueOf(today))
                .addValue("limit", size)
                .addValue("offset", (long) page * size);

        long total = queryCount(db, """
                SELECT COUNT(*)
                FROM qc_inspections qi
                JOIN piece_operations po ON po.id = qi.piece_operation_id
                WHERE po.scheduled_operator_id = :userId
                  AND qi.decision = 'FAIL'
                  AND DATE(qi.inspected_at AT TIME ZONE 'Asia/Kolkata') = :today
                """, params);

        List<QcFailedDrillRow> items = db.query("""
                SELECT sh.id AS sc_id,
                       sh.sc_number,
                       p.serial_number AS piece_serial,
                       o.name AS operation_name,
                       qi.inspected_at
                FROM qc_inspections qi
                JOIN piece_operations po ON po.id = qi.piece_operation_id
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_headers sh ON sh.id = p.sc_id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                WHERE po.scheduled_operator_id = :userId
                  AND qi.decision = 'FAIL'
                  AND DATE(qi.inspected_at AT TIME ZONE 'Asia/Kolkata') = :today
                ORDER BY qi.inspected_at DESC
                LIMIT :limit OFFSET :offset
                """, params, (rs, i) -> new QcFailedDrillRow(
                rs.getObject("sc_id", UUID.class),
                rs.getString("sc_number"),
                rs.getString("piece_serial"),
                rs.getString("operation_name"),
                rs.getTimestamp("inspected_at").toInstant()
        ));
        return new PagedQcFailedDrillResponse(items, page, size, total);
    }

    private long queryCount(NamedParameterJdbcTemplate db, String sql, MapSqlParameterSource params) {
        Long val = db.queryForObject(sql, params, Long.class);
        return val != null ? val : 0L;
    }

    public record OperatorStats(long opsCompletedToday, long opsCompletedWeek, long opsCompletedMonth, long piecesSubmitted, long piecesQcFailed) {}
    public record QcStats(long inspectionsDone, long passed, long failed, double rejectRate, long doneToday, long doneWeek, long doneMonth) {}
    public record PmStats(long scsHandled, long dispositionsDecided, long decidedToday, long decidedWeek) {}
    public record DesignerStats(long templatesCreated, long drawingsUploaded, long drawingsToday, long drawingsWeek) {}
    public record PersonalDashboardResponse(Instant generatedAt, boolean adminOnly, OperatorStats operator, QcStats qc, PmStats pm, DesignerStats designer) {}
    public record QcFailedDrillRow(UUID scId, String scNumber, String pieceSerial, String operationName, Instant inspectedAt) {}
    public record PagedQcFailedDrillResponse(List<QcFailedDrillRow> items, int page, int size, long totalElements) {}
}
