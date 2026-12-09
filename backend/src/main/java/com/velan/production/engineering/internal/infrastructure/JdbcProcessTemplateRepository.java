package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.engineering.internal.domain.OperationKind;
import com.velan.production.engineering.internal.domain.OperationValidationInfo;
import com.velan.production.engineering.internal.domain.ProcessTemplate;
import com.velan.production.engineering.internal.domain.ProcessTemplateRepository;
import com.velan.production.engineering.internal.domain.ProcessTemplateStatus;
import com.velan.production.engineering.internal.domain.ProcessTemplateStep;
import com.velan.production.engineering.internal.domain.ProcessTemplateStepViewRecord;
import com.velan.production.engineering.internal.domain.ProcessTemplateSummaryRecord;
import com.velan.production.engineering.internal.domain.TemplateNodeType;
import com.velan.production.engineering.internal.domain.TemplateUsageItemRecord;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcProcessTemplateRepository implements ProcessTemplateRepository {

    private static final String SELECT_COLUMNS =
            "pt.id, pt.code, pt.name, pt.description, pt.status, pt.active, pt.version, "
                    + "COALESCE(pts_agg.step_count, 0) AS step_count, "
                    + "COALESCE(sc_agg.usage_count, 0) AS usage_count, "
                    + "COALESCE(pts_agg.has_inactive_op, FALSE) AS needs_attention, "
                    + "pt.created_at, pt.updated_at";

    private static final String FROM_CLAUSE =
            "process_templates pt "
                    + "LEFT JOIN ("
                    + "    SELECT pts.template_id, "
                    + "           COUNT(*) AS step_count, "
                    + "           BOOL_OR(COALESCE(o.active, TRUE) = FALSE) AS has_inactive_op "
                    + "    FROM process_template_steps pts "
                    + "    LEFT JOIN operations o ON o.id = pts.operation_id "
                    + "    GROUP BY pts.template_id"
                    + ") pts_agg ON pts_agg.template_id = pt.id "
                    + "LEFT JOIN ("
                    + "    SELECT source_template_id, COUNT(DISTINCT sc_product_id) AS usage_count "
                    + "    FROM sc_product_template_steps "
                    + "    WHERE source_template_id IS NOT NULL "
                    + "    GROUP BY source_template_id"
                    + ") sc_agg ON sc_agg.source_template_id = pt.id";

    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "code", "pt.code",
            "name", "pt.name",
            "status", "pt.status",
            "createdAt", "pt.created_at",
            "updatedAt", "pt.updated_at");

    private static final RowMapper<ProcessTemplateSummaryRecord> SUMMARY_MAPPER = (rs, rowNum) ->
            new ProcessTemplateSummaryRecord(
                    MasterDataQuerySupport.readUuid(rs, "id"),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("description"),
                    ProcessTemplateStatus.valueOf(rs.getString("status")),
                    rs.getBoolean("active"),
                    rs.getLong("version"),
                    rs.getLong("step_count"),
                    rs.getLong("usage_count"),
                    rs.getBoolean("needs_attention"),
                    rs.getTimestamp("created_at").toInstant(),
                    rs.getTimestamp("updated_at").toInstant());

    private static final RowMapper<ProcessTemplateStepViewRecord> STEP_MAPPER = (rs, rowNum) ->
            new ProcessTemplateStepViewRecord(
                    MasterDataQuerySupport.readUuid(rs, "id"),
                    MasterDataQuerySupport.readUuid(rs, "template_id"),
                    rs.getInt("position"),
                    TemplateNodeType.valueOf(rs.getString("node_type")),
                    MasterDataQuerySupport.readUuid(rs, "operation_id"),
                    rs.getString("operation_code"),
                    rs.getString("operation_name"),
                    OperationKind.valueOf(rs.getString("operation_kind")),
                    MasterDataQuerySupport.readUuid(rs, "section_id"),
                    rs.getString("section_name"),
                    rs.getBoolean("operation_active"));

    private final JdbcTemplate jdbcTemplate;

    public JdbcProcessTemplateRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public PageQuery.PageResult<ProcessTemplateSummaryRecord> findPage(
            PageQuery pageQuery,
            ProcessTemplateStatus status,
            Boolean active,
            Boolean needsAttention,
            String q) {
        if (jdbcTemplate == null) {
            return new PageQuery.PageResult<>(List.of(), pageQuery.page(), pageQuery.size(), 0L, 0);
        }

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (status != null) {
            where.append(" AND pt.status = ?");
            params.add(status.name());
        }
        if (active != null) {
            where.append(" AND pt.active = ?");
            params.add(active);
        }
        if (needsAttention != null) {
            where.append(" AND COALESCE(pts_agg.has_inactive_op, FALSE) = ?");
            params.add(needsAttention);
        }
        if (q != null && !q.isBlank()) {
            String pattern = "%" + escapeLike(q.trim().toLowerCase()) + "%";
            where.append(" AND (LOWER(pt.code) LIKE ? ESCAPE '\\' OR LOWER(pt.name) LIKE ? ESCAPE '\\')");
            params.add(pattern);
            params.add(pattern);
        }

        String countSql = needsAttention != null
                ? "SELECT COUNT(*) FROM " + FROM_CLAUSE + where
                : "SELECT COUNT(*) FROM process_templates pt" + where;
        Long totalObj = jdbcTemplate.queryForObject(countSql, Long.class, params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        String orderBy = resolveOrderBy(pageQuery.sort());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageQuery.size());
        pageParams.add((long) pageQuery.page() * pageQuery.size());

        List<ProcessTemplateSummaryRecord> items = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE + where
                        + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?",
                SUMMARY_MAPPER,
                pageParams.toArray());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public Optional<ProcessTemplateSummaryRecord> findById(UUID id) {
        if (jdbcTemplate == null || id == null) {
            return Optional.empty();
        }
        List<ProcessTemplateSummaryRecord> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE + " WHERE pt.id = ?",
                SUMMARY_MAPPER,
                id);
        return rows.stream().findFirst();
    }

    @Override
    public List<ProcessTemplateStepViewRecord> findStepsByTemplateId(UUID templateId) {
        if (jdbcTemplate == null || templateId == null) {
            return List.of();
        }
        return jdbcTemplate.query(
                "SELECT pts.id, pts.template_id, pts.position, pts.node_type, pts.operation_id, "
                        + "o.code AS operation_code, o.name AS operation_name, o.kind AS operation_kind, "
                        + "o.section_id, s.name AS section_name, o.active AS operation_active "
                        + "FROM process_template_steps pts "
                        + "JOIN operations o ON o.id = pts.operation_id "
                        + "LEFT JOIN sections s ON s.id = o.section_id "
                        + "WHERE pts.template_id = ? "
                        + "ORDER BY pts.position ASC",
                STEP_MAPPER,
                templateId);
    }

    @Override
    public boolean existsByCodeIgnoreCase(String code, UUID excludeId) {
        return MasterDataQuerySupport.existsByCodeIgnoreCase(jdbcTemplate, "process_templates", code, excludeId);
    }

    @Override
    public boolean existsByNameIgnoreCase(String name, UUID excludeId) {
        if (jdbcTemplate == null || name == null || name.isBlank()) {
            return false;
        }
        String normalized = name.trim().toLowerCase();
        String sql = excludeId == null
                ? "SELECT COUNT(*) FROM process_templates WHERE LOWER(TRIM(name)) = ?"
                : "SELECT COUNT(*) FROM process_templates WHERE LOWER(TRIM(name)) = ? AND id <> ?";
        Long cnt = excludeId == null
                ? jdbcTemplate.queryForObject(sql, Long.class, normalized)
                : jdbcTemplate.queryForObject(sql, Long.class, normalized, excludeId);
        return cnt != null && cnt > 0;
    }

    @Override
    public boolean hasInProgressProducts(UUID templateId) {
        if (jdbcTemplate == null || templateId == null) {
            return false;
        }
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS ("
                        + "SELECT 1 FROM sc_products sp "
                        + "JOIN sc_headers sh ON sh.id = sp.sc_id "
                        + "WHERE sh.status IN ('DRAFT_INTAKE', 'ACTIVE') "
                        + "  AND EXISTS ("
                        + "      SELECT 1 FROM sc_product_template_steps s "
                        + "      WHERE s.sc_product_id = sp.id AND s.source_template_id = ?"
                        + "  ) "
                        + "  AND ("
                        + "      NOT EXISTS (SELECT 1 FROM pieces p WHERE p.sc_product_id = sp.id) "
                        + "      OR EXISTS (SELECT 1 FROM pieces p WHERE p.sc_product_id = sp.id AND p.status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED'))"
                        + "  )"
                        + ")",
                Boolean.class,
                templateId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public Map<UUID, OperationValidationInfo> findOperationValidationInfos(Set<UUID> operationIds) {
        if (jdbcTemplate == null || operationIds == null || operationIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", operationIds.stream().map(id -> "?").toList());
        String sql = "SELECT o.id, o.code, o.name, o.active, "
                + "(COALESCE(ocp.cnt, 0) + COALESCE(op.cnt, 0)) AS effective_parameter_count "
                + "FROM operations o "
                + "LEFT JOIN (SELECT operation_id, COUNT(*) AS cnt FROM operation_parameters GROUP BY operation_id) op "
                + "ON op.operation_id = o.id "
                + "LEFT JOIN (SELECT oc.operation_id, COUNT(*) AS cnt FROM operation_checklists oc "
                + "           JOIN checklist_parameters cp ON cp.checklist_id = oc.checklist_id "
                + "           GROUP BY oc.operation_id) ocp "
                + "ON ocp.operation_id = o.id "
                + "WHERE o.id IN (" + placeholders + ")";
        List<OperationValidationInfo> rows = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new OperationValidationInfo(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getBoolean("active"),
                        rs.getLong("effective_parameter_count")),
                operationIds.toArray());
        Map<UUID, OperationValidationInfo> map = new HashMap<>();
        for (OperationValidationInfo row : rows) {
            map.put(row.id(), row);
        }
        return map;
    }

    @Override
    public void insertTemplate(ProcessTemplate template) {
        jdbcTemplate.update(
                "INSERT INTO process_templates (id, code, name, description, status, active, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                template.id(),
                template.code(),
                template.name(),
                template.description(),
                template.status().name(),
                template.active(),
                template.version(),
                Timestamp.from(template.createdAt()),
                Timestamp.from(template.updatedAt()));
    }

    @Override
    public boolean updateTemplateWithVersion(ProcessTemplate updated, long expectedVersion) {
        int rows = jdbcTemplate.update(
                "UPDATE process_templates "
                        + "SET name = ?, description = ?, status = ?, active = ?, version = ?, updated_at = ? "
                        + "WHERE id = ? AND version = ?",
                updated.name(),
                updated.description(),
                updated.status().name(),
                updated.active(),
                updated.version(),
                Timestamp.from(updated.updatedAt()),
                updated.id(),
                expectedVersion);
        return rows == 1;
    }

    @Override
    public boolean bumpVersion(UUID templateId, long expectedVersion, Instant updatedAt) {
        int rows = jdbcTemplate.update(
                "UPDATE process_templates SET version = version + 1, updated_at = ? WHERE id = ? AND version = ?",
                Timestamp.from(updatedAt),
                templateId,
                expectedVersion);
        return rows == 1;
    }

    @Override
    public void replaceAllSteps(UUID templateId, List<ProcessTemplateStep> steps) {
        jdbcTemplate.update("DELETE FROM process_template_steps WHERE template_id = ?", templateId);
        if (steps.isEmpty()) {
            return;
        }
        List<Object[]> batchArgs = new ArrayList<>(steps.size());
        for (ProcessTemplateStep step : steps) {
            batchArgs.add(new Object[]{
                    step.id(),
                    step.templateId(),
                    step.position(),
                    step.nodeType().name(),
                    step.operationId()
            });
        }
        jdbcTemplate.batchUpdate(
                "INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) "
                        + "VALUES (?, ?, ?, ?, ?)",
                batchArgs);
    }

    @Override
    public void insertStepAtPosition(ProcessTemplateStep step) {
        // Shift existing steps >= position using a high positive offset to avoid UNIQUE (template_id, position) and CHECK (position >= 1) collisions
        jdbcTemplate.update(
                "UPDATE process_template_steps SET position = position + 1000001 "
                        + "WHERE template_id = ? AND position >= ?",
                step.templateId(),
                step.position());
        jdbcTemplate.update(
                "UPDATE process_template_steps SET position = position - 1000000 "
                        + "WHERE template_id = ? AND position >= 1000000",
                step.templateId());
        jdbcTemplate.update(
                "INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) "
                        + "VALUES (?, ?, ?, ?, ?)",
                step.id(),
                step.templateId(),
                step.position(),
                step.nodeType().name(),
                step.operationId());
    }

    @Override
    public void updateStepOperation(UUID templateId, UUID stepId, UUID operationId) {
        jdbcTemplate.update(
                "UPDATE process_template_steps SET operation_id = ? WHERE id = ? AND template_id = ?",
                operationId,
                stepId,
                templateId);
    }

    @Override
    public boolean deleteStepAndCompact(UUID templateId, UUID stepId) {
        Integer deletedPos = jdbcTemplate.query(
                "DELETE FROM process_template_steps WHERE id = ? AND template_id = ? RETURNING position",
                (rs, rowNum) -> rs.getInt("position"),
                stepId,
                templateId).stream().findFirst().orElse(null);
        if (deletedPos == null) {
            return false;
        }
        jdbcTemplate.update(
                "UPDATE process_template_steps SET position = position + 999999 "
                        + "WHERE template_id = ? AND position > ?",
                templateId,
                deletedPos);
        jdbcTemplate.update(
                "UPDATE process_template_steps SET position = position - 1000000 "
                        + "WHERE template_id = ? AND position >= 1000000",
                templateId);
        return true;
    }

    @Override
    public void reorderSteps(UUID templateId, List<UUID> orderedStepIds) {
        if (orderedStepIds.isEmpty()) {
            return;
        }
        jdbcTemplate.update(
                "UPDATE process_template_steps SET position = position + 1000000 WHERE template_id = ?",
                templateId);
        List<Object[]> batchArgs = new ArrayList<>(orderedStepIds.size());
        for (int i = 0; i < orderedStepIds.size(); i++) {
            batchArgs.add(new Object[]{i + 1, orderedStepIds.get(i), templateId});
        }
        jdbcTemplate.batchUpdate(
                "UPDATE process_template_steps SET position = ? WHERE id = ? AND template_id = ?",
                batchArgs);
    }

    @Override
    public PageQuery.PageResult<TemplateUsageItemRecord> findUsagePage(UUID templateId, PageQuery pageQuery) {
        if (jdbcTemplate == null || templateId == null) {
            return new PageQuery.PageResult<>(List.of(), pageQuery.page(), pageQuery.size(), 0L, 0);
        }
        String baseWhere =
                "FROM sc_products sp "
                        + "JOIN sc_headers sh ON sh.id = sp.sc_id "
                        + "JOIN products pr ON pr.id = sp.product_id "
                        + "WHERE EXISTS ("
                        + "    SELECT 1 FROM sc_product_template_steps s "
                        + "    WHERE s.sc_product_id = sp.id AND s.source_template_id = ?"
                        + ")";
        Long totalObj = jdbcTemplate.queryForObject("SELECT COUNT(*) " + baseWhere, Long.class, templateId);
        long total = totalObj == null ? 0L : totalObj;

        List<TemplateUsageItemRecord> items = jdbcTemplate.query(
                "SELECT sp.sc_id, sh.sc_number, sh.status AS sc_status, sp.id AS sc_product_id, "
                        + "sp.product_id, pr.name AS product_name, sp.quantity "
                        + baseWhere
                        + " ORDER BY sh.sc_number ASC, pr.name ASC LIMIT ? OFFSET ?",
                (rs, rowNum) -> new TemplateUsageItemRecord(
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        rs.getString("sc_status"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "product_id"),
                        rs.getString("product_name"),
                        rs.getInt("quantity")),
                templateId,
                pageQuery.size(),
                (long) pageQuery.page() * pageQuery.size());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public Map<String, Long> findUsageCountsByScStatus(UUID templateId) {
        if (jdbcTemplate == null || templateId == null) {
            return Map.of();
        }
        Map<String, Long> counts = new java.util.LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT sh.status AS sc_status, COUNT(DISTINCT sp.id) AS cnt "
                        + "FROM sc_products sp "
                        + "JOIN sc_headers sh ON sh.id = sp.sc_id "
                        + "WHERE EXISTS ("
                        + "    SELECT 1 FROM sc_product_template_steps s "
                        + "    WHERE s.sc_product_id = sp.id AND s.source_template_id = ?"
                        + ") "
                        + "GROUP BY sh.status "
                        + "ORDER BY sh.status ASC",
                rs -> {
                    counts.put(rs.getString("sc_status"), rs.getLong("cnt"));
                },
                templateId);
        return counts;
    }

    @Override
    public List<ProcessTemplateSummaryRecord> findSelectableTemplates() {
        if (jdbcTemplate == null) {
            return List.of();
        }
        return jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE
                        + " WHERE pt.status = 'ACTIVE' "
                        + "   AND COALESCE(pts_agg.step_count, 0) >= 1 "
                        + "   AND COALESCE(pts_agg.has_inactive_op, FALSE) = FALSE "
                        + " ORDER BY pt.name ASC",
                SUMMARY_MAPPER);
    }

    @Override
    public Map<UUID, List<ProcessTemplateStepViewRecord>> findStepsByTemplateIds(Set<UUID> templateIds) {
        if (jdbcTemplate == null || templateIds == null || templateIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", templateIds.stream().map(id -> "?").toList());
        List<ProcessTemplateStepViewRecord> rows = jdbcTemplate.query(
                "SELECT pts.id, pts.template_id, pts.position, pts.node_type, pts.operation_id, "
                        + "o.code AS operation_code, o.name AS operation_name, o.kind AS operation_kind, "
                        + "o.section_id, s.name AS section_name, o.active AS operation_active "
                        + "FROM process_template_steps pts "
                        + "JOIN operations o ON o.id = pts.operation_id "
                        + "LEFT JOIN sections s ON s.id = o.section_id "
                        + "WHERE pts.template_id IN (" + placeholders + ") "
                        + "ORDER BY pts.template_id, pts.position ASC",
                STEP_MAPPER,
                templateIds.toArray());
        Map<UUID, List<ProcessTemplateStepViewRecord>> map = new HashMap<>();
        for (ProcessTemplateStepViewRecord row : rows) {
            map.computeIfAbsent(row.templateId(), k -> new ArrayList<>()).add(row);
        }
        return map;
    }

    private static String resolveOrderBy(String sort) {
        if (sort == null || sort.isBlank()) {
            return "pt.name ASC";
        }
        String[] parts = sort.split(",");
        String col = SORT_COLUMNS.getOrDefault(parts[0].trim(), "pt.name");
        String dir = parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim()) ? "DESC" : "ASC";
        return col + " " + dir;
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
