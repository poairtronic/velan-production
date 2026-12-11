package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrAttentionQueryPort;
import com.velan.production.integration.api.domain.AttentionReason;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.Timestamp;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Derived-on-read query (at most 2 SQL: count + paged rows) for {@code GET /api/v1/qc/exceptions/ecr-attention}.
 */
@Repository
public class JdbcEcrAttentionQueryRepository implements EcrAttentionQueryPort {

    private static final String FILTER_CLAUSE = """
            FROM qc_exceptions qe
            JOIN sc_headers sh ON sh.id = qe.sc_id
            LEFT JOIN purchase_orders pord ON pord.id = sh.po_id
            JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
            JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
            JOIN products pr ON pr.id = sp.product_id
            LEFT JOIN outbox_events o ON o.id = qe.ecr_outbox_event_id
            LEFT JOIN LATERAL (
                SELECT pd.disposition
                FROM pm_dispositions pd
                WHERE pd.qc_exception_id = qe.id
                ORDER BY pd.decided_at DESC, pd.id DESC
                LIMIT 1
            ) latest_disp ON TRUE
            WHERE qe.executed_at IS NOT NULL
              AND qe.status IN ('EXECUTED', 'RESOLVED')
              AND sh.status <> 'CANCELLED'
              AND COALESCE(latest_disp.disposition, '') <> 'CONTINUE'
              AND (
                    (qe.ecr_outbox_event_id IS NULL AND (pord.po_number IS NULL OR btrim(pord.po_number) = ''))
                    OR qe.ecr_status IN ('DEAD_LETTER', 'AMBIGUOUS_TIMEOUT')
              )
            """;

    private final ObjectProvider<JdbcTemplate> jdbcProvider;

    public JdbcEcrAttentionQueryRepository(ObjectProvider<JdbcTemplate> jdbcProvider) {
        this.jdbcProvider = Objects.requireNonNull(jdbcProvider, "jdbcProvider must not be null");
    }

    @Override
    public PageQuery.PageResult<EcrAttentionItem> findAttentionItems(int page, int size) {
        JdbcTemplate jdbc = jdbcProvider.getIfAvailable();
        if (jdbc == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        int safePage = Math.max(0, page);
        int safeSize = Math.min(200, Math.max(1, size));
        long offset = (long) safePage * safeSize;

        // SQL 1: Total count
        Long totalObj = jdbc.queryForObject("SELECT COUNT(*) " + FILTER_CLAUSE, Long.class);
        long total = totalObj != null ? totalObj : 0L;

        // SQL 2: Paged rows
        String dataSql = """
                SELECT qe.id AS exception_id,
                       CASE
                           WHEN qe.ecr_outbox_event_id IS NULL THEN 'MISSING_PO'
                           WHEN qe.ecr_status = 'DEAD_LETTER' THEN 'DEAD_LETTER'
                           ELSE 'AMBIGUOUS_TIMEOUT'
                       END AS attention_reason,
                       sh.sc_number,
                       pr.name AS product_name,
                       p.serial_number AS piece_serial,
                       latest_disp.disposition AS execution_type,
                       qe.executed_at,
                       qe.ecr_status,
                       o.last_error
                """ + FILTER_CLAUSE + """
                ORDER BY qe.executed_at ASC, qe.id ASC
                OFFSET ? LIMIT ?
                """;

        List<EcrAttentionItem> items = jdbc.query(
                dataSql,
                (rs, rowNum) -> {
                    Timestamp executedTs = rs.getTimestamp("executed_at");
                    return new EcrAttentionItem(
                            rs.getObject("exception_id", UUID.class),
                            AttentionReason.valueOf(rs.getString("attention_reason")),
                            rs.getString("sc_number"),
                            rs.getString("product_name"),
                            rs.getString("piece_serial"),
                            rs.getString("execution_type"),
                            executedTs != null ? executedTs.toInstant() : null,
                            rs.getString("ecr_status"),
                            rs.getString("last_error"));
                },
                offset,
                safeSize);

        int totalPages = total == 0 ? 0 : (int) ((total + safeSize - 1) / safeSize);
        return new PageQuery.PageResult<>(items, safePage, safeSize, total, totalPages);
    }
}
