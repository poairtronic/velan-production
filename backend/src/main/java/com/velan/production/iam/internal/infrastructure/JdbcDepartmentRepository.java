package com.velan.production.iam.internal.infrastructure;

import com.velan.production.iam.internal.domain.DepartmentRecord;
import com.velan.production.iam.internal.domain.DepartmentRepository;
import com.velan.production.shared.cache.CacheNames;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcDepartmentRepository implements DepartmentRepository {

    private static final String TABLE = "departments";

    private static final RowMapper<DepartmentRecord> ROW_MAPPER = (rs, rowNum) -> new DepartmentRecord(
            JdbcMasterDataSupport.readUuid(rs, "id"),
            rs.getString("code"),
            rs.getString("name"),
            rs.getBoolean("active"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant());

    private final JdbcTemplate jdbcTemplate;

    public JdbcDepartmentRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public PageQuery.PageResult<DepartmentRecord> findPage(PageQuery pageQuery, Boolean active, String q) {
        return JdbcMasterDataSupport.queryPage(jdbcTemplate, TABLE, pageQuery, active, q, ROW_MAPPER);
    }

    @Override
    @Cacheable(cacheNames = CacheNames.DEPARTMENTS, key = "#id", unless = "#result == null || #result.isEmpty()")
    public Optional<DepartmentRecord> findById(UUID id) {
        if (jdbcTemplate == null || id == null) {
            return Optional.empty();
        }
        List<DepartmentRecord> rows = jdbcTemplate.query(
                "SELECT id, code, name, active, created_at, updated_at FROM departments WHERE id = ?",
                ROW_MAPPER,
                id);
        return rows.stream().findFirst();
    }

    @Override
    public boolean existsByCode(String code, UUID excludeId) {
        return JdbcMasterDataSupport.existsByCode(jdbcTemplate, TABLE, code, excludeId);
    }

    @Override
    public DepartmentRecord insert(UUID id, String code, String name, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "INSERT INTO departments (id, code, name, active, created_at, updated_at) VALUES (?, ?, ?, TRUE, ?, ?)",
                id, code, name, ts, ts);
        return new DepartmentRecord(id, code, name, true, now, now);
    }

    @Override
    public DepartmentRecord update(UUID id, String code, String name, Instant now) {
        Timestamp ts = Timestamp.from(now);
        List<DepartmentRecord> rows = jdbcTemplate.query(
                "UPDATE departments SET code = ?, name = ?, updated_at = ? WHERE id = ? "
                        + "RETURNING id, code, name, active, created_at, updated_at",
                ROW_MAPPER,
                code, name, ts, id);
        return rows.getFirst();
    }

    @Override
    public DepartmentRecord updateActive(UUID id, boolean active, Instant now) {
        Timestamp ts = Timestamp.from(now);
        List<DepartmentRecord> rows = jdbcTemplate.query(
                "UPDATE departments SET active = ?, updated_at = ? WHERE id = ? "
                        + "RETURNING id, code, name, active, created_at, updated_at",
                ROW_MAPPER,
                active, ts, id);
        return rows.getFirst();
    }

    @Override
    public long countActiveUsers(UUID departmentId) {
        if (jdbcTemplate == null || departmentId == null) {
            return 0L;
        }
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE department_id = ? AND active = TRUE",
                Long.class,
                departmentId);
        return count == null ? 0L : count;
    }
}
