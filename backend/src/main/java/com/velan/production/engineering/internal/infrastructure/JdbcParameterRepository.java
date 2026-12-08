package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
import com.velan.production.engineering.internal.domain.ParameterRecord;
import com.velan.production.engineering.internal.domain.ParameterRepository;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.math.BigDecimal;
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
public class JdbcParameterRepository implements ParameterRepository {

    private static final String TABLE = "parameters";
    private static final String SELECT_COLUMNS =
            "p.id, p.code, p.name, p.kind, p.data_type, p.unit, p.expected_numeric, p.expected_bool, "
                    + "p.expected_option_id, p.active, "
                    + "(COALESCE(cp_cnt.cnt, 0) + COALESCE(op_cnt.cnt, 0)) AS usage_count, "
                    + "p.created_at, p.updated_at, p.is_optional";
    private static final String FROM_CLAUSE =
            "parameters p "
                    + "LEFT JOIN (SELECT parameter_id, COUNT(*) AS cnt FROM checklist_parameters GROUP BY parameter_id) cp_cnt "
                    + "ON cp_cnt.parameter_id = p.id "
                    + "LEFT JOIN (SELECT parameter_id, COUNT(*) AS cnt FROM operation_parameters GROUP BY parameter_id) op_cnt "
                    + "ON op_cnt.parameter_id = p.id";
    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "code", "p.code",
            "name", "p.name",
            "kind", "p.kind",
            "dataType", "p.data_type",
            "createdAt", "p.created_at",
            "updatedAt", "p.updated_at");

    private static final RowMapper<ParameterRecord> ROW_MAPPER = (rs, rowNum) -> new ParameterRecord(
            MasterDataQuerySupport.readUuid(rs, "id"),
            rs.getString("code"),
            rs.getString("name"),
            ParameterKind.valueOf(rs.getString("kind")),
            ParameterDataType.valueOf(rs.getString("data_type")),
            rs.getString("unit"),
            rs.getBigDecimal("expected_numeric"),
            rs.getObject("expected_bool", Boolean.class),
            MasterDataQuerySupport.readUuid(rs, "expected_option_id"),
            rs.getBoolean("active"),
            rs.getLong("usage_count"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant(),
            rs.getBoolean("is_optional"));

    private final JdbcTemplate jdbcTemplate;

    public JdbcParameterRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public PageQuery.PageResult<ParameterRecord> findPage(
            PageQuery pageQuery,
            Boolean active,
            ParameterKind kind,
            ParameterDataType dataType,
            String q) {
        if (jdbcTemplate == null) {
            return new PageQuery.PageResult<>(List.of(), pageQuery.page(), pageQuery.size(), 0L, 0);
        }

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (active != null) {
            where.append(" AND p.active = ?");
            params.add(active);
        }
        if (kind != null) {
            where.append(" AND p.kind = ?");
            params.add(kind.name());
        }
        if (dataType != null) {
            where.append(" AND p.data_type = ?");
            params.add(dataType.name());
        }
        if (q != null && !q.isBlank()) {
            String pattern = "%" + escapeLike(q.trim().toLowerCase()) + "%";
            where.append(" AND (LOWER(p.code) LIKE ? ESCAPE '\\' OR LOWER(p.name) LIKE ? ESCAPE '\\')");
            params.add(pattern);
            params.add(pattern);
        }

        Long totalObj = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM parameters p" + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        String orderBy = resolveOrderBy(pageQuery.sort());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageQuery.size());
        pageParams.add((long) pageQuery.page() * pageQuery.size());

        List<ParameterRecord> items = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE + where
                        + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?",
                ROW_MAPPER,
                pageParams.toArray());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public Optional<ParameterRecord> findById(UUID id) {
        if (jdbcTemplate == null || id == null) {
            return Optional.empty();
        }
        List<ParameterRecord> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE + " WHERE p.id = ?",
                ROW_MAPPER,
                id);
        return rows.stream().findFirst();
    }

    @Override
    public boolean existsByCodeIgnoreCase(String code) {
        return MasterDataQuerySupport.existsByCodeIgnoreCase(jdbcTemplate, TABLE, code, null);
    }

    @Override
    public ParameterRecord insert(
            UUID id,
            String code,
            String name,
            ParameterKind kind,
            ParameterDataType dataType,
            String unit,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            UUID expectedOptionId,
            boolean isOptional,
            Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "INSERT INTO parameters (id, code, name, kind, data_type, unit, expected_numeric, expected_bool, expected_option_id, is_optional, active, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, TRUE, ?, ?)",
                id, code, name, kind.name(), dataType.name(), unit,
                expectedNumeric, expectedBool, expectedOptionId, isOptional, ts, ts);
        return new ParameterRecord(
                id, code, name, kind, dataType, unit,
                expectedNumeric, expectedBool, expectedOptionId, true, 0L, now, now, isOptional);
    }

    @Override
    public ParameterRecord update(
            UUID id,
            String name,
            ParameterKind kind,
            ParameterDataType dataType,
            String unit,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            UUID expectedOptionId,
            boolean isOptional,
            Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "UPDATE parameters SET name = ?, kind = ?, data_type = ?, unit = ?, "
                        + "expected_numeric = ?, expected_bool = ?, expected_option_id = ?, is_optional = ?, updated_at = ? "
                        + "WHERE id = ?",
                name, kind.name(), dataType.name(), unit,
                expectedNumeric, expectedBool, expectedOptionId, isOptional, ts, id);
        return findById(id).orElseThrow();
    }

    @Override
    public ParameterRecord updateActive(UUID id, boolean active, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "UPDATE parameters SET active = ?, updated_at = ? WHERE id = ?",
                active, ts, id);
        return findById(id).orElseThrow();
    }

    private static String resolveOrderBy(String sort) {
        if (sort == null || sort.isBlank()) {
            return "p.code ASC, p.id ASC";
        }
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        String column = SORT_COLUMNS.getOrDefault(field, "p.code");
        String direction = parts.length > 1 && "desc".equalsIgnoreCase(parts[1].trim()) ? "DESC" : "ASC";
        return column + " " + direction + ", p.id ASC";
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
