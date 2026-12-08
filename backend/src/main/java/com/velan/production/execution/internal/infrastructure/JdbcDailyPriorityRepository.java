package com.velan.production.execution.internal.infrastructure;

import com.velan.production.execution.internal.application.DailyPriorityRepository;
import com.velan.production.execution.internal.domain.DailyPriorityEntry;
import com.velan.production.execution.internal.domain.DailyPriorityStatus;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcDailyPriorityRepository implements DailyPriorityRepository {

    private static final String BASE_SELECT = """
            SELECT id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id,
                   priority_date, priority_rank, target_quantity, pm_note, status,
                   removal_reason, removed_by, removed_at, closed_reason, closed_at,
                   created_by, updated_by, version, created_at, updated_at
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
                    created_by, updated_by, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
                    if (entry.pmNote() != null) {
                        ps.setString(10, entry.pmNote());
                    } else {
                        ps.setNull(10, Types.VARCHAR);
                    }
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
                });
        return entry;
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
                toInstant(rs.getTimestamp("updated_at")));
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static void setNullableString(java.sql.PreparedStatement ps, int index, String value)
            throws SQLException {
        if (value != null) {
            ps.setString(index, value);
        } else {
            ps.setNull(index, Types.VARCHAR);
        }
    }

    private static void setNullableUuid(java.sql.PreparedStatement ps, int index, UUID value)
            throws SQLException {
        if (value != null) {
            ps.setObject(index, value);
        } else {
            ps.setNull(index, Types.OTHER);
        }
    }

    private static void setNullableTimestamp(java.sql.PreparedStatement ps, int index, Instant value)
            throws SQLException {
        if (value != null) {
            ps.setTimestamp(index, Timestamp.from(value));
        } else {
            ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        }
    }
}
