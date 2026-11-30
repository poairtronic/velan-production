package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.engineering.internal.domain.ChecklistRecord;
import com.velan.production.engineering.internal.domain.ChecklistRepository;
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
public class JdbcChecklistRepository implements ChecklistRepository {

    private static final String TABLE = "checklists";
    private static final String SELECT_COLUMNS =
            "c.id, c.code, c.name, c.description, c.active, "
                    + "COALESCE(oc.cnt, 0) AS usage_count, "
                    + "COALESCE(cp.cnt, 0) AS parameter_count, "
                    + "c.created_at, c.updated_at";
    private static final String FROM_CLAUSE =
            "checklists c "
                    + "LEFT JOIN (SELECT checklist_id, COUNT(*) AS cnt FROM operation_checklists GROUP BY checklist_id) oc "
                    + "ON oc.checklist_id = c.id "
                    + "LEFT JOIN (SELECT checklist_id, COUNT(*) AS cnt FROM checklist_parameters GROUP BY checklist_id) cp "
                    + "ON cp.checklist_id = c.id";
    private static final List<String> SEARCH_COLUMNS = List.of("c.code", "c.name");
    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "code", "c.code",
            "name", "c.name",
            "createdAt", "c.created_at",
            "updatedAt", "c.updated_at");

    private static final RowMapper<ChecklistRecord> ROW_MAPPER = (rs, rowNum) -> new ChecklistRecord(
            MasterDataQuerySupport.readUuid(rs, "id"),
            rs.getString("code"),
            rs.getString("name"),
            rs.getString("description"),
            rs.getBoolean("active"),
            rs.getLong("usage_count"),
            rs.getLong("parameter_count"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant());

    private final JdbcTemplate jdbcTemplate;

    public JdbcChecklistRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public PageQuery.PageResult<ChecklistRecord> findPage(PageQuery pageQuery, Boolean active, String q) {
        return MasterDataQuerySupport.queryPage(
                jdbcTemplate,
                SELECT_COLUMNS,
                FROM_CLAUSE,
                "c.active",
                SEARCH_COLUMNS,
                SORT_COLUMNS,
                "c.code ASC, c.id ASC",
                pageQuery,
                active,
                q,
                ROW_MAPPER);
    }

    @Override
    public Optional<ChecklistRecord> findById(UUID id) {
        if (jdbcTemplate == null || id == null) {
            return Optional.empty();
        }
        List<ChecklistRecord> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE + " WHERE c.id = ?",
                ROW_MAPPER,
                id);
        return rows.stream().findFirst();
    }

    @Override
    public boolean existsByCodeIgnoreCase(String code) {
        return MasterDataQuerySupport.existsByCodeIgnoreCase(jdbcTemplate, TABLE, code, null);
    }

    @Override
    public ChecklistRecord insert(UUID id, String code, String name, String description, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "INSERT INTO checklists (id, code, name, description, active, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, TRUE, ?, ?)",
                id, code, name, description, ts, ts);
        return new ChecklistRecord(id, code, name, description, true, 0L, 0L, now, now);
    }

    @Override
    public ChecklistRecord update(UUID id, String name, String description, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "UPDATE checklists SET name = ?, description = ?, updated_at = ? WHERE id = ?",
                name, description, ts, id);
        return findById(id).orElseThrow();
    }

    @Override
    public ChecklistRecord updateActive(UUID id, boolean active, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "UPDATE checklists SET active = ?, updated_at = ? WHERE id = ?",
                active, ts, id);
        return findById(id).orElseThrow();
    }
}
