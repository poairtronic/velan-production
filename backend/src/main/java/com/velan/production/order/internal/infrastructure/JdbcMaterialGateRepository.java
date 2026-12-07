package com.velan.production.order.internal.infrastructure;

import com.velan.production.order.internal.application.MaterialGateRepository;
import com.velan.production.order.internal.domain.MaterialSource;
import com.velan.production.order.internal.domain.MaterialStatus;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import java.sql.PreparedStatement;
import java.sql.SQLException;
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

@Repository
public class JdbcMaterialGateRepository implements MaterialGateRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcMaterialGateRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public Optional<UUID> findSizeCardIdByRmRefOrNumber(String rmScId, String scNumber) {
        if (rmScId != null && !rmScId.isBlank()) {
            List<UUID> byRef = jdbcTemplate.query(
                    "SELECT id FROM sc_headers WHERE rm_sc_ref = ? LIMIT 1",
                    (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "id"),
                    rmScId.trim());
            if (!byRef.isEmpty()) {
                return Optional.of(byRef.getFirst());
            }
        }
        if (scNumber != null && !scNumber.isBlank()) {
            List<UUID> byNum = jdbcTemplate.query(
                    "SELECT id FROM sc_headers WHERE LOWER(TRIM(sc_number)) = LOWER(TRIM(?)) LIMIT 1",
                    (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "id"),
                    scNumber.trim());
            return byNum.stream().findFirst();
        }
        return Optional.empty();
    }

    @Override
    public Map<String, UUID> findSizeCardIdsByRmRefs(Collection<String> rmScIds) {
        if (rmScIds == null || rmScIds.isEmpty()) {
            return Map.of();
        }
        List<String> refs = new ArrayList<>(rmScIds);
        String placeholders = String.join(",", Collections.nCopies(refs.size(), "?"));
        Map<String, UUID> result = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT rm_sc_ref, id FROM sc_headers WHERE rm_sc_ref IN (" + placeholders + ")",
                rs -> {
                    String ref = rs.getString("rm_sc_ref");
                    if (ref != null) {
                        result.put(ref, MasterDataQuerySupport.readUuid(rs, "id"));
                    }
                },
                refs.toArray());
        return result;
    }

    @Override
    public Map<String, UUID> findSizeCardIdsByNumbers(Collection<String> scNumbers) {
        if (scNumbers == null || scNumbers.isEmpty()) {
            return Map.of();
        }
        List<String> nums = scNumbers.stream().map(s -> s.trim().toLowerCase()).distinct().toList();
        String placeholders = String.join(",", Collections.nCopies(nums.size(), "?"));
        Map<String, UUID> result = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT LOWER(TRIM(sc_number)) AS norm_num, id FROM sc_headers WHERE LOWER(TRIM(sc_number)) IN (" + placeholders + ")",
                rs -> {
                    result.put(rs.getString("norm_num"), MasterDataQuerySupport.readUuid(rs, "id"));
                },
                nums.toArray());
        return result;
    }

    @Override
    public List<LockedProductRow> lockScProductsByIdOrder(UUID scId) {
        return jdbcTemplate.query(
                "SELECT sp.id AS sc_product_id, sp.sc_id, sp.product_id, pr.name AS product_name, "
                        + "       sp.quantity, sp.rm_item_id, sp.set_half "
                        + "FROM sc_products sp "
                        + "JOIN products pr ON pr.id = sp.product_id "
                        + "WHERE sp.sc_id = ? "
                        + "ORDER BY sp.id ASC "
                        + "FOR UPDATE OF sp",
                (rs, rowNum) -> new LockedProductRow(
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        MasterDataQuerySupport.readUuid(rs, "product_id"),
                        rs.getString("product_name"),
                        rs.getInt("quantity"),
                        rs.getString("rm_item_id"),
                        rs.getString("set_half")),
                scId);
    }

    @Override
    public Optional<LockedSizeCardRow> lockSizeCardHeader(UUID scId) {
        List<LockedSizeCardRow> rows = jdbcTemplate.query(
                "SELECT id, sc_number, status, rm_sc_ref FROM sc_headers WHERE id = ? FOR UPDATE",
                (rs, rowNum) -> new LockedSizeCardRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("sc_number"),
                        ScStatus.valueOf(rs.getString("status")),
                        rs.getString("rm_sc_ref")),
                scId);
        return rows.stream().findFirst();
    }

    @Override
    public Map<UUID, MaterialStateRow> lockMaterialRowsByProductIds(Collection<UUID> scProductIds) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return Map.of();
        }
        List<UUID> ids = new ArrayList<>(scProductIds);
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        Map<UUID, MaterialStateRow> result = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT id, sc_product_id, sc_id, status, source, rm_issue_ref, issued_qty, requested_qty, "
                        + "       issued_at, last_checked_at, override_by, override_reason, "
                        + "       revoked_by, revoked_reason, revoked_at, version "
                        + "FROM sc_product_material "
                        + "WHERE sc_product_id IN (" + placeholders + ") "
                        + "ORDER BY sc_product_id ASC "
                        + "FOR UPDATE",
                rs -> {
                    UUID spId = MasterDataQuerySupport.readUuid(rs, "sc_product_id");
                    Timestamp issuedAt = rs.getTimestamp("issued_at");
                    Timestamp lastChecked = rs.getTimestamp("last_checked_at");
                    Timestamp revokedAt = rs.getTimestamp("revoked_at");
                    result.put(spId, new MaterialStateRow(
                            MasterDataQuerySupport.readUuid(rs, "id"),
                            spId,
                            MasterDataQuerySupport.readUuid(rs, "sc_id"),
                            MaterialStatus.valueOf(rs.getString("status")),
                            MaterialSource.valueOf(rs.getString("source")),
                            rs.getString("rm_issue_ref"),
                            rs.getBigDecimal("issued_qty"),
                            rs.getBigDecimal("requested_qty"),
                            issuedAt == null ? null : issuedAt.toInstant(),
                            lastChecked == null ? null : lastChecked.toInstant(),
                            MasterDataQuerySupport.readUuid(rs, "override_by"),
                            rs.getString("override_reason"),
                            MasterDataQuerySupport.readUuid(rs, "revoked_by"),
                            rs.getString("revoked_reason"),
                            revokedAt == null ? null : revokedAt.toInstant(),
                            rs.getLong("version")));
                },
                ids.toArray());
        return result;
    }

    @Override
    public List<UUID> findIssuedProductIds(UUID scId) {
        return jdbcTemplate.query(
                "SELECT sc_product_id FROM sc_product_material WHERE sc_id = ? AND status = 'ISSUED' ORDER BY sc_product_id ASC",
                (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                scId);
    }

    @Override
    public void upsertMaterialRows(List<MaterialUpsertRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        for (int offset = 0; offset < rows.size(); offset += 200) {
            int end = Math.min(offset + 200, rows.size());
            StringBuilder sql = new StringBuilder(
                    "INSERT INTO sc_product_material "
                            + "(id, sc_product_id, sc_id, status, source, rm_issue_ref, issued_qty, requested_qty, "
                            + " issued_at, last_checked_at, override_by, override_reason, "
                            + " revoked_by, revoked_reason, revoked_at, version, created_at, updated_at) "
                            + "VALUES ");
            List<Object> args = new ArrayList<>((end - offset) * 17);
            for (int i = offset; i < end; i++) {
                if (i > offset) {
                    sql.append(", ");
                }
                sql.append("(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)");
                MaterialUpsertRow r = rows.get(i);
                Timestamp ts = Timestamp.from(r.now());
                args.add(r.id());
                args.add(r.scProductId());
                args.add(r.scId());
                args.add(r.status().name());
                args.add(r.source().name());
                args.add(r.rmIssueRef());
                args.add(r.issuedQty());
                args.add(r.requestedQty());
                args.add(r.issuedAt() == null ? null : Timestamp.from(r.issuedAt()));
                args.add(r.lastCheckedAt() == null ? null : Timestamp.from(r.lastCheckedAt()));
                args.add(r.overrideBy());
                args.add(r.overrideReason());
                args.add(r.revokedBy());
                args.add(r.revokedReason());
                args.add(r.revokedAt() == null ? null : Timestamp.from(r.revokedAt()));
                args.add(ts);
                args.add(ts);
            }
            sql.append(" ON CONFLICT (sc_product_id) DO UPDATE SET "
                    + " status = EXCLUDED.status, "
                    + " source = EXCLUDED.source, "
                    + " rm_issue_ref = EXCLUDED.rm_issue_ref, "
                    + " issued_qty = EXCLUDED.issued_qty, "
                    + " requested_qty = EXCLUDED.requested_qty, "
                    + " issued_at = EXCLUDED.issued_at, "
                    + " last_checked_at = EXCLUDED.last_checked_at, "
                    + " override_by = EXCLUDED.override_by, "
                    + " override_reason = EXCLUDED.override_reason, "
                    + " revoked_by = EXCLUDED.revoked_by, "
                    + " revoked_reason = EXCLUDED.revoked_reason, "
                    + " revoked_at = EXCLUDED.revoked_at, "
                    + " version = sc_product_material.version + 1, "
                    + " updated_at = EXCLUDED.updated_at");
            jdbcTemplate.update(sql.toString(), args.toArray());
        }
    }

    @Override
    public void syncRmNodeStatuses(
            UUID scId, Collection<UUID> scProductIds, String nodeStatus, UUID actorId, Instant now) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return;
        }
        List<UUID> ids = new ArrayList<>(scProductIds);
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Object> params = new ArrayList<>(4 + ids.size());
        params.add(nodeStatus);
        params.add(actorId);
        params.add(Timestamp.from(now));
        params.add(scId);
        params.addAll(ids);
        params.add(nodeStatus);
        jdbcTemplate.update(
                "UPDATE sc_product_node_statuses pns "
                        + "SET node_status = ?, updated_by = ?, updated_at = ? "
                        + "FROM sc_product_template_steps s "
                        + "WHERE pns.snapshot_step_id = s.id "
                        + "  AND pns.sc_id = ? "
                        + "  AND pns.sc_product_id IN (" + placeholders + ") "
                        + "  AND s.node_type = 'RM' "
                        + "  AND pns.node_status <> ?",
                params.toArray());
    }

    @Override
    public List<UUID> unblockAwaitingMaterialPieces(UUID scId, Collection<UUID> scProductIds, Instant now) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = new ArrayList<>(scProductIds);
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Object> params = new ArrayList<>(2 + ids.size());
        params.add(Timestamp.from(now));
        params.add(scId);
        params.addAll(ids);
        return jdbcTemplate.query(
                "UPDATE pieces "
                        + "SET status = 'IN_PRODUCTION', version = version + 1, updated_at = ? "
                        + "WHERE sc_id = ? AND sc_product_id IN (" + placeholders + ") AND status = 'AWAITING_MATERIAL' "
                        + "RETURNING id",
                (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "id"),
                params.toArray());
    }

    @Override
    public void readyFirstPendingOperations(UUID scId, Collection<UUID> pieceIds) {
        if (pieceIds == null || pieceIds.isEmpty()) {
            return;
        }
        List<UUID> ids = new ArrayList<>(pieceIds);
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Object> params = new ArrayList<>(1 + ids.size());
        params.add(scId);
        params.addAll(ids);
        jdbcTemplate.update(
                "WITH first_ops AS ( "
                        + "  SELECT DISTINCT ON (po.piece_id) po.id "
                        + "  FROM piece_operations po "
                        + "  JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id "
                        + "  WHERE po.sc_id = ? "
                        + "    AND po.piece_id IN (" + placeholders + ") "
                        + "    AND po.status = 'PENDING' "
                        + "    AND po.attempt_no = 1 "
                        + "    AND s.node_type IN ('OPERATION', 'QC') "
                        + "    AND s.is_extra_process = FALSE "
                        + "  ORDER BY po.piece_id ASC, s.step_order ASC "
                        + ") "
                        + "UPDATE piece_operations po "
                        + "SET status = 'READY', version = version + 1 "
                        + "FROM first_ops f "
                        + "WHERE po.id = f.id",
                params.toArray());
    }

    @Override
    public boolean existsStartedOperationForProducts(UUID scId, Collection<UUID> scProductIds) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return false;
        }
        List<UUID> ids = new ArrayList<>(scProductIds);
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Object> params = new ArrayList<>(1 + ids.size());
        params.add(scId);
        params.addAll(ids);
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS ( "
                        + "  SELECT 1 FROM piece_operations po "
                        + "  JOIN pieces p ON p.id = po.piece_id "
                        + "  WHERE p.sc_id = ? AND p.sc_product_id IN (" + placeholders + ") "
                        + "    AND po.status NOT IN ('PENDING', 'READY') "
                        + ")",
                Boolean.class,
                params.toArray());
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public List<UUID> revertInProductionPieces(UUID scId, Collection<UUID> scProductIds, Instant now) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = new ArrayList<>(scProductIds);
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Object> params = new ArrayList<>(2 + ids.size());
        params.add(Timestamp.from(now));
        params.add(scId);
        params.addAll(ids);
        return jdbcTemplate.query(
                "UPDATE pieces "
                        + "SET status = 'AWAITING_MATERIAL', version = version + 1, updated_at = ? "
                        + "WHERE sc_id = ? AND sc_product_id IN (" + placeholders + ") AND status = 'IN_PRODUCTION' "
                        + "RETURNING id",
                (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "id"),
                params.toArray());
    }

    @Override
    public void unreadyFirstOperations(UUID scId, Collection<UUID> pieceIds) {
        if (pieceIds == null || pieceIds.isEmpty()) {
            return;
        }
        List<UUID> ids = new ArrayList<>(pieceIds);
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Object> params = new ArrayList<>(1 + ids.size());
        params.add(scId);
        params.addAll(ids);
        jdbcTemplate.update(
                "UPDATE piece_operations "
                        + "SET status = 'PENDING', version = version + 1 "
                        + "WHERE sc_id = ? AND piece_id IN (" + placeholders + ") AND status = 'READY'",
                params.toArray());
    }

    @Override
    public void insertPieceMaterialEventsBatch(
            UUID scId,
            Collection<UUID> pieceIds,
            String eventType,
            String fromStatus,
            String toStatus,
            UUID actorId,
            Instant occurredAt,
            String note) {
        if (pieceIds == null || pieceIds.isEmpty()) {
            return;
        }
        List<UUID> ids = new ArrayList<>(pieceIds);
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Object> params = new ArrayList<>(7 + ids.size());
        params.add(eventType);
        params.add(fromStatus);
        params.add(toStatus);
        params.add(actorId);
        params.add(Timestamp.from(occurredAt));
        params.add(note);
        params.add(scId);
        params.addAll(ids);
        jdbcTemplate.update(
                "INSERT INTO piece_events "
                        + "(id, sc_id, piece_id, piece_operation_id, event_type, from_status, to_status, actor_id, occurred_at, note) "
                        + "SELECT gen_random_uuid(), p.sc_id, p.id, NULL, ?, ?, ?, ?, ?, ? "
                        + "FROM pieces p "
                        + "WHERE p.sc_id = ? AND p.id IN (" + placeholders + ")",
                params.toArray());
    }

    @Override
    public void insertAttentionIfAbsent(
            RmAttentionReasonCode reasonCode,
            String rmScId,
            UUID scId,
            String rmItemId,
            String scNumber,
            String detailJson,
            String fingerprint,
            Instant now) {
        jdbcTemplate.update(
                "INSERT INTO rm_intake_attention "
                        + "(id, reason_code, severity, rm_sc_id, sc_id, rm_item_id, sc_number, detail_json, fingerprint, status, created_at) "
                        + "VALUES (?, ?, 'WARN', ?, ?, ?, ?, ?::jsonb, ?, 'OPEN', ?) "
                        + "ON CONFLICT (COALESCE(rm_sc_id, ''), reason_code, fingerprint) WHERE status IN ('OPEN', 'DISMISSED') DO NOTHING",
                UUID.randomUUID(),
                reasonCode.name(),
                rmScId,
                scId,
                rmItemId,
                scNumber,
                detailJson,
                fingerprint,
                Timestamp.from(now));
    }

    @Override
    public Optional<LockedSizeCardRow> findSizeCardHeaderReadOnly(UUID scId) {
        List<LockedSizeCardRow> rows = jdbcTemplate.query(
                "SELECT id, sc_number, status, rm_sc_ref FROM sc_headers WHERE id = ?",
                (rs, rowNum) -> new LockedSizeCardRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("sc_number"),
                        ScStatus.valueOf(rs.getString("status")),
                        rs.getString("rm_sc_ref")),
                scId);
        return rows.stream().findFirst();
    }

    @Override
    public List<MaterialReadRow> findMaterialReadRows(UUID scId) {
        return jdbcTemplate.query(
                "SELECT sp.id AS sc_product_id, pr.name AS product_name, sp.quantity, sp.rm_item_id, sp.set_half, "
                        + "       m.status, m.source, m.issued_qty, m.requested_qty, m.rm_issue_ref, "
                        + "       m.issued_at, m.last_checked_at, "
                        + "       m.override_by, ou.name AS override_by_name, m.override_reason, "
                        + "       m.revoked_by, ru.name AS revoked_by_name, m.revoked_reason, m.revoked_at "
                        + "FROM sc_products sp "
                        + "JOIN products pr ON pr.id = sp.product_id "
                        + "LEFT JOIN sc_product_material m ON m.sc_product_id = sp.id "
                        + "LEFT JOIN users ou ON ou.id = m.override_by "
                        + "LEFT JOIN users ru ON ru.id = m.revoked_by "
                        + "WHERE sp.sc_id = ? "
                        + "ORDER BY sp.created_at ASC, sp.id ASC",
                (rs, rowNum) -> {
                    String rawStatus = rs.getString("status");
                    String rawSource = rs.getString("source");
                    Timestamp issuedAt = rs.getTimestamp("issued_at");
                    Timestamp lastChecked = rs.getTimestamp("last_checked_at");
                    Timestamp revokedAt = rs.getTimestamp("revoked_at");
                    return new MaterialReadRow(
                            MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                            rs.getString("product_name"),
                            rs.getInt("quantity"),
                            rs.getString("rm_item_id"),
                            rs.getString("set_half"),
                            rawStatus == null ? MaterialStatus.NOT_ISSUED : MaterialStatus.valueOf(rawStatus),
                            rawSource == null ? null : MaterialSource.valueOf(rawSource),
                            rs.getBigDecimal("issued_qty"),
                            rs.getBigDecimal("requested_qty"),
                            rs.getString("rm_issue_ref"),
                            issuedAt == null ? null : issuedAt.toInstant(),
                            lastChecked == null ? null : lastChecked.toInstant(),
                            MasterDataQuerySupport.readUuid(rs, "override_by"),
                            rs.getString("override_by_name"),
                            rs.getString("override_reason"),
                            MasterDataQuerySupport.readUuid(rs, "revoked_by"),
                            rs.getString("revoked_by_name"),
                            rs.getString("revoked_reason"),
                            revokedAt == null ? null : revokedAt.toInstant());
                },
                scId);
    }

    @Override
    public Map<UUID, PieceGateCounts> countPiecesByGateStatus(UUID scId) {
        Map<UUID, int[]> counts = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT sc_product_id, status, COUNT(*) AS cnt "
                        + "FROM pieces "
                        + "WHERE sc_id = ? AND status IN ('AWAITING_MATERIAL', 'IN_PRODUCTION') "
                        + "GROUP BY sc_product_id, status",
                rs -> {
                    UUID spId = MasterDataQuerySupport.readUuid(rs, "sc_product_id");
                    String status = rs.getString("status");
                    int cnt = rs.getInt("cnt");
                    int[] arr = counts.computeIfAbsent(spId, k -> new int[2]);
                    if ("AWAITING_MATERIAL".equals(status)) {
                        arr[0] = cnt;
                    } else if ("IN_PRODUCTION".equals(status)) {
                        arr[1] = cnt;
                    }
                },
                scId);
        Map<UUID, PieceGateCounts> result = new LinkedHashMap<>(counts.size());
        for (Map.Entry<UUID, int[]> e : counts.entrySet()) {
            result.put(e.getKey(), new PieceGateCounts(e.getValue()[0], e.getValue()[1]));
        }
        return result;
    }

    private static void setTimestampOrNull(PreparedStatement ps, int idx, Instant instant) throws SQLException {
        if (instant == null) {
            ps.setNull(idx, Types.TIMESTAMP_WITH_TIMEZONE);
        } else {
            ps.setTimestamp(idx, Timestamp.from(instant));
        }
    }
}
