package com.velan.production.shared.audit;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC data access for audit_logs (append-only for business operations; retention purge >= 30 days).
 * Only classes in shared.audit may access this repository.
 */
@Repository
class AuditLogRepository {

    private final JdbcTemplate jdbcTemplate;

    AuditLogRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    void insert(
            UUID id,
            UUID scId,
            String requestId,
            UUID actorId,
            String actorRole,
            String action,
            String entityType,
            String entityId,
            String detailsJson,
            Instant createdAt) {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        jdbcTemplate.update("""
                INSERT INTO audit_logs
                    (id, sc_id, request_id, actor_id, actor_role, action, entity_type, entity_id, details, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                """,
                id,
                scId,
                requestId,
                actorId,
                actorRole,
                action,
                entityType,
                entityId,
                detailsJson,
                Timestamp.from(createdAt));
    }

    void insertBatch(List<AuditLogRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        jdbcTemplate.batchUpdate("""
                INSERT INTO audit_logs
                    (id, sc_id, request_id, actor_id, actor_role, action, entity_type, entity_id, details, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                """,
                new org.springframework.jdbc.core.BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(java.sql.PreparedStatement ps, int i) throws java.sql.SQLException {
                        AuditLogRow r = rows.get(i);
                        ps.setObject(1, r.id());
                        if (r.scId() != null) {
                            ps.setObject(2, r.scId());
                        } else {
                            ps.setNull(2, java.sql.Types.OTHER);
                        }
                        ps.setString(3, r.requestId());
                        ps.setObject(4, r.actorId());
                        ps.setString(5, r.actorRole());
                        ps.setString(6, r.action());
                        ps.setString(7, r.entityType());
                        ps.setString(8, r.entityId());
                        ps.setString(9, r.detailsJson());
                        ps.setTimestamp(10, Timestamp.from(r.createdAt()));
                    }

                    @Override
                    public int getBatchSize() {
                        return rows.size();
                    }
                });
    }

    record AuditLogRow(
            UUID id,
            UUID scId,
            String requestId,
            UUID actorId,
            String actorRole,
            String action,
            String entityType,
            String entityId,
            String detailsJson,
            Instant createdAt) {
    }

    List<AuditQueryService.AuditRecord> query(String sql, Object[] args) {
        if (jdbcTemplate == null) {
            return List.of();
        }
        return jdbcTemplate.query(sql, (rs, rowNum) -> new AuditQueryService.AuditRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getString("request_id"),
                rs.getObject("actor_id", UUID.class),
                rs.getString("actor_role"),
                rs.getString("action"),
                rs.getString("entity_type"),
                rs.getString("entity_id"),
                rs.getString("details"),
                rs.getTimestamp("created_at").toInstant()
        ), args);
    }

    List<AuditQueryService.AuditRecord> queryEnriched(String sql, Object[] args) {
        if (jdbcTemplate == null) {
            return List.of();
        }
        return jdbcTemplate.query(sql, (rs, rowNum) -> new AuditQueryService.AuditRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getString("request_id"),
                rs.getObject("actor_id", UUID.class),
                rs.getString("actor_role"),
                rs.getString("actor_name"),
                rs.getString("actor_login"),
                rs.getObject("department_id", UUID.class),
                rs.getString("department_code"),
                rs.getString("department_name"),
                rs.getString("action"),
                rs.getString("entity_type"),
                rs.getString("entity_id"),
                rs.getString("details"),
                rs.getTimestamp("created_at").toInstant()
        ), args);
    }

    long count(String sql, Object[] args) {
        if (jdbcTemplate == null) {
            return 0L;
        }
        Long total = jdbcTemplate.queryForObject(sql, Long.class, args);
        return total == null ? 0L : total;
    }

    List<String> queryStrings(String sql) {
        if (jdbcTemplate == null) {
            return List.of();
        }
        return jdbcTemplate.queryForList(sql, String.class);
    }

    List<AuditQueryService.DepartmentFacet> queryDepartments() {
        if (jdbcTemplate == null) {
            return List.of();
        }
        return jdbcTemplate.query("""
                SELECT id, code, name
                FROM departments
                ORDER BY name ASC
                """,
                (rs, rowNum) -> new AuditQueryService.DepartmentFacet(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("name")));
    }

    int deleteBefore(Instant cutoff) {
        if (jdbcTemplate == null || cutoff == null) {
            return 0;
        }
        return jdbcTemplate.update(
                "DELETE FROM audit_logs WHERE created_at < ?",
                Timestamp.from(cutoff));
    }
}
