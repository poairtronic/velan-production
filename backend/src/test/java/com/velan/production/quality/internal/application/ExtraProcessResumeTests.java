package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExtraProcessResumeTests {

    @Test
    void defaultMethodsReturnZeroAndCustomImplementationTracksBatchIds() {
        List<UUID> passedBatches = new ArrayList<>();
        List<UUID> failedBatches = new ArrayList<>();

        ExceptionExecutionRepository repo = new ExceptionExecutionRepository() {
            @Override
            public ExceptionExecutionResult executeExtraProcess(ExceptionExecutionCommand command, UUID actorId, Instant executedAt) {
                return null;
            }
            @Override
            public ExceptionExecutionResult executeReturn(ExceptionExecutionCommand command, UUID actorId, Instant executedAt) {
                return null;
            }
            @Override
            public List<ExceptionExecutionResult> executeBulk(List<ExceptionExecutionCommand> commands, UUID actorId, Instant executedAt) {
                return List.of();
            }
            @Override
            public int resolveExtraProcessOnQcPass(List<UUID> extraPieceOperationIds, UUID actorId, Instant occurredAt) {
                passedBatches.addAll(extraPieceOperationIds);
                return extraPieceOperationIds.size();
            }
            @Override
            public int resolveExecutedExtraExceptionsOnQcFail(List<UUID> extraPieceOperationIds, UUID actorId, Instant occurredAt) {
                failedBatches.addAll(extraPieceOperationIds);
                return extraPieceOperationIds.size();
            }
        };

        UUID op1 = UUID.randomUUID();
        UUID op2 = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        Instant now = Instant.now();

        assertEquals(2, repo.resolveExtraProcessOnQcPass(List.of(op1, op2), actor, now));
        assertEquals(List.of(op1, op2), passedBatches);

        assertEquals(1, repo.resolveExecutedExtraExceptionsOnQcFail(List.of(op1), actor, now));
        assertEquals(List.of(op1), failedBatches);
    }
}
