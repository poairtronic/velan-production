package com.velan.production.vendor.internal.infrastructure;

import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.vendor.api.domain.AttentionType;
import com.velan.production.vendor.api.VendorDcDtos.InwardCandidateItem;
import com.velan.production.vendor.api.VendorDcDtos.InwardCandidatesResponse;
import com.velan.production.vendor.api.VendorDcDtos.ProductVendorStatusResponse;
import com.velan.production.vendor.api.VendorDcDtos.ProductVendorStepStatus;
import com.velan.production.vendor.api.VendorDcDtos.TaggedPieceItem;
import com.velan.production.vendor.api.VendorDcDtos.VendorAttentionItem;
import com.velan.production.vendor.api.VendorDcDtos.VendorAttentionResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcDetailResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcPageResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcSummaryRow;
import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.VendorDcReadRepository;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcVendorDcReadRepository implements VendorDcReadRepository {

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public JdbcVendorDcReadRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this(jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null);
    }

    public JdbcVendorDcReadRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public VendorDcPageResponse listVendorDcs(
            UUID scId,
            UUID scProductId,
            UUID vendorId,
            VendorDcStatus status,
            VendorDcSource source,
            int page,
            int size) {
        JdbcTemplate jdbc = requireJdbc();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (scId != null) {
            where.append(" AND vdt.sc_id = ?");
            params.add(scId);
        }
        if (scProductId != null) {
            where.append(" AND vdt.sc_product_id = ?");
            params.add(scProductId);
        }
        if (vendorId != null) {
            where.append(" AND vdt.vendor_id = ?");
            params.add(vendorId);
        }
        if (status != null) {
            where.append(" AND vdt.status = ?");
            params.add(status.name());
        }
        if (source != null) {
            where.append(" AND vdt.source = ?");
            params.add(source.name());
        }

        // SQL 1: Total count
        Long totalObj = jdbc.queryForObject(
                "SELECT COUNT(*) FROM vendor_dc_trackers vdt" + where,
                Long.class,
                params.toArray());
        long total = totalObj != null ? totalObj : 0L;

        // SQL 2: Page rows
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(size);
        pageParams.add((long) page * size);
        List<VendorDcSummaryRow> items = jdbc.query(
                """
                SELECT vdt.id,
                       vdt.dc_number,
                       vdt.vendor_id,
                       v.name AS vendor_name,
                       vdt.sc_id,
                       sh.sc_number,
                       vdt.sc_product_id,
                       pr.name AS product_name,
                       vdt.snapshot_step_id,
                       op.name AS step_name,
                       vdt.quantity_sent,
                       vdt.quantity_received,
                       GREATEST(0, vdt.quantity_sent - (
                           SELECT COUNT(*)
                           FROM piece_operations po
                           WHERE po.vendor_dc_tracker_id = vdt.id
                             AND po.status <> 'SUPERSEDED'
                       )) AS outstanding,
                       vdt.status,
                       vdt.source,
                       vdt.rm_return_status,
                       vdt.rm_received_qty,
                       GREATEST(0, vdt.rm_received_qty - vdt.quantity_received) AS awaiting_tag,
                       vdt.batch_no,
                       vdt.closed_reason,
                       vdt.closed_by,
                       vdt.closed_at,
                       vdt.created_at,
                       vdt.updated_at
                FROM vendor_dc_trackers vdt
                JOIN vendors v ON v.id = vdt.vendor_id
                LEFT JOIN sc_headers sh ON sh.id = vdt.sc_id
                LEFT JOIN sc_products sp ON sp.id = vdt.sc_product_id
                LEFT JOIN products pr ON pr.id = sp.product_id
                LEFT JOIN sc_product_template_steps spts ON spts.id = vdt.snapshot_step_id
                LEFT JOIN operations op ON op.id = spts.operation_id
                """ + where + " ORDER BY vdt.created_at DESC, vdt.id DESC LIMIT ? OFFSET ?",
                (rs, rowNum) -> mapSummaryRow(rs),
                pageParams.toArray());

        int totalPages = total == 0 ? 0 : (int) ((total + size - 1) / size);
        return new VendorDcPageResponse(items, page, size, total, totalPages);
    }

    @Override
    public VendorDcDetailResponse getVendorDcDetail(UUID dcId) {
        JdbcTemplate jdbc = requireJdbc();
        // SQL 1: Header
        List<VendorDcSummaryRow> headers = jdbc.query(
                """
                SELECT vdt.id,
                       vdt.dc_number,
                       vdt.vendor_id,
                       v.name AS vendor_name,
                       vdt.sc_id,
                       sh.sc_number,
                       vdt.sc_product_id,
                       pr.name AS product_name,
                       vdt.snapshot_step_id,
                       op.name AS step_name,
                       vdt.quantity_sent,
                       vdt.quantity_received,
                       GREATEST(0, vdt.quantity_sent - (
                           SELECT COUNT(*)
                           FROM piece_operations po
                           WHERE po.vendor_dc_tracker_id = vdt.id
                             AND po.status <> 'SUPERSEDED'
                       )) AS outstanding,
                       vdt.status,
                       vdt.source,
                       vdt.rm_return_status,
                       vdt.rm_received_qty,
                       GREATEST(0, vdt.rm_received_qty - vdt.quantity_received) AS awaiting_tag,
                       vdt.batch_no,
                       vdt.closed_reason,
                       vdt.closed_by,
                       vdt.closed_at,
                       vdt.created_at,
                       vdt.updated_at
                FROM vendor_dc_trackers vdt
                JOIN vendors v ON v.id = vdt.vendor_id
                LEFT JOIN sc_headers sh ON sh.id = vdt.sc_id
                LEFT JOIN sc_products sp ON sp.id = vdt.sc_product_id
                LEFT JOIN products pr ON pr.id = sp.product_id
                LEFT JOIN sc_product_template_steps spts ON spts.id = vdt.snapshot_step_id
                LEFT JOIN operations op ON op.id = spts.operation_id
                WHERE vdt.id = ?
                """,
                (rs, rowNum) -> mapSummaryRow(rs),
                dcId);
        if (headers.isEmpty()) {
            throw new NotFoundException("Vendor DC tracker not found: " + dcId);
        }

        // SQL 2: Tagged pieces
        List<TaggedPieceItem> tagged = jdbc.query(
                """
                SELECT pc.id AS piece_id,
                       pc.serial_number,
                       pc.status AS piece_status,
                       po.id AS piece_operation_id,
                       po.status AS op_status
                FROM piece_operations po
                JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                WHERE po.vendor_dc_tracker_id = ?
                  AND po.status <> 'SUPERSEDED'
                ORDER BY pc.serial_no ASC, pc.id ASC
                """,
                (rs, rowNum) -> new TaggedPieceItem(
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        rs.getString("serial_number"),
                        rs.getString("piece_status"),
                        MasterDataQuerySupport.readUuid(rs, "piece_operation_id"),
                        rs.getString("op_status")),
                dcId);

        return new VendorDcDetailResponse(headers.getFirst(), tagged);
    }

    @Override
    public InwardCandidatesResponse getInwardCandidates(UUID dcId) {
        JdbcTemplate jdbc = requireJdbc();
        // SQL 1: Load DC context
        List<DcCandidateContext> ctxList = jdbc.query(
                """
                SELECT id, sc_product_id, snapshot_step_id, quantity_sent, quantity_received, rm_received_qty, status, source
                FROM vendor_dc_trackers
                WHERE id = ?
                """,
                (rs, rowNum) -> new DcCandidateContext(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        rs.getInt("quantity_sent"),
                        rs.getInt("quantity_received"),
                        rs.getInt("rm_received_qty"),
                        VendorDcStatus.valueOf(rs.getString("status")),
                        VendorDcSource.valueOf(rs.getString("source"))),
                dcId);
        if (ctxList.isEmpty()) {
            throw new NotFoundException("Vendor DC tracker not found: " + dcId);
        }
        DcCandidateContext ctx = ctxList.getFirst();
        int sentRemaining = Math.max(0, ctx.quantitySent() - ctx.quantityReceived());
        int remainingCapacity = ctx.source() == VendorDcSource.RM
                ? Math.min(sentRemaining, Math.max(0, ctx.rmReceivedQty() - ctx.quantityReceived()))
                : sentRemaining;
        if (!VendorDcStatus.OPEN_STATES.contains(ctx.status())
                || remainingCapacity == 0) {
            return new InwardCandidatesResponse(dcId, remainingCapacity, List.of());
        }

        // SQL 2: Eligible candidates matching inward rules (IN_PRODUCTION, untagged non-SUPERSEDED PENDING op)
        List<InwardCandidateItem> candidates = jdbc.query(
                """
                SELECT pc.id AS piece_id,
                       pc.serial_number,
                       pc.status AS piece_status,
                       po.id AS piece_operation_id
                FROM pieces pc
                JOIN piece_operations po
                  ON po.piece_id = pc.id
                 AND po.sc_id = pc.sc_id
                 AND po.snapshot_step_id = ?
                 AND po.status = 'PENDING'
                 AND po.vendor_dc_tracker_id IS NULL
                 AND NOT EXISTS (
                     SELECT 1
                     FROM piece_operations newer_po
                     WHERE newer_po.piece_id = po.piece_id
                       AND newer_po.snapshot_step_id = po.snapshot_step_id
                       AND newer_po.status <> 'SUPERSEDED'
                       AND newer_po.attempt_no > po.attempt_no
                 )
                WHERE pc.sc_product_id = ?
                  AND pc.status = 'IN_PRODUCTION'
                ORDER BY pc.serial_no ASC, pc.id ASC
                """,
                (rs, rowNum) -> new InwardCandidateItem(
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        rs.getString("serial_number"),
                        rs.getString("piece_status"),
                        MasterDataQuerySupport.readUuid(rs, "piece_operation_id")),
                ctx.snapshotStepId(),
                ctx.scProductId());

        return new InwardCandidatesResponse(dcId, remainingCapacity, candidates);
    }

    @Override
    public ProductVendorStatusResponse getProductVendorStatus(UUID scProductId) {
        JdbcTemplate jdbc = requireJdbc();
        // SQL 1: Verify sc_product exists
        Integer exists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sc_products WHERE id = ?",
                Integer.class,
                scProductId);
        if (exists == null || exists == 0) {
            throw new NotFoundException("Size Card product not found: " + scProductId);
        }

        // SQL 2: Aggregate per VENDOR step
        List<ProductVendorStepStatus> steps = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT spts.id AS snapshot_step_id,
                                   spts.step_order,
                                   op.code AS operation_code,
                                   op.name AS operation_name,
                                   COALESCE(dc_agg.sent, 0) AS sent,
                                   COALESCE(dc_agg.received, 0) AS received,
                                   COALESCE(dc_agg.outstanding, 0) AS outstanding,
                                   (SELECT COUNT(*)
                                    FROM piece_operations po
                                    JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                                    WHERE pc.sc_product_id = spts.sc_product_id
                                      AND po.snapshot_step_id = spts.id
                                      AND po.status = 'PENDING'
                                      AND po.vendor_dc_tracker_id IS NULL
                                      AND pc.status = 'IN_PRODUCTION') AS eligible
                            FROM sc_product_template_steps spts
                            JOIN operations op ON op.id = spts.operation_id
                            LEFT JOIN (
                                SELECT vdt.snapshot_step_id,
                                       SUM(vdt.quantity_sent) AS sent,
                                       SUM(vdt.quantity_received) AS received,
                                       SUM(GREATEST(0, vdt.quantity_sent - (
                                           SELECT COUNT(*)
                                           FROM piece_operations po2
                                           WHERE po2.vendor_dc_tracker_id = vdt.id
                                             AND po2.status <> 'SUPERSEDED'
                                       ))) AS outstanding
                                FROM vendor_dc_trackers vdt
                                WHERE vdt.sc_product_id = ?
                                  AND vdt.status = ANY(?)
                                GROUP BY vdt.snapshot_step_id
                            ) dc_agg ON dc_agg.snapshot_step_id = spts.id
                            WHERE spts.sc_product_id = ?
                              AND spts.scoped_piece_id IS NULL
                              AND op.kind IN ('IN_HOUSE', 'VENDOR')
                            ORDER BY spts.step_order ASC
                            """);
                    ps.setObject(1, scProductId);
                    ps.setArray(2, con.createArrayOf("varchar", VendorDcStatus.openStateNames()));
                    ps.setObject(3, scProductId);
                    return ps;
                },
                (rs, rowNum) -> {
                    int sent = rs.getInt("sent");
                    int received = rs.getInt("received");
                    int outstanding = rs.getInt("outstanding");
                    int eligible = rs.getInt("eligible");
                    return new ProductVendorStepStatus(
                            MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                            rs.getInt("step_order"),
                            rs.getString("operation_code"),
                            rs.getString("operation_name"),
                            sent,
                            received,
                            outstanding,
                            eligible,
                            outstanding > eligible);
                });

        return new ProductVendorStatusResponse(scProductId, steps);
    }

    @Override
    public VendorAttentionResponse getVendorAttention() {
        JdbcTemplate jdbc = requireJdbc();
        // SQL 1: Derive CAPACITY_CONFLICT, RETURNED_AWAITING_QC, and OPEN_DC_ON_CANCELLED_SC in one query
        List<VendorAttentionItem> items = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT 'CAPACITY_CONFLICT' AS alert_type,
                                   sp.sc_id,
                                   sh.sc_number,
                                   sp.id AS sc_product_id,
                                   pr.name AS product_name,
                                   spts.id AS snapshot_step_id,
                                   op.name AS step_name,
                                   NULL::uuid AS dc_id,
                                   NULL::varchar AS dc_number,
                                   NULL::uuid AS vendor_id,
                                   NULL::varchar AS vendor_name,
                                   (dc_agg.outstanding - elig.eligible_count)::int AS alert_count
                            FROM (
                                SELECT vdt.sc_product_id,
                                       vdt.snapshot_step_id,
                                       SUM(GREATEST(0, vdt.quantity_sent - (
                                           SELECT COUNT(*)
                                           FROM piece_operations po2
                                           WHERE po2.vendor_dc_tracker_id = vdt.id
                                             AND po2.status <> 'SUPERSEDED'
                                       ))) AS outstanding
                                FROM vendor_dc_trackers vdt
                                WHERE vdt.status = ANY(?)
                                GROUP BY vdt.sc_product_id, vdt.snapshot_step_id
                            ) dc_agg
                            JOIN sc_products sp ON sp.id = dc_agg.sc_product_id
                            JOIN products pr ON pr.id = sp.product_id
                            JOIN sc_headers sh ON sh.id = sp.sc_id
                            JOIN sc_product_template_steps spts ON spts.id = dc_agg.snapshot_step_id
                            JOIN operations op ON op.id = spts.operation_id
                            CROSS JOIN LATERAL (
                                SELECT COUNT(*) AS eligible_count
                                FROM piece_operations po
                                JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                                WHERE pc.sc_product_id = dc_agg.sc_product_id
                                  AND po.snapshot_step_id = dc_agg.snapshot_step_id
                                  AND po.status = 'PENDING'
                                  AND po.vendor_dc_tracker_id IS NULL
                                  AND pc.status = 'IN_PRODUCTION'
                            ) elig
                            WHERE dc_agg.outstanding > elig.eligible_count

                            UNION ALL

                            SELECT 'RETURNED_AWAITING_QC' AS alert_type,
                                   vdt.sc_id,
                                   sh.sc_number,
                                   vdt.sc_product_id,
                                   pr.name AS product_name,
                                   vdt.snapshot_step_id,
                                   op.name AS step_name,
                                   vdt.id AS dc_id,
                                   vdt.dc_number,
                                   vdt.vendor_id,
                                   v.name AS vendor_name,
                                   COUNT(po.id)::int AS alert_count
                            FROM vendor_dc_trackers vdt
                            JOIN vendors v ON v.id = vdt.vendor_id
                            JOIN sc_headers sh ON sh.id = vdt.sc_id
                            JOIN sc_products sp ON sp.id = vdt.sc_product_id
                            JOIN products pr ON pr.id = sp.product_id
                            LEFT JOIN sc_product_template_steps spts ON spts.id = vdt.snapshot_step_id
                            LEFT JOIN operations op ON op.id = spts.operation_id
                            JOIN piece_operations po
                              ON po.vendor_dc_tracker_id = vdt.id
                             AND po.status = 'QC_PENDING'
                            GROUP BY vdt.sc_id, sh.sc_number, vdt.sc_product_id, pr.name,
                                     vdt.snapshot_step_id, op.name, vdt.id, vdt.dc_number,
                                     vdt.vendor_id, v.name

                            UNION ALL

                            SELECT 'OPEN_DC_ON_CANCELLED_SC' AS alert_type,
                                   vdt.sc_id,
                                   sh.sc_number,
                                   vdt.sc_product_id,
                                   pr.name AS product_name,
                                   vdt.snapshot_step_id,
                                   op.name AS step_name,
                                   vdt.id AS dc_id,
                                   vdt.dc_number,
                                   vdt.vendor_id,
                                   v.name AS vendor_name,
                                   1 AS alert_count
                            FROM vendor_dc_trackers vdt
                            JOIN sc_headers sh ON sh.id = vdt.sc_id
                            JOIN vendors v ON v.id = vdt.vendor_id
                            LEFT JOIN sc_products sp ON sp.id = vdt.sc_product_id
                            LEFT JOIN products pr ON pr.id = sp.product_id
                            LEFT JOIN sc_product_template_steps spts ON spts.id = vdt.snapshot_step_id
                            LEFT JOIN operations op ON op.id = spts.operation_id
                            WHERE vdt.status = ANY(?)
                              AND sh.status = 'CANCELLED'
                            """);
                    ps.setArray(1, con.createArrayOf("varchar", VendorDcStatus.openStateNames()));
                    ps.setArray(2, con.createArrayOf("varchar", VendorDcStatus.openStateNames()));
                    return ps;
                },
                (rs, rowNum) -> {
                    AttentionType type = AttentionType.valueOf(rs.getString("alert_type"));
                    String scNumber = rs.getString("sc_number");
                    String productName = rs.getString("product_name");
                    String dcNumber = rs.getString("dc_number");
                    String vendorName = rs.getString("vendor_name");
                    int count = rs.getInt("alert_count");
                    String msg = switch (type) {
                        case CAPACITY_CONFLICT -> "SC " + scNumber + " " + productName
                                + " has open DC capacity conflict (" + count + " short); short-close DC";
                        case RETURNED_AWAITING_QC -> "SC " + scNumber + " " + productName
                                + " returned via DC " + dcNumber + " from vendor " + vendorName;
                        case OPEN_DC_ON_CANCELLED_SC -> "Open DC " + dcNumber
                                + " on cancelled SC " + scNumber;
                    };
                    return new VendorAttentionItem(
                            type,
                            MasterDataQuerySupport.readUuid(rs, "sc_id"),
                            scNumber,
                            MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                            productName,
                            MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                            rs.getString("step_name"),
                            MasterDataQuerySupport.readUuid(rs, "dc_id"),
                            dcNumber,
                            MasterDataQuerySupport.readUuid(rs, "vendor_id"),
                            vendorName,
                            count,
                            msg);
                });
        return new VendorAttentionResponse(items);
    }

    private static VendorDcSummaryRow mapSummaryRow(ResultSet rs) throws SQLException {
        Timestamp closedAt = rs.getTimestamp("closed_at");
        Timestamp createdAt = rs.getTimestamp("created_at");
        Timestamp updatedAt = rs.getTimestamp("updated_at");
        String rmStatusRaw = rs.getString("rm_return_status");
        return new VendorDcSummaryRow(
                MasterDataQuerySupport.readUuid(rs, "id"),
                rs.getString("dc_number"),
                MasterDataQuerySupport.readUuid(rs, "vendor_id"),
                rs.getString("vendor_name"),
                MasterDataQuerySupport.readUuid(rs, "sc_id"),
                rs.getString("sc_number"),
                MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                rs.getString("product_name"),
                MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                rs.getString("step_name"),
                rs.getInt("quantity_sent"),
                rs.getInt("quantity_received"),
                rs.getInt("outstanding"),
                VendorDcStatus.valueOf(rs.getString("status")),
                VendorDcSource.valueOf(rs.getString("source")),
                rmStatusRaw != null && !rmStatusRaw.isBlank() ? VendorDcStatus.valueOf(rmStatusRaw) : null,
                rs.getInt("rm_received_qty"),
                rs.getInt("awaiting_tag"),
                rs.getString("batch_no"),
                rs.getString("closed_reason"),
                MasterDataQuerySupport.readUuid(rs, "closed_by"),
                closedAt != null ? closedAt.toInstant() : null,
                createdAt != null ? createdAt.toInstant() : null,
                updatedAt != null ? updatedAt.toInstant() : null);
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is required");
        }
        return jdbcTemplate;
    }

    private record DcCandidateContext(
            UUID id,
            UUID scProductId,
            UUID snapshotStepId,
            int quantitySent,
            int quantityReceived,
            int rmReceivedQty,
            VendorDcStatus status,
            VendorDcSource source) {
    }
}
