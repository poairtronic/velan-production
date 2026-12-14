package com.velan.production.dashboard;

import com.velan.production.dashboard.QualityDashboardDtos.DecisionWaitingItem;
import com.velan.production.dashboard.QualityDashboardDtos.DispositionItem;
import com.velan.production.dashboard.QualityDashboardDtos.OutOfToleranceItem;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of {@link DashboardQualityRepository} (4 fixed queries).
 */
@Repository
public class JdbcDashboardQualityRepository implements DashboardQualityRepository {

    private final ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider;

    public JdbcDashboardQualityRepository(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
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
    public List<OutOfToleranceItem> findOutOfToleranceItems(DashboardFilter filter, int limit, int offset) {
        String sql = """
                SELECT DISTINCT po.id AS piece_operation_id,
                       p.id AS piece_id,
                       p.serial_number,
                       p.sc_id,
                       sh.sc_number,
                       sp.product_id,
                       pr.name AS product_name,
                       o.id AS operation_id,
                       o.code AS operation_code
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id AND p.sc_id = po.sc_id
                JOIN sc_headers sh ON sh.id = p.sc_id
                JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN sc_product_template_steps pts ON pts.id = po.snapshot_step_id AND pts.sc_id = po.sc_id
                JOIN operations o ON o.id = pts.operation_id
                WHERE (
                    EXISTS (
                        SELECT 1 FROM operator_values ov
                        WHERE ov.piece_operation_id = po.id
                          AND ov.status = 'SUBMITTED'
                          AND ov.result = 'FAIL'
                          AND (CAST(:fromUtc AS timestamptz) IS NULL OR ov.submitted_at >= :fromUtc)
                          AND (CAST(:toUtc AS timestamptz) IS NULL OR ov.submitted_at < :toUtc)
                    )
                    OR EXISTS (
                        SELECT 1 FROM measurement_values mv
                        WHERE mv.piece_operation_id = po.id
                          AND mv.result = 'FAIL'
                          AND (CAST(:fromUtc AS timestamptz) IS NULL OR mv.recorded_at >= :fromUtc)
                          AND (CAST(:toUtc AS timestamptz) IS NULL OR mv.recorded_at < :toUtc)
                    )
                )
                  AND (CAST(:scId AS uuid) IS NULL OR p.sc_id = :scId)
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = :productId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                ORDER BY sh.sc_number ASC, p.serial_number ASC
                LIMIT :limit OFFSET :offset
                """;
        return jdbc().query(sql, historyParams(filter, limit, offset), (rs, rowNum) -> new OutOfToleranceItem(
                rs.getObject("piece_operation_id", UUID.class),
                rs.getObject("piece_id", UUID.class),
                rs.getString("serial_number"),
                rs.getObject("sc_id", UUID.class),
                rs.getString("sc_number"),
                rs.getObject("product_id", UUID.class),
                rs.getString("product_name"),
                rs.getObject("operation_id", UUID.class),
                rs.getString("operation_code")));
    }

    @Override
    public List<DecisionWaitingItem> findDecisionsWaiting(DashboardFilter filter, int limit, int offset) {
        String sql = """
                SELECT qe.id AS exception_id,
                       qe.piece_operation_id,
                       qe.piece_id,
                       p.serial_number,
                       qe.sc_id,
                       sh.sc_number,
                       qe.exception_type,
                       qe.raised_at
                FROM qc_exceptions qe
                JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                JOIN sc_headers sh ON sh.id = qe.sc_id
                JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                WHERE qe.status = 'OPEN'
                  AND (CAST(:scId AS uuid) IS NULL OR qe.sc_id = :scId)
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = :productId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                ORDER BY qe.raised_at ASC
                LIMIT :limit OFFSET :offset
                """;
        return jdbc().query(sql, commonParams(filter, limit, offset), (rs, rowNum) -> new DecisionWaitingItem(
                rs.getObject("exception_id", UUID.class),
                rs.getObject("piece_operation_id", UUID.class),
                rs.getObject("piece_id", UUID.class),
                rs.getString("serial_number"),
                rs.getObject("sc_id", UUID.class),
                rs.getString("sc_number"),
                rs.getString("exception_type"),
                rs.getTimestamp("raised_at").toInstant()));
    }

    @Override
    public List<DispositionItem> findDispositions(
            DashboardFilter filter, List<String> dispositions, int limit, int offset) {
        String sql = """
                SELECT pd.id AS disposition_id,
                       pd.piece_operation_id,
                       pd.piece_id,
                       p.serial_number,
                       pd.sc_id,
                       sh.sc_number,
                       pd.disposition,
                       pd.decided_at
                FROM pm_dispositions pd
                JOIN pieces p ON p.id = pd.piece_id AND p.sc_id = pd.sc_id
                JOIN sc_headers sh ON sh.id = pd.sc_id
                JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                WHERE pd.disposition IN (:dispositions)
                  AND (CAST(:fromUtc AS timestamptz) IS NULL OR pd.decided_at >= :fromUtc)
                  AND (CAST(:toUtc AS timestamptz) IS NULL OR pd.decided_at < :toUtc)
                  AND (CAST(:scId AS uuid) IS NULL OR pd.sc_id = :scId)
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = :productId)
                  AND (CAST(:poId AS uuid) IS NULL OR sh.po_id = :poId)
                ORDER BY pd.decided_at DESC
                LIMIT :limit OFFSET :offset
                """;
        MapSqlParameterSource params = historyParams(filter, limit, offset)
                .addValue("dispositions", dispositions);
        return jdbc().query(sql, params, (rs, rowNum) -> new DispositionItem(
                rs.getObject("disposition_id", UUID.class),
                rs.getObject("piece_operation_id", UUID.class),
                rs.getObject("piece_id", UUID.class),
                rs.getString("serial_number"),
                rs.getObject("sc_id", UUID.class),
                rs.getString("sc_number"),
                rs.getString("disposition"),
                rs.getTimestamp("decided_at").toInstant()));
    }

    private static MapSqlParameterSource commonParams(DashboardFilter filter, int limit, int offset) {
        return new MapSqlParameterSource()
                .addValue("scId", filter.scId(), Types.OTHER)
                .addValue("productId", filter.productId(), Types.OTHER)
                .addValue("poId", filter.poId(), Types.OTHER)
                .addValue("limit", limit)
                .addValue("offset", offset);
    }

    private static MapSqlParameterSource historyParams(DashboardFilter filter, int limit, int offset) {
        return commonParams(filter, limit, offset)
                .addValue("fromUtc", filter.fromInstantUtc() == null ? null : Timestamp.from(filter.fromInstantUtc()), Types.TIMESTAMP)
                .addValue("toUtc", filter.toExclusiveInstantUtc() == null ? null : Timestamp.from(filter.toExclusiveInstantUtc()), Types.TIMESTAMP);
    }
}
