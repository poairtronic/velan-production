package com.velan.production.order.internal.infrastructure;

import com.velan.production.order.internal.application.RmIntakeRepository;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import java.sql.PreparedStatement;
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

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbcTemplate;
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
