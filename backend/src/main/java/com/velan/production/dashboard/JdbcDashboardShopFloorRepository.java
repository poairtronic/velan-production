package com.velan.production.dashboard;

import com.velan.production.dashboard.ShopFloorAggregator.ActivePieceOpRow;
import com.velan.production.dashboard.ShopFloorAggregator.VendorStepKey;
import com.velan.production.dashboard.ShopFloorDtos.MachineLoadRow;
import com.velan.production.dashboard.ShopFloorDtos.OperatorLoadRow;
import com.velan.production.dashboard.ShopFloorDtos.TurnaroundSummary;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of {@link DashboardShopFloorRepository} using 5 fixed queries
 * (no per-piece queries).
 */
@Repository
public class JdbcDashboardShopFloorRepository implements DashboardShopFloorRepository {

    private final ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider;

    public JdbcDashboardShopFloorRepository(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
        this.jdbcProvider = jdbcProvider;
    }

    private NamedParameterJdbcTemplate jdbc() {
        NamedParameterJdbcTemplate template = jdbcProvider.getIfAvailable();
        if (template == null) {
            throw new IllegalStateException("NamedParameterJdbcTemplate is not available");
        }
        return template;
    }

    @Override
    public List<ActivePieceOpRow> findActivePiecesWithOperations(DashboardFilter filter) {
        String sql = """
                SELECT p.id AS piece_id,
                       p.status AS piece_status,
                       p.sc_product_id,
                       po.snapshot_step_id,
                       pts.step_order,
                       o.id AS operation_id,
                       o.code AS operation_code,
                       o.name AS operation_name,
                       CASE
    WHEN po.route_type IS NOT NULL THEN po.route_type
    WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
    WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
    ELSE o.kind
END AS effective_route,
                       po.status AS op_status,
                       po.scheduled_operator_id
                FROM pieces p
                JOIN sc_headers sh ON sh.id = p.sc_id
                JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                LEFT JOIN piece_operations po ON po.piece_id = p.id AND po.sc_id = p.sc_id
                LEFT JOIN sc_product_template_steps pts ON pts.id = po.snapshot_step_id AND pts.sc_id = po.sc_id
                LEFT JOIN operations o ON o.id = pts.operation_id
                WHERE p.status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED')
                  AND (CAST(:scId AS uuid) IS NULL OR p.sc_id = :scId)
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = :productId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                  AND (CAST(:sectionId AS uuid) IS NULL OR o.section_id = :sectionId)
                """;
        return jdbc().query(sql, commonParams(filter), (rs, rowNum) -> new ActivePieceOpRow(
                rs.getObject("piece_id", UUID.class),
                rs.getString("piece_status"),
                rs.getObject("sc_product_id", UUID.class),
                rs.getObject("snapshot_step_id", UUID.class),
                rs.getObject("step_order", Integer.class),
                rs.getObject("operation_id", UUID.class),
                rs.getString("operation_code"),
                rs.getString("operation_name"),
                rs.getString("effective_route"),
                rs.getString("op_status"),
                rs.getObject("scheduled_operator_id", UUID.class)));
    }

    @Override
    public Map<VendorStepKey, Long> findUntaggedOpenDcQuantities(DashboardFilter filter) {
        String sql = """
                SELECT p.sc_product_id,
                       po.snapshot_step_id,
                       SUM(GREATEST(vdt.quantity_sent - COALESCE(tagged.cnt, 0), 0)) AS untagged_qty
                FROM vendor_dc_trackers vdt
                JOIN sc_headers sh ON sh.id = vdt.sc_id
                JOIN piece_operations po ON po.vendor_dc_tracker_id = vdt.id AND po.sc_id = vdt.sc_id
                JOIN pieces p ON p.id = po.piece_id AND p.sc_id = po.sc_id
                JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                LEFT JOIN (
                    SELECT vendor_dc_tracker_id, COUNT(*) AS cnt
                    FROM piece_operations
                    WHERE vendor_dc_tracker_id IS NOT NULL
                    GROUP BY vendor_dc_tracker_id
                ) tagged ON tagged.vendor_dc_tracker_id = vdt.id
                WHERE vdt.status IN (:openStates)
                  AND (CAST(:scId AS uuid) IS NULL OR vdt.sc_id = :scId)
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = :productId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                GROUP BY p.sc_product_id, po.snapshot_step_id
                """;
        MapSqlParameterSource params = commonParams(filter)
                .addValue("openStates", VendorDcStatus.OPEN_STATES.stream().map(s -> s.name()).toList());
        Map<VendorStepKey, Long> result = new LinkedHashMap<>();
        jdbc().query(sql, params, rs -> {
            VendorStepKey key = new VendorStepKey(
                    rs.getObject("sc_product_id", UUID.class),
                    rs.getObject("snapshot_step_id", UUID.class));
            result.put(key, rs.getLong("untagged_qty"));
        });
        return result;
    }

