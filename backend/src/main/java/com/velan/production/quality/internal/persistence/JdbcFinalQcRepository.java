package com.velan.production.quality.internal.persistence;

import com.velan.production.quality.internal.application.FinalQcRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class JdbcFinalQcRepository implements FinalQcRepository {

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public JdbcFinalQcRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this(jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null);
    }

    public JdbcFinalQcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public boolean hasPassedFinalQc(UUID scId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sc_final_qc_inspections WHERE sc_id = ? AND decision = 'PASSED'",
                Integer.class,
                scId
        );
        return count != null && count > 0;
    }

    @Override
    public UUID insertInspection(UUID scId, UUID inspectorId, String decision, String notes, Instant inspectedAt) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO sc_final_qc_inspections (id, sc_id, inspector_id, decision, notes, inspected_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                id,
                scId,
                inspectorId,
                decision,
                notes,
                Timestamp.from(inspectedAt)
        );
        return id;
    }

    @Override
    public List<FinalQcInspectionRow> findHistoryByScId(UUID scId) {
        return jdbcTemplate.query(
                """
                SELECT id, sc_id, inspector_id, decision, notes, inspected_at
                FROM sc_final_qc_inspections
                WHERE sc_id = ?
                ORDER BY inspected_at DESC
                """,
                (rs, rowNum) -> new FinalQcInspectionRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("sc_id", UUID.class),
                        rs.getObject("inspector_id", UUID.class),
                        rs.getString("decision"),
                        rs.getString("notes"),
                        rs.getTimestamp("inspected_at").toInstant()
                ),
                scId
        );
    }
}
