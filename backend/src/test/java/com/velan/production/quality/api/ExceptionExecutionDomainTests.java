package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExceptionExecutionDomainTests {

    @Test
    void returnCommandRequiresTargetSnapshotStepId() {
        UUID exId = UUID.randomUUID();
        assertThrows(
                IllegalArgumentException.class,
                () -> new ExceptionExecutionCommand(exId, ExecutionType.RETURN, null, null, null, 1L));
    }

    @Test
    void extraProcessCommandRequiresExtraOperationId() {
        UUID exId = UUID.randomUUID();
        assertThrows(
                IllegalArgumentException.class,
                () -> new ExceptionExecutionCommand(exId, ExecutionType.EXTRA_PROCESS, null, null, "deburing", 1L));
    }

    @Test
    void validCommandsAndResultConstructCleanly() {
        UUID exId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Instant now = Instant.now();

        ExceptionExecutionCommand retCmd = new ExceptionExecutionCommand(
                exId, ExecutionType.RETURN, stepId, null, null, 1L);
        assertEquals(ExecutionType.RETURN, retCmd.executionType());
        assertEquals(stepId, retCmd.targetSnapshotStepId());

        ExceptionExecutionResult result = new ExceptionExecutionResult(
                exId,
                pieceId,
                ExecutionType.EXTRA_PROCESS,
                QcExceptionStatus.EXECUTED,
                null,
                stepId,
                opId,
                actorId,
                now,
                2L);
        assertEquals(QcExceptionStatus.EXECUTED, result.status());
        assertEquals(2L, result.version());
    }
}
