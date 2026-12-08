package com.velan.production.quality.internal.application;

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

import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.quality.api.ApplyToAllQcRequest;
import com.velan.production.quality.api.QcExecutionController;
import com.velan.production.quality.api.QcGridResponse;
import com.velan.production.quality.api.QcValueFileUploadResponse;
import com.velan.production.quality.api.SaveQcGridRequest;
import com.velan.production.quality.api.SaveQcGridResponse;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcValueStatus;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ServiceUnavailableException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.shared.storage.DisabledFileStorage;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.FileStoragePort;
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
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class QcGridTests {

    private static final Instant NOW = Instant.parse("2026-12-08T13:00:00Z");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private FakeQcGridRepository repo;
    private FakePermissionRepository permRepo;
    private SectionScopeResolver scopeResolver;
    private AuditService auditService;
    private FileService fileService;
    private InMemoryFileStorage memoryStorage;
    private StorageProperties storageProperties;
    private TransactionTemplate txTemplate;
    private FakeTolerancesPort tolerancesPort;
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
    private UUID paramStaticBool;
    private UUID paramStaticSelect;
    private UUID paramDynRange;
    private UUID paramDynNoLimits;
    private UUID paramOptionalText;
    private UUID paramSignature;
    private UUID paramImage;

    @BeforeEach
    void setUp() {
        repo = new FakeQcGridRepository();
        permRepo = new FakePermissionRepository();
        scopeResolver = new SectionScopeResolver(permRepo);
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
        paramStaticBool = UUID.randomUUID();
        paramStaticSelect = UUID.randomUUID();
        paramDynRange = UUID.randomUUID();
        paramDynNoLimits = UUID.randomUUID();
        paramOptionalText = UUID.randomUUID();
        paramSignature = UUID.randomUUID();
        paramImage = UUID.randomUUID();

        String optionsJson = "[{\"code\":\"OK\",\"label\":\"Acceptable\"},{\"code\":\"NG\",\"label\":\"Not Good\"}]";

        repo.specs.addAll(List.of(
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramStaticNum, "LEN", "Length", "STATIC", "NUMERIC", false,
                        new BigDecimal("50.0000"), null, null, null, null, null, null),
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramStaticBool, "VISUAL", "Visual Check", "STATIC", "YES_NO", false,
                        null, Boolean.TRUE, null, null, null, null, null),
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramStaticSelect, "GRADE", "Surface Grade", "STATIC", "SINGLE_SELECT", false,
                        null, null, "OK", null, null, null, optionsJson),
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramDynRange, "OD", "Outer Dia", "DYNAMIC", "NUMERIC", false,
                        null, null, null, new BigDecimal("19.9500"), new BigDecimal("20.0000"),
                        new BigDecimal("20.0500"), null),
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramDynNoLimits, "ID", "Inner Dia", "DYNAMIC", "NUMERIC", false,
                        null, null, null, null, new BigDecimal("10.0000"), null, null),
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramOptionalText, "REMARK", "Remark", "STATIC", "TEXT", true,
                        null, null, null, null, null, null, null),
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramSignature, "SIG", "QC Sign", "STATIC", "SIGNATURE", false,
                        null, null, null, null, null, null, null),
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramImage, "PHOTO", "Part Photo", "STATIC", "IMAGE", false,
                        null, null, null, null, null, null, null)
        ));

        for (QcExecutionRepository.QcStepParameterSpecRow s : repo.specs) {
            tolerancesPort.params.add(new ToleranceParameterResponse(
                    s.stepParameterId(), s.code(), s.name(), s.dataType(), "mm", s.kind(), 1,
                    null, s.expectedNumeric(), null, s.expectedBool(), s.expectedOptionCode(), null,
                    s.minValue(), s.targetValue(), s.maxValue(), false, s.isOptional()));
        }
    }

    private QcExecutionService createService(FileStoragePort storage) {
        return new QcExecutionService(
                repo, scopeResolver, null, auditService, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC),
                tolerancesPort, storage, fileService, storageProperties, txTemplate);
    }

    @Test
    void gridEndpointsEnforceExpectedPermissions() throws NoSuchMethodException {
        assertPreAuthorize("getGrid",
                "@permissions.has('QC_MEASUREMENTS_WRITE') or @permissions.has('PLANNING_MANAGE')",
                UUID.class, UUID.class, AuthenticatedUser.class);
        assertPreAuthorize("saveGrid",
                "@permissions.has('QC_MEASUREMENTS_WRITE')",
                SaveQcGridRequest.class, AuthenticatedUser.class);
        assertPreAuthorize("applyToAll",
                "@permissions.has('QC_MEASUREMENTS_WRITE')",
                ApplyToAllQcRequest.class, AuthenticatedUser.class);
        assertPreAuthorize("uploadValueFile",
                "@permissions.has('QC_MEASUREMENTS_WRITE')",
                UUID.class, UUID.class, UUID.class, UUID.class, long.class, MultipartFile.class, AuthenticatedUser.class);
    }

    @Test
    void gridReadShowsOperatorValuesReadOnlyAndQcValues() {
        UUID poId = addClaimedPieceOp("SC1/P1/001", qc1Id, 0L);

        UUID opActor = UUID.randomUUID();
        repo.operatorValues.add(new QcExecutionRepository.OperatorSubmittedValueRow(
                poId, paramStaticNum, new BigDecimal("55.0000"), null, null, null, null, null,
                null, null, new BigDecimal("50.0000"), "FAIL", NOW.minusSeconds(300), opActor));
        repo.operatorValues.add(new QcExecutionRepository.OperatorSubmittedValueRow(
                poId, paramDynRange, new BigDecimal("21.0000"), null, null, null, null, null,
                new BigDecimal("19.9500"), new BigDecimal("20.0500"), new BigDecimal("20.0000"),
                "FAIL", NOW.minusSeconds(300), opActor));

        saveSingleCell(poId, 0L, paramStaticNum, json("50.0"));
        saveSingleCell(poId, 1L, paramDynRange, json("20.0"));

        QcGridResponse grid = service.getGrid(scProductId, stepId, qc1);
        assertEquals(1, grid.rows().size());
        QcGridResponse.GridRow row = grid.rows().getFirst();
        assertEquals(2L, row.version());

        QcGridResponse.GridCell staticCell = row.cells().get(0);
        assertNotNull(staticCell.operatorValue());
        assertEquals(new BigDecimal("55.0000"), staticCell.operatorValue().valNumeric());
        assertEquals("FAIL", staticCell.operatorValue().result());
        assertEquals(ToleranceFlag.STATIC_MISMATCH, staticCell.operatorValue().toleranceFlag());
        assertNotNull(staticCell.qcValue());
        assertEquals(new BigDecimal("50.0"), staticCell.qcValue().valNumeric());
        assertEquals("PASS", staticCell.qcValue().result());
        assertNull(staticCell.qcValue().toleranceFlag());

        QcGridResponse.GridCell dynCell = row.cells().get(3);
        assertNotNull(dynCell.operatorValue());
        assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, dynCell.operatorValue().toleranceFlag());
        assertNotNull(dynCell.qcValue());
        assertEquals("PASS", dynCell.qcValue().result());

        // Kind QC operation has empty operator values
        repo.stepContext = new QcExecutionRepository.QcStepContextRow(
                scId, scProductId, stepId, operationId, sec1Id, "QC", "ACTIVE");
        QcGridResponse qcKindGrid = service.getGrid(scProductId, stepId, qc1);
        assertNull(qcKindGrid.rows().getFirst().cells().get(0).operatorValue());
        assertNotNull(qcKindGrid.rows().getFirst().cells().get(0).qcValue());
    }

    @Test
    void gridReadForAnotherQcUsersClaimedPiecesReturnsNothing() {
        addClaimedPieceOp("SC1/P1/001", qc2Id, 0L);

        QcGridResponse grid = service.getGrid(scProductId, stepId, qc1);
        assertTrue(grid.rows().isEmpty());
        assertEquals(8, grid.parameters().size());
    }

    @Test
    void typeValidationForEachDataType() {
        UUID poId = addClaimedPieceOp("SC1/P1/001", qc1Id, 0L);

        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramStaticNum, json("\"abc\"")));
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramStaticBool, json("\"yes\"")));
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramStaticSelect, json("\"UNKNOWN\"")));
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramStaticSelect, json("123")));
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramOptionalText, json("42")));
        String tooLong = "\"" + "a".repeat(1001) + "\"";
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramOptionalText, json(tooLong)));
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramSignature, json("\"abc\"")));
        assertThrows(ValidationException.class, () -> saveSingleCell(poId, 0L, paramImage, json("\"abc\"")));
    }

    @Test
    void staticMatchAndMismatchResults() {
        UUID poId = addClaimedPieceOp("SC1/P1/001", qc1Id, 0L);

        SaveQcGridResponse matchResp = service.saveGrid(
                new SaveQcGridRequest(scProductId, stepId, List.of(
                        new SaveQcGridRequest.RowInput(poId, 0L, List.of(
                                new SaveQcGridRequest.CellInput(paramStaticNum, json("50.0")),
                                new SaveQcGridRequest.CellInput(paramStaticBool, json("true")),
                                new SaveQcGridRequest.CellInput(paramStaticSelect, json("\"OK\"")))))),
                qc1);

        assertEquals(3, matchResp.savedCellCount());
        for (SaveQcGridResponse.SavedCellResult cell : matchResp.rows().getFirst().cells()) {
            assertEquals("PASS", cell.result());
            assertNull(cell.toleranceFlag());
        }

        SaveQcGridResponse mismatchResp = service.saveGrid(
                new SaveQcGridRequest(scProductId, stepId, List.of(
                        new SaveQcGridRequest.RowInput(poId, 1L, List.of(
                                new SaveQcGridRequest.CellInput(paramStaticNum, json("51.0")),
                                new SaveQcGridRequest.CellInput(paramStaticBool, json("false")),
                                new SaveQcGridRequest.CellInput(paramStaticSelect, json("\"NG\"")))))),
                qc1);

        for (SaveQcGridResponse.SavedCellResult cell : mismatchResp.rows().getFirst().cells()) {
            assertEquals("FAIL", cell.result());
            assertEquals(ToleranceFlag.STATIC_MISMATCH, cell.toleranceFlag());
        }
    }

    @Test
    void dynamicInRangeOutOfRangeAndNoLimits() {
        UUID poId = addClaimedPieceOp("SC1/P1/001", qc1Id, 0L);

        SaveQcGridResponse inRange = service.saveGrid(
                new SaveQcGridRequest(scProductId, stepId, List.of(
                        new SaveQcGridRequest.RowInput(poId, 0L, List.of(
                                new SaveQcGridRequest.CellInput(paramDynRange, json("19.95")),
                                new SaveQcGridRequest.CellInput(paramDynNoLimits, json("10.5")))))),
                qc1);
        assertEquals("PASS", inRange.rows().getFirst().cells().get(0).result());
        assertNull(inRange.rows().getFirst().cells().get(0).toleranceFlag());
        assertEquals("NA", inRange.rows().getFirst().cells().get(1).result());
        assertNull(inRange.rows().getFirst().cells().get(1).toleranceFlag());

        SaveQcGridResponse upperBound = saveSingleCell(poId, 1L, paramDynRange, json("20.05"));
        assertEquals("PASS", upperBound.rows().getFirst().cells().getFirst().result());

        SaveQcGridResponse outOfRange = saveSingleCell(poId, 2L, paramDynRange, json("20.06"));
        assertEquals("FAIL", outOfRange.rows().getFirst().cells().getFirst().result());
        assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, outOfRange.rows().getFirst().cells().getFirst().toleranceFlag());
    }

    @Test
    void qcStaticMismatchDoesNotBlockSave() {
        UUID poId = addClaimedPieceOp("SC1/P1/001", qc1Id, 0L);
        SaveQcGridResponse resp = saveSingleCell(poId, 0L, paramStaticNum, json("99.9"));
        assertEquals(1, resp.savedCellCount());
        assertEquals("FAIL", resp.rows().getFirst().cells().getFirst().result());
        assertEquals(ToleranceFlag.STATIC_MISMATCH, resp.rows().getFirst().cells().getFirst().toleranceFlag());
        assertEquals("FAIL", repo.storedValues.get(key(poId, paramStaticNum)).result());
    }

    @Test
    void qcDynamicOutOfRangeDoesNotBlockSave() {
        UUID poId = addClaimedPieceOp("SC1/P1/001", qc1Id, 0L);
        SaveQcGridResponse resp = saveSingleCell(poId, 0L, paramDynRange, json("25.0"));
        assertEquals(1, resp.savedCellCount());
        assertEquals("FAIL", resp.rows().getFirst().cells().getFirst().result());
        assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, resp.rows().getFirst().cells().getFirst().toleranceFlag());
        assertEquals("FAIL", repo.storedValues.get(key(poId, paramDynRange)).result());
    }

    @Test
    void flagDerivation() {
        assertEquals(ToleranceFlag.STATIC_MISMATCH, QcExecutionService.deriveToleranceFlag("STATIC", "FAIL"));
        assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, QcExecutionService.deriveToleranceFlag("DYNAMIC", "FAIL"));
        assertNull(QcExecutionService.deriveToleranceFlag("STATIC", "PASS"));
        assertNull(QcExecutionService.deriveToleranceFlag("DYNAMIC", "PASS"));
        assertNull(QcExecutionService.deriveToleranceFlag("DYNAMIC", "NA"));
        assertNull(QcExecutionService.deriveToleranceFlag("STATIC", null));
    }

    @Test
    void staleVersionReturns409AndSavesNothing() {
        UUID po1 = addClaimedPieceOp("SC1/P1/001", qc1Id, 2L);
        UUID po2 = addClaimedPieceOp("SC1/P1/002", qc1Id, 1L);

        assertThrows(ConflictException.class, () -> service.saveGrid(
                new SaveQcGridRequest(scProductId, stepId, List.of(
                        new SaveQcGridRequest.RowInput(po1, 2L, List.of(
                                new SaveQcGridRequest.CellInput(paramStaticNum, json("50")))),
                        new SaveQcGridRequest.RowInput(po2, 0L, List.of(
                                new SaveQcGridRequest.CellInput(paramStaticNum, json("50")))))),
                qc1));

        assertEquals(0, repo.upsertCalls);
        assertTrue(repo.storedValues.isEmpty());
        verifyNoInteractions(auditService);
    }

    @Test
    void submittedRowRejected() {
        UUID poId = addPieceOp("SC1/P1/001", "PASSED", qc1Id, 1L, NOW);
        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> saveSingleCell(poId, 1L, paramStaticNum, json("50")));
        assertTrue(ex.getMessage().contains("SUBMITTED"));
        assertEquals(0, repo.upsertCalls);
    }

    @Test
    void notClaimedOrNotQcInProgressRejected() {
        UUID poPending = addPieceOp("SC1/P1/001", "QC_PENDING", null, 0L, null);
        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> saveSingleCell(poPending, 0L, paramStaticNum, json("50")));
        assertTrue(ex.getMessage().contains("not QC_IN_PROGRESS"));
        assertEquals(0, repo.upsertCalls);
    }

    @Test
    void anotherQcUsersPieceRejected() {
        UUID poId = addClaimedPieceOp("SC1/P1/001", qc2Id, 0L);

        assertThrows(AccessDeniedException.class, () -> saveSingleCell(poId, 0L, paramStaticNum, json("50")));
        assertThrows(AccessDeniedException.class, () -> service.applyToAll(
                new ApplyToAllQcRequest(scProductId, stepId, poId, List.of(), false), qc1));
        MockMultipartFile png = validPng("sig.png");
        assertThrows(AccessDeniedException.class, () -> service.uploadValueFile(
                scProductId, stepId, poId, paramSignature, 0L, png, qc1));
    }

    @Test
    void sectionScopeEnforced() {
        UUID poId = addClaimedPieceOp("SC1/P1/001", qc1Id, 0L);

        // User with 0 sections -> rejected on read, save, applyToAll, upload
        assertThrows(AccessDeniedException.class, () -> service.getGrid(scProductId, stepId, qcNoSec));
        assertThrows(AccessDeniedException.class, () -> saveSingleCell(poId, 0L, paramStaticNum, json("50"), qcNoSec));
        assertThrows(AccessDeniedException.class, () -> service.applyToAll(
                new ApplyToAllQcRequest(scProductId, stepId, poId, List.of(), false), qcNoSec));
        assertThrows(AccessDeniedException.class, () -> service.uploadValueFile(
                scProductId, stepId, poId, paramSignature, 0L, validPng("sig.png"), qcNoSec));

        // Section not owned by qc1 -> rejected on read and save
        repo.stepContext = new QcExecutionRepository.QcStepContextRow(
                scId, scProductId, stepId, operationId, sec2Id, "IN_HOUSE", "ACTIVE");
        assertThrows(AccessDeniedException.class, () -> service.getGrid(scProductId, stepId, qc1));
        assertThrows(AccessDeniedException.class, () -> saveSingleCell(poId, 0L, paramStaticNum, json("50"), qc1));
    }

    @Test
    void applyToAllCopiesAllowedTypesOnlyAndRespectsOverwriteFlag() {
        UUID srcId = addClaimedPieceOp("SC1/P1/001", qc1Id, 0L);
        UUID tgt1 = addClaimedPieceOp("SC1/P1/002", qc1Id, 0L);
        UUID tgt2 = addClaimedPieceOp("SC1/P1/003", qc1Id, 0L);

        saveSingleCell(srcId, 0L, paramStaticNum, json("50.0"));
        saveSingleCell(srcId, 1L, paramOptionalText, json("\"clean\""));
        service.uploadValueFile(scProductId, stepId, srcId, paramSignature, 2L, validPng("sig.png"), qc1);

        saveSingleCell(tgt1, 0L, paramStaticNum, json("52.0"));

        SaveQcGridResponse respNoOverwrite = service.applyToAll(
                new ApplyToAllQcRequest(scProductId, stepId, srcId, List.of(
                        new ApplyToAllQcRequest.TargetRowRef(tgt1, 1L),
                        new ApplyToAllQcRequest.TargetRowRef(tgt2, 0L)), false),
                qc1);

        assertEquals(2, respNoOverwrite.savedRowCount());
        assertEquals(new BigDecimal("52.0"), repo.storedValues.get(key(tgt1, paramStaticNum)).valNumeric());
        assertEquals("clean", repo.storedValues.get(key(tgt1, paramOptionalText)).valText());
        assertNull(repo.storedValues.get(key(tgt1, paramSignature)));
        assertEquals(new BigDecimal("50.0"), repo.storedValues.get(key(tgt2, paramStaticNum)).valNumeric());
        assertEquals("clean", repo.storedValues.get(key(tgt2, paramOptionalText)).valText());
        assertNull(repo.storedValues.get(key(tgt2, paramSignature)));

        service.applyToAll(
                new ApplyToAllQcRequest(scProductId, stepId, srcId, List.of(
                        new ApplyToAllQcRequest.TargetRowRef(tgt1, 2L)), true),
                qc1);
        assertEquals(new BigDecimal("50.0"), repo.storedValues.get(key(tgt1, paramStaticNum)).valNumeric());
    }

    @Test
    void optionalTextMayBeEmpty() {
        UUID poId = addClaimedPieceOp("SC1/P1/001", qc1Id, 0L);
        saveSingleCell(poId, 0L, paramOptionalText, json("\"qc note\""));
        assertEquals("qc note", repo.storedValues.get(key(poId, paramOptionalText)).valText());

        SaveQcGridResponse cleared = saveSingleCell(poId, 1L, paramOptionalText, json("\"\""));
        assertNull(cleared.rows().getFirst().cells().getFirst().result());
        assertNull(repo.storedValues.get(key(poId, paramOptionalText)).valText());
    }

    @Test
    void signatureAndImageUploadValidInvalidAndDisabledStorageReturns503() {
        UUID poId = addClaimedPieceOp("SC1/P1/001", qc1Id, 0L);

        QcValueFileUploadResponse sigResp = service.uploadValueFile(
                scProductId, stepId, poId, paramSignature, 0L, validPng("sig.png"), qc1);
        assertNotNull(sigResp.fileId());
        assertEquals("NA", sigResp.result());
        assertEquals(1L, sigResp.version());

        QcValueFileUploadResponse imgResp = service.uploadValueFile(
                scProductId, stepId, poId, paramImage, 1L, validJpeg("photo.jpg"), qc1);
        assertNotNull(imgResp.fileId());
        assertEquals("NA", imgResp.result());
        assertEquals(2L, imgResp.version());

        MockMultipartFile fakePng = new MockMultipartFile(
                "file", "bad.png", "image/png", "not-a-png".getBytes());
        assertThrows(BusinessRuleException.class, () -> service.uploadValueFile(
                scProductId, stepId, poId, paramSignature, 2L, fakePng, qc1));

        MockMultipartFile pdf = new MockMultipartFile(
                "file", "doc.pdf", "application/pdf", "%PDF-1.4".getBytes());
        assertThrows(BusinessRuleException.class, () -> service.uploadValueFile(
                scProductId, stepId, poId, paramImage, 2L, pdf, qc1));

        QcExecutionService disabledService = createService(new DisabledFileStorage());
        assertThrows(ServiceUnavailableException.class, () -> disabledService.uploadValueFile(
                scProductId, stepId, poId, paramSignature, 2L, validPng("sig.png"), qc1));
    }

    @Test
    void oneAuditRowPerSave() {
        UUID po1 = addClaimedPieceOp("SC1/P1/001", qc1Id, 0L);
        UUID po2 = addClaimedPieceOp("SC1/P1/002", qc1Id, 0L);

        service.saveGrid(
                new SaveQcGridRequest(scProductId, stepId, List.of(
                        new SaveQcGridRequest.RowInput(po1, 0L, List.of(
                                new SaveQcGridRequest.CellInput(paramStaticNum, json("50")),
                                new SaveQcGridRequest.CellInput(paramStaticBool, json("true")))),
                        new SaveQcGridRequest.RowInput(po2, 0L, List.of(
                                new SaveQcGridRequest.CellInput(paramStaticNum, json("50")),
                                new SaveQcGridRequest.CellInput(paramStaticBool, json("false")))))),
                qc1);

        verify(auditService, times(1)).record(any(AuditEvent.class), eq(qc1Id), eq("QC"));
    }

    @Test
    void boundedSqlFor150By15OnReadAndSave() {
        List<UUID> paramIds = new ArrayList<>();
        repo.specs.clear();
        tolerancesPort.params.clear();
        for (int p = 0; p < 15; p++) {
            UUID pid = UUID.randomUUID();
            paramIds.add(pid);
            repo.specs.add(new QcExecutionRepository.QcStepParameterSpecRow(
                    pid, "P" + p, "Param " + p, "DYNAMIC", "NUMERIC", false,
                    null, null, null, new BigDecimal("10.0"), new BigDecimal("15.0"),
                    new BigDecimal("20.0"), null));
            tolerancesPort.params.add(new ToleranceParameterResponse(
                    pid, "P" + p, "Param " + p, "NUMERIC", "mm", "DYNAMIC", p + 1,
                    null, null, null, null, null, null,
                    new BigDecimal("10.0"), new BigDecimal("15.0"), new BigDecimal("20.0"), false, false));
        }

        List<SaveQcGridRequest.RowInput> rows = new ArrayList<>(150);
        for (int i = 0; i < 150; i++) {
            UUID poId = addClaimedPieceOp("SC1/P1/" + String.format("%03d", i + 1), qc1Id, 0L);
            List<SaveQcGridRequest.CellInput> cells = new ArrayList<>(15);
            for (UUID pid : paramIds) {
                cells.add(new SaveQcGridRequest.CellInput(pid, json("15.0")));
            }
            rows.add(new SaveQcGridRequest.RowInput(poId, 0L, cells));
        }

        repo.totalRepoQueries.set(0);
        SaveQcGridResponse singleSaveResp = service.saveGrid(
                new SaveQcGridRequest(scProductId, stepId, List.of(rows.getFirst())), qc1);
        assertEquals(1, singleSaveResp.savedRowCount());
        assertEquals(15, singleSaveResp.savedCellCount());
        // 1 lockStepContext + 1 lockPieceOps + 1 findSpecs + 1 bulkUpsert + 1 bumpVersions = 5 repo SQL
        // (+ 1 SectionScopeResolver + 1 AuditService = 7 total)
        assertEquals(5, repo.totalRepoQueries.get());

        // Bump row 0 back to version 1L for the 150x15 batch save
        List<SaveQcGridRequest.RowInput> rows150 = new ArrayList<>(150);
        rows150.add(new SaveQcGridRequest.RowInput(rows.getFirst().pieceOperationId(), 1L, rows.getFirst().cells()));
        rows150.addAll(rows.subList(1, rows.size()));

        repo.totalRepoQueries.set(0);
        SaveQcGridResponse saveResp = service.saveGrid(new SaveQcGridRequest(scProductId, stepId, rows150), qc1);
        assertEquals(150, saveResp.savedRowCount());
        assertEquals(2250, saveResp.savedCellCount());
        assertEquals(5, repo.totalRepoQueries.get());

        repo.totalRepoQueries.set(0);
        QcGridResponse grid = service.getGrid(scProductId, stepId, qc1);
        assertEquals(150, grid.rows().size());
        assertEquals(15, grid.parameters().size());
        // 1 findStepContext + 1 findClaimed + 1 findOperatorValues + 1 findMeasurementValues = 4 repo SQL
        // (+ 1 tolerancesPort + 1 SectionScopeResolver = 6 total)
        assertEquals(4, repo.totalRepoQueries.get());
    }

    private static void assertPreAuthorize(String methodName, String expectedExpr, Class<?>... params)
            throws NoSuchMethodException {
        Method m = QcExecutionController.class.getMethod(methodName, params);
        PreAuthorize ann = m.getAnnotation(PreAuthorize.class);
        assertNotNull(ann, methodName + " must have @PreAuthorize");
        assertEquals(expectedExpr, ann.value());
    }

    private SaveQcGridResponse saveSingleCell(UUID poId, long version, UUID paramId, JsonNode value) {
        return saveSingleCell(poId, version, paramId, value, qc1);
    }

    private SaveQcGridResponse saveSingleCell(
            UUID poId, long version, UUID paramId, JsonNode value, AuthenticatedUser actor) {
        return service.saveGrid(
                new SaveQcGridRequest(scProductId, stepId, List.of(
                        new SaveQcGridRequest.RowInput(poId, version, List.of(
                                new SaveQcGridRequest.CellInput(paramId, value))))),
                actor);
    }

    private UUID addClaimedPieceOp(String serial, UUID claimedBy, long version) {
        return addPieceOp(serial, "QC_IN_PROGRESS", claimedBy, version, null);
    }

    private UUID addPieceOp(String serial, String status, UUID claimedBy, long version, Instant qcDecidedAt) {
        UUID id = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        repo.ops.put(id, new FakeOp(id, scId, pieceId, scProductId, stepId, serial, status,
                claimedBy, version, qcDecidedAt, UUID.randomUUID()));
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
            UUID qcStartedBy,
            long version,
            Instant qcDecidedAt,
            UUID activeQcInspectionId) {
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

    private static final class FakeQcGridRepository implements QcExecutionRepository {
        QcStepContextRow stepContext;
        final Map<UUID, FakeOp> ops = new LinkedHashMap<>();
        final List<QcStepParameterSpecRow> specs = new ArrayList<>();
        final List<OperatorSubmittedValueRow> operatorValues = new ArrayList<>();
        final Map<String, MeasurementValueRow> storedValues = new LinkedHashMap<>();
        final AtomicInteger totalRepoQueries = new AtomicInteger();
        int upsertCalls = 0;

        @Override
        public Optional<QcStepContextRow> findStepContext(UUID scProductId, UUID snapshotStepId) {
            totalRepoQueries.incrementAndGet();
            if (stepContext != null
                    && stepContext.scProductId().equals(scProductId)
                    && stepContext.snapshotStepId().equals(snapshotStepId)) {
                return Optional.of(stepContext);
            }
            return Optional.empty();
        }

        @Override
        public Optional<QcStepContextRow> lockStepContext(UUID scProductId, UUID snapshotStepId) {
            return findStepContext(scProductId, snapshotStepId);
        }

        @Override
        public List<QcPieceOperationRow> findQcInProgressPieceOperations(
                UUID scProductId, UUID snapshotStepId, UUID qcStartedBy) {
            totalRepoQueries.incrementAndGet();
            return ops.values().stream()
                    .filter(o -> "QC_IN_PROGRESS".equals(o.status())
                            && o.scProductId().equals(scProductId)
                            && o.snapshotStepId().equals(snapshotStepId)
                            && (qcStartedBy == null || qcStartedBy.equals(o.qcStartedBy())))
                    .map(o -> new QcPieceOperationRow(
                            o.id(), o.scId(), o.pieceId(), o.scProductId(), o.snapshotStepId(), 10,
                            o.serialNumber(), o.status(), "IN_PRODUCTION", o.qcStartedBy(), "QC",
                            NOW, null, o.qcDecidedAt(), o.version(), o.activeQcInspectionId()))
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
            totalRepoQueries.incrementAndGet();
            List<QcPieceOperationRow> res = new ArrayList<>();
            for (UUID id : pieceOperationIds) {
                FakeOp o = ops.get(id);
                if (o != null) {
                    res.add(new QcPieceOperationRow(
                            o.id(), o.scId(), o.pieceId(), o.scProductId(), o.snapshotStepId(), 10,
                            o.serialNumber(), o.status(), "IN_PRODUCTION", o.qcStartedBy(), "QC",
                            NOW, null, o.qcDecidedAt(), o.version(), o.activeQcInspectionId()));
                }
            }
            return res;
        }

        @Override
        public List<QcStepParameterSpecRow> findStepParameterSpecs(UUID snapshotStepId) {
            totalRepoQueries.incrementAndGet();
            return List.copyOf(specs);
        }

        @Override
        public List<OperatorSubmittedValueRow> findSubmittedOperatorValues(List<UUID> pieceOperationIds) {
            totalRepoQueries.incrementAndGet();
            return operatorValues.stream()
                    .filter(v -> pieceOperationIds.contains(v.pieceOperationId()))
                    .toList();
        }

        @Override
        public List<MeasurementValueRow> findMeasurementValuesByPieceOperationIds(List<UUID> pieceOperationIds) {
            totalRepoQueries.incrementAndGet();
            return storedValues.values().stream()
                    .filter(v -> pieceOperationIds.contains(v.pieceOperationId()))
                    .toList();
        }

        @Override
        public void upsertDraftMeasurementValues(List<QcDraftValueUpsert> values, UUID actorId, Instant now) {
            totalRepoQueries.incrementAndGet();
            upsertCalls++;
            for (QcDraftValueUpsert v : values) {
                storedValues.put(
                        key(v.pieceOperationId(), v.stepParameterId()),
                        new MeasurementValueRow(
                                v.id(), v.qcInspectionId(), v.pieceOperationId(), v.stepParameterId(),
                                QcValueStatus.DRAFT, v.valNumeric(), v.valBool(), v.valText(),
                                v.valOptionCode(), v.valOptionLabel(), v.valFileId(), v.result(),
                                now, actorId, null, null));
            }
        }

        @Override
        public int bumpPieceOperationVersions(List<UUID> pieceOperationIds) {
            totalRepoQueries.incrementAndGet();
            int count = 0;
            for (UUID id : pieceOperationIds) {
                FakeOp o = ops.get(id);
                if (o != null && "QC_IN_PROGRESS".equals(o.status())) {
                    ops.put(id, new FakeOp(
                            o.id(), o.scId(), o.pieceId(), o.scProductId(), o.snapshotStepId(),
                            o.serialNumber(), o.status(), o.qcStartedBy(), o.version() + 1,
                            o.qcDecidedAt(), o.activeQcInspectionId()));
                    count++;
                }
            }
            return count;
        }

        @Override public List<QcPieceOperationRow> lockPieceOperationsForQcOpen(List<UUID> ids) { return List.of(); }
        @Override public int markPieceOperationsQcInProgress(List<UUID> ids, UUID a, Instant n) { return 0; }
        @Override public void upsertClaimedQcInspections(List<QcInspectionClaimUpsert> c) {}
        @Override public int deleteBlankOptionalQcDrafts(List<UUID> ids) { return 0; }
        @Override public int markMeasurementValuesSubmitted(List<QcSubmittedValueUpdate> u, UUID a, Instant n) { return 0; }
        @Override public int markPieceOperationsQcDecided(List<QcPieceOperationDecisionUpdate> u, UUID a, Instant n) { return 0; }
        @Override public int markQcInspectionsDecided(List<QcInspectionDecisionUpdate> u, Instant n) { return 0; }
        @Override public List<QcPieceLockRow> lockPiecesByIdOrder(List<UUID> ids) { return List.of(); }
        @Override public List<NextOperationCandidateRow> findNextPendingOperationsForPieces(List<UUID> ids) { return List.of(); }
        @Override public int markPieceOperationsReady(List<UUID> ids) { return 0; }
        @Override public int updatePiecesStatus(List<QcPieceStatusUpdate> u, Instant n) { return 0; }
        @Override public void insertPieceEvents(List<QcPieceEventInsert> e) {}
    }
}
