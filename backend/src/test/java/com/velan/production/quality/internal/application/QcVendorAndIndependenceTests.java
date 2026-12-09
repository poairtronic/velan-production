package com.velan.production.quality.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.OpenQcPieceOperationsResponse;
import com.velan.production.quality.api.QcGridResponse;
import com.velan.production.quality.api.ReviewQcPieceOperationsRequest;
import com.velan.production.quality.api.ReviewQcPieceOperationsResponse;
import com.velan.production.quality.api.SaveQcGridRequest;
import com.velan.production.quality.api.SaveQcGridResponse;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsResponse;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcInspectionDecision;
import com.velan.production.quality.internal.domain.QcValueStatus;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class QcVendorAndIndependenceTests {

    private static final Instant NOW = Instant.parse("2026-12-09T09:45:00Z");
    private static final Instant RETURNED_AT = Instant.parse("2026-12-09T08:00:00Z");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private FakeQcRepo repo;
    private FakePermissionRepository permRepo;
    private QcExecutionService service;

    private UUID qc1Id;
    private UUID adminId;
    private AuthenticatedUser qc1;
    private AuthenticatedUser adminUser;

    private UUID sec1Id;
    private UUID scId;
    private UUID scProductId;
    private UUID stepId;
    private UUID operationId;
    private UUID paramDynId;

    @BeforeEach
    void setUp() {
        repo = new FakeQcRepo();
        permRepo = new FakePermissionRepository();
        SectionScopeResolver scopeResolver = new SectionScopeResolver(permRepo);
        AuditService auditService = mock(AuditService.class);
        DailyPriorityEntryCompletionPort completionPort = mock(DailyPriorityEntryCompletionPort.class);

        paramDynId = UUID.randomUUID();
        StepTolerancesReadPort tolerancesPort = s -> List.of(new ToleranceParameterResponse(
                paramDynId, "OD", "Outer Dia", "NUMERIC", "mm", "DYNAMIC", 1,
                null, null, null, null, null, null,
                new BigDecimal("19.9500"), new BigDecimal("20.0000"), new BigDecimal("20.0500"),
                false, false));

        repo.specs.add(new QcExecutionRepository.QcStepParameterSpecRow(
                paramDynId, "OD", "Outer Dia", "DYNAMIC", "NUMERIC", false,
                null, null, null, new BigDecimal("19.9500"), new BigDecimal("20.0000"),
                new BigDecimal("20.0500"), null));

        service = new QcExecutionService(
                repo, scopeResolver, new InMemoryIdempotencyService(), auditService, MAPPER,
                Clock.fixed(NOW, ZoneOffset.UTC), tolerancesPort, new InMemoryFileStorage(),
                mock(FileService.class),
                new StorageProperties("memory", 1024L * 1024L, Duration.ofMinutes(5), 20,
                        new StorageProperties.LocalConfig("./.data/test"), null),
                new TransactionTemplate(new NoOpTransactionManager()),
                completionPort);

        qc1Id = UUID.randomUUID();
        adminId = UUID.randomUUID();
        qc1 = new AuthenticatedUser(qc1Id, "qc1", List.of("QC"), false);
        adminUser = new AuthenticatedUser(adminId, "admin1", List.of("ADMIN"), false);

        sec1Id = UUID.randomUUID();
        permRepo.userSections.put(qc1Id, Set.of(sec1Id));

        scId = UUID.randomUUID();
        scProductId = UUID.randomUUID();
        stepId = UUID.randomUUID();
        operationId = UUID.randomUUID();

        repo.stepContext = new QcExecutionRepository.QcStepContextRow(
                scId, scProductId, stepId, operationId, sec1Id, "VENDOR", "ACTIVE");
    }

    @Test
    void manualVendorOpenSucceedsWhenPredecessorPassedOrStep1WithNullTracker() {
        UUID poManualPrevPassed = addVendorOp("SC1/P1/001", "PENDING", "IN_PRODUCTION", null, null, "PASSED");
        UUID poManualStep1 = addVendorOp("SC1/P1/002", "PENDING", "IN_PRODUCTION_REWORK", null, null, null);

        OpenQcPieceOperationsResponse resp = service.open(
                new OpenQcPieceOperationsRequest(scProductId, stepId, List.of(poManualPrevPassed, poManualStep1)),
                "vendor-manual-open", qc1);

        assertEquals(2, resp.openedCount());
        assertEquals("QC_IN_PROGRESS", repo.ops.get(poManualPrevPassed).status);
        assertEquals("QC_IN_PROGRESS", repo.ops.get(poManualStep1).status);
        assertEquals("PENDING", repo.events.get(0).fromStatus());
        assertEquals("QC_IN_PROGRESS", repo.events.get(0).toStatus());
    }

    @Test
    void manualVendorOpenRejectsNonPassedPredecessorInactivePieceAndPresentTracker() {
        for (String prevStatus : List.of("READY", "OPENED", "QC_PENDING", "FAILED", "CONCESSION_ACCEPTED", "BYPASSED")) {
            UUID badPrev = addVendorOp("SC1/P1/001", "PENDING", "IN_PRODUCTION", null, null, prevStatus);
            BusinessRuleException ex = assertThrows(BusinessRuleException.class, () -> service.open(
                    new OpenQcPieceOperationsRequest(scProductId, stepId, List.of(badPrev)),
                    "vendor-prev-" + prevStatus, qc1));
            assertTrue(ex.getMessage().contains(prevStatus));
        }

        UUID inactivePiece = addVendorOp("SC1/P1/002", "PENDING", "ON_HOLD_QC_FAILED", null, null, "PASSED");
        assertThrows(BusinessRuleException.class, () -> service.open(
                new OpenQcPieceOperationsRequest(scProductId, stepId, List.of(inactivePiece)),
                "vendor-inactive-piece", qc1));

        UUID pendingWithTracker = addVendorOp("SC1/P1/003", "PENDING", "IN_PRODUCTION",
                UUID.randomUUID(), "RECEIVED", "PASSED");
        BusinessRuleException exTracker = assertThrows(BusinessRuleException.class, () -> service.open(
                new OpenQcPieceOperationsRequest(scProductId, stepId, List.of(pendingWithTracker)),
                "vendor-pending-tracker", qc1));
        assertTrue(exTracker.getMessage().contains("returned via RM"));
    }

    @Test
    void vendorEndToEndGridReviewSubmitStampsSubmittedAtAndRoutesNextStep() {
        UUID trackerId = UUID.randomUUID();
        UUID poRm = addVendorOp("SC1/P1/001", "QC_PENDING", "IN_PRODUCTION", trackerId, "RECEIVED", "READY");
        repo.submittedAts.put(poRm, RETURNED_AT);
        UUID poManual = addVendorOp("SC1/P1/002", "PENDING", "IN_PRODUCTION", null, null, "PASSED");

        UUID nextInHouseId = UUID.randomUUID();
        repo.nextCandidates.put(repo.ops.get(poRm).pieceId,
                new QcExecutionRepository.NextOperationCandidateRow(
                        repo.ops.get(poRm).pieceId, nextInHouseId, UUID.randomUUID(), 30, "IN_HOUSE"));

        // 1. Open both RM and MANUAL vendor pieces
        OpenQcPieceOperationsResponse openResp = service.open(
                new OpenQcPieceOperationsRequest(scProductId, stepId, List.of(poRm, poManual)),
                "vendor-e2e-open", qc1);
        assertEquals(2, openResp.openedCount());

        // 2. getGrid works and skips operator_values lookup
        repo.operatorValuesLookupCalled = false;
        QcGridResponse grid = service.getGrid(scProductId, stepId, qc1);
        assertEquals("VENDOR", grid.operationKind());
        assertEquals(2, grid.rows().size());
        assertNull(grid.rows().getFirst().cells().getFirst().operatorValue());
        assertEquals(false, repo.operatorValuesLookupCalled);

        // 3. saveGrid + review work (poRm passes, poManual fails)
        SaveQcGridResponse saveResp = service.saveGrid(
                new SaveQcGridRequest(scProductId, stepId, List.of(
                        new SaveQcGridRequest.RowInput(poRm, 1L, List.of(
                                new SaveQcGridRequest.CellInput(paramDynId, MAPPER.valueToTree(20.0)))),
                        new SaveQcGridRequest.RowInput(poManual, 1L, List.of(
                                new SaveQcGridRequest.CellInput(paramDynId, MAPPER.valueToTree(25.0)))))),
                qc1);
        assertEquals(2, saveResp.savedRowCount());

        ReviewQcPieceOperationsResponse reviewResp = service.review(
                new ReviewQcPieceOperationsRequest(scProductId, stepId, List.of(poRm, poManual)), qc1);
        assertEquals(2, reviewResp.completePieces().size());

        // 4. submit -> RM PASS unlocks next IN_HOUSE and preserves RETURNED_AT;
        //    MANUAL FAIL puts piece ON_HOLD_QC_FAILED and stamps submitted_at = NOW
        SubmitQcPieceOperationsResponse submitResp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poRm, 2L),
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poManual, 2L))),
                "vendor-e2e-submit", qc1);

        assertEquals(2, submitResp.submittedCount());
        assertEquals("PASSED", submitResp.submittedPieces().get(0).status());
        assertEquals(nextInHouseId, submitResp.submittedPieces().get(0).nextReadyPieceOperationId());
        assertEquals(RETURNED_AT, repo.submittedAts.get(poRm));

        assertEquals("FAILED", submitResp.submittedPieces().get(1).status());
        assertEquals("ON_HOLD_QC_FAILED", submitResp.submittedPieces().get(1).pieceStatus());
        assertEquals(NOW, repo.submittedAts.get(poManual));
    }

    @Test
    void qcIndependenceBlocksSameOperatorSubmitterOnInHouseAtOpenAndSubmitEvenForAdmin() {
        repo.stepContext = new QcExecutionRepository.QcStepContextRow(
                scId, scProductId, stepId, operationId, sec1Id, "IN_HOUSE", "ACTIVE");

        // Same user (including ADMIN) blocked at open
        UUID poOpenBlocked = addOp("SC1/P1/001", "QC_PENDING", "IN_PRODUCTION", null, Set.of(adminId));
        BusinessRuleException openEx = assertThrows(BusinessRuleException.class, () -> service.open(
                new OpenQcPieceOperationsRequest(scProductId, stepId, List.of(poOpenBlocked)),
                "indep-open", adminUser));
        assertTrue(openEx.getMessage().contains("submitted its operator values"));

        // Same user (including ADMIN) blocked at submit
        UUID poSubmitBlocked = addOp("SC1/P1/002", "QC_IN_PROGRESS", "IN_PRODUCTION", adminId, Set.of(adminId));
        repo.storedValues.put(poSubmitBlocked + ":" + paramDynId, new QcExecutionRepository.MeasurementValueRow(
                UUID.randomUUID(), UUID.randomUUID(), poSubmitBlocked, paramDynId, QcValueStatus.DRAFT,
                new BigDecimal("20.0"), null, null, null, null, null, "PASS", NOW, adminId, null, null));

        BusinessRuleException submitEx = assertThrows(BusinessRuleException.class, () -> service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poSubmitBlocked, 0L))),
                "indep-submit", adminUser));
        assertTrue(submitEx.getMessage().contains("submitted its operator values"));
    }

    @Test
    void qcIndependenceIsNotAppliedToVendorOrQcKindOperations() {
        // QC-kind passes even if operatorSubmitterIds somehow contains actor
        repo.stepContext = new QcExecutionRepository.QcStepContextRow(
                scId, scProductId, stepId, operationId, sec1Id, "QC", "ACTIVE");
        UUID poQc = addOp("SC1/P1/001", "READY", "IN_PRODUCTION", null, Set.of(qc1Id));
        OpenQcPieceOperationsResponse qcOpen = service.open(
                new OpenQcPieceOperationsRequest(scProductId, stepId, List.of(poQc)), "indep-qc-kind", qc1);
        assertEquals(1, qcOpen.openedCount());

        // VENDOR passes cleanly (no operator values)
        repo.stepContext = new QcExecutionRepository.QcStepContextRow(
                scId, scProductId, stepId, operationId, sec1Id, "VENDOR", "ACTIVE");
        UUID poVendor = addVendorOp("SC1/P1/002", "QC_PENDING", "IN_PRODUCTION", UUID.randomUUID(), "PARTIAL", "READY");
        OpenQcPieceOperationsResponse vendorOpen = service.open(
                new OpenQcPieceOperationsRequest(scProductId, stepId, List.of(poVendor)), "indep-vendor", qc1);
        assertEquals(1, vendorOpen.openedCount());
    }

    private UUID addVendorOp(
            String serial,
            String status,
            String pieceStatus,
            UUID trackerId,
            String trackerStatus,
            String prevStatus) {
        UUID id = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        repo.ops.put(id, new MutableOp(id, scId, pieceId, scProductId, stepId, 20, serial, status,
                pieceStatus, null, null, 0L, UUID.randomUUID(), trackerId, trackerStatus, prevStatus, Set.of()));
        repo.pieceStatuses.put(pieceId, pieceStatus);
        return id;
    }

    private UUID addOp(
            String serial,
            String status,
            String pieceStatus,
            UUID qcStartedBy,
            Set<UUID> operatorSubmitterIds) {
        UUID id = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        repo.ops.put(id, new MutableOp(id, scId, pieceId, scProductId, stepId, 10, serial, status,
                pieceStatus, qcStartedBy, qcStartedBy != null ? NOW.minusSeconds(60) : null, 0L,
                UUID.randomUUID(), null, null, null, operatorSubmitterIds));
        repo.pieceStatuses.put(pieceId, pieceStatus);
        if ("QC_IN_PROGRESS".equals(status)) {
            repo.inspections.put(id, QcInspectionDecision.CLAIMED_IN_PROGRESS);
        }
        return id;
    }

    private static final class MutableOp {
        final UUID id;
        final UUID scId;
        final UUID pieceId;
        final UUID scProductId;
        final UUID snapshotStepId;
        final int stepOrder;
        final String serialNumber;
        String status;
        String pieceStatus;
        UUID qcStartedBy;
        Instant qcStartedAt;
        long version;
        final UUID activeQcInspectionId;
        final UUID vendorDcTrackerId;
        final String vendorDcStatus;
        final String prevStatus;
        final Set<UUID> operatorSubmitterIds;

        MutableOp(UUID id, UUID scId, UUID pieceId, UUID scProductId, UUID snapshotStepId, int stepOrder,
                String serialNumber, String status, String pieceStatus, UUID qcStartedBy, Instant qcStartedAt,
                long version, UUID activeQcInspectionId, UUID vendorDcTrackerId, String vendorDcStatus,
                String prevStatus, Set<UUID> operatorSubmitterIds) {
            this.id = id;
            this.scId = scId;
            this.pieceId = pieceId;
            this.scProductId = scProductId;
            this.snapshotStepId = snapshotStepId;
            this.stepOrder = stepOrder;
            this.serialNumber = serialNumber;
            this.status = status;
            this.pieceStatus = pieceStatus;
            this.qcStartedBy = qcStartedBy;
            this.qcStartedAt = qcStartedAt;
            this.version = version;
            this.activeQcInspectionId = activeQcInspectionId;
            this.vendorDcTrackerId = vendorDcTrackerId;
            this.vendorDcStatus = vendorDcStatus;
            this.prevStatus = prevStatus;
            this.operatorSubmitterIds = operatorSubmitterIds;
        }

        QcExecutionRepository.QcPieceOperationRow toRow() {
            return new QcExecutionRepository.QcPieceOperationRow(
                    id, scId, pieceId, scProductId, snapshotStepId, stepOrder, serialNumber,
                    status, pieceStatus, qcStartedBy, "qc", qcStartedAt, null, null,
                    version, activeQcInspectionId, vendorDcTrackerId, vendorDcStatus,
                    prevStatus, operatorSubmitterIds);
        }
    }

    private static final class FakeQcRepo implements QcExecutionRepository {
        QcStepContextRow stepContext;
        final Map<UUID, MutableOp> ops = new LinkedHashMap<>();
        final Map<UUID, String> pieceStatuses = new HashMap<>();
        final Map<UUID, QcInspectionDecision> inspections = new LinkedHashMap<>();
        final Map<UUID, Instant> submittedAts = new LinkedHashMap<>();
        final List<QcStepParameterSpecRow> specs = new ArrayList<>();
        final Map<String, MeasurementValueRow> storedValues = new LinkedHashMap<>();
        final Map<UUID, NextOperationCandidateRow> nextCandidates = new HashMap<>();
        final List<QcPieceEventInsert> events = new ArrayList<>();
        boolean operatorValuesLookupCalled;

        @Override
        public Optional<QcStepContextRow> findStepContext(UUID scProductId, UUID snapshotStepId) {
            return Optional.ofNullable(stepContext);
        }

        @Override
        public Optional<QcStepContextRow> lockStepContext(UUID scProductId, UUID snapshotStepId) {
            return Optional.ofNullable(stepContext);
        }

        @Override
        public List<QcPieceOperationRow> lockPieceOperationsForQcOpen(List<UUID> pieceOperationIds) {
            return findPieceOperationsForQcGrid(pieceOperationIds);
        }

        @Override
        public int markPieceOperationsQcInProgress(List<UUID> ids, UUID actorId, Instant now) {
            return markPieceOperationsQcInProgressFromStatuses(ids, Set.of("QC_PENDING"), actorId, now);
        }

        @Override
        public int markPieceOperationsQcInProgress(
                List<UUID> ids, String expectedStatus, UUID actorId, Instant now) {
            return markPieceOperationsQcInProgressFromStatuses(ids, Set.of(expectedStatus), actorId, now);
        }

        @Override
        public int markPieceOperationsQcInProgressFromStatuses(
                List<UUID> ids, Set<String> allowedFromStatuses, UUID actorId, Instant now) {
            int count = 0;
            for (UUID id : ids) {
                MutableOp op = ops.get(id);
                if (op != null && allowedFromStatuses.contains(op.status)) {
                    op.status = "QC_IN_PROGRESS";
                    op.qcStartedBy = actorId;
                    op.qcStartedAt = now;
                    op.version++;
                    count++;
                }
            }
            return count;
        }

        @Override
        public void upsertClaimedQcInspections(List<QcInspectionClaimUpsert> claims) {
            for (QcInspectionClaimUpsert c : claims) {
                inspections.put(c.pieceOperationId(), c.decision());
            }
        }

        @Override
        public List<QcPieceOperationRow> findQcInProgressPieceOperations(
                UUID scProductId, UUID snapshotStepId, UUID qcStartedBy) {
            return ops.values().stream()
                    .filter(o -> "QC_IN_PROGRESS".equals(o.status)
                            && o.scProductId.equals(scProductId)
                            && o.snapshotStepId.equals(snapshotStepId)
                            && (qcStartedBy == null || qcStartedBy.equals(o.qcStartedBy)))
                    .map(MutableOp::toRow)
                    .toList();
        }

        @Override
        public List<QcPieceOperationRow> findQcInProgressPieceOperations(UUID scProductId, UUID snapshotStepId) {
            return findQcInProgressPieceOperations(scProductId, snapshotStepId, null);
        }

        @Override
        public List<QcPieceOperationRow> lockPieceOperationsForQcGrid(List<UUID> pieceOperationIds) {
            return findPieceOperationsForQcGrid(pieceOperationIds);
        }

        @Override
        public List<QcPieceOperationRow> findPieceOperationsForQcGrid(List<UUID> pieceOperationIds) {
            List<QcPieceOperationRow> res = new ArrayList<>();
            for (UUID id : pieceOperationIds) {
                MutableOp op = ops.get(id);
                if (op != null) {
                    res.add(op.toRow());
                }
            }
            return res;
        }

        @Override
        public List<QcStepParameterSpecRow> findStepParameterSpecs(UUID snapshotStepId) {
            return List.copyOf(specs);
        }

        @Override
        public List<OperatorSubmittedValueRow> findSubmittedOperatorValues(List<UUID> pieceOperationIds) {
            operatorValuesLookupCalled = true;
            return List.of();
        }

        @Override
        public List<MeasurementValueRow> findMeasurementValuesByPieceOperationIds(List<UUID> pieceOperationIds) {
            Set<UUID> set = Set.copyOf(pieceOperationIds);
            return storedValues.values().stream().filter(v -> set.contains(v.pieceOperationId())).toList();
        }

        @Override
        public void upsertDraftMeasurementValues(List<QcDraftValueUpsert> values, UUID actorId, Instant now) {
            for (QcDraftValueUpsert v : values) {
                storedValues.put(
                        v.pieceOperationId() + ":" + v.stepParameterId(),
                        new MeasurementValueRow(
                                v.id(), v.qcInspectionId(), v.pieceOperationId(), v.stepParameterId(),
                                QcValueStatus.DRAFT, v.valNumeric(), v.valBool(), v.valText(),
                                v.valOptionCode(), v.valOptionLabel(), v.valFileId(), v.result(),
                                now, actorId, null, null));
            }
        }

        @Override
        public int bumpPieceOperationVersions(List<UUID> pieceOperationIds) {
            int count = 0;
            for (UUID id : pieceOperationIds) {
                MutableOp op = ops.get(id);
                if (op != null && "QC_IN_PROGRESS".equals(op.status)) {
                    op.version++;
                    count++;
                }
            }
            return count;
        }

        @Override
        public int deleteBlankOptionalQcDrafts(List<UUID> pieceOperationIds) {
            return 0;
        }

        @Override
        public int markMeasurementValuesSubmitted(List<QcSubmittedValueUpdate> updates, UUID actorId, Instant now) {
            return updates.size();
        }

        @Override
        public int markPieceOperationsQcDecided(List<QcPieceOperationDecisionUpdate> updates, UUID actorId, Instant now) {
            return markPieceOperationsQcDecided(updates, false, actorId, now);
        }

        @Override
        public int markPieceOperationsQcDecided(
                List<QcPieceOperationDecisionUpdate> updates,
                boolean stampVendorSubmittedAt,
                UUID actorId,
                Instant now) {
            int count = 0;
            for (QcPieceOperationDecisionUpdate u : updates) {
                MutableOp op = ops.get(u.pieceOperationId());
                if (op != null && "QC_IN_PROGRESS".equals(op.status)) {
                    op.status = u.targetStatus();
                    op.version++;
                    if (stampVendorSubmittedAt) {
                        submittedAts.putIfAbsent(op.id, now);
                    }
                    count++;
                }
            }
            return count;
        }

        @Override
        public int markQcInspectionsDecided(List<QcInspectionDecisionUpdate> updates, Instant now) {
            int count = 0;
            for (QcInspectionDecisionUpdate u : updates) {
                if (inspections.get(u.pieceOperationId()) == QcInspectionDecision.CLAIMED_IN_PROGRESS) {
                    inspections.put(u.pieceOperationId(), u.decision());
                    count++;
                }
            }
            return count;
        }

        @Override public List<QcPieceLockRow> lockPiecesByIdOrder(List<UUID> pieceIds) { return List.of(); }

        @Override
        public List<NextOperationCandidateRow> findNextPendingOperationsForPieces(List<UUID> pieceIds) {
            List<NextOperationCandidateRow> res = new ArrayList<>();
            for (UUID pieceId : pieceIds) {
                if (nextCandidates.containsKey(pieceId)) {
                    res.add(nextCandidates.get(pieceId));
                }
            }
            return res;
        }

        @Override public int markPieceOperationsReady(List<UUID> pieceOperationIds) { return pieceOperationIds.size(); }

        @Override
        public int updatePiecesStatus(List<QcPieceStatusUpdate> updates, Instant now) {
            for (QcPieceStatusUpdate u : updates) {
                pieceStatuses.put(u.pieceId(), u.targetStatus());
            }
            return updates.size();
        }

        @Override
        public void insertPieceEvents(List<QcPieceEventInsert> newEvents) {
            events.addAll(newEvents);
        }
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

    private static final class InMemoryIdempotencyService extends IdempotencyService {
        private final Map<String, String> hashes = new HashMap<>();
        private final Map<String, String> bodies = new HashMap<>();

        InMemoryIdempotencyService() {
            super(null, null);
        }

        @Override
        public Optional<String> begin(String key, String requestHash) {
            String prev = hashes.putIfAbsent(key, requestHash);
            if (prev != null) {
                return Optional.ofNullable(bodies.get(key));
            }
            return Optional.empty();
        }

        @Override
        public void complete(String key, String responseJson) {
            bodies.put(key, responseJson);
        }
    }

    private static final class NoOpTransactionManager implements PlatformTransactionManager {
        @Override public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }
        @Override public void commit(TransactionStatus status) {}
        @Override public void rollback(TransactionStatus status) {}
    }
}
