package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.engineering.internal.domain.UnitRecord;
import com.velan.production.engineering.internal.domain.UnitRepository;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcUnitRepository implements UnitRepository {

    private static final String TABLE = "units";
    private static final String SELECT_COLUMNS =
            "u.id, u.code, u.name, u.active, COALESCE(pc.usage_count, 0) AS usage_count, u.created_at, u.updated_at";
    private static final String FROM_CLAUSE =
            "units u LEFT JOIN (SELECT unit, COUNT(*) AS usage_count FROM parameters GROUP BY unit) pc ON pc.unit = u.code";
    private static final List<String> SEARCH_COLUMNS = List.of("u.code", "u.name");
    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "code", "u.code",
            "name", "u.name",
            "createdAt", "u.created_at",
            "updatedAt", "u.updated_at");

    private static final RowMapper<UnitRecord> ROW_MAPPER = (rs, rowNum) -> new UnitRecord(
            MasterDataQuerySupport.readUuid(rs, "id"),
            rs.getString("code"),
            rs.getString("name"),
            rs.getBoolean("active"),
            rs.getLong("usage_count"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant());

    private final JdbcTemplate jdbcTemplate;

    public JdbcUnitRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public PageQuery.PageResult<UnitRecord> findPage(PageQuery pageQuery, Boolean active, String q) {
        return MasterDataQuerySupport.queryPage(
                jdbcTemplate,
                SELECT_COLUMNS,
                FROM_CLAUSE,
                "u.active",
                SEARCH_COLUMNS,
                SORT_COLUMNS,
                "u.code ASC, u.id ASC",
                pageQuery,
                active,
                q,
                ROW_MAPPER);
    }

    @Override
    public Optional<UnitRecord> findById(UUID id) {
        if (jdbcTemplate == null || id == null) {
            return Optional.empty();
        }
        List<UnitRecord> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE + " WHERE u.id = ?",
                ROW_MAPPER,
                id);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<UnitRecord> findByCode(String code) {
        if (jdbcTemplate == null || code == null) {
            return Optional.empty();
        }
        List<UnitRecord> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE + " WHERE u.code = ?",
                ROW_MAPPER,
                code);
        return rows.stream().findFirst();
    }

    @Override
    public boolean existsByCode(String code) {
        return MasterDataQuerySupport.existsByCodeIgnoreCase(jdbcTemplate, TABLE, code, null);
    }

    @Override
    public UnitRecord insert(UUID id, String code, String name, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "INSERT INTO units (id, code, name, active, created_at, updated_at) VALUES (?, ?, ?, TRUE, ?, ?)",
                id, code, name, ts, ts);
        return new UnitRecord(id, code, name, true, 0L, now, now);
    }

    @Override
    public UnitRecord updateName(UUID id, String name, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "UPDATE units SET name = ?, updated_at = ? WHERE id = ?",
                name, ts, id);
        return findById(id).orElseThrow();
    }

    @Override
    public UnitRecord updateActive(UUID id, boolean active, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "UPDATE units SET active = ?, updated_at = ? WHERE id = ?",
                active, ts, id);
        return findById(id).orElseThrow();
    }
}
