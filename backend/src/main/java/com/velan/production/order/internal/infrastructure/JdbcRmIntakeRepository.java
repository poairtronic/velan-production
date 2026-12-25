package com.velan.production.order.internal.infrastructure;

import com.velan.production.order.internal.application.RmIntakeRepository;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmAttentionSeverity;
import com.velan.production.order.internal.domain.RmAttentionStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of {@link RmIntakeRepository} using batched SQL for {@code rm_sc_registry}
 * and {@code rm_intake_attention}.
 */
@Repository
class JdbcRmIntakeRepository implements RmIntakeRepository {

    private static final Map<String, String> ATTENTION_SORT_COLUMNS = Map.of(
            "createdAt", "a.created_at",
            "severity", "a.severity",
            "reasonCode", "a.reason_code",
            "status", "a.status",
            "scNumber", "a.sc_number",
            "resolvedAt", "a.resolved_at");

    private static final Map<String, String> AVAILABLE_SORT_COLUMNS = Map.of(
            "rmUpdatedAt", "r.rm_updated_at",
            "firstSeenAt", "r.first_seen_at",
            "lastSeenAt", "r.last_seen_at",
            "scNumber", "r.sc_number",
            "poNumber", "r.po_number",
            "rmStatus", "r.rm_status");

    private final JdbcTemplate jdbcTemplate;

    JdbcRmIntakeRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public Map<String, RmScRegistryEntry> findRegistryByRmScIds(Collection<String> rmScIds) {
        if (rmScIds == null || rmScIds.isEmpty()) {
            return Map.of();
        }
        List<String> ids = new ArrayList<>(rmScIds);
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        Map<String, RmScRegistryEntry> result = new LinkedHashMap<>();
        requireJdbc().query(
                "SELECT rm_sc_id, sc_number, po_number, rm_status, rm_version, rm_updated_at, "
                        + "is_baseline, imported_sc_id, last_payload_hash "
                        + "FROM rm_sc_registry "
                        + "WHERE rm_sc_id IN (" + placeholders + ")",
                rs -> {
                    Timestamp rmUpdated = rs.getTimestamp("rm_updated_at");
                    long rawVer = rs.getLong("rm_version");
                    Long rmVersion = rs.wasNull() ? null : rawVer;
                    String rmScId = rs.getString("rm_sc_id");
                    result.put(rmScId, new RmScRegistryEntry(
                            rmScId,
                            rs.getString("sc_number"),
                            rs.getString("po_number"),
                            rs.getString("rm_status"),
                            rmVersion,
                            rmUpdated != null ? rmUpdated.toInstant() : null,
                            rs.getBoolean("is_baseline"),
                            MasterDataQuerySupport.readUuid(rs, "imported_sc_id"),
                            rs.getString("last_payload_hash")));
                },
                ids.toArray());
        return result;
    }

    @Override
    public void upsertRegistryBatch(List<RmScRegistryUpsert> entries) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        // Deduplicate by rmScId preserving order (latest entry wins)
        Map<String, RmScRegistryUpsert> deduped = new LinkedHashMap<>();
        for (RmScRegistryUpsert e : entries) {
            deduped.put(e.rmScId(), e);
        }
        List<RmScRegistryUpsert> list = new ArrayList<>(deduped.values());
        requireJdbc().batchUpdate("""
                INSERT INTO rm_sc_registry (
                    rm_sc_id, sc_number, po_number, rm_status, rm_version, rm_updated_at,
                    first_seen_at, is_baseline, imported_sc_id, last_payload_hash, last_seen_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (rm_sc_id) DO UPDATE SET
                    sc_number = EXCLUDED.sc_number,
                    po_number = EXCLUDED.po_number,
                    rm_status = EXCLUDED.rm_status,
                    rm_version = EXCLUDED.rm_version,
                    rm_updated_at = EXCLUDED.rm_updated_at,
                    is_baseline = rm_sc_registry.is_baseline OR EXCLUDED.is_baseline,
                    imported_sc_id = COALESCE(EXCLUDED.imported_sc_id, rm_sc_registry.imported_sc_id),
                    last_payload_hash = EXCLUDED.last_payload_hash,
                    last_seen_at = EXCLUDED.last_seen_at
                """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        RmScRegistryUpsert e = list.get(i);
                        Timestamp seenTs = Timestamp.from(e.seenAt());
                        ps.setString(1, e.rmScId());
                        ps.setString(2, truncate64(e.scNumber()));
                        ps.setString(3, truncate64(e.poNumber()));
                        ps.setString(4, truncate32(e.rmStatus()));
                        if (e.rmVersion() != null) {
                            ps.setLong(5, e.rmVersion());
                        } else {
                            ps.setNull(5, Types.BIGINT);
                        }
                        ps.setTimestamp(6, e.rmUpdatedAt() != null ? Timestamp.from(e.rmUpdatedAt()) : null);
                        ps.setTimestamp(7, seenTs);
                        ps.setBoolean(8, e.isBaseline());
                        if (e.importedScId() != null) {
                            ps.setObject(9, e.importedScId());
                        } else {
                            ps.setNull(9, Types.OTHER);
                        }
                        ps.setString(10, e.lastPayloadHash());
                        ps.setTimestamp(11, seenTs);
                    }

