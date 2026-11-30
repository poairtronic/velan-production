package com.velan.production.execution.internal.infrastructure;

import com.velan.production.execution.internal.domain.MachineRecord;
import com.velan.production.execution.internal.domain.MachineRepository;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcMachineRepository implements MachineRepository {

    private static final String TABLE = "machines";
    private static final String SELECT_COLUMNS =
            "m.id, m.code, m.name, m.section_id, s.name AS section_name, m.active, "
                    + "COALESCE(om.cnt, 0) AS usage_count, m.created_at, m.updated_at";
    private static final String FROM_CLAUSE =
            "machines m "
                    + "LEFT JOIN sections s ON s.id = m.section_id "
                    + "LEFT JOIN (SELECT machine_id, COUNT(*) AS cnt FROM operation_machines GROUP BY machine_id) om "
                    + "ON om.machine_id = m.id";
    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "code", "m.code",
            "name", "m.name",
            "createdAt", "m.created_at",
            "updatedAt", "m.updated_at");

    private static final RowMapper<MachineRecord> ROW_MAPPER = (rs, rowNum) -> new MachineRecord(
            MasterDataQuerySupport.readUuid(rs, "id"),
            rs.getString("code"),
            rs.getString("name"),
            MasterDataQuerySupport.readUuid(rs, "section_id"),
            rs.getString("section_name"),
            rs.getBoolean("active"),
            rs.getLong("usage_count"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant());

    private final JdbcTemplate jdbcTemplate;

    public JdbcMachineRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public PageQuery.PageResult<MachineRecord> findPage(PageQuery pageQuery, Boolean active, UUID sectionId, String q) {
        if (jdbcTemplate == null) {
            return new PageQuery.PageResult<>(List.of(), pageQuery.page(), pageQuery.size(), 0L, 0);
        }

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (active != null) {
            where.append(" AND m.active = ?");
            params.add(active);
        }
        if (sectionId != null) {
            where.append(" AND m.section_id = ?");
            params.add(sectionId);
        }
        if (q != null && !q.isBlank()) {
            String pattern = "%" + escapeLike(q.trim().toLowerCase()) + "%";
            where.append(" AND (LOWER(m.code) LIKE ? ESCAPE '\\' OR LOWER(m.name) LIKE ? ESCAPE '\\')");
            params.add(pattern);
            params.add(pattern);
        }

        Long totalObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM machines m" + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        String orderBy = resolveOrderBy(pageQuery.sort());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageQuery.size());
        pageParams.add((long) pageQuery.page() * pageQuery.size());

        List<MachineRecord> items = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE + where
                        + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?",
                ROW_MAPPER,
                pageParams.toArray());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public Optional<MachineRecord> findById(UUID id) {
        if (jdbcTemplate == null || id == null) {
            return Optional.empty();
        }
        List<MachineRecord> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE + " WHERE m.id = ?",
                ROW_MAPPER,
                id);
        return rows.stream().findFirst();
    }

    @Override
    public boolean existsByCodeIgnoreCase(String code) {
        return MasterDataQuerySupport.existsByCodeIgnoreCase(jdbcTemplate, TABLE, code, null);
    }

    @Override
    public Optional<Boolean> findSectionActive(UUID sectionId) {
        if (jdbcTemplate == null || sectionId == null) {
            return Optional.empty();
        }
        List<Boolean> rows = jdbcTemplate.queryForList(
                "SELECT active FROM sections WHERE id = ?",
                Boolean.class,
                sectionId);
        return rows.stream().findFirst();
    }

    @Override
    public MachineRecord insert(UUID id, String code, String name, UUID sectionId, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "INSERT INTO machines (id, code, name, section_id, active, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, TRUE, ?, ?)",
                id, code, name, sectionId, ts, ts);
        return findById(id).orElseThrow();
    }

    @Override
    public MachineRecord update(UUID id, String name, UUID sectionId, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "UPDATE machines SET name = ?, section_id = ?, updated_at = ? WHERE id = ?",
                name, sectionId, ts, id);
        return findById(id).orElseThrow();
    }

    @Override
    public MachineRecord updateActive(UUID id, boolean active, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "UPDATE machines SET active = ?, updated_at = ? WHERE id = ?",
                active, ts, id);
        return findById(id).orElseThrow();
    }

    private static String resolveOrderBy(String sort) {
        if (sort == null || sort.isBlank()) {
            return "m.code ASC, m.id ASC";
        }
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        String column = SORT_COLUMNS.getOrDefault(field, "m.code");
        String direction = parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim()) ? "DESC" : "ASC";
        return column + " " + direction + ", m.id ASC";
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
