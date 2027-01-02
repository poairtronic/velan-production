package com.velan.production.execution.internal.infrastructure;

import com.velan.production.execution.internal.application.DailyPriorityRepository;
import com.velan.production.execution.internal.domain.DailyPriorityEntry;
import com.velan.production.execution.internal.domain.DailyPriorityStatus;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcDailyPriorityRepository implements DailyPriorityRepository {

    private static final String BASE_SELECT = """
            SELECT id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id,
                   priority_date, priority_rank, target_quantity, pm_note, status,
                   removal_reason, removed_by, removed_at, closed_reason, closed_at,
                   created_by, updated_by, version, created_at, updated_at,
                   is_released, released_by, released_at
              FROM daily_priority_entries
            """;

    private final JdbcTemplate jdbcTemplate;

    public JdbcDailyPriorityRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public DailyPriorityEntry create(DailyPriorityEntry entry) {
        Objects.requireNonNull(entry, "entry must not be null");
        requireJdbc().update(
                """
                INSERT INTO daily_priority_entries (
                    id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id,
                    priority_date, priority_rank, target_quantity, pm_note, status,
                    removal_reason, removed_by, removed_at, closed_reason, closed_at,
                    created_by, updated_by, version, created_at, updated_at,
                    is_released, released_by, released_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                ps -> {
                    ps.setObject(1, entry.id());
                    ps.setObject(2, entry.scId());
                    ps.setObject(3, entry.scProductId());
                    ps.setObject(4, entry.snapshotStepId());
                    ps.setObject(5, entry.operationId());
                    ps.setObject(6, entry.operatorId());
                    ps.setDate(7, Date.valueOf(entry.priorityDate()));
                    ps.setInt(8, entry.priorityRank());
                    if (entry.targetQuantity() != null) {
                        ps.setInt(9, entry.targetQuantity());
                    } else {
                        ps.setNull(9, Types.INTEGER);
                    }
                    setNullableString(ps, 10, entry.pmNote());
                    ps.setString(11, entry.status().name());
                    setNullableString(ps, 12, entry.removalReason());
                    setNullableUuid(ps, 13, entry.removedBy());
                    setNullableTimestamp(ps, 14, entry.removedAt());
                    setNullableString(ps, 15, entry.closedReason());
                    setNullableTimestamp(ps, 16, entry.closedAt());
                    ps.setObject(17, entry.createdBy());
                    setNullableUuid(ps, 18, entry.updatedBy());
                    ps.setLong(19, entry.version());
                    Instant createdAt = entry.createdAt() != null ? entry.createdAt() : Instant.now();
                    Instant updatedAt = entry.updatedAt() != null ? entry.updatedAt() : createdAt;
                    ps.setTimestamp(20, Timestamp.from(createdAt));
                    ps.setTimestamp(21, Timestamp.from(updatedAt));
                    ps.setBoolean(22, entry.isReleased());
                    setNullableUuid(ps, 23, entry.releasedBy());
                    setNullableTimestamp(ps, 24, entry.releasedAt());
                });
        return entry;
    }

    @Override
    public void createBatch(List<DailyPriorityEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        requireJdbc().batchUpdate(
                """
                INSERT INTO daily_priority_entries (
                    id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id,
                    priority_date, priority_rank, target_quantity, pm_note, status,
                    removal_reason, removed_by, removed_at, closed_reason, closed_at,
                    created_by, updated_by, version, created_at, updated_at,
                    is_released, released_by, released_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        DailyPriorityEntry entry = entries.get(i);
                        ps.setObject(1, entry.id());
                        ps.setObject(2, entry.scId());
                        ps.setObject(3, entry.scProductId());
                        ps.setObject(4, entry.snapshotStepId());
                        ps.setObject(5, entry.operationId());
                        ps.setObject(6, entry.operatorId());
                        ps.setDate(7, Date.valueOf(entry.priorityDate()));
                        ps.setInt(8, entry.priorityRank());
                        if (entry.targetQuantity() != null) {
                            ps.setInt(9, entry.targetQuantity());
                        } else {
                            ps.setNull(9, Types.INTEGER);
                        }
                        setNullableString(ps, 10, entry.pmNote());
                        ps.setString(11, entry.status().name());
                        setNullableString(ps, 12, entry.removalReason());
                        setNullableUuid(ps, 13, entry.removedBy());
                        setNullableTimestamp(ps, 14, entry.removedAt());
                        setNullableString(ps, 15, entry.closedReason());
                        setNullableTimestamp(ps, 16, entry.closedAt());
                        ps.setObject(17, entry.createdBy());
                        setNullableUuid(ps, 18, entry.updatedBy());
                        ps.setLong(19, entry.version());
                        Instant createdAt = entry.createdAt() != null ? entry.createdAt() : Instant.now();
                        Instant updatedAt = entry.updatedAt() != null ? entry.updatedAt() : createdAt;
                        ps.setTimestamp(20, Timestamp.from(createdAt));
                        ps.setTimestamp(21, Timestamp.from(updatedAt));
                        ps.setBoolean(22, entry.isReleased());
                        setNullableUuid(ps, 23, entry.releasedBy());
                        setNullableTimestamp(ps, 24, entry.releasedAt());
                    }

                    @Override
                    public int getBatchSize() {
                        return entries.size();
                    }
                });
    }

    @Override
    public Optional<DailyPriorityEntry> findById(UUID id) {
        Objects.requireNonNull(id, "id must not be null");
        List<DailyPriorityEntry> rows = requireJdbc().query(
                BASE_SELECT + " WHERE id = ?",
                (rs, rowNum) -> mapRow(rs),
                id);
        return rows.stream().findFirst();
    }

    @Override
    public List<DailyPriorityEntry> findByDateAndOperator(LocalDate priorityDate, UUID operatorId) {
        Objects.requireNonNull(priorityDate, "priorityDate must not be null");
        Objects.requireNonNull(operatorId, "operatorId must not be null");
        return requireJdbc().query(
                BASE_SELECT + """
                        WHERE priority_date = ?
                          AND operator_id = ?
                        ORDER BY priority_rank ASC, created_at ASC
                        """,
                (rs, rowNum) -> mapRow(rs),
                Date.valueOf(priorityDate),
                operatorId);
    }

    @Override
    public List<DailyPriorityEntry> lockActiveByDateAndOperator(LocalDate priorityDate, UUID operatorId) {
        Objects.requireNonNull(priorityDate, "priorityDate must not be null");
        Objects.requireNonNull(operatorId, "operatorId must not be null");
        return requireJdbc().query(
                BASE_SELECT + """
                        WHERE priority_date = ?
                          AND operator_id = ?
                          AND status = 'ACTIVE'
                          AND is_released = TRUE
                        ORDER BY priority_rank ASC, id ASC
                        FOR UPDATE
                        """,
                (rs, rowNum) -> mapRow(rs),
                Date.valueOf(priorityDate),
                operatorId);
    }

    @Override
    public List<DailyPriorityEntry> findActiveByDate(LocalDate priorityDate, UUID operatorIdFilter) {
        Objects.requireNonNull(priorityDate, "priorityDate must not be null");
        if (operatorIdFilter != null) {
            return requireJdbc().query(
                    BASE_SELECT + """
                            WHERE priority_date = ?
                              AND operator_id = ?
                              AND status = 'ACTIVE'
                            ORDER BY priority_rank ASC, created_at ASC
                            """,
                    (rs, rowNum) -> mapRow(rs),
                    Date.valueOf(priorityDate),
                    operatorIdFilter);
        }
        return requireJdbc().query(
                BASE_SELECT + """
                        WHERE priority_date = ?
                          AND status = 'ACTIVE'
                        ORDER BY operator_id ASC, priority_rank ASC, created_at ASC
                        """,
                (rs, rowNum) -> mapRow(rs),
                Date.valueOf(priorityDate));
    }

    @Override
    public List<EnrichedPriorityRow> findEnrichedByDate(LocalDate priorityDate, UUID operatorIdFilter) {
        Objects.requireNonNull(priorityDate, "priorityDate must not be null");
        StringBuilder sql = new StringBuilder("""
                SELECT d.id, d.sc_id, d.sc_product_id, d.snapshot_step_id, d.operation_id, d.operator_id,
                       d.priority_date, d.priority_rank, d.target_quantity, d.pm_note, d.status,
                       d.removal_reason, d.removed_by, d.removed_at, d.closed_reason, d.closed_at,
                       d.created_by, d.updated_by, d.version, d.created_at, d.updated_at,
                       d.is_released, d.released_by, d.released_at,
                       sh.sc_number, p.name AS product_name, sp.quantity AS product_quantity,
                       spts.step_order, op.code AS operation_code, op.name AS operation_name, op.section_id,
                       u.name AS operator_name, (NOT u.active) AS assignee_inactive
                  FROM daily_priority_entries d
                  JOIN sc_headers sh ON sh.id = d.sc_id
                  JOIN sc_products sp ON sp.id = d.sc_product_id AND sp.sc_id = d.sc_id
                  JOIN products p ON p.id = sp.product_id
                  JOIN sc_product_template_steps spts ON spts.id = d.snapshot_step_id AND spts.sc_id = d.sc_id
                  JOIN operations op ON op.id = d.operation_id
                  JOIN users u ON u.id = d.operator_id
                 WHERE d.priority_date = ?
                   AND d.is_released = TRUE
                """);
        List<Object> params = new ArrayList<>();
        params.add(Date.valueOf(priorityDate));
        if (operatorIdFilter != null) {
            sql.append(" AND d.operator_id = ?");
            params.add(operatorIdFilter);
        }
        sql.append(" ORDER BY d.operator_id ASC, d.priority_rank ASC, d.created_at ASC");

        return requireJdbc().query(
                sql.toString(),
                (rs, rowNum) -> new EnrichedPriorityRow(
                        mapRow(rs),
                        rs.getString("sc_number"),
                        rs.getString("product_name"),
                        rs.getInt("product_quantity"),
                        rs.getInt("step_order"),
                        rs.getString("operation_code"),
                        rs.getString("operation_name"),
                        MasterDataQuerySupport.readUuid(rs, "section_id"),
                        rs.getString("operator_name"),
                        rs.getBoolean("assignee_inactive")),
                params.toArray());
    }

    @Override
    public Optional<ProductStepEligibility> findProductStepEligibility(UUID scProductId, UUID snapshotStepId) {
        Objects.requireNonNull(scProductId, "scProductId must not be null");
        Objects.requireNonNull(snapshotStepId, "snapshotStepId must not be null");
        List<ProductStepEligibility> rows = requireJdbc().query(
                """
                SELECT sh.id AS sc_id,
                       sh.sc_number,
                       sh.status AS sc_status,
                       sp.id AS sc_product_id,
                       p.name AS product_name,
                       sp.quantity AS product_quantity,
                       spts.id AS snapshot_step_id,
                       spts.step_order,
                       spts.node_type,
                       op.id AS operation_id,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       op.kind AS operation_kind,
                       op.active AS operation_active,
                       op.section_id,
                       COALESCE(SUM(CASE
                           WHEN po.status = 'READY'
                            AND pc.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
                           THEN 1 ELSE 0 END), 0) AS ready_piece_count,
                       COALESCE(SUM(CASE
                           WHEN po.status NOT IN ('PENDING', 'READY', 'CANCELLED')
                           THEN 1 ELSE 0 END), 0) AS started_piece_count,
                       COALESCE(spm.status = 'ISSUED', FALSE) AS material_issued
                  FROM sc_product_template_steps spts
                  JOIN sc_products sp ON sp.id = spts.sc_product_id AND sp.sc_id = spts.sc_id
                  JOIN sc_headers sh ON sh.id = sp.sc_id
                  JOIN products p ON p.id = sp.product_id
                  LEFT JOIN operations op ON op.id = spts.operation_id
                  LEFT JOIN sc_product_material spm ON spm.sc_product_id = sp.id AND spm.sc_id = sp.sc_id
                  LEFT JOIN piece_operations po ON po.snapshot_step_id = spts.id AND po.sc_id = spts.sc_id AND po.status <> 'SUPERSEDED'
                  LEFT JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                 WHERE spts.id = ?
                   AND spts.sc_product_id = ?
                 GROUP BY sh.id, sh.sc_number, sh.status, sp.id, p.name, sp.quantity,
                          spts.id, spts.step_order, spts.node_type,
                          op.id, op.code, op.name, op.kind, op.active, op.section_id, spm.status
                """,
                (rs, rowNum) -> new ProductStepEligibility(
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        rs.getString("sc_status"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("product_name"),
                        rs.getInt("product_quantity"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        rs.getInt("step_order"),
                        rs.getString("node_type"),
                        MasterDataQuerySupport.readUuid(rs, "operation_id"),
                        rs.getString("operation_code"),
                        rs.getString("operation_name"),
                        rs.getString("operation_kind"),
                        rs.getBoolean("operation_active"),
                        MasterDataQuerySupport.readUuid(rs, "section_id"),
                        rs.getLong("ready_piece_count"),
                        rs.getLong("started_piece_count"),
                        rs.getBoolean("material_issued")),
                snapshotStepId,
                scProductId);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<EntryReassignContext> findEntryReassignContext(UUID entryId) {
        Objects.requireNonNull(entryId, "entryId must not be null");
        List<EntryReassignContext> rows = requireJdbc().query(
                """
                SELECT d.id, d.sc_id, d.sc_product_id, d.snapshot_step_id, d.operation_id, d.operator_id,
                       d.priority_date, d.priority_rank, d.target_quantity, d.pm_note, d.status,
                       d.removal_reason, d.removed_by, d.removed_at, d.closed_reason, d.closed_at,
                       d.created_by, d.updated_by, d.version, d.created_at, d.updated_at,
                       d.is_released, d.released_by, d.released_at,
                       u.active AS current_assignee_active,
                       sh.sc_number,
                       sh.status AS sc_status,
                       p.name AS product_name,
                       sp.quantity AS product_quantity,
                       spts.step_order,
                       spts.node_type,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       op.kind AS operation_kind,
                       op.active AS operation_active,
                       op.section_id,
                       COALESCE(SUM(CASE
                           WHEN po.status = 'READY'
                            AND pc.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
                           THEN 1 ELSE 0 END), 0) AS ready_piece_count,
                       COALESCE(SUM(CASE
                           WHEN po.status NOT IN ('PENDING', 'READY', 'CANCELLED')
                           THEN 1 ELSE 0 END), 0) AS started_piece_count,
                       COALESCE(spm.status = 'ISSUED', FALSE) AS material_issued,
                       EXISTS (
                           SELECT 1
                             FROM daily_priority_entries o
                            WHERE o.priority_date = d.priority_date
                              AND o.sc_product_id = d.sc_product_id
                              AND o.snapshot_step_id = d.snapshot_step_id
                              AND o.operator_id <> d.operator_id
                              AND o.status = 'ACTIVE'
                              AND o.is_released = d.is_released
                       ) AS other_active_operator_exists
                  FROM daily_priority_entries d
                  JOIN users u ON u.id = d.operator_id
                  JOIN sc_headers sh ON sh.id = d.sc_id
                  JOIN sc_products sp ON sp.id = d.sc_product_id AND sp.sc_id = d.sc_id
                  JOIN products p ON p.id = sp.product_id
                  JOIN sc_product_template_steps spts ON spts.id = d.snapshot_step_id AND spts.sc_id = d.sc_id
                  LEFT JOIN operations op ON op.id = spts.operation_id
                  LEFT JOIN sc_product_material spm ON spm.sc_product_id = sp.id AND spm.sc_id = sp.sc_id
                  LEFT JOIN piece_operations po ON po.snapshot_step_id = spts.id AND po.sc_id = spts.sc_id AND po.status <> 'SUPERSEDED'
                  LEFT JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                 WHERE d.id = ?
                 GROUP BY d.id, d.sc_id, d.sc_product_id, d.snapshot_step_id, d.operation_id, d.operator_id,
                          d.priority_date, d.priority_rank, d.target_quantity, d.pm_note, d.status,
                          d.removal_reason, d.removed_by, d.removed_at, d.closed_reason, d.closed_at,
                          d.created_by, d.updated_by, d.version, d.created_at, d.updated_at,
                          d.is_released, d.released_by, d.released_at,
                          u.active, sh.sc_number, sh.status, p.name, sp.quantity,
                          spts.step_order, spts.node_type, op.code, op.name, op.kind, op.active, op.section_id, spm.status
                """,
                (rs, rowNum) -> {
                    DailyPriorityEntry entry = mapRow(rs);
                    ProductStepEligibility step = new ProductStepEligibility(
                            entry.scId(),
                            rs.getString("sc_number"),
                            rs.getString("sc_status"),
                            entry.scProductId(),
                            rs.getString("product_name"),
                            rs.getInt("product_quantity"),
                            entry.snapshotStepId(),
                            rs.getInt("step_order"),
                            rs.getString("node_type"),
                            entry.operationId(),
                            rs.getString("operation_code"),
                            rs.getString("operation_name"),
                            rs.getString("operation_kind"),
                            rs.getBoolean("operation_active"),
                            MasterDataQuerySupport.readUuid(rs, "section_id"),
                            rs.getLong("ready_piece_count"),
                            rs.getLong("started_piece_count"),
                            rs.getBoolean("material_issued"));
                    return new EntryReassignContext(
                            entry,
                            rs.getBoolean("current_assignee_active"),
                            step,
                            rs.getBoolean("other_active_operator_exists"));
                },
                entryId);
        return rows.stream().findFirst();
    }

    @Override
    public java.util.Map<UUID, ProductStepEligibility> findProductStepEligibilities(
            java.util.Collection<UUID> snapshotStepIds) {
        if (snapshotStepIds == null || snapshotStepIds.isEmpty()) {
            return java.util.Map.of();
        }
        List<UUID> ids = new ArrayList<>(snapshotStepIds);
        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        java.util.Map<UUID, ProductStepEligibility> result = new java.util.HashMap<>();
        requireJdbc().query(
                """
                SELECT sh.id AS sc_id,
                       sh.sc_number,
                       sh.status AS sc_status,
                       sp.id AS sc_product_id,
                       p.name AS product_name,
                       sp.quantity AS product_quantity,
                       spts.id AS snapshot_step_id,
                       spts.step_order,
                       spts.node_type,
                       op.id AS operation_id,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       op.kind AS operation_kind,
                       op.active AS operation_active,
                       op.section_id,
                       0::bigint AS ready_piece_count,
                       0::bigint AS started_piece_count,
                       TRUE AS material_issued
                  FROM sc_product_template_steps spts
                  JOIN sc_products sp ON sp.id = spts.sc_product_id AND sp.sc_id = spts.sc_id
                  JOIN sc_headers sh ON sh.id = sp.sc_id
                  JOIN products p ON p.id = sp.product_id
                  LEFT JOIN operations op ON op.id = spts.operation_id
                 WHERE spts.id IN (""" + placeholders + ")",
                rs -> {
                    UUID stepId = MasterDataQuerySupport.readUuid(rs, "snapshot_step_id");
                    result.put(stepId, new ProductStepEligibility(
                            MasterDataQuerySupport.readUuid(rs, "sc_id"),
                            rs.getString("sc_number"),
                            rs.getString("sc_status"),
                            MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                            rs.getString("product_name"),
                            rs.getInt("product_quantity"),
                            stepId,
                            rs.getInt("step_order"),
                            rs.getString("node_type"),
                            MasterDataQuerySupport.readUuid(rs, "operation_id"),
                            rs.getString("operation_code"),
                            rs.getString("operation_name"),
                            rs.getString("operation_kind"),
                            rs.getBoolean("operation_active"),
                            MasterDataQuerySupport.readUuid(rs, "section_id"),
                            0L,
                            0L,
                            true));
                },
                ids.toArray());
        return result;
    }

    @Override
    public java.util.Set<UUID> findOperatorSectionIds(UUID operatorId) {
        Objects.requireNonNull(operatorId, "operatorId must not be null");
        return new java.util.HashSet<>(requireJdbc().query(
                "SELECT section_id FROM user_sections WHERE user_id = ?",
                (rs, rn) -> MasterDataQuerySupport.readUuid(rs, "section_id"),
                operatorId));
    }

    @Override
    public java.util.Set<String> findConflictingActiveStepsForDates(
            java.util.Collection<LocalDate> dates,
            java.util.Collection<UUID> snapshotStepIds,
            UUID excludeOperatorId) {
        if (dates == null || dates.isEmpty() || snapshotStepIds == null || snapshotStepIds.isEmpty()) {
            return java.util.Set.of();
        }
        List<LocalDate> dateList = new ArrayList<>(dates);
        List<UUID> stepList = new ArrayList<>(snapshotStepIds);
        String datePh = String.join(",", java.util.Collections.nCopies(dateList.size(), "?"));
        String stepPh = String.join(",", java.util.Collections.nCopies(stepList.size(), "?"));
        List<Object> params = new ArrayList<>(dateList.size() + stepList.size() + 1);
        for (LocalDate d : dateList) {
            params.add(Date.valueOf(d));
        }
        for (UUID s : stepList) {
            params.add(s);
        }
        params.add(excludeOperatorId);
        java.util.Set<String> result = new java.util.HashSet<>();
        requireJdbc().query(
                "SELECT priority_date, snapshot_step_id FROM daily_priority_entries "
                        + "WHERE priority_date IN (" + datePh + ") "
                        + "AND snapshot_step_id IN (" + stepPh + ") "
                        + "AND operator_id <> ? AND status = 'ACTIVE'",
                rs -> {
                    result.add(rs.getDate("priority_date").toLocalDate() + ":"
                            + MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"));
                },
                params.toArray());
        return result;
    }

    @Override
    public Optional<OperatorEligibility> findOperatorEligibility(UUID operatorId, UUID sectionId) {
        Objects.requireNonNull(operatorId, "operatorId must not be null");
        Objects.requireNonNull(sectionId, "sectionId must not be null");
        List<OperatorEligibility> rows = requireJdbc().query(
                """
                SELECT u.id AS user_id,
                       u.name,
                       u.active,
                       EXISTS (
                           SELECT 1
                             FROM user_roles ur
                             JOIN roles r ON r.id = ur.role_id
                            WHERE ur.user_id = u.id
                              AND r.name = 'OPERATOR'
                       ) AS has_operator_role,
                       EXISTS (
                           SELECT 1
                             FROM user_sections us
                            WHERE us.user_id = u.id
                              AND us.section_id = ?
                       ) AS assigned_to_section
                  FROM users u
                 WHERE u.id = ?
                """,
                (rs, rowNum) -> new OperatorEligibility(
                        MasterDataQuerySupport.readUuid(rs, "user_id"),
                        rs.getString("name"),
                        rs.getBoolean("active"),
                        rs.getBoolean("has_operator_role"),
                        rs.getBoolean("assigned_to_section")),
                sectionId,
                operatorId);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<OperatorStatusSummary> findOperatorStatusSummary(UUID operatorId) {
        Objects.requireNonNull(operatorId, "operatorId must not be null");
        List<OperatorStatusSummary> rows = requireJdbc().query(
                """
                SELECT u.id AS user_id,
                       u.name,
                       u.active,
                       EXISTS (
                           SELECT 1
                             FROM user_roles ur
                             JOIN roles r ON r.id = ur.role_id
                            WHERE ur.user_id = u.id
                              AND r.name = 'OPERATOR'
                       ) AS has_operator_role
                  FROM users u
                 WHERE u.id = ?
                """,
                (rs, rowNum) -> new OperatorStatusSummary(
                        MasterDataQuerySupport.readUuid(rs, "user_id"),
                        rs.getString("name"),
                        rs.getBoolean("active"),
                        rs.getBoolean("has_operator_role")),
                operatorId);
        return rows.stream().findFirst();
    }

    @Override
    public List<DailyPriorityEntry> lockActiveByDateAndOperatorsOrdered(
            LocalDate priorityDate, UUID operatorA, UUID operatorB) {
        Objects.requireNonNull(priorityDate, "priorityDate must not be null");
        Objects.requireNonNull(operatorA, "operatorA must not be null");
        Objects.requireNonNull(operatorB, "operatorB must not be null");
        if (operatorA.equals(operatorB)) {
            return lockActiveByDateAndOperator(priorityDate, operatorA);
        }
        return requireJdbc().query(
                BASE_SELECT + """
                        WHERE priority_date = ?
                          AND operator_id IN (?, ?)
                          AND status = 'ACTIVE'
                          AND is_released = TRUE
                        ORDER BY operator_id ASC, priority_rank ASC, id ASC
                        FOR UPDATE
                        """,
                (rs, rowNum) -> mapRow(rs),
                Date.valueOf(priorityDate),
                operatorA,
                operatorB);
    }

    @Override
    public List<DailyPriorityEntry> lockActiveEntriesForOperatorAndDateRange(
            UUID operatorId, LocalDate fromDate, LocalDate toDate) {
        Objects.requireNonNull(operatorId, "operatorId must not be null");
        StringBuilder sql = new StringBuilder(BASE_SELECT + """
                WHERE operator_id = ?
                  AND status = 'ACTIVE'
                """);
        List<Object> params = new ArrayList<>();
        params.add(operatorId);
        if (fromDate != null) {
            sql.append(" AND priority_date >= ?");
            params.add(Date.valueOf(fromDate));
        }
        if (toDate != null) {
            sql.append(" AND priority_date <= ?");
            params.add(Date.valueOf(toDate));
        }
        sql.append(" ORDER BY priority_date ASC, priority_rank ASC, id ASC FOR UPDATE");
        return requireJdbc().query(sql.toString(), (rs, rowNum) -> mapRow(rs), params.toArray());
    }

    @Override
    public boolean existsOtherActiveOperatorForStep(
            LocalDate priorityDate, UUID scProductId, UUID snapshotStepId, UUID excludeOperatorId) {
        Objects.requireNonNull(priorityDate, "priorityDate must not be null");
        Objects.requireNonNull(scProductId, "scProductId must not be null");
        Objects.requireNonNull(snapshotStepId, "snapshotStepId must not be null");
        Objects.requireNonNull(excludeOperatorId, "excludeOperatorId must not be null");
        Boolean exists = requireJdbc().queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1
                      FROM daily_priority_entries
                     WHERE priority_date = ?
                       AND sc_product_id = ?
                       AND snapshot_step_id = ?
                       AND operator_id <> ?
                       AND status = 'ACTIVE'
                )
                """,
                Boolean.class,
                Date.valueOf(priorityDate),
                scProductId,
                snapshotStepId,
                excludeOperatorId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public boolean reassignEntry(
            UUID id, UUID newOperatorId, int newRank, long expectedVersion, UUID updatedBy, Instant updatedAt) {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(newOperatorId, "newOperatorId must not be null");
        Objects.requireNonNull(updatedBy, "updatedBy must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        DailyPriorityEntry.validateRank(newRank);
        int updated = requireJdbc().update(
                """
                UPDATE daily_priority_entries
                   SET operator_id = ?,
                       priority_rank = ?,
                       updated_by = ?,
                       updated_at = ?,
                       version = version + 1
                 WHERE id = ?
                   AND status = 'ACTIVE'
                   AND version = ?
                """,
                newOperatorId,
                newRank,
                updatedBy,
                Timestamp.from(updatedAt),
                id,
                expectedVersion);
        return updated == 1;
    }

    @Override
    public void batchReassignEntries(List<ReassignUpdate> updates, UUID updatedBy, Instant updatedAt) {
        if (updates == null || updates.isEmpty()) {
            return;
        }
        Timestamp ts = Timestamp.from(updatedAt);
        requireJdbc().batchUpdate(
                """
                UPDATE daily_priority_entries
                   SET operator_id = ?,
                       priority_rank = ?,
                       updated_by = ?,
                       updated_at = ?,
                       version = version + 1
                 WHERE id = ?
                   AND status = 'ACTIVE'
                   AND version = ?
                """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        ReassignUpdate u = updates.get(i);
                        DailyPriorityEntry.validateRank(u.newRank());
                        ps.setObject(1, u.newOperatorId());
                        ps.setInt(2, u.newRank());
                        ps.setObject(3, updatedBy);
                        ps.setTimestamp(4, ts);
                        ps.setObject(5, u.entryId());
                        ps.setLong(6, u.expectedVersion());
                    }

                    @Override
                    public int getBatchSize() {
                        return updates.size();
                    }
                });
    }

    @Override
    public List<CandidateRow> findCandidates(LocalDate priorityDate, UUID operatorId) {
        Objects.requireNonNull(priorityDate, "priorityDate must not be null");
        Objects.requireNonNull(operatorId, "operatorId must not be null");
        return requireJdbc().query(
                """
                SELECT sh.id AS sc_id,
                       sh.sc_number,
                       sp.id AS sc_product_id,
                       p.name AS product_name,
                       sp.quantity AS product_quantity,
                       spts.id AS snapshot_step_id,
                       spts.step_order,
                       op.id AS operation_id,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       op.kind AS operation_kind,
                       op.active AS operation_active,
                       op.section_id,
                       COALESCE(SUM(CASE
                           WHEN po.status = 'READY'
                            AND pc.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
                           THEN 1 ELSE 0 END), 0) AS ready_piece_count,
                       COALESCE(SUM(CASE
                           WHEN po.status NOT IN ('PENDING', 'READY', 'CANCELLED')
                           THEN 1 ELSE 0 END), 0) AS started_piece_count,
                       COALESCE(SUM(CASE
                           WHEN po.daily_priority_entry_id IS NULL
                            AND po.status IN ('READY', 'PENDING')
                           THEN 1 ELSE 0 END), 0) AS available_count,
                       COALESCE(spm.status = 'ISSUED', FALSE) AS material_issued,
                       EXISTS (
                           SELECT 1
                             FROM daily_priority_entries d
                            WHERE d.priority_date = ?
                              AND d.operator_id = ?
                              AND d.sc_product_id = sp.id
                              AND d.snapshot_step_id = spts.id
                              AND d.status = 'ACTIVE'
                       ) AS already_prioritized
                  FROM sc_product_template_steps spts
                  JOIN sc_products sp ON sp.id = spts.sc_product_id AND sp.sc_id = spts.sc_id
                  JOIN sc_headers sh ON sh.id = sp.sc_id
                  JOIN products p ON p.id = sp.product_id
                  JOIN operations op ON op.id = spts.operation_id
                  JOIN user_sections us ON us.section_id = op.section_id AND us.user_id = ?
                  LEFT JOIN sc_product_material spm ON spm.sc_product_id = sp.id AND spm.sc_id = sp.sc_id
                  LEFT JOIN piece_operations po ON po.snapshot_step_id = spts.id AND po.sc_id = spts.sc_id AND po.status <> 'SUPERSEDED'
                  LEFT JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                 WHERE sh.status = 'ACTIVE'
                   AND spts.node_type = 'OPERATION'
                   AND spts.scoped_piece_id IS NULL
                 GROUP BY sh.id, sh.sc_number, sp.id, p.name, sp.quantity,
                          spts.id, spts.step_order, op.id, op.code, op.name, op.kind, op.active, op.section_id,
                          spm.status
                 ORDER BY sh.created_at ASC, sp.id ASC, spts.step_order ASC
                """,
                (rs, rowNum) -> new CandidateRow(
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("product_name"),
                        rs.getInt("product_quantity"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        rs.getInt("step_order"),
                        MasterDataQuerySupport.readUuid(rs, "operation_id"),
                        rs.getString("operation_code"),
                        rs.getString("operation_name"),
                        rs.getString("operation_kind"),
                        rs.getBoolean("operation_active"),
                        MasterDataQuerySupport.readUuid(rs, "section_id"),
                        rs.getLong("ready_piece_count"),
                        rs.getLong("started_piece_count"),
                        rs.getLong("available_count"),
                        rs.getBoolean("material_issued"),
                        rs.getBoolean("already_prioritized")),
                Date.valueOf(priorityDate),
                operatorId,
                operatorId);
    }

    @Override
    public long countStartedPieceOperations(UUID scProductId, UUID snapshotStepId) {
        Objects.requireNonNull(scProductId, "scProductId must not be null");
        Objects.requireNonNull(snapshotStepId, "snapshotStepId must not be null");
        Long count = requireJdbc().queryForObject(
                """
                SELECT COUNT(*)
                  FROM piece_operations po
                  JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                 WHERE pc.sc_product_id = ?
                   AND po.snapshot_step_id = ?
                   AND pc.status NOT IN ('REJECTED', 'CANCELLED')
                   AND po.status NOT IN ('PENDING', 'READY', 'CANCELLED', 'SUPERSEDED')
                """,
                Long.class,
                scProductId,
                snapshotStepId);
        return count == null ? 0L : count;
    }

    @Override
    public void shiftActiveRanksFrom(
            LocalDate priorityDate,
            UUID operatorId,
            int fromRankInclusive,
            int offset,
            UUID updatedBy,
            Instant updatedAt) {
        Timestamp ts = Timestamp.from(updatedAt);
        // Two-step positive shift so uq_dpe_active_date_operator_rank is never violated mid-statement.
        requireJdbc().update(
                """
                UPDATE daily_priority_entries
                   SET priority_rank = priority_rank + ?,
                       updated_by = ?,
                       updated_at = ?
                 WHERE priority_date = ?
                   AND operator_id = ?
                   AND status = 'ACTIVE'
                   AND priority_rank >= ?
                """,
                offset,
                updatedBy,
                ts,
                Date.valueOf(priorityDate),
                operatorId,
                fromRankInclusive);

        requireJdbc().update(
                """
                UPDATE daily_priority_entries
                   SET priority_rank = priority_rank - ? + 1,
                       updated_by = ?,
                       updated_at = ?,
                       version = version + 1
                 WHERE priority_date = ?
                   AND operator_id = ?
                   AND status = 'ACTIVE'
                   AND priority_rank >= ?
                """,
                offset,
                updatedBy,
                ts,
                Date.valueOf(priorityDate),
                operatorId,
                fromRankInclusive + offset);
    }

    @Override
    public void rewriteActiveRanksTwoStep(
            LocalDate priorityDate,
            UUID operatorId,
            List<UUID> orderedEntryIds,
            int offset,
            UUID updatedBy,
            Instant updatedAt) {
        if (orderedEntryIds == null || orderedEntryIds.isEmpty()) {
            return;
        }
        Timestamp ts = Timestamp.from(updatedAt);
        // Step 1: move all ACTIVE ranks for (date, operator) into a disjoint positive range [rank + offset].
        requireJdbc().update(
                """
                UPDATE daily_priority_entries
                   SET priority_rank = priority_rank + ?,
                       updated_by = ?,
                       updated_at = ?
                 WHERE priority_date = ?
                   AND operator_id = ?
                   AND status = 'ACTIVE'
                """,
                offset,
                updatedBy,
                ts,
                Date.valueOf(priorityDate),
                operatorId);

        // Step 2: assign final 1..N ranks in the requested order and bump version.
        requireJdbc().batchUpdate(
                """
                UPDATE daily_priority_entries
                   SET priority_rank = ?,
                       updated_by = ?,
                       updated_at = ?,
                       version = version + 1
                 WHERE id = ?
                   AND status = 'ACTIVE'
                """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        ps.setInt(1, i + 1);
                        ps.setObject(2, updatedBy);
                        ps.setTimestamp(3, ts);
                        ps.setObject(4, orderedEntryIds.get(i));
                    }

                    @Override
                    public int getBatchSize() {
                        return orderedEntryIds.size();
                    }
                });
    }

    @Override
    public boolean updateRank(UUID id, int newRank, long expectedVersion, UUID updatedBy, Instant updatedAt) {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(updatedBy, "updatedBy must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        DailyPriorityEntry.validateRank(newRank);
        int updated = requireJdbc().update(
                """
                UPDATE daily_priority_entries
                   SET priority_rank = ?,
                       updated_by = ?,
                       updated_at = ?,
                       version = version + 1
                 WHERE id = ?
                   AND status = 'ACTIVE'
                   AND version = ?
                """,
                newRank,
                updatedBy,
                Timestamp.from(updatedAt),
                id,
                expectedVersion);
        return updated == 1;
    }

    @Override
    public boolean close(
            UUID id,
            DailyPriorityStatus targetStatus,
            String reason,
            UUID actorId,
            long expectedVersion,
            Instant closedAt) {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(targetStatus, "targetStatus must not be null");
        Objects.requireNonNull(actorId, "actorId must not be null");
        Objects.requireNonNull(closedAt, "closedAt must not be null");

        Timestamp ts = Timestamp.from(closedAt);
        int updated = switch (targetStatus) {
            case DONE -> requireJdbc().update(
                    """
                    UPDATE daily_priority_entries
                       SET status = 'DONE',
                           updated_by = ?,
                           updated_at = ?,
                           version = version + 1
                     WHERE id = ?
                       AND status = 'ACTIVE'
                       AND version = ?
                    """,
                    actorId, ts, id, expectedVersion);
            case REMOVED -> {
                DailyPriorityEntry.validateRemovalReason(reason);
                yield requireJdbc().update(
                        """
                        UPDATE daily_priority_entries
                           SET status = 'REMOVED',
                               removal_reason = ?,
                               removed_by = ?,
                               removed_at = ?,
                               updated_by = ?,
                               updated_at = ?,
                               version = version + 1
                         WHERE id = ?
                           AND status = 'ACTIVE'
                           AND version = ?
                        """,
                        reason.trim(), actorId, ts, actorId, ts, id, expectedVersion);
            }
            case AUTO_CLOSED -> {
                DailyPriorityEntry.validateClosedReason(reason);
                yield requireJdbc().update(
                        """
                        UPDATE daily_priority_entries
                           SET status = 'AUTO_CLOSED',
                               closed_reason = ?,
                               closed_at = ?,
                               updated_by = ?,
                               updated_at = ?,
                               version = version + 1
                         WHERE id = ?
                           AND status = 'ACTIVE'
                           AND version = ?
                        """,
                        reason.trim(), ts, actorId, ts, id, expectedVersion);
            }
            case ACTIVE -> throw new IllegalArgumentException("close() cannot transition to ACTIVE");
        };
        return updated == 1;
    }

    @Override
    public List<DailyPriorityEntry> autoCloseActiveBySizeCard(
            UUID scId, String closedReason, UUID actorId, Instant closedAt) {
        Objects.requireNonNull(scId, "scId must not be null");
        Objects.requireNonNull(actorId, "actorId must not be null");
        Objects.requireNonNull(closedAt, "closedAt must not be null");
        DailyPriorityEntry.validateClosedReason(closedReason);
        Timestamp ts = Timestamp.from(closedAt);
        return requireJdbc().query(
                """
                UPDATE daily_priority_entries
                   SET status = 'AUTO_CLOSED',
                       closed_reason = ?,
                       closed_at = ?,
                       updated_by = ?,
                       updated_at = ?,
                       version = version + 1
                 WHERE sc_id = ?
                   AND status = 'ACTIVE'
                RETURNING id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id,
                          priority_date, priority_rank, target_quantity, pm_note, status,
                          removal_reason, removed_by, removed_at, closed_reason, closed_at,
                          created_by, updated_by, version, created_at, updated_at,
                          is_released, released_by, released_at
                """,
                (rs, rowNum) -> mapRow(rs),
                closedReason.trim(), ts, actorId, ts, scId);
    }

    @Override
    public List<DailyPriorityEntry> autoCloseActiveByProductIds(
            List<UUID> scProductIds, String closedReason, UUID actorId, Instant closedAt) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return List.of();
        }
        Objects.requireNonNull(actorId, "actorId must not be null");
        Objects.requireNonNull(closedAt, "closedAt must not be null");
        DailyPriorityEntry.validateClosedReason(closedReason);
        Timestamp ts = Timestamp.from(closedAt);
        String placeholders = String.join(",", java.util.Collections.nCopies(scProductIds.size(), "?"));
        List<Object> params = new ArrayList<>(4 + scProductIds.size());
        params.add(closedReason.trim());
        params.add(ts);
        params.add(actorId);
        params.add(ts);
        params.addAll(scProductIds);
        return requireJdbc().query(
                """
                UPDATE daily_priority_entries
                   SET status = 'AUTO_CLOSED',
                       closed_reason = ?,
                       closed_at = ?,
                       updated_by = ?,
                       updated_at = ?,
                       version = version + 1
                 WHERE sc_product_id IN (""" + placeholders + """
                )
                   AND status = 'ACTIVE'
                RETURNING id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id,
                          priority_date, priority_rank, target_quantity, pm_note, status,
                          removal_reason, removed_by, removed_at, closed_reason, closed_at,
                          created_by, updated_by, version, created_at, updated_at,
                          is_released, released_by, released_at
                """,
                (rs, rowNum) -> mapRow(rs),
                params.toArray());
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbcTemplate;
    }

    private static DailyPriorityEntry mapRow(ResultSet rs) throws SQLException {
        Integer targetQty = rs.getObject("target_quantity", Integer.class);
        return new DailyPriorityEntry(
                MasterDataQuerySupport.readUuid(rs, "id"),
                MasterDataQuerySupport.readUuid(rs, "sc_id"),
                MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                MasterDataQuerySupport.readUuid(rs, "operation_id"),
                MasterDataQuerySupport.readUuid(rs, "operator_id"),
                rs.getDate("priority_date").toLocalDate(),
                rs.getInt("priority_rank"),
                targetQty,
                rs.getString("pm_note"),
                DailyPriorityStatus.valueOf(rs.getString("status")),
                rs.getString("removal_reason"),
                MasterDataQuerySupport.readUuid(rs, "removed_by"),
                toInstant(rs.getTimestamp("removed_at")),
                rs.getString("closed_reason"),
                toInstant(rs.getTimestamp("closed_at")),
                MasterDataQuerySupport.readUuid(rs, "created_by"),
                MasterDataQuerySupport.readUuid(rs, "updated_by"),
                rs.getLong("version"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")),
                rs.getBoolean("is_released"),
                MasterDataQuerySupport.readUuid(rs, "released_by"),
                toInstant(rs.getTimestamp("released_at")));
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static void setNullableString(PreparedStatement ps, int index, String value)
            throws SQLException {
        if (value != null) {
            ps.setString(index, value);
        } else {
            ps.setNull(index, Types.VARCHAR);
        }
    }

    private static void setNullableUuid(PreparedStatement ps, int index, UUID value)
            throws SQLException {
        if (value != null) {
            ps.setObject(index, value);
        } else {
            ps.setNull(index, Types.OTHER);
        }
    }

    private static void setNullableTimestamp(PreparedStatement ps, int index, Instant value)
            throws SQLException {
        if (value != null) {
            ps.setTimestamp(index, Timestamp.from(value));
        } else {
            ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        }
    }
}
