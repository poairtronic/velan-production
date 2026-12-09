package com.velan.production.quality.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.velan.production.quality.api.ReleaseQcPieceOperationsRequest;
import com.velan.production.quality.api.ReleaseQcPieceOperationsResponse;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcInspectionDecision;
import com.velan.production.quality.internal.domain.QcValueStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.security.SectionScopeResolver;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;

class QcClaimReleaseServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-09T09:30:00Z");

    private FakeReleaseRepo repo;
    private FakePermissionRepository permRepo;
    private PermissionService permissionService;
    private InMemoryIdempotencyService idempotency;
    private AuditService auditService;
    private QcClaimReleaseService service;

    private UUID qc1Id;
    private UUID qc2Id;
    private UUID pmId;
    private AuthenticatedUser qc1;
    private AuthenticatedUser qc2;
    private AuthenticatedUser pm;

    private UUID sec1Id;
    private UUID scId;
    private UUID scProductId;
    private UUID stepId;
    private UUID operationId;

    @BeforeEach
    void setUp() {
        repo = new FakeReleaseRepo();
        permRepo = new FakePermissionRepository();
        permissionService = mock(PermissionService.class);
        idempotency = new InMemoryIdempotencyService();
        auditService = mock(AuditService.class);
        SectionScopeResolver scopeResolver = new SectionScopeResolver(permRepo);

        service = new QcClaimReleaseService(
                repo, scopeResolver, permissionService, idempotency, auditService,
                JsonMapper.builder().build(), Clock.fixed(NOW, ZoneOffset.UTC));

        qc1Id = UUID.randomUUID();
        qc2Id = UUID.randomUUID();
        pmId = UUID.randomUUID();
        qc1 = new AuthenticatedUser(qc1Id, "qc1", List.of("QC"), false);
        qc2 = new AuthenticatedUser(qc2Id, "qc2", List.of("QC"), false);
        pm = new AuthenticatedUser(pmId, "pm1", List.of("PM"), false);

        sec1Id = UUID.randomUUID();
        permRepo.userSections.put(qc1Id, Set.of(sec1Id));
        permRepo.userSections.put(qc2Id, Set.of(sec1Id));
        when(permissionService.hasPermission(pmId, "PLANNING_MANAGE")).thenReturn(true);
        when(permissionService.hasPermission(qc2Id, "PLANNING_MANAGE")).thenReturn(false);

        scId = UUID.randomUUID();
        scProductId = UUID.randomUUID();
        stepId = UUID.randomUUID();
        operationId = UUID.randomUUID();

        repo.stepContext = new QcExecutionRepository.QcStepContextRow(
                scId, scProductId, stepId, operationId, sec1Id, "IN_HOUSE", "ACTIVE");
    }

    @Test
    void selfReleaseClearsStartedFieldsDeletesDraftsResetsInspectionAndRestoresEachStatus() {
        // 1. IN_HOUSE -> QC_PENDING
        UUID poInHouse = addClaimedOp("SC1/P1/001", qc1Id, null);
        addDraftValue(poInHouse);
        ReleaseQcPieceOperationsResponse resInHouse = service.release(
                new ReleaseQcPieceOperationsRequest(scProductId, stepId, List.of(poInHouse),
                        "Shift handover to evening QC team"),
                "rel-inhouse", qc1);
        assertEquals("QC_PENDING", resInHouse.items().getFirst().status());
        assertEquals("QC_PENDING", repo.rows.get(poInHouse).status());
        assertNull(repo.rows.get(poInHouse).qcStartedBy());
        assertNull(repo.rows.get(poInHouse).qcStartedAt());
        assertEquals(1L, repo.rows.get(poInHouse).version());
        assertEquals(QcInspectionDecision.SCHEDULED, repo.inspections.get(poInHouse));
        assertTrue(repo.drafts.getOrDefault(poInHouse, List.of()).isEmpty());
        assertEquals("QC_CLAIM_RELEASED", repo.events.getLast().eventType());
        assertEquals("QC_IN_PROGRESS", repo.events.getLast().fromStatus());
        assertEquals("QC_PENDING", repo.events.getLast().toStatus());

        // 2. QC-kind -> READY
        repo.stepContext = new QcExecutionRepository.QcStepContextRow(
                scId, scProductId, stepId, operationId, sec1Id, "QC", "ACTIVE");
        UUID poQc = addClaimedOp("SC1/P1/002", qc1Id, null);
        ReleaseQcPieceOperationsResponse resQc = service.release(
                new ReleaseQcPieceOperationsRequest(scProductId, stepId, List.of(poQc),
                        "Gauge recalibration needed now"),
                "rel-qc", qc1);
        assertEquals("READY", resQc.items().getFirst().status());
        assertEquals("READY", repo.rows.get(poQc).status());

        // 3. RM-route VENDOR (tracker != null) -> QC_PENDING
        // 4. MANUAL-route VENDOR (tracker == null) -> PENDING
        repo.stepContext = new QcExecutionRepository.QcStepContextRow(
                scId, scProductId, stepId, operationId, sec1Id, "VENDOR", "ACTIVE");
        UUID poVendorRm = addClaimedOp("SC1/P1/003", qc1Id, UUID.randomUUID());
        UUID poVendorManual = addClaimedOp("SC1/P1/004", qc1Id, null);
        ReleaseQcPieceOperationsResponse resVendor = service.release(
                new ReleaseQcPieceOperationsRequest(scProductId, stepId, List.of(poVendorRm, poVendorManual),
                        "Reassigning vendor inspection batch"),
                "rel-vendor", qc1);
        assertEquals("QC_PENDING", resVendor.items().get(0).status());
        assertEquals("PENDING", resVendor.items().get(1).status());
        assertEquals("QC_PENDING", repo.rows.get(poVendorRm).status());
        assertEquals("PENDING", repo.rows.get(poVendorManual).status());
    }

    @Test
    void supervisorWithPlanningManageCanReleaseAnotherUsersClaim() {
        UUID poId = addClaimedOp("SC1/P1/001", qc1Id, null);
        addDraftValue(poId);

        ReleaseQcPieceOperationsResponse resp = service.release(
                new ReleaseQcPieceOperationsRequest(scProductId, stepId, List.of(poId),
                        "Inspector deactivated mid-shift"),
                "rel-sup", pm);

        assertEquals(1, resp.releasedCount());
        assertEquals("QC_PENDING", repo.rows.get(poId).status());
        assertEquals(qc1Id, resp.items().getFirst().releasedFromUserId());
        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditService).record(auditCaptor.capture(), eq(pmId), eq("PM"));
        assertEquals(AuditAction.STATUS_CHANGE, auditCaptor.getValue().action());
        assertEquals("Inspector deactivated mid-shift", auditCaptor.getValue().reason());
    }

    @Test
    void wrongUserWithoutPlanningManageIsRejectedWith403() {
        UUID poId = addClaimedOp("SC1/P1/001", qc1Id, null);

        assertThrows(AccessDeniedException.class, () -> service.release(
                new ReleaseQcPieceOperationsRequest(scProductId, stepId, List.of(poId),
                        "Trying to steal another user's claim"),
                "rel-wrong-user", qc2));

        assertEquals("QC_IN_PROGRESS", repo.rows.get(poId).status());
        assertEquals(qc1Id, repo.rows.get(poId).qcStartedBy());
        verifyNoInteractions(auditService);
    }

    @Test
    void shortOrBlankReasonIsRejected() {
        UUID poId = addClaimedOp("SC1/P1/001", qc1Id, null);

        assertThrows(ValidationException.class, () -> service.release(
                new ReleaseQcPieceOperationsRequest(scProductId, stepId, List.of(poId), "   "),
                "rel-blank", qc1));
        assertThrows(ValidationException.class, () -> service.release(
                new ReleaseQcPieceOperationsRequest(scProductId, stepId, List.of(poId), "1234567890"),
                "rel-10", qc1));
        assertEquals("QC_IN_PROGRESS", repo.rows.get(poId).status());
    }

    @Test
    void idempotencyAndStateGuardsWork() {
        UUID poId = addClaimedOp("SC1/P1/001", qc1Id, null);
        ReleaseQcPieceOperationsRequest req = new ReleaseQcPieceOperationsRequest(
                scProductId, stepId, List.of(poId), "Shift change release reason");

        assertThrows(ValidationException.class, () -> service.release(req, " ", qc1));

        ReleaseQcPieceOperationsResponse first = service.release(req, "rel-idem-1", qc1);
        ReleaseQcPieceOperationsResponse replay = service.release(req, "rel-idem-1", qc1);
        assertEquals(first, replay);
        verify(auditService, times(1)).record(any(), eq(qc1Id), eq("QC"));

        UUID po2 = addClaimedOp("SC1/P1/002", qc1Id, null);
        ConflictException ex = assertThrows(ConflictException.class, () -> service.release(
                new ReleaseQcPieceOperationsRequest(scProductId, stepId, List.of(po2), "Shift change release reason"),
                "rel-idem-1", qc1));
        assertEquals(ErrorCode.ERR_IDEMPOTENCY, ex.getErrorCode());

        UUID poPending = addOpWithStatus("SC1/P1/003", "QC_PENDING", null, null);
        assertThrows(BusinessRuleException.class, () -> service.release(
                new ReleaseQcPieceOperationsRequest(scProductId, stepId, List.of(poPending),
                        "Cannot release un-claimed operation"),
                "rel-not-in-prog", qc1));
    }

    @Test
    void boundedSqlAtMost6Plus1AuditFor1And150Pieces() {
        UUID po1 = addClaimedOp("SC1/P1/001", qc1Id, null);
        repo.sqlCallCount.set(0);
        service.release(new ReleaseQcPieceOperationsRequest(
                scProductId, stepId, List.of(po1), "Bounded SQL check single piece"), "rel-sql-1", qc1);
        assertEquals(6, repo.sqlCallCount.get());

        List<UUID> ids150 = new ArrayList<>(150);
        for (int i = 2; i <= 151; i++) {
            ids150.add(addClaimedOp("SC1/P1/" + String.format("%03d", i), qc1Id, null));
        }
        repo.sqlCallCount.set(0);
        ReleaseQcPieceOperationsResponse resp150 = service.release(new ReleaseQcPieceOperationsRequest(
                scProductId, stepId, ids150, "Bounded SQL check 150 pieces"), "rel-sql-150", qc1);
        assertEquals(150, resp150.releasedCount());
        assertEquals(6, repo.sqlCallCount.get());
        verify(auditService, times(2)).record(any(), eq(qc1Id), eq("QC"));
    }

    private UUID addClaimedOp(String serial, UUID startedBy, UUID trackerId) {
        return addOpWithStatus(serial, "QC_IN_PROGRESS", startedBy, trackerId);
    }

    private UUID addOpWithStatus(String serial, String status, UUID startedBy, UUID trackerId) {
        UUID id = UUID.randomUUID();
        repo.rows.put(id, new QcExecutionRepository.QcPieceOperationRow(
                id, scId, UUID.randomUUID(), scProductId, stepId, 10, serial,
                status, "IN_PRODUCTION", startedBy, "QC1", startedBy != null ? NOW.minusSeconds(60) : null,
                null, null, 0L, UUID.randomUUID(), trackerId,
                trackerId != null ? "RECEIVED" : null, "PASSED", Set.of()));
        if ("QC_IN_PROGRESS".equals(status)) {
            repo.inspections.put(id, QcInspectionDecision.CLAIMED_IN_PROGRESS);
        }
        return id;
    }

    private void addDraftValue(UUID poId) {
        repo.drafts.computeIfAbsent(poId, k -> new ArrayList<>())
                .add(new QcExecutionRepository.MeasurementValueRow(
                        UUID.randomUUID(), UUID.randomUUID(), poId, UUID.randomUUID(),
                        QcValueStatus.DRAFT, new BigDecimal("10.0"), null, null, null, null, null,
                        "PASS", NOW, qc1Id, null, null));
    }

    private static final class FakePermissionRepository implements PermissionRepository {
        final Map<UUID, Set<UUID>> userSections = new HashMap<>();

        @Override public boolean isUserActive(UUID userId) { return true; }
        @Override public Set<String> findRolePermissions(UUID userId) { return Set.of("QC_MEASUREMENTS_WRITE"); }
        @Override public Map<String, String> findUserOverrides(UUID userId) { return Map.of(); }
        @Override public Set<UUID> findUserSections(UUID userId) {
            return userSections.getOrDefault(userId, Set.of());
        }
    }

    private static final class FakeReleaseRepo implements QcExecutionRepository {
        QcStepContextRow stepContext;
        final Map<UUID, QcPieceOperationRow> rows = new LinkedHashMap<>();
        final Map<UUID, QcInspectionDecision> inspections = new LinkedHashMap<>();
        final Map<UUID, List<MeasurementValueRow>> drafts = new LinkedHashMap<>();
        final List<QcPieceEventInsert> events = new ArrayList<>();
        final AtomicInteger sqlCallCount = new AtomicInteger();

        @Override
        public Optional<QcStepContextRow> lockStepContext(UUID scProductId, UUID snapshotStepId) {
            sqlCallCount.incrementAndGet();
            return Optional.ofNullable(stepContext);
        }

        @Override
        public List<QcPieceOperationRow> lockPieceOperationsForQcOpen(List<UUID> pieceOperationIds) {
            sqlCallCount.incrementAndGet();
            List<QcPieceOperationRow> res = new ArrayList<>();
            for (UUID id : pieceOperationIds) {
                if (rows.containsKey(id)) {
                    res.add(rows.get(id));
                }
            }
            return res;
        }

        @Override
        public int deleteAllDraftMeasurementValues(List<UUID> pieceOperationIds) {
            sqlCallCount.incrementAndGet();
            int removed = 0;
            for (UUID id : pieceOperationIds) {
                List<MeasurementValueRow> list = drafts.remove(id);
                if (list != null) {
                    removed += list.size();
                }
            }
            return removed;
        }

        @Override
        public int releaseClaimedQcInspections(List<UUID> pieceOperationIds) {
            sqlCallCount.incrementAndGet();
            int count = 0;
            for (UUID id : pieceOperationIds) {
                if (inspections.get(id) == QcInspectionDecision.CLAIMED_IN_PROGRESS) {
                    inspections.put(id, QcInspectionDecision.SCHEDULED);
                    count++;
                }
            }
            return count;
        }

        @Override
        public int releasePieceOperationsFromQc(List<QcPieceOperationReleaseUpdate> updates) {
            sqlCallCount.incrementAndGet();
            int count = 0;
            for (QcPieceOperationReleaseUpdate u : updates) {
                QcPieceOperationRow r = rows.get(u.pieceOperationId());
                if (r != null && "QC_IN_PROGRESS".equals(r.status())) {
                    rows.put(r.id(), new QcPieceOperationRow(
                            r.id(), r.scId(), r.pieceId(), r.scProductId(), r.snapshotStepId(), r.stepOrder(),
                            r.serialNumber(), u.targetStatus(), r.pieceStatus(), null, null, null,
                            r.qcDecidedBy(), r.qcDecidedAt(), r.version() + 1, r.activeQcInspectionId(),
                            r.vendorDcTrackerId(), r.vendorDcStatus(), r.previousOperationStatus(),
                            r.operatorSubmitterIds()));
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

    private static final class InMemoryIdempotencyService extends IdempotencyService {
        private final Map<String, String> hashes = new HashMap<>();
        private final Map<String, String> bodies = new HashMap<>();

        InMemoryIdempotencyService() {
            super(null, null);
        }

        @Override
        public Optional<String> begin(String key, String requestHash) {
            String prev = hashes.putIfAbsent(key, requestHash);
            if (prev == null) {
                return Optional.empty();
            }
            if (!prev.equals(requestHash)) {
                throw new ConflictException(ErrorCode.ERR_IDEMPOTENCY, "Idempotency key reused with different request");
            }
            return Optional.ofNullable(bodies.get(key));
        }

        @Override
        public void complete(String key, String responseJson) {
            bodies.put(key, responseJson);
        }
    }
}
