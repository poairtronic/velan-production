package com.velan.production.vendor.internal.infrastructure;

import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.CreateDcCommand;
import com.velan.production.vendor.internal.domain.VendorDcRepository;
import com.velan.production.vendor.internal.domain.VendorDcTracker;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcVendorDcRepository implements VendorDcRepository {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public JdbcVendorDcRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this(jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null);
    }

    public JdbcVendorDcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public VendorDcTracker create(CreateDcCommand command, UUID actorId, Instant now) {
        JdbcTemplate jdbc = requireJdbc();

        // SQL 1: Lock sc_products FOR UPDATE + validate SC ACTIVE, product/step/vendor
        List<CreateContextRow> ctxRows = jdbc.query(
                """
                SELECT sp.id AS sc_product_id,
                       sh.status AS sc_status,
                       spts.id AS snapshot_step_id,
                       spts.scoped_piece_id,
                       op.kind AS operation_kind,
                       v.id AS vendor_id,
                       v.active AS vendor_active
                FROM sc_products sp
                JOIN sc_headers sh ON sh.id = sp.sc_id
                LEFT JOIN sc_product_template_steps spts
                  ON spts.id = ? AND spts.sc_product_id = sp.id AND spts.sc_id = sp.sc_id
                LEFT JOIN operations op ON op.id = spts.operation_id
                LEFT JOIN vendors v ON v.id = ?
                WHERE sp.id = ? AND sp.sc_id = ?
                FOR UPDATE OF sp
                """,
                (rs, rowNum) -> new CreateContextRow(
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("sc_status"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        MasterDataQuerySupport.readUuid(rs, "scoped_piece_id"),
                        rs.getString("operation_kind"),
                        MasterDataQuerySupport.readUuid(rs, "vendor_id"),
                        (Boolean) rs.getObject("vendor_active")),
                command.snapshotStepId(),
                command.vendorId(),
                command.scProductId(),
                command.scId());

        if (ctxRows.isEmpty()) {
            throw new BusinessRuleException(
                    "Size Card product " + command.scProductId() + " does not belong to Size Card " + command.scId());
        }
        CreateContextRow ctx = ctxRows.getFirst();
        if (!"ACTIVE".equals(ctx.scStatus())) {
            throw new BusinessRuleException("Size Card must be ACTIVE (was " + ctx.scStatus() + ")");
        }
        if (ctx.snapshotStepId() == null) {
            throw new BusinessRuleException(
                    "Step " + command.snapshotStepId() + " does not belong to sc_product " + command.scProductId());
        }
        if (ctx.scopedPieceId() != null) {
            throw new BusinessRuleException("Vendor DC step must be a product-level step (not piece-scoped)");
        }
        if ("QC".equalsIgnoreCase(ctx.operationKind())) {
            throw new BusinessRuleException(
                    "Step must be an OPERATION step (was " + ctx.operationKind() + ")");
        }
        if (ctx.vendorId() == null || !Boolean.TRUE.equals(ctx.vendorActive())) {
            throw new BusinessRuleException("Vendor " + command.vendorId() + " not found or inactive");
        }

        // SQL 2: Compute eligible untagged IN_PRODUCTION PENDING VENDOR ops and outstanding qty across open DCs
        CapacityRow cap = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT
                                (SELECT COUNT(*)
                                 FROM piece_operations po
                                 JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                                 WHERE pc.sc_product_id = ?
                                   AND po.snapshot_step_id = ?
                                   AND po.status = 'PENDING'
                                   AND po.vendor_dc_tracker_id IS NULL
                                   AND pc.status = 'IN_PRODUCTION') AS eligible_count,
                                (SELECT COALESCE(SUM(vdt.quantity_sent - (
                                            SELECT COUNT(*)
                                            FROM piece_operations po2
                                            WHERE po2.vendor_dc_tracker_id = vdt.id
                                              AND po2.status <> 'SUPERSEDED'
                                        )), 0)
                                 FROM vendor_dc_trackers vdt
                                 WHERE vdt.sc_product_id = ?
                                   AND vdt.snapshot_step_id = ?
                                   AND vdt.status = ANY(?)) AS outstanding_count
                            """);
                    ps.setObject(1, command.scProductId());
                    ps.setObject(2, command.snapshotStepId());
                    ps.setObject(3, command.scProductId());
                    ps.setObject(4, command.snapshotStepId());
                    ps.setArray(5, con.createArrayOf("varchar", VendorDcStatus.openStateNames()));
                    return ps;
                },
                rs -> rs.next()
                        ? new CapacityRow(rs.getInt("eligible_count"), rs.getInt("outstanding_count"))
                        : new CapacityRow(0, 0));

        if (cap.outstanding() + command.quantitySent() > cap.eligible()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "DC quantity_sent (" + command.quantitySent() + ") plus outstanding ("
                            + cap.outstanding() + ") exceeds eligible untagged PENDING pieces ("
                            + cap.eligible() + ")");
        }

        // SQL 3: Insert manual DC tracker
        UUID dcId = UUID.randomUUID();
        Timestamp ts = Timestamp.from(now);
        try {
            List<VendorDcTracker> inserted = jdbc.query(
                    """
                    INSERT INTO vendor_dc_trackers (
                        id, sc_id, sc_product_id, snapshot_step_id, vendor_id,
                        dc_number, quantity_sent, quantity_received, status, source,
                        created_at, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, 0, 'OPEN', 'MANUAL', ?, ?)
                    RETURNING id, sc_id, sc_product_id, snapshot_step_id, vendor_id,
                              dc_number, quantity_sent, quantity_received, status, source,
                              rm_dc_id, closed_reason, closed_by, closed_at, created_at, updated_at
                    """,
                    (rs, rowNum) -> mapTracker(rs),
                    dcId,
                    command.scId(),
                    command.scProductId(),
                    command.snapshotStepId(),
                    command.vendorId(),
                    command.dcNumber().trim(),
                    command.quantitySent(),
                    ts,
                    ts);
            return inserted.getFirst();
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Duplicate DC number '" + command.dcNumber().trim() + "' for vendor " + command.vendorId());
        }
    }

    @Override
    public Optional<VendorDcTracker> lock(UUID dcId) {
        JdbcTemplate jdbc = requireJdbc();
        List<VendorDcTracker> rows = jdbc.query(
                """
                SELECT id, sc_id, sc_product_id, snapshot_step_id, vendor_id,
                       dc_number, quantity_sent, quantity_received, status, source,
                       rm_dc_id, closed_reason, closed_by, closed_at, created_at, updated_at
                FROM vendor_dc_trackers
                WHERE id = ?
                FOR UPDATE
                """,
                (rs, rowNum) -> mapTracker(rs),
                dcId);
        return rows.stream().findFirst();
    }

    @Override
    public int outstandingFor(UUID scProductId, UUID snapshotStepId) {
        JdbcTemplate jdbc = requireJdbc();
        Integer val = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT COALESCE(SUM(vdt.quantity_sent - (
                                       SELECT COUNT(*)
                                       FROM piece_operations po2
                                       WHERE po2.vendor_dc_tracker_id = vdt.id
                                         AND po2.status <> 'SUPERSEDED'
                                   )), 0) AS outstanding_count
                            FROM vendor_dc_trackers vdt
                            WHERE vdt.sc_product_id = ?
                              AND vdt.snapshot_step_id = ?
                              AND vdt.status = ANY(?)
                            """);
                    ps.setObject(1, scProductId);
                    ps.setObject(2, snapshotStepId);
                    ps.setArray(3, con.createArrayOf("varchar", VendorDcStatus.openStateNames()));
                    return ps;
                },
                rs -> rs.next() ? rs.getInt("outstanding_count") : 0);
        return val != null ? val : 0;
    }

    @Override
    public VendorDcTracker tag(UUID dcId, int quantityReceived, List<UUID> pieceIds, UUID actorId, Instant now) {
        return tagReturningOps(dcId, pieceIds, actorId, now).tracker();
    }

    @Override
    public TagResult tagReturningOps(UUID dcId, List<UUID> pieceIds, UUID actorId, Instant now) {
        JdbcTemplate jdbc = requireJdbc();

        // SQL 1: Lock sc_products FOR UPDATE before locking DC or pieces (same lock order as DC create)
        jdbc.query(
                "SELECT sp.id FROM sc_products sp WHERE sp.id = (SELECT sc_product_id FROM vendor_dc_trackers WHERE id = ?) FOR UPDATE",
                rs -> null,
                dcId);

        // SQL 2: Lock DC FOR UPDATE and validate status/source/quantity
        VendorDcTracker dc = lock(dcId)
                .orElseThrow(() -> new NotFoundException("Vendor DC tracker not found: " + dcId));
        if (!VendorDcStatus.OPEN_STATES.contains(dc.status())) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Vendor DC " + dcId + " is not open for inward (status: " + dc.status() + ")");
        }
        if (dc.source() == VendorDcSource.RM) {
            RmCapRow rmCap = jdbc.queryForObject(
                    """
                    SELECT vdt.rm_received_qty,
                           COALESCE((
                               SELECT SUM(sib.quantity_received)
                               FROM vendor_dc_trackers sib
                               WHERE sib.source = 'RM'
                                 AND sib.rm_dc_id = vdt.rm_dc_id
                                 AND sib.rm_dc_line_key = vdt.rm_dc_line_key
                           ), vdt.quantity_received) AS line_tagged_qty
                    FROM vendor_dc_trackers vdt
                    WHERE vdt.id = ?
                    """,
                    (rs, rowNum) -> new RmCapRow(rs.getInt("rm_received_qty"), rs.getInt("line_tagged_qty")),
                    dcId);
            if (rmCap != null && (rmCap.lineTaggedQty() + pieceIds.size()) > rmCap.rmReceivedQty()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Inward quantity (" + pieceIds.size() + ") plus already tagged ("
                                + rmCap.lineTaggedQty() + ") exceeds RM received quantity (" + rmCap.rmReceivedQty() + ")");
            }
        }
        int newQtyReceived = dc.quantityReceived() + pieceIds.size();
        if (newQtyReceived > dc.quantitySent()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Inward quantity (" + pieceIds.size() + ") plus already received ("
                            + dc.quantityReceived() + ") exceeds quantity_sent (" + dc.quantitySent() + ")");
        }

        // SQL 3: Lock target pieces + their latest non-SUPERSEDED op for dc.snapshotStepId()
        List<InwardPieceOpRow> lockedPieces = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT pc.id AS piece_id,
                                   pc.sc_product_id,
                                   pc.status AS piece_status,
                                   po.id AS piece_operation_id,
                                   po.status AS op_status,
                                   po.vendor_dc_tracker_id
                            FROM pieces pc
                            LEFT JOIN piece_operations po
                              ON po.piece_id = pc.id
                             AND po.sc_id = pc.sc_id
                             AND po.snapshot_step_id = ?
                             AND po.status <> 'SUPERSEDED'
                             AND NOT EXISTS (
                                 SELECT 1
                                 FROM piece_operations newer_po
                                 WHERE newer_po.piece_id = po.piece_id
                                   AND newer_po.snapshot_step_id = po.snapshot_step_id
                                   AND newer_po.status <> 'SUPERSEDED'
                                   AND newer_po.attempt_no > po.attempt_no
                             )
                            WHERE pc.id = ANY(?)
                            ORDER BY pc.id ASC
                            FOR UPDATE OF pc
                            """);
                    ps.setObject(1, dc.snapshotStepId());
                    ps.setArray(2, con.createArrayOf("uuid", pieceIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> new InwardPieceOpRow(
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("piece_status"),
                        MasterDataQuerySupport.readUuid(rs, "piece_operation_id"),
                        rs.getString("op_status"),
                        MasterDataQuerySupport.readUuid(rs, "vendor_dc_tracker_id")));

        Map<UUID, InwardPieceOpRow> byPieceId = new LinkedHashMap<>();
        for (InwardPieceOpRow row : lockedPieces) {
            byPieceId.put(row.pieceId(), row);
        }
        List<UUID> opIds = new ArrayList<>(pieceIds.size());
        for (UUID pieceId : pieceIds) {
            InwardPieceOpRow row = byPieceId.get(pieceId);
            if (row == null) {
                throw new NotFoundException("Piece not found: " + pieceId);
            }
            if (!dc.scProductId().equals(row.scProductId())) {
                throw new BusinessRuleException(
                        "Piece " + pieceId + " does not belong to DC sc_product " + dc.scProductId());
            }
            if (!"IN_PRODUCTION".equals(row.pieceStatus())) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Piece " + pieceId + " must be IN_PRODUCTION for vendor inward (was " + row.pieceStatus() + ")");
            }
            if (row.pieceOperationId() == null) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Piece " + pieceId + " has no active operation for step " + dc.snapshotStepId());
            }
            if (row.vendorDcTrackerId() != null) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Operation " + row.pieceOperationId() + " is already tagged to DC " + row.vendorDcTrackerId());
            }
            if (!"PENDING".equals(row.opStatus())) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Operation " + row.pieceOperationId() + " must be PENDING to tag on DC (was "
                                + row.opStatus() + ")");
            }
            opIds.add(row.pieceOperationId());
        }

        // SQL 4: Set-based tag piece_operations.vendor_dc_tracker_id
        int taggedCount = jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET vendor_dc_tracker_id = ?,
                        version = version + 1
                    WHERE id = ANY(?)
                      AND vendor_dc_tracker_id IS NULL
                      AND status = 'PENDING'
                    """);
            ps.setObject(1, dcId);
            ps.setArray(2, con.createArrayOf("uuid", opIds.toArray(UUID[]::new)));
            return ps;
        });
        if (taggedCount != opIds.size()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Concurrent modification while tagging piece operations to vendor DC " + dcId);
        }

        // SQL 5: Update DC quantity_received and status (PARTIAL or RECEIVED)
        VendorDcStatus nextStatus = newQtyReceived == dc.quantitySent()
                ? VendorDcStatus.RECEIVED
                : VendorDcStatus.PARTIAL;
        Timestamp ts = Timestamp.from(now);
        List<VendorDcTracker> updatedDc = jdbc.query(
                """
                UPDATE vendor_dc_trackers
                SET quantity_received = ?,
                    status = ?,
                    updated_at = ?
                WHERE id = ?
                RETURNING id, sc_id, sc_product_id, snapshot_step_id, vendor_id,
                          dc_number, quantity_sent, quantity_received, status, source,
                          rm_dc_id, closed_reason, closed_by, closed_at, created_at, updated_at
                """,
                (rs, rowNum) -> mapTracker(rs),
                newQtyReceived,
                nextStatus.name(),
                ts,
                dcId);
        VendorDcTracker resultDc = updatedDc.getFirst();

        // SQL 6: Set-based INSERT piece_events VENDOR_RETURNED
        String note = toJson(Map.of(
                "dcId", dc.id().toString(),
                "dcNumber", dc.dcNumber(),
                "vendorId", dc.vendorId().toString(),
                "snapshotStepId", dc.snapshotStepId().toString()));
        insertVendorReturnedEvents(jdbc, dc.scId(), pieceIds, opIds, actorId, ts, note);

        return new TagResult(resultDc, List.copyOf(opIds));
    }

    private static void insertVendorReturnedEvents(
            JdbcTemplate jdbc,
            UUID scId,
            List<UUID> pieceIds,
            List<UUID> opIds,
            UUID actorId,
            Timestamp ts,
            String note) {
        UUID[] eventIds = new UUID[pieceIds.size()];
        UUID[] scIds = new UUID[pieceIds.size()];
        UUID[] pcIds = new UUID[pieceIds.size()];
        UUID[] poIds = new UUID[pieceIds.size()];
        String[] eventTypes = new String[pieceIds.size()];
        UUID[] actors = new UUID[pieceIds.size()];
        Timestamp[] occurredAts = new Timestamp[pieceIds.size()];
        String[] notes = new String[pieceIds.size()];
        for (int i = 0; i < pieceIds.size(); i++) {
            eventIds[i] = UUID.randomUUID();
            scIds[i] = scId;
            pcIds[i] = pieceIds.get(i);
            poIds[i] = opIds.get(i);
            eventTypes[i] = "VENDOR_RETURNED";
            actors[i] = actorId;
            occurredAts[i] = ts;
            notes[i] = note;
        }
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO piece_events (
                        id, sc_id, piece_id, piece_operation_id,
                        event_type, from_status, to_status,
                        actor_id, occurred_at, note
                    )
                    SELECT u.id, u.sc_id, u.piece_id, u.piece_operation_id,
                           u.event_type, 'PENDING', 'PENDING',
                           u.actor_id, u.occurred_at, u.note
                    FROM unnest(
                        ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[],
                        ?::varchar[], ?::uuid[], ?::timestamptz[], ?::text[]
                    ) AS u(id, sc_id, piece_id, piece_operation_id, event_type, actor_id, occurred_at, note)
                    """);
            ps.setArray(1, con.createArrayOf("uuid", eventIds));
            ps.setArray(2, con.createArrayOf("uuid", scIds));
            ps.setArray(3, con.createArrayOf("uuid", pcIds));
            ps.setArray(4, con.createArrayOf("uuid", poIds));
            ps.setArray(5, con.createArrayOf("varchar", eventTypes));
            ps.setArray(6, con.createArrayOf("uuid", actors));
            ps.setArray(7, con.createArrayOf("timestamptz", occurredAts));
            ps.setArray(8, con.createArrayOf("text", notes));
            return ps;
        });
    }

    private static String toJson(Map<String, Object> payload) {
        try {
            return JSON.writeValueAsString(payload);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize VENDOR_RETURNED piece_events note", e);
        }
    }

    @Override
    public VendorDcTracker close(UUID dcId, VendorDcStatus targetStatus, String reason, UUID actorId, Instant now) {
        JdbcTemplate jdbc = requireJdbc();
        VendorDcTracker current = lock(dcId)
                .orElseThrow(() -> new NotFoundException("Vendor DC tracker not found: " + dcId));
        if (!VendorDcStatus.OPEN_STATES.contains(current.status())) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Vendor DC " + dcId + " cannot be closed from status " + current.status());
        }
        Timestamp ts = Timestamp.from(now);
        List<VendorDcTracker> updated = jdbc.query(
                """
                UPDATE vendor_dc_trackers
                SET status = ?,
                    closed_reason = ?,
                    closed_by = ?,
                    closed_at = ?,
                    updated_at = ?
                WHERE id = ?
                RETURNING id, sc_id, sc_product_id, snapshot_step_id, vendor_id,
                          dc_number, quantity_sent, quantity_received, status, source,
                          rm_dc_id, closed_reason, closed_by, closed_at, created_at, updated_at
                """,
                (rs, rowNum) -> mapTracker(rs),
                targetStatus.name(),
                reason,
                actorId,
                ts,
                ts,
                dcId);
        return updated.getFirst();
    }

    private static VendorDcTracker mapTracker(ResultSet rs) throws SQLException {
        Timestamp closedAt = rs.getTimestamp("closed_at");
        Timestamp createdAt = rs.getTimestamp("created_at");
        Timestamp updatedAt = rs.getTimestamp("updated_at");
        return new VendorDcTracker(
                MasterDataQuerySupport.readUuid(rs, "id"),
                MasterDataQuerySupport.readUuid(rs, "sc_id"),
                MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                MasterDataQuerySupport.readUuid(rs, "vendor_id"),
                rs.getString("dc_number"),
                rs.getInt("quantity_sent"),
                rs.getInt("quantity_received"),
                VendorDcStatus.valueOf(rs.getString("status")),
                VendorDcSource.valueOf(rs.getString("source")),
                rs.getString("rm_dc_id"),
                rs.getString("closed_reason"),
                MasterDataQuerySupport.readUuid(rs, "closed_by"),
                closedAt == null ? null : closedAt.toInstant(),
                createdAt == null ? null : createdAt.toInstant(),
                updatedAt == null ? null : updatedAt.toInstant());
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is required");
        }
        return jdbcTemplate;
    }

    private record InwardPieceOpRow(
            UUID pieceId,
            UUID scProductId,
            String pieceStatus,
            UUID pieceOperationId,
            String opStatus,
            UUID vendorDcTrackerId) {
    }

    private record CreateContextRow(
            UUID scProductId,
            String scStatus,
            UUID snapshotStepId,
            UUID scopedPieceId,
            String operationKind,
            UUID vendorId,
            Boolean vendorActive
    ) {
    }

    private record CapacityRow(int eligible, int outstanding) {
    }

    private record RmCapRow(int rmReceivedQty, int lineTaggedQty) {
    }
}
