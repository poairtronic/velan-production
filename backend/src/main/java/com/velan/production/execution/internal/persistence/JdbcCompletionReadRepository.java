package com.velan.production.execution.internal.persistence;

import com.velan.production.execution.internal.application.CompletionReadRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcCompletionReadRepository implements CompletionReadRepository {

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public JdbcCompletionReadRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this(jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null);
    }

    public JdbcCompletionReadRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<ScOverviewRow> findScOverview(UUID scId) {
        var rows = jdbcTemplate.query(
                """
                SELECT h.id AS sc_id,
                       h.sc_number,
                       h.status AS sc_status,
                       COALESCE(s.lifecycle_stage, 'BUILDING') AS lifecycle_stage,
                       COALESCE(s.total_sets, 0) AS total_sets,
                       COALESCE(s.completed_sets, 0) AS completed_sets,
                       COALESCE(s.pending_sets, 0) AS pending_sets,
                       s.production_completed_at
                FROM sc_headers h
                LEFT JOIN sc_completion_summaries s ON s.sc_id = h.id
                WHERE h.id = ?
                """,
                (rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("production_completed_at");
                    return new ScOverviewRow(
                            rs.getObject("sc_id", UUID.class),
                            rs.getString("sc_number"),
                            rs.getString("sc_status"),
                            rs.getString("lifecycle_stage"),
                            rs.getInt("total_sets"),
                            rs.getInt("completed_sets"),
                            rs.getInt("pending_sets"),
                            ts == null ? null : ts.toInstant()
                    );
                },
                scId
        );
        return rows.stream().findFirst();
    }

    @Override
    public List<ProductBreakdownRow> findProductBreakdown(UUID scId) {
        return jdbcTemplate.query(
                """
                SELECT sp.id AS sc_product_id,
                       sp.product_id,
                       pr.name AS product_name,
                       sp.quantity AS ordered_qty,
                       LEAST(sp.quantity, COUNT(p.id) FILTER (WHERE p.status = 'COMPLETED')) AS completed_pieces
                FROM sc_products sp
                JOIN products pr ON pr.id = sp.product_id
                LEFT JOIN pieces p ON p.sc_product_id = sp.id
                WHERE sp.sc_id = ?
                GROUP BY sp.id, sp.product_id, pr.name, sp.quantity
                ORDER BY pr.name
                """,
                (rs, rowNum) -> {
                    int ordered = rs.getInt("ordered_qty");
                    int completed = rs.getInt("completed_pieces");
                    return new ProductBreakdownRow(
                            rs.getObject("sc_product_id", UUID.class),
                            rs.getObject("product_id", UUID.class),
                            rs.getString("product_name"),
                            ordered,
                            completed,
                            Math.max(0, ordered - completed)
                    );
                },
                scId
        );
    }

    @Override
    public List<SetWorklistRow> findSetWorklist(UUID scId, Boolean completeOnly, int limit, int offset) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, set_code, set_name, is_independent_product, ordered_set_qty, completed_set_qty
                FROM sc_set_definitions
                WHERE sc_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(scId);
        if (Boolean.TRUE.equals(completeOnly)) {
            sql.append(" AND completed_set_qty = ordered_set_qty ");
        } else if (Boolean.FALSE.equals(completeOnly)) {
            sql.append(" AND completed_set_qty < ordered_set_qty ");
        }
        sql.append(" ORDER BY set_code LIMIT ? OFFSET ? ");
        params.add(limit);
        params.add(offset);

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> {
                    int ordered = rs.getInt("ordered_set_qty");
                    int completed = rs.getInt("completed_set_qty");
                    return new SetWorklistRow(
                            rs.getObject("id", UUID.class),
                            rs.getString("set_code"),
                            rs.getString("set_name"),
                            rs.getBoolean("is_independent_product"),
                            ordered,
                            completed,
                            Math.max(0, ordered - completed),
                            completed == ordered
                    );
                },
                params.toArray()
        );
    }

    @Override
    public List<PieceWorklistRow> findPieceWorklist(
            UUID scId, UUID scProductId, String status, int limit, int offset) {
        StringBuilder sql = new StringBuilder("""
                SELECT p.id AS piece_id,
                       p.serial_number,
                       p.sc_product_id,
                       pr.name AS product_name,
                       p.status,
                       p.is_replacement,
                       (SELECT COUNT(*) FROM piece_operations po WHERE po.piece_id = p.id AND po.status <> 'CANCELLED') AS total_required_ops,
                       (SELECT COUNT(*) FROM piece_operations po WHERE po.piece_id = p.id AND po.status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN')) AS accepted_terminal_ops,
                       (SELECT COUNT(*) FROM qc_exceptions qe WHERE qe.piece_id = p.id AND qe.status IN ('OPEN', 'DECIDED')) AS open_qc_exceptions,
                       (SELECT COUNT(*) FROM vendor_dc_trackers v WHERE v.sc_product_id = p.sc_product_id AND ((v.source = 'MANUAL' AND v.status IN ('NOT_RECEIVED', 'OPEN', 'PARTIAL')) OR (v.source = 'RM' AND (v.rm_return_status IS NULL OR v.rm_return_status <> 'RECEIVED')))) AS open_vendor_trackers
                FROM pieces p
                JOIN sc_products sp ON sp.id = p.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                WHERE p.sc_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(scId);
        if (scProductId != null) {
            sql.append(" AND p.sc_product_id = ? ");
            params.add(scProductId);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND p.status = ? ");
            params.add(status);
        }
        sql.append(" ORDER BY p.serial_number LIMIT ? OFFSET ? ");
        params.add(limit);
        params.add(offset);

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new PieceWorklistRow(
                        rs.getObject("piece_id", UUID.class),
                        rs.getString("serial_number"),
                        rs.getObject("sc_product_id", UUID.class),
                        rs.getString("product_name"),
                        rs.getString("status"),
                        rs.getBoolean("is_replacement"),
                        rs.getLong("total_required_ops"),
                        rs.getLong("accepted_terminal_ops"),
                        rs.getLong("open_qc_exceptions"),
                        rs.getLong("open_vendor_trackers")
                ),
                params.toArray()
        );
    }
}
