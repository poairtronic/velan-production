package com.velan.production.shared.persistence;

import com.velan.production.shared.error.ValidationException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * Reusable JDBC pagination, search, active-filter, and code-uniqueness helpers for master data.
 */
public final class MasterDataQuerySupport {

    private MasterDataQuerySupport() {
    }

    public static PageQuery buildPageQuery(Integer page, Integer size, String sort, Set<String> allowedSortFields) {
        try {
            PageQuery pq = PageQuery.of(page, size, sort);
            pq.validateSort(allowedSortFields);
            return pq;
        } catch (IllegalArgumentException ex) {
            throw new ValidationException(ex.getMessage());
        }
    }

    public static <T> PageQuery.PageResult<T> queryPage(
            JdbcTemplate jdbcTemplate,
            String selectColumns,
            String fromClause,
            String activeColumn,
            List<String> searchColumns,
            Map<String, String> sortColumns,
            String defaultOrderBy,
            PageQuery pageQuery,
            Boolean active,
            String q,
            RowMapper<T> mapper) {
        if (jdbcTemplate == null) {
            return new PageQuery.PageResult<>(List.of(), pageQuery.page(), pageQuery.size(), 0L, 0);
        }

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (active != null && activeColumn != null) {
            where.append(" AND ").append(activeColumn).append(" = ?");
            params.add(active);
        }
        if (q != null && !q.isBlank() && searchColumns != null && !searchColumns.isEmpty()) {
            String pattern = "%" + escapeLike(q.trim().toLowerCase()) + "%";
            where.append(" AND (");
            for (int i = 0; i < searchColumns.size(); i++) {
                if (i > 0) {
                    where.append(" OR ");
                }
                where.append("LOWER(").append(searchColumns.get(i)).append(") LIKE ? ESCAPE '\\'");
                params.add(pattern);
            }
            where.append(")");
        }

        Long totalObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + fromClause + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        String orderBy = resolveOrderBy(pageQuery.sort(), sortColumns, defaultOrderBy);
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageQuery.size());
        pageParams.add((long) pageQuery.page() * pageQuery.size());

        List<T> items = jdbcTemplate.query(
                "SELECT " + selectColumns + " FROM " + fromClause + where
                        + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?",
                mapper,
                pageParams.toArray());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    public static boolean existsByCode(JdbcTemplate jdbcTemplate, String tableName, String code, UUID excludeId) {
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

    public static boolean existsByCodeIgnoreCase(JdbcTemplate jdbcTemplate, String tableName, String code, UUID excludeId) {
        if (jdbcTemplate == null) {
            return false;
        }
        if (excludeId == null) {
            Boolean exists = jdbcTemplate.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM " + tableName + " WHERE LOWER(code) = LOWER(?))",
                    Boolean.class,
                    code);
            return Boolean.TRUE.equals(exists);
        }
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM " + tableName + " WHERE LOWER(code) = LOWER(?) AND id <> ?)",
                Boolean.class,
                code,
                excludeId);
        return Boolean.TRUE.equals(exists);
    }

    public static String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    public static UUID readUuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    private static String resolveOrderBy(String sort, Map<String, String> sortColumns, String defaultOrderBy) {
        if (sort == null || sort.isBlank()) {
            return defaultOrderBy;
        }
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        String column = sortColumns.get(field);
        if (column == null) {
            return defaultOrderBy;
        }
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
