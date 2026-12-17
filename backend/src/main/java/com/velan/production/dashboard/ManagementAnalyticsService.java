package com.velan.production.dashboard;

import com.velan.production.execution.internal.application.DelayQueryService;
import com.velan.production.report.ReportCatalogWorkbookBuilder;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ManagementAnalyticsService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private final NamedParameterJdbcTemplate jdbc;
    private final DelayQueryService delayQueryService;
    private final int vendorOverdueDays;

    public ManagementAnalyticsService(
            NamedParameterJdbcTemplate jdbc,
            DelayQueryService delayQueryService,
            @Value("${app.dashboard.vendor-overdue-days:7}") int vendorOverdueDays) {
        this.jdbc = jdbc;
        this.delayQueryService = delayQueryService;
        this.vendorOverdueDays = Math.max(1, vendorOverdueDays);
    }

    @Transactional(readOnly = true)
    public LookupsResponse getLookups() {
        List<LookupOption> pos = jdbc.query("SELECT DISTINCT po_number AS id, po_number AS label FROM sc_headers WHERE po_number IS NOT NULL ORDER BY po_number",
                (rs, i) -> new LookupOption(rs.getString("id"), rs.getString("label")));
        List<LookupOption> scs = jdbc.query("SELECT id::text AS id, sc_number AS label FROM sc_headers ORDER BY sc_number",
                (rs, i) -> new LookupOption(rs.getString("id"), rs.getString("label")));
        List<LookupOption> products = jdbc.query("SELECT id::text AS id, name AS label FROM products ORDER BY name",
                (rs, i) -> new LookupOption(rs.getString("id"), rs.getString("label")));
        List<LookupOption> operations = jdbc.query("SELECT id::text AS id, name AS label FROM operations WHERE active = TRUE ORDER BY name",
                (rs, i) -> new LookupOption(rs.getString("id"), rs.getString("label")));
        List<LookupOption> machines = jdbc.query("SELECT id::text AS id, name AS label FROM machines WHERE active = TRUE ORDER BY name",
                (rs, i) -> new LookupOption(rs.getString("id"), rs.getString("label")));
        List<LookupOption> operators = jdbc.query("SELECT id::text AS id, name AS label FROM users WHERE active = TRUE ORDER BY name",
                (rs, i) -> new LookupOption(rs.getString("id"), rs.getString("label")));
        List<LookupOption> vendors = jdbc.query("SELECT id::text AS id, name AS label FROM vendors WHERE active = TRUE ORDER BY name",
                (rs, i) -> new LookupOption(rs.getString("id"), rs.getString("label")));
        List<LookupOption> stages = operations.stream()
                .map(o -> new LookupOption(o.id(), AppDashboardMetrics.inHouseStageLabel(o.label())))
                .toList();
        return new LookupsResponse(pos, scs, products, operations, machines, operators, vendors, stages);
    }

    @Transactional(readOnly = true)
    public AnalyticsSummaryResponse getSummary(LocalDate fromDate, LocalDate toDate, String scId) {
        LocalDate end = toDate != null ? toDate : LocalDate.now(IST);
        LocalDate start = fromDate != null ? fromDate : end.minusDays(6);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("startDate", java.sql.Date.valueOf(start))
                .addValue("endDate", java.sql.Date.valueOf(end))
                .addValue("days", vendorOverdueDays);

        long scsPacked = queryLong("SELECT COUNT(*) FROM sc_headers WHERE status = 'PACKED' AND packed_at IS NOT NULL AND DATE(packed_at AT TIME ZONE 'Asia/Kolkata') BETWEEN :startDate AND :endDate", params);
        Double avgCycle = jdbc.queryForObject(
                "SELECT COALESCE(ROUND(AVG(EXTRACT(EPOCH FROM (packed_at - created_at)) / 86400.0)::numeric, 1), 0) FROM sc_headers WHERE packed_at IS NOT NULL AND DATE(packed_at AT TIME ZONE 'Asia/Kolkata') BETWEEN :startDate AND :endDate",
                params, Double.class);
        long productsFinalStage = queryLong("SELECT COUNT(*) FROM sc_headers WHERE status = 'ACTIVE'", params);

        var delaySummary = delayQueryService.getSummary();
        long delayedScs = delaySummary.delayedScCount();

        List<DelayRow> delays = delayQueryService.listDelayedScs(null, null, null, null, "OPEN", start, end).stream()
                .limit(20)
                .map(d -> new DelayRow(d.scId().toString(), d.scNumber(), d.worstOperationName(), d.maxDaysOver()))
                .toList();

        List<StageCount> waitingHall = jdbc.query("""
                SELECT o.name AS op_name, COUNT(*) AS cnt
                FROM piece_operations po
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                WHERE po.status = 'WAITING'
                GROUP BY o.name
                ORDER BY cnt DESC
                """, (rs, i) -> new StageCount(AppDashboardMetrics.inHouseStageLabel(rs.getString("op_name")), rs.getLong("cnt")));

        long opsCompleted = queryLong("SELECT COUNT(*) FROM piece_operations WHERE submitted_at IS NOT NULL AND DATE(submitted_at AT TIME ZONE 'Asia/Kolkata') BETWEEN :startDate AND :endDate", params);
        long qcPass = queryLong("SELECT COUNT(*) FROM qc_inspections WHERE decision = 'PASS' AND DATE(inspected_at AT TIME ZONE 'Asia/Kolkata') BETWEEN :startDate AND :endDate", params);
        long qcFail = queryLong("SELECT COUNT(*) FROM qc_inspections WHERE decision = 'FAIL' AND DATE(inspected_at AT TIME ZONE 'Asia/Kolkata') BETWEEN :startDate AND :endDate", params);
        double qcPassRate = AppDashboardMetrics.passRate(qcPass, qcPass + qcFail);
        long vendorOpen = queryLong("SELECT COUNT(*) FROM vendor_dc_trackers WHERE status IN ('NOT_RECEIVED','PARTIAL')", params);
        long vendorOverdue = queryLong("SELECT COUNT(*) FROM vendor_dc_trackers WHERE status IN ('NOT_RECEIVED','PARTIAL') AND (DATE(NOW() AT TIME ZONE 'Asia/Kolkata') - DATE(created_at AT TIME ZONE 'Asia/Kolkata')) > :days", params);

        return new AnalyticsSummaryResponse(
                Instant.now(),
                scsPacked,
                avgCycle != null ? avgCycle : 0.0,
                delayedScs,
                productsFinalStage,
                delays,
                waitingHall,
                opsCompleted,
                qcPassRate,
                qcFail,
                vendorOpen,
                vendorOverdue
        );
    }

    @Transactional(readOnly = true)
    public List<DrillRow> getDrill(String target, int page, int size) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("limit", size)
                .addValue("offset", (long) page * size);
        return switch (target) {
            case "scs-packed", "cycle-time", "final-stage" -> jdbc.query("""
                    SELECT id AS sc_id, sc_number, status, COALESCE(packed_at::text, created_at::text) AS detail
                    FROM sc_headers
                    ORDER BY created_at DESC
                    LIMIT :limit OFFSET :offset
                    """, params, (rs, i) -> new DrillRow(
                    rs.getObject("sc_id", UUID.class),
                    rs.getString("sc_number"),
                    rs.getString("detail"),
                    rs.getString("status")));
            case "vendor" -> jdbc.query("""
                    SELECT sc_id, dc_number AS sc_number, COALESCE(status, '') AS status, created_at::text AS detail
                    FROM vendor_dc_trackers
                    ORDER BY created_at DESC
                    LIMIT :limit OFFSET :offset
                    """, params, (rs, i) -> new DrillRow(
                    rs.getObject("sc_id", UUID.class),
                    rs.getString("sc_number"),
                    rs.getString("detail"),
                    rs.getString("status")));
            default -> List.of();
        };
    }

    public byte[] exportDrill(String target) throws IOException {
        List<String> headers = List.of("SC No", "Detail", "Status");
        List<List<String>> rows = getDrill(target, 0, 500).stream()
                .map(r -> List.of(r.scNumber(), r.detail(), r.status()))
                .toList();
        return ReportCatalogWorkbookBuilder.buildWorkbook("analytics-" + target, headers, rows);
    }

    private long queryLong(String sql, MapSqlParameterSource params) {
        Long val = jdbc.queryForObject(sql, params, Long.class);
        return val != null ? val : 0L;
    }

    public record LookupOption(String id, String label) {}
    public record LookupsResponse(List<LookupOption> pos, List<LookupOption> scs, List<LookupOption> products,
                                  List<LookupOption> operations, List<LookupOption> machines,
                                  List<LookupOption> operators, List<LookupOption> vendors, List<LookupOption> stages) {}
    public record DelayRow(String scId, String scNumber, String operationName, long daysOver) {}
    public record StageCount(String stageLabel, long count) {}
    public record AnalyticsSummaryResponse(
            Instant generatedAt,
            long scsPacked,
            double avgCycleDays,
            long delayedScs,
            long productsFinalStage,
            List<DelayRow> delays,
            List<StageCount> waitingHall,
            long opsCompleted,
            double qcPassRate,
            long qcRejections,
            long vendorOpen,
            long vendorOverdue) {}
    public record DrillRow(UUID scId, String scNumber, String detail, String status) {}
}