    @Override
    public List<MachineLoadRow> findMachineLoads(DashboardFilter filter) {
        String sql = """
                SELECT m.id AS machine_id,
                       m.code AS machine_code,
                       m.name AS machine_name,
                       COUNT(*) FILTER (WHERE po.status = 'PENDING') AS pending_count,
                       COUNT(*) FILTER (WHERE po.status = 'OPENED') AS opened_count,
                       COUNT(*) AS total_load
                FROM piece_operations po
                JOIN machines m ON m.id = COALESCE(po.scheduled_machine_id, po.machine_id)
                JOIN pieces p ON p.id = po.piece_id AND p.sc_id = po.sc_id
                JOIN sc_headers sh ON sh.id = p.sc_id
                JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                WHERE po.status IN ('PENDING', 'OPENED')
                  AND p.status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED')
                  AND (CAST(:scId AS uuid) IS NULL OR p.sc_id = :scId)
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = :productId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                  AND (CAST(:sectionId AS uuid) IS NULL OR m.section_id = :sectionId)
                GROUP BY m.id, m.code, m.name
                ORDER BY total_load DESC, m.code ASC
                """;
        return jdbc().query(sql, commonParams(filter), (rs, rowNum) -> new MachineLoadRow(
                rs.getObject("machine_id", UUID.class),
                rs.getString("machine_code"),
                rs.getString("machine_name"),
                rs.getLong("pending_count"),
                rs.getLong("opened_count"),
                rs.getLong("total_load")));
    }

    @Override
    public List<OperatorLoadRow> findOperatorLoads(DashboardFilter filter, UUID operatorOnlyUserId) {
        String sql = """
                SELECT u.id AS operator_id,
                       u.name AS operator_name,
                       COUNT(*) FILTER (WHERE po.status = 'PENDING') AS pending_count,
                       COUNT(*) FILTER (WHERE po.status = 'OPENED') AS opened_count,
                       COUNT(*) AS total_load
                FROM piece_operations po
                JOIN users u ON u.id = po.scheduled_operator_id
                JOIN pieces p ON p.id = po.piece_id AND p.sc_id = po.sc_id
                JOIN sc_headers sh ON sh.id = p.sc_id
                JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                WHERE po.status IN ('PENDING', 'OPENED')
                  AND p.status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED')
                  AND (CAST(:operatorId AS uuid) IS NULL OR po.scheduled_operator_id = :operatorId)
                  AND (CAST(:scId AS uuid) IS NULL OR p.sc_id = :scId)
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = :productId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                GROUP BY u.id, u.name
                ORDER BY total_load DESC, u.name ASC
                """;
        MapSqlParameterSource params = commonParams(filter).addValue("operatorId", operatorOnlyUserId, Types.OTHER);
        return jdbc().query(sql, params, (rs, rowNum) -> new OperatorLoadRow(
                rs.getObject("operator_id", UUID.class),
                rs.getString("operator_name"),
                rs.getLong("pending_count"),
                rs.getLong("opened_count"),
                rs.getLong("total_load")));
    }

    @Override
    public TurnaroundSummary findTurnaroundSummary(DashboardFilter filter, UUID operatorOnlyUserId) {
        String sql = """
                SELECT COUNT(*) AS sample_count,
                       AVG(EXTRACT(EPOCH FROM (sub.latest_submitted_at - po.scheduled_at)) / 60.0) AS avg_minutes
                FROM piece_operations po
                JOIN (
                    SELECT piece_operation_id, MAX(submitted_at) AS latest_submitted_at
                    FROM operator_values
                    WHERE status = 'SUBMITTED' AND submitted_at IS NOT NULL
                    GROUP BY piece_operation_id
                ) sub ON sub.piece_operation_id = po.id
                JOIN pieces p ON p.id = po.piece_id AND p.sc_id = po.sc_id
                JOIN sc_headers sh ON sh.id = p.sc_id
                JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                WHERE po.scheduled_at IS NOT NULL
                  AND (CAST(:operatorId AS uuid) IS NULL OR po.scheduled_operator_id = :operatorId)
                  AND (CAST(:fromUtc AS timestamptz) IS NULL OR sub.latest_submitted_at >= :fromUtc)
                  AND (CAST(:toUtc AS timestamptz) IS NULL OR sub.latest_submitted_at < :toUtc)
                  AND (CAST(:scId AS uuid) IS NULL OR p.sc_id = :scId)
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = :productId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                """;
        MapSqlParameterSource params = commonParams(filter)
                .addValue("operatorId", operatorOnlyUserId, Types.OTHER)
                .addValue("fromUtc", filter.fromInstantUtc() == null ? null : Timestamp.from(filter.fromInstantUtc()), Types.TIMESTAMP)
                .addValue("toUtc", filter.toExclusiveInstantUtc() == null ? null : Timestamp.from(filter.toExclusiveInstantUtc()), Types.TIMESTAMP);
        return jdbc().queryForObject(sql, params, (rs, rowNum) -> new TurnaroundSummary(
                rs.getLong("sample_count"),
                rs.getObject("avg_minutes") == null ? null : rs.getDouble("avg_minutes")));
    }

    private static MapSqlParameterSource commonParams(DashboardFilter filter) {
        return new MapSqlParameterSource()
                .addValue("scId", filter.scId(), Types.OTHER)
                .addValue("productId", filter.productId(), Types.OTHER)
                .addValue("poId", filter.poId(), Types.OTHER)
                .addValue("sectionId", filter.sectionId(), Types.OTHER);
    }
}
