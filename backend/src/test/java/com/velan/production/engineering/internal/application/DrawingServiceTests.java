package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.DrawingResponse;
import com.velan.production.engineering.internal.domain.DrawingRepository;
import com.velan.production.engineering.internal.domain.DrawingRepository.ChainEntry;
import com.velan.production.engineering.internal.domain.DrawingRepository.DrawingFileRow;
import com.velan.production.engineering.internal.domain.DrawingRepository.DrawingRow;
import com.velan.production.engineering.internal.domain.DrawingRepository.ScProductRow;
import com.velan.production.engineering.internal.domain.DrawingRepository.SizeCardRow;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.ObjectMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DrawingServiceTests {

    private static final byte[] PDF_BYTES = "%PDF-1.7\nhello".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG_BYTES = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    private DrawingRepository repository;
    private InMemoryFileStorage storage;
    private FileService fileService;
    private List<AuditEvent> recordedAudits;
    private DrawingService service;
    private UUID actorId;

    @BeforeEach
    void setUp() {
        repository = mock(DrawingRepository.class);
        storage = spy(new InMemoryFileStorage());
        fileService = mock(FileService.class);
        recordedAudits = new ArrayList<>();
        actorId = UUID.randomUUID();
        when(fileService.resolveCurrentActorId()).thenReturn(actorId);

        StorageProperties props = new StorageProperties(
                "memory",
                StorageProperties.DEFAULT_MAX_FILE_SIZE_BYTES,
                Duration.ofMinutes(5),
                20,
                new StorageProperties.LocalConfig("./.data/files"),
                null);

        PlatformTransactionManager noOpTxManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };

        service = new DrawingService(
                repository,
                storage,
                fileService,
                props,
                recordedAudits::add,
                new TransactionTemplate(noOpTxManager));
    }

    @Test
    void uploadAllowsDraftAndActiveBlocksCancelledAndArchivedAndEnforcesCap() {
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        when(repository.lockScProductForUpdate(scId, scProductId))
                .thenReturn(Optional.of(new ScProductRow(scProductId, scId, productId)));
        when(repository.lockSizeCardForUpdate(scId))
                .thenReturn(Optional.of(new SizeCardRow(scId, "ACTIVE")));
        when(repository.countCurrentDrawings(scId, scProductId)).thenReturn(0);

        MockMultipartFile pdf = new MockMultipartFile("file", "part.pdf", "application/pdf", PDF_BYTES);
        DrawingResponse res = service.upload(scId, scProductId, pdf);

        assertEquals("PRODUCT_DRAWING", res.kind());
        assertEquals(scProductId, res.scProductId());
        assertEquals(1, res.versionNo());
        assertTrue(res.isCurrent());
        assertEquals(1, recordedAudits.size());
        assertEquals(AuditAction.CREATE, recordedAudits.getFirst().action());

        when(repository.lockSizeCardForUpdate(scId))
                .thenReturn(Optional.of(new SizeCardRow(scId, "CANCELLED")));
        assertThrows(BusinessRuleException.class, () -> service.upload(scId, scProductId, pdf));

        when(repository.lockSizeCardForUpdate(scId))
                .thenReturn(Optional.of(new SizeCardRow(scId, "ARCHIVED")));
        assertThrows(BusinessRuleException.class, () -> service.upload(scId, null, pdf));

        when(repository.lockSizeCardForUpdate(scId))
                .thenReturn(Optional.of(new SizeCardRow(scId, "DRAFT_INTAKE")));
        when(repository.countCurrentDrawings(scId, scProductId)).thenReturn(20);
        assertThrows(BusinessRuleException.class, () -> service.upload(scId, scProductId, pdf));
    }

    @Test
    void uploadPerformsCompensatingStorageDeleteWhenDbInsertFails() {
        UUID scId = UUID.randomUUID();
        when(repository.lockSizeCardForUpdate(scId))
                .thenReturn(Optional.of(new SizeCardRow(scId, "DRAFT_INTAKE")));
        when(repository.countCurrentDrawings(scId, null)).thenReturn(0);
        doThrow(new RuntimeException("DB insert failed"))
                .when(repository).insertDrawing(any(), any(), any(), any(), anyString(), any(), any(), any(), anyInt());

        MockMultipartFile pdf = new MockMultipartFile("file", "sc.pdf", "application/pdf", PDF_BYTES);
        assertThrows(RuntimeException.class, () -> service.upload(scId, null, pdf));

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(storage).put(keyCaptor.capture(), any(), anyLong(), anyString());
        verify(storage).delete(keyCaptor.getValue());
        assertFalse(storage.exists(keyCaptor.getValue()));
    }

    @Test
    void uploadRejectsUnsupportedTypeAndSpoofedMagicBytesWith422() {
        UUID scId = UUID.randomUUID();
        MockMultipartFile exe = new MockMultipartFile("file", "bad.exe", "application/octet-stream", PDF_BYTES);
        BusinessRuleException ex1 = assertThrows(BusinessRuleException.class, () -> service.upload(scId, null, exe));
        assertEquals(ErrorCode.ERR_UNSUPPORTED, ex1.getErrorCode());

        MockMultipartFile spoofed = new MockMultipartFile("file", "fake.pdf", "application/pdf", PNG_BYTES);
        BusinessRuleException ex2 = assertThrows(BusinessRuleException.class, () -> service.upload(scId, null, spoofed));
        assertEquals(ErrorCode.ERR_UNSUPPORTED, ex2.getErrorCode());
    }

    @Test
    void replaceUpdatesChainInDraftIntakeAndRejectsActiveOrSuperseded() {
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID oldDrawingId = UUID.randomUUID();
        UUID oldFileId = UUID.randomUUID();

        DrawingRow currentRow = new DrawingRow(oldDrawingId, scId, productId, scProductId, "PRODUCT_DRAWING", oldFileId, 1, true);
        when(repository.findDrawingScope(oldDrawingId)).thenReturn(Optional.of(currentRow));
        when(repository.lockScProductForUpdate(scId, scProductId))
                .thenReturn(Optional.of(new ScProductRow(scProductId, scId, productId)));
        when(repository.lockSizeCardForUpdate(scId))
                .thenReturn(Optional.of(new SizeCardRow(scId, "DRAFT_INTAKE")));
        when(repository.lockDrawingForUpdate(oldDrawingId)).thenReturn(Optional.of(currentRow));

        MockMultipartFile replacement = new MockMultipartFile("file", "rev2.png", "image/png", PNG_BYTES);
        DrawingResponse res = service.replace(oldDrawingId, replacement);

        assertEquals(2, res.versionNo());
        assertTrue(res.isCurrent());
        verify(repository).markSuperseded(eq(oldDrawingId), any(), eq(actorId), eq(res.drawingId()));
        assertEquals(1, recordedAudits.size());
        assertEquals(AuditAction.UPDATE, recordedAudits.getFirst().action());

        when(repository.lockSizeCardForUpdate(scId))
                .thenReturn(Optional.of(new SizeCardRow(scId, "ACTIVE")));
        assertThrows(BusinessRuleException.class, () -> service.replace(oldDrawingId, replacement));

        when(repository.lockSizeCardForUpdate(scId))
                .thenReturn(Optional.of(new SizeCardRow(scId, "DRAFT_INTAKE")));
        DrawingRow supersededRow = new DrawingRow(oldDrawingId, scId, productId, scProductId, "PRODUCT_DRAWING", oldFileId, 1, false);
        when(repository.lockDrawingForUpdate(oldDrawingId)).thenReturn(Optional.of(supersededRow));
        assertThrows(ConflictException.class, () -> service.replace(oldDrawingId, replacement));
    }

    @Test
    void deleteValidatesReasonEnqueuesOutboxAndDoesNotDeleteStorageSynchronously() {
        UUID scId = UUID.randomUUID();
        UUID drawingId1 = UUID.randomUUID();
        UUID drawingId2 = UUID.randomUUID();
        UUID fileId1 = UUID.randomUUID();
        UUID fileId2 = UUID.randomUUID();

        assertThrows(ValidationException.class, () -> service.delete(drawingId2, "short"));
        assertThrows(ValidationException.class, () -> service.delete(drawingId2, "  1234567890  "));

        DrawingRow scope = new DrawingRow(drawingId2, scId, null, null, "SC_DRAWING", fileId2, 2, true);
        when(repository.findDrawingScope(drawingId2)).thenReturn(Optional.of(scope));
        when(repository.lockSizeCardForUpdate(scId)).thenReturn(Optional.of(new SizeCardRow(scId, "ACTIVE")));
        List<ChainEntry> chain = List.of(
                new ChainEntry(drawingId1, fileId1, "sc/" + scId + "/drawings/a.pdf"),
                new ChainEntry(drawingId2, fileId2, "sc/" + scId + "/drawings/b.pdf"));
        when(repository.findVersionChain(drawingId2)).thenReturn(chain);

        service.delete(drawingId2, "Duplicate upload by mistake");

        verify(repository).deleteChainAndEnqueueOutbox(scId, chain);
        verify(storage, never()).delete(anyString());
        assertEquals(1, recordedAudits.size());
        AuditEvent deleteAudit = recordedAudits.getFirst();
        assertEquals(AuditAction.DELETE, deleteAudit.action());
        assertEquals(scId, deleteAudit.scId());
    }

    @Test
    void downloadLinkThrows409WhenStorageDoesNotSupportPresign() {
        UUID scId = UUID.randomUUID();
        UUID drawingId = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        when(repository.findDrawingFile(drawingId))
                .thenReturn(Optional.of(new DrawingFileRow(drawingId, scId, fileId, "k", "doc.pdf", "application/pdf", 10L)));

        assertThrows(ConflictException.class, () -> service.getDownloadLink(drawingId));
    }

    @Test
    void emptyTransactionManagerProviderFailsFastBeforeStoragePutOrAudit() {
        ObjectProvider<PlatformTransactionManager> emptyProvider = new ObjectProvider<>() {
            @Override public PlatformTransactionManager getObject() {
                throw new IllegalStateException("No bean");
            }
            @Override public PlatformTransactionManager getIfAvailable() { return null; }
            @Override public PlatformTransactionManager getIfUnique() { return null; }
        };
        StorageProperties props = new StorageProperties(
                "memory",
                StorageProperties.DEFAULT_MAX_FILE_SIZE_BYTES,
                Duration.ofMinutes(5),
                20,
                new StorageProperties.LocalConfig("./.data/files"),
                null);
        DrawingService unbacked = new DrawingService(repository, storage, fileService, props, recordedAudits::add, emptyProvider);
        MockMultipartFile pdf = new MockMultipartFile("file", "fail.pdf", "application/pdf", PDF_BYTES);
        UUID scId = UUID.randomUUID();
        UUID drawingId = UUID.randomUUID();

        IllegalStateException uploadEx = assertThrows(IllegalStateException.class, () -> unbacked.upload(scId, null, pdf));
        assertTrue(uploadEx.getMessage().contains("PlatformTransactionManager"));

        IllegalStateException replaceEx = assertThrows(IllegalStateException.class, () -> unbacked.replace(drawingId, pdf));
        assertTrue(replaceEx.getMessage().contains("PlatformTransactionManager"));

        IllegalStateException deleteEx = assertThrows(IllegalStateException.class, () -> unbacked.delete(drawingId, "Reason longer than 10 chars"));
        assertTrue(deleteEx.getMessage().contains("PlatformTransactionManager"));

        verify(storage, never()).put(anyString(), any(), anyLong(), anyString());
        assertTrue(recordedAudits.isEmpty());

        AuditService unbackedAudit = AuditService.forJdbc(null, new ObjectMapper());
        assertThrows(IllegalStateException.class, () -> unbackedAudit.record(
                AuditEvent.of(AuditAction.CREATE, "drawing", drawingId.toString(), scId, null, null, null)));
    }
}
