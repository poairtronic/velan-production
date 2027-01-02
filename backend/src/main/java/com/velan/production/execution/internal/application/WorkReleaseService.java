package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.ReleaseWorkRequest;
import com.velan.production.execution.api.ReleaseWorkResponse;
import com.velan.production.execution.api.UnreleasedWorkSummaryResponse;
import com.velan.production.execution.api.UnreleasedWorkSummaryResponse.UnreleasedWorkItemResponse;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Two-step "Release Work" service handling unreleased listing, full/partial release
 * (lowest serial first, end-of-list rank, merge into matching released entry), and pull-back.
 */
@Service
public class WorkReleaseService {

    public static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");

    private final NamedParameterJdbcTemplate jdbc;
    private final AuditService auditService;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public WorkReleaseService(NamedParameterJdbcTemplate jdbc, AuditService auditService) {
        this(jdbc, auditService, Clock.systemUTC());
    }

    public WorkReleaseService(NamedParameterJdbcTemplate jdbc, AuditService auditService, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional(readOnly = true)
    public UnreleasedWorkSummaryResponse listUnreleased(UUID operatorId, UUID sectionId) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("operatorId", operatorId)
                .addValue("sectionId", sectionId);

        List<UnreleasedWorkItemResponse> items = jdbc.query("""
                SELECT d.id,
                       d.sc_id,
                       sh.sc_number,
                       d.sc_product_id,
                       p.name AS product_name,
                       d.snapshot_step_id,
                       spts.step_order,
                       d.operation_id,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       op.section_id,
                       sec.name AS section_name,
                       d.operator_id,
                       u.name AS operator_name,
                       (NOT u.active) AS assignee_inactive,
                       COALESCE(d.target_quantity, 0) AS target_quantity,
                       COUNT(po.id) AS piece_count,
                       d.priority_date AS assigned_date,
                       d.created_by AS assigned_by,
                       au.name AS assigned_by_name,
                       d.created_at,
                       d.version
                  FROM daily_priority_entries d
                  JOIN sc_headers sh ON sh.id = d.sc_id
                  JOIN sc_products sp ON sp.id = d.sc_product_id AND sp.sc_id = d.sc_id
                  JOIN products p ON p.id = sp.product_id
                  JOIN sc_product_template_steps spts ON spts.id = d.snapshot_step_id AND spts.sc_id = d.sc_id
                  JOIN operations op ON op.id = d.operation_id
                  LEFT JOIN sections sec ON sec.id = op.section_id
                  JOIN users u ON u.id = d.operator_id
                  LEFT JOIN users au ON au.id = d.created_by
                  LEFT JOIN piece_operations po
                    ON po.daily_priority_entry_id = d.id
                   AND po.status IN ('PENDING', 'WAITING', 'READY', 'OPENED', 'IN_PROGRESS')
                 WHERE d.status = 'ACTIVE'
                   AND d.is_released = FALSE
                   AND sh.status = 'ACTIVE'
                   AND (CAST(:operatorId AS uuid) IS NULL OR d.operator_id = CAST(:operatorId AS uuid))
                   AND (CAST(:sectionId AS uuid) IS NULL OR op.section_id = CAST(:sectionId AS uuid))
                 GROUP BY d.id, d.sc_id, sh.sc_number, d.sc_product_id, p.name, d.snapshot_step_id,
                          spts.step_order, d.operation_id, op.code, op.name, op.section_id, sec.name,
                          d.operator_id, u.name, u.active, d.target_quantity, d.priority_date,
                          d.created_by, au.name, d.created_at, d.version
                 ORDER BY u.name ASC, d.created_at ASC, sh.sc_number ASC, spts.step_order ASC
                """, params, (rs, rn) -> new UnreleasedWorkItemResponse(
                rs.getObject("id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getString("sc_number"),
                rs.getObject("sc_product_id", UUID.class),
                rs.getString("product_name"),
                rs.getObject("snapshot_step_id", UUID.class),
                rs.getInt("step_order"),
                rs.getObject("operation_id", UUID.class),
                rs.getString("operation_code"),
                rs.getString("operation_name"),
                rs.getObject("section_id", UUID.class),
                rs.getString("section_name"),
                rs.getObject("operator_id", UUID.class),
                rs.getString("operator_name"),
                rs.getBoolean("assignee_inactive"),
                rs.getInt("target_quantity"),
                rs.getLong("piece_count"),
                rs.getDate("assigned_date").toLocalDate(),
                rs.getObject("assigned_by", UUID.class),
                rs.getString("assigned_by_name"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getLong("version")));

        // Compute global unreleased count and oldest age (respecting section filter if provided)
        Map<String, Object> stats = jdbc.queryForMap("""
                SELECT COUNT(d.id) AS total_count,
                       MIN(d.created_at) AS oldest_created_at
                  FROM daily_priority_entries d
                  JOIN sc_headers sh ON sh.id = d.sc_id
                  JOIN operations op ON op.id = d.operation_id
                 WHERE d.status = 'ACTIVE'
                   AND d.is_released = FALSE
                   AND sh.status = 'ACTIVE'
                   AND (CAST(:sectionId AS uuid) IS NULL OR op.section_id = CAST(:sectionId AS uuid))
                """, new MapSqlParameterSource("sectionId", sectionId));

        long totalCount = ((Number) stats.get("total_count")).longValue();
        Timestamp oldestTs = (Timestamp) stats.get("oldest_created_at");
        Instant oldestInstant = oldestTs != null ? oldestTs.toInstant() : null;
        Long oldestAgeHours = oldestInstant != null
                ? Math.max(0L, Duration.between(oldestInstant, Instant.now()).toHours())
                : null;

        return new UnreleasedWorkSummaryResponse(totalCount, oldestInstant, oldestAgeHours, items);
    }

    @Transactional
    public ReleaseWorkResponse release(ReleaseWorkRequest request, AuthenticatedUser actor) {
        if (request == null || request.releaseDate() == null || request.lines() == null || request.lines().isEmpty()) {
            throw new ValidationException("releaseDate and at least one line are required");
        }
        LocalDate todayIst = LocalDate.now(clock.withZone(IST_ZONE));
        if (request.releaseDate().isBefore(todayIst)) {
            throw new ValidationException("Release date cannot be in the past (today is " + todayIst + ")");
        }
        UUID actorId = Objects.requireNonNull(actor, "actor must not be null").userId();
        Instant now = Instant.now(clock);

        List<ReleaseWorkResponse.ReleasedItem> results = new ArrayList<>();
        int totalReleased = 0;

        for (ReleaseWorkRequest.ReleaseLine line : request.lines()) {
            if (line.entryId() == null || line.quantity() == null || line.quantity() < 1) {
                throw new ValidationException("Each release line requires entryId and quantity >= 1");
            }
            ReleaseWorkResponse.ReleasedItem item = releaseSingleEntry(
                    line.entryId(), line.quantity(), request.releaseDate(), actorId, now);
            results.add(item);
            totalReleased += item.releasedQuantity();
        }

        return new ReleaseWorkResponse(request.releaseDate(), totalReleased, results.size(), results);
    }

    private ReleaseWorkResponse.ReleasedItem releaseSingleEntry(
            UUID sourceEntryId,
            int requestedQty,
            LocalDate releaseDate,
            UUID actorId,
            Instant now) {
        List<Map<String, Object>> lockedRows = jdbc.queryForList("""
                SELECT id, sc_id, sc_product_id, snapshot_step_id, operation_id,
                       operator_id, pm_note, created_by, target_quantity, status, is_released
                  FROM daily_priority_entries
                 WHERE id = :entryId
                 FOR UPDATE
                """, new MapSqlParameterSource("entryId", sourceEntryId));
        if (lockedRows.isEmpty()) {
            throw new NotFoundException("Entry not found: " + sourceEntryId);
        }
        Map<String, Object> entry = lockedRows.get(0);
        String status = (String) entry.get("status");
        boolean alreadyReleased = Boolean.TRUE.equals(entry.get("is_released"));
        if (!"ACTIVE".equals(status) || alreadyReleased) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT,
                    "Entry " + sourceEntryId + " is not an active unreleased assignment");
        }

        UUID scId = (UUID) entry.get("sc_id");
        UUID scProductId = (UUID) entry.get("sc_product_id");
        UUID snapshotStepId = (UUID) entry.get("snapshot_step_id");
        UUID operationId = (UUID) entry.get("operation_id");
        UUID operatorId = (UUID) entry.get("operator_id");
        UUID assignedBy = (UUID) entry.get("created_by");
        String pmNote = (String) entry.get("pm_note");

        // Lock linked unfinished pieces ordered by lowest serial_no first (Q2=A)
        List<UUID> movableIds = jdbc.queryForList("""
                SELECT po.id
                  FROM piece_operations po
                  JOIN pieces pc ON pc.id = po.piece_id
                 WHERE po.daily_priority_entry_id = :entryId
                   AND po.status IN ('PENDING', 'WAITING', 'READY', 'OPENED', 'IN_PROGRESS')
                 ORDER BY pc.serial_no ASC, po.id ASC
                 FOR UPDATE OF po
                """, new MapSqlParameterSource("entryId", sourceEntryId), UUID.class);

        if (movableIds.isEmpty()) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT,
                    "No unfinished pieces linked to entry " + sourceEntryId);
        }
        if (requestedQty > movableIds.size()) {
            throw new ValidationException(
                    "Requested release quantity " + requestedQty + " exceeds available pieces (" + movableIds.size() + ")");
        }

        List<UUID> piecesToRelease = movableIds.subList(0, requestedQty);
        boolean isPartial = requestedQty < movableIds.size();
        int remainingQty = movableIds.size() - requestedQty;

        // Check if a matching released ACTIVE entry already exists for (releaseDate, operator, product, step)
        List<UUID> existingReleased = jdbc.queryForList("""
                SELECT id
                  FROM daily_priority_entries
                 WHERE priority_date = :releaseDate
                   AND operator_id = :operatorId
                   AND sc_product_id = :scProductId
                   AND snapshot_step_id = :snapshotStepId
                   AND status = 'ACTIVE'
                   AND is_released = TRUE
                 LIMIT 1
                 FOR UPDATE
                """, new MapSqlParameterSource()
                .addValue("releaseDate", Date.valueOf(releaseDate))
                .addValue("operatorId", operatorId)
                .addValue("scProductId", scProductId)
                .addValue("snapshotStepId", snapshotStepId), UUID.class);

        UUID targetEntryId;
        boolean merged = !existingReleased.isEmpty();

        if (merged) {
            targetEntryId = existingReleased.get(0);
            jdbc.update("""
                    UPDATE piece_operations
                       SET daily_priority_entry_id = :targetEntryId,
                           version = version + 1
                     WHERE id IN (:ids)
                    """, new MapSqlParameterSource()
                    .addValue("targetEntryId", targetEntryId)
                    .addValue("ids", piecesToRelease));
            jdbc.update("""
                    UPDATE daily_priority_entries
                       SET target_quantity = COALESCE(target_quantity, 0) + :qty,
                           released_by = :actorId,
                           released_at = :now,
                           updated_by = :actorId,
                           updated_at = :now,
                           version = version + 1
                     WHERE id = :targetEntryId
                    """, new MapSqlParameterSource()
                    .addValue("qty", requestedQty)
                    .addValue("actorId", actorId)
                    .addValue("now", Timestamp.from(now))
                    .addValue("targetEntryId", targetEntryId));

            if (isPartial) {
                jdbc.update("""
                        UPDATE daily_priority_entries
                           SET target_quantity = :remaining,
                               updated_by = :actorId,
                               updated_at = :now,
                               version = version + 1
                         WHERE id = :sourceEntryId
                        """, new MapSqlParameterSource()
                        .addValue("remaining", remainingQty)
                        .addValue("actorId", actorId)
                        .addValue("now", Timestamp.from(now))
                        .addValue("sourceEntryId", sourceEntryId));
            } else {
                jdbc.update("DELETE FROM daily_priority_entries WHERE id = :sourceEntryId",
                        new MapSqlParameterSource("sourceEntryId", sourceEntryId));
            }
        } else {
            Integer maxRank = jdbc.queryForObject("""
                    SELECT COALESCE(MAX(priority_rank), 0)
                      FROM daily_priority_entries
                     WHERE priority_date = :releaseDate
                       AND operator_id = :operatorId
                       AND status = 'ACTIVE'
                       AND is_released = TRUE
                    """, new MapSqlParameterSource()
                    .addValue("releaseDate", Date.valueOf(releaseDate))
                    .addValue("operatorId", operatorId), Integer.class);
            int nextRank = (maxRank != null ? maxRank : 0) + 1;

            if (!isPartial) {
                // Full release in place at END of operator's list for releaseDate
                targetEntryId = sourceEntryId;
                jdbc.update("""
                        UPDATE daily_priority_entries
                           SET is_released = TRUE,
                               priority_date = :releaseDate,
                               priority_rank = :priorityRank,
                               target_quantity = :qty,
                               released_by = :actorId,
                               released_at = :now,
                               updated_by = :actorId,
                               updated_at = :now,
                               version = version + 1
                         WHERE id = :sourceEntryId
                        """, new MapSqlParameterSource()
                        .addValue("releaseDate", Date.valueOf(releaseDate))
                        .addValue("priorityRank", nextRank)
                        .addValue("qty", requestedQty)
                        .addValue("actorId", actorId)
                        .addValue("now", Timestamp.from(now))
                        .addValue("sourceEntryId", sourceEntryId));
            } else {
                // Partial release: split into a new released entry at END of list
                targetEntryId = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO daily_priority_entries (
                            id, sc_id, sc_product_id, snapshot_step_id, operation_id,
                            operator_id, priority_date, priority_rank, target_quantity,
                            pm_note, status, created_by, updated_by, version, created_at, updated_at,
                            is_released, released_by, released_at
                        ) VALUES (
                            :id, :scId, :scProductId, :snapshotStepId, :operationId,
                            :operatorId, :releaseDate, :priorityRank, :qty,
                            :pmNote, 'ACTIVE', :assignedBy, :actorId, 0, :now, :now,
                            TRUE, :actorId, :now
                        )
                        """, new MapSqlParameterSource()
                        .addValue("id", targetEntryId)
                        .addValue("scId", scId)
                        .addValue("scProductId", scProductId)
                        .addValue("snapshotStepId", snapshotStepId)
                        .addValue("operationId", operationId)
                        .addValue("operatorId", operatorId)
                        .addValue("releaseDate", Date.valueOf(releaseDate))
                        .addValue("priorityRank", nextRank)
                        .addValue("qty", requestedQty)
                        .addValue("pmNote", pmNote)
                        .addValue("assignedBy", assignedBy)
                        .addValue("actorId", actorId)
                        .addValue("now", Timestamp.from(now)));

                jdbc.update("""
                        UPDATE piece_operations
                           SET daily_priority_entry_id = :targetEntryId,
                               version = version + 1
                         WHERE id IN (:ids)
                        """, new MapSqlParameterSource()
                        .addValue("targetEntryId", targetEntryId)
                        .addValue("ids", piecesToRelease));

                jdbc.update("""
                        UPDATE daily_priority_entries
                           SET target_quantity = :remaining,
                               updated_by = :actorId,
                               updated_at = :now,
                               version = version + 1
                         WHERE id = :sourceEntryId
                        """, new MapSqlParameterSource()
                        .addValue("remaining", remainingQty)
                        .addValue("actorId", actorId)
                        .addValue("now", Timestamp.from(now))
                        .addValue("sourceEntryId", sourceEntryId));
            }
        }

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "DAILY_PRIORITY_ENTRY",
                targetEntryId.toString(),
                scId,
                Map.of("sourceEntryId", sourceEntryId.toString(), "isReleased", false),
                Map.of(
                        "targetEntryId", targetEntryId.toString(),
                        "isReleased", true,
                        "releaseDate", releaseDate.toString(),
                        "releasedQuantity", requestedQty,
                        "remainingUnreleasedQuantity", remainingQty,
                        "assignedBy", assignedBy != null ? assignedBy.toString() : "",
                        "releasedBy", actorId.toString(),
                        "merged", merged,
                        "partial", isPartial),
                isPartial ? "WORK_RELEASED_PARTIAL" : "WORK_RELEASED"));

        return new ReleaseWorkResponse.ReleasedItem(
                sourceEntryId, targetEntryId, requestedQty, remainingQty, merged, isPartial);
    }

    @Transactional
    public Map<String, Object> pullBack(UUID entryId, AuthenticatedUser actor) {
        if (entryId == null) {
            throw new ValidationException("entryId is required");
        }
        UUID actorId = Objects.requireNonNull(actor, "actor must not be null").userId();
        Instant now = Instant.now();

        List<Map<String, Object>> lockedRows = jdbc.queryForList("""
                SELECT id, sc_id, sc_product_id, snapshot_step_id, operation_id,
                       operator_id, priority_date, status, is_released, created_by
                  FROM daily_priority_entries
                 WHERE id = :entryId
                 FOR UPDATE
                """, new MapSqlParameterSource("entryId", entryId));
        if (lockedRows.isEmpty()) {
            throw new NotFoundException("Entry not found: " + entryId);
        }
        Map<String, Object> entry = lockedRows.get(0);
        if (!"ACTIVE".equals(entry.get("status")) || !Boolean.TRUE.equals(entry.get("is_released"))) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Only active released entries can be pulled back");
        }

        Integer progressedCount = jdbc.queryForObject("""
                SELECT COUNT(*)
                  FROM piece_operations
                 WHERE daily_priority_entry_id = :entryId
                   AND status NOT IN ('PENDING', 'WAITING', 'READY', 'OPENED')
                """, new MapSqlParameterSource("entryId", entryId), Integer.class);
        if (progressedCount != null && progressedCount > 0) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT,
                    "Cannot pull back: one or more pieces have already progressed past operator work");
        }

        Integer valueCount = jdbc.queryForObject("""
                SELECT COUNT(*)
                  FROM operator_values ov
                  JOIN piece_operations po ON po.id = ov.piece_operation_id
                 WHERE po.daily_priority_entry_id = :entryId
                """, new MapSqlParameterSource("entryId", entryId), Integer.class);
        if (valueCount != null && valueCount > 0) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT,
                    "Cannot pull back: saved or draft measurement values exist");
        }

        UUID scId = (UUID) entry.get("sc_id");
        UUID scProductId = (UUID) entry.get("sc_product_id");
        UUID snapshotStepId = (UUID) entry.get("snapshot_step_id");
        UUID operatorId = (UUID) entry.get("operator_id");
        UUID assignedBy = (UUID) entry.get("created_by");

        List<UUID> pieceIds = jdbc.queryForList("""
                SELECT id FROM piece_operations
                 WHERE daily_priority_entry_id = :entryId
                 FOR UPDATE
                """, new MapSqlParameterSource("entryId", entryId), UUID.class);

        // Reset OPENED back to READY when pulling back to unreleased
        if (!pieceIds.isEmpty()) {
            jdbc.update("""
                    UPDATE piece_operations
                       SET status = CASE WHEN status = 'OPENED' THEN 'READY' ELSE status END,
                           version = version + 1
                     WHERE id IN (:ids)
                    """, new MapSqlParameterSource("ids", pieceIds));
        }

        // Merge into existing unreleased entry for same (operator, product, step) if one exists (Q2=A)
        List<UUID> existingUnreleased = jdbc.queryForList("""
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
                .addValue("operatorId", operatorId)
                .addValue("scProductId", scProductId)
                .addValue("snapshotStepId", snapshotStepId), UUID.class);

        UUID targetEntryId;
        boolean merged = !existingUnreleased.isEmpty();
        if (merged) {
            targetEntryId = existingUnreleased.get(0);
            if (!pieceIds.isEmpty()) {
                jdbc.update("""
                        UPDATE piece_operations
                           SET daily_priority_entry_id = :targetEntryId
                         WHERE id IN (:ids)
                        """, new MapSqlParameterSource()
                        .addValue("targetEntryId", targetEntryId)
                        .addValue("ids", pieceIds));
            }
            jdbc.update("""
                    UPDATE daily_priority_entries
                       SET target_quantity = COALESCE(target_quantity, 0) + :qty,
                           updated_by = :actorId,
                           updated_at = :now,
                           version = version + 1
                     WHERE id = :targetEntryId
                    """, new MapSqlParameterSource()
                    .addValue("qty", pieceIds.size())
                    .addValue("actorId", actorId)
                    .addValue("now", Timestamp.from(now))
                    .addValue("targetEntryId", targetEntryId));
            jdbc.update("DELETE FROM daily_priority_entries WHERE id = :entryId",
                    new MapSqlParameterSource("entryId", entryId));
        } else {
            targetEntryId = entryId;
            jdbc.update("""
                    UPDATE daily_priority_entries
                       SET is_released = FALSE,
                           released_by = NULL,
                           released_at = NULL,
                           priority_date = :todayIst,
                           updated_by = :actorId,
                           updated_at = :now,
                           version = version + 1
                     WHERE id = :entryId
                    """, new MapSqlParameterSource()
                    .addValue("todayIst", Date.valueOf(LocalDate.now(IST_ZONE)))
                    .addValue("actorId", actorId)
                    .addValue("now", Timestamp.from(now))
                    .addValue("entryId", entryId));
        }

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "DAILY_PRIORITY_ENTRY",
                targetEntryId.toString(),
                scId,
                Map.of("sourceEntryId", entryId.toString(), "isReleased", true),
                Map.of(
                        "targetEntryId", targetEntryId.toString(),
                        "isReleased", false,
                        "pulledBackPieces", pieceIds.size(),
                        "assignedBy", assignedBy != null ? assignedBy.toString() : "",
                        "pulledBackBy", actorId.toString(),
                        "merged", merged),
                "WORK_PULLED_BACK"));

        return Map.of(
                "sourceEntryId", entryId,
                "targetEntryId", targetEntryId,
                "pulledBackPieces", pieceIds.size(),
                "merged", merged);
    }
}
