package com.velan.production.vendor.internal.infrastructure;

import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.RmDcLineKey;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ExistingTrackerState;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.OpenManualDc;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ProductCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ResolutionContext;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ScCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.StepCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.VendorCandidate;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Set-based JDBC repository for Phase 35.4 RM {@code VENDOR_DC} consumption.
 * Uses bounded, O(1)-per-batch SQL queries rather than per-event lookups.
 */
@Repository
public class JdbcRmVendorDcConsumerRepository implements RmVendorDcConsumerRepository {

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public JdbcRmVendorDcConsumerRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this(jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null);
    }

    public JdbcRmVendorDcConsumerRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public ResolutionContext loadBatchResolutionContext(List<String> rmScIds, List<String> scNumbers) {
        JdbcTemplate jdbc = requireJdbc();
        List<String> safeRmScIds = rmScIds == null ? List.of() : rmScIds.stream().filter(Objects::nonNull).distinct().toList();
        List<String> safeScNumbers = scNumbers == null ? List.of() : scNumbers.stream().filter(Objects::nonNull).distinct().toList();

        if (safeRmScIds.isEmpty() && safeScNumbers.isEmpty()) {
            return new ResolutionContext(List.of(), List.of(), List.of(), List.of(), List.of());
        }

        // SQL 1: Candidate Size Cards
        List<ScCandidate> scs = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement("""
                            SELECT id, rm_sc_ref, sc_number, status
                            FROM sc_headers
                            WHERE rm_sc_ref = ANY(?)
                               OR LOWER(sc_number) = ANY(?)
                            """);
                    ps.setArray(1, con.createArrayOf("text", safeRmScIds.toArray(String[]::new)));
                    String[] lowerScNums = safeScNumbers.stream().map(s -> s.trim().toLowerCase()).toArray(String[]::new);
                    ps.setArray(2, con.createArrayOf("text", lowerScNums));
                    return ps;
                },
                (rs, rowNum) -> new ScCandidate(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("rm_sc_ref"),
                        rs.getString("sc_number"),
                        "CANCELLED".equalsIgnoreCase(rs.getString("status"))));

        if (scs.isEmpty()) {
            List<VendorCandidate> vendors = loadAllVendors(jdbc);
            return new ResolutionContext(List.of(), List.of(), List.of(), vendors, List.of());
        }

        UUID[] scIds = scs.stream().map(s -> s.scId()).distinct().toArray(UUID[]::new);

        // SQL 2: Products for candidate SCs
        List<ProductCandidate> products = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement("""
                            SELECT sp.id, sp.sc_id, p.name AS product_name, sp.quantity
                            FROM sc_products sp
                            JOIN products p ON p.id = sp.product_id
                            WHERE sp.sc_id = ANY(?)
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", scIds));
                    return ps;
                },
                (rs, rowNum) -> new ProductCandidate(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("product_name"),
                        rs.getInt("quantity")));

        // SQL 3: Product-level VENDOR steps + unresolved/sent info
        List<StepCandidate> steps = products.isEmpty() ? List.of() : jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement("""
                            SELECT spts.id AS snapshot_step_id,
                                   spts.sc_product_id,
                                   op.name AS operation_name,
                                   COALESCE((
                                       SELECT SUM(vdt.quantity_sent)
                                       FROM vendor_dc_trackers vdt
                                       WHERE vdt.snapshot_step_id = spts.id
                                         AND vdt.status IN ('NOT_RECEIVED', 'OPEN', 'PARTIAL', 'RECEIVED')
                                   ), 0) AS already_sent_qty,
                                   (
                                       EXISTS (
                                           SELECT 1
                                           FROM pieces pc
                                           JOIN piece_operations po
                                             ON po.piece_id = pc.id
                                            AND po.snapshot_step_id = spts.id
                                           WHERE pc.sc_product_id = spts.sc_product_id
                                             AND pc.status = 'IN_PRODUCTION'
                                             AND po.status = 'PENDING'
                                       )
                                       OR NOT EXISTS (
                                           SELECT 1
                                           FROM pieces pc
                                           WHERE pc.sc_product_id = spts.sc_product_id
                                       )
                                   ) AS is_unresolved
                            FROM sc_product_template_steps spts
                            JOIN operations op ON op.id = spts.operation_id
                            WHERE spts.sc_id = ANY(?)
                              AND spts.scoped_piece_id IS NULL
                              AND op.kind IN ('IN_HOUSE', 'VENDOR')
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", scIds));
                    return ps;
                },
                (rs, rowNum) -> new StepCandidate(
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("operation_name"),
                        rs.getBoolean("is_unresolved"),
                        rs.getInt("already_sent_qty")));

        // SQL 4: Active vendors
        List<VendorCandidate> vendors = loadAllVendors(jdbc);

        // SQL 5: Open MANUAL DCs on candidate SCs
        List<OpenManualDc> openManualDcs = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement("""
                            SELECT id, sc_product_id, snapshot_step_id, vendor_id, dc_number
                            FROM vendor_dc_trackers
                            WHERE sc_id = ANY(?)
                              AND source = 'MANUAL'
                              AND status IN ('NOT_RECEIVED', 'OPEN', 'PARTIAL')
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", scIds));
                    return ps;
                },
                (rs, rowNum) -> new OpenManualDc(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        MasterDataQuerySupport.readUuid(rs, "vendor_id"),
                        rs.getString("dc_number")));

        return new ResolutionContext(scs, products, steps, vendors, openManualDcs);
    }

    private List<VendorCandidate> loadAllVendors(JdbcTemplate jdbc) {
        return jdbc.query(
                "SELECT id, code, name FROM vendors WHERE active = TRUE",
                (rs, rowNum) -> new VendorCandidate(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("code"),
                        rs.getString("name")));
    }

    @Override
    public Map<RmDcLineKey, ExistingRmTrackerGroup> loadExistingRmTrackers(List<RmDcLineKey> lineKeys) {
        if (lineKeys == null || lineKeys.isEmpty()) {
            return Map.of();
        }
        JdbcTemplate jdbc = requireJdbc();
        String[] dcIds = lineKeys.stream().map(k -> k.rmDcId()).distinct().toArray(String[]::new);
        List<TrackerRow> rows = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement("""
                            SELECT id, rm_dc_id, rm_dc_line_key, quantity_sent, quantity_received,
                                   rm_received_qty, rm_return_status, rm_payload_hash
                            FROM vendor_dc_trackers
                            WHERE source = 'RM'
                              AND rm_dc_id = ANY(?)
                            ORDER BY id ASC
                            """);
                    ps.setArray(1, con.createArrayOf("text", dcIds));
                    return ps;
                },
                (rs, rowNum) -> new TrackerRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("rm_dc_id"),
                        rs.getString("rm_dc_line_key"),
                        rs.getInt("quantity_sent"),
                        rs.getInt("quantity_received"),
                        rs.getInt("rm_received_qty"),
                        parseStatus(rs.getString("rm_return_status")),
                        rs.getString("rm_payload_hash")));

        Map<RmDcLineKey, List<TrackerRow>> grouped = new LinkedHashMap<>();
        for (TrackerRow row : rows) {
            if (row.rmDcId() != null && row.rmDcLineKey() != null) {
                RmDcLineKey key = new RmDcLineKey(row.rmDcId(), row.rmDcLineKey());
                grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
            }
        }

        Map<RmDcLineKey, ExistingRmTrackerGroup> result = new LinkedHashMap<>();
        for (Map.Entry<RmDcLineKey, List<TrackerRow>> entry : grouped.entrySet()) {
            List<TrackerRow> groupRows = entry.getValue();
            int totalSent = groupRows.stream().mapToInt(r -> r.quantitySent()).sum();
            int totalTagged = groupRows.stream().mapToInt(r -> r.quantityReceived()).sum();
            TrackerRow first = groupRows.getFirst();
            result.put(
                    entry.getKey(),
                    new ExistingRmTrackerGroup(
                            entry.getKey(),
                            groupRows.stream().map(r -> r.id()).toList(),
                            first.rmPayloadHash(),
                            new ExistingTrackerState(
                                    totalSent,
                                    totalTagged,
                                    first.rmReceivedQty(),
                                    first.rmReturnStatus()),
                            groupRows.size() > 1));
        }
        return result;
    }

    @Override
    public AutoCreatedVendor getOrCreateVendor(String code, String name, Instant now) {
        JdbcTemplate jdbc = requireJdbc();
        String safeCode = (code != null && !code.isBlank())
                ? code.trim()
                : "RM-" + Math.abs(name.trim().toLowerCase().hashCode());
        String safeName = name.trim();
        List<UUID> existing = jdbc.query(
                "SELECT id FROM vendors WHERE LOWER(code) = LOWER(?)",
                (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "id"),
                safeCode);
        if (!existing.isEmpty()) {
            return new AutoCreatedVendor(existing.getFirst(), safeCode, safeName, false);
        }
        UUID newId = UUID.randomUUID();
        Timestamp ts = Timestamp.from(now);
        int inserted = jdbc.update("""
                INSERT INTO vendors (id, code, name, active, created_at, updated_at)
                VALUES (?, ?, ?, TRUE, ?, ?)
                ON CONFLICT DO NOTHING
                """,
                newId, safeCode, safeName, ts, ts);
        if (inserted > 0) {
            return new AutoCreatedVendor(newId, safeCode, safeName, true);
        }
        UUID resolvedId = jdbc.queryForObject(
                "SELECT id FROM vendors WHERE LOWER(code) = LOWER(?)",
                (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "id"),
                safeCode);
        return new AutoCreatedVendor(resolvedId, safeCode, safeName, false);
    }

    @Override
    public void insertRmTrackersBatch(List<RmTrackerInsert> inserts) {
        if (inserts == null || inserts.isEmpty()) {
            return;
        }
        requireJdbc().batchUpdate("""
                INSERT INTO vendor_dc_trackers (
                    id, sc_id, sc_product_id, snapshot_step_id, vendor_id, dc_number,
                    quantity_sent, quantity_received, status, source, rm_dc_id,
                    rm_dc_line_key, rm_received_qty, rm_return_status, rm_dispatched_qty,
                    batch_no, rm_process_name, rm_created_at, rm_payload_hash,
                    created_at, updated_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?,
                    ?, 0, ?, 'RM', ?,
                    ?, ?, ?, ?,
                    ?, ?, ?, ?,
                    ?, ?
                )
                ON CONFLICT (rm_dc_id, rm_dc_line_key, sc_product_id) WHERE source = 'RM'
                DO NOTHING
                """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        RmTrackerInsert row = inserts.get(i);
                        Timestamp nowTs = Timestamp.from(row.now());
                        ps.setObject(1, row.id());
                        ps.setObject(2, row.scId());
                        ps.setObject(3, row.scProductId());
                        ps.setObject(4, row.snapshotStepId());
                        ps.setObject(5, row.vendorId());
                        ps.setString(6, row.dcNumber());
                        ps.setInt(7, row.quantitySent());
                        ps.setString(8, row.status().name());
                        ps.setString(9, row.rmDcId());
                        ps.setString(10, row.rmDcLineKey());
                        ps.setInt(11, row.rmReceivedQty());
                        ps.setString(12, row.rmReturnStatus().name());
                        ps.setInt(13, row.rmDispatchedQty());
                        ps.setString(14, row.batchNo());
                        ps.setString(15, row.rmProcessName());
                        ps.setTimestamp(16, row.rmCreatedAt() != null ? Timestamp.from(row.rmCreatedAt()) : null);
                        ps.setString(17, row.rmPayloadHash());
                        ps.setTimestamp(18, nowTs);
                        ps.setTimestamp(19, nowTs);
                    }

                    @Override
                    public int getBatchSize() {
                        return inserts.size();
                    }
                });
    }

    @Override
    public void applyRevisionUpdatesBatch(List<RmTrackerRevisionUpdate> updates) {
        if (updates == null || updates.isEmpty()) {
            return;
        }
        requireJdbc().batchUpdate("""
                UPDATE vendor_dc_trackers
                SET quantity_sent = CASE WHEN ? THEN quantity_sent ELSE ? END,
                    rm_received_qty = ?,
                    rm_return_status = ?,
                    rm_dispatched_qty = ?,
                    batch_no = COALESCE(?, batch_no),
                    rm_process_name = ?,
                    rm_created_at = COALESCE(?, rm_created_at),
                    rm_payload_hash = ?,
                    updated_at = ?
                WHERE source = 'RM'
                  AND rm_dc_id = ?
                  AND rm_dc_line_key = ?
                """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        RmTrackerRevisionUpdate u = updates.get(i);
                        ps.setBoolean(1, u.splitSet());
                        ps.setInt(2, u.quantitySent());
                        ps.setInt(3, u.rmReceivedQty());
                        ps.setString(4, u.rmReturnStatus().name());
                        ps.setInt(5, u.rmDispatchedQty());
                        ps.setString(6, u.batchNo());
                        ps.setString(7, u.rmProcessName());
                        ps.setTimestamp(8, u.rmCreatedAt() != null ? Timestamp.from(u.rmCreatedAt()) : null);
                        ps.setString(9, u.rmPayloadHash());
                        ps.setTimestamp(10, Timestamp.from(u.now()));
                        ps.setString(11, u.lineKey().rmDcId());
                        ps.setString(12, u.lineKey().rmDcLineKey());
                    }

                    @Override
                    public int getBatchSize() {
                        return updates.size();
                    }
                });
    }

    @Override
    public void insertAttentionsBatch(List<DcAttentionInsert> inserts) {
        if (inserts == null || inserts.isEmpty()) {
            return;
        }
        requireJdbc().batchUpdate("""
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
                        DcAttentionInsert item = inserts.get(i);
                        ps.setObject(1, item.id());
                        ps.setString(2, item.reasonCode().name());
                        ps.setString(3, item.severity());
                        ps.setString(4, item.rmScId());
                        ps.setObject(5, item.scId());
                        ps.setString(6, item.rmItemId());
                        ps.setString(7, item.scNumber());
                        ps.setString(8, item.detailJson());
                        ps.setString(9, item.fingerprint());
                        ps.setTimestamp(10, Timestamp.from(item.createdAt()));
                    }

                    @Override
                    public int getBatchSize() {
                        return inserts.size();
                    }
                });
    }

    @Override
    public int autoResolveOpenAttentionsByFingerprints(
            List<String> fingerprints,
            String resolutionNote,
            Instant resolvedAt) {
        if (fingerprints == null || fingerprints.isEmpty()) {
            return 0;
        }
        String[] fpArray = fingerprints.stream().distinct().toArray(String[]::new);
        return requireJdbc().update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    UPDATE rm_intake_attention
                    SET status = 'RESOLVED',
                        resolved_at = ?,
                        resolution_note = ?
                    WHERE status = 'OPEN'
                      AND fingerprint = ANY(?)
                      AND reason_code LIKE 'RM_DC_%'
                    """);
            ps.setTimestamp(1, Timestamp.from(resolvedAt));
            ps.setString(2, resolutionNote);
            ps.setArray(3, con.createArrayOf("text", fpArray));
            return ps;
        });
    }

    @Override
    public Optional<AttentionItemPayload> findAttentionById(UUID attentionId) {
        if (attentionId == null) {
            return Optional.empty();
        }
        List<AttentionItemPayload> rows = requireJdbc().query("""
                SELECT id, reason_code, status, rm_sc_id, sc_number, detail_json::text AS detail_json
                FROM rm_intake_attention
                WHERE id = ?
                """,
                (rs, rowNum) -> new AttentionItemPayload(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("reason_code"),
                        rs.getString("status"),
                        rs.getString("rm_sc_id"),
                        rs.getString("sc_number"),
                        rs.getString("detail_json")),
                attentionId);
        return rows.stream().findFirst();
    }

    @Override
    public void markAttentionResolved(UUID attentionId, UUID actorId, String resolutionNote, Instant resolvedAt) {
        requireJdbc().update("""
                UPDATE rm_intake_attention
                SET status = 'RESOLVED',
                    resolved_by = ?,
                    resolved_at = ?,
                    resolution_note = ?
                WHERE id = ? AND status = 'OPEN'
                """,
                actorId,
                Timestamp.from(resolvedAt),
                resolutionNote,
                attentionId);
    }

    @Override
    public void markAttentionDismissed(UUID attentionId, UUID actorId, String note, Instant dismissedAt) {
        requireJdbc().update("""
                UPDATE rm_intake_attention
                SET status = 'DISMISSED',
                    resolved_by = ?,
                    resolved_at = ?,
                    resolution_note = ?
                WHERE id = ? AND status = 'OPEN'
                """,
                actorId,
                Timestamp.from(dismissedAt),
                note,
                attentionId);
    }

    private static VendorDcStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return VendorDcStatus.valueOf(raw);
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbcTemplate;
    }

    private record TrackerRow(
            UUID id,
            String rmDcId,
            String rmDcLineKey,
            int quantitySent,
            int quantityReceived,
            int rmReceivedQty,
            VendorDcStatus rmReturnStatus,
            String rmPayloadHash) {
    }
}
