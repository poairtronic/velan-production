package com.velan.production.iam.internal.infrastructure;

import com.velan.production.iam.internal.domain.SectionRecord;
import com.velan.production.iam.internal.domain.SectionRepository;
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
public class JdbcSectionRepository implements SectionRepository {

    private static final String TABLE = "sections";

    private static final RowMapper<SectionRecord> ROW_MAPPER = (rs, rowNum) -> new SectionRecord(
            JdbcMasterDataSupport.readUuid(rs, "id"),
            rs.getString("code"),
            rs.getString("name"),
            rs.getBoolean("active"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant());

    private final JdbcTemplate jdbcTemplate;

    public JdbcSectionRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public PageQuery.PageResult<SectionRecord> findPage(PageQuery pageQuery, Boolean active, String q) {
        return JdbcMasterDataSupport.queryPage(jdbcTemplate, TABLE, pageQuery, active, q, ROW_MAPPER);
    }

    @Override
    @Cacheable(cacheNames = CacheNames.SECTIONS, key = "#id", unless = "#result == null || #result.isEmpty()")
    public Optional<SectionRecord> findById(UUID id) {
        if (jdbcTemplate == null || id == null) {
            return Optional.empty();
        }
        List<SectionRecord> rows = jdbcTemplate.query(
                "SELECT id, code, name, active, created_at, updated_at FROM sections WHERE id = ?",
                ROW_MAPPER,
                id);
        return rows.stream().findFirst();
    }

    @Override
    public boolean existsByCode(String code, UUID excludeId) {
        return JdbcMasterDataSupport.existsByCode(jdbcTemplate, TABLE, code, excludeId);
    }

    @Override
    public SectionRecord insert(UUID id, String code, String name, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "INSERT INTO sections (id, code, name, active, created_at, updated_at) VALUES (?, ?, ?, TRUE, ?, ?)",
                id, code, name, ts, ts);
        return new SectionRecord(id, code, name, true, now, now);
    }

    @Override
    public SectionRecord update(UUID id, String code, String name, Instant now) {
        Timestamp ts = Timestamp.from(now);
        List<SectionRecord> rows = jdbcTemplate.query(
                "UPDATE sections SET code = ?, name = ?, updated_at = ? WHERE id = ? "
                        + "RETURNING id, code, name, active, created_at, updated_at",
                ROW_MAPPER,
                code, name, ts, id);
        return rows.getFirst();
    }

    @Override
    public SectionRecord updateActive(UUID id, boolean active, Instant now) {
        Timestamp ts = Timestamp.from(now);
        List<SectionRecord> rows = jdbcTemplate.query(
                "UPDATE sections SET active = ?, updated_at = ? WHERE id = ? "
                        + "RETURNING id, code, name, active, created_at, updated_at",
                ROW_MAPPER,
                active, ts, id);
        return rows.getFirst();
    }

    @Override
    public SectionBlockingCounts countBlockingReferences(UUID sectionId) {
        if (jdbcTemplate == null || sectionId == null) {
            return new SectionBlockingCounts(0L, 0L, 0L);
        }
        Long activeUsers = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM user_sections us
                JOIN users u ON u.id = us.user_id
                WHERE us.section_id = ? AND u.active = TRUE
                """, Long.class, sectionId);
        Long activeOperations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM operations WHERE section_id = ? AND active = TRUE",
                Long.class,
                sectionId);
        Long activeMachines = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM machines WHERE section_id = ? AND active = TRUE",
                Long.class,
                sectionId);
        return new SectionBlockingCounts(
                activeUsers == null ? 0L : activeUsers,
                activeOperations == null ? 0L : activeOperations,
                activeMachines == null ? 0L : activeMachines);
    }
}
