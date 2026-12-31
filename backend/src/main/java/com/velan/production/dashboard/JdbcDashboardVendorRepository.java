package com.velan.production.dashboard;

import com.velan.production.dashboard.VendorDashboardDtos.AttentionItem;
import com.velan.production.dashboard.VendorDashboardDtos.ReturnAwaitingQcItem;
import com.velan.production.dashboard.VendorDashboardDtos.VendorDcItem;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of {@link DashboardVendorRepository} (3 fixed queries).
 */
@Repository
public class JdbcDashboardVendorRepository implements DashboardVendorRepository {

    private final ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider;

    public JdbcDashboardVendorRepository(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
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
    public List<VendorDcItem> findOpenDcItems(DashboardFilter filter, int limit, int offset) {
        String sql = """
                SELECT vdt.id AS dc_id,
                       vdt.dc_number,
                       vdt.status AS dc_status,
                       v.id AS vendor_id,
                       v.code AS vendor_code,
                       v.name AS vendor_name,
                       vdt.sc_id,
                       sh.sc_number,
                       sp.product_id,
                       pr.name AS product_name,
                       o.id AS operation_id,
                       o.code AS operation_code,
                       vdt.quantity_sent,
                       COALESCE(tagged.cnt, 0) AS tagged_count,
                       GREATEST(vdt.quantity_sent - COALESCE(tagged.cnt, 0), 0) AS untagged_at_vendor,
                       (vdt.quantity_sent > COALESCE(eligible.cnt, 0)) AS capacity_conflict
                FROM vendor_dc_trackers vdt
                JOIN vendors v ON v.id = vdt.vendor_id
                JOIN sc_headers sh ON sh.id = vdt.sc_id
                LEFT JOIN piece_operations po ON po.vendor_dc_tracker_id = vdt.id AND po.sc_id = vdt.sc_id
                LEFT JOIN pieces p ON p.id = po.piece_id AND p.sc_id = po.sc_id
                LEFT JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                LEFT JOIN products pr ON pr.id = sp.product_id
                LEFT JOIN sc_product_template_steps pts ON pts.id = po.snapshot_step_id AND pts.sc_id = po.sc_id
                LEFT JOIN operations o ON o.id = pts.operation_id
                LEFT JOIN (
                    SELECT vendor_dc_tracker_id, COUNT(*) AS cnt
                    FROM piece_operations
                    WHERE vendor_dc_tracker_id IS NOT NULL
                    GROUP BY vendor_dc_tracker_id
                ) tagged ON tagged.vendor_dc_tracker_id = vdt.id
                LEFT JOIN (
                    SELECT sc_id, COUNT(*) AS cnt
                    FROM pieces
                    WHERE status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED')
                    GROUP BY sc_id
                ) eligible ON eligible.sc_id = vdt.sc_id
                WHERE vdt.status IN (:openStates)
                  AND (CAST(:scId AS uuid) IS NULL OR vdt.sc_id = :scId)
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = :productId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                GROUP BY vdt.id, vdt.dc_number, vdt.status, v.id, v.code, v.name,
                         vdt.sc_id, sh.sc_number, sp.product_id, pr.name,
                         o.id, o.code, vdt.quantity_sent, tagged.cnt, eligible.cnt
                ORDER BY vdt.dc_number ASC
                LIMIT :limit OFFSET :offset
                """;
        MapSqlParameterSource params = commonParams(filter, limit, offset)
                .addValue("openStates", VendorDcStatus.OPEN_STATES.stream().map(s -> s.name()).toList());
        return jdbc().query(sql, params, (rs, rowNum) -> new VendorDcItem(
                rs.getObject("dc_id", UUID.class),
                rs.getString("dc_number"),
                rs.getString("dc_status"),
                rs.getObject("vendor_id", UUID.class),
                rs.getString("vendor_code"),
                rs.getString("vendor_name"),
                rs.getObject("sc_id", UUID.class),
                rs.getString("sc_number"),
                rs.getObject("product_id", UUID.class),
                rs.getString("product_name"),
                rs.getObject("operation_id", UUID.class),
                rs.getString("operation_code"),
                rs.getInt("quantity_sent"),
                rs.getLong("tagged_count"),
                rs.getLong("untagged_at_vendor"),
                rs.getBoolean("capacity_conflict")));
    }

    @Override
    public List<ReturnAwaitingQcItem> findReturnsAwaitingQc(DashboardFilter filter, int limit, int offset) {
        String sql = """
                SELECT po.id AS piece_operation_id,
                       p.id AS piece_id,
                       p.serial_number,
                       p.sc_id,
                       sh.sc_number,
                       sp.product_id,
                       pr.name AS product_name,
                       o.id AS operation_id,
                       o.code AS operation_code,
                       vdt.id AS dc_id,
                       vdt.dc_number,
                       po.status AS op_status
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id AND p.sc_id = po.sc_id
                JOIN sc_headers sh ON sh.id = p.sc_id
                JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN sc_product_template_steps pts ON pts.id = po.snapshot_step_id AND pts.sc_id = po.sc_id
                JOIN operations o ON o.id = pts.operation_id
                JOIN vendor_dc_trackers vdt ON vdt.id = po.vendor_dc_tracker_id AND vdt.sc_id = po.sc_id
                WHERE (CASE
    WHEN po.route_type IS NOT NULL THEN po.route_type
    WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
    WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
    ELSE o.kind
END) = 'VENDOR'
                  AND po.status IN ('QC_PENDING', 'QC_IN_PROGRESS')
                  AND (CAST(:scId AS uuid) IS NULL OR p.sc_id = :scId)
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = :productId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                ORDER BY sh.sc_number ASC, p.serial_number ASC
                LIMIT :limit OFFSET :offset
                """;
        return jdbc().query(sql, commonParams(filter, limit, offset), (rs, rowNum) -> new ReturnAwaitingQcItem(
                rs.getObject("piece_operation_id", UUID.class),
                rs.getObject("piece_id", UUID.class),
                rs.getString("serial_number"),
                rs.getObject("sc_id", UUID.class),
                rs.getString("sc_number"),
                rs.getObject("product_id", UUID.class),
                rs.getString("product_name"),
                rs.getObject("operation_id", UUID.class),
                rs.getString("operation_code"),
                rs.getObject("dc_id", UUID.class),
                rs.getString("dc_number"),
                rs.getString("op_status")));
    }

    @Override
    public List<AttentionItem> findOpenAttentionItems(DashboardFilter filter, int limit, int offset) {
        String sql = """
                SELECT vdt.id,
                       vdt.sc_id,
                       vdt.dc_number,
                       'CAPACITY_CONFLICT' AS reason_code,
                       'OPEN' AS status
                FROM vendor_dc_trackers vdt
                LEFT JOIN (
                    SELECT sc_id, COUNT(*) AS cnt
                    FROM pieces
                    WHERE status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED')
                    GROUP BY sc_id
                ) eligible ON eligible.sc_id = vdt.sc_id
                WHERE vdt.status IN (:openStates)
                  AND vdt.quantity_sent > COALESCE(eligible.cnt, 0)
                  AND (CAST(:scId AS uuid) IS NULL OR vdt.sc_id = :scId)
                ORDER BY vdt.created_at DESC
                LIMIT :limit OFFSET :offset
                """;
        MapSqlParameterSource params = commonParams(filter, limit, offset)
                .addValue("openStates", VendorDcStatus.OPEN_STATES.stream().map(s -> s.name()).toList());
        return jdbc().query(sql, params, (rs, rowNum) -> new AttentionItem(
                rs.getObject("id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getString("dc_number"),
                rs.getString("reason_code"),
                rs.getString("status")));
    }

    private static MapSqlParameterSource commonParams(DashboardFilter filter, int limit, int offset) {
        return new MapSqlParameterSource()
                .addValue("scId", filter.scId(), java.sql.Types.OTHER)
                .addValue("productId", filter.productId(), java.sql.Types.OTHER)
                .addValue("poId", filter.poId(), java.sql.Types.OTHER)
                .addValue("limit", limit)
                .addValue("offset", offset);
    }
}
