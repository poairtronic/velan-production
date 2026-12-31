package com.velan.production.execution.internal.infrastructure;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.velan.production.execution.internal.domain.operationcontrol.AddOperationCommand;
import com.velan.production.execution.internal.domain.operationcontrol.BypassCommand;
import com.velan.production.execution.internal.domain.operationcontrol.DynamicParameterLimit;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlRepository;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlType;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlValidator;
import com.velan.production.execution.internal.domain.operationcontrol.ReopenCommand;
import com.velan.production.execution.internal.domain.operationcontrol.ResequenceCommand;
import com.velan.production.quality.api.PieceOperationProgressionPort;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.StepParameterCopySupport;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcOperationControlRepository implements OperationControlRepository {

    private static final Set<String> BLOCKED_PIECE_STATUSES = Set.of(
            "COMPLETED",
            "SCRAPPED",
            "CANCELLED",
            "REJECTED",
            "AWAITING_REPLACEMENT_RELEASE",
            "ON_HOLD_QC_FAILED",
            "IN_PRODUCTION_EXTRA_PROCESS",
            "IN_PRODUCTION_REWORK"
    );

    private static final Set<String> BYPASSABLE_OP_STATUSES = Set.of("PENDING", "READY");
    private static final Set<String> REOPENABLE_OP_STATUSES = Set.of("PASSED", "CONCESSION_ACCEPTED", "BYPASSED");

    private final JdbcTemplate jdbcTemplate;
    private final PieceOperationProgressionPort progressionPort;
    private final ObjectMapper objectMapper;

    @Autowired
    public JdbcOperationControlRepository(
            ObjectProvider<JdbcTemplate> jdbcTemplateProvider,
            PieceOperationProgressionPort progressionPort,
            ObjectMapper objectMapper) {
        this(
                jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null,
                progressionPort,
                objectMapper);
    }

    public JdbcOperationControlRepository(
            JdbcTemplate jdbcTemplate,
            PieceOperationProgressionPort progressionPort,
            ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.progressionPort = Objects.requireNonNull(progressionPort, "progressionPort must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public OperationControlOutcome bypassWithContext(BypassCommand command, UUID actorId, Instant executedAt) {
        JdbcTemplate jdbc = requireJdbc();
        String trimmedReason = OperationControlValidator.requireValidReason(command.reason());

        // SQL 1 (lock order): Lock sc_products FOR UPDATE (ordered by id) before pieces if batch touches a VENDOR step
        lockVendorProductsForBypass(jdbc, command);

        // SQL 2: Lock pieces + sc_headers + target piece_operations
        List<LockedOperationRow> rows = command.pieceOperationIds() != null && !command.pieceOperationIds().isEmpty()
                ? lockByPieceOperationIds(jdbc, command.pieceOperationIds(), false)
                : lockByProductStep(jdbc, command.scProductId(), command.snapshotStepId(), false);

        validateTargetRowsFound(rows, command.pieceOperationIds());

        for (LockedOperationRow row : rows) {
            validateCommonGuards(row);
            if (row.extraProcess()) {
                throw new BusinessRuleException("Extra-process steps cannot be bypassed");
            }
            if (!"IN_HOUSE".equals(row.operationKind()) && !"VENDOR".equals(row.operationKind())) {
                throw new BusinessRuleException(
                        "Only IN_HOUSE or VENDOR operations can be bypassed (was " + row.operationKind() + ")");
            }
            if (!BYPASSABLE_OP_STATUSES.contains(row.opStatus())) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Operation " + row.pieceOperationId() + " must be PENDING or READY to bypass (was "
                                + row.opStatus() + ")");
            }
        }

        List<UUID> targetOpIds = rows.stream().map(r -> r.pieceOperationId()).toList();
        List<UUID> readyBypassedPieceIds = new ArrayList<>();
        List<UUID> allPieceIds = new ArrayList<>(rows.size());
        Set<ProductStepContext> stepContexts = new LinkedHashSet<>();
        Set<ProductStepContext> vendorStepContexts = new LinkedHashSet<>();

        for (LockedOperationRow row : rows) {
            allPieceIds.add(row.pieceId());
            ProductStepContext ctx = new ProductStepContext(row.scId(), row.scProductId(), row.snapshotStepId());
            stepContexts.add(ctx);
            if ("VENDOR".equals(row.operationKind())) {
                vendorStepContexts.add(ctx);
            }
            if ("READY".equals(row.opStatus())) {
                readyBypassedPieceIds.add(row.pieceId());
            }
        }

        // Q34-8: Quantity-based vendor DC capacity guard (set-based, 1 SQL if any VENDOR step in batch)
        if (!vendorStepContexts.isEmpty()) {
            enforceVendorBypassCapacityGuard(jdbc, targetOpIds, vendorStepContexts);
        }

        // SQL 2: Transition target piece_operations -> BYPASSED
        int updated = jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET status = 'BYPASSED',
                        completed_at = ?,
                        completed_by = ?,
                        version = version + 1
                    WHERE id = ANY(?)
                      AND status IN ('PENDING', 'READY')
                    """);
            ps.setTimestamp(1, Timestamp.from(executedAt));
            ps.setObject(2, actorId);
            ps.setArray(3, con.createArrayOf("uuid", targetOpIds.toArray(UUID[]::new)));
            return ps;
        });
        if (updated != targetOpIds.size()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Concurrent modification while bypassing piece operations");
        }

        // SQL 3 & 4: If bypassed row was READY, ready next PENDING step (IN_HOUSE/QC -> READY, VENDOR stays PENDING)
        if (!readyBypassedPieceIds.isEmpty()) {
            List<PieceOperationProgressionPort.NextOperationCandidate> candidates =
                    progressionPort.findNextPendingOperationsForPieces(readyBypassedPieceIds);
            List<UUID> nextReadyOpIds = candidates.stream()
                    .filter(c -> !"VENDOR".equals(c.nextOperationKind()))
                    .map(c -> c.nextPieceOperationId())
                    .toList();
            if (!nextReadyOpIds.isEmpty()) {
                progressionPort.markPieceOperationsReady(nextReadyOpIds);
            }
        }

        // SQL 5: Check which pieces now have no unresolved operations
        List<UUID> piecesWithRemaining = progressionPort.findPiecesWithUnresolvedOperations(allPieceIds, List.of());
        Set<UUID> remainingSet = Set.copyOf(piecesWithRemaining);
        List<UUID> completedPieceIds = allPieceIds.stream()
                .filter(id -> !remainingSet.contains(id))
                .distinct()
                .toList();

        // Validate candidate completions; the completion engine owns piece status transitions.
        if (!completedPieceIds.isEmpty()) {
            Set<UUID> completedLookup = Set.copyOf(completedPieceIds);
            for (LockedOperationRow row : rows) {
                if ("AWAITING_MATERIAL".equals(row.pieceStatus()) && completedLookup.contains(row.pieceId())) {
                    throw new ConflictException(
                            ErrorCode.ERR_CONFLICT,
                            "Cannot complete AWAITING_MATERIAL piece " + row.pieceId() + " via bypass");
                }
            }
        }

        // SQL 7: Set-based INSERT piece_events for bypassed operations.
        List<PieceEventRow> eventRows = new ArrayList<>(rows.size());
        for (LockedOperationRow row : rows) {
            String note = toJson(Map.of(
                    "reason", trimmedReason,
                    "snapshotStepId", row.snapshotStepId().toString(),
                    "previousStatus", row.opStatus()));
            eventRows.add(new PieceEventRow(
                    UUID.randomUUID(),
                    row.scId(),
                    row.pieceId(),
                    row.pieceOperationId(),
                    "OPERATION_BYPASSED",
                    row.opStatus(),
                    "BYPASSED",
                    actorId,
                    executedAt,
                    note));
        }
        insertPieceEventsSetBased(jdbc, eventRows);

        return new OperationControlOutcome(
                new OperationControlResult(
                        OperationControlType.BYPASS,
                        List.copyOf(allPieceIds),
                        List.copyOf(targetOpIds),
                        List.of(),
                        completedPieceIds),
                List.copyOf(stepContexts));
    }

    @Override
    public OperationControlOutcome reopenWithContext(ReopenCommand command, UUID actorId, Instant executedAt) {
        JdbcTemplate jdbc = requireJdbc();
        String trimmedReason = OperationControlValidator.requireValidReason(command.reason());

        // SQL 1: Lock pieces + sc_headers + target piece_operations + check latest resolved step
        List<LockedOperationRow> rows = command.pieceOperationIds() != null && !command.pieceOperationIds().isEmpty()
                ? lockByPieceOperationIds(jdbc, command.pieceOperationIds(), true)
                : lockByProductStep(jdbc, command.scProductId(), command.snapshotStepId(), true);

        validateTargetRowsFound(rows, command.pieceOperationIds());

        for (LockedOperationRow row : rows) {
            validateCommonGuards(row, true);
            if (row.extraProcess()) {
                throw new BusinessRuleException("Extra-process steps cannot be reopened");
            }
            if ("VENDOR".equals(row.operationKind())) {
                throw new BusinessRuleException("VENDOR operations cannot be reopened in v1");
            }
            if (!REOPENABLE_OP_STATUSES.contains(row.opStatus())) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Operation " + row.pieceOperationId()
                                + " must be PASSED, CONCESSION_ACCEPTED, or BYPASSED to reopen (was "
                                + row.opStatus() + ")");
            }
            if (row.hasLaterActiveOrResolved()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Piece " + row.pieceId()
                                + " has a later operation in progress or resolved; use RETURN");
            }
        }

        List<UUID> oldOpIds = new ArrayList<>(rows.size());
        List<UUID> newOpIds = new ArrayList<>(rows.size());
        List<UUID> allPieceIds = new ArrayList<>(rows.size());
        List<UUID> newScIds = new ArrayList<>(rows.size());
        List<UUID> newStepIds = new ArrayList<>(rows.size());
        List<Integer> newAttemptNos = new ArrayList<>(rows.size());
        Set<ProductStepContext> stepContexts = new LinkedHashSet<>();

        for (LockedOperationRow row : rows) {
            oldOpIds.add(row.pieceOperationId());
            newOpIds.add(UUID.randomUUID());
            allPieceIds.add(row.pieceId());
            newScIds.add(row.scId());
            newStepIds.add(row.snapshotStepId());
            newAttemptNos.add(row.attemptNo() + 1);
            stepContexts.add(new ProductStepContext(row.scId(), row.scProductId(), row.snapshotStepId()));
        }

        // SQL 2: Mark old rows SUPERSEDED
        int superseded = jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET status = 'SUPERSEDED',
                        version = version + 1
                    WHERE id = ANY(?)
                      AND status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED')
                    """);
            ps.setArray(1, con.createArrayOf("uuid", oldOpIds.toArray(UUID[]::new)));
            return ps;
        });
        if (superseded != oldOpIds.size()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Concurrent modification while superseding reopened piece operations");
        }

        // SQL 3: Insert new READY rows with attempt_no + 1
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status)
                    SELECT u.id, u.sc_id, u.piece_id, u.snapshot_step_id, u.attempt_no, 'READY'
                    FROM unnest(?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[], ?::int[])
                        AS u(id, sc_id, piece_id, snapshot_step_id, attempt_no)
                    """);
            ps.setArray(1, con.createArrayOf("uuid", newOpIds.toArray(UUID[]::new)));
            ps.setArray(2, con.createArrayOf("uuid", newScIds.toArray(UUID[]::new)));
            ps.setArray(3, con.createArrayOf("uuid", allPieceIds.toArray(UUID[]::new)));
            ps.setArray(4, con.createArrayOf("uuid", newStepIds.toArray(UUID[]::new)));
            ps.setArray(5, con.createArrayOf("int4", newAttemptNos.toArray(Integer[]::new)));
            return ps;
        });

        // SQL 4: Revert any READY next step (excluding newly inserted rows and VENDOR steps) back to PENDING
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations next_po
                    SET status = 'PENDING',
                        version = next_po.version + 1
                    FROM sc_product_template_steps next_spts,
                         operations next_op
                    WHERE next_po.snapshot_step_id = next_spts.id
                      AND next_po.sc_id = next_spts.sc_id
                      AND next_op.id = next_spts.operation_id
                      AND next_po.piece_id = ANY(?)
                      AND next_po.status = 'READY'
                      AND next_op.kind <> 'VENDOR'
                      AND NOT (next_po.id = ANY(?))
                    """);
            ps.setArray(1, con.createArrayOf("uuid", allPieceIds.toArray(UUID[]::new)));
            ps.setArray(2, con.createArrayOf("uuid", newOpIds.toArray(UUID[]::new)));
            return ps;
        });

        // SQL 5: Set-based INSERT piece_events OPERATION_REOPENED
        List<PieceEventRow> eventRows = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            LockedOperationRow row = rows.get(i);
            UUID newOpId = newOpIds.get(i);
            String note = toJson(Map.of(
                    "reason", trimmedReason,
                    "oldPieceOperationId", row.pieceOperationId().toString(),
                    "newPieceOperationId", newOpId.toString(),
                    "previousStatus", row.opStatus()));
            eventRows.add(new PieceEventRow(
                    UUID.randomUUID(),
                    row.scId(),
                    row.pieceId(),
                    newOpId,
                    "OPERATION_REOPENED",
                    row.opStatus(),
                    "READY",
                    actorId,
                    executedAt,
                    note));
        }
        insertPieceEventsSetBased(jdbc, eventRows);

        return new OperationControlOutcome(
                new OperationControlResult(
                        OperationControlType.REOPEN,
                        List.copyOf(allPieceIds),
                        List.copyOf(newOpIds),
                        List.of(),
                        List.of()),
                List.copyOf(stepContexts));
    }

    @Override
    public OperationControlOutcome addOperationWithContext(AddOperationCommand command, UUID actorId, Instant executedAt) {
        JdbcTemplate jdbc = requireJdbc();
        String trimmedReason = OperationControlValidator.requireValidReason(command.reason());

        // SQL 1: Verify active IN_HOUSE or QC master operation
        List<Map<String, Object>> opRows = jdbc.queryForList(
                "SELECT id, kind, active FROM operations WHERE id = ?",
                command.masterOperationId());
        if (opRows.isEmpty()) {
            throw new NotFoundException("Master operation not found: " + command.masterOperationId());
        }
        Map<String, Object> masterOp = opRows.getFirst();
        if (!Boolean.TRUE.equals(masterOp.get("active"))) {
            throw new BusinessRuleException("Master operation must be active");
        }
        String opKind = (String) masterOp.get("kind");
        if (!"IN_HOUSE".equals(opKind) && !"QC".equals(opKind)) {
            throw new BusinessRuleException("Added operation must be IN_HOUSE or QC kind (was " + opKind + ")");
        }

        // SQL 2: Load master operation parameters and validate Q29-12 / Q29-17 dynamic limits
        List<Map<String, Object>> opParams = jdbc.queryForList(
                """
                SELECT p.id AS source_parameter_id, p.code, p.name, p.kind, p.data_type, p.unit,
                       (SELECT jsonb_agg(jsonb_build_object('code', po.code, 'label', po.label, 'position', po.position)
                                        ORDER BY po.position ASC)::text
                        FROM parameter_options po
                        WHERE po.parameter_id = p.id AND po.active = TRUE) AS options_json,
                       p.expected_numeric, p.expected_bool,
                       exp_opt.code AS expected_option_code, exp_opt.label AS expected_option_label,
                       op.position AS param_order,
                       p.is_optional
                FROM operation_parameters op
                JOIN parameters p ON p.id = op.parameter_id
                LEFT JOIN parameter_options exp_opt ON exp_opt.id = p.expected_option_id
                WHERE op.operation_id = ?
                ORDER BY op.position ASC
                """,
                command.masterOperationId());
        if (opParams.isEmpty()) {
            throw new BusinessRuleException("Master operation must have at least one parameter");
        }
        List<StepParameterCopySupport.MasterParamSpec> masterSpecs = opParams.stream()
                .map(r -> new StepParameterCopySupport.MasterParamSpec(
                        (UUID) r.get("source_parameter_id"),
                        (String) r.get("kind")))
                .toList();
        List<StepParameterCopySupport.DynamicLimitSpec> dynSpecs = (command.dynamicParams() == null
                ? List.<DynamicParameterLimit>of()
                : command.dynamicParams()).stream()
                .map(d -> new StepParameterCopySupport.DynamicLimitSpec(
                        d.parameterId(), d.minValue(), d.maxValue(), d.targetValue()))
                .toList();
        StepParameterCopySupport.validateDynamicLimits(masterSpecs, dynSpecs);

        // SQL 3 (lock order): Lock sc_products FOR UPDATE (ordered by id) before pieces if product has a VENDOR step
        boolean isPieceScope = command.pieceIds() != null && !command.pieceIds().isEmpty();
        lockVendorProductsForAdd(jdbc, isPieceScope, command.pieceIds(), command.scProductId());

        // SQL 4: Lock target pieces + sc_headers
        List<AddTargetPieceRow> targetPieces = isPieceScope
                ? lockPiecesForAdd(jdbc, command.pieceIds())
                : lockProductPiecesForAdd(jdbc, command.scProductId());

        if (targetPieces.isEmpty()) {
            throw new NotFoundException("No eligible pieces found for add operation");
        }
        if (isPieceScope) {
            if (targetPieces.size() != command.pieceIds().size()) {
                Set<UUID> found = targetPieces.stream().map(p -> p.pieceId()).collect(java.util.stream.Collectors.toSet());
                for (UUID id : command.pieceIds()) {
                    if (!found.contains(id)) {
                        throw new NotFoundException("Piece not found: " + id);
                    }
                }
            }
            Set<UUID> distinctProducts = targetPieces.stream()
                    .map(p -> p.scProductId())
                    .collect(java.util.stream.Collectors.toSet());
            if (distinctProducts.size() != 1) {
                throw new BusinessRuleException("All pieces in piece-scoped add must belong to one sc_product");
            }
        } else if (targetPieces.size() > OperationControlValidator.MAX_BULK_ITEMS) {
            throw new BusinessRuleException(
                    "Product-line add exceeds maximum bulk limit of " + OperationControlValidator.MAX_BULK_ITEMS);
        }

        UUID scId = targetPieces.getFirst().scId();
        UUID scProductId = targetPieces.getFirst().scProductId();

        for (AddTargetPieceRow piece : targetPieces) {
            if (!"ACTIVE".equals(piece.scStatus())) {
                throw new BusinessRuleException("Size Card must be ACTIVE (was " + piece.scStatus() + ")");
            }
            if (isPieceScope) {
                if (BLOCKED_PIECE_STATUSES.contains(piece.pieceStatus())) {
                    throw new ConflictException(
                            ErrorCode.ERR_CONFLICT,
                            "Piece " + piece.pieceId() + " is in blocked status " + piece.pieceStatus());
                }
            } else {
                // Product scope skips terminal pieces in SQL; blocks ON_HOLD_QC_FAILED / EXTRA_PROCESS / REWORK
                if ("ON_HOLD_QC_FAILED".equals(piece.pieceStatus())
                        || "IN_PRODUCTION_EXTRA_PROCESS".equals(piece.pieceStatus())
                        || "IN_PRODUCTION_REWORK".equals(piece.pieceStatus())) {
                    throw new ConflictException(
                            ErrorCode.ERR_CONFLICT,
                            "Piece " + piece.pieceId() + " is in blocked status " + piece.pieceStatus());
                }
            }
        }

        // SQL 4: Check insert position (1..max+1) and verify all non-SUPERSEDED ops at >= p are PENDING or READY (Q33-18)
        int insertPos = command.insertAtStepOrder();
        Integer maxOrder = jdbc.queryForObject(
                "SELECT COALESCE(MAX(step_order), 0) FROM sc_product_template_steps WHERE sc_product_id = ?",
                Integer.class,
                scProductId);
        int maxStepOrder = maxOrder == null ? 0 : maxOrder;
        if (insertPos < 1 || insertPos > maxStepOrder + 1) {
            throw new com.velan.production.shared.error.ValidationException(
                    "insertAtStepOrder must be between 1 and " + (maxStepOrder + 1));
        }

        List<UUID> pieceIds = targetPieces.stream().map(p -> p.pieceId()).toList();
        List<ExistingStepOpRow> opsAtOrAfter = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT po.id AS piece_operation_id,
                                   po.piece_id,
                                   po.status AS op_status,
                                   spts.step_order
                            FROM piece_operations po
                            JOIN sc_product_template_steps spts
                              ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                            WHERE po.piece_id = ANY(?)
                              AND po.status <> 'SUPERSEDED'
                              AND (spts.scoped_piece_id IS NULL OR spts.scoped_piece_id = po.piece_id)
                              AND spts.step_order >= ?
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceIds.toArray(UUID[]::new)));
                    ps.setInt(2, insertPos);
                    return ps;
                },
                (rs, rowNum) -> new ExistingStepOpRow(
                        MasterDataQuerySupport.readUuid(rs, "piece_operation_id"),
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        rs.getString("op_status"),
                        rs.getInt("step_order")));

        List<UUID> readyOpsToRevert = new ArrayList<>();
        Set<UUID> piecesWithReadyAtOrAfter = new LinkedHashSet<>();
        for (ExistingStepOpRow opRow : opsAtOrAfter) {
            if (!"PENDING".equals(opRow.opStatus()) && !"READY".equals(opRow.opStatus())) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Piece " + opRow.pieceId() + " has operation in status " + opRow.opStatus()
                                + " at step_order >= " + insertPos);
            }
            if ("READY".equals(opRow.opStatus())) {
                readyOpsToRevert.add(opRow.pieceOperationId());
                piecesWithReadyAtOrAfter.add(opRow.pieceId());
            }
        }

        // Q34-8: Block add at/before a VENDOR step with outstanding DC quantity > 0
        List<UUID> blockedVendorSteps = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT spts.id
                            FROM sc_product_template_steps spts
                            JOIN operations op ON op.id = spts.operation_id
                            JOIN vendor_dc_trackers vdt
                              ON vdt.sc_product_id = spts.sc_product_id
                             AND vdt.snapshot_step_id = spts.id
                             AND vdt.status = ANY(?)
                            WHERE spts.sc_product_id = ?
                              AND spts.step_order >= ?
                              AND op.kind = 'VENDOR'
                            GROUP BY spts.id, vdt.id, vdt.quantity_sent
                            HAVING vdt.quantity_sent > (
                                SELECT COUNT(*)
                                FROM piece_operations po2
                                WHERE po2.vendor_dc_tracker_id = vdt.id
                                  AND po2.status <> 'SUPERSEDED'
                            )
                            LIMIT 1
                            """);
                    ps.setArray(1, con.createArrayOf("varchar", VendorDcStatus.openStateNames()));
                    ps.setObject(2, scProductId);
                    ps.setInt(3, insertPos);
                    return ps;
                },
                (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "id"));
        if (!blockedVendorSteps.isEmpty()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Cannot add operation at/before VENDOR step " + blockedVendorSteps.getFirst()
                            + " with outstanding vendor DC quantity");
        }

        // SQL 5: Shift step_order = step_order + 1 for ALL steps of sc_product with step_order >= insertPos
        jdbc.update(
                """
                UPDATE sc_product_template_steps
                SET step_order = step_order + 1
                WHERE sc_product_id = ?
                  AND step_order >= ?
                """,
                scProductId,
                insertPos);

        // SQL 6: Insert new template step(s) (piece-scoped = 1 per piece; product-scoped = 1 shared)
        List<UUID> createdStepIds;
        UUID[] stepIdsArr;
        UUID[] stepScIdsArr;
        UUID[] stepProdIdsArr;
        UUID[] scopedPieceIdsArr;
        if (isPieceScope) {
            createdStepIds = new ArrayList<>(targetPieces.size());
            stepIdsArr = new UUID[targetPieces.size()];
            stepScIdsArr = new UUID[targetPieces.size()];
            stepProdIdsArr = new UUID[targetPieces.size()];
            scopedPieceIdsArr = new UUID[targetPieces.size()];
            for (int i = 0; i < targetPieces.size(); i++) {
                UUID stepId = UUID.randomUUID();
                createdStepIds.add(stepId);
                stepIdsArr[i] = stepId;
                stepScIdsArr[i] = scId;
                stepProdIdsArr[i] = scProductId;
                scopedPieceIdsArr[i] = targetPieces.get(i).pieceId();
            }
        } else {
            UUID stepId = UUID.randomUUID();
            createdStepIds = List.of(stepId);
            stepIdsArr = new UUID[]{stepId};
            stepScIdsArr = new UUID[]{scId};
            stepProdIdsArr = new UUID[]{scProductId};
            scopedPieceIdsArr = new UUID[]{null};
        }

        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO sc_product_template_steps (
                        id, sc_id, sc_product_id, source_template_id, step_order,
                        node_type, operation_id, is_extra_process, scoped_piece_id, source_exception_id
                    )
                    SELECT u.id, u.sc_id, u.sc_product_id, NULL, ?, 'OPERATION', ?, FALSE, u.scoped_piece_id, NULL
                    FROM unnest(?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[])
                        AS u(id, sc_id, sc_product_id, scoped_piece_id)
                    """);
            ps.setInt(1, insertPos);
            ps.setObject(2, command.masterOperationId());
            ps.setArray(3, con.createArrayOf("uuid", stepIdsArr));
            ps.setArray(4, con.createArrayOf("uuid", stepScIdsArr));
            ps.setArray(5, con.createArrayOf("uuid", stepProdIdsArr));
            ps.setArray(6, con.createArrayOf("uuid", scopedPieceIdsArr));
            return ps;
        });

        // SQL 7 & 8: Copy parameters & dynamic limits via shared Q29-12/Q29-17 helper
        StepParameterCopySupport.copyStepParametersAndDynamicValues(
                jdbc, opParams, stepIdsArr, stepScIdsArr, stepProdIdsArr, dynSpecs, actorId, executedAt);

        // SQL 9: Revert READY ops at >= insertPos back to PENDING
        if (!readyOpsToRevert.isEmpty()) {
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        """
                        UPDATE piece_operations
                        SET status = 'PENDING',
                            version = version + 1
                        WHERE id = ANY(?)
                          AND status = 'READY'
                        """);
                ps.setArray(1, con.createArrayOf("uuid", readyOpsToRevert.toArray(UUID[]::new)));
                return ps;
            });
        }

        // SQL 10: Set-based INSERT piece_operations (attempt 1; READY if piece had READY at >= p and IN_PRODUCTION)
        List<UUID> createdPieceOpIds = new ArrayList<>(targetPieces.size());
        UUID[] poIds = new UUID[targetPieces.size()];
        UUID[] poScIds = new UUID[targetPieces.size()];
        UUID[] poPieceIds = new UUID[targetPieces.size()];
        UUID[] poStepIds = new UUID[targetPieces.size()];
        String[] poStatuses = new String[targetPieces.size()];
        List<PieceEventRow> eventRows = new ArrayList<>(targetPieces.size());

        for (int i = 0; i < targetPieces.size(); i++) {
            AddTargetPieceRow piece = targetPieces.get(i);
            UUID poId = UUID.randomUUID();
            UUID stepId = isPieceScope ? createdStepIds.get(i) : createdStepIds.getFirst();
            boolean makeReady = "IN_PRODUCTION".equals(piece.pieceStatus())
                    && piecesWithReadyAtOrAfter.contains(piece.pieceId());
            String status = makeReady ? "READY" : "PENDING";

            createdPieceOpIds.add(poId);
            poIds[i] = poId;
            poScIds[i] = scId;
            poPieceIds[i] = piece.pieceId();
            poStepIds[i] = stepId;
            poStatuses[i] = status;

            eventRows.add(new PieceEventRow(
                    UUID.randomUUID(),
                    scId,
                    piece.pieceId(),
                    poId,
                    "OPERATION_ADDED",
                    null,
                    status,
                    actorId,
                    executedAt,
                    toJson(Map.of(
                            "reason", trimmedReason,
                            "masterOperationId", command.masterOperationId().toString(),
                            "stepOrder", insertPos,
                            "snapshotStepId", stepId.toString()))));
        }

        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status)
                    SELECT u.id, u.sc_id, u.piece_id, u.snapshot_step_id, 1, u.status
                    FROM unnest(?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[], ?::varchar[])
                        AS u(id, sc_id, piece_id, snapshot_step_id, status)
                    """);
            ps.setArray(1, con.createArrayOf("uuid", poIds));
            ps.setArray(2, con.createArrayOf("uuid", poScIds));
            ps.setArray(3, con.createArrayOf("uuid", poPieceIds));
            ps.setArray(4, con.createArrayOf("uuid", poStepIds));
            ps.setArray(5, con.createArrayOf("varchar", poStatuses));
            return ps;
        });

        // SQL 11: Set-based INSERT piece_events OPERATION_ADDED
        insertPieceEventsSetBased(jdbc, eventRows);

        List<ProductStepContext> contexts = createdStepIds.stream()
                .map(sid -> new ProductStepContext(scId, scProductId, sid))
                .toList();

        return new OperationControlOutcome(
                new OperationControlResult(
                        OperationControlType.ADD,
                        pieceIds,
                        List.copyOf(createdPieceOpIds),
                        List.copyOf(createdStepIds),
                        List.of()),
                contexts);
    }

    @Override
    public OperationControlOutcome resequenceWithContext(ResequenceCommand command, UUID actorId, Instant executedAt) {
        JdbcTemplate jdbc = requireJdbc();
        String trimmedReason = OperationControlValidator.requireValidReason(command.reason());

        // SQL 1: Lock sc_products + sc_headers
        List<Map<String, Object>> prodRows = jdbc.queryForList(
                """
                SELECT sp.id, sp.sc_id, sh.status AS sc_status
                FROM sc_products sp
                JOIN sc_headers sh ON sh.id = sp.sc_id
                WHERE sp.id = ?
                FOR UPDATE OF sp, sh
                """,
                command.scProductId());
        if (prodRows.isEmpty()) {
            throw new NotFoundException("Size Card product not found: " + command.scProductId());
        }
        Map<String, Object> prod = prodRows.getFirst();
        UUID scId = (UUID) prod.get("sc_id");
        String scStatus = (String) prod.get("sc_status");
        if (!"ACTIVE".equals(scStatus)) {
            throw new BusinessRuleException("Size Card must be ACTIVE (was " + scStatus + ")");
        }

        // SQL 2: Load product-level OPERATION/QC steps (exclude DESIGN/RM nodes so UI step list matches)
        List<TemplateStepOrderRow> allSteps = jdbc.query(
                """
                SELECT id, step_order, scoped_piece_id, is_extra_process
                FROM sc_product_template_steps
                WHERE sc_product_id = ?
                  AND node_type IN ('OPERATION', 'QC')
                ORDER BY step_order ASC, id ASC
                FOR UPDATE
                """,
                (rs, rowNum) -> new TemplateStepOrderRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getInt("step_order"),
                        MasterDataQuerySupport.readUuid(rs, "scoped_piece_id"),
                        rs.getBoolean("is_extra_process")),
                command.scProductId());

        Map<UUID, TemplateStepOrderRow> productLevelSteps = new LinkedHashMap<>();
        List<TemplateStepOrderRow> anchoredSteps = new ArrayList<>();
        List<Integer> existingOrderSlots = new ArrayList<>();
        for (TemplateStepOrderRow step : allSteps) {
            if (step.scopedPieceId() == null && !step.extraProcess()) {
                productLevelSteps.put(step.id(), step);
                existingOrderSlots.add(step.stepOrder());
            } else {
                anchoredSteps.add(step);
            }
        }
        existingOrderSlots.sort((a, b) -> Integer.compare(a, b));

        if (command.orderedStepIds().size() != productLevelSteps.size()) {
            throw new BusinessRuleException(
                    "orderedStepIds must contain all " + productLevelSteps.size()
                            + " product-level steps (received " + command.orderedStepIds().size() + ")");
        }
        for (UUID stepId : command.orderedStepIds()) {
            if (!productLevelSteps.containsKey(stepId)) {
                throw new BusinessRuleException("Step " + stepId + " does not belong to sc_product " + command.scProductId());
            }
        }

        Map<Integer, Integer> newOrderByOldOrder = new LinkedHashMap<>();
        List<UUID> changedStepIds = new ArrayList<>();
        List<Integer> changedNewOrders = new ArrayList<>();
        boolean anyChange = false;

        for (int i = 0; i < command.orderedStepIds().size(); i++) {
            UUID stepId = command.orderedStepIds().get(i);
            TemplateStepOrderRow current = productLevelSteps.get(stepId);
            // Preserve the existing step_order slots so DESIGN/RM nodes at lower orders never collide.
            int newOrder = existingOrderSlots.get(i);
            newOrderByOldOrder.put(current.stepOrder(), newOrder);
            if (current.stepOrder() != newOrder) {
                anyChange = true;
                changedStepIds.add(stepId);
                changedNewOrders.add(newOrder);
            }
        }

        if (!anyChange) {
            throw new BusinessRuleException("Resequence produces no step_order change");
        }

        // Anchored scoped/extra steps follow the product-level step that held their old step_order
        for (TemplateStepOrderRow anchored : anchoredSteps) {
            Integer mappedOrder = newOrderByOldOrder.get(anchored.stepOrder());
            if (mappedOrder != null && mappedOrder != anchored.stepOrder()) {
                changedStepIds.add(anchored.id());
                changedNewOrders.add(mappedOrder);
            }
        }

        // SQL 3: Verify Q33-4 — every non-terminal piece has only PENDING (non-SUPERSEDED) ops on changed steps
        List<UUID> nonPendingOps = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT po.id
                            FROM piece_operations po
                            JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                            WHERE pc.sc_product_id = ?
                              AND po.snapshot_step_id = ANY(?)
                              AND po.status <> 'SUPERSEDED'
                              AND pc.status NOT IN ('COMPLETED', 'SCRAPPED', 'CANCELLED', 'REJECTED')
                              AND po.status <> 'PENDING'
                            LIMIT 1
                            """);
                    ps.setObject(1, command.scProductId());
                    ps.setArray(2, con.createArrayOf("uuid", changedStepIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "id"));
        if (!nonPendingOps.isEmpty()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Cannot resequence steps that are already started or completed on non-terminal pieces");
        }

        // Q34-8: Block resequence if any moved VENDOR step has outstanding DC quantity > 0
        List<UUID> blockedVendorSteps = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT spts.id
                            FROM sc_product_template_steps spts
                            JOIN operations op ON op.id = spts.operation_id
                            JOIN vendor_dc_trackers vdt
                              ON vdt.sc_product_id = spts.sc_product_id
                             AND vdt.snapshot_step_id = spts.id
                             AND vdt.status = ANY(?)
                            WHERE spts.id = ANY(?)
                              AND op.kind = 'VENDOR'
                            GROUP BY spts.id, vdt.id, vdt.quantity_sent
                            HAVING vdt.quantity_sent > (
                                SELECT COUNT(*)
                                FROM piece_operations po2
                                WHERE po2.vendor_dc_tracker_id = vdt.id
                                  AND po2.status <> 'SUPERSEDED'
                            )
                            LIMIT 1
                            """);
                    ps.setArray(1, con.createArrayOf("varchar", VendorDcStatus.openStateNames()));
                    ps.setArray(2, con.createArrayOf("uuid", changedStepIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "id"));
        if (!blockedVendorSteps.isEmpty()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Cannot resequence VENDOR step " + blockedVendorSteps.getFirst()
                            + " with outstanding vendor DC quantity");
        }

        // SQL 4: One UPDATE ... FROM unnest for all changed steps
        UUID[] updIds = changedStepIds.toArray(UUID[]::new);
        Integer[] updOrders = changedNewOrders.toArray(Integer[]::new);
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE sc_product_template_steps s
                    SET step_order = u.new_order
                    FROM unnest(?::uuid[], ?::int[]) AS u(step_id, new_order)
                    WHERE s.id = u.step_id
                    """);
            ps.setArray(1, con.createArrayOf("uuid", updIds));
            ps.setArray(2, con.createArrayOf("int4", updOrders));
            return ps;
        });

        // SQL 5: Set-based INSERT piece_events OPERATIONS_RESEQUENCED for affected non-terminal pieces in 1 SQL
        String note = toJson(Map.of(
                "reason", trimmedReason,
                "scProductId", command.scProductId().toString(),
                "orderedStepIds", command.orderedStepIds().stream().map(id -> id.toString()).toList()));
        List<UUID> affectedPieceIds = jdbc.query(
                """
                INSERT INTO piece_events (
                    id, sc_id, piece_id, piece_operation_id,
                    event_type, from_status, to_status,
                    actor_id, occurred_at, note
                )
                SELECT gen_random_uuid(), pc.sc_id, pc.id, NULL,
                       'OPERATIONS_RESEQUENCED', NULL, NULL,
                       ?, ?, ?
                FROM pieces pc
                WHERE pc.sc_product_id = ?
                  AND pc.status NOT IN ('COMPLETED', 'SCRAPPED', 'CANCELLED', 'REJECTED')
                RETURNING piece_id
                """,
                (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "piece_id"),
                actorId,
                Timestamp.from(executedAt),
                note,
                command.scProductId());

        return new OperationControlOutcome(
                new OperationControlResult(
                        OperationControlType.RESEQUENCE,
                        List.copyOf(affectedPieceIds),
                        List.of(),
                        List.of(),
                        List.of()),
                List.of(new ProductStepContext(scId, command.scProductId(), null)));
    }

    private void enforceVendorBypassCapacityGuard(
            JdbcTemplate jdbc,
            List<UUID> targetOpIds,
            Set<ProductStepContext> vendorStepContexts) {
        UUID[] prodIds = vendorStepContexts.stream().map(c -> c.scProductId()).toArray(UUID[]::new);
        UUID[] stepIds = vendorStepContexts.stream().map(c -> c.snapshotStepId()).toArray(UUID[]::new);
        UUID[] excludeOpIds = targetOpIds.toArray(UUID[]::new);

        List<String> violations = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT t.sc_product_id,
                                   t.snapshot_step_id,
                                   COUNT(*) FILTER (
                                       WHERE po.status = 'PENDING'
                                         AND po.vendor_dc_tracker_id IS NULL
                                         AND pc.status = 'IN_PRODUCTION'
                                         AND NOT (po.id = ANY(?))
                                   ) AS remaining_untagged_pending,
                                   COALESCE((
                                       SELECT SUM(vdt.quantity_sent - (
                                           SELECT COUNT(*)
                                           FROM piece_operations po2
                                           WHERE po2.vendor_dc_tracker_id = vdt.id
                                             AND po2.status <> 'SUPERSEDED'
                                       ))
                                       FROM vendor_dc_trackers vdt
                                       WHERE vdt.sc_product_id = t.sc_product_id
                                         AND vdt.snapshot_step_id = t.snapshot_step_id
                                         AND vdt.status = ANY(?)
                                   ), 0) AS outstanding
                            FROM unnest(?::uuid[], ?::uuid[]) AS t(sc_product_id, snapshot_step_id)
                            LEFT JOIN piece_operations po
                              ON po.snapshot_step_id = t.snapshot_step_id
                             AND po.status <> 'SUPERSEDED'
                            LEFT JOIN pieces pc
                              ON pc.id = po.piece_id
                             AND pc.sc_id = po.sc_id
                             AND pc.sc_product_id = t.sc_product_id
                            GROUP BY t.sc_product_id, t.snapshot_step_id
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", excludeOpIds));
                    ps.setArray(2, con.createArrayOf("varchar", VendorDcStatus.openStateNames()));
                    ps.setArray(3, con.createArrayOf("uuid", prodIds));
                    ps.setArray(4, con.createArrayOf("uuid", stepIds));
                    return ps;
                },
                (rs, rowNum) -> {
                    long remaining = rs.getLong("remaining_untagged_pending");
                    long outstanding = rs.getLong("outstanding");
                    if (remaining < outstanding) {
                        return "scProductId=" + rs.getObject("sc_product_id")
                                + ", snapshotStepId=" + rs.getObject("snapshot_step_id")
                                + " (remaining=" + remaining + " < outstanding=" + outstanding + ")";
                    }
                    return null;
                });

        List<String> failed = violations.stream().filter(Objects::nonNull).toList();
        if (!failed.isEmpty()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Cannot bypass VENDOR step(s) because remaining untagged PENDING ops would fall below outstanding DC qty: "
                            + String.join("; ", failed));
        }
    }

    private List<LockedOperationRow> lockByPieceOperationIds(
            JdbcTemplate jdbc,
            List<UUID> pieceOpIds,
            boolean includeLaterCheck) {
        String laterSelect = includeLaterCheck
                ? """
                  , EXISTS (
                      SELECT 1
                      FROM piece_operations later_po
                      JOIN sc_product_template_steps later_spts
                        ON later_spts.id = later_po.snapshot_step_id AND later_spts.sc_id = later_po.sc_id
                      WHERE later_po.piece_id = po.piece_id
                        AND later_po.status <> 'SUPERSEDED'
                        AND later_spts.is_extra_process = FALSE
                        AND later_spts.step_order > spts.step_order
                        AND later_po.status NOT IN ('PENDING', 'READY', 'CANCELLED')
                  ) AS has_later_active_or_resolved
                  """
                : ", FALSE AS has_later_active_or_resolved\n";

        return jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT po.id AS piece_operation_id,
                                   po.sc_id,
                                   po.piece_id,
                                   po.snapshot_step_id,
                                   po.attempt_no,
                                   po.status AS op_status,
                                   pc.sc_product_id,
                                   pc.status AS piece_status,
                                   sh.status AS sc_status,
                                   spts.step_order,
                                   spts.is_extra_process,
                                   (CASE
    WHEN po.route_type IS NOT NULL THEN po.route_type
    WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
    WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
    ELSE op.kind
END) AS operation_kind
                            """ + laterSelect + """
                            FROM piece_operations po
                            JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                            JOIN sc_headers sh ON sh.id = po.sc_id
                            JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                            JOIN operations op ON op.id = spts.operation_id
                            WHERE po.id = ANY(?)
                              AND po.status <> 'SUPERSEDED'
                              AND (spts.scoped_piece_id IS NULL OR spts.scoped_piece_id = po.piece_id)
                              AND NOT EXISTS (
                                  SELECT 1
                                  FROM piece_operations newer_po
                                  WHERE newer_po.piece_id = po.piece_id
                                    AND newer_po.snapshot_step_id = po.snapshot_step_id
                                    AND newer_po.status <> 'SUPERSEDED'
                                    AND newer_po.attempt_no > po.attempt_no
                              )
                            ORDER BY pc.id ASC, po.id ASC
                            FOR UPDATE OF pc, sh, po
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceOpIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> mapLockedRow(rs));
    }

    private List<LockedOperationRow> lockByProductStep(
            JdbcTemplate jdbc,
            UUID scProductId,
            UUID snapshotStepId,
            boolean forReopen) {
        String laterSelect = forReopen
                ? """
                  , EXISTS (
                      SELECT 1
                      FROM piece_operations later_po
                      JOIN sc_product_template_steps later_spts
                        ON later_spts.id = later_po.snapshot_step_id AND later_spts.sc_id = later_po.sc_id
                      WHERE later_po.piece_id = po.piece_id
                        AND later_po.status <> 'SUPERSEDED'
                        AND later_spts.is_extra_process = FALSE
                        AND later_spts.step_order > spts.step_order
                        AND later_po.status NOT IN ('PENDING', 'READY', 'CANCELLED')
                  ) AS has_later_active_or_resolved
                  """
                : ", FALSE AS has_later_active_or_resolved\n";
        String pieceStatusFilter = forReopen
                ? ""
                : "AND pc.status NOT IN ('COMPLETED', 'SCRAPPED', 'CANCELLED', 'REJECTED')\n";

        List<LockedOperationRow> rows = jdbc.query(
                """
                SELECT po.id AS piece_operation_id,
                       po.sc_id,
                       po.piece_id,
                       po.snapshot_step_id,
                       po.attempt_no,
                       po.status AS op_status,
                       pc.sc_product_id,
                       pc.status AS piece_status,
                       sh.status AS sc_status,
                       spts.step_order,
                       spts.is_extra_process,
                       (CASE
    WHEN po.route_type IS NOT NULL THEN po.route_type
    WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
    WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
    ELSE op.kind
END) AS operation_kind
                """ + laterSelect + """
                FROM piece_operations po
                JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                JOIN sc_headers sh ON sh.id = po.sc_id
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                JOIN operations op ON op.id = spts.operation_id
                WHERE pc.sc_product_id = ?
                  AND po.snapshot_step_id = ?
                  AND po.status <> 'SUPERSEDED'
                  AND (spts.scoped_piece_id IS NULL OR spts.scoped_piece_id = po.piece_id)
                """ + pieceStatusFilter + """
                  AND NOT EXISTS (
                      SELECT 1
                      FROM piece_operations newer_po
                      WHERE newer_po.piece_id = po.piece_id
                        AND newer_po.snapshot_step_id = po.snapshot_step_id
                        AND newer_po.status <> 'SUPERSEDED'
                        AND newer_po.attempt_no > po.attempt_no
                  )
                ORDER BY pc.id ASC, po.id ASC
                FOR UPDATE OF pc, sh, po
                """,
                (rs, rowNum) -> mapLockedRow(rs),
                scProductId,
                snapshotStepId);

        if (rows.size() > OperationControlValidator.MAX_BULK_ITEMS) {
            throw new BusinessRuleException(
                    "Product-line operation control exceeds maximum bulk limit of "
                            + OperationControlValidator.MAX_BULK_ITEMS + " pieces");
        }
        return rows;
    }

    private static LockedOperationRow mapLockedRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new LockedOperationRow(
                MasterDataQuerySupport.readUuid(rs, "piece_operation_id"),
                MasterDataQuerySupport.readUuid(rs, "sc_id"),
                MasterDataQuerySupport.readUuid(rs, "piece_id"),
                MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                rs.getInt("attempt_no"),
                rs.getString("op_status"),
                MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                rs.getString("piece_status"),
                rs.getString("sc_status"),
                rs.getInt("step_order"),
                rs.getBoolean("is_extra_process"),
                rs.getString("operation_kind"),
                rs.getBoolean("has_later_active_or_resolved"));
    }

    private static void validateTargetRowsFound(List<LockedOperationRow> rows, List<UUID> requestedOpIds) {
        if (rows.isEmpty()) {
            throw new NotFoundException("No eligible piece operations found");
        }
        if (requestedOpIds != null && !requestedOpIds.isEmpty() && rows.size() != requestedOpIds.size()) {
            Map<UUID, LockedOperationRow> byId = new LinkedHashMap<>();
            for (LockedOperationRow row : rows) {
                byId.put(row.pieceOperationId(), row);
            }
            for (UUID id : requestedOpIds) {
                if (!byId.containsKey(id)) {
                    throw new NotFoundException("Piece operation not found or superseded: " + id);
                }
            }
        }
    }

    private static void validateCommonGuards(LockedOperationRow row) {
        validateCommonGuards(row, false);
    }

    private static void validateCommonGuards(LockedOperationRow row, boolean allowCompletedPiece) {
        if (!"ACTIVE".equals(row.scStatus())) {
            throw new BusinessRuleException("Size Card must be ACTIVE (was " + row.scStatus() + ")");
        }
        if (BLOCKED_PIECE_STATUSES.contains(row.pieceStatus())
                && !(allowCompletedPiece && "COMPLETED".equals(row.pieceStatus()))) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Piece " + row.pieceId() + " is in blocked status " + row.pieceStatus());
        }
    }

    private void insertPieceEventsSetBased(JdbcTemplate jdbc, List<PieceEventRow> events) {
        if (events.isEmpty()) {
            return;
        }
        UUID[] ids = new UUID[events.size()];
        UUID[] scIds = new UUID[events.size()];
        UUID[] pieceIds = new UUID[events.size()];
        UUID[] opIds = new UUID[events.size()];
        String[] eventTypes = new String[events.size()];
        String[] fromStatuses = new String[events.size()];
        String[] toStatuses = new String[events.size()];
        UUID[] actorIds = new UUID[events.size()];
        Timestamp[] occurredAts = new Timestamp[events.size()];
        String[] notes = new String[events.size()];

        for (int i = 0; i < events.size(); i++) {
            PieceEventRow e = events.get(i);
            ids[i] = e.id();
            scIds[i] = e.scId();
            pieceIds[i] = e.pieceId();
            opIds[i] = e.pieceOperationId();
            eventTypes[i] = e.eventType();
            fromStatuses[i] = e.fromStatus();
            toStatuses[i] = e.toStatus();
            actorIds[i] = e.actorId();
            occurredAts[i] = Timestamp.from(e.occurredAt());
            notes[i] = e.note();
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
                           u.event_type, u.from_status, u.to_status,
                           u.actor_id, u.occurred_at, u.note
                    FROM unnest(
                        ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[],
                        ?::varchar[], ?::varchar[], ?::varchar[],
                        ?::uuid[], ?::timestamptz[], ?::text[]
                    ) AS u(
                        id, sc_id, piece_id, piece_operation_id,
                        event_type, from_status, to_status,
                        actor_id, occurred_at, note
                    )
                    """);
            ps.setArray(1, con.createArrayOf("uuid", ids));
            ps.setArray(2, con.createArrayOf("uuid", scIds));
            ps.setArray(3, con.createArrayOf("uuid", pieceIds));
            ps.setArray(4, con.createArrayOf("uuid", opIds));
            ps.setArray(5, con.createArrayOf("varchar", eventTypes));
            ps.setArray(6, con.createArrayOf("varchar", fromStatuses));
            ps.setArray(7, con.createArrayOf("varchar", toStatuses));
            ps.setArray(8, con.createArrayOf("uuid", actorIds));
            ps.setArray(9, con.createArrayOf("timestamptz", occurredAts));
            ps.setArray(10, con.createArrayOf("text", notes));
            return ps;
        });
    }

    private String toJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize piece_events note", e);
        }
    }

    private List<AddTargetPieceRow> lockPiecesForAdd(JdbcTemplate jdbc, List<UUID> pieceIds) {
        return jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT pc.id AS piece_id,
                                   pc.sc_id,
                                   pc.sc_product_id,
                                   pc.status AS piece_status,
                                   sh.status AS sc_status
                            FROM pieces pc
                            JOIN sc_headers sh ON sh.id = pc.sc_id
                            WHERE pc.id = ANY(?)
                            ORDER BY pc.id ASC
                            FOR UPDATE OF pc, sh
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> new AddTargetPieceRow(
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("piece_status"),
                        rs.getString("sc_status")));
    }

    private List<AddTargetPieceRow> lockProductPiecesForAdd(JdbcTemplate jdbc, UUID scProductId) {
        return jdbc.query(
                """
                SELECT pc.id AS piece_id,
                       pc.sc_id,
                       pc.sc_product_id,
                       pc.status AS piece_status,
                       sh.status AS sc_status
                FROM pieces pc
                JOIN sc_products sp ON sp.id = pc.sc_product_id AND sp.sc_id = pc.sc_id
                JOIN sc_headers sh ON sh.id = pc.sc_id
                WHERE pc.sc_product_id = ?
                  AND pc.status NOT IN ('COMPLETED', 'SCRAPPED', 'CANCELLED', 'REJECTED')
                ORDER BY pc.id ASC
                FOR UPDATE OF pc, sh
                """,
                (rs, rowNum) -> new AddTargetPieceRow(
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("piece_status"),
                        rs.getString("sc_status")),
                scProductId);
    }

    private void lockVendorProductsForBypass(JdbcTemplate jdbc, BypassCommand command) {
        if (command.pieceOperationIds() != null && !command.pieceOperationIds().isEmpty()) {
            jdbc.query(
                    con -> {
                        PreparedStatement ps = con.prepareStatement(
                                """
                                SELECT sp.id
                                FROM sc_products sp
                                WHERE sp.id IN (
                                    SELECT DISTINCT pc.sc_product_id
                                    FROM piece_operations po
                                    JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                                    JOIN sc_product_template_steps spts
                                      ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                                    JOIN operations op ON op.id = spts.operation_id
                                    WHERE po.id = ANY(?)
                                      AND op.kind = 'VENDOR'
                                )
                                ORDER BY sp.id ASC
                                FOR UPDATE OF sp
                                """);
                        ps.setArray(1, con.createArrayOf("uuid", command.pieceOperationIds().toArray(UUID[]::new)));
                        return ps;
                    },
                    rs -> null);
        } else {
            jdbc.query(
                    con -> {
                        PreparedStatement ps = con.prepareStatement(
                                """
                                SELECT sp.id
                                FROM sc_products sp
                                WHERE sp.id = ?
                                  AND EXISTS (
                                      SELECT 1
                                      FROM sc_product_template_steps spts
                                      JOIN operations op ON op.id = spts.operation_id
                                      WHERE spts.id = ?
                                        AND spts.sc_product_id = sp.id
                                        AND op.kind = 'VENDOR'
                                  )
                                ORDER BY sp.id ASC
                                FOR UPDATE OF sp
                                """);
                        ps.setObject(1, command.scProductId());
                        ps.setObject(2, command.snapshotStepId());
                        return ps;
                    },
                    rs -> null);
        }
    }

    private void lockVendorProductsForAdd(
            JdbcTemplate jdbc, boolean isPieceScope, List<UUID> pieceIds, UUID scProductId) {
        if (isPieceScope) {
            jdbc.query(
                    con -> {
                        PreparedStatement ps = con.prepareStatement(
                                """
                                SELECT sp.id
                                FROM sc_products sp
                                WHERE sp.id IN (
                                    SELECT DISTINCT pc.sc_product_id
                                    FROM pieces pc
                                    WHERE pc.id = ANY(?)
                                )
                                  AND EXISTS (
                                      SELECT 1
                                      FROM sc_product_template_steps spts
                                      JOIN operations op ON op.id = spts.operation_id
                                      WHERE spts.sc_product_id = sp.id
                                        AND op.kind = 'VENDOR'
                                  )
                                ORDER BY sp.id ASC
                                FOR UPDATE OF sp
                                """);
                        ps.setArray(1, con.createArrayOf("uuid", pieceIds.toArray(UUID[]::new)));
                        return ps;
                    },
                    rs -> null);
        } else {
            jdbc.query(
                    con -> {
                        PreparedStatement ps = con.prepareStatement(
                                """
                                SELECT sp.id
                                FROM sc_products sp
                                WHERE sp.id = ?
                                  AND EXISTS (
                                      SELECT 1
                                      FROM sc_product_template_steps spts
                                      JOIN operations op ON op.id = spts.operation_id
                                      WHERE spts.sc_product_id = sp.id
                                        AND op.kind = 'VENDOR'
                                  )
                                ORDER BY sp.id ASC
                                FOR UPDATE OF sp
                                """);
                        ps.setObject(1, scProductId);
                        return ps;
                    },
                    rs -> null);
        }
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is required");
        }
        return jdbcTemplate;
    }

    private record AddTargetPieceRow(
            UUID pieceId,
            UUID scId,
            UUID scProductId,
            String pieceStatus,
            String scStatus
    ) {
    }

    private record ExistingStepOpRow(
            UUID pieceOperationId,
            UUID pieceId,
            String opStatus,
            int stepOrder
    ) {
    }

    private record TemplateStepOrderRow(
            UUID id,
            int stepOrder,
            UUID scopedPieceId,
            boolean extraProcess
    ) {
    }

    private record LockedOperationRow(
            UUID pieceOperationId,
            UUID scId,
            UUID pieceId,
            UUID snapshotStepId,
            int attemptNo,
            String opStatus,
            UUID scProductId,
            String pieceStatus,
            String scStatus,
            int stepOrder,
            boolean extraProcess,
            String operationKind,
            boolean hasLaterActiveOrResolved
    ) {
    }

    private record PieceEventRow(
            UUID id,
            UUID scId,
            UUID pieceId,
            UUID pieceOperationId,
            String eventType,
            String fromStatus,
            String toStatus,
            UUID actorId,
            Instant occurredAt,
            String note
    ) {
    }
}
