package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.DrawingDownloadLinkResponse;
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
import com.velan.production.shared.error.ApiException;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.storage.FileContentValidator;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.FileStoragePort;
import com.velan.production.shared.storage.StorageKeyBuilder;
import com.velan.production.shared.storage.StorageProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DrawingService {

    private static final Logger log = LoggerFactory.getLogger(DrawingService.class);
    private static final Set<String> UPLOAD_AND_DELETE_ALLOWED_SC_STATUSES = Set.of("DRAFT_INTAKE", "ACTIVE");
    private static final String REPLACE_ALLOWED_SC_STATUS = "DRAFT_INTAKE";
    private static final int MIN_DELETE_REASON_LENGTH = 11;

    private final DrawingRepository repository;
    private final FileStoragePort storage;
    private final FileService fileService;
    private final StorageProperties storageProperties;
    private final Consumer<AuditEvent> auditRecorder;
    private final ObjectProvider<PlatformTransactionManager> transactionManagerProvider;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public DrawingService(
            DrawingRepository repository,
            FileStoragePort storage,
            FileService fileService,
            StorageProperties storageProperties,
            AuditService auditService,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        this.repository = repository;
        this.storage = storage;
        this.fileService = fileService;
        this.storageProperties = storageProperties;
        this.auditRecorder = auditService::record;
        this.transactionManagerProvider = transactionManagerProvider;
        this.transactionTemplate = null;
    }

    DrawingService(
            DrawingRepository repository,
            FileStoragePort storage,
            FileService fileService,
            StorageProperties storageProperties,
            Consumer<AuditEvent> auditRecorder,
            TransactionTemplate transactionTemplate) {
        this.repository = repository;
        this.storage = storage;
        this.fileService = fileService;
        this.storageProperties = storageProperties;
        this.auditRecorder = auditRecorder;
        this.transactionManagerProvider = null;
        this.transactionTemplate = transactionTemplate;
    }

    DrawingService(
            DrawingRepository repository,
            FileStoragePort storage,
            FileService fileService,
            StorageProperties storageProperties,
            Consumer<AuditEvent> auditRecorder,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        this.repository = repository;
        this.storage = storage;
        this.fileService = fileService;
        this.storageProperties = storageProperties;
        this.auditRecorder = auditRecorder;
        this.transactionManagerProvider = transactionManagerProvider;
        this.transactionTemplate = null;
    }

    public DrawingResponse upload(UUID scId, UUID scProductId, MultipartFile file) {
        TransactionTemplate tx = requireTransactionTemplate();
        BufferedValidatedFile validated = validateAndBuffer(file);
        try {
            String storageKey = scProductId != null
                    ? StorageKeyBuilder.forProductDrawing(scId, scProductId, validated.file().extension())
                    : StorageKeyBuilder.forSizeCardDrawing(scId, validated.file().extension());
            String kind = scProductId != null ? "PRODUCT_DRAWING" : "SC_DRAWING";

            putToStorage(storageKey, validated);

            try {
                return tx.execute(status -> {
                    UUID productId = null;
                    if (scProductId != null) {
                        ScProductRow product = repository.lockScProductForUpdate(scId, scProductId)
                                .orElseThrow(() -> new NotFoundException("Size card product not found"));
                        productId = product.productId();
                    }
                    SizeCardRow sc = repository.lockSizeCardForUpdate(scId)
                            .orElseThrow(() -> new NotFoundException("Size card not found"));

                    if (!UPLOAD_AND_DELETE_ALLOWED_SC_STATUSES.contains(sc.status())) {
                        throw new BusinessRuleException(
                                "Drawings cannot be uploaded when Size Card is in status " + sc.status());
                    }

                    int currentCount = repository.countCurrentDrawings(scId, scProductId);
                    int cap = storageProperties.maxFilesPerProduct();
                    if (currentCount >= cap) {
                        throw new BusinessRuleException(scProductId != null
                                ? "Maximum " + cap + " current drawings allowed per product"
                                : "Maximum " + cap + " current Size Card-level drawings allowed");
                    }

                    UUID fileId = UUID.randomUUID();
                    UUID drawingId = UUID.randomUUID();
                    UUID actorId = fileService.resolveCurrentActorId();
                    Instant now = Instant.now();

                    fileService.recordUploadedFile(
                            fileId,
                            scId,
                            storageKey,
                            validated.file().sanitizedFilename(),
                            validated.file().normalizedContentType(),
                            validated.file().sizeBytes(),
                            validated.file().sha256Hex(),
                            now);

                    repository.insertDrawing(
                            drawingId,
                            scId,
                            productId,
                            scProductId,
                            kind,
                            fileId,
                            actorId,
                            now,
                            1);

                    Map<String, Object> newValue = new LinkedHashMap<>();
                    newValue.put("drawingId", drawingId);
                    newValue.put("fileId", fileId);
                    newValue.put("kind", kind);
                    newValue.put("scProductId", scProductId);
                    newValue.put("fileName", validated.file().sanitizedFilename());
                    newValue.put("versionNo", 1);
                    auditRecorder.accept(AuditEvent.of(
                            AuditAction.CREATE,
                            "drawing",
                            drawingId.toString(),
                            scId,
                            null,
                            newValue,
                            null));

                    return new DrawingResponse(
                            drawingId,
                            kind,
                            scProductId,
                            validated.file().sanitizedFilename(),
                            validated.file().normalizedContentType(),
                            validated.file().sizeBytes(),
                            1,
                            true,
                            actorId,
                            now,
                            null);
                });
            } catch (RuntimeException ex) {
                compensatingDelete(storageKey);
                throw ex;
            }
        } finally {
            deleteTempQuietly(validated.tempFile());
        }
    }

    @Transactional(readOnly = true)
    public List<DrawingResponse> list(UUID scId, UUID scProductId, boolean includeSuperseded) {
        if (!repository.sizeCardExists(scId)) {
            throw new NotFoundException("Size card not found");
        }
        return repository.listDrawings(scId, scProductId, includeSuperseded);
    }

    public DrawingResponse replace(UUID drawingId, MultipartFile file) {
        TransactionTemplate tx = requireTransactionTemplate();
        BufferedValidatedFile validated = validateAndBuffer(file);
        try {
            DrawingRow scope = repository.findDrawingScope(drawingId)
                    .orElseThrow(() -> new NotFoundException("Drawing not found"));

            String newStorageKey = scope.scProductId() != null
                    ? StorageKeyBuilder.forProductDrawing(scope.scId(), scope.scProductId(), validated.file().extension())
                    : StorageKeyBuilder.forSizeCardDrawing(scope.scId(), validated.file().extension());

            putToStorage(newStorageKey, validated);

            try {
                return tx.execute(status -> {
                    if (scope.scProductId() != null) {
                        repository.lockScProductForUpdate(scope.scId(), scope.scProductId())
                                .orElseThrow(() -> new NotFoundException("Size card product not found"));
                    }
                    SizeCardRow sc = repository.lockSizeCardForUpdate(scope.scId())
                            .orElseThrow(() -> new NotFoundException("Size card not found"));
                    DrawingRow locked = repository.lockDrawingForUpdate(drawingId)
                            .orElseThrow(() -> new NotFoundException("Drawing not found"));

                    if (!REPLACE_ALLOWED_SC_STATUS.equals(sc.status())) {
                        throw new BusinessRuleException(
                                "Drawings can only be replaced when Size Card is in DRAFT_INTAKE (current: " + sc.status() + ")");
                    }
                    if (!locked.isCurrent()) {
                        throw new ConflictException("Only the current version of a drawing can be replaced");
                    }

                    UUID newFileId = UUID.randomUUID();
                    UUID newDrawingId = UUID.randomUUID();
                    UUID actorId = fileService.resolveCurrentActorId();
                    Instant now = Instant.now();
                    int nextVersion = locked.versionNo() + 1;

                    fileService.recordUploadedFile(
                            newFileId,
                            locked.scId(),
                            newStorageKey,
                            validated.file().sanitizedFilename(),
                            validated.file().normalizedContentType(),
                            validated.file().sizeBytes(),
                            validated.file().sha256Hex(),
                            now);

                    repository.insertDrawing(
                            newDrawingId,
                            locked.scId(),
                            locked.productId(),
                            locked.scProductId(),
                            locked.kind(),
                            newFileId,
                            actorId,
                            now,
                            nextVersion);

                    repository.markSuperseded(locked.drawingId(), now, actorId, newDrawingId);

                    Map<String, Object> oldValue = Map.of(
                            "drawingId", locked.drawingId(),
                            "fileId", locked.fileId(),
                            "versionNo", locked.versionNo());
                    Map<String, Object> newValue = Map.of(
                            "drawingId", newDrawingId,
                            "fileId", newFileId,
                            "versionNo", nextVersion,
                            "fileName", validated.file().sanitizedFilename());
                    auditRecorder.accept(AuditEvent.of(
                            AuditAction.UPDATE,
                            "drawing",
                            newDrawingId.toString(),
                            locked.scId(),
                            oldValue,
                            newValue,
                            null));

                    return new DrawingResponse(
                            newDrawingId,
                            locked.kind(),
                            locked.scProductId(),
                            validated.file().sanitizedFilename(),
                            validated.file().normalizedContentType(),
                            validated.file().sizeBytes(),
                            nextVersion,
                            true,
                            actorId,
                            now,
                            null);
                });
            } catch (RuntimeException ex) {
                compensatingDelete(newStorageKey);
                throw ex;
            }
        } finally {
            deleteTempQuietly(validated.tempFile());
        }
    }

    @Transactional
    public void delete(UUID drawingId, String reason) {
        TransactionTemplate tx = requireTransactionTemplate();
        if (reason == null || reason.trim().length() < MIN_DELETE_REASON_LENGTH) {
            throw new ValidationException("Delete reason must be longer than 10 characters");
        }
        String trimmedReason = reason.trim();

        tx.executeWithoutResult(status -> {
            DrawingRow scope = repository.findDrawingScope(drawingId)
                    .orElseThrow(() -> new NotFoundException("Drawing not found"));

            if (scope.scProductId() != null) {
                repository.lockScProductForUpdate(scope.scId(), scope.scProductId())
                        .orElseThrow(() -> new NotFoundException("Size card product not found"));
            }
            SizeCardRow sc = repository.lockSizeCardForUpdate(scope.scId())
                    .orElseThrow(() -> new NotFoundException("Size card not found"));

            if (!UPLOAD_AND_DELETE_ALLOWED_SC_STATUSES.contains(sc.status())) {
                throw new BusinessRuleException(
                        "Drawings cannot be deleted when Size Card is in status " + sc.status());
            }

            List<ChainEntry> chain = repository.findVersionChain(drawingId);
            if (chain.isEmpty()) {
                throw new NotFoundException("Drawing not found");
            }

            repository.deleteChainAndEnqueueOutbox(scope.scId(), chain);

            List<UUID> drawingIds = chain.stream().map(entry -> entry.drawingId()).toList();
            List<UUID> fileIds = chain.stream().map(entry -> entry.fileId()).distinct().toList();
            auditRecorder.accept(AuditEvent.of(
                    AuditAction.DELETE,
                    "drawing",
                    drawingId.toString(),
                    scope.scId(),
                    Map.of("drawingIds", drawingIds, "fileIds", fileIds),
                    null,
                    trimmedReason));
        });
    }

    @Transactional(readOnly = true)
    public DrawingDownloadLinkResponse getDownloadLink(UUID drawingId) {
        DrawingFileRow file = repository.findDrawingFile(drawingId)
                .orElseThrow(() -> new NotFoundException("Drawing not found"));
        URI url = storage.presignedGetUrl(
                        file.storageKey(),
                        storageProperties.presignTtl(),
                        file.fileName(),
                        file.contentType())
                .orElseThrow(() -> new ConflictException(
                        "Presigned download links are not supported by the active storage mode; use /api/v1/drawings/"
                                + drawingId + "/content"));
        return new DrawingDownloadLinkResponse(
                url.toString(),
                Instant.now().plus(storageProperties.presignTtl()),
                file.fileName());
    }

    @Transactional(readOnly = true)
    public DrawingContent getContent(UUID drawingId) {
        DrawingFileRow file = repository.findDrawingFile(drawingId)
                .orElseThrow(() -> new NotFoundException("Drawing not found"));
        return new DrawingContent(
                file.fileName(),
                file.contentType(),
                file.sizeBytes(),
                storage.get(file.storageKey()));
    }

    private TransactionTemplate requireTransactionTemplate() {
        if (transactionTemplate != null) {
            return transactionTemplate;
        }
        if (transactionManagerProvider != null) {
            PlatformTransactionManager txManager = transactionManagerProvider.getIfAvailable();
            if (txManager != null) {
                return new TransactionTemplate(txManager);
            }
        }
        throw new IllegalStateException("PlatformTransactionManager is not available");
    }

    private BufferedValidatedFile validateAndBuffer(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ValidationException("File must not be empty");
        }
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("velan-drawing-", ".tmp");
            try (InputStream in = file.getInputStream(); OutputStream out = Files.newOutputStream(tempFile)) {
                in.transferTo(out);
            }
            FileContentValidator.ValidatedFile validated;
            try (InputStream in = Files.newInputStream(tempFile)) {
                validated = FileContentValidator.validate(
                        file.getOriginalFilename(),
                        file.getContentType(),
                        storageProperties.maxFileSizeBytes(),
                        in);
            } catch (ValidationException ve) {
                throw mapValidationException(ve);
            }
            return new BufferedValidatedFile(validated, tempFile);
        } catch (IOException ex) {
            deleteTempQuietly(tempFile);
            throw new IllegalStateException("Failed to buffer uploaded drawing", ex);
        } catch (RuntimeException ex) {
            deleteTempQuietly(tempFile);
            throw ex;
        }
    }

    private static RuntimeException mapValidationException(ValidationException ve) {
        String msg = ve.getMessage() == null ? "" : ve.getMessage();
        if (msg.contains("Unsupported file extension")
                || msg.contains("Content-Type")
                || msg.contains("signature")) {
            return new BusinessRuleException(ErrorCode.ERR_UNSUPPORTED, msg);
        }
        if (msg.contains("exceeds maximum allowed size")) {
            return new PayloadTooLargeException(msg);
        }
        return ve;
    }

    private void putToStorage(String storageKey, BufferedValidatedFile validated) {
        try (InputStream in = Files.newInputStream(validated.tempFile())) {
            storage.put(
                    storageKey,
                    in,
                    validated.file().sizeBytes(),
                    validated.file().normalizedContentType());
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read buffered drawing for upload", ex);
        }
    }

    private void compensatingDelete(String storageKey) {
        try {
            storage.delete(storageKey);
        } catch (RuntimeException cleanupEx) {
            log.error("Best-effort compensating storage delete failed for key={}", storageKey, cleanupEx);
        }
    }

    private static void deleteTempQuietly(Path tempFile) {
        if (tempFile != null) {
            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException ignored) {
            }
        }
    }

    private record BufferedValidatedFile(FileContentValidator.ValidatedFile file, Path tempFile) {
    }

    private static final class PayloadTooLargeException extends ApiException {
        private PayloadTooLargeException(String message) {
            super(HttpStatus.CONTENT_TOO_LARGE, ErrorCode.ERR_VALIDATION, message);
        }
    }
}
