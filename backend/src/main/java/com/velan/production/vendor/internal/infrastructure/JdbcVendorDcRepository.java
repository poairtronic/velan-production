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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcVendorDcRepository implements VendorDcRepository {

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
        if (!"VENDOR".equals(ctx.operationKind())) {
            throw new BusinessRuleException(
                    "Step must be a VENDOR operation (was " + ctx.operationKind() + ")");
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
        throw new UnsupportedOperationException("VendorDcRepository.tag will be implemented in Phase 34.4");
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
}
