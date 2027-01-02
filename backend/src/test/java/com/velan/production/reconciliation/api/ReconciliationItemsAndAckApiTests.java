package com.velan.production.reconciliation.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.reconciliation.api.ReconciliationController.AcknowledgeRequest;
import com.velan.production.reconciliation.internal.application.ReconciliationRepository;
import com.velan.production.reconciliation.internal.application.ReconciliationRepository.RunItemRow;
import com.velan.production.reconciliation.internal.application.ReconciliationRunService;
import com.velan.production.reconciliation.internal.domain.ReconciliationResolutionCategory;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReconciliationItemsAndAckApiTests {

    private final ReconciliationRunService runService = mock(ReconciliationRunService.class);
    private final ReconciliationRepository repository = mock(ReconciliationRepository.class);
    private final AuditService auditService = mock(AuditService.class);
    private final ReconciliationController controller =
            new ReconciliationController(runService, repository, auditService);
    private final AuthenticatedUser actor =
            new AuthenticatedUser(UUID.randomUUID(), "PM-001", List.of("PM"), false);

    @Test
    void listRunItemsDelegatesFiltersAndReturnsPagedRows() {
        UUID runId = UUID.randomUUID();
        RunItemRow row = new RunItemRow(
                UUID.randomUUID(),
                runId,
                "SC_QTY_MISMATCH",
                "HIGH",
                "a".repeat(64),
                "b".repeat(64),
                "SC-100",
                "Mismatch summary",
                "{}",
                true,
                "UNACKNOWLEDGED",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                Instant.now());
        when(repository.listRunItems(runId, "HIGH", "SC_QTY_MISMATCH", "UNACKNOWLEDGED", "SC-100", 0, 25))
                .thenReturn(new PageQuery.PageResult<>(List.of(row), 0, 25, 1L, 1));

        PageQuery.PageResult<RunItemRow> result = controller.listRunItems(
                runId, "HIGH", "SC_QTY_MISMATCH", "UNACKNOWLEDGED", "SC-100", 0, 25);

        assertEquals(1, result.items().size());
        assertEquals("HIGH", result.items().getFirst().severity());
        assertEquals("SC-100", result.items().getFirst().entityRef());
    }

    @Test
    void acknowledgeSavesCategoryNoteAndLinkedRef() {
        String fp = "f".repeat(64);
        when(repository.findLatestValueHashForFingerprint(fp)).thenReturn(Optional.of("v".repeat(64)));

        Map<String, Object> res = controller.acknowledge(
                fp,
                new AcknowledgeRequest(
                        "Verified variance against gate log and closed.",
                        ReconciliationResolutionCategory.ACCEPTED_VARIANCE,
                        "TICKET-402"),
                actor);

        assertEquals("ACKNOWLEDGED", res.get("status"));
        assertEquals("ACCEPTED_VARIANCE", res.get("resolutionCategory"));
        verify(repository).upsertAcknowledgement(
                eq(fp),
                eq("v".repeat(64)),
                eq("ACCEPTED_VARIANCE"),
                eq("Verified variance against gate log and closed."),
                eq("TICKET-402"),
                eq(actor.userId()),
                any(Instant.class));
        verify(auditService).record(any(), eq(actor.userId()), eq("PM"));
    }

    @Test
    void acknowledgeRejectsShortNote() {
        assertThrows(
                ValidationException.class,
                () -> controller.acknowledge("abc", new AcknowledgeRequest("too short"), actor));
    }

    @Test
    void acknowledgeRejectsTooLongLinkedRef() {
        assertThrows(
                ValidationException.class,
                () -> controller.acknowledge(
                        "abc",
                        new AcknowledgeRequest(
                                "Valid note exceeding ten characters",
                                ReconciliationResolutionCategory.FIXED_AT_SOURCE,
                                "R".repeat(101)),
                        actor));
    }

    @Test
    void acknowledgeThrowsNotFoundWhenFingerprintMissing() {
        when(repository.findLatestValueHashForFingerprint("missing")).thenReturn(Optional.empty());
        assertThrows(
                NotFoundException.class,
                () -> controller.acknowledge(
                        "missing",
                        new AcknowledgeRequest("Valid note exceeding ten characters"),
                        actor));
    }
}
