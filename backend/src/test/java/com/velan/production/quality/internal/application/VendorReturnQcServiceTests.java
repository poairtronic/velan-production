package com.velan.production.quality.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.velan.production.quality.api.VendorReturnQcPort;
import com.velan.production.quality.api.VendorReturnQcResult;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class VendorReturnQcServiceTests {

    private static final Instant OCCURRED_AT = Instant.parse("2026-12-09T09:15:00Z");

    private FakeVendorReturnRepo repo;
    private AuditService auditService;
    private VendorReturnQcPort port;

    private UUID scId;
    private UUID scProductId;
    private UUID stepId;
    private UUID actorId;

    @BeforeEach
    void setUp() {
        repo = new FakeVendorReturnRepo();
        auditService = mock(AuditService.class);
        port = new VendorReturnQcService(repo, auditService);

        scId = UUID.randomUUID();
        scProductId = UUID.randomUUID();
        stepId = UUID.randomUUID();
        actorId = UUID.randomUUID();
    }

    @Test
    void markReturnedSucceedsForReceivedAndPartialTrackers() {
        UUID poReceived = addRow("SC1/P1/001", "PENDING", "IN_PRODUCTION", "ACTIVE", "VENDOR",
                UUID.randomUUID(), "RECEIVED");
        UUID poPartial = addRow("SC1/P1/002", "PENDING", "IN_PRODUCTION_REWORK", "ACTIVE", "VENDOR",
                UUID.randomUUID(), "PARTIAL");

        VendorReturnQcResult res = port.markReturned(List.of(poReceived, poPartial), "rm", actorId, OCCURRED_AT);

        assertEquals(2, res.returnedCount());
        assertEquals("QC_PENDING", repo.rows.get(poReceived).status());
        assertEquals("QC_PENDING", repo.rows.get(poPartial).status());
        assertEquals(OCCURRED_AT, repo.submittedAts.get(poReceived));
        assertEquals(OCCURRED_AT, repo.submittedAts.get(poPartial));
        assertEquals(1L, repo.rows.get(poReceived).version());
        assertEquals(2, repo.events.size());
        assertEquals("VENDOR_RETURNED_FOR_QC", repo.events.getFirst().eventType());
        assertEquals("PENDING", repo.events.getFirst().fromStatus());
        assertEquals("QC_PENDING", repo.events.getFirst().toStatus());
        assertTrue(repo.events.getFirst().note().contains("source=RM"));

        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditService, times(1)).record(auditCaptor.capture(), eq(actorId), eq(null));
        assertEquals(AuditAction.STATUS_CHANGE, auditCaptor.getValue().action());
        assertEquals("VENDOR_PIECE_OPERATION", auditCaptor.getValue().entityType());
    }

    @Test
    void markReturnedRejectsNullTracker() {
        UUID poId = addRow("SC1/P1/001", "PENDING", "IN_PRODUCTION", "ACTIVE", "VENDOR", null, null);

        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> port.markReturned(List.of(poId), "RM", actorId, OCCURRED_AT));
        assertTrue(ex.getMessage().contains("vendor_dc_tracker_id"));
        assertEquals(0, repo.updateCalls);
        verifyNoInteractions(auditService);
    }

    @Test
    void markReturnedRejectsNotReceivedTracker() {
        UUID poId = addRow("SC1/P1/001", "PENDING", "IN_PRODUCTION", "ACTIVE", "VENDOR",
                UUID.randomUUID(), "NOT_RECEIVED");

        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> port.markReturned(List.of(poId), "RM", actorId, OCCURRED_AT));
        assertTrue(ex.getMessage().contains("NOT_RECEIVED"));
        assertEquals(0, repo.updateCalls);
        verifyNoInteractions(auditService);
    }

    @Test
    void markReturnedRejectsWrongKind() {
        UUID poInHouse = addRow("SC1/P1/001", "PENDING", "IN_PRODUCTION", "ACTIVE", "IN_HOUSE",
                UUID.randomUUID(), "RECEIVED");
        UUID poQc = addRow("SC1/P1/002", "PENDING", "IN_PRODUCTION", "ACTIVE", "QC",
                UUID.randomUUID(), "RECEIVED");

        BusinessRuleException ex1 = assertThrows(BusinessRuleException.class,
                () -> port.markReturned(List.of(poInHouse), "RM", actorId, OCCURRED_AT));
        assertTrue(ex1.getMessage().contains("IN_HOUSE"));

        BusinessRuleException ex2 = assertThrows(BusinessRuleException.class,
                () -> port.markReturned(List.of(poQc), "RM", actorId, OCCURRED_AT));
        assertTrue(ex2.getMessage().contains("QC"));
        assertEquals(0, repo.updateCalls);
    }

    @Test
    void markReturnedRejectsWrongState() {
        UUID trackerId = UUID.randomUUID();
        for (String badState : List.of("READY", "OPENED", "QC_PENDING", "QC_IN_PROGRESS", "PASSED", "FAILED")) {
            UUID poId = addRow("SC1/P1/001", badState, "IN_PRODUCTION", "ACTIVE", "VENDOR", trackerId, "RECEIVED");
            BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                    () -> port.markReturned(List.of(poId), "RM", actorId, OCCURRED_AT));
            assertTrue(ex.getMessage().contains(badState), "Expected " + badState + " in: " + ex.getMessage());
        }
        assertEquals(0, repo.updateCalls);
    }

    @Test
    void markReturnedValidatesInputsAndActivePieceAndSc() {
        UUID poOnHold = addRow("SC1/P1/001", "PENDING", "ON_HOLD_QC_FAILED", "ACTIVE", "VENDOR",
                UUID.randomUUID(), "RECEIVED");
        assertThrows(BusinessRuleException.class,
                () -> port.markReturned(List.of(poOnHold), "RM", actorId, OCCURRED_AT));

        UUID poCancelledSc = addRow("SC1/P1/002", "PENDING", "IN_PRODUCTION", "CANCELLED", "VENDOR",
                UUID.randomUUID(), "RECEIVED");
        assertThrows(BusinessRuleException.class,
                () -> port.markReturned(List.of(poCancelledSc), "RM", actorId, OCCURRED_AT));

        assertThrows(NotFoundException.class,
                () -> port.markReturned(List.of(UUID.randomUUID()), "RM", actorId, OCCURRED_AT));
        assertThrows(ValidationException.class,
                () -> port.markReturned(List.of(), "RM", actorId, OCCURRED_AT));
        assertThrows(ValidationException.class,
                () -> port.markReturned(List.of(poOnHold), "   ", actorId, OCCURRED_AT));
        assertThrows(ValidationException.class,
                () -> port.markReturned(List.of(poOnHold), "RM", null, OCCURRED_AT));
        assertThrows(ValidationException.class,
                () -> port.markReturned(List.of(poOnHold), "RM", actorId, null));
    }

    @Test
    void boundedSqlFor1And150Pieces() {
        UUID one = addRow("SC1/P1/001", "PENDING", "IN_PRODUCTION", "ACTIVE", "VENDOR",
                UUID.randomUUID(), "RECEIVED");
        repo.sqlCallCount.set(0);
        port.markReturned(List.of(one), "RM", actorId, OCCURRED_AT);
        assertEquals(3, repo.sqlCallCount.get());

        List<UUID> batch150 = new ArrayList<>(150);
        UUID trackerId = UUID.randomUUID();
        for (int i = 2; i <= 151; i++) {
            batch150.add(addRow("SC1/P1/" + String.format("%03d", i), "PENDING", "IN_PRODUCTION",
                    "ACTIVE", "VENDOR", trackerId, "PARTIAL"));
        }
        repo.sqlCallCount.set(0);
        VendorReturnQcResult res150 = port.markReturned(batch150, "RM", actorId, OCCURRED_AT);
        assertEquals(150, res150.returnedCount());
        assertEquals(3, repo.sqlCallCount.get());
        verify(auditService, times(2)).record(any(), eq(actorId), eq(null));
    }

    private UUID addRow(
            String serial,
            String status,
            String pieceStatus,
            String scStatus,
            String operationKind,
            UUID trackerId,
            String trackerStatus) {
        UUID id = UUID.randomUUID();
        repo.rows.put(id, new QcExecutionRepository.VendorReturnOperationRow(
                id, scId, UUID.randomUUID(), scProductId, stepId, 20, serial,
                status, pieceStatus, scStatus, operationKind, trackerId, trackerStatus, 0L));
        return id;
    }

    private static final class FakeVendorReturnRepo implements QcExecutionRepository {
        final Map<UUID, VendorReturnOperationRow> rows = new LinkedHashMap<>();
        final Map<UUID, Instant> submittedAts = new LinkedHashMap<>();
        final List<QcPieceEventInsert> events = new ArrayList<>();
        final AtomicInteger sqlCallCount = new AtomicInteger();
        int updateCalls = 0;

        @Override
        public List<VendorReturnOperationRow> lockVendorPieceOperationsForReturn(List<UUID> pieceOperationIds) {
            sqlCallCount.incrementAndGet();
            List<VendorReturnOperationRow> res = new ArrayList<>();
            for (UUID id : pieceOperationIds) {
                if (rows.containsKey(id)) {
                    res.add(rows.get(id));
                }
            }
            return res;
        }

        @Override
        public int markVendorPieceOperationsQcPending(List<UUID> pieceOperationIds, Instant submittedAt) {
            sqlCallCount.incrementAndGet();
            updateCalls++;
            int count = 0;
            for (UUID id : pieceOperationIds) {
                VendorReturnOperationRow r = rows.get(id);
                if (r != null && "PENDING".equals(r.status())) {
                    rows.put(id, new VendorReturnOperationRow(
                            r.id(), r.scId(), r.pieceId(), r.scProductId(), r.snapshotStepId(), r.stepOrder(),
                            r.serialNumber(), "QC_PENDING", r.pieceStatus(), r.scStatus(), r.operationKind(),
                            r.vendorDcTrackerId(), r.vendorDcStatus(), r.version() + 1));
                    submittedAts.put(id, submittedAt);
                    count++;
                }
            }
            return count;
        }

        @Override
        public void insertPieceEvents(List<QcPieceEventInsert> newEvents) {
            sqlCallCount.incrementAndGet();
            events.addAll(newEvents);
        }

        @Override public Optional<QcStepContextRow> findStepContext(UUID p, UUID s) { return Optional.empty(); }
        @Override public Optional<QcStepContextRow> lockStepContext(UUID p, UUID s) { return Optional.empty(); }
        @Override public List<QcPieceOperationRow> lockPieceOperationsForQcOpen(List<UUID> ids) { return List.of(); }
        @Override public int markPieceOperationsQcInProgress(List<UUID> ids, UUID a, Instant n) { return 0; }
        @Override public void upsertClaimedQcInspections(List<QcInspectionClaimUpsert> c) {}
        @Override public List<QcPieceOperationRow> findQcInProgressPieceOperations(UUID p, UUID s) { return List.of(); }
        @Override public List<QcPieceOperationRow> lockPieceOperationsForQcGrid(List<UUID> ids) { return List.of(); }
        @Override public List<QcPieceOperationRow> findPieceOperationsForQcGrid(List<UUID> ids) { return List.of(); }
        @Override public List<QcStepParameterSpecRow> findStepParameterSpecs(UUID s) { return List.of(); }
        @Override public List<OperatorSubmittedValueRow> findSubmittedOperatorValues(List<UUID> ids) { return List.of(); }
        @Override public List<MeasurementValueRow> findMeasurementValuesByPieceOperationIds(List<UUID> ids) { return List.of(); }
        @Override public void upsertDraftMeasurementValues(List<QcDraftValueUpsert> v, UUID a, Instant n) {}
        @Override public int bumpPieceOperationVersions(List<UUID> ids) { return 0; }
        @Override public int deleteBlankOptionalQcDrafts(List<UUID> ids) { return 0; }
        @Override public int markMeasurementValuesSubmitted(List<QcSubmittedValueUpdate> u, UUID a, Instant n) { return 0; }
        @Override public int markPieceOperationsQcDecided(List<QcPieceOperationDecisionUpdate> u, UUID a, Instant n) { return 0; }
        @Override public int markQcInspectionsDecided(List<QcInspectionDecisionUpdate> u, Instant n) { return 0; }
        @Override public List<QcPieceLockRow> lockPiecesByIdOrder(List<UUID> ids) { return List.of(); }
        @Override public List<NextOperationCandidateRow> findNextPendingOperationsForPieces(List<UUID> ids) { return List.of(); }
        @Override public int markPieceOperationsReady(List<UUID> ids) { return 0; }
        @Override public int updatePiecesStatus(List<QcPieceStatusUpdate> u, Instant n) { return 0; }
    }
}
