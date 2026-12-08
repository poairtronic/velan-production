package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.domain.DailyPriorityEntry;
import com.velan.production.execution.internal.domain.DailyPriorityStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Persistence contract for PM daily priority entries ({@code daily_priority_entries}).
 */
public interface DailyPriorityRepository {

    DailyPriorityEntry create(DailyPriorityEntry entry);

    List<DailyPriorityEntry> findByDateAndOperator(LocalDate priorityDate, UUID operatorId);

    boolean updateRank(UUID id, int newRank, long expectedVersion, UUID updatedBy, Instant updatedAt);

    boolean close(
            UUID id,
            DailyPriorityStatus targetStatus,
            String reason,
            UUID actorId,
            long expectedVersion,
            Instant closedAt);
}
