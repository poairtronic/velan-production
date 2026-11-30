package com.velan.production.iam.internal.infrastructure;

import com.velan.production.shared.persistence.PageQuery;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

final class JdbcMasterDataSupport {

    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "code", "code",
            "name", "name",
            "createdAt", "created_at",
            "updatedAt", "updated_at");

    private JdbcMasterDataSupport() {
    }

    static <T> PageQuery.PageResult<T> queryPage(
            JdbcTemplate jdbcTemplate,
            String tableName,
            PageQuery pageQuery,
            Boolean active,
            String q,
            RowMapper<T> mapper) {
        if (jdbcTemplate == null) {
            return new PageQuery.PageResult<>(List.of(), pageQuery.page(), pageQuery.size(), 0L, 0);
        }

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (active != null) {
            where.append(" AND active = ?");
            params.add(active);
        }
        if (q != null && !q.isBlank()) {
            String pattern = "%" + escapeLike(q.trim().toLowerCase()) + "%";
            where.append(" AND (LOWER(code) LIKE ? ESCAPE '\\' OR LOWER(name) LIKE ? ESCAPE '\\')");
            params.add(pattern);
            params.add(pattern);
        }

        Long totalObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + tableName + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        String orderBy = resolveOrderBy(pageQuery.sort());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageQuery.size());
        pageParams.add((long) pageQuery.page() * pageQuery.size());

        List<T> items = jdbcTemplate.query(
                "SELECT id, code, name, active, created_at, updated_at FROM " + tableName
                        + where + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?",
                mapper,
                pageParams.toArray());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    static boolean existsByCode(JdbcTemplate jdbcTemplate, String tableName, String code, UUID excludeId) {
        if (jdbcTemplate == null) {
            return false;
        }
        if (excludeId == null) {
            Boolean exists = jdbcTemplate.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM " + tableName + " WHERE code = ?)",
                    Boolean.class,
                    code);
            return Boolean.TRUE.equals(exists);
        }
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM " + tableName + " WHERE code = ? AND id <> ?)",
                Boolean.class,
                code,
                excludeId);
        return Boolean.TRUE.equals(exists);
    }

    static UUID readUuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    private static String resolveOrderBy(String sort) {
        if (sort == null || sort.isBlank()) {
            return "name ASC, id ASC";
        }
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        String column = SORT_COLUMNS.getOrDefault(field, "name");
        String direction = parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim()) ? "DESC" : "ASC";
        return column + " " + direction + ", id ASC";
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