                    @Override
                    public int getBatchSize() {
                        return list.size();
                    }
                });
    }

    @Override
    public int insertAttentionBatchIgnoreConflicts(List<RmIntakeAttentionInsert> items) {
        if (items == null || items.isEmpty()) {
            return 0;
        }
        int[] counts = requireJdbc().batchUpdate("""
                INSERT INTO rm_intake_attention (
                    id, reason_code, severity, rm_sc_id, sc_id, rm_item_id, sc_number,
                    detail_json, fingerprint, status, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, 'OPEN', ?)
                ON CONFLICT (COALESCE(rm_sc_id, ''), reason_code, fingerprint)
                WHERE status IN ('OPEN', 'DISMISSED')
                DO NOTHING
                """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        RmIntakeAttentionInsert item = items.get(i);
                        ps.setObject(1, item.id());
                        ps.setString(2, item.reasonCode().name());
                        ps.setString(3, item.severity().name());
                        ps.setString(4, item.rmScId());
                        if (item.scId() != null) {
                            ps.setObject(5, item.scId());
                        } else {
                            ps.setNull(5, Types.OTHER);
                        }
                        ps.setString(6, item.rmItemId());
                        ps.setString(7, truncate64(item.scNumber()));
                        ps.setString(8, item.detailJson());
                        ps.setString(9, item.fingerprint());
                        ps.setTimestamp(10, Timestamp.from(item.createdAt()));
                    }

                    @Override
                    public int getBatchSize() {
                        return items.size();
                    }
                });
        int inserted = 0;
        for (int c : counts) {
            if (c > 0) {
                inserted += c;
            } else if (c == Statement.SUCCESS_NO_INFO) {
                inserted += 1;
            }
        }
        return inserted;
    }

    @Override
    public int autoResolveOpenAttentionForRmSc(
            String rmScId,
            UUID scId,
            UUID resolvedBy,
            Instant resolvedAt,
            String resolutionNote) {
        if (rmScId == null || rmScId.isBlank()) {
            return 0;
        }
        return requireJdbc().update("""
                UPDATE rm_intake_attention
                SET status = 'RESOLVED',
                    sc_id = COALESCE(sc_id, ?),
                    resolved_by = ?,
                    resolved_at = ?,
                    resolution_note = ?
                WHERE rm_sc_id = ?
                  AND status = 'OPEN'
                """,
                scId,
                resolvedBy,
                Timestamp.from(resolvedAt),
                resolutionNote,
                rmScId);
    }

    @Override
    public PageQuery.PageResult<AttentionListRow> listAttention(PageQuery pageQuery, AttentionFilter filter) {
        StringBuilder where = new StringBuilder(" WHERE a.reason_code <> 'QC_FAILED_PENDING_DISPOSITION'");
        List<Object> params = new ArrayList<>();
        if (filter != null) {
            if (filter.status() != null) {
                where.append(" AND a.status = ?");
                params.add(filter.status().name());
            }
            if (filter.severity() != null) {
                where.append(" AND a.severity = ?");
                params.add(filter.severity().name());
            }
            if (filter.reasonCode() != null) {
                where.append(" AND a.reason_code = ?");
                params.add(filter.reasonCode().name());
            }
            if (filter.rmScId() != null && !filter.rmScId().isBlank()) {
                where.append(" AND a.rm_sc_id = ?");
                params.add(filter.rmScId().trim());
            }
            if (filter.scNumber() != null && !filter.scNumber().isBlank()) {
                where.append(" AND LOWER(COALESCE(a.sc_number, '')) LIKE ? ESCAPE '\\'");
                params.add("%" + escapeLike(filter.scNumber().trim().toLowerCase()) + "%");
            }
            if (filter.createdFrom() != null) {
                where.append(" AND a.created_at >= ?");
                params.add(Timestamp.from(filter.createdFrom()));
            }
            if (filter.createdTo() != null) {
                where.append(" AND a.created_at <= ?");
                params.add(Timestamp.from(filter.createdTo()));
            }
        }

        Long totalObj = requireJdbc().queryForObject(
                "SELECT COUNT(*) FROM rm_intake_attention a" + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        String orderBy = resolveAttentionOrderBy(pageQuery.sort());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageQuery.size());
        pageParams.add((long) pageQuery.page() * pageQuery.size());

        List<AttentionListRow> items = requireJdbc().query(
                "SELECT a.id, a.reason_code, a.severity, a.rm_sc_id, a.sc_id, a.rm_item_id, a.sc_number, "
                        + "       a.status, a.created_at, a.resolved_by, u.employee_id AS resolved_by_emp_id, "
                        + "       u.name AS resolved_by_name, a.resolved_at, a.resolution_note, "
                        + "       reg.imported_sc_id AS reg_imported_sc_id "
                        + "FROM rm_intake_attention a "
                        + "LEFT JOIN users u ON u.id = a.resolved_by "
                        + "LEFT JOIN rm_sc_registry reg ON reg.rm_sc_id = a.rm_sc_id "
                        + where
                        + " ORDER BY " + orderBy
                        + " LIMIT ? OFFSET ?",
                (rs, rowNum) -> mapAttentionListRow(rs),
                pageParams.toArray());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public Optional<AttentionDetailRow> findAttentionDetail(UUID id) {
        List<AttentionDetailRow> rows = requireJdbc().query(
                "SELECT a.id, a.reason_code, a.severity, a.rm_sc_id, a.sc_id, a.rm_item_id, a.sc_number, "
                        + "       a.detail_json::text AS detail_json, a.fingerprint, a.status, a.created_at, "
                        + "       a.resolved_by, u.employee_id AS resolved_by_emp_id, u.name AS resolved_by_name, "
                        + "       a.resolved_at, a.resolution_note, "
                        + "       sh.id AS linked_sc_id, sh.sc_number AS linked_sc_number, sh.status AS linked_sc_status, "
                        + "       sh.source AS linked_sc_source, sh.po_id AS linked_po_id, po.po_number AS linked_po_number, "
                        + "       reg.rm_sc_id AS reg_rm_sc_id, reg.sc_number AS reg_sc_number, "
                        + "       reg.po_number AS reg_po_number, reg.rm_status AS reg_rm_status, "
                        + "       reg.rm_version AS reg_rm_version, reg.rm_updated_at AS reg_rm_updated_at, "
                        + "       reg.is_baseline AS reg_is_baseline, reg.imported_sc_id AS reg_imported_sc_id, "
                        + "       reg.last_seen_at AS reg_last_seen_at "
                        + "FROM rm_intake_attention a "
                        + "LEFT JOIN users u ON u.id = a.resolved_by "
                        + "LEFT JOIN sc_headers sh ON sh.id = a.sc_id "
                        + "LEFT JOIN purchase_orders po ON po.id = sh.po_id "
                        + "LEFT JOIN rm_sc_registry reg ON reg.rm_sc_id = a.rm_sc_id "
                        + "WHERE a.id = ?",
                (rs, rowNum) -> {
                    AttentionListRow summary = mapAttentionListRow(rs);
                    String linkedScStatusRaw = rs.getString("linked_sc_status");
                    String linkedScSourceRaw = rs.getString("linked_sc_source");
                    Timestamp regUpdatedAt = rs.getTimestamp("reg_rm_updated_at");
                    Timestamp regLastSeenAt = rs.getTimestamp("reg_last_seen_at");
                    long rawRegVer = rs.getLong("reg_rm_version");
                    Long regVersion = rs.wasNull() ? null : rawRegVer;
                    return new AttentionDetailRow(
                            summary,
                            rs.getString("detail_json"),
                            rs.getString("fingerprint"),
                            MasterDataQuerySupport.readUuid(rs, "linked_sc_id"),
                            rs.getString("linked_sc_number"),
                            linkedScStatusRaw == null ? null : ScStatus.valueOf(linkedScStatusRaw),
                            linkedScSourceRaw == null ? null : IntakeSource.valueOf(linkedScSourceRaw),
                            MasterDataQuerySupport.readUuid(rs, "linked_po_id"),
                            rs.getString("linked_po_number"),
                            rs.getString("reg_rm_sc_id"),
                            rs.getString("reg_sc_number"),
                            rs.getString("reg_po_number"),
                            rs.getString("reg_rm_status"),
                            regVersion,
                            regUpdatedAt == null ? null : regUpdatedAt.toInstant(),
                            rs.getBoolean("reg_is_baseline"),
                            MasterDataQuerySupport.readUuid(rs, "reg_imported_sc_id"),
                            regLastSeenAt == null ? null : regLastSeenAt.toInstant());
                },
                id);
        return rows.stream().findFirst();
    }

    @Override
    public List<AttentionSummaryCountRow> findOpenAttentionSummaryRows() {
        return requireJdbc().query(
                "SELECT severity, reason_code, COUNT(*) AS cnt "
                        + "FROM rm_intake_attention "
                        + "WHERE status = 'OPEN' "
                        + "GROUP BY severity, reason_code "
                        + "ORDER BY severity ASC, reason_code ASC",
                (rs, rowNum) -> new AttentionSummaryCountRow(
                        RmAttentionSeverity.valueOf(rs.getString("severity")),
                        RmAttentionReasonCode.valueOf(rs.getString("reason_code")),
                        rs.getLong("cnt")));
    }

    @Override
    public Optional<AttentionActionState> findAttentionActionState(UUID id) {
        List<AttentionActionState> rows = requireJdbc().query(
                "SELECT a.id, a.reason_code, a.status, a.rm_sc_id, a.sc_id, reg.imported_sc_id "
                        + "FROM rm_intake_attention a "
                        + "LEFT JOIN rm_sc_registry reg ON reg.rm_sc_id = a.rm_sc_id "
                        + "WHERE a.id = ?",
                (rs, rowNum) -> new AttentionActionState(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        RmAttentionReasonCode.valueOf(rs.getString("reason_code")),
                        RmAttentionStatus.valueOf(rs.getString("status")),
                        rs.getString("rm_sc_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        MasterDataQuerySupport.readUuid(rs, "imported_sc_id")),
                id);
        return rows.stream().findFirst();
    }

    @Override
    public int transitionAttentionStatus(
            UUID id,
            RmAttentionStatus expectedStatus,
            RmAttentionStatus targetStatus,
            UUID resolvedBy,
            Instant resolvedAt,
            String resolutionNote) {
        return requireJdbc().update(
                "UPDATE rm_intake_attention "
                        + "SET status = ?, resolved_by = ?, resolved_at = ?, resolution_note = ? "
                        + "WHERE id = ? AND status = ?",
                targetStatus.name(),
                resolvedBy,
                Timestamp.from(resolvedAt),
                resolutionNote,
                id,
                expectedStatus.name());
    }

    @Override
    public int refreshRegistryLastSeenBatch(Collection<String> rmScIds, Instant seenAt) {
        if (rmScIds == null || rmScIds.isEmpty()) {
            return 0;
        }
        List<String> ids = new ArrayList<>(rmScIds);
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Object> params = new ArrayList<>(1 + ids.size());
        params.add(Timestamp.from(seenAt));
        params.addAll(ids);
        return requireJdbc().update(
                "UPDATE rm_sc_registry SET last_seen_at = ? WHERE rm_sc_id IN (" + placeholders + ")",
                params.toArray());
    }

    @Override
    public List<ActiveImportedRegistryRow> findActiveImportedRegistryEntries() {
        return requireJdbc().query(
                "SELECT reg.rm_sc_id, sh.sc_number, reg.imported_sc_id, reg.last_seen_at "
                        + "FROM rm_sc_registry reg "
                        + "JOIN sc_headers sh ON sh.id = reg.imported_sc_id "
                        + "WHERE reg.imported_sc_id IS NOT NULL "
                        + "  AND sh.status IN ('DRAFT_INTAKE', 'ACTIVE')",
                (rs, rowNum) -> {
                    Timestamp lastSeen = rs.getTimestamp("last_seen_at");
                    return new ActiveImportedRegistryRow(
                            rs.getString("rm_sc_id"),
                            rs.getString("sc_number"),
                            MasterDataQuerySupport.readUuid(rs, "imported_sc_id"),
                            lastSeen == null ? null : lastSeen.toInstant());
                });
    }

    private static AttentionListRow mapAttentionListRow(ResultSet rs) throws SQLException {
        Timestamp resolvedAt = rs.getTimestamp("resolved_at");
        return new AttentionListRow(
                MasterDataQuerySupport.readUuid(rs, "id"),
                RmAttentionReasonCode.valueOf(rs.getString("reason_code")),
                RmAttentionSeverity.valueOf(rs.getString("severity")),
                rs.getString("rm_sc_id"),
                MasterDataQuerySupport.readUuid(rs, "sc_id"),
                rs.getString("rm_item_id"),
                rs.getString("sc_number"),
                RmAttentionStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant(),
                MasterDataQuerySupport.readUuid(rs, "resolved_by"),
                rs.getString("resolved_by_emp_id"),
                rs.getString("resolved_by_name"),
                resolvedAt == null ? null : resolvedAt.toInstant(),
                rs.getString("resolution_note"),
                MasterDataQuerySupport.readUuid(rs, "reg_imported_sc_id"));
    }

    private static String resolveAttentionOrderBy(String sort) {
        if (sort == null || sort.isBlank()) {
            return "a.created_at DESC, a.id DESC";
        }
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        String column = ATTENTION_SORT_COLUMNS.getOrDefault(field, "a.created_at");
        String direction = parts.length > 1 && "asc".equalsIgnoreCase(parts[1].trim()) ? "ASC" : "DESC";
        if (parts.length == 1) {
            direction = "DESC";
        }
        return column + " " + direction + ", a.id DESC";
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbcTemplate;
    }

    @Override
    public Optional<RmScRegistryEntry> lockRegistryByRmScIdForUpdate(String rmScId) {
        if (rmScId == null || rmScId.isBlank()) {
            return Optional.empty();
        }
        List<RmScRegistryEntry> rows = requireJdbc().query(
                "SELECT rm_sc_id, sc_number, po_number, rm_status, rm_version, rm_updated_at, "
                        + "is_baseline, imported_sc_id, last_payload_hash "
                        + "FROM rm_sc_registry "
                        + "WHERE rm_sc_id = ? FOR UPDATE",
                (rs, rowNum) -> {
                    Timestamp rmUpdated = rs.getTimestamp("rm_updated_at");
                    long rawVer = rs.getLong("rm_version");
                    Long rmVersion = rs.wasNull() ? null : rawVer;
                    return new RmScRegistryEntry(
                            rs.getString("rm_sc_id"),
                            rs.getString("sc_number"),
                            rs.getString("po_number"),
                            rs.getString("rm_status"),
                            rmVersion,
                            rmUpdated != null ? rmUpdated.toInstant() : null,
                            rs.getBoolean("is_baseline"),
                            MasterDataQuerySupport.readUuid(rs, "imported_sc_id"),
                            rs.getString("last_payload_hash"));
                },
                rmScId);
        return rows.stream().findFirst();
    }

    @Override
    public PageQuery.PageResult<AvailableScRow> listAvailableForImport(
            PageQuery pageQuery, AvailableFilter filter) {
        StringBuilder where = new StringBuilder(
                " WHERE r.imported_sc_id IS NULL "
                        + "AND UPPER(TRIM(r.rm_status)) NOT IN ('DRAFT', 'REJECTED')");
        List<Object> params = new ArrayList<>();
        if (filter != null) {
            if (filter.q() != null && !filter.q().isBlank()) {
                String pattern = "%" + escapeLike(filter.q().trim()) + "%";
                where.append(" AND (r.sc_number ILIKE ? ESCAPE '\\' "
                        + "OR r.po_number ILIKE ? ESCAPE '\\' "
                        + "OR r.rm_sc_id ILIKE ? ESCAPE '\\')");
                params.add(pattern);
                params.add(pattern);
                params.add(pattern);
            }
            if (filter.rmStatus() != null && !filter.rmStatus().isBlank()) {
                where.append(" AND UPPER(TRIM(r.rm_status)) = UPPER(TRIM(?))");
                params.add(filter.rmStatus().trim());
            }
            if (filter.isBaseline() != null) {
                where.append(" AND r.is_baseline = ?");
                params.add(filter.isBaseline());
            }
        }

        Long totalObj = requireJdbc().queryForObject(
                "SELECT COUNT(*) FROM rm_sc_registry r" + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        String orderBy = resolveAvailableOrderBy(pageQuery.sort());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(pageQuery.size());
        pageParams.add((long) pageQuery.page() * pageQuery.size());

        List<AvailableScRow> items = requireJdbc().query(
                "SELECT r.rm_sc_id, r.sc_number, r.po_number, r.rm_status, r.rm_version, "
                        + "       r.rm_updated_at, r.first_seen_at, r.last_seen_at, r.is_baseline, "
                        + "       COALESCE(att.open_cnt, 0) AS open_attention_count "
                        + "FROM rm_sc_registry r "
                        + "LEFT JOIN ("
                        + "  SELECT rm_sc_id, COUNT(*) AS open_cnt "
                        + "  FROM rm_intake_attention "
                        + "  WHERE status = 'OPEN' AND rm_sc_id IS NOT NULL "
                        + "    AND reason_code <> 'QC_FAILED_PENDING_DISPOSITION' "
                        + "  GROUP BY rm_sc_id"
                        + ") att ON att.rm_sc_id = r.rm_sc_id"
                        + where
                        + " ORDER BY " + orderBy
                        + " LIMIT ? OFFSET ?",
                (rs, rowNum) -> {
                    Timestamp rmUpdated = rs.getTimestamp("rm_updated_at");
                    long rawVer = rs.getLong("rm_version");
                    Long rmVersion = rs.wasNull() ? null : rawVer;
                    return new AvailableScRow(
                            rs.getString("rm_sc_id"),
                            rs.getString("sc_number"),
                            rs.getString("po_number"),
                            rs.getString("rm_status"),
                            rmVersion,
                            rmUpdated != null ? rmUpdated.toInstant() : null,
                            rs.getTimestamp("first_seen_at").toInstant(),
                            rs.getTimestamp("last_seen_at").toInstant(),
                            rs.getBoolean("is_baseline"),
                            rs.getLong("open_attention_count"));
                },
                pageParams.toArray());

        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public IntakeStatusCounts getIntakeStatusCounts() {
        return requireJdbc().queryForObject(
                "SELECT "
                        + "  (SELECT COUNT(*) FROM rm_sc_registry "
                        + "   WHERE imported_sc_id IS NULL AND UPPER(TRIM(rm_status)) NOT IN ('DRAFT', 'REJECTED')) "
                        + "    AS available_count, "
                        + "  (SELECT COUNT(*) FROM rm_sc_registry "
                        + "   WHERE imported_sc_id IS NULL AND is_baseline = TRUE "
                        + "     AND UPPER(TRIM(rm_status)) NOT IN ('DRAFT', 'REJECTED')) "
                        + "    AS baseline_available_count, "
                        + "  (SELECT COUNT(*) FROM rm_sc_registry WHERE imported_sc_id IS NOT NULL) "
                        + "    AS imported_count, "
                        + "  (SELECT COUNT(*) FROM rm_intake_attention WHERE status = 'OPEN' "
                        + "     AND reason_code <> 'QC_FAILED_PENDING_DISPOSITION') "
                        + "    AS open_attention_count",
                (rs, rowNum) -> new IntakeStatusCounts(
                        rs.getLong("available_count"),
                        rs.getLong("baseline_available_count"),
                        rs.getLong("imported_count"),
                        rs.getLong("open_attention_count")));
    }

    private static String resolveAvailableOrderBy(String sort) {
        if (sort == null || sort.isBlank()) {
            return "r.rm_updated_at DESC NULLS LAST, r.first_seen_at DESC, r.rm_sc_id ASC";
        }
        String[] parts = sort.split(",");
        String field = parts[0].trim();
        String column = AVAILABLE_SORT_COLUMNS.getOrDefault(field, "r.rm_updated_at");
        String direction = parts.length > 1 && "asc".equalsIgnoreCase(parts[1].trim()) ? "ASC" : "DESC";
        if ("r.rm_updated_at".equals(column) && "DESC".equals(direction)) {
            return "r.rm_updated_at DESC NULLS LAST, r.first_seen_at DESC, r.rm_sc_id ASC";
        }
        return column + " " + direction + ", r.rm_sc_id ASC";
    }

    private static String truncate64(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= 64 ? s : s.substring(0, 64);
    }

    private static String truncate32(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= 32 ? s : s.substring(0, 32);
    }
}
