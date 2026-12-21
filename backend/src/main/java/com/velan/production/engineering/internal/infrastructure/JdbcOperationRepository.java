package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.engineering.internal.domain.OperationKind;
import com.velan.production.engineering.internal.domain.OperationRecord;
import com.velan.production.engineering.internal.domain.OperationRepository;
import com.velan.production.engineering.internal.domain.OperationTemplateUsageRecord;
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
public class JdbcOperationRepository implements OperationRepository {

    private static final String TABLE = "operations";
    private static final String SELECT_COLUMNS =
            "o.id, o.code, o.name, o.section_id, s.name AS section_name, o.kind, o.active, "
                    + "COALESCE(pts.cnt, 0) AS usage_count, "
                    + "COALESCE(oc.cnt, 0) AS checklist_count, "
                    + "COALESCE(op.cnt, 0) AS direct_parameter_count, "
                    + "(COALESCE(ocp.cnt, 0) + COALESCE(op.cnt, 0)) AS effective_parameter_count, "
                    + "COALESCE(om.cnt, 0) AS machine_count, "
                    + "o.created_at, o.updated_at, o.target_days, "
                    + "o.operation_family_id, ofam.name AS operation_family_name";
    private static final String FROM_CLAUSE =
            "operations o "
                    + "LEFT JOIN sections s ON s.id = o.section_id "
                    + "LEFT JOIN operation_families ofam ON ofam.id = o.operation_family_id "
                    + "LEFT JOIN (SELECT operation_id, COUNT(DISTINCT template_id) AS cnt FROM process_template_steps WHERE operation_id IS NOT NULL GROUP BY operation_id) pts "
                    + "ON pts.operation_id = o.id "
                    + "LEFT JOIN (SELECT operation_id, COUNT(*) AS cnt FROM operation_checklists GROUP BY operation_id) oc "
                    + "ON oc.operation_id = o.id "
                    + "LEFT JOIN (SELECT operation_id, COUNT(*) AS cnt FROM operation_parameters GROUP BY operation_id) op "
                    + "ON op.operation_id = o.id "
                    + "LEFT JOIN (SELECT oc2.operation_id, COUNT(*) AS cnt FROM operation_checklists oc2 "
                    + "           JOIN checklist_parameters cp2 ON cp2.checklist_id = oc2.checklist_id "
                    + "           GROUP BY oc2.operation_id) ocp "
                    + "ON ocp.operation_id = o.id "
                    + "LEFT JOIN (SELECT operation_id, COUNT(*) AS cnt FROM operation_machines GROUP BY operation_id) om "
                    + "ON om.operation_id = o.id";
    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "code", "o.code",
            "name", "o.name",
            "kind", "o.kind",
            "createdAt", "o.created_at",
            "updatedAt", "o.updated_at");

    private static final RowMapper<OperationRecord> ROW_MAPPER = (rs, rowNum) -> new OperationRecord(
            MasterDataQuerySupport.readUuid(rs, "id"),
            rs.getString("code"),
            rs.getString("name"),
            MasterDataQuerySupport.readUuid(rs, "section_id"),
            rs.getString("section_name"),
            OperationKind.valueOf(rs.getString("kind")),
            rs.getBoolean("active"),
            rs.getLong("usage_count"),
            rs.getLong("checklist_count"),
            rs.getLong("direct_parameter_count"),
            rs.getLong("effective_parameter_count"),
            rs.getLong("machine_count"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant(),
            (Integer) rs.getObject("target_days"),
            MasterDataQuerySupport.readUuid(rs, "operation_family_id"),
            rs.getString("operation_family_name"));

    private final JdbcTemplate jdbcTemplate;

    public JdbcOperationRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public PageQuery.PageResult<OperationRecord> findPage(
            PageQuery pageQuery, Boolean active, UUID sectionId, OperationKind kind, String q) {
        return findPage(pageQuery, active, sectionId, kind, null, q);
    }

    @Override
    public PageQuery.PageResult<OperationRecord> findPage(
            PageQuery pageQuery, Boolean active, UUID sectionId, OperationKind kind, UUID operationFamilyId, String q) {
        if (jdbcTemplate == null) {
            return new PageQuery.PageResult<>(List.of(), pageQuery.page(), pageQuery.size(), 0L, 0);
        }

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (active != null) {
            where.append(" AND o.active = ?");
            params.add(active);
        }
        if (sectionId != null) {
            where.append(" AND o.section_id = ?");
            params.add(sectionId);
        }
        if (kind != null) {
            where.append(" AND o.kind = ?");
            params.add(kind.name());
        }
        if (operationFamilyId != null) {
            where.append(" AND o.operation_family_id = ?");
            params.add(operationFamilyId);
        }
        if (q != null && !q.isBlank()) {
            String pattern = "%" + escapeLike(q.trim().toLowerCase()) + "%";
            where.append(" AND (LOWER(o.code) LIKE ? ESCAPE '\\' OR LOWER(o.name) LIKE ? ESCAPE '\\')");
            params.add(pattern);
            params.add(pattern);
        }

        Long totalObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM operations o" + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        String orderBy = resolveOrderBy(pageQuery.sort());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageQuery.size());
        pageParams.add((long) pageQuery.page() * pageQuery.size());

        List<OperationRecord> items = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE + where
                        + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?",
                ROW_MAPPER,
                pageParams.toArray());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public Optional<OperationRecord> findById(UUID id) {
        if (jdbcTemplate == null || id == null) {
            return Optional.empty();
        }
        List<OperationRecord> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE + " WHERE o.id = ?",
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
    public Optional<Boolean> findOperationFamilyActive(UUID operationFamilyId) {
        if (jdbcTemplate == null || operationFamilyId == null) {
            return Optional.empty();
        }
        List<Boolean> rows = jdbcTemplate.queryForList(
                "SELECT active FROM operation_families WHERE id = ?",
                Boolean.class,
                operationFamilyId);
        return rows.stream().findFirst();
    }

    @Override
    public List<OperationTemplateUsageRecord> findUsedByTemplates(UUID operationId) {
        if (jdbcTemplate == null || operationId == null) {
            return List.of();
        }
        return jdbcTemplate.query(
                "SELECT DISTINCT pt.id, pt.code, pt.name, pt.active "
                        + "FROM process_template_steps pts "
                        + "JOIN process_templates pt ON pt.id = pts.template_id "
                        + "WHERE pts.operation_id = ? "
                        + "ORDER BY pt.code ASC, pt.id ASC",
                (rs, rowNum) -> new OperationTemplateUsageRecord(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getBoolean("active")),
                operationId);
    }

    @Override
    public OperationRecord insert(UUID id, String code, String name, UUID sectionId, OperationKind kind, Instant now) {
        return insert(id, code, name, sectionId, kind, null, now);
    }

    @Override
    public OperationRecord insert(
            UUID id, String code, String name, UUID sectionId, OperationKind kind, UUID operationFamilyId, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "INSERT INTO operations (id, code, name, section_id, kind, operation_family_id, active, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, TRUE, ?, ?)",
                id, code, name, sectionId, kind.name(), operationFamilyId, ts, ts);
        return findById(id).orElseThrow();
    }

    @Override
    public OperationRecord update(UUID id, String name, UUID sectionId, OperationKind kind, Instant now) {
        return update(id, name, sectionId, kind, null, now);
    }

    @Override
    public OperationRecord update(
            UUID id, String name, UUID sectionId, OperationKind kind, UUID operationFamilyId, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "UPDATE operations SET name = ?, section_id = ?, kind = ?, operation_family_id = ?, updated_at = ? WHERE id = ?",
                name, sectionId, kind.name(), operationFamilyId, ts, id);
        return findById(id).orElseThrow();
    }

    @Override
    public OperationRecord updateActive(UUID id, boolean active, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "UPDATE operations SET active = ?, updated_at = ? WHERE id = ?",
                active, ts, id);
        return findById(id).orElseThrow();
    }

    @Override
    public OperationRecord updateTargetDays(UUID id, Integer targetDays, Instant now) {
        jdbcTemplate.update(
                "UPDATE operations SET target_days = ?, updated_at = ? WHERE id = ?",
                targetDays,
                java.sql.Timestamp.from(now),
                id);
        return findById(id).orElseThrow();
    }

    @Override
    public int bulkUpdateTargetDays(List<UUID> ids, Integer targetDays, Instant now) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
        List<Object> params = new java.util.ArrayList<>(ids.size() + 2);
        params.add(targetDays);
        params.add(java.sql.Timestamp.from(now));
        params.addAll(ids);
        return jdbcTemplate.update(
                "UPDATE operations SET target_days = ?, updated_at = ? WHERE id IN (" + placeholders + ")",
                params.toArray());
    }

    private static String resolveOrderBy(String sort) {
        if (sort == null || sort.isBlank()) {
            return "o.code ASC, o.id ASC";
        }
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        String column = SORT_COLUMNS.getOrDefault(field, "o.code");
        String direction = parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim()) ? "DESC" : "ASC";
        return column + " " + direction + ", o.id ASC";
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
