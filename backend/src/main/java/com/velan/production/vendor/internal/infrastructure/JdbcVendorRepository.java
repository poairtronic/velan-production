package com.velan.production.vendor.internal.infrastructure;

import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.vendor.internal.domain.VendorRecord;
import com.velan.production.vendor.internal.domain.VendorRepository;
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
public class JdbcVendorRepository implements VendorRepository {

    private static final String TABLE = "vendors";
    private static final String SELECT_COLUMNS =
            "v.id, v.code, v.name, v.active, COALESCE(dc.cnt, 0) AS usage_count, v.created_at, v.updated_at";
    private static final String FROM_CLAUSE =
            "vendors v LEFT JOIN (SELECT vendor_id, COUNT(*) AS cnt FROM vendor_dc_trackers GROUP BY vendor_id) dc "
                    + "ON dc.vendor_id = v.id";
    private static final List<String> SEARCH_COLUMNS = List.of("v.code", "v.name");
    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "code", "v.code",
            "name", "v.name",
            "createdAt", "v.created_at",
            "updatedAt", "v.updated_at");

    private static final RowMapper<VendorRecord> ROW_MAPPER = (rs, rowNum) -> new VendorRecord(
            MasterDataQuerySupport.readUuid(rs, "id"),
            rs.getString("code"),
            rs.getString("name"),
            rs.getBoolean("active"),
            rs.getLong("usage_count"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant());

    private final JdbcTemplate jdbcTemplate;

    public JdbcVendorRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public PageQuery.PageResult<VendorRecord> findPage(PageQuery pageQuery, Boolean active, String q) {
        return MasterDataQuerySupport.queryPage(
                jdbcTemplate,
                SELECT_COLUMNS,
                FROM_CLAUSE,
                "v.active",
                SEARCH_COLUMNS,
                SORT_COLUMNS,
                "v.code ASC, v.id ASC",
                pageQuery,
                active,
                q,
                ROW_MAPPER);
    }

    @Override
    public Optional<VendorRecord> findById(UUID id) {
        if (jdbcTemplate == null || id == null) {
            return Optional.empty();
        }
        List<VendorRecord> rows = jdbcTemplate.query(
                "SELECT " + SELECT_COLUMNS + " FROM " + FROM_CLAUSE + " WHERE v.id = ?",
                ROW_MAPPER,
                id);
        return rows.stream().findFirst();
    }

    @Override
    public boolean existsByCodeIgnoreCase(String code) {
        return MasterDataQuerySupport.existsByCodeIgnoreCase(jdbcTemplate, TABLE, code, null);
    }

    @Override
    public VendorRecord insert(UUID id, String code, String name, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "INSERT INTO vendors (id, code, name, active, created_at, updated_at) VALUES (?, ?, ?, TRUE, ?, ?)",
                id, code, name, ts, ts);
        return new VendorRecord(id, code, name, true, 0L, now, now);
    }

    @Override
    public VendorRecord updateName(UUID id, String name, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "UPDATE vendors SET name = ?, updated_at = ? WHERE id = ?",
                name, ts, id);
        return findById(id).orElseThrow();
    }

    @Override
    public VendorRecord updateActive(UUID id, boolean active, Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbcTemplate.update(
                "UPDATE vendors SET active = ?, updated_at = ? WHERE id = ?",
                active, ts, id);
        return findById(id).orElseThrow();
    }
}
