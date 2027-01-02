package com.velan.production.execution.internal.application;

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

import com.velan.production.execution.api.ApplyToAllRequest;
import com.velan.production.execution.api.ReviewPieceOperationsRequest;
import com.velan.production.execution.api.ReviewPieceOperationsResponse;
import com.velan.production.execution.api.SaveOperatorGridRequest;
import com.velan.production.execution.api.SubmitPieceOperationsRequest;
import com.velan.production.execution.api.SubmitPieceOperationsResponse;
import com.velan.production.execution.internal.domain.OperatorExecutionRepository;
import com.velan.production.execution.internal.domain.ToleranceFlag;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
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
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class OperatorSubmitTests {

    private static final Instant NOW = Instant.parse("2026-12-08T14:00:00Z");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private FakeSubmitRepository repo;
    private InMemoryIdempotencyService idempotency;
    private AuditService auditService;
    private OperatorExecutionService service;
    private DailyPriorityEntryCompletionService completionService;

    private UUID op1Id;
    private UUID op2Id;
    private AuthenticatedUser op1;
    private AuthenticatedUser op2;
    private UUID entryId;
    private UUID scId;
    private UUID scProductId;
    private UUID stepId;
    private UUID operationId;

    private UUID paramStaticNum;
    private UUID paramDynNum;
    private UUID paramOptionalText;

    @BeforeEach
    void setUp() {
        repo = new FakeSubmitRepository();
        idempotency = new InMemoryIdempotencyService();
        auditService = mock(AuditService.class);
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

        service = new OperatorExecutionService(
                repo, idempotency, auditService, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC),
                null, memoryStorage, fileService, storageProperties, txTemplate);
        completionService = new DailyPriorityEntryCompletionService(repo);

        op1Id = UUID.randomUUID();
        op2Id = UUID.randomUUID();
        op1 = new AuthenticatedUser(op1Id, "op1", List.of("OPERATOR"), false);
        op2 = new AuthenticatedUser(op2Id, "op2", List.of("OPERATOR"), false);
        entryId = UUID.randomUUID();
        scId = UUID.randomUUID();
        scProductId = UUID.randomUUID();
        stepId = UUID.randomUUID();
        operationId = UUID.randomUUID();

        repo.entry = new OperatorExecutionRepository.DailyPriorityEntryLockRow(
                entryId, scId, scProductId, stepId, operationId, op1Id,
                "ACTIVE", null, "ACTIVE", "ISSUED", "IN_HOUSE", null);

        paramStaticNum = UUID.randomUUID();
        paramDynNum = UUID.randomUUID();
        paramOptionalText = UUID.randomUUID();

        repo.specs.addAll(List.of(
                new OperatorExecutionRepository.StepParameterSpecRow(
                        paramStaticNum, "LEN", "Length", "STATIC", "NUMERIC", false,
                        new BigDecimal("50.0000"), null, null, null, null, null, null),
                new OperatorExecutionRepository.StepParameterSpecRow(
                        paramDynNum, "OD", "Outer Dia", "DYNAMIC", "NUMERIC", false,
                        null, null, null, new BigDecimal("19.9500"), new BigDecimal("20.0000"),
                        new BigDecimal("20.0500"), null),
                new OperatorExecutionRepository.StepParameterSpecRow(
                        paramOptionalText, "REM", "Remark", "STATIC", "TEXT", true,
                        null, null, null, null, null, null, null)
        ));
    }

    @Test
    void reviewListsMissingParametersCountsFlagsAndChangesNoState() {
        UUID poComplete = addOpenedOp("SC1/P1/001", 0L);
        UUID poIncomplete = addOpenedOp("SC1/P1/002", 0L);

        // Complete piece has static mismatch + dynamic out-of-range
        putDraftNumeric(poComplete, paramStaticNum, new BigDecimal("55.0"), "FAIL");
        putDraftNumeric(poComplete, paramDynNum, new BigDecimal("25.0"), "FAIL");

        // Incomplete piece has only paramStaticNum (in range) and misses paramDynNum
        putDraftNumeric(poIncomplete, paramStaticNum, new BigDecimal("50.0"), "PASS");

        ReviewPieceOperationsResponse resp = service.review(
                new ReviewPieceOperationsRequest(entryId, List.of(poComplete, poIncomplete)), op1);

        assertEquals(1, resp.completePieces().size());
        assertEquals(poComplete, resp.completePieces().getFirst().pieceOperationId());
        assertEquals(1, resp.incompletePieces().size());
        assertEquals(poIncomplete, resp.incompletePieces().getFirst().pieceOperationId());
        assertEquals(1, resp.incompletePieces().getFirst().missingRequiredParameters().size());
        assertEquals("OD", resp.incompletePieces().getFirst().missingRequiredParameters().getFirst().code());
        assertEquals(1, resp.staticMismatchCount());
        assertEquals(1, resp.outOfToleranceCount());
        assertEquals(2, resp.flaggedCells().size());
        assertEquals(ToleranceFlag.STATIC_MISMATCH, resp.flaggedCells().get(0).toleranceFlag());
        assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, resp.flaggedCells().get(1).toleranceFlag());

        // No state changed, no audit row
        assertEquals("OPENED", repo.ops.get(poComplete).status());
        assertEquals("DRAFT", repo.storedValues.get(key(poComplete, paramStaticNum)).status());
        verifyNoInteractions(auditService);
    }

    @Test
    void submitSucceedsForCompletePieceOperation() {
        UUID poId = addOpenedOp("SC1/P1/001", 1L);
        putDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");

        SubmitPieceOperationsResponse resp = service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poId, 1L))),
                "sub-1", op1);

        assertEquals(1, resp.submittedCount());
        assertEquals(0, resp.incompleteCount());
        assertEquals("QC_PENDING", resp.submittedPieces().getFirst().status());
        assertEquals(2L, resp.submittedPieces().getFirst().version());
        assertEquals("SUBMITTED", repo.storedValues.get(key(poId, paramStaticNum)).status());
        assertEquals("SUBMITTED", repo.storedValues.get(key(poId, paramDynNum)).status());
        assertEquals(1, repo.insertedEvents.size());
        assertEquals("OPERATOR_VALUES_SUBMITTED", repo.insertedEvents.getFirst().eventType());
    }

    @Test
    void emptyRequiredParameterBlocksSubmitAndNamesIt() {
        UUID poId = addOpenedOp("SC1/P1/001", 0L);
        putDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");

        SubmitPieceOperationsResponse resp = service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "sub-empty-req", op1);

        assertEquals(0, resp.submittedCount());
        assertEquals(1, resp.incompleteCount());
        assertEquals("OD", resp.incompletePieces().getFirst().missingRequiredParameters().getFirst().code());
        assertEquals("OPENED", repo.ops.get(poId).status());
    }

    @Test
    void optionalTextMayBeEmptyAndDraftRowIsOmitted() {
        UUID poId = addOpenedOp("SC1/P1/001", 0L);
        putDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");
        // Simulate cleared optional TEXT draft row (all val_* null)
        repo.storedValues.put(key(poId, paramOptionalText), new FakeValue(
                UUID.randomUUID(), poId, paramOptionalText, "DRAFT",
                null, null, null, null, null, null, null, null, null, null));

        SubmitPieceOperationsResponse resp = service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "sub-opt-text", op1);

        assertEquals(1, resp.submittedCount());
        assertNull(repo.storedValues.get(key(poId, paramOptionalText)));
        assertEquals(1, repo.deleteBlankCalls);
    }

    @Test
    void staticMismatchDoesNotBlockSubmit() {
        UUID poId = addOpenedOp("SC1/P1/001", 0L);
        putDraftNumeric(poId, paramStaticNum, new BigDecimal("99.0"), "FAIL");
        putDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");

        SubmitPieceOperationsResponse resp = service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "sub-static-fail", op1);

        assertEquals(1, resp.submittedCount());
        assertEquals("FAIL", repo.storedValues.get(key(poId, paramStaticNum)).result());
        assertEquals("QC_PENDING", repo.ops.get(poId).status());
    }

    @Test
    void dynamicOutOfRangeDoesNotBlockSubmit() {
        UUID poId = addOpenedOp("SC1/P1/001", 0L);
        putDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putDraftNumeric(poId, paramDynNum, new BigDecimal("25.0"), "FAIL");

        SubmitPieceOperationsResponse resp = service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "sub-dyn-fail", op1);

        assertEquals(1, resp.submittedCount());
        assertEquals("FAIL", repo.storedValues.get(key(poId, paramDynNum)).result());
        assertEquals("QC_PENDING", repo.ops.get(poId).status());
    }

    @Test
    void judgedSnapshotIsFilled() {
        UUID poId = addOpenedOp("SC1/P1/001", 0L);
        putDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");

        service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "sub-judged", op1);

        FakeValue staticVal = repo.storedValues.get(key(poId, paramStaticNum));
        assertEquals(new BigDecimal("50.0000"), staticVal.judgedTarget());
        assertNull(staticVal.judgedMin());
        assertNull(staticVal.judgedMax());

        FakeValue dynVal = repo.storedValues.get(key(poId, paramDynNum));
        assertEquals(new BigDecimal("19.9500"), dynVal.judgedMin());
        assertEquals(new BigDecimal("20.0000"), dynVal.judgedTarget());
        assertEquals(new BigDecimal("20.0500"), dynVal.judgedMax());
    }

    @Test
    void resultIsRecomputedOnServer() {
        UUID poId = addOpenedOp("SC1/P1/001", 0L);
        // Simulate stale/tampered draft result "PASS" on an out-of-range value
        putDraftNumeric(poId, paramStaticNum, new BigDecimal("55.0"), "PASS");
        putDraftNumeric(poId, paramDynNum, new BigDecimal("25.0"), "PASS");

        service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "sub-recompute", op1);

        assertEquals("FAIL", repo.storedValues.get(key(poId, paramStaticNum)).result());
        assertEquals("FAIL", repo.storedValues.get(key(poId, paramDynNum)).result());
    }

    @Test
    void staleVersionReturns409AndSubmitsNothing() {
        UUID po1 = addOpenedOp("SC1/P1/001", 2L);
        UUID po2 = addOpenedOp("SC1/P1/002", 1L);
        putDraftNumeric(po1, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putDraftNumeric(po1, paramDynNum, new BigDecimal("20.0"), "PASS");
        putDraftNumeric(po2, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putDraftNumeric(po2, paramDynNum, new BigDecimal("20.0"), "PASS");

        assertThrows(ConflictException.class, () -> service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(po1, 2L),
                        new SubmitPieceOperationsRequest.SubmitRowRef(po2, 0L))), // stale
                "sub-stale", op1));

        assertEquals("OPENED", repo.ops.get(po1).status());
        assertEquals("OPENED", repo.ops.get(po2).status());
        assertTrue(repo.insertedEvents.isEmpty());
    }

    @Test
    void notOpenedIsRejected() {
        UUID poId = addOp("SC1/P1/001", "READY", 0L, null);
        assertThrows(BusinessRuleException.class, () -> service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "sub-not-opened", op1));
    }

    @Test
    void anotherOperatorsEntryIsRejected() {
        UUID poId = addOpenedOp("SC1/P1/001", 0L);
        assertThrows(AccessDeniedException.class, () -> service.review(
                new ReviewPieceOperationsRequest(entryId, List.of(poId)), op2));
        assertThrows(AccessDeniedException.class, () -> service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "sub-other-op", op2));
    }

    @Test
    void idempotencyKeyIsRequiredAndReplayReturnsSameResult() {
        UUID poId = addOpenedOp("SC1/P1/001", 0L);
        putDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");

        SubmitPieceOperationsRequest req = new SubmitPieceOperationsRequest(entryId, List.of(
                new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L)));

        assertThrows(ValidationException.class, () -> service.submit(req, "   ", op1));

        SubmitPieceOperationsResponse first = service.submit(req, "idem-sub-1", op1);
        SubmitPieceOperationsResponse replay = service.submit(req, "idem-sub-1", op1);

        assertEquals(first, replay);
        assertEquals(1, repo.markSubmittedCalls);
    }

    @Test
    void batchBehaviorSubmitsCompleteAndReportsIncomplete() {
        UUID poComplete = addOpenedOp("SC1/P1/001", 0L);
        UUID poIncomplete = addOpenedOp("SC1/P1/002", 0L);
        putDraftNumeric(poComplete, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putDraftNumeric(poComplete, paramDynNum, new BigDecimal("20.0"), "PASS");
        putDraftNumeric(poIncomplete, paramStaticNum, new BigDecimal("50.0"), "PASS");

        SubmitPieceOperationsResponse resp = service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poComplete, 0L),
                        new SubmitPieceOperationsRequest.SubmitRowRef(poIncomplete, 0L))),
                "sub-batch-mixed", op1);

        assertEquals(1, resp.submittedCount());
        assertEquals(1, resp.incompleteCount());
        assertEquals(poComplete, resp.submittedPieces().getFirst().pieceOperationId());
        assertEquals(poIncomplete, resp.incompletePieces().getFirst().pieceOperationId());
        assertEquals("QC_PENDING", repo.ops.get(poComplete).status());
        assertEquals("OPENED", repo.ops.get(poIncomplete).status());
    }

    @Test
    void saveApplyToAllAndFileUploadAreRejectedAfterSubmit() {
        UUID poId = addOpenedOp("SC1/P1/001", 0L);
        UUID otherOpened = addOpenedOp("SC1/P1/002", 0L);
        putDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");

        service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "sub-lock-edits", op1);

        // Save after submit rejected
        assertThrows(BusinessRuleException.class, () -> service.saveGrid(
                new SaveOperatorGridRequest(entryId, List.of(
                        new SaveOperatorGridRequest.RowInput(poId, 1L, List.of(
                                new SaveOperatorGridRequest.CellInput(paramStaticNum, MAPPER.readTree("50")))))),
                op1));

        // Apply-to-all targeting submitted row rejected
        assertThrows(BusinessRuleException.class, () -> service.applyToAll(
                new ApplyToAllRequest(entryId, otherOpened, List.of(
                        new ApplyToAllRequest.TargetRowRef(poId, 1L)), true),
                op1));

        // File upload after submit rejected
        MockMultipartFile png = new MockMultipartFile(
                "file", "sig.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01});
        assertThrows(BusinessRuleException.class, () -> service.uploadValueFile(
                entryId, poId, paramOptionalText, 1L, png, op1));
    }

    @Test
    void pieceOperationGoesToQcPending() {
        UUID poId = addOpenedOp("SC1/P1/001", 0L);
        putDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");

        service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "sub-qc-pending", op1);

        assertEquals("QC_PENDING", repo.ops.get(poId).status());
        assertEquals(NOW, repo.ops.get(poId).submittedAt());
    }

    @Test
    void entryStaysActiveAfterSubmit() {
        UUID poId = addOpenedOp("SC1/P1/001", 0L);
        putDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
        putDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");

        service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L))),
                "sub-entry-active", op1);

        assertEquals("ACTIVE", repo.entry.status());
        assertEquals(0, repo.markEntryDoneCalls);
    }

    @Test
    void completionPortMarksDoneOnlyWhenAllPiecesArePassedConcessionOrBypassed() {
        addOp("SC1/P1/001", "PASSED", 2L, NOW);
        UUID po2 = addOp("SC1/P1/002", "QC_PENDING", 1L, NOW);

        // Not all QC-completed yet -> remains ACTIVE
        int updatedBefore = completionService.markDoneIfCompleted(scProductId, stepId, op1Id, NOW);
        assertEquals(0, updatedBefore);
        assertEquals("ACTIVE", repo.entry.status());

        // Move po2 to CONCESSION_ACCEPTED and add a BYPASSED piece -> now all are PASSED/CONCESSION_ACCEPTED/BYPASSED
        repo.ops.put(po2, new FakeOp(po2, scId, UUID.randomUUID(), scProductId, stepId, "SC1/P1/002",
                "CONCESSION_ACCEPTED", 2L, NOW));
        addOp("SC1/P1/003", "BYPASSED", 1L, null);

        int updatedAfter = completionService.markDoneIfCompleted(scProductId, stepId, op1Id, NOW);
        assertEquals(1, updatedAfter);
        assertEquals("DONE", repo.entry.status());
    }

    @Test
    void oneAuditRowPerSubmitRequest() {
        UUID po1 = addOpenedOp("SC1/P1/001", 0L);
        UUID po2 = addOpenedOp("SC1/P1/002", 0L);
        for (UUID poId : List.of(po1, po2)) {
            putDraftNumeric(poId, paramStaticNum, new BigDecimal("50.0"), "PASS");
            putDraftNumeric(poId, paramDynNum, new BigDecimal("20.0"), "PASS");
        }

        service.submit(
                new SubmitPieceOperationsRequest(entryId, List.of(
                        new SubmitPieceOperationsRequest.SubmitRowRef(po1, 0L),
                        new SubmitPieceOperationsRequest.SubmitRowRef(po2, 0L))),
                "sub-audit-1", op1);

        verify(auditService, times(1)).record(any(AuditEvent.class), eq(op1Id), eq("OPERATOR"));
    }

    @Test
    void boundedSqlFor150By15() {
        repo.specs.clear();
        List<UUID> paramIds = new ArrayList<>(15);
        for (int p = 0; p < 15; p++) {
            UUID pid = UUID.randomUUID();
            paramIds.add(pid);
            repo.specs.add(new OperatorExecutionRepository.StepParameterSpecRow(
                    pid, "P" + p, "Param " + p, "DYNAMIC", "NUMERIC", false,
                    null, null, null, new BigDecimal("10.0"), new BigDecimal("15.0"),
                    new BigDecimal("20.0"), null));
        }

        List<SubmitPieceOperationsRequest.SubmitRowRef> refs = new ArrayList<>(150);
        for (int i = 0; i < 150; i++) {
            UUID poId = addOpenedOp("SC1/P1/" + String.format("%03d", i + 1), 0L);
            refs.add(new SubmitPieceOperationsRequest.SubmitRowRef(poId, 0L));
            for (UUID pid : paramIds) {
                putDraftNumeric(poId, pid, new BigDecimal("15.0"), "PASS");
            }
        }

        repo.totalRepoQueries.set(0);
        SubmitPieceOperationsResponse resp = service.submit(
                new SubmitPieceOperationsRequest(entryId, refs), "sub-scale-150", op1);

        assertEquals(150, resp.submittedCount());
        // 1 lockEntry + 1 lockPieceOps + 1 findSpecs + 1 findValues + 1 markValuesSubmitted + 1 markPieceOpsSubmitted + 1 insertEvents = 7 repo SQL
        assertEquals(7, repo.totalRepoQueries.get());
    }

    private UUID addOpenedOp(String serial, long version) {
        return addOp(serial, "OPENED", version, null);
    }

    private UUID addOp(String serial, String status, long version, Instant submittedAt) {
        UUID id = UUID.randomUUID();
        repo.ops.put(id, new FakeOp(id, scId, UUID.randomUUID(), scProductId, stepId, serial, status, version, submittedAt));
        return id;
    }

    private void putDraftNumeric(UUID poId, UUID paramId, BigDecimal val, String result) {
        repo.storedValues.put(key(poId, paramId), new FakeValue(
                UUID.randomUUID(), poId, paramId, "DRAFT",
                val, null, null, null, null, null,
                null, null, null, result));
    }

    private static String key(UUID poId, UUID paramId) {
        return poId + ":" + paramId;
    }

    private record FakeOp(
            UUID id,
            UUID scId,
            UUID pieceId,
            UUID scProductId,
            UUID snapshotStepId,
            String serialNumber,
            String status,
            long version,
            Instant submittedAt) {
    }

    private record FakeValue(
            UUID id,
            UUID pieceOperationId,
            UUID stepParameterId,
            String status,
            BigDecimal valNumeric,
            Boolean valBool,
            String valText,
            String valOptionCode,
            String valOptionLabel,
            UUID valFileId,
            BigDecimal judgedMin,
            BigDecimal judgedMax,
            BigDecimal judgedTarget,
            String result) {
    }

    private static final class NoOpTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override public void commit(TransactionStatus status) {}
        @Override public void rollback(TransactionStatus status) {}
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

    private static final class FakeSubmitRepository implements OperatorExecutionRepository {
        DailyPriorityEntryLockRow entry;
        final Map<UUID, FakeOp> ops = new LinkedHashMap<>();
        final List<StepParameterSpecRow> specs = new ArrayList<>();
        final Map<String, FakeValue> storedValues = new LinkedHashMap<>();
        final List<PieceOperationEventInsert> insertedEvents = new ArrayList<>();
        final AtomicInteger totalRepoQueries = new AtomicInteger();
        int deleteBlankCalls = 0;
        int markSubmittedCalls = 0;
        int markEntryDoneCalls = 0;

        @Override
        public Optional<DailyPriorityEntryLockRow> lockDailyPriorityEntry(UUID entryId) {
            totalRepoQueries.incrementAndGet();
            return entry != null && entry.id().equals(entryId) ? Optional.of(entry) : Optional.empty();
        }

        @Override
        public Optional<DailyPriorityEntryLockRow> findDailyPriorityEntry(UUID entryId) {
            totalRepoQueries.incrementAndGet();
            return entry != null && entry.id().equals(entryId) ? Optional.of(entry) : Optional.empty();
        }

        @Override
        public List<PieceOperationGridRow> lockPieceOperationsForGrid(List<UUID> pieceOperationIds) {
            return findPieceOperationsForGrid(pieceOperationIds);
        }

        @Override
        public List<PieceOperationGridRow> findPieceOperationsForGrid(List<UUID> pieceOperationIds) {
            totalRepoQueries.incrementAndGet();
            List<PieceOperationGridRow> res = new ArrayList<>();
            for (UUID id : pieceOperationIds) {
                FakeOp o = ops.get(id);
                if (o != null) {
                    res.add(new PieceOperationGridRow(
                            o.id(), o.scId(), o.pieceId(), o.snapshotStepId(),
                            o.status(), o.version(), o.scProductId(), o.submittedAt(), o.serialNumber()));
                }
            }
            return res;
        }

        @Override
        public List<StepParameterSpecRow> findStepParameterSpecs(UUID snapshotStepId) {
            totalRepoQueries.incrementAndGet();
            return List.copyOf(specs);
        }

        @Override
        public List<OperatorValueRow> findOperatorValuesByPieceOperationIds(List<UUID> pieceOperationIds) {
            totalRepoQueries.incrementAndGet();
            return storedValues.values().stream()
                    .filter(v -> pieceOperationIds.contains(v.pieceOperationId()))
                    .map(v -> new OperatorValueRow(
                            v.id(), v.pieceOperationId(), v.stepParameterId(), v.status(),
                            v.valNumeric(), v.valBool(), v.valText(), v.valOptionCode(),
                            v.valOptionLabel(), v.valFileId(), v.result(), NOW, null))
                    .toList();
        }

        @Override
        public int deleteBlankOptionalDrafts(List<UUID> pieceOperationIds) {
            totalRepoQueries.incrementAndGet();
            deleteBlankCalls++;
            int removed = 0;
            var it = storedValues.entrySet().iterator();
            while (it.hasNext()) {
                FakeValue v = it.next().getValue();
                if (pieceOperationIds.contains(v.pieceOperationId())
                        && "DRAFT".equals(v.status())
                        && v.valNumeric() == null
                        && v.valBool() == null
                        && v.valText() == null
                        && v.valOptionCode() == null
                        && v.valFileId() == null) {
                    it.remove();
                    removed++;
                }
            }
            return removed;
        }

        @Override
        public int markValuesSubmitted(List<SubmittedValueUpdate> updates, UUID actorId, Instant now) {
            totalRepoQueries.incrementAndGet();
            int count = 0;
            for (SubmittedValueUpdate u : updates) {
                String k = key(u.pieceOperationId(), u.stepParameterId());
                FakeValue v = storedValues.get(k);
                if (v != null && "DRAFT".equals(v.status())) {
                    storedValues.put(k, new FakeValue(
                            v.id(), v.pieceOperationId(), v.stepParameterId(), "SUBMITTED",
                            v.valNumeric(), v.valBool(), v.valText(), v.valOptionCode(),
                            v.valOptionLabel(), v.valFileId(),
                            u.judgedMin(), u.judgedMax(), u.judgedTarget(), u.result()));
                    count++;
                }
            }
            return count;
        }

        @Override
        public int markPieceOperationsSubmitted(List<UUID> pieceOperationIds, UUID actorId, Instant now) {
            totalRepoQueries.incrementAndGet();
            markSubmittedCalls++;
            int count = 0;
            for (UUID id : pieceOperationIds) {
                FakeOp o = ops.get(id);
                if (o != null && "OPENED".equals(o.status())) {
                    ops.put(id, new FakeOp(
                            o.id(), o.scId(), o.pieceId(), o.scProductId(), o.snapshotStepId(),
                            o.serialNumber(), "QC_PENDING", o.version() + 1, now));
                    count++;
                }
            }
            return count;
        }

        @Override
        public void insertPieceEvents(List<PieceOperationEventInsert> events) {
            totalRepoQueries.incrementAndGet();
            insertedEvents.addAll(events);
        }

        @Override
        public boolean areAllPieceOperationsQcCompleted(UUID scProductId, UUID snapshotStepId) {
            List<FakeOp> matching = ops.values().stream()
                    .filter(o -> o.scProductId().equals(scProductId) && o.snapshotStepId().equals(snapshotStepId))
                    .toList();
            return !matching.isEmpty() && matching.stream().allMatch(o ->
                    "PASSED".equals(o.status())
                            || "CONCESSION_ACCEPTED".equals(o.status())
                            || "BYPASSED".equals(o.status()));
        }

        @Override
        public int markDailyPriorityEntriesDone(UUID scProductId, UUID snapshotStepId, UUID actorId, Instant now) {
            if (entry != null
                    && entry.scProductId().equals(scProductId)
                    && entry.snapshotStepId().equals(snapshotStepId)
                    && "ACTIVE".equals(entry.status())) {
                markEntryDoneCalls++;
                entry = new DailyPriorityEntryLockRow(
                        entry.id(), entry.scId(), entry.scProductId(), entry.snapshotStepId(),
                        entry.operationId(), entry.operatorId(), "DONE", entry.targetQuantity(),
                        entry.scStatus(), entry.materialStatus(), entry.operationKind(), entry.defaultMachineId());
                return 1;
            }
            return 0;
        }

        @Override public List<PieceOperationExecutionRow> lockPieceOperationsForStart(List<UUID> ids) { return List.of(); }
        @Override public long countStartedOrCompletedForStep(UUID p, UUID s) { return 0; }
        @Override public long countStartedOrCompletedForEntry(UUID entryId) { return 0; }
        @Override public boolean isMachineAllowedForOperation(UUID o, UUID m) { return false; }
        @Override public boolean operationHasMachines(UUID o) { return false; }
        @Override public int markPieceOperationsOpened(List<UUID> ids, UUID m, UUID a, Instant n) { return 0; }
        @Override public void upsertDraftValues(List<DraftValueUpsert> v, UUID a, Instant n) {}
        @Override public int bumpPieceOperationVersions(List<UUID> ids) { return 0; }
    }
}
