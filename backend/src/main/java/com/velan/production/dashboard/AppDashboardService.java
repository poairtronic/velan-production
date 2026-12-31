package com.velan.production.dashboard;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.velan.production.execution.internal.application.DelayQueryService;
import com.velan.production.shared.error.NotFoundException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AppDashboardService {

    public static final Set<String> VALID_METRIC_KEYS = Set.of(
            "active-scs",
            "waiting-material",
            "waiting-hall",
            "sched-to-submit",
            "qc-pass-rate",
            "vendor-ops",
            "final-stage-packed",
            "delivered",
            "overdue-jobs",
            "quarantined-pieces",
            "overdue-vendor-dcs"
    );

    private final NamedParameterJdbcTemplate jdbc;
    private final DelayQueryService delayQueryService;
    private final int vendorOverdueDays;
    private final Cache<String, AppDashboardResponse> cache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(30))
            .maximumSize(10)
            .build();

    public AppDashboardService(
            ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider,
            ObjectProvider<DelayQueryService> delayQueryServiceProvider,
            @Value("${app.dashboard.vendor-overdue-days:7}") int vendorOverdueDays) {
        this.jdbc = jdbcProvider != null ? jdbcProvider.getIfAvailable() : null;
        this.delayQueryService = delayQueryServiceProvider != null ? delayQueryServiceProvider.getIfAvailable() : null;
        this.vendorOverdueDays = Math.max(1, vendorOverdueDays);
    }

    @Transactional(readOnly = true)
    public AppDashboardResponse getAppDashboard(boolean refresh) {
        if (!refresh) {
            AppDashboardResponse cached = cache.getIfPresent("APP");
            if (cached != null) {
                return cached;
            }
        }
        AppDashboardResponse fresh = computeAppDashboard();
        cache.put("APP", fresh);
        return fresh;
    }

    private AppDashboardResponse computeAppDashboard() {
        int activeScs = queryInt("SELECT COUNT(*) FROM sc_headers WHERE status = 'ACTIVE'");
        int waitingMaterialPieces = queryInt("SELECT COUNT(*) FROM pieces p JOIN sc_headers sh ON sh.id = p.sc_id WHERE sh.status = 'DRAFT_INTAKE'");
        int waitingHallCount = queryInt("""
                SELECT COUNT(*) FROM piece_operations po
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                WHERE po.status = 'WAITING' AND (CASE
                    WHEN po.route_type IS NOT NULL THEN po.route_type
                    WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                    WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                    ELSE o.kind
                END) <> 'VENDOR'
                """);
        int openExceptions = queryInt("SELECT COUNT(*) FROM qc_exceptions WHERE status = 'OPEN'");
        int vendorAtVendor = queryInt("SELECT COUNT(*) FROM vendor_dc_trackers WHERE status IN ('NOT_RECEIVED', 'PARTIAL')");
        int overdueVendorDcs = queryInt("SELECT COUNT(*) FROM vendor_dc_trackers WHERE status IN ('NOT_RECEIVED', 'PARTIAL') AND (DATE(NOW() AT TIME ZONE 'Asia/Kolkata') - DATE(created_at AT TIME ZONE 'Asia/Kolkata')) > :days",
                new MapSqlParameterSource("days", vendorOverdueDays));
        int packedToday = queryInt("SELECT COUNT(*) FROM sc_headers WHERE status = 'PACKED' AND DATE(updated_at AT TIME ZONE 'Asia/Kolkata') = DATE(NOW() AT TIME ZONE 'Asia/Kolkata')");
        int deliveredToday = queryInt("SELECT COUNT(*) FROM sc_headers WHERE status = 'DELIVERED' AND DATE(updated_at AT TIME ZONE 'Asia/Kolkata') = DATE(NOW() AT TIME ZONE 'Asia/Kolkata')");
        int deliveredTotal = queryInt("SELECT COUNT(*) FROM sc_headers WHERE status = 'DELIVERED'");
        int overdueJobs = delayQueryService != null ? delayQueryService.getSummary().delayedPieceOperationCount() : 0;

        List<StageCount> topStages = jdbc.query("""
                SELECT o.name AS op_name, COUNT(*) AS cnt
                FROM piece_operations po
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                WHERE po.status = 'WAITING' AND (CASE
    WHEN po.route_type IS NOT NULL THEN po.route_type
    WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
    WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
    ELSE o.kind
END) <> 'VENDOR'
                GROUP BY o.name
                ORDER BY cnt DESC
                LIMIT 5
                """, new MapSqlParameterSource(),
                (rs, i) -> new StageCount(AppDashboardMetrics.inHouseStageLabel(rs.getString("op_name")), rs.getInt("cnt")));

        return new AppDashboardResponse(
                Instant.now(),
                waitingHallCount,
                waitingMaterialPieces,
                new ActTodayBlock(overdueJobs, waitingMaterialPieces, openExceptions, overdueVendorDcs),
                new CardsBlock(activeScs, waitingMaterialPieces, waitingHallCount, topStages, 0.0, 0, 0.0, openExceptions, vendorAtVendor, overdueVendorDcs, packedToday, deliveredToday, deliveredTotal),
                new PipelineBlock(activeScs, packedToday, deliveredTotal));
    }

    @Transactional(readOnly = true)
    public PagedScProgressResponse getScProgress(int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 50);
        List<ScProgressRow> rows = jdbc.query("""
                SELECT sh.id AS sc_id,
                       sh.sc_number,
                       COALESCE(po_hdr.po_number, '') AS customer_name,
                       COALESCE(po_hdr.po_number, '') AS po_number,
                       COUNT(p.id) AS total_pieces,
                       COUNT(p.id) FILTER (WHERE p.status = 'COMPLETED') AS completed_pieces
                FROM sc_headers sh
                LEFT JOIN purchase_orders po_hdr ON po_hdr.id = sh.po_id
                LEFT JOIN pieces p ON p.sc_id = sh.id
                WHERE sh.status = 'ACTIVE'
                GROUP BY sh.id, sh.sc_number, po_hdr.po_number
                ORDER BY sh.sc_number ASC
                LIMIT :limit OFFSET :offset
                """, new MapSqlParameterSource().addValue("limit", safeSize).addValue("offset", safePage * safeSize),
                (rs, i) -> {
                    long total = rs.getLong("total_pieces");
                    long completed = rs.getLong("completed_pieces");
                    return new ScProgressRow(
                            rs.getObject("sc_id", UUID.class),
                            rs.getString("sc_number"),
                            rs.getString("customer_name"),
                            rs.getString("po_number"),
                            completed,
                            total,
                            AppDashboardMetrics.progressPercent(completed, total),
                            false);
                });
        int totalElements = queryInt("SELECT COUNT(*) FROM sc_headers WHERE status = 'ACTIVE'");
        return new PagedScProgressResponse(rows, safePage, safeSize, totalElements);
    }

    @Transactional(readOnly = true)
    public PagedDrillResponse drill(String metricKey, int page, int size) {
        if (metricKey == null || !VALID_METRIC_KEYS.contains(metricKey)) {
            throw new NotFoundException("Unknown dashboard metricKey: " + metricKey);
        }
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        if ("overdue-jobs".equals(metricKey) && delayQueryService != null) {
            DelayQueryService.PagedDelayResponse res = delayQueryService.listPieceOperations(
                    null, null, null, null, "OPEN", null, null, safePage, safeSize);
            List<DrillRow> items = res.items().stream()
                    .map(r -> new DrillRow(
                            r.scId(), r.scNumber(), r.customerName(), r.poNumber(),
                            r.productName(), r.serialNumber(),
                            "VENDOR".equals(r.routeType()) ? r.operationName() : AppDashboardMetrics.inHouseStageLabel(r.operationName()),
                            r.delayState(), r.waitingRoomEnteredAt(), r.daysOver() + "d over"))
                    .toList();
            return new PagedDrillResponse(metricKey, items, safePage, safeSize, res.totalElements());
        }
        return new PagedDrillResponse(metricKey, List.of(), safePage, safeSize, 0);
    }

    private int queryInt(String sql) {
        return queryInt(sql, new MapSqlParameterSource());
    }

    private int queryInt(String sql, MapSqlParameterSource params) {
        if (jdbc == null) return 0;
        Integer val = jdbc.queryForObject(sql, params, Integer.class);
        return val != null ? val : 0;
    }

    public record StageCount(String stageLabel, int count) {}
    public record ActTodayBlock(int overdueJobs, int waitingForMaterial, int quarantinedPieces, int overdueVendorDcs) {}
    public record CardsBlock(
            int activeScs, int waitingMaterialPieces, int waitingHallCount, List<StageCount> topStages,
            double avgSchedToSubmitHours, int schedToSubmitSamples, double qcPassRate, int openExceptions,
            int vendorAtVendor, int overdueVendorDcs, int packedToday, int deliveredToday, int deliveredTotal) {}
    public record PipelineBlock(int inProductionScs, int packedScs, int deliveredScs) {}
    public record AppDashboardResponse(
            Instant generatedAt, int waitingQueueCount, int rmIntakeAttentionCount,
            ActTodayBlock actToday, CardsBlock cards, PipelineBlock pipeline) {}
    public record ScProgressRow(
            UUID scId, String scNumber, String customerName, String poNumber,
            long completedPieces, long totalPieces, int progressPercent, boolean delayed) {}
    public record PagedScProgressResponse(List<ScProgressRow> items, int page, int size, int totalElements) {}
    public record DrillRow(
            UUID scId, String scNumber, String customerName, String poNumber,
            String productName, String pieceSerial, String operationLabel, String status, Instant sinceAt, String detail) {}
    public record PagedDrillResponse(String metricKey, List<DrillRow> items, int page, int size, int totalElements) {}
}
