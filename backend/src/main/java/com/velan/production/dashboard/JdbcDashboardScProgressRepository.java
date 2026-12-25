package com.velan.production.dashboard;

import com.velan.production.dashboard.ScProgressDashboardDtos.ProductProgressItem;
import com.velan.production.dashboard.ScProgressDashboardDtos.ReadinessMissingItem;
import com.velan.production.dashboard.ScProgressDashboardDtos.ScProgressItem;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of {@link DashboardScProgressRepository} (5 fixed queries).
 */
@Repository
public class JdbcDashboardScProgressRepository implements DashboardScProgressRepository {

    private final ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider;

    public JdbcDashboardScProgressRepository(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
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
    public List<ScProgressItem> findScProgress(DashboardFilter filter, int limit, int offset) {
        String sql = """
                SELECT sh.id AS sc_id,
                       sh.sc_number,
                       sh.status AS sc_status,
                       COALESCE(scs.lifecycle_stage, 'BUILDING') AS lifecycle_stage,
                       scs.delivered_at,
                       COALESCE(op_stats.resolved_ops, 0) AS resolved_ops,
                       COALESCE(op_stats.total_ops, 0) AS total_ops,
                       (
                           sh.status = 'ACTIVE'
                           AND COALESCE(scs.lifecycle_stage, 'BUILDING') <> 'DELIVERED'
                           AND scs.delivered_at IS NULL
                           AND COALESCE(piece_stats.total_pieces, 0) > 0
                           AND COALESCE(piece_stats.unfinished_pieces, 0) > 0
                           AND COALESCE(piece_stats.max_unresolved_ops, 0) <= 2
                       ) AS near_complete
                FROM sc_headers sh
                LEFT JOIN sc_completion_summaries scs ON scs.sc_id = sh.id
                LEFT JOIN (
                    SELECT p.sc_id,
                           COUNT(*) FILTER (WHERE po.status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN')) AS resolved_ops,
                           COUNT(*) FILTER (WHERE po.status NOT IN ('SUPERSEDED', 'CANCELLED')) AS total_ops
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id AND p.sc_id = po.sc_id
                    WHERE p.status NOT IN ('SCRAPPED', 'REJECTED', 'CANCELLED')
                    GROUP BY p.sc_id
                ) op_stats ON op_stats.sc_id = sh.id
                LEFT JOIN (
                    SELECT p.sc_id,
                           COUNT(DISTINCT p.id) AS total_pieces,
                           COUNT(DISTINCT p.id) FILTER (WHERE p.status <> 'COMPLETED') AS unfinished_pieces,
                           MAX(COALESCE(unres.cnt, 0)) FILTER (WHERE p.status <> 'COMPLETED') AS max_unresolved_ops
                    FROM pieces p
                    LEFT JOIN (
                        SELECT piece_id, COUNT(*) AS cnt
                        FROM piece_operations
                        WHERE status NOT IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'SUPERSEDED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'CANCELLED')
                        GROUP BY piece_id
                    ) unres ON unres.piece_id = p.id
                    WHERE p.status NOT IN ('SCRAPPED', 'REJECTED', 'CANCELLED')
                    GROUP BY p.sc_id
                ) piece_stats ON piece_stats.sc_id = sh.id
                WHERE sh.status IN ('ACTIVE', 'ARCHIVED')
                  AND (CAST(:scId AS uuid) IS NULL OR sh.id = :scId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                ORDER BY sh.sc_number ASC
                LIMIT :limit OFFSET :offset
                """;
        return jdbc().query(sql, commonParams(filter, limit, offset), (rs, rowNum) -> {
            long resolved = rs.getLong("resolved_ops");
            long total = rs.getLong("total_ops");
            double pct = total == 0 ? 0.0 : (resolved * 100.0) / total;
            Timestamp del = rs.getTimestamp("delivered_at");
            return new ScProgressItem(
                    rs.getObject("sc_id", UUID.class),
                    rs.getString("sc_number"),
                    rs.getString("sc_status"),
                    rs.getString("lifecycle_stage"),
                    del == null ? null : del.toInstant(),
                    resolved,
                    total,
                    pct,
                    rs.getBoolean("near_complete"));
        });
    }

    @Override
    public List<ProductProgressItem> findProductProgress(DashboardFilter filter, int limit, int offset) {
        String sql = """
                SELECT sp.id AS sc_product_id,
                       sp.sc_id,
                       sh.sc_number,
                       sp.product_id,
                       pr.name AS product_name,
                       sp.packed_at,
                       COALESCE(op_stats.resolved_ops, 0) AS resolved_ops,
                       COALESCE(op_stats.total_ops, 0) AS total_ops
                FROM sc_products sp
                JOIN sc_headers sh ON sh.id = sp.sc_id
                JOIN products pr ON pr.id = sp.product_id
                LEFT JOIN (
                    SELECT p.sc_product_id,
                           COUNT(*) FILTER (WHERE po.status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN')) AS resolved_ops,
                           COUNT(*) FILTER (WHERE po.status NOT IN ('SUPERSEDED', 'CANCELLED')) AS total_ops
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id AND p.sc_id = po.sc_id
                    WHERE p.status NOT IN ('SCRAPPED', 'REJECTED', 'CANCELLED')
                    GROUP BY p.sc_product_id
                ) op_stats ON op_stats.sc_product_id = sp.id
                WHERE sh.status IN ('ACTIVE', 'ARCHIVED')
                  AND (CAST(:scId AS uuid) IS NULL OR sp.sc_id = :scId)
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = :productId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                ORDER BY sh.sc_number ASC, pr.name ASC
                LIMIT :limit OFFSET :offset
                """;
        return jdbc().query(sql, commonParams(filter, limit, offset), (rs, rowNum) -> {
            long resolved = rs.getLong("resolved_ops");
            long total = rs.getLong("total_ops");
            double pct = total == 0 ? 0.0 : (resolved * 100.0) / total;
            Timestamp packed = rs.getTimestamp("packed_at");
            return new ProductProgressItem(
                    rs.getObject("sc_product_id", UUID.class),
                    rs.getObject("sc_id", UUID.class),
                    rs.getString("sc_number"),
                    rs.getObject("product_id", UUID.class),
                    rs.getString("product_name"),
                    packed == null ? null : packed.toInstant(),
                    resolved,
                    total,
                    pct);
        });
    }

    @Override
    public List<ReadinessMissingItem> findMissingTemplate(DashboardFilter filter, int limit, int offset) {
        return findMissing(filter, limit, offset,
                "NOT EXISTS (SELECT 1 FROM sc_product_template_steps pts WHERE pts.sc_product_id = sp.id AND pts.sc_id = sp.sc_id)");
    }

    @Override
    public List<ReadinessMissingItem> findMissingDrawing(DashboardFilter filter, int limit, int offset) {
        return findMissing(filter, limit, offset,
                "NOT EXISTS (SELECT 1 FROM drawing_documents dd WHERE dd.sc_product_id = sp.id AND dd.sc_id = sp.sc_id)");
    }

    @Override
    public List<ReadinessMissingItem> findMissingTolerance(DashboardFilter filter, int limit, int offset) {
        return findMissing(filter, limit, offset,
                "NOT EXISTS (SELECT 1 FROM sc_product_step_parameters psp WHERE psp.sc_product_id = sp.id AND psp.sc_id = sp.sc_id)");
    }

    private List<ReadinessMissingItem> findMissing(DashboardFilter filter, int limit, int offset, String missingPredicate) {
        String sql = """
                SELECT sp.id AS sc_product_id,
                       sp.sc_id,
                       sh.sc_number,
                       sp.product_id,
                       pr.name AS product_name
                FROM sc_products sp
                JOIN sc_headers sh ON sh.id = sp.sc_id
                JOIN products pr ON pr.id = sp.product_id
                WHERE sh.status = 'ACTIVE'
                  AND""" + " " + missingPredicate + "\n" + """
                  AND (CAST(:scId AS uuid) IS NULL OR sp.sc_id = :scId)
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = :productId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                ORDER BY sh.sc_number ASC, pr.name ASC
                LIMIT :limit OFFSET :offset
                """;
        return jdbc().query(sql, commonParams(filter, limit, offset), (rs, rowNum) -> new ReadinessMissingItem(
                rs.getObject("sc_product_id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getString("sc_number"),
                rs.getObject("product_id", UUID.class),
                rs.getString("product_name")));
    }

    private static MapSqlParameterSource commonParams(DashboardFilter filter, int limit, int offset) {
        return new MapSqlParameterSource()
                .addValue("scId", filter.scId(), Types.OTHER)
                .addValue("productId", filter.productId(), Types.OTHER)
                .addValue("poId", filter.poId(), Types.OTHER)
                .addValue("limit", limit)
                .addValue("offset", offset);
    }
}
