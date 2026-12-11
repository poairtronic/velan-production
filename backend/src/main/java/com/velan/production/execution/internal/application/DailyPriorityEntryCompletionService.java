package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.execution.internal.domain.OperatorExecutionRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Marks daily_priority_entries DONE only when every piece operation of
 * (sc_product_id, snapshot_step_id) has reached PASSED, CONCESSION_ACCEPTED, or BYPASSED (Q25-9 A).
 * Called by the future QC phase, never by operator submit.
 */
@Service
public class DailyPriorityEntryCompletionService implements DailyPriorityEntryCompletionPort {

    private final OperatorExecutionRepository repository;

    public DailyPriorityEntryCompletionService(OperatorExecutionRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Override
    @Transactional
    public int markDoneIfCompleted(UUID scProductId, UUID snapshotStepId, UUID actorId, Instant now) {
        if (scProductId == null || snapshotStepId == null) {
            return 0;
        }
        if (!repository.areAllPieceOperationsQcCompleted(scProductId, snapshotStepId)) {
            return 0;
        }
        return repository.markDailyPriorityEntriesDone(scProductId, snapshotStepId, actorId, now);
    }

    @Override
    @Transactional
    public int markDoneIfCompletedBatch(Collection<ProductStepKey> pairs, UUID actorId, Instant now) {
        if (pairs == null || pairs.isEmpty()) {
            return 0;
        }
        return repository.markDailyPriorityEntriesDoneBatch(pairs, actorId, now);
    }
}
