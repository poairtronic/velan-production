package com.velan.production.execution.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import com.velan.production.execution.api.OperatorGridResponse;
import com.velan.production.execution.api.OperatorValueFileUploadResponse;
import com.velan.production.execution.api.SaveOperatorGridRequest;
import com.velan.production.execution.api.SaveOperatorGridResponse;
import com.velan.production.execution.internal.domain.OperatorExecutionRepository;
import com.velan.production.execution.internal.domain.ToleranceFlag;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ServiceUnavailableException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.storage.DisabledFileStorage;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.FileStoragePort;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OperatorGridTests {

    private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private FakeGridRepository repo;
    private AuditService auditService;
    private FileService fileService;
    private InMemoryFileStorage memoryStorage;
    private StorageProperties storageProperties;
    private TransactionTemplate txTemplate;
    private FakeTolerancesPort tolerancesPort;
    private OperatorExecutionService service;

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
    private UUID paramStaticBool;
    private UUID paramStaticSelect;
    private UUID paramDynRange;
    private UUID paramDynNoLimits;
    private UUID paramOptionalText;
    private UUID paramSignature;
    private UUID paramImage;

    @BeforeEach
    void setUp() {
        repo = new FakeGridRepository();
        auditService = mock(AuditService.class);
        fileService = mock(FileService.class);
        memoryStorage = new InMemoryFileStorage();
        storageProperties = new StorageProperties(
                "memory",
                1024L * 1024L,
                Duration.ofMinutes(5),
                20,
                new StorageProperties.LocalConfig("./.data/test"),
                null);
        txTemplate = new TransactionTemplate(new NoOpTransactionManager());
        tolerancesPort = new FakeTolerancesPort();

        service = createService(memoryStorage);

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
        paramStaticBool = UUID.randomUUID();
        paramStaticSelect = UUID.randomUUID();
        paramDynRange = UUID.randomUUID();
        paramDynNoLimits = UUID.randomUUID();
        paramOptionalText = UUID.randomUUID();
        paramSignature = UUID.randomUUID();
        paramImage = UUID.randomUUID();

        String optionsJson = "[{\"code\":\"OK\",\"label\":\"Acceptable\"},{\"code\":\"NG\",\"label\":\"Not Good\"}]";

        repo.specs.addAll(List.of(
                new OperatorExecutionRepository.StepParameterSpecRow(
                        paramStaticNum, "LEN", "Length", "STATIC", "NUMERIC", false,
                        new BigDecimal("50.0000"), null, null, null, null, null, null),
                new OperatorExecutionRepository.StepParameterSpecRow(
                        paramStaticBool, "VISUAL", "Visual Check", "STATIC", "YES_NO", false,
                        null, Boolean.TRUE, null, null, null, null, null),
                new OperatorExecutionRepository.StepParameterSpecRow(
                        paramStaticSelect, "GRADE", "Surface Grade", "STATIC", "SINGLE_SELECT", false,
                        null, null, "OK", null, null, null, optionsJson),
                new OperatorExecutionRepository.StepParameterSpecRow(
                        paramDynRange, "OD", "Outer Dia", "DYNAMIC", "NUMERIC", false,
                        null, null, null, new BigDecimal("19.9500"), new BigDecimal("20.0000"),
                        new BigDecimal("20.0500"), null),
                new OperatorExecutionRepository.StepParameterSpecRow(
                        paramDynNoLimits, "ID", "Inner Dia", "DYNAMIC", "NUMERIC", false,
                        null, null, null, null, new BigDecimal("10.0000"), null, null),
                new OperatorExecutionRepository.StepParameterSpecRow(
                        paramOptionalText, "REMARK", "Remark", "STATIC", "TEXT", true,
                        null, null, null, null, null, null, null),
                new OperatorExecutionRepository.StepParameterSpecRow(
                        paramSignature, "SIG", "Operator Sign", "STATIC", "SIGNATURE", false,
                        null, null, null, null, null, null, null),
                new OperatorExecutionRepository.StepParameterSpecRow(
                        paramImage, "PHOTO", "Part Photo", "STATIC", "IMAGE", false,
                        null, null, null, null, null, null, null)
        ));

        for (OperatorExecutionRepository.StepParameterSpecRow s : repo.specs) {
            tolerancesPort.params.add(new ToleranceParameterResponse(
                    s.stepParameterId(), s.code(), s.name(), s.dataType(), "mm", s.kind(), 1,
                    null, s.expectedNumeric(), null, s.expectedBool(), s.expectedOptionCode(), null,
                    s.minValue(), s.targetValue(), s.maxValue(), false, s.isOptional()));
        }
    }

    private OperatorExecutionService createService(FileStoragePort storage) {
        return new OperatorExecutionService(
                repo, null, auditService, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC),
                tolerancesPort, storage, fileService, storageProperties, txTemplate);
    }

    @Test
    void typeValidationForEachDataType() {
        UUID poId = addOpenedPieceOp("SC1/P1/001", 0L);

        // NUMERIC rejects string
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramStaticNum, json("\"abc\"")));
        // YES_NO rejects string
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramStaticBool, json("\"yes\"")));
        // SINGLE_SELECT rejects unknown option code and non-string
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramStaticSelect, json("\"UNKNOWN\"")));
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramStaticSelect, json("123")));
        // TEXT rejects non-string and > 1000 chars
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramOptionalText, json("42")));
        String tooLong = "\"" + "a".repeat(1001) + "\"";
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramOptionalText, json(tooLong)));
        // SIGNATURE / IMAGE rejected in text grid save
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramSignature, json("\"abc\"")));
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramImage, json("\"abc\"")));
    }

    @Test
    void staticMatchAndMismatchResults() {
        UUID poId = addOpenedPieceOp("SC1/P1/001", 0L);

        SaveOperatorGridResponse matchResp = service.saveGrid(
                new SaveOperatorGridRequest(entryId, List.of(
                        new SaveOperatorGridRequest.RowInput(poId, 0L, List.of(
                                new SaveOperatorGridRequest.CellInput(paramStaticNum, json("50.0")),
                                new SaveOperatorGridRequest.CellInput(paramStaticBool, json("true")),
                                new SaveOperatorGridRequest.CellInput(paramStaticSelect, json("\"OK\"")))))),
                op1);

        assertEquals(3, matchResp.savedCellCount());
        for (SaveOperatorGridResponse.SavedCellResult cell : matchResp.rows().getFirst().cells()) {
            assertEquals("PASS", cell.result());
            assertNull(cell.toleranceFlag());
        }

        SaveOperatorGridResponse mismatchResp = service.saveGrid(
                new SaveOperatorGridRequest(entryId, List.of(
                        new SaveOperatorGridRequest.RowInput(poId, 1L, List.of(
                                new SaveOperatorGridRequest.CellInput(paramStaticNum, json("51.0")),
                                new SaveOperatorGridRequest.CellInput(paramStaticBool, json("false")),
                                new SaveOperatorGridRequest.CellInput(paramStaticSelect, json("\"NG\"")))))),
                op1);

        for (SaveOperatorGridResponse.SavedCellResult cell : mismatchResp.rows().getFirst().cells()) {
            assertEquals("FAIL", cell.result());
            assertEquals(ToleranceFlag.STATIC_MISMATCH, cell.toleranceFlag());
        }
    }

    @Test
    void dynamicInRangeOutOfRangeAndNoLimits() {
        UUID poId = addOpenedPieceOp("SC1/P1/001", 0L);

        // Inclusive lower & upper boundaries + no-limits target-only
        SaveOperatorGridResponse inRange = service.saveGrid(
                new SaveOperatorGridRequest(entryId, List.of(
                        new SaveOperatorGridRequest.RowInput(poId, 0L, List.of(
                                new SaveOperatorGridRequest.CellInput(paramDynRange, json("19.95")),
                                new SaveOperatorGridRequest.CellInput(paramDynNoLimits, json("10.5")))))),
                op1);
        assertEquals("PASS", inRange.rows().getFirst().cells().get(0).result());
        assertNull(inRange.rows().getFirst().cells().get(0).toleranceFlag());
        assertEquals("NA", inRange.rows().getFirst().cells().get(1).result());
        assertNull(inRange.rows().getFirst().cells().get(1).toleranceFlag());

        // Inclusive upper boundary
        SaveOperatorGridResponse upperBound = saveSingleCell(poId, 1L, paramDynRange, json("20.05"));
        assertEquals("PASS", upperBound.rows().getFirst().cells().getFirst().result());

        // Out of range
        SaveOperatorGridResponse outOfRange = saveSingleCell(poId, 2L, paramDynRange, json("20.06"));
        assertEquals("FAIL", outOfRange.rows().getFirst().cells().getFirst().result());
        assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, outOfRange.rows().getFirst().cells().getFirst().toleranceFlag());
    }

    @Test
    void staticMismatchDoesNotBlock() {
        UUID poId = addOpenedPieceOp("SC1/P1/001", 0L);
        SaveOperatorGridResponse resp = saveSingleCell(poId, 0L, paramStaticNum, json("99.9"));
        assertEquals(1, resp.savedCellCount());
        assertEquals("FAIL", resp.rows().getFirst().cells().getFirst().result());
        assertEquals(ToleranceFlag.STATIC_MISMATCH, resp.rows().getFirst().cells().getFirst().toleranceFlag());
        assertEquals("FAIL", repo.storedValues.get(key(poId, paramStaticNum)).result());
    }

    @Test
    void dynamicOutOfRangeDoesNotBlock() {
        UUID poId = addOpenedPieceOp("SC1/P1/001", 0L);
        SaveOperatorGridResponse resp = saveSingleCell(poId, 0L, paramDynRange, json("25.0"));
        assertEquals(1, resp.savedCellCount());
        assertEquals("FAIL", resp.rows().getFirst().cells().getFirst().result());
        assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, resp.rows().getFirst().cells().getFirst().toleranceFlag());
        assertEquals("FAIL", repo.storedValues.get(key(poId, paramDynRange)).result());
    }

    @Test
    void flagDerivation() {
        assertEquals(ToleranceFlag.STATIC_MISMATCH, OperatorExecutionService.deriveToleranceFlag("STATIC", "FAIL"));
        assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, OperatorExecutionService.deriveToleranceFlag("DYNAMIC", "FAIL"));
        assertNull(OperatorExecutionService.deriveToleranceFlag("STATIC", "PASS"));
        assertNull(OperatorExecutionService.deriveToleranceFlag("DYNAMIC", "PASS"));
        assertNull(OperatorExecutionService.deriveToleranceFlag("DYNAMIC", "NA"));
        assertNull(OperatorExecutionService.deriveToleranceFlag("STATIC", null));
    }

    @Test
    void staleVersionReturns409AndSavesNothing() {
        UUID po1 = addOpenedPieceOp("SC1/P1/001", 2L);
        UUID po2 = addOpenedPieceOp("SC1/P1/002", 1L);

        assertThrows(ConflictException.class, () -> service.saveGrid(
                new SaveOperatorGridRequest(entryId, List.of(
                        new SaveOperatorGridRequest.RowInput(po1, 2L, List.of(
                                new SaveOperatorGridRequest.CellInput(paramStaticNum, json("50")))),
                        new SaveOperatorGridRequest.RowInput(po2, 0L, List.of( // stale!
                                new SaveOperatorGridRequest.CellInput(paramStaticNum, json("50")))))),
                op1));

        assertEquals(0, repo.upsertCalls);
        assertTrue(repo.storedValues.isEmpty());
        verifyNoInteractions(auditService);
    }

    @Test
    void submittedRowRejected() {
        UUID poId = addPieceOp("SC1/P1/001", "QC_PENDING", 1L, NOW);
        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> saveSingleCell(poId, 1L, paramStaticNum, json("50")));
        assertTrue(ex.getMessage().contains("SUBMITTED"));
        assertEquals(0, repo.upsertCalls);
    }

    @Test
    void notOpenedRejected() {
        UUID poId = addPieceOp("SC1/P1/001", "READY", 0L, null);
        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> saveSingleCell(poId, 0L, paramStaticNum, json("50")));
        assertTrue(ex.getMessage().contains("not OPENED"));
        assertEquals(0, repo.upsertCalls);
    }

    @Test
    void anotherOperatorsEntryRejected() {
        UUID poId = addOpenedPieceOp("SC1/P1/001", 0L);

        assertThrows(AccessDeniedException.class, () -> service.getGrid(entryId, op2));
        assertThrows(AccessDeniedException.class, () -> saveSingleCell(poId, 0L, paramStaticNum, json("50"), op2));
        assertThrows(AccessDeniedException.class, () -> service.applyToAll(
                new ApplyToAllRequest(entryId, poId, List.of(), false), op2));
        MockMultipartFile png = validPng("sig.png");
        assertThrows(AccessDeniedException.class, () -> service.uploadValueFile(
                entryId, poId, paramSignature, 0L, png, op2));
    }

    @Test
    void applyToAllCopiesAllowedTypesAndRespectsOverwriteFlag() {
        UUID srcId = addOpenedPieceOp("SC1/P1/001", 0L);
        UUID tgt1 = addOpenedPieceOp("SC1/P1/002", 0L);
        UUID tgt2 = addOpenedPieceOp("SC1/P1/003", 0L);

        // Seed source with NUMERIC, TEXT, and SIGNATURE (file)
        saveSingleCell(srcId, 0L, paramStaticNum, json("50.0"));
        saveSingleCell(srcId, 1L, paramOptionalText, json("\"clean\""));
        service.uploadValueFile(entryId, srcId, paramSignature, 2L, validPng("sig.png"), op1);

        // Pre-populate tgt1's NUMERIC with 52.0
        saveSingleCell(tgt1, 0L, paramStaticNum, json("52.0"));

        // Apply-to-all with overwrite=false: tgt1 keeps 52.0, gets TEXT, skips SIGNATURE
        SaveOperatorGridResponse respNoOverwrite = service.applyToAll(
                new ApplyToAllRequest(entryId, srcId, List.of(
                        new ApplyToAllRequest.TargetRowRef(tgt1, 1L),
                        new ApplyToAllRequest.TargetRowRef(tgt2, 0L)), false),
                op1);

        assertEquals(2, respNoOverwrite.savedRowCount());
        assertEquals(new BigDecimal("52.0"), repo.storedValues.get(key(tgt1, paramStaticNum)).valNumeric());
        assertEquals("clean", repo.storedValues.get(key(tgt1, paramOptionalText)).valText());
        assertNull(repo.storedValues.get(key(tgt1, paramSignature)));
        assertEquals(new BigDecimal("50.0"), repo.storedValues.get(key(tgt2, paramStaticNum)).valNumeric());
        assertEquals("clean", repo.storedValues.get(key(tgt2, paramOptionalText)).valText());
        assertNull(repo.storedValues.get(key(tgt2, paramSignature)));

        // Apply-to-all with overwrite=true: tgt1 gets 50.0
        service.applyToAll(
                new ApplyToAllRequest(entryId, srcId, List.of(
                        new ApplyToAllRequest.TargetRowRef(tgt1, 2L)), true),
                op1);
        assertEquals(new BigDecimal("50.0"), repo.storedValues.get(key(tgt1, paramStaticNum)).valNumeric());
    }

    @Test
    void optionalTextMayBeEmpty() {
        UUID poId = addOpenedPieceOp("SC1/P1/001", 0L);
        saveSingleCell(poId, 0L, paramOptionalText, json("\"initial note\""));
        assertEquals("initial note", repo.storedValues.get(key(poId, paramOptionalText)).valText());

        // Clear with empty string
        SaveOperatorGridResponse cleared = saveSingleCell(poId, 1L, paramOptionalText, json("\"\""));
        assertNull(cleared.rows().getFirst().cells().getFirst().result());
        assertNull(repo.storedValues.get(key(poId, paramOptionalText)).valText());
    }

    @Test
    void signatureAndImageUploadValidInvalidAndDisabledStorage() {
        UUID poId = addOpenedPieceOp("SC1/P1/001", 0L);

        // Valid PNG signature
        OperatorValueFileUploadResponse sigResp = service.uploadValueFile(
                entryId, poId, paramSignature, 0L, validPng("sig.png"), op1);
        assertNotNull(sigResp.fileId());
        assertEquals("NA", sigResp.result());
        assertEquals(1L, sigResp.version());

        // Valid JPEG image
        OperatorValueFileUploadResponse imgResp = service.uploadValueFile(
                entryId, poId, paramImage, 1L, validJpeg("photo.jpg"), op1);
        assertNotNull(imgResp.fileId());
        assertEquals("NA", imgResp.result());
        assertEquals(2L, imgResp.version());

        // Invalid magic bytes
        MockMultipartFile fakePng = new MockMultipartFile(
                "file", "bad.png", "image/png", "not-a-png".getBytes());
        assertThrows(BusinessRuleException.class, () -> service.uploadValueFile(
                entryId, poId, paramSignature, 2L, fakePng, op1));

        // PDF rejected for signature/image
        MockMultipartFile pdf = new MockMultipartFile(
                "file", "doc.pdf", "application/pdf", "%PDF-1.4".getBytes());
        assertThrows(BusinessRuleException.class, () -> service.uploadValueFile(
                entryId, poId, paramImage, 2L, pdf, op1));

        // Disabled storage throws ServiceUnavailableException (503), not 500
        OperatorExecutionService disabledService = createService(new DisabledFileStorage());
        assertThrows(ServiceUnavailableException.class, () -> disabledService.uploadValueFile(
                entryId, poId, paramSignature, 2L, validPng("sig.png"), op1));
    }

    @Test
    void oneAuditRowPerSave() {
        UUID po1 = addOpenedPieceOp("SC1/P1/001", 0L);
        UUID po2 = addOpenedPieceOp("SC1/P1/002", 0L);

        service.saveGrid(
                new SaveOperatorGridRequest(entryId, List.of(
                        new SaveOperatorGridRequest.RowInput(po1, 0L, List.of(
                                new SaveOperatorGridRequest.CellInput(paramStaticNum, json("50")),
                                new SaveOperatorGridRequest.CellInput(paramStaticBool, json("true")))),
                        new SaveOperatorGridRequest.RowInput(po2, 0L, List.of(
                                new SaveOperatorGridRequest.CellInput(paramStaticNum, json("50")),
                                new SaveOperatorGridRequest.CellInput(paramStaticBool, json("false")))))),
                op1);

        verify(auditService, times(1)).record(any(AuditEvent.class), eq(op1Id), eq("OPERATOR"));
    }

    @Test
    void boundedSqlFor150By15() {
        // Build 15 parameters
        List<UUID> paramIds = new ArrayList<>();
        repo.specs.clear();
        tolerancesPort.params.clear();
        for (int p = 0; p < 15; p++) {
            UUID pid = UUID.randomUUID();
            paramIds.add(pid);
            repo.specs.add(new OperatorExecutionRepository.StepParameterSpecRow(
                    pid, "P" + p, "Param " + p, "DYNAMIC", "NUMERIC", false,
                    null, null, null, new BigDecimal("10.0"), new BigDecimal("15.0"),
                    new BigDecimal("20.0"), null));
            tolerancesPort.params.add(new ToleranceParameterResponse(
                    pid, "P" + p, "Param " + p, "NUMERIC", "mm", "DYNAMIC", p + 1,
                    null, null, null, null, null, null,
                    new BigDecimal("10.0"), new BigDecimal("15.0"), new BigDecimal("20.0"), false, false));
        }

        List<SaveOperatorGridRequest.RowInput> rows = new ArrayList<>(150);
        for (int i = 0; i < 150; i++) {
            UUID poId = addOpenedPieceOp("SC1/P1/" + String.format("%03d", i + 1), 0L);
            List<SaveOperatorGridRequest.CellInput> cells = new ArrayList<>(15);
            for (UUID pid : paramIds) {
                cells.add(new SaveOperatorGridRequest.CellInput(pid, json("15.0")));
            }
            rows.add(new SaveOperatorGridRequest.RowInput(poId, 0L, cells));
        }

        SaveOperatorGridResponse resp = service.saveGrid(new SaveOperatorGridRequest(entryId, rows), op1);
        assertEquals(150, resp.savedRowCount());
        assertEquals(2250, resp.savedCellCount());
        // 1 lockEntry + 1 lockPieceOps + 1 findSpecs + 1 bulkUpsert + 1 bumpVersions = 5 repo SQL (+ 1 audit = 6 total)
        assertEquals(5, repo.totalRepoQueries.get());

        // Grid read is also bounded (1 findEntry + 1 findOpened + 1 findValues + 1 tolerancesPort = 4)
        repo.totalRepoQueries.set(0);
        OperatorGridResponse grid = service.getGrid(entryId, op1);
        assertEquals(150, grid.rows().size());
        assertEquals(15, grid.parameters().size());
        assertEquals(3, repo.totalRepoQueries.get());
    }

    private SaveOperatorGridResponse saveSingleCell(UUID poId, long version, UUID paramId, JsonNode value) {
        return saveSingleCell(poId, version, paramId, value, op1);
    }

    private SaveOperatorGridResponse saveSingleCell(
            UUID poId, long version, UUID paramId, JsonNode value, AuthenticatedUser actor) {
        return service.saveGrid(
                new SaveOperatorGridRequest(entryId, List.of(
                        new SaveOperatorGridRequest.RowInput(poId, version, List.of(
                                new SaveOperatorGridRequest.CellInput(paramId, value))))),
                actor);
    }

    private UUID addOpenedPieceOp(String serial, long version) {
        return addPieceOp(serial, "OPENED", version, null);
    }

    private UUID addPieceOp(String serial, String status, long version, Instant submittedAt) {
        UUID id = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        repo.ops.put(id, new FakeOp(id, scId, pieceId, scProductId, stepId, serial, status, version, submittedAt));
        return id;
    }

    private static JsonNode json(String raw) {
        return MAPPER.readTree(raw);
    }

    private static MockMultipartFile validPng(String name) {
        byte[] bytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01};
        return new MockMultipartFile("file", name, "image/png", bytes);
    }

    private static MockMultipartFile validJpeg(String name) {
        byte[] bytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10};
        return new MockMultipartFile("file", name, "image/jpeg", bytes);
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

    private static final class FakeTolerancesPort implements StepTolerancesReadPort {
        final List<ToleranceParameterResponse> params = new ArrayList<>();

        @Override
        public List<ToleranceParameterResponse> getStepTolerances(UUID snapshotStepId) {
            return List.copyOf(params);
        }
    }

    private static final class NoOpTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override public void commit(TransactionStatus status) {}
        @Override public void rollback(TransactionStatus status) {}
    }

    private static final class FakeGridRepository implements OperatorExecutionRepository {
        DailyPriorityEntryLockRow entry;
        final Map<UUID, FakeOp> ops = new LinkedHashMap<>();
        final List<StepParameterSpecRow> specs = new ArrayList<>();
        final Map<String, OperatorValueRow> storedValues = new LinkedHashMap<>();
        final AtomicInteger totalRepoQueries = new AtomicInteger();
        int upsertCalls = 0;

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
        public List<PieceOperationExecutionRow> findOpenedPieceOperationsForDailyPriorityEntry(UUID entryId) {
            totalRepoQueries.incrementAndGet();
            if (entry == null || !entry.id().equals(entryId)) {
                return List.of();
            }
            return ops.values().stream()
                    .filter(o -> "OPENED".equals(o.status())
                            && o.scProductId().equals(entry.scProductId())
                            && o.snapshotStepId().equals(entry.snapshotStepId()))
                    .map(o -> new PieceOperationExecutionRow(
                            o.id(), o.scId(), o.pieceId(), o.scProductId(), o.snapshotStepId(),
                            o.serialNumber(), o.status(), "IN_PRODUCTION", null, NOW, null, o.version()))
                    .toList();
        }

        @Override
        public List<PieceOperationExecutionRow> findOpenedPieceOperationsForEntry(
                UUID scProductId, UUID snapshotStepId) {
            totalRepoQueries.incrementAndGet();
            return ops.values().stream()
                    .filter(o -> "OPENED".equals(o.status())
                            && o.scProductId().equals(scProductId)
                            && o.snapshotStepId().equals(snapshotStepId))
                    .map(o -> new PieceOperationExecutionRow(
                            o.id(), o.scId(), o.pieceId(), o.scProductId(), o.snapshotStepId(),
                            o.serialNumber(), o.status(), "IN_PRODUCTION", null, NOW, null, o.version()))
                    .toList();
        }

        @Override
        public List<OperatorValueRow> findOperatorValuesByPieceOperationIds(List<UUID> pieceOperationIds) {
            totalRepoQueries.incrementAndGet();
            return storedValues.values().stream()
                    .filter(v -> pieceOperationIds.contains(v.pieceOperationId()))
                    .toList();
        }

        @Override
        public List<PieceOperationGridRow> lockPieceOperationsForGrid(List<UUID> pieceOperationIds) {
            totalRepoQueries.incrementAndGet();
            List<PieceOperationGridRow> res = new ArrayList<>();
            for (UUID id : pieceOperationIds) {
                FakeOp o = ops.get(id);
                if (o != null) {
                    res.add(new PieceOperationGridRow(
                            o.id(), o.scId(), o.pieceId(), o.snapshotStepId(),
                            o.status(), o.version(), o.scProductId(), o.submittedAt()));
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
        public void upsertDraftValues(List<DraftValueUpsert> values, UUID actorId, Instant now) {
            totalRepoQueries.incrementAndGet();
            upsertCalls++;
            for (DraftValueUpsert v : values) {
                storedValues.put(
                        key(v.pieceOperationId(), v.stepParameterId()),
                        new OperatorValueRow(
                                v.id(), v.pieceOperationId(), v.stepParameterId(), "DRAFT",
                                v.valNumeric(), v.valBool(), v.valText(), v.valOptionCode(),
                                v.valOptionLabel(), v.valFileId(), v.result(), now, actorId));
            }
        }

        @Override
        public int bumpPieceOperationVersions(List<UUID> pieceOperationIds) {
            totalRepoQueries.incrementAndGet();
            int count = 0;
            for (UUID id : pieceOperationIds) {
                FakeOp o = ops.get(id);
                if (o != null && "OPENED".equals(o.status())) {
                    ops.put(id, new FakeOp(
                            o.id(), o.scId(), o.pieceId(), o.scProductId(), o.snapshotStepId(),
                            o.serialNumber(), o.status(), o.version() + 1, o.submittedAt()));
                    count++;
                }
            }
            return count;
        }

        @Override public List<PieceOperationExecutionRow> lockPieceOperationsForStart(List<UUID> ids) { return List.of(); }
        @Override public long countStartedOrCompletedForStep(UUID p, UUID s) { return 0; }
        @Override public long countStartedOrCompletedForEntry(UUID entryId) { return 0; }
        @Override public boolean isMachineAllowedForOperation(UUID o, UUID m) { return false; }
        @Override public boolean operationHasMachines(UUID o) { return false; }
        @Override public int markPieceOperationsOpened(List<UUID> ids, UUID m, UUID a, Instant n) { return 0; }
        @Override public int deleteBlankOptionalDrafts(List<UUID> ids) { return 0; }
        @Override public int markValuesSubmitted(List<SubmittedValueUpdate> u, UUID a, Instant n) { return 0; }
        @Override public int markPieceOperationsSubmitted(List<UUID> ids, UUID a, Instant n) { return 0; }
        @Override public void insertPieceEvents(List<PieceOperationEventInsert> events) {}
    }
}
