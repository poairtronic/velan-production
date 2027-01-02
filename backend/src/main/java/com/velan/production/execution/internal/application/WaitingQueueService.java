package com.velan.production.execution.internal.application;

import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.vendor.api.VendorMarkRmAssignmentPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class WaitingQueueService {

    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");

    /**
     * Single shared availability rule used by both Waiting Hall display/count and Confirm Schedule
     * (In-House and Vendor allocations) so what shows as available can always be locked & scheduled.
     */
    private static final String AVAILABLE_FOR_SCHEDULING_CONDITION = """
              AND po.status IN ('WAITING', 'READY', 'PENDING')
              AND po.daily_priority_entry_id IS NULL
              AND po.vendor_mark_id IS NULL
              AND (po.route_type IS DISTINCT FROM 'VENDOR')
              AND (CAST(:v2WaitingHall AS boolean) = TRUE OR o.kind <> 'VENDOR')
              AND sh.status = 'ACTIVE'
              AND p.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
              AND (s.scoped_piece_id IS NULL OR s.scoped_piece_id = po.piece_id)
              AND NOT EXISTS (
                  SELECT 1
                  FROM piece_operations po_prev
                  JOIN sc_product_template_steps s_prev ON s_prev.id = po_prev.snapshot_step_id
                  WHERE po_prev.piece_id = po.piece_id
                    AND po_prev.status <> 'SUPERSEDED'
                    AND s_prev.is_extra_process = FALSE
                    AND (s_prev.scoped_piece_id IS NULL OR s_prev.scoped_piece_id = po.piece_id)
                    AND s_prev.step_order < s.step_order
                    AND po_prev.status NOT IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'COMPLETED')
              )
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final AuditService auditService;

    @Autowired(required = false)
    private PieceEntryLinker pieceEntryLinker;

    @Autowired(required = false)
    private VendorMarkRmAssignmentPort vendorMarkRmAssignmentPort;

    @Autowired(required = false)
    private com.velan.production.shared.security.PermissionService permissionService;

    @org.springframework.beans.factory.annotation.Value("${app.integration.rm.vendor-dc-v2-enabled:false}")
    private boolean vendorDcV2Enabled;

    public WaitingQueueService(NamedParameterJdbcTemplate jdbc, AuditService auditService) {
        this.jdbc = jdbc;
        this.auditService = auditService;
    }

    @Autowired
    public WaitingQueueService(
            ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider,
            AuditService auditService) {
        this(jdbcProvider != null ? jdbcProvider.getIfAvailable() : null, auditService);
    }

    @Transactional(readOnly = true)
    public WaitingQueuePageResponse listWaitingQueue(
            UUID operationFamilyId,
            UUID operationId,
            UUID productId,
            String scNumber,
            String poNumber,
            int page,
            int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        int offset = safePage * safeSize;
        String scFilter = (scNumber != null && !scNumber.isBlank()) ? scNumber.trim() : null;
        String poFilter = (poNumber != null && !poNumber.isBlank()) ? poNumber.trim() : null;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("v2WaitingHall", vendorDcV2Enabled)
                .addValue("operationFamilyId", operationFamilyId)
                .addValue("operationId", operationId)
                .addValue("productId", productId)
                .addValue("scNumber", scFilter)
                .addValue("poNumber", poFilter)
                .addValue("limit", safeSize)
                .addValue("offset", offset);

        String whereClause = """
                WHERE 1=1
                """ + AVAILABLE_FOR_SCHEDULING_CONDITION + """
                  AND (CAST(:operationFamilyId AS uuid) IS NULL OR o.operation_family_id = CAST(:operationFamilyId AS uuid))
                  AND (CAST(:operationId AS uuid) IS NULL OR o.id = CAST(:operationId AS uuid))
                  AND (CAST(:productId AS uuid) IS NULL OR pr.id = CAST(:productId AS uuid))
                  AND (CAST(:scNumber AS text) IS NULL OR LOWER(sh.sc_number) LIKE LOWER(CONCAT('%', CAST(:scNumber AS text), '%')))
                  AND (CAST(:poNumber AS text) IS NULL OR LOWER(COALESCE(pur.po_number, '')) LIKE LOWER(CONCAT('%', CAST(:poNumber AS text), '%')))
                """;

        Long totalElementsObj = jdbc.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT 1
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id
                    JOIN sc_products sp ON sp.id = p.sc_product_id
                    JOIN sc_headers sh ON sh.id = sp.sc_id
                    LEFT JOIN purchase_orders pur ON pur.id = sh.po_id
                    JOIN products pr ON pr.id = sp.product_id
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    JOIN operations o ON o.id = s.operation_id
                    """ + whereClause + """
                    GROUP BY sh.id, sp.id, s.id
                ) grouped
                """, params, Long.class);
        long totalElements = totalElementsObj != null ? totalElementsObj : 0L;
        int totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / safeSize);

        List<WaitingQueueGroupItem> items = jdbc.query("""
                WITH grouped AS (
                    SELECT sh.id AS sc_id,
                           sh.sc_number,
                           COALESCE(pur.po_number, '') AS po_number,
                           sp.id AS sc_product_id,
                           pr.id AS product_id,
                           pr.name AS product_name,
                           ofam.id AS operation_family_id,
                           COALESCE(ofam.name, '') AS operation_family_name,
                           s.id AS snapshot_step_id,
                           o.id AS operation_id,
                           o.name AS operation_name,
                           o.section_id,
                           o.kind AS operation_kind,
                           COUNT(po.id) AS quantity,
                           MAX(COALESCE(
                               (SELECT MAX(po_prev.completed_at)
                                FROM piece_operations po_prev
                                JOIN sc_product_template_steps s_prev ON s_prev.id = po_prev.snapshot_step_id
                                WHERE po_prev.piece_id = po.piece_id
                                  AND s_prev.step_order < s.step_order
                                  AND po_prev.status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'COMPLETED')),
                               sh.created_at
                           )) AS queue_entered_at,
                           ARRAY_AGG(po.id::text || '|' || p.id::text || '|' || p.serial_number || '|' || po.status ORDER BY p.serial_no ASC) AS piece_refs
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id
                    JOIN sc_products sp ON sp.id = p.sc_product_id
                    JOIN sc_headers sh ON sh.id = sp.sc_id
                    LEFT JOIN purchase_orders pur ON pur.id = sh.po_id
                    JOIN products pr ON pr.id = sp.product_id
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    JOIN operations o ON o.id = s.operation_id
                    LEFT JOIN operation_families ofam ON ofam.id = o.operation_family_id
                    """ + whereClause + """
                    GROUP BY sh.id, sh.sc_number, pur.po_number, sp.id, pr.id, pr.name, ofam.id, ofam.name, s.id, o.id, o.name, o.section_id, o.kind
                    ORDER BY queue_entered_at ASC, sh.sc_number ASC, pr.name ASC, o.name ASC
                    LIMIT :limit OFFSET :offset
                )
                SELECT g.*,
                       COALESCE((
                           SELECT COUNT(*)
                           FROM sc_product_template_steps s_all
                           WHERE s_all.sc_product_id = g.sc_product_id
                             AND s_all.node_type = 'OPERATION'
                             AND s_all.scoped_piece_id IS NULL
                       ), 0) AS steps_total,
                       COALESCE((
                           SELECT COUNT(DISTINCT s_done.id)
                           FROM piece_operations po_done
                           JOIN sc_product_template_steps s_done ON s_done.id = po_done.snapshot_step_id
                           WHERE s_done.sc_product_id = g.sc_product_id
                             AND po_done.status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'COMPLETED')
                       ), 0) AS steps_completed,
                       (
                           SELECT o_last.name
                           FROM piece_operations po_last
                           JOIN sc_product_template_steps s_last ON s_last.id = po_last.snapshot_step_id
                           JOIN operations o_last ON o_last.id = s_last.operation_id
                           WHERE s_last.sc_product_id = g.sc_product_id
                             AND po_last.status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'COMPLETED')
                           ORDER BY s_last.step_order DESC
                           LIMIT 1
                       ) AS last_completed_operation
                FROM grouped g
                """, params, (rs, i) -> {
            java.sql.Array arr = rs.getArray("piece_refs");
            List<PieceRef> pieces = new java.util.ArrayList<>();
            if (arr != null) {
                String[] raw = (String[]) arr.getArray();
                for (String entry : raw) {
                    String[] parts = entry.split("\\|", 4);
                    if (parts.length == 4) {
                        pieces.add(new PieceRef(
                                UUID.fromString(parts[0]),
                                UUID.fromString(parts[1]),
                                parts[2],
                                parts[3]));
                    }
                }
            }
            UUID scId = rs.getObject("sc_id", UUID.class);
            UUID scProductId = rs.getObject("sc_product_id", UUID.class);
            UUID snapshotStepId = rs.getObject("snapshot_step_id", UUID.class);
            UUID opId = rs.getObject("operation_id", UUID.class);
            return new WaitingQueueGroupItem(
                    scId + "::" + scProductId + "::" + snapshotStepId,
                    scId,
                    rs.getString("sc_number"),
                    rs.getString("po_number"),
                    scProductId,
                    rs.getObject("product_id", UUID.class),
                    rs.getString("product_name"),
                    rs.getObject("operation_family_id", UUID.class),
                    rs.getString("operation_family_name"),
                    snapshotStepId,
                    opId,
                    rs.getString("operation_name"),
                    rs.getObject("section_id", UUID.class),
                    rs.getString("operation_kind"),
                    rs.getInt("steps_completed"),
                    rs.getInt("steps_total"),
                    rs.getString("last_completed_operation"),
                    rs.getInt("quantity"),
                    pieces);
        });

        return new WaitingQueuePageResponse(items, safePage, safeSize, totalElements, totalPages);
    }

    public record PieceRef(UUID pieceOperationId, UUID pieceId, String serialNumber, String status) {}

    public record WaitingQueueGroupItem(
            String groupKey,
            UUID scId,
            String scNumber,
            String poNumber,
            UUID scProductId,
            UUID productId,
            String productName,
            UUID operationFamilyId,
            String operationFamilyName,
            UUID snapshotStepId,
            UUID operationId,
            String operationName,
            UUID sectionId,
            String operationKind,
            int stepsCompleted,
            int stepsTotal,
            String lastCompletedOperation,
            int quantity,
            List<PieceRef> pieces) {}

    public record EligibleUserItem(UUID id, String name) {}

    public record AllocationItem(
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID operationId,
            String type,
            int quantity,
            UUID userId,
            LocalDate date,
            UUID vendorId,
            String rmVendorId,
            String rmVendorCode,
            String rmVendorName) {}

    public record UserAllocationSummary(UUID userId, String userName, int scheduledCount) {}

    public record VendorAllocationSummary(UUID vendorId, String vendorName, int markedCount) {}

    public record ScheduleAllocationsResponse(
            int totalScheduled,
            List<UserAllocationSummary> byUser,
            List<VendorAllocationSummary> byVendor) {}

    @Transactional(readOnly = true)
    public List<EligibleUserItem> listProducts() {
        return jdbc.query(
                "SELECT id, name FROM products WHERE active = TRUE ORDER BY name ASC",
                (rs, i) -> new EligibleUserItem(rs.getObject("id", UUID.class), rs.getString("name")));
    }

    @Transactional(readOnly = true)
    public List<EligibleUserItem> listEligibleUsers(UUID sectionId, String operationKind) {
        if ("QC".equalsIgnoreCase(operationKind)) {
            return jdbc.query("""
                    SELECT DISTINCT u.id, u.name
                    FROM users u
                    JOIN user_sections us ON us.user_id = u.id
                    JOIN user_roles ur ON ur.user_id = u.id
                    JOIN roles r ON r.id = ur.role_id
                    WHERE u.active = TRUE
                      AND us.section_id = :sectionId
                      AND r.name = 'QC'
                    ORDER BY u.name ASC
                    """, new MapSqlParameterSource()
                    .addValue("sectionId", sectionId),
                    (rs, i) -> new EligibleUserItem(
                            rs.getObject("id", UUID.class),
                            rs.getString("name")));
        }
        return jdbc.query("""
                SELECT DISTINCT u.id, u.name
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.id
                JOIN roles r ON r.id = ur.role_id
                WHERE u.active = TRUE
                  AND r.name IN ('OPERATOR', 'QC')
                ORDER BY u.name ASC
                """, new MapSqlParameterSource(),
                (rs, i) -> new EligibleUserItem(
                        rs.getObject("id", UUID.class),
                        rs.getString("name")));
    }

    @Transactional
    public ScheduleAllocationsResponse scheduleAllocations(List<AllocationItem> allocations, UUID actorId) {
        if (actorId == null) {
            throw new ValidationException("actorId is required");
        }
        boolean vendorRequestMode = vendorMarkRmAssignmentPort != null
                && vendorMarkRmAssignmentPort.isVendorRequestEnabled();
        Map<String, List<AllocationItem>> byLine = new java.util.LinkedHashMap<>();
        for (AllocationItem a : allocations) {
            if (a.quantity() < 1) {
                throw new ValidationException("Allocation quantity must be >= 1");
            }
            if ("IN_HOUSE".equalsIgnoreCase(a.type())) {
                if (a.userId() == null) {
                    throw new ValidationException("userId is required for IN_HOUSE allocation");
                }
            } else if ("VENDOR".equalsIgnoreCase(a.type())) {
                if (vendorRequestMode) {
                    if (a.scId() != null) {
                        List<String> sources = jdbc.queryForList(
                                "SELECT source FROM sc_headers WHERE id = :scId",
                                new MapSqlParameterSource("scId", a.scId()),
                                String.class);
                        if (!sources.isEmpty() && "MANUAL".equalsIgnoreCase(sources.getFirst())) {
                            throw new BusinessRuleException(
                                    "Cannot mark vendor operation on a manually created Size Card while "
                                            + "VENDOR_REQUEST_ENABLED is ON. Route this step in-house or create the Size Card in RM first.");
                        }
                    }
                    if (a.rmVendorId() == null || a.rmVendorId().isBlank()) {
                        throw new ValidationException("rmVendorId is required for VENDOR allocation when VENDOR_REQUEST_ENABLED is ON");
                    }
                } else if (a.vendorId() == null) {
                    throw new ValidationException("vendorId is required for VENDOR allocation");
                }
            } else {
                throw new ValidationException("Allocation type must be IN_HOUSE or VENDOR");
            }
            String key = a.scId() + "::" + a.scProductId() + "::" + a.snapshotStepId();
            byLine.computeIfAbsent(key, k -> new java.util.ArrayList<>()).add(a);
        }

        Map<UUID, Integer> userTotals = new java.util.LinkedHashMap<>();
        Map<UUID, Integer> vendorTotals = new java.util.LinkedHashMap<>();
        int totalScheduled = 0;

        for (List<AllocationItem> lineAllocs : byLine.values()) {
            AllocationItem first = lineAllocs.get(0);
            int requestedQty = lineAllocs.stream().mapToInt(a -> a.quantity()).sum();

            List<UUID> availablePoIds = jdbc.query("""
                    SELECT po.id
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id
                    JOIN sc_products sp ON sp.id = p.sc_product_id
                    JOIN sc_headers sh ON sh.id = sp.sc_id
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    JOIN operations o ON o.id = s.operation_id
                    WHERE po.sc_id = :scId
                      AND p.sc_product_id = :scProductId
                      AND po.snapshot_step_id = :snapshotStepId
                    """ + AVAILABLE_FOR_SCHEDULING_CONDITION + """
                    ORDER BY p.serial_no ASC
                    FOR UPDATE OF po
                    """, new MapSqlParameterSource()
                    .addValue("v2WaitingHall", vendorDcV2Enabled)
                    .addValue("scId", first.scId())
                    .addValue("scProductId", first.scProductId())
                    .addValue("snapshotStepId", first.snapshotStepId()),
                    (rs, i) -> rs.getObject("id", UUID.class));

            if (requestedQty > availablePoIds.size()) {
                String lineLabel = jdbc.queryForObject("""
                        SELECT sh.sc_number || ' / ' || pr.name || ' / ' || o.name
                        FROM sc_headers sh
                        JOIN sc_products sp ON sp.sc_id = sh.id AND sp.id = :scProductId
                        JOIN products pr ON pr.id = sp.product_id
                        JOIN sc_product_template_steps s ON s.id = :snapshotStepId
                        JOIN operations o ON o.id = s.operation_id
                        WHERE sh.id = :scId
                        """, new MapSqlParameterSource()
                        .addValue("scId", first.scId())
                        .addValue("scProductId", first.scProductId())
                        .addValue("snapshotStepId", first.snapshotStepId()), String.class);
                throw new ValidationException("Over-allocated line (" + lineLabel + "): requested " + requestedQty + ", available " + availablePoIds.size());
            }

            int cursor = 0;
            for (AllocationItem alloc : lineAllocs) {
                List<UUID> slice = availablePoIds.subList(cursor, cursor + alloc.quantity());
                cursor += alloc.quantity();

                // Map each piece_operation in slice to any pending S4 vendor rework decision on that piece
                List<Map<String, Object>> slicePieces = jdbc.queryForList("""
                        SELECT id AS po_id, piece_id
                        FROM piece_operations
                        WHERE id IN (:ids)
                        """, new MapSqlParameterSource("ids", slice));
                Map<UUID, VendorMarkRmAssignmentPort.PendingVendorReworkDecision> reworkDecisionByPoId = new java.util.LinkedHashMap<>();
                if (vendorMarkRmAssignmentPort != null) {
                    for (Map<String, Object> sp : slicePieces) {
                        UUID poId = (UUID) sp.get("po_id");
                        UUID pId = (UUID) sp.get("piece_id");
                        vendorMarkRmAssignmentPort.findPendingReworkDecisionForPiece(pId)
                                .ifPresent(d -> reworkDecisionByPoId.put(poId, d));
                    }
                }

                if ("VENDOR".equalsIgnoreCase(alloc.type())) {
                    List<UUID> reworkPoIds = new java.util.ArrayList<>();
                    List<UUID> freshPoIds = new java.util.ArrayList<>();
                    for (UUID poId : slice) {
                        if (reworkDecisionByPoId.containsKey(poId)) {
                            reworkPoIds.add(poId);
                        } else {
                            freshPoIds.add(poId);
                        }
                    }

                    // S4: Pieces held after PRODUCTION QC fail -> send action=REWORK to RM (no new vendor request!)
                    if (!reworkPoIds.isEmpty() && vendorRequestMode) {
                        String rwRmVendorId = alloc.rmVendorId().trim();
                        String rwVendorName = alloc.rmVendorName() != null ? alloc.rmVendorName().trim() : null;
                        UUID rwLocalVendorId = vendorMarkRmAssignmentPort.upsertRmVendor(
                                rwRmVendorId, alloc.rmVendorCode(), rwVendorName, true);
                        for (UUID poId : reworkPoIds) {
                            var dec = reworkDecisionByPoId.get(poId);
                            vendorMarkRmAssignmentPort.sendVendorReworkDecision(
                                    List.of(dec), poId, rwRmVendorId, rwVendorName, actorId);
                            jdbc.update("""
                                    UPDATE piece_operations
                                    SET route_type = 'VENDOR',
                                        routed_by = :routedBy,
                                        routed_at = NOW(),
                                        vendor_mark_id = :markId,
                                        version = version + 1
                                    WHERE id = :poId
                                    """, new MapSqlParameterSource()
                                    .addValue("routedBy", actorId)
                                    .addValue("markId", dec.vendorMarkId())
                                    .addValue("poId", poId));
                        }
                        vendorTotals.merge(rwLocalVendorId, reworkPoIds.size(), (a, b) -> a + b);
                        totalScheduled += reworkPoIds.size();
                    }

                    if (!freshPoIds.isEmpty()) {
                    List<Map<String, Object>> alreadySent = jdbc.queryForList("""
                            SELECT p.serial_number, o.name AS operation_name, v.name AS vendor_name, vm.dc_number
                            FROM piece_operations po_target
                            JOIN pieces p ON p.id = po_target.piece_id
                            JOIN sc_product_template_steps s ON s.id = po_target.snapshot_step_id
                            JOIN operations o ON o.id = s.operation_id
                            JOIN piece_operations po_existing
                              ON po_existing.piece_id = po_target.piece_id
                             AND po_existing.snapshot_step_id = po_target.snapshot_step_id
                            JOIN vendor_marks vm ON vm.id = po_existing.vendor_mark_id
                            LEFT JOIN vendors v ON v.id = vm.vendor_id
                            WHERE po_target.id IN (:poIds)
                              AND vm.status IN ('WAITING_FOR_DC', 'AT_VENDOR', 'PARTIALLY_RETURNED')
                            LIMIT 1
                            """, new MapSqlParameterSource("poIds", freshPoIds));
                    if (!alreadySent.isEmpty()) {
                        Map<String, Object> existing = alreadySent.getFirst();
                        String dcInfo = existing.get("dc_number") != null && !String.valueOf(existing.get("dc_number")).isBlank()
                                ? "DC " + existing.get("dc_number")
                                : "Waiting for DC";
                        throw new com.velan.production.shared.error.ConflictException(
                                com.velan.production.shared.error.ErrorCode.ERR_CONFLICT,
                                "Piece " + existing.get("serial_number") + " / " + existing.get("operation_name")
                                        + " is already out / assigned to " + existing.get("vendor_name")
                                        + " (" + dcInfo + "). Cannot send the same piece and operation twice.");
                    }

                    UUID markId = UUID.randomUUID();
                    UUID localVendorId;
                    UUID requestId = null;
                    String rmVendorId = null;
                    String requestedVendorName = null;
                    String verificationMode = null;
                    String sendStatus = null;

                    if (vendorRequestMode) {
                        rmVendorId = alloc.rmVendorId().trim();
                        requestedVendorName = alloc.rmVendorName() != null ? alloc.rmVendorName().trim() : null;
                        localVendorId = vendorMarkRmAssignmentPort.upsertRmVendor(
                                rmVendorId, alloc.rmVendorCode(), alloc.rmVendorName(), true);
                        requestId = UUID.randomUUID();
                        verificationMode = vendorMarkRmAssignmentPort.getCurrentVerificationMode();
                        sendStatus = "PENDING";
                    } else {
                        localVendorId = alloc.vendorId();
                    }

                    jdbc.update("""
                            INSERT INTO vendor_marks (
                                id, sc_id, sc_product_id, snapshot_step_id, operation_id,
                                vendor_id, quantity, status, created_by,
                                request_id, rm_vendor_id, verification_mode, send_status,
                                pending_qty, requested_rm_vendor_id, requested_vendor_name
                            ) VALUES (
                                :id, :scId, :scProductId, :snapshotStepId, :operationId,
                                :vendorId, :quantity, 'WAITING_FOR_DC', :createdBy,
                                :requestId, :rmVendorId, :verificationMode, :sendStatus,
                                :pendingQty, :requestedRmVendorId, :requestedVendorName
                            )
                            """, new MapSqlParameterSource()
                            .addValue("id", markId)
                            .addValue("scId", alloc.scId())
                            .addValue("scProductId", alloc.scProductId())
                            .addValue("snapshotStepId", alloc.snapshotStepId())
                            .addValue("operationId", alloc.operationId())
                            .addValue("vendorId", localVendorId)
                            .addValue("quantity", freshPoIds.size())
                            .addValue("createdBy", actorId)
                            .addValue("requestId", requestId)
                            .addValue("rmVendorId", rmVendorId)
                            .addValue("verificationMode", verificationMode)
                            .addValue("sendStatus", sendStatus)
                            .addValue("pendingQty", vendorRequestMode ? freshPoIds.size() : null)
                            .addValue("requestedRmVendorId", rmVendorId)
                            .addValue("requestedVendorName", requestedVendorName));

                    if (vendorRequestMode) {
                        Map<String, Object> meta = jdbc.queryForMap("""
                                SELECT sh.sc_number,
                                       COALESCE(pur.po_number, '') AS po_number,
                                       pr.name AS product_name,
                                       o.name AS operation_name
                                FROM sc_headers sh
                                LEFT JOIN purchase_orders pur ON pur.id = sh.po_id
                                JOIN sc_products sp ON sp.id = :scProductId AND sp.sc_id = sh.id
                                JOIN products pr ON pr.id = sp.product_id
                                JOIN operations o ON o.id = :operationId
                                WHERE sh.id = :scId
                                """, new MapSqlParameterSource()
                                .addValue("scId", alloc.scId())
                                .addValue("scProductId", alloc.scProductId())
                                .addValue("operationId", alloc.operationId()));
                        vendorMarkRmAssignmentPort.enqueueVendorDcRequest(
                                markId,
                                alloc.scId(),
                                rmVendorId,
                                String.valueOf(meta.get("sc_number")),
                                String.valueOf(meta.get("po_number")),
                                String.valueOf(meta.get("product_name")),
                                String.valueOf(meta.get("operation_name")),
                                freshPoIds.size(),
                                verificationMode,
                                requestId);
                    }

                    int updatedVendorOps = jdbc.update("""
                            UPDATE piece_operations
                            SET route_type = 'VENDOR',
                                routed_by = :routedBy,
                                routed_at = NOW(),
                                vendor_mark_id = :markId,
                                version = version + 1
                            WHERE id IN (:ids)
                              AND vendor_mark_id IS NULL
                              AND (route_type IS DISTINCT FROM 'VENDOR')
                            """, new MapSqlParameterSource()
                            .addValue("routedBy", actorId)
                            .addValue("markId", markId)
                            .addValue("ids", freshPoIds));
                    if (updatedVendorOps != freshPoIds.size()) {
                        throw new com.velan.production.shared.error.ConflictException(
                                com.velan.production.shared.error.ErrorCode.ERR_CONFLICT,
                                "One or more selected piece operations were already routed to a vendor.");
                    }

                    vendorTotals.merge(localVendorId, freshPoIds.size(), (a, b) -> a + b);
                    totalScheduled += freshPoIds.size();
                    }
                } else {
                    // S4: Held PRODUCTION QC failed piece assigned in-house -> send CLOSE_NO_REWORK to RM
                    if (!reworkDecisionByPoId.isEmpty() && vendorMarkRmAssignmentPort != null) {
                        vendorMarkRmAssignmentPort.sendInHouseCloseNoRework(
                                new java.util.ArrayList<>(reworkDecisionByPoId.values()), actorId);
                    }
                    // Two-step Release Work: In-house assignments start as UNRELEASED (is_released = FALSE).
                    // Multiple unreleased assignments for same user + product + step merge (Q2=A).
                    LocalDate assignedDate = alloc.date() != null ? alloc.date() : LocalDate.now(IST_ZONE);
                    List<UUID> existingUnreleasedIds = jdbc.queryForList("""
                            SELECT id
                              FROM daily_priority_entries
                             WHERE operator_id = :operatorId
                               AND sc_product_id = :scProductId
                               AND snapshot_step_id = :snapshotStepId
                               AND status = 'ACTIVE'
                               AND is_released = FALSE
                             LIMIT 1
                             FOR UPDATE
                            """, new MapSqlParameterSource()
                            .addValue("operatorId", alloc.userId())
                            .addValue("scProductId", alloc.scProductId())
                            .addValue("snapshotStepId", alloc.snapshotStepId()), UUID.class);

                    boolean mergedUnreleased = !existingUnreleasedIds.isEmpty();
                    UUID entryId;
                    if (mergedUnreleased) {
                        entryId = existingUnreleasedIds.get(0);
                    } else {
                        entryId = UUID.randomUUID();
                        jdbc.update("""
                                INSERT INTO daily_priority_entries (
                                    id, sc_id, sc_product_id, snapshot_step_id, operation_id,
                                    operator_id, priority_date, priority_rank, target_quantity,
                                    status, created_by, is_released, released_by, released_at
                                ) VALUES (
                                    :id, :scId, :scProductId, :snapshotStepId, :operationId,
                                    :operatorId, :priorityDate, :priorityRank, :targetQuantity,
                                    'ACTIVE', :createdBy, FALSE, NULL, NULL
                                )
                                """, new MapSqlParameterSource()
                                .addValue("id", entryId)
                                .addValue("scId", alloc.scId())
                                .addValue("scProductId", alloc.scProductId())
                                .addValue("snapshotStepId", alloc.snapshotStepId())
                                .addValue("operationId", alloc.operationId())
                                .addValue("operatorId", alloc.userId())
                                .addValue("priorityDate", Date.valueOf(assignedDate))
                                .addValue("priorityRank", 1)
                                .addValue("targetQuantity", alloc.quantity())
                                .addValue("createdBy", actorId));
                    }

                    if (pieceEntryLinker != null) {
                        pieceEntryLinker.linkSpecificUnfinishedPieces(entryId, slice, alloc.userId(), true, mergedUnreleased);
                        jdbc.update("""
                                UPDATE piece_operations
                                SET route_type = 'IN_HOUSE',
                                    routed_by = :routedBy,
                                    routed_at = NOW()
                                WHERE id IN (:ids)
                                  AND route_type IS DISTINCT FROM 'IN_HOUSE'
                                """, new MapSqlParameterSource()
                                .addValue("routedBy", actorId)
                                .addValue("ids", slice));
                    } else {
                        jdbc.update("""
                                UPDATE piece_operations
                                SET status = 'READY',
                                    route_type = 'IN_HOUSE',
                                    routed_by = :routedBy,
                                    routed_at = NOW(),
                                    scheduled_at = NOW(),
                                    scheduled_operator_id = :operatorId,
                                    daily_priority_entry_id = :entryId,
                                    version = version + 1
                                WHERE id IN (:ids)
                                """, new MapSqlParameterSource()
                                .addValue("routedBy", actorId)
                                .addValue("operatorId", alloc.userId())
                                .addValue("entryId", entryId)
                                .addValue("ids", slice));
                    }

                    auditService.record(AuditEvent.of(
                            AuditAction.CREATE,
                            "DAILY_PRIORITY_ENTRY",
                            entryId.toString(),
                            alloc.scId(),
                            null,
                            Map.of(
                                    "operatorId", alloc.userId().toString(),
                                    "quantity", alloc.quantity(),
                                    "assignedBy", actorId.toString(),
                                    "isReleased", false,
                                    "merged", mergedUnreleased),
                            "WORK_ASSIGNED_UNRELEASED"));

                    userTotals.merge(alloc.userId(), alloc.quantity(), (a, b) -> a + b);
                    totalScheduled += alloc.quantity();
                }
            }
        }

        List<UserAllocationSummary> byUser = new java.util.ArrayList<>();
        for (Map.Entry<UUID, Integer> e : userTotals.entrySet()) {
            String name = jdbc.queryForObject(
                    "SELECT name FROM users WHERE id = :id",
                    new MapSqlParameterSource("id", e.getKey()),
                    String.class);
            byUser.add(new UserAllocationSummary(e.getKey(), name != null ? name : e.getKey().toString(), e.getValue()));
        }
        List<VendorAllocationSummary> byVendor = new java.util.ArrayList<>();
        for (Map.Entry<UUID, Integer> e : vendorTotals.entrySet()) {
            String name = jdbc.queryForObject(
                    "SELECT name FROM vendors WHERE id = :id",
                    new MapSqlParameterSource("id", e.getKey()),
                    String.class);
            byVendor.add(new VendorAllocationSummary(e.getKey(), name != null ? name : e.getKey().toString(), e.getValue()));
        }
        return new ScheduleAllocationsResponse(totalScheduled, byUser, byVendor);
    }

    public record WaitingQueuePageResponse(
            List<WaitingQueueGroupItem> items,
            int page,
            int size,
            long totalElements,
            int totalPages) {}

    @Transactional
    public int scheduleToPending(List<UUID> pieceOperationIds, UUID machineId, UUID operatorId, UUID actorId) {
        if (pieceOperationIds == null || pieceOperationIds.isEmpty() || actorId == null) {
            throw new ValidationException("pieceOperationIds and actorId are required");
        }
        Integer vendorCount = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM piece_operations po
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                WHERE po.id = ANY(:ids)
                  AND (CASE
                           WHEN po.route_type IS NOT NULL THEN po.route_type
                           WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                           WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                           ELSE o.kind
                       END) = 'VENDOR'
                """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])), Integer.class);
        if (vendorCount != null && vendorCount > 0) {
            throw new ValidationException("Vendor-routed operations cannot be scheduled to operators");
        }
        Instant now = Instant.now();
        LocalDate businessDate = LocalDate.now(IST_ZONE);
        int updated = jdbc.update("""
                UPDATE piece_operations
                SET status = 'READY',
                    scheduled_at = :now,
                    scheduled_by = :actorId,
                    scheduled_machine_id = :machineId,
                    scheduled_operator_id = :operatorId
                WHERE id = ANY(:ids)
                  AND scheduled_at IS NULL
                  AND status IN ('WAITING', 'READY')
                """, new MapSqlParameterSource()
                .addValue("ids", pieceOperationIds.toArray(new UUID[0]))
                .addValue("now", Timestamp.from(now))
                .addValue("actorId", actorId)
                .addValue("machineId", machineId)
                .addValue("operatorId", operatorId));

        if (updated > 0 && operatorId != null) {
            linkAndCreateEntriesPerStep(pieceOperationIds, operatorId, businessDate, actorId, now, true, false);
        }

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "piece_operations",
                "waiting_queue_schedule",
                null,
                null,
                Map.of("requestedCount", pieceOperationIds.size(), "scheduledCount", updated),
                "Scheduled waiting piece operations to READY"));
        return updated;
    }

    @Transactional
    public int unschedule(List<UUID> pieceOperationIds, String reason, UUID actorId) {
        if (pieceOperationIds == null || pieceOperationIds.isEmpty() || actorId == null) {
            throw new ValidationException("pieceOperationIds and actorId are required");
        }
        if (reason == null || reason.trim().length() < 10) {
            throw new ValidationException("reason must be at least 10 characters");
        }
        enforceWorkReleaseForReleasedEntries(pieceOperationIds, actorId, "unschedule");
        Integer blockedCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM piece_operations po
                WHERE po.id = ANY(:ids)
                  AND po.status IN ('QC_PENDING', 'QC_IN_PROGRESS', 'PASSED', 'FAILED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'SUPERSEDED', 'RESOLVED_BY_EXTRA', 'CANCELLED')
                """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])), Integer.class);
        if (blockedCount != null && blockedCount > 0) {
            throw new com.velan.production.shared.error.ConflictException(
                    com.velan.production.shared.error.ErrorCode.ERR_CONFLICT,
                    "Cannot unschedule: operation has already progressed past scheduling; use Reassign");
        }
        Integer valueCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM operator_values
                WHERE piece_operation_id = ANY(:ids)
                """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])), Integer.class);
        if (valueCount != null && valueCount > 0) {
            throw new com.velan.production.shared.error.ConflictException(
                    com.velan.production.shared.error.ErrorCode.ERR_CONFLICT,
                    "Cannot unschedule: saved draft values exist; use Reassign");
        }
        List<UUID> sourceEntryIds = jdbc.queryForList("""
                SELECT DISTINCT daily_priority_entry_id
                FROM piece_operations
                WHERE id = ANY(:ids)
                  AND daily_priority_entry_id IS NOT NULL
                  AND status IN ('WAITING', 'READY', 'PENDING', 'OPENED')
                """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])), UUID.class);
        int updated = jdbc.update("""
                UPDATE piece_operations
                SET status = CASE WHEN status = 'OPENED' THEN 'READY' ELSE status END,
                    daily_priority_entry_id = NULL,
                    scheduled_at = NULL,
                    scheduled_by = NULL,
                    scheduled_machine_id = NULL,
                    scheduled_operator_id = NULL,
                    version = version + 1
                WHERE id = ANY(:ids)
                  AND status IN ('WAITING', 'READY', 'PENDING', 'OPENED')
                """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])));

        if (updated > 0 && !sourceEntryIds.isEmpty()) {
            jdbc.update("""
                    DELETE FROM daily_priority_entries d
                    WHERE d.id IN (:entryIds)
                      AND d.status = 'ACTIVE'
                      AND NOT EXISTS (
                          SELECT 1 FROM piece_operations po
                          WHERE po.daily_priority_entry_id = d.id
                      )
                    """, new MapSqlParameterSource("entryIds", sourceEntryIds));
            jdbc.update("""
                    UPDATE daily_priority_entries d
                    SET target_quantity = (
                        SELECT COUNT(*) FROM piece_operations po
                        WHERE po.daily_priority_entry_id = d.id
                    ),
                    updated_at = NOW()
                    WHERE d.id IN (:entryIds)
                      AND d.status = 'ACTIVE'
                    """, new MapSqlParameterSource("entryIds", sourceEntryIds));
        }

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "piece_operations",
                "waiting_queue_unschedule",
                null,
                null,
                Map.of("requestedCount", pieceOperationIds.size(), "unscheduledCount", updated, "reason", reason.trim()),
                "Unscheduled piece operations back to waiting hall"));
        return updated;
    }

    @Transactional
    public int reassign(List<UUID> pieceOperationIds, UUID newOperatorId, UUID newMachineId, String reason, UUID actorId) {
        if (pieceOperationIds == null || pieceOperationIds.isEmpty() || newOperatorId == null || actorId == null) {
            throw new ValidationException("pieceOperationIds, newOperatorId, and actorId are required");
        }
        if (reason == null || reason.trim().length() < 10) {
            throw new ValidationException("reason must be at least 10 characters");
        }
        enforceWorkReleaseForReleasedEntries(pieceOperationIds, actorId, "reassign");
        Integer valueCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM operator_values
                WHERE piece_operation_id = ANY(:ids)
                """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])), Integer.class);
        if (valueCount != null && valueCount > 0) {
            throw new com.velan.production.shared.error.ConflictException(
                    com.velan.production.shared.error.ErrorCode.ERR_CONFLICT,
                    "Cannot reassign: operator values already exist; use Reopen");
        }
        List<UUID> sourceEntryIds = jdbc.queryForList("""
                SELECT DISTINCT daily_priority_entry_id
                FROM piece_operations
                WHERE id = ANY(:ids)
                  AND daily_priority_entry_id IS NOT NULL
                  AND status IN ('READY', 'PENDING', 'OPENED')
                """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])), UUID.class);
        Instant now = Instant.now();
        LocalDate businessDate = LocalDate.now(IST_ZONE);
        int updated = jdbc.update("""
                UPDATE piece_operations
                SET scheduled_operator_id = :operatorId,
                    scheduled_machine_id = :machineId,
                    scheduled_at = :now,
                    scheduled_by = :actorId
                WHERE id = ANY(:ids)
                  AND scheduled_at IS NOT NULL
                  AND status IN ('READY', 'PENDING')
                """, new MapSqlParameterSource()
                .addValue("ids", pieceOperationIds.toArray(new UUID[0]))
                .addValue("operatorId", newOperatorId)
                .addValue("machineId", newMachineId)
                .addValue("now", Timestamp.from(now))
                .addValue("actorId", actorId));

        if (updated > 0) {
            linkAndCreateEntriesPerStep(pieceOperationIds, newOperatorId, businessDate, actorId, now, false, false);
            if (!sourceEntryIds.isEmpty()) {
                jdbc.update("""
                        UPDATE daily_priority_entries d
                        SET target_quantity = (
                            SELECT COUNT(*) FROM piece_operations po
                            WHERE po.daily_priority_entry_id = d.id
                        ),
                        updated_at = NOW()
                        WHERE d.id IN (:entryIds)
                        """, new MapSqlParameterSource("entryIds", sourceEntryIds));
            }
        }

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "piece_operations",
                "waiting_queue_reassign",
                null,
                null,
                Map.of("requestedCount", pieceOperationIds.size(), "reassignedCount", updated, "newOperatorId", newOperatorId, "reason", reason.trim()),
                "Reassigned scheduled piece operations"));
        return updated;
    }

    public record WaitingQueueItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            UUID scId,
            String productName,
            UUID operationId,
            String operationName,
            String status,
            String effectiveRoute,
            Instant waitingRoomEnteredAt,
            Instant scheduledAt,
            UUID scheduledOperatorId,
            UUID scheduledMachineId
    ) {
    }

    private void enforceWorkReleaseForReleasedEntries(List<UUID> pieceOperationIds, UUID actorId, String actionLabel) {
        Integer releasedCount = jdbc.queryForObject("""
                SELECT COUNT(*)
                  FROM piece_operations po
                  JOIN daily_priority_entries d ON d.id = po.daily_priority_entry_id
                 WHERE po.id = ANY(:ids)
                   AND d.status = 'ACTIVE'
                   AND d.is_released = TRUE
                """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])), Integer.class);
        if (releasedCount != null && releasedCount > 0) {
            boolean hasRelease = permissionService != null
                    && permissionService.hasPermission(actorId, "WORK_RELEASE");
            if (!hasRelease) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "WORK_RELEASE permission is required to " + actionLabel + " released work");
            }
        }
    }

    private void linkAndCreateEntriesPerStep(
            List<UUID> pieceOperationIds,
            UUID operatorId,
            LocalDate businessDate,
            UUID actorId,
            Instant now,
            boolean requireUnlinked,
            boolean released) {
        String statusClause = requireUnlinked
                ? "AND po.status IN ('WAITING', 'READY', 'PENDING') AND po.daily_priority_entry_id IS NULL"
                : "AND po.status IN ('WAITING', 'READY', 'PENDING', 'OPENED', 'IN_PROGRESS')";
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT po.id AS piece_op_id,
                       po.sc_id,
                       p.sc_product_id,
                       po.snapshot_step_id,
                       s.operation_id
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                WHERE po.id = ANY(:ids)
                  AND po.scheduled_operator_id = :operatorId
                """ + statusClause + """
                ORDER BY po.snapshot_step_id, po.id
                """, new MapSqlParameterSource()
                .addValue("ids", pieceOperationIds.toArray(new UUID[0]))
                .addValue("operatorId", operatorId));

        if (rows.isEmpty()) {
            throw new ValidationException("No eligible unfinished piece operations found to link");
        }

        Map<UUID, List<Map<String, Object>>> byStep = new java.util.LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            UUID stepId = (UUID) r.get("snapshot_step_id");
            byStep.computeIfAbsent(stepId, k -> new java.util.ArrayList<>()).add(r);
        }

        for (Map.Entry<UUID, List<Map<String, Object>>> stepEntry : byStep.entrySet()) {
            UUID stepId = stepEntry.getKey();
            List<Map<String, Object>> stepRows = stepEntry.getValue();
            List<UUID> stepPieceIds = stepRows.stream().map(r -> (UUID) r.get("piece_op_id")).toList();
            Map<String, Object> sample = stepRows.get(0);

            List<UUID> existingIds = released
                    ? jdbc.queryForList("""
                        SELECT id
                        FROM daily_priority_entries
                        WHERE priority_date = :priorityDate
                          AND operator_id = :operatorId
                          AND snapshot_step_id = :stepId
                          AND status = 'ACTIVE'
                          AND is_released = TRUE
                        LIMIT 1
                        """, new MapSqlParameterSource()
                        .addValue("priorityDate", Date.valueOf(businessDate))
                        .addValue("operatorId", operatorId)
                        .addValue("stepId", stepId), UUID.class)
                    : jdbc.queryForList("""
                        SELECT id
                        FROM daily_priority_entries
                        WHERE operator_id = :operatorId
                          AND snapshot_step_id = :stepId
                          AND status = 'ACTIVE'
                          AND is_released = FALSE
                        LIMIT 1
                        """, new MapSqlParameterSource()
                        .addValue("operatorId", operatorId)
                        .addValue("stepId", stepId), UUID.class);

            boolean reusedEntry = !existingIds.isEmpty();
            UUID entryId;
            if (reusedEntry) {
                entryId = existingIds.get(0);
            } else {
                int rank = 1;
                if (released) {
                    Integer maxRank = jdbc.queryForObject("""
                            SELECT COALESCE(MAX(priority_rank), 0)
                            FROM daily_priority_entries
                            WHERE priority_date = :priorityDate
                              AND operator_id = :operatorId
                              AND status = 'ACTIVE'
                              AND is_released = TRUE
                            """, new MapSqlParameterSource()
                            .addValue("priorityDate", Date.valueOf(businessDate))
                            .addValue("operatorId", operatorId), Integer.class);
                    rank = (maxRank != null ? maxRank : 0) + 1;
                }
                entryId = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO daily_priority_entries (
                            id, priority_date, operator_id, sc_id, sc_product_id, snapshot_step_id, operation_id,
                            priority_rank, target_quantity, status, created_by, created_at, updated_by, updated_at,
                            is_released, released_by, released_at
                        ) VALUES (
                            :id, :priorityDate, :operatorId, :scId, :scProductId, :snapshotStepId, :operationId,
                            :priorityRank, :targetQuantity, 'ACTIVE', :actorId, :now, :actorId, :now,
                            :isReleased, :releasedBy, :releasedAt
                        )
                        """, new MapSqlParameterSource()
                        .addValue("id", entryId)
                        .addValue("priorityDate", Date.valueOf(businessDate))
                        .addValue("operatorId", operatorId)
                        .addValue("scId", sample.get("sc_id"))
                        .addValue("scProductId", sample.get("sc_product_id"))
                        .addValue("snapshotStepId", stepId)
                        .addValue("operationId", sample.get("operation_id"))
                        .addValue("priorityRank", rank)
                        .addValue("targetQuantity", stepPieceIds.size())
                        .addValue("actorId", actorId)
                        .addValue("now", Timestamp.from(now))
                        .addValue("isReleased", released)
                        .addValue("releasedBy", released ? actorId : null)
                        .addValue("releasedAt", released ? Timestamp.from(now) : null));
            }

            if (pieceEntryLinker != null) {
                pieceEntryLinker.linkSpecificUnfinishedPieces(entryId, stepPieceIds, operatorId, requireUnlinked, reusedEntry);
            } else {
                jdbc.update("""
                        UPDATE piece_operations
                        SET daily_priority_entry_id = :entryId,
                            scheduled_operator_id = :operatorId,
                            version = version + 1
                        WHERE id IN (:ids)
                        """, new MapSqlParameterSource()
                        .addValue("entryId", entryId)
                        .addValue("operatorId", operatorId)
                        .addValue("ids", stepPieceIds));
            }
        }
    }
}
