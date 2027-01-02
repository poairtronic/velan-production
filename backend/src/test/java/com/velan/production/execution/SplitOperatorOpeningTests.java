package com.velan.production.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.execution.api.OpenPieceOperationsRequest;
import com.velan.production.execution.api.OpenPieceOperationsResponse;
import com.velan.production.execution.internal.application.OperatorExecutionService;
import com.velan.production.execution.internal.domain.OperatorExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SplitOperatorOpeningTests {

    private static final Instant NOW = Instant.parse("2027-01-02T07:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static final UUID SC_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID SC_PRODUCT_ID = UUID.fromString("10000000-0000-0000-0000-000000000002");
    private static final UUID STEP_ID = UUID.fromString("10000000-0000-0000-0000-000000000003");
    private static final UUID OP_MASTER_ID = UUID.fromString("10000000-0000-0000-0000-000000000004");
    private static final UUID MACHINE_ID = UUID.fromString("10000000-0000-0000-0000-000000000006");
    private static final UUID OP1_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID OP1_ENTRY_ID = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID PO1_ID = UUID.fromString("40000000-0000-0000-0000-000000000001");
    private static final UUID PO2_ID = UUID.fromString("40000000-0000-0000-0000-000000000002");
    private static final UUID P1_ID = UUID.fromString("50000000-0000-0000-0000-000000000001");
    private static final UUID P2_ID = UUID.fromString("50000000-0000-0000-0000-000000000002");

    private OperatorExecutionRepository.DailyPriorityEntryLockRow releasedEntry(
            UUID entryId, UUID operatorId, int targetQty) {
        return new OperatorExecutionRepository.DailyPriorityEntryLockRow(
                entryId, SC_ID, SC_PRODUCT_ID, STEP_ID, OP_MASTER_ID, operatorId,
                "ACTIVE", targetQty, "ACTIVE", "ISSUED", "IN_HOUSE", MACHINE_ID);
    }

    private OperatorExecutionRepository.PieceOperationExecutionRow readyRow(
            UUID poId, UUID pieceId, String serial) {
        return new OperatorExecutionRepository.PieceOperationExecutionRow(
                poId, SC_ID, pieceId, SC_PRODUCT_ID, STEP_ID,
                serial, "READY", "IN_PRODUCTION", MACHINE_ID, null, null, 0L);
    }

    @Test
    void secondOperatorCanOpenOwnTwoPiecesWhenFirstOperatorAlreadyStartedTwoOnSameStep() {
        OperatorExecutionRepository repo = mock(OperatorExecutionRepository.class);
        AuditService audit = mock(AuditService.class);
        OperatorExecutionService service = new OperatorExecutionService(
                repo, null, audit, JsonMapper.builder().build(), CLOCK);

        AuthenticatedUser op1 = new AuthenticatedUser(OP1_ID, "op1", List.of("OPERATOR"), false);
        when(repo.lockDailyPriorityEntry(OP1_ENTRY_ID))
                .thenReturn(Optional.of(releasedEntry(OP1_ENTRY_ID, OP1_ID, 2)));
        when(repo.lockPieceOperationsForStart(List.of(PO1_ID, PO2_ID)))
                .thenReturn(List.of(
                        readyRow(PO1_ID, P1_ID, "SC-450-001"),
                        readyRow(PO2_ID, P2_ID, "SC-450-002")));

        // Another operator already started/completed 2 pieces on this same step,
        // but THIS entry (OP1_ENTRY_ID) has 0 started/completed.
        when(repo.countStartedOrCompletedForStep(SC_PRODUCT_ID, STEP_ID)).thenReturn(2L);
        when(repo.countStartedOrCompletedForEntry(OP1_ENTRY_ID)).thenReturn(0L);
        when(repo.markPieceOperationsOpened(anyList(), any(), any(), any())).thenReturn(2);

        OpenPieceOperationsResponse resp = service.open(
                new OpenPieceOperationsRequest(OP1_ENTRY_ID, List.of(PO1_ID, PO2_ID)),
                "idem-split-op1-ok",
                op1);

        assertEquals(2, resp.openedCount());
        verify(repo).countStartedOrCompletedForEntry(OP1_ENTRY_ID);
        verify(repo, never()).countStartedOrCompletedForStep(SC_PRODUCT_ID, STEP_ID);
    }

    @Test
    void operatorStillBlockedWhenOwnEntryWouldExceedTargetQuantity() {
        OperatorExecutionRepository repo = mock(OperatorExecutionRepository.class);
        AuditService audit = mock(AuditService.class);
        OperatorExecutionService service = new OperatorExecutionService(
                repo, null, audit, JsonMapper.builder().build(), CLOCK);

        AuthenticatedUser op1 = new AuthenticatedUser(OP1_ID, "op1", List.of("OPERATOR"), false);
        when(repo.lockDailyPriorityEntry(OP1_ENTRY_ID))
                .thenReturn(Optional.of(releasedEntry(OP1_ENTRY_ID, OP1_ID, 2)));
        when(repo.lockPieceOperationsForStart(List.of(PO1_ID, PO2_ID)))
                .thenReturn(List.of(
                        readyRow(PO1_ID, P1_ID, "SC-450-001"),
                        readyRow(PO2_ID, P2_ID, "SC-450-002")));
        when(repo.countStartedOrCompletedForEntry(OP1_ENTRY_ID)).thenReturn(1L);

        assertThrows(
                BusinessRuleException.class,
                () -> service.open(
                        new OpenPieceOperationsRequest(OP1_ENTRY_ID, List.of(PO1_ID, PO2_ID)),
                        "idem-split-op1-exceed",
                        op1));
    }
}
