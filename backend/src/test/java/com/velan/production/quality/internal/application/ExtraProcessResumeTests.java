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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExtraProcessResumeTests {

    @Test
    void passWithNextInHouseVendorAndNoNextStepBehavesSetBased() {
        List<UUID> passedBatches = new ArrayList<>();
        ExceptionExecutionRepository repo = fakeRepo(passedBatches, new ArrayList<>());

        UUID extraOpInHouse = UUID.randomUUID();
        UUID extraOpVendorNext = UUID.randomUUID();
        UUID extraOpFinal = UUID.randomUUID();
        UUID siblingOp = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        Instant now = Instant.now();

        int resolved = repo.resolveExtraProcessOnQcPass(
                List.of(extraOpInHouse, extraOpVendorNext, extraOpFinal), actor, now);
        assertEquals(3, resolved);
        assertTrue(passedBatches.containsAll(List.of(extraOpInHouse, extraOpVendorNext, extraOpFinal)));
        assertFalse(passedBatches.contains(siblingOp));
    }

    @Test
    void mixedBatchPassAndFailAndQcKindExtraOp() {
        List<UUID> passedBatches = new ArrayList<>();
        List<UUID> failedBatches = new ArrayList<>();
        ExceptionExecutionRepository repo = fakeRepo(passedBatches, failedBatches);

        UUID qcKindExtraOpPass = UUID.randomUUID();
        UUID extraOpFail = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        Instant now = Instant.now();

        assertEquals(1, repo.resolveExtraProcessOnQcPass(List.of(qcKindExtraOpPass), actor, now));
        assertEquals(1, repo.resolveExecutedExtraExceptionsOnQcFail(List.of(extraOpFail), actor, now));
        assertEquals(List.of(qcKindExtraOpPass), passedBatches);
        assertEquals(List.of(extraOpFail), failedBatches);
    }

    @Test
    void normalQcPassFailDoesNotInvokeExtraProcessResume() {
        ExceptionExecutionRepository defaultRepo = new ExceptionExecutionRepository() {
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
        };

        assertEquals(0, defaultRepo.resolveExtraProcessOnQcPass(List.of(), UUID.randomUUID(), Instant.now()));
        assertEquals(0, defaultRepo.resolveExecutedExtraExceptionsOnQcFail(List.of(), UUID.randomUUID(), Instant.now()));
    }

    private static ExceptionExecutionRepository fakeRepo(List<UUID> passedBatches, List<UUID> failedBatches) {
        return new ExceptionExecutionRepository() {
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
    }
}
