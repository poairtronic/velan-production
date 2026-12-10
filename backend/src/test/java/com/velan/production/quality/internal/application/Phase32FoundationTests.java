package com.velan.production.quality.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ReleaseReplacementCommand;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class Phase32FoundationTests {

    private static final AuthenticatedUser ACTOR = new AuthenticatedUser(
            UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"),
            "pm@velan.test",
            List.of("PM"),
            false);

    @Test
    void zeroIdsRejected() {
        assertThrows(ValidationException.class, () -> new ReleaseReplacementCommand(null, null));
        assertThrows(ValidationException.class, () -> new ReleaseReplacementCommand(List.of(), null));
    }

    @Test
    void over150IdsRejected() {
        List<UUID> tooMany = IntStream.range(0, 151).mapToObj(i -> UUID.randomUUID()).toList();
        assertThrows(ValidationException.class, () -> new ReleaseReplacementCommand(tooMany, null));
    }

    @Test
    void duplicateIdsRejected() {
        UUID dup = UUID.randomUUID();
        assertThrows(ValidationException.class, () -> new ReleaseReplacementCommand(List.of(dup, dup), null));
    }

    @Test
    void noteTooLongRejectedAndBlankNormalized() {
        String longNote = "x".repeat(501);
        assertThrows(ValidationException.class, () -> new ReleaseReplacementCommand(List.of(UUID.randomUUID()), longNote));

        ReleaseReplacementCommand blankNote = new ReleaseReplacementCommand(List.of(UUID.randomUUID()), "   ");
        assertNull(blankNote.note());

        List<UUID> exactly150 = IntStream.range(0, 150).mapToObj(i -> UUID.randomUUID()).toList();
        ReleaseReplacementCommand valid = new ReleaseReplacementCommand(exactly150, "  Urgent customer order  ");
        assertEquals(150, valid.pieceIds().size());
        assertEquals("Urgent customer order", valid.note());
    }

    @Test
    void dispatcherRoutesContinueToContinueServiceStubWithoutTouchingOtherTypes() {
        ExtraProcessExecutionService extra = mock(ExtraProcessExecutionService.class);
        ReturnExecutionService ret = mock(ReturnExecutionService.class);
        RejectAndRestartExecutionService reject = mock(RejectAndRestartExecutionService.class);
        ContinueExecutionService cont = new ContinueExecutionService();
        ExceptionExecutionRepository repo = mock(ExceptionExecutionRepository.class);
        PermissionService perms = mock(PermissionService.class);

        ExceptionExecutionDispatcherService dispatcher = new ExceptionExecutionDispatcherService(
                extra, ret, reject, cont, repo, perms);

        ExceptionExecutionCommand continueCmd = new ExceptionExecutionCommand(
                UUID.randomUUID(), ExecutionType.CONTINUE, null, null, null, 1L);

        assertThrows(UnsupportedOperationException.class,
                () -> dispatcher.execute(continueCmd, "k-cont-1", ACTOR));
        assertThrows(UnsupportedOperationException.class,
                () -> dispatcher.executeBulk(List.of(continueCmd), "k-cont-bulk", ACTOR));

        ExceptionExecutionCommand extraCmd = new ExceptionExecutionCommand(
                UUID.randomUUID(), ExecutionType.EXTRA_PROCESS, null, UUID.randomUUID(), null, 1L);
        dispatcher.execute(extraCmd, "k-extra", ACTOR);
        verify(extra).execute(extraCmd, "k-extra", ACTOR);

        ExceptionExecutionCommand rejectCmd = new ExceptionExecutionCommand(
                UUID.randomUUID(), ExecutionType.REJECT_AND_RESTART, null, null, null, 1L);
        dispatcher.execute(rejectCmd, "k-rej", ACTOR);
        verify(reject).execute(rejectCmd, "k-rej", ACTOR);
    }
}
