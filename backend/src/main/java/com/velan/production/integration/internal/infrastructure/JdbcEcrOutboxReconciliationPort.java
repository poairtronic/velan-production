package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrOutboxReconciliationPort;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class JdbcEcrOutboxReconciliationPort implements EcrOutboxReconciliationPort {

    private final NamedParameterJdbcTemplate jdbc;

    @Autowired
    JdbcEcrOutboxReconciliationPort(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
        this.jdbc = jdbcProvider.getIfAvailable();
    }

    JdbcEcrOutboxReconciliationPort(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<EcrOutboxSnapshot> findEcrOutboxSnapshots() {
        return jdbc.query("""
                SELECT id, aggregate_id, status, ecr_report_number, created_at
                FROM outbox_events
                WHERE aggregate_type = 'QC_EXCEPTION'
                  AND status IN ('PENDING', 'DEAD_LETTER', 'AMBIGUOUS_TIMEOUT', 'SENT')
                """, new MapSqlParameterSource(), (rs, i) -> {
            Timestamp ts = rs.getTimestamp("created_at");
            return new EcrOutboxSnapshot(
                    rs.getObject("id", UUID.class),
                    rs.getObject("aggregate_id", UUID.class),
                    rs.getString("status"),
                    rs.getString("ecr_report_number"),
                    ts != null ? ts.toInstant() : null);
        });
    }
}
