package com.velan.production.quality.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.quality.api.ApplyToAllQcRequest;
import com.velan.production.quality.api.QcExecutionController;
import com.velan.production.quality.api.ReviewQcPieceOperationsRequest;
import com.velan.production.quality.api.ReviewQcPieceOperationsResponse;
import com.velan.production.quality.api.SaveQcGridRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsResponse;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcInspectionDecision;
import com.velan.production.quality.internal.domain.QcValueStatus;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import com.velan.production.shared.tolerance.ToleranceFlag;
import java.lang.reflect.Method;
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
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class QcSubmitTests {

    private static final Instant NOW = Instant.parse("2026-12-08T15:00:00Z");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private FakeQcSubmitRepository repo;
    private FakePermissionRepository permRepo;
    private SectionScopeResolver scopeResolver;
    private InMemoryIdempotencyService idempotency;
    private AuditService auditService;
    private DailyPriorityEntryCompletionPort completionPort;
    private QcExecutionService service;

    private UUID qc1Id;
    private UUID qc2Id;
    private UUID qcNoSecId;
    private AuthenticatedUser qc1;
    private AuthenticatedUser qc2;
    private AuthenticatedUser qcNoSec;

    private UUID sec1Id;
    private UUID sec2Id;
    private UUID scId;
    private UUID scProductId;
    private UUID stepId;
    private UUID operationId;

    private UUID paramStaticNum;
    private UUID paramDynNum;
    private UUID paramOptionalText;

    @BeforeEach
    void setUp() {
        repo = new FakeQcSubmitRepository();
        permRepo = new FakePermissionRepository();
        scopeResolver = new SectionScopeResolver(permRepo);
        idempotency = new InMemoryIdempotencyService();
        auditService = mock(AuditService.class);
        completionPort = mock(DailyPriorityEntryCompletionPort.class);

        InMemoryFileStorage memoryStorage = new InMemoryFileStorage();
        FileService fileService = mock(FileService.class);
        StorageProperties storageProperties = new StorageProperties(
                "memory",
                1024L * 1024L,
                Duration.ofMinutes(5),
                20,
                new StorageProperties.LocalConfig("./.data/test"),
                null);
        TransactionTemplate txTemplate = new TransactionTemplate(new NoOpTransactionManager());
        StepTolerancesReadPort tolerancesPort = id -> List.of();

        service = new QcExecutionService(
                repo, scopeResolver, idempotency, auditService, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC),
                tolerancesPort, memoryStorage, fileService, storageProperties, txTemplate, completionPort);

        qc1Id = UUID.randomUUID();
        qc2Id = UUID.randomUUID();
        qcNoSecId = UUID.randomUUID();
        qc1 = new AuthenticatedUser(qc1Id, "qc1", List.of("QC"), false);
        qc2 = new AuthenticatedUser(qc2Id, "qc2", List.of("QC"), false);
        qcNoSec = new AuthenticatedUser(qcNoSecId, "qc0", List.of("QC"), false);

        sec1Id = UUID.randomUUID();
        sec2Id = UUID.randomUUID();
        permRepo.userSections.put(qc1Id, Set.of(sec1Id));
        permRepo.userSections.put(qc2Id, Set.of(sec1Id));
        permRepo.userSections.put(qcNoSecId, Set.of());

        scId = UUID.randomUUID();
        scProductId = UUID.randomUUID();
        stepId = UUID.randomUUID();
        operationId = UUID.randomUUID();

        repo.stepContext = new QcExecutionRepository.QcStepContextRow(
                scId, scProductId, stepId, operationId, sec1Id, "IN_HOUSE", "ACTIVE");

        paramStaticNum = UUID.randomUUID();
        paramDynNum = UUID.randomUUID();
        paramOptionalText = UUID.randomUUID();

        repo.specs.addAll(List.of(
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramStaticNum, "LEN", "Length", "STATIC", "NUMERIC", false,
                        new BigDecimal("50.0000"), null, null, null, null, null, null),
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramDynNum, "OD", "Outer Dia", "DYNAMIC", "NUMERIC", false,
                        null, null, null, new BigDecimal("19.9500"), new BigDecimal("20.0000"),
                        new BigDecimal("20.0500"), null),
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramOptionalText, "REM", "Remark", "STATIC", "TEXT", true,
                        null, null, null, null, null, null, null)
        ));
    }

    @Test
    void reviewListsMissingParametersCountsFlagsPredictsOutcomeAndChangesNoState() {
        UUID poPass = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        UUID poFail = addClaimedOp("SC1/P1/002", 0L, qc1Id);
        UUID poIncomplete = addClaimedOp("SC1/P1/003", 0L, qc1Id);

        // poPass: static mismatch + dynamic in range -> predicted PASSED
        putQcDraftNumeric(poPass, paramStaticNum, new BigDecimal("55.0"), "FAIL");
        putQcDraftNumeric(poPass, paramDynNum, new BigDecimal("20.0"), "PASS");

        // poFail: static ok + dynamic out of range -> predicted FAILED
        putQcDraftNumeric(poFail, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(poFail, paramDynNum, new BigDecimal("25.0"), "FAIL");

        // poIncomplete: missing paramDynNum -> predicted INCOMPLETE
        putQcDraftNumeric(poIncomplete, paramStaticNum, new BigDecimal("50.0"), "PASS");

        ReviewQcPieceOperationsResponse resp = service.review(
                new ReviewQcPieceOperationsRequest(scProductId, stepId, List.of(poPass, poFail, poIncomplete)),
                qc1);

        assertEquals(2, resp.completePieces().size());
        assertEquals("PASSED", resp.completePieces().get(0).predictedOutcome());
        assertEquals("FAILED", resp.completePieces().get(1).predictedOutcome());

        assertEquals(1, resp.incompletePieces().size());
        assertEquals(poIncomplete, resp.incompletePieces().getFirst().pieceOperationId());
        assertEquals("INCOMPLETE", resp.incompletePieces().getFirst().predictedOutcome());
        assertEquals(1, resp.incompletePieces().getFirst().missingRequiredParameters().size());
        assertEquals("OD", resp.incompletePieces().getFirst().missingRequiredParameters().getFirst().code());

        assertEquals(1, resp.staticMismatchCount());
        assertEquals(1, resp.outOfToleranceCount());
        assertEquals(2, resp.flaggedCells().size());
        assertEquals(ToleranceFlag.STATIC_MISMATCH, resp.flaggedCells().get(0).toleranceFlag());
        assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, resp.flaggedCells().get(1).toleranceFlag());

        // No state changed, no audit row
        assertEquals("QC_IN_PROGRESS", repo.ops.get(poPass).status());
        assertEquals(QcValueStatus.DRAFT, repo.storedValues.get(key(poPass, paramStaticNum)).status());
        verifyNoInteractions(auditService);
    }

    @Test
    void submitPassedWhenEveryDynamicQcValueIsInRange() {
        UUID poId = addClaimedOp("SC1/P1/001", 1L, qc1Id);
        putQcDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(poId, paramDynNum, new BigDecimal("20.02"), "PASS");

        SubmitQcPieceOperationsResponse resp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 1L))),
                "qc-pass-1", qc1);

        assertEquals(1, resp.submittedCount());
        assertEquals(0, resp.incompleteCount());
        assertEquals("PASSED", resp.submittedPieces().getFirst().status());
        assertEquals(2L, resp.submittedPieces().getFirst().version());
        assertEquals("PASSED", repo.ops.get(poId).status());
        assertEquals(QcInspectionDecision.PASSED, repo.inspections.get(poId).decision());
    }

    @Test
    void submitFailedWhenAnyDynamicQcValueIsOutOfRange() {
        UUID poId = addClaimedOp("SC1/P1/001", 1L, qc1Id);
        putQcDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(poId, paramDynNum, new BigDecimal("21.00"), "FAIL");

        SubmitQcPieceOperationsResponse resp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 1L))),
                "qc-fail-1", qc1);

        assertEquals(1, resp.submittedCount());
        assertEquals("FAILED", resp.submittedPieces().getFirst().status());
        assertEquals("ON_HOLD_QC_FAILED", resp.submittedPieces().getFirst().pieceStatus());
        assertEquals("FAILED", repo.ops.get(poId).status());
        assertEquals(QcInspectionDecision.FAILED, repo.inspections.get(poId).decision());
    }

    @Test
    void qcStaticMismatchDoesNotFailPiece() {
        UUID poId = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        putQcDraftNumeric(poId, paramStaticNum, new BigDecimal("99.99"), "FAIL");
        putQcDraftNumeric(poId, paramDynNum, new BigDecimal("20.00"), "PASS");

        SubmitQcPieceOperationsResponse resp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "qc-static-mismatch", qc1);

        assertEquals(1, resp.submittedCount());
        assertEquals("PASSED", resp.submittedPieces().getFirst().status());
        assertEquals("FAIL", repo.storedValues.get(key(poId, paramStaticNum)).result());
        assertEquals("PASS", repo.storedValues.get(key(poId, paramDynNum)).result());
    }

    @Test
    void noDynamicNumericValuesMeansPassed() {
        repo.specs.clear();
        repo.specs.add(new QcExecutionRepository.QcStepParameterSpecRow(
                paramStaticNum, "LEN", "Length", "STATIC", "NUMERIC", false,
                new BigDecimal("50.0000"), null, null, null, null, null, null));

        UUID poId = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        putQcDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");

        SubmitQcPieceOperationsResponse resp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "qc-no-dyn", qc1);

        assertEquals(1, resp.submittedCount());
        assertEquals("PASSED", resp.submittedPieces().getFirst().status());
    }

    @Test
    void target10Operator15Qc10GivesPassed() {
        repo.specs.clear();
        repo.specs.add(new QcExecutionRepository.QcStepParameterSpecRow(
                paramDynNum, "OD", "Outer Dia", "DYNAMIC", "NUMERIC", false,
                null, null, null, new BigDecimal("9.9500"), new BigDecimal("10.0000"),
                new BigDecimal("10.0500"), null));

        UUID poId = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        // Operator entered 15 (FAIL), QC enters 10 (PASS)
        repo.operatorValues.add(new QcExecutionRepository.OperatorSubmittedValueRow(
                poId, paramDynNum, new BigDecimal("15.0"), null, null, null, null, null,
                new BigDecimal("9.9500"), new BigDecimal("10.0500"), new BigDecimal("10.0000"),
                "FAIL", NOW, UUID.randomUUID()));
        putQcDraftNumeric(poId, paramDynNum, new BigDecimal("10.0"), "PASS");

        SubmitQcPieceOperationsResponse resp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "qc-override-pass", qc1);

        assertEquals(1, resp.submittedCount());
        assertEquals("PASSED", resp.submittedPieces().getFirst().status());
    }

    @Test
    void operator10Qc15GivesFailed() {
        repo.specs.clear();
        repo.specs.add(new QcExecutionRepository.QcStepParameterSpecRow(
                paramDynNum, "OD", "Outer Dia", "DYNAMIC", "NUMERIC", false,
                null, null, null, new BigDecimal("9.9500"), new BigDecimal("10.0000"),
                new BigDecimal("10.0500"), null));

        UUID poId = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        // Operator entered 10 (PASS), QC enters 15 (FAIL)
        repo.operatorValues.add(new QcExecutionRepository.OperatorSubmittedValueRow(
                poId, paramDynNum, new BigDecimal("10.0"), null, null, null, null, null,
                new BigDecimal("9.9500"), new BigDecimal("10.0500"), new BigDecimal("10.0000"),
                "PASS", NOW, UUID.randomUUID()));
        putQcDraftNumeric(poId, paramDynNum, new BigDecimal("15.0"), "FAIL");

        SubmitQcPieceOperationsResponse resp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "qc-override-fail", qc1);

        assertEquals(1, resp.submittedCount());
        assertEquals("FAILED", resp.submittedPieces().getFirst().status());
        assertEquals("ON_HOLD_QC_FAILED", resp.submittedPieces().getFirst().pieceStatus());
    }

    @Test
    void emptyRequiredValueIsIncompleteOptionalTextMayBeEmptyAndDraftDeleted() {
        UUID poIncomplete = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        putQcDraftNumeric(poIncomplete, paramStaticNum, new BigDecimal("50.0"), "PASS");
        // paramDynNum missing

        UUID poCompleteWithBlankOptional = addClaimedOp("SC1/P1/002", 0L, qc1Id);
        putQcDraftNumeric(poCompleteWithBlankOptional, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(poCompleteWithBlankOptional, paramDynNum, new BigDecimal("20.0"), "PASS");
        repo.storedValues.put(key(poCompleteWithBlankOptional, paramOptionalText),
                new FakeValue(poCompleteWithBlankOptional, paramOptionalText, QcValueStatus.DRAFT,
                        null, null, null, null, null, null, null, null, null, null));

        SubmitQcPieceOperationsResponse resp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poIncomplete, 0L),
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poCompleteWithBlankOptional, 0L))),
                "qc-opt-text", qc1);

        assertEquals(1, resp.submittedCount());
        assertEquals(1, resp.incompleteCount());
        assertEquals("OD", resp.incompletePieces().getFirst().missingRequiredParameters().getFirst().code());
        assertNull(repo.storedValues.get(key(poCompleteWithBlankOptional, paramOptionalText)));
        assertTrue(repo.deleteBlankCalled);
    }

    @Test
    void batchCompletePiecesSubmittedIncompleteListedAndLeftOpen() {
        UUID po1 = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        UUID po2 = addClaimedOp("SC1/P1/002", 0L, qc1Id);
        putQcDraftNumeric(po1, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(po1, paramDynNum, new BigDecimal("20.0"), "PASS");
        putQcDraftNumeric(po2, paramStaticNum, new BigDecimal("50.0"), "PASS");

        SubmitQcPieceOperationsResponse resp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(po1, 0L),
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(po2, 0L))),
                "qc-batch-partial", qc1);

        assertEquals(1, resp.submittedCount());
        assertEquals(1, resp.incompleteCount());
        assertEquals(po1, resp.submittedPieces().getFirst().pieceOperationId());
        assertEquals(po2, resp.incompletePieces().getFirst().pieceOperationId());
        assertEquals("PASSED", repo.ops.get(po1).status());
        assertEquals("QC_IN_PROGRESS", repo.ops.get(po2).status());
    }

    @Test
    void judgedSnapshotFilledAndResultRecomputedOnServer() {
        UUID poId = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        // Tampered draft result "PASS" on out-of-range dynamic value
        putQcDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "FAIL");
        putQcDraftNumeric(poId, paramDynNum, new BigDecimal("25.0"), "PASS");

        SubmitQcPieceOperationsResponse resp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "qc-recompute", qc1);

        assertEquals("FAILED", resp.submittedPieces().getFirst().status());

        FakeValue staticVal = repo.storedValues.get(key(poId, paramStaticNum));
        assertEquals(QcValueStatus.SUBMITTED, staticVal.status());
        assertEquals("PASS", staticVal.result());
        assertEquals(new BigDecimal("50.0000"), staticVal.judgedTarget());
        assertNull(staticVal.judgedMin());
        assertNull(staticVal.judgedMax());

        FakeValue dynVal = repo.storedValues.get(key(poId, paramDynNum));
        assertEquals(QcValueStatus.SUBMITTED, dynVal.status());
        assertEquals("FAIL", dynVal.result());
        assertEquals(new BigDecimal("19.9500"), dynVal.judgedMin());
        assertEquals(new BigDecimal("20.0500"), dynVal.judgedMax());
        assertEquals(new BigDecimal("20.0000"), dynVal.judgedTarget());
    }

    @Test
    void staleVersionReturns409AndSubmitsNothing() {
        UUID po1 = addClaimedOp("SC1/P1/001", 2L, qc1Id);
        UUID po2 = addClaimedOp("SC1/P1/002", 5L, qc1Id);
        putQcDraftNumeric(po1, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(po1, paramDynNum, new BigDecimal("20.0"), "PASS");
        putQcDraftNumeric(po2, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(po2, paramDynNum, new BigDecimal("20.0"), "PASS");

        ConflictException ex = assertThrows(ConflictException.class, () -> service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(po1, 2L),
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(po2, 4L))),
                "qc-stale", qc1));

        assertEquals(ErrorCode.ERR_CONFLICT, ex.getErrorCode());
        assertEquals("QC_IN_PROGRESS", repo.ops.get(po1).status());
        assertEquals("QC_IN_PROGRESS", repo.ops.get(po2).status());
        assertEquals(QcValueStatus.DRAFT, repo.storedValues.get(key(po1, paramStaticNum)).status());
        verifyNoInteractions(auditService);
    }

    @Test
    void notClaimedAnotherQcUserNotQcInProgressAndAlreadyDecidedRejected() {
        UUID poOtherQc = addClaimedOp("SC1/P1/001", 0L, qc2Id);
        assertThrows(AccessDeniedException.class, () -> service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poOtherQc, 0L))),
                "qc-other", qc1));

        UUID poPending = addOpWithStatus("SC1/P1/002", 0L, "QC_PENDING", null, null);
        assertThrows(BusinessRuleException.class, () -> service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poPending, 0L))),
                "qc-pending", qc1));

        UUID poPassed = addOpWithStatus("SC1/P1/003", 1L, "PASSED", qc1Id, NOW);
        assertThrows(BusinessRuleException.class, () -> service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poPassed, 1L))),
                "qc-decided", qc1));
    }

    @Test
    void sectionScopeIsEnforced() throws Exception {
        UUID poId = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        putQcDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");

        // User with 0 sections -> fail-closed
        assertThrows(AccessDeniedException.class, () -> service.review(
                new ReviewQcPieceOperationsRequest(scProductId, stepId, List.of(poId)), qcNoSec));
        assertThrows(AccessDeniedException.class, () -> service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "qc-no-sec", qcNoSec));

        // Step in sec2Id not assigned to qc1
        repo.stepContext = new QcExecutionRepository.QcStepContextRow(
                scId, scProductId, stepId, operationId, sec2Id, "IN_HOUSE", "ACTIVE");
        assertThrows(AccessDeniedException.class, () -> service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "qc-wrong-sec", qc1));

        // Controller PreAuthorize annotation
        Method reviewMethod = QcExecutionController.class.getMethod(
                "review", ReviewQcPieceOperationsRequest.class, AuthenticatedUser.class);
        Method submitMethod = QcExecutionController.class.getMethod(
                "submit", String.class, SubmitQcPieceOperationsRequest.class, AuthenticatedUser.class);
        assertEquals("@permissions.has('QC_MEASUREMENTS_WRITE')",
                reviewMethod.getAnnotation(PreAuthorize.class).value());
        assertEquals("@permissions.has('QC_MEASUREMENTS_WRITE')",
                submitMethod.getAnnotation(PreAuthorize.class).value());
    }

    @Test
    void idempotencyKeyRequiredAndReplayReturnsSameResult() {
        UUID poId = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        putQcDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");

        SubmitQcPieceOperationsRequest req = new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L)));

        assertThrows(ValidationException.class, () -> service.submit(req, null, qc1));
        assertThrows(ValidationException.class, () -> service.submit(req, "   ", qc1));

        SubmitQcPieceOperationsResponse first = service.submit(req, "idem-qc-1", qc1);
        SubmitQcPieceOperationsResponse replay = service.submit(req, "idem-qc-1", qc1);

        assertEquals(first, replay);
        verify(auditService, times(1)).record(any(AuditEvent.class), eq(qc1Id), eq("QC"));
    }

    @Test
    void failedPieceBecomesOnHoldQcFailedEntryStaysActiveAndNoExceptionReworkOrEcr() {
        UUID poId = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        putQcDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(poId, paramDynNum, new BigDecimal("25.0"), "FAIL");

        SubmitQcPieceOperationsResponse resp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "qc-fail-hold", qc1);

        assertEquals("FAILED", resp.submittedPieces().getFirst().status());
        assertEquals("ON_HOLD_QC_FAILED", resp.submittedPieces().getFirst().pieceStatus());
        assertEquals("ON_HOLD_QC_FAILED", repo.pieceStatuses.get(repo.ops.get(poId).pieceId()));
        // Daily priority entry completion port is NOT called on FAIL (entry stays ACTIVE)
        verify(completionPort, never()).markDoneIfCompleted(any(), any(), any(), any());
        assertTrue(repo.nextReadyOpIds.isEmpty());
    }

    @Test
    void passedNextInHouseReadyNextQcReadyNextVendorPendingLastStepCompleted() {
        UUID poInHouse = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        UUID poQcKind = addClaimedOp("SC1/P1/002", 0L, qc1Id);
        UUID poVendor = addClaimedOp("SC1/P1/003", 0L, qc1Id);
        UUID poLast = addClaimedOp("SC1/P1/004", 0L, qc1Id);

        for (UUID id : List.of(poInHouse, poQcKind, poVendor, poLast)) {
            putQcDraftNumeric(id, paramStaticNum, new BigDecimal("50.0"), "PASS");
            putQcDraftNumeric(id, paramDynNum, new BigDecimal("20.0"), "PASS");
        }

        UUID nextInHouseOpId = UUID.randomUUID();
        UUID nextQcOpId = UUID.randomUUID();
        UUID nextVendorOpId = UUID.randomUUID();

        repo.nextCandidates.put(repo.ops.get(poInHouse).pieceId(),
                new QcExecutionRepository.NextOperationCandidateRow(
                        repo.ops.get(poInHouse).pieceId(), nextInHouseOpId, UUID.randomUUID(), 20, "IN_HOUSE"));
        repo.nextCandidates.put(repo.ops.get(poQcKind).pieceId(),
                new QcExecutionRepository.NextOperationCandidateRow(
                        repo.ops.get(poQcKind).pieceId(), nextQcOpId, UUID.randomUUID(), 20, "QC"));
        repo.nextCandidates.put(repo.ops.get(poVendor).pieceId(),
                new QcExecutionRepository.NextOperationCandidateRow(
                        repo.ops.get(poVendor).pieceId(), nextVendorOpId, UUID.randomUUID(), 20, "VENDOR"));

        SubmitQcPieceOperationsResponse resp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poInHouse, 0L),
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poQcKind, 0L),
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poVendor, 0L),
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poLast, 0L))),
                "qc-pass-routing", qc1);

        assertEquals(4, resp.submittedCount());
        assertEquals(nextInHouseOpId, resp.submittedPieces().get(0).nextReadyPieceOperationId());
        assertEquals(nextQcOpId, resp.submittedPieces().get(1).nextReadyPieceOperationId());
        assertNull(resp.submittedPieces().get(2).nextReadyPieceOperationId());
        assertNull(resp.submittedPieces().get(3).nextReadyPieceOperationId());

        assertTrue(repo.nextReadyOpIds.contains(nextInHouseOpId));
        assertTrue(repo.nextReadyOpIds.contains(nextQcOpId));
        assertEquals(2, repo.nextReadyOpIds.size());
        assertEquals("COMPLETED", repo.pieceStatuses.get(repo.ops.get(poLast).pieceId()));
    }

    @Test
    void markDoneIfCompletedCalledOnPassedAndHarmlessForQcKindWithoutEntry() {
        repo.stepContext = new QcExecutionRepository.QcStepContextRow(
                scId, scProductId, stepId, operationId, sec1Id, "QC", "ACTIVE");
        UUID poId = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        putQcDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");

        service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "qc-kind-pass", qc1);

        verify(completionPort, times(1)).markDoneIfCompleted(scProductId, stepId, qc1Id, NOW);
    }

    @Test
    void qcDecidedAndCompletedBothStamped() {
        UUID poId = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        putQcDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");

        service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "qc-stamp", qc1);

        FakeOp decided = repo.ops.get(poId);
        assertEquals(NOW, decided.qcDecidedAt());
        assertEquals(qc1Id, decided.qcDecidedBy());
        assertEquals(NOW, decided.completedAt());
        assertEquals(qc1Id, decided.completedBy());
    }

    @Test
    void saveApplyToAllAndUploadRejectedAfterSubmit() {
        UUID poId = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        putQcDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");

        service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "qc-lock-after", qc1);

        assertThrows(BusinessRuleException.class, () -> service.saveGrid(
                new SaveQcGridRequest(scProductId, stepId, List.of(
                        new SaveQcGridRequest.RowInput(poId, 1L, List.of(
                                new SaveQcGridRequest.CellInput(paramDynNum, MAPPER.valueToTree(20.0)))))),
                qc1));

        UUID targetId = addClaimedOp("SC1/P1/002", 0L, qc1Id);
        assertThrows(BusinessRuleException.class, () -> service.applyToAll(
                new ApplyToAllQcRequest(scProductId, stepId, poId, List.of(
                        new ApplyToAllQcRequest.TargetRowRef(targetId, 0L)), false),
                qc1));

        MockMultipartFile png = new MockMultipartFile(
                "file", "sig.png", "image/png",
                new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00});
        assertThrows(BusinessRuleException.class, () -> service.uploadValueFile(
                scProductId, stepId, poId, paramStaticNum, 1L, png, qc1));
    }

    @Test
    void oneAuditRowPerRequestAndSetBasedEvents() {
        UUID po1 = addClaimedOp("SC1/P1/001", 0L, qc1Id);
        UUID po2 = addClaimedOp("SC1/P1/002", 0L, qc1Id);
        putQcDraftNumeric(po1, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(po1, paramDynNum, new BigDecimal("20.0"), "PASS");
        putQcDraftNumeric(po2, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putQcDraftNumeric(po2, paramDynNum, new BigDecimal("25.0"), "FAIL");

        service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, List.of(
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(po1, 0L),
                        new SubmitQcPieceOperationsRequest.SubmitRowRef(po2, 0L))),
                "qc-audit-events", qc1);

        verify(auditService, times(1)).record(any(AuditEvent.class), eq(qc1Id), eq("QC"));
        assertEquals(1, repo.insertEventsCallCount);
        // po1: QC_PASSED + PIECE_COMPLETED; po2: QC_FAILED + PIECE_ON_HOLD_QC_FAILED
        assertEquals(4, repo.insertedEvents.size());
    }

    @Test
    void boundedSqlFor150x15() {
        repo.specs.clear();
        List<UUID> dynParamIds = new ArrayList<>();
        for (int p = 0; p < 15; p++) {
            UUID pId = UUID.randomUUID();
            dynParamIds.add(pId);
            repo.specs.add(new QcExecutionRepository.QcStepParameterSpecRow(
                    pId, "P" + p, "Param " + p, "DYNAMIC", "NUMERIC", false,
                    null, null, null, new BigDecimal("19.9500"), new BigDecimal("20.0000"),
                    new BigDecimal("20.0500"), null));
        }

        List<UUID> opIds = new ArrayList<>(150);
        List<SubmitQcPieceOperationsRequest.SubmitRowRef> refs = new ArrayList<>(150);
        for (int i = 0; i < 150; i++) {
            UUID poId = addClaimedOp("SC1/P1/" + String.format("%03d", i + 1), 0L, qc1Id);
            opIds.add(poId);
            refs.add(new SubmitQcPieceOperationsRequest.SubmitRowRef(poId, 0L));
            for (UUID pId : dynParamIds) {
                putQcDraftNumeric(poId, pId, new BigDecimal("20.0000"), "PASS");
            }
            repo.nextCandidates.put(repo.ops.get(poId).pieceId(),
                    new QcExecutionRepository.NextOperationCandidateRow(
                            repo.ops.get(poId).pieceId(), UUID.randomUUID(), UUID.randomUUID(), 20, "IN_HOUSE"));
        }

        repo.sqlCallCount.set(0);
        ReviewQcPieceOperationsResponse reviewResp = service.review(
                new ReviewQcPieceOperationsRequest(scProductId, stepId, opIds), qc1);
        assertEquals(150, reviewResp.completePieces().size());
        assertEquals(4, repo.sqlCallCount.get(), "review must use exactly 4 repository calls for 150x15");

        repo.sqlCallCount.set(0);
        SubmitQcPieceOperationsResponse submitResp = service.submit(
                new SubmitQcPieceOperationsRequest(scProductId, stepId, refs),
                "qc-150x15", qc1);
        assertEquals(150, submitResp.submittedCount());
        assertTrue(repo.sqlCallCount.get() <= 13,
                "submit repository SQL calls must be bounded (<= 13), was " + repo.sqlCallCount.get());
        assertEquals(150 * 15, repo.lastSubmittedUpdatesCount);
    }

    private UUID addClaimedOp(String serial, long version, UUID qcUserId) {
        return addOpWithStatus(serial, version, "QC_IN_PROGRESS", qcUserId, null);
    }

    private UUID addOpWithStatus(String serial, long version, String status, UUID qcUserId, Instant qcDecidedAt) {
        UUID id = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        repo.ops.put(id, new FakeOp(id, scId, pieceId, scProductId, stepId, 10, serial,
                status, "IN_PRODUCTION", qcUserId, NOW, qcDecidedAt != null ? qcUserId : null, qcDecidedAt,
                qcDecidedAt != null ? qcUserId : null, qcDecidedAt, version, UUID.randomUUID()));
        repo.pieceStatuses.put(pieceId, "IN_PRODUCTION");
        if ("QC_IN_PROGRESS".equals(status)) {
            repo.inspections.put(id, new FakeInspection(id, QcInspectionDecision.CLAIMED_IN_PROGRESS, null));
        }
        return id;
    }

    private void putQcDraftNumeric(UUID poId, UUID paramId, BigDecimal val, String result) {
        repo.storedValues.put(key(poId, paramId), new FakeValue(
                poId, paramId, QcValueStatus.DRAFT, val, null, null, null, null, null, null, null, result, NOW));
    }

    private static String key(UUID poId, UUID paramId) {
        return poId + ":" + paramId;
    }

    private static final class FakeOp {
        final UUID id;
        final UUID scId;
        final UUID pieceId;
        final UUID scProductId;
        final UUID snapshotStepId;
        final int stepOrder;
        final String serialNumber;
        String status;
        String pieceStatus;
        final UUID qcStartedBy;
        final Instant qcStartedAt;
        UUID qcDecidedBy;
        Instant qcDecidedAt;
        UUID completedBy;
        Instant completedAt;
        long version;
        final UUID activeQcInspectionId;

        FakeOp(UUID id, UUID scId, UUID pieceId, UUID scProductId, UUID snapshotStepId, int stepOrder,
                String serialNumber, String status, String pieceStatus, UUID qcStartedBy, Instant qcStartedAt,
                UUID qcDecidedBy, Instant qcDecidedAt, UUID completedBy, Instant completedAt,
                long version, UUID activeQcInspectionId) {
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
            this.qcDecidedBy = qcDecidedBy;
            this.qcDecidedAt = qcDecidedAt;
            this.completedBy = completedBy;
            this.completedAt = completedAt;
            this.version = version;
            this.activeQcInspectionId = activeQcInspectionId;
        }

        UUID id() { return id; }
        UUID pieceId() { return pieceId; }
        String status() { return status; }
        UUID qcDecidedBy() { return qcDecidedBy; }
        Instant qcDecidedAt() { return qcDecidedAt; }
        UUID completedBy() { return completedBy; }
        Instant completedAt() { return completedAt; }

        QcExecutionRepository.QcPieceOperationRow toRow() {
            return new QcExecutionRepository.QcPieceOperationRow(
                    id, scId, pieceId, scProductId, snapshotStepId, stepOrder, serialNumber,
                    status, pieceStatus, qcStartedBy, "qc", qcStartedAt, qcDecidedBy, qcDecidedAt,
                    version, activeQcInspectionId);
        }
    }

    private static final class FakeInspection {
        final UUID pieceOperationId;
        QcInspectionDecision decision;
        Instant inspectedAt;

        FakeInspection(UUID pieceOperationId, QcInspectionDecision decision, Instant inspectedAt) {
            this.pieceOperationId = pieceOperationId;
            this.decision = decision;
            this.inspectedAt = inspectedAt;
        }

        QcInspectionDecision decision() { return decision; }
    }

    private static final class FakeValue {
        final UUID pieceOperationId;
        final UUID stepParameterId;
        QcValueStatus status;
        BigDecimal valNumeric;
        Boolean valBool;
        String valText;
        String valOptionCode;
        String valOptionLabel;
        UUID valFileId;
        BigDecimal judgedMin;
        BigDecimal judgedMax;
        BigDecimal judgedTarget;
        String result;
        Instant updatedAt;

        FakeValue(UUID pieceOperationId, UUID stepParameterId, QcValueStatus status, BigDecimal valNumeric,
                Boolean valBool, String valText, String valOptionCode, String valOptionLabel, UUID valFileId,
                BigDecimal judgedMin, BigDecimal judgedMax, BigDecimal judgedTarget, String result, Instant updatedAt) {
            this.pieceOperationId = pieceOperationId;
            this.stepParameterId = stepParameterId;
            this.status = status;
            this.valNumeric = valNumeric;
            this.valBool = valBool;
            this.valText = valText;
            this.valOptionCode = valOptionCode;
            this.valOptionLabel = valOptionLabel;
            this.valFileId = valFileId;
            this.judgedMin = judgedMin;
            this.judgedMax = judgedMax;
            this.judgedTarget = judgedTarget;
            this.result = result;
            this.updatedAt = updatedAt;
        }

        FakeValue(UUID pieceOperationId, UUID stepParameterId, QcValueStatus status, BigDecimal valNumeric,
                Boolean valBool, String valText, String valOptionCode, String valOptionLabel, UUID valFileId,
                BigDecimal judgedMin, BigDecimal judgedMax, String result, Instant updatedAt) {
            this(pieceOperationId, stepParameterId, status, valNumeric, valBool, valText, valOptionCode,
                    valOptionLabel, valFileId, judgedMin, judgedMax, null, result, updatedAt);
        }

        QcValueStatus status() { return status; }
        BigDecimal judgedMin() { return judgedMin; }
        BigDecimal judgedMax() { return judgedMax; }
        BigDecimal judgedTarget() { return judgedTarget; }
        String result() { return result; }
    }

    private static final class FakeQcSubmitRepository implements QcExecutionRepository {
        QcStepContextRow stepContext;
        final Map<UUID, FakeOp> ops = new LinkedHashMap<>();
        final Map<UUID, String> pieceStatuses = new HashMap<>();
        final Map<UUID, FakeInspection> inspections = new HashMap<>();
        final List<QcStepParameterSpecRow> specs = new ArrayList<>();
        final List<OperatorSubmittedValueRow> operatorValues = new ArrayList<>();
        final Map<String, FakeValue> storedValues = new LinkedHashMap<>();
        final Map<UUID, NextOperationCandidateRow> nextCandidates = new HashMap<>();
        final List<UUID> nextReadyOpIds = new ArrayList<>();
        final List<QcPieceEventInsert> insertedEvents = new ArrayList<>();
        final AtomicInteger sqlCallCount = new AtomicInteger(0);
        boolean deleteBlankCalled;
        int insertEventsCallCount;
        int lastSubmittedUpdatesCount;

        @Override
        public Optional<QcStepContextRow> findStepContext(UUID scProductId, UUID snapshotStepId) {
            sqlCallCount.incrementAndGet();
            return Optional.ofNullable(stepContext);
        }

        @Override
        public Optional<QcStepContextRow> lockStepContext(UUID scProductId, UUID snapshotStepId) {
            sqlCallCount.incrementAndGet();
            return Optional.ofNullable(stepContext);
        }

        @Override
        public void lockDailyPriorityEntries(UUID scProductId, UUID snapshotStepId) {
            sqlCallCount.incrementAndGet();
        }

        @Override
        public List<QcPieceOperationRow> lockPieceOperationsForQcOpen(List<UUID> pieceOperationIds) {
            return List.of();
        }

        @Override
        public int markPieceOperationsQcInProgress(List<UUID> pieceOperationIds, UUID actorId, Instant now) {
            return 0;
        }

        @Override
        public void upsertClaimedQcInspections(List<QcInspectionClaimUpsert> claims) {
        }

        @Override
        public List<QcPieceOperationRow> findQcInProgressPieceOperations(UUID scProductId, UUID snapshotStepId) {
            return List.of();
        }

        @Override
        public List<QcPieceOperationRow> lockPieceOperationsForQcGrid(List<UUID> pieceOperationIds) {
            sqlCallCount.incrementAndGet();
            return findPieceOperationsForQcGridInternal(pieceOperationIds);
        }

        @Override
        public List<QcPieceOperationRow> findPieceOperationsForQcGrid(List<UUID> pieceOperationIds) {
            sqlCallCount.incrementAndGet();
            return findPieceOperationsForQcGridInternal(pieceOperationIds);
        }

        private List<QcPieceOperationRow> findPieceOperationsForQcGridInternal(List<UUID> pieceOperationIds) {
            List<QcPieceOperationRow> list = new ArrayList<>();
            for (UUID id : pieceOperationIds) {
                FakeOp op = ops.get(id);
                if (op != null) {
                    list.add(op.toRow());
                }
            }
            return list;
        }

        @Override
        public List<QcStepParameterSpecRow> findStepParameterSpecs(UUID snapshotStepId) {
            sqlCallCount.incrementAndGet();
            return List.copyOf(specs);
        }

        @Override
        public List<OperatorSubmittedValueRow> findSubmittedOperatorValues(List<UUID> pieceOperationIds) {
            return List.copyOf(operatorValues);
        }

        @Override
        public List<MeasurementValueRow> findMeasurementValuesByPieceOperationIds(List<UUID> pieceOperationIds) {
            sqlCallCount.incrementAndGet();
            Set<UUID> idSet = Set.copyOf(pieceOperationIds);
            List<MeasurementValueRow> res = new ArrayList<>();
            for (FakeValue v : storedValues.values()) {
                if (idSet.contains(v.pieceOperationId)) {
                    res.add(new MeasurementValueRow(
                            UUID.randomUUID(), UUID.randomUUID(), v.pieceOperationId, v.stepParameterId,
                            v.status, v.valNumeric, v.valBool, v.valText, v.valOptionCode, v.valOptionLabel,
                            v.valFileId, v.result, v.updatedAt, null, null, null));
                }
            }
            return res;
        }

        @Override
        public void upsertDraftMeasurementValues(List<QcDraftValueUpsert> values, UUID actorId, Instant now) {
            sqlCallCount.incrementAndGet();
        }

        @Override
        public int bumpPieceOperationVersions(List<UUID> pieceOperationIds) {
            sqlCallCount.incrementAndGet();
            return pieceOperationIds.size();
        }

        @Override
        public int deleteBlankOptionalQcDrafts(List<UUID> pieceOperationIds) {
            sqlCallCount.incrementAndGet();
            deleteBlankCalled = true;
            Set<UUID> idSet = Set.copyOf(pieceOperationIds);
            int removed = 0;
            var it = storedValues.values().iterator();
            while (it.hasNext()) {
                FakeValue v = it.next();
                if (idSet.contains(v.pieceOperationId) && v.status == QcValueStatus.DRAFT
                        && v.valNumeric == null && v.valBool == null && v.valText == null
                        && v.valOptionCode == null && v.valFileId == null) {
                    it.remove();
                    removed++;
                }
            }
            return removed;
        }

        @Override
        public int markMeasurementValuesSubmitted(List<QcSubmittedValueUpdate> updates, UUID actorId, Instant now) {
            sqlCallCount.incrementAndGet();
            lastSubmittedUpdatesCount = updates.size();
            for (QcSubmittedValueUpdate u : updates) {
                FakeValue v = storedValues.get(key(u.pieceOperationId(), u.stepParameterId()));
                if (v != null && v.status == QcValueStatus.DRAFT) {
                    v.status = QcValueStatus.SUBMITTED;
                    v.judgedMin = u.judgedMin();
                    v.judgedMax = u.judgedMax();
                    v.judgedTarget = u.judgedTarget();
                    v.result = u.result();
                }
            }
            return updates.size();
        }

        @Override
        public int markPieceOperationsQcDecided(
                List<QcPieceOperationDecisionUpdate> updates, UUID actorId, Instant now) {
            sqlCallCount.incrementAndGet();
            int count = 0;
            for (QcPieceOperationDecisionUpdate u : updates) {
                FakeOp op = ops.get(u.pieceOperationId());
                if (op != null && "QC_IN_PROGRESS".equals(op.status)) {
                    op.status = u.targetStatus();
                    op.qcDecidedAt = now;
                    op.qcDecidedBy = actorId;
                    op.completedAt = now;
                    op.completedBy = actorId;
                    op.version++;
                    count++;
                }
            }
            return count;
        }

        @Override
        public int markQcInspectionsDecided(List<QcInspectionDecisionUpdate> updates, Instant now) {
            sqlCallCount.incrementAndGet();
            int count = 0;
            for (QcInspectionDecisionUpdate u : updates) {
                FakeInspection insp = inspections.get(u.pieceOperationId());
                if (insp != null && insp.decision == QcInspectionDecision.CLAIMED_IN_PROGRESS) {
                    insp.decision = u.decision();
                    insp.inspectedAt = now;
                    count++;
                }
            }
            return count;
        }

        @Override
        public List<QcPieceLockRow> lockPiecesByIdOrder(List<UUID> pieceIds) {
            return List.of();
        }

        @Override
        public List<NextOperationCandidateRow> findNextPendingOperationsForPieces(List<UUID> pieceIds) {
            sqlCallCount.incrementAndGet();
            List<NextOperationCandidateRow> res = new ArrayList<>();
            for (UUID pieceId : pieceIds) {
                NextOperationCandidateRow row = nextCandidates.get(pieceId);
                if (row != null) {
                    res.add(row);
                }
            }
            return res;
        }

        @Override
        public List<UUID> findPiecesWithUnresolvedOperations(
                List<UUID> pieceIds, List<UUID> excludePieceOperationIds) {
            sqlCallCount.incrementAndGet();
            return List.of();
        }

        @Override
        public int markPieceOperationsReady(List<UUID> pieceOperationIds) {
            sqlCallCount.incrementAndGet();
            nextReadyOpIds.addAll(pieceOperationIds);
            return pieceOperationIds.size();
        }

        @Override
        public int updatePiecesStatus(List<QcPieceStatusUpdate> updates, Instant now) {
            sqlCallCount.incrementAndGet();
            for (QcPieceStatusUpdate u : updates) {
                pieceStatuses.put(u.pieceId(), u.targetStatus());
            }
            return updates.size();
        }

        @Override
        public void insertPieceEvents(List<QcPieceEventInsert> events) {
            sqlCallCount.incrementAndGet();
            insertEventsCallCount++;
            insertedEvents.addAll(events);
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
        private final Map<String, String> responses = new HashMap<>();

        InMemoryIdempotencyService() {
            super(null, null);
        }

        @Override
        public Optional<String> begin(String key, String requestHash) {
            String existingHash = hashes.get(key);
            if (existingHash == null) {
                hashes.put(key, requestHash);
                return Optional.empty();
            }
            if (!existingHash.equals(requestHash)) {
                throw new ConflictException(ErrorCode.ERR_IDEMPOTENCY, "Idempotency key reused with different request");
            }
            return Optional.ofNullable(responses.get(key));
        }

        @Override
        public void complete(String key, String responseJson) {
            responses.put(key, responseJson);
        }
    }

    private static final class NoOpTransactionManager implements PlatformTransactionManager {
        @Override public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }
        @Override public void commit(TransactionStatus status) { }
        @Override public void rollback(TransactionStatus status) { }
    }
}
