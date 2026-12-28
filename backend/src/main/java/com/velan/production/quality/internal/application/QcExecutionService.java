package com.velan.production.quality.internal.application;

import com.velan.production.execution.api.CompletionRecalculationPort;
import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.quality.api.ApplyToAllQcRequest;
import com.velan.production.quality.api.AssignQcPieceOperationsRequest;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.OpenQcPieceOperationsResponse;
import com.velan.production.quality.api.QcGridResponse;
import com.velan.production.quality.api.QcPassedOperatorOotEvent;
import com.velan.production.quality.api.QcValueFileUploadResponse;
import com.velan.production.quality.api.ReviewQcPieceOperationsRequest;
import com.velan.production.quality.api.ReviewQcPieceOperationsResponse;
import com.velan.production.quality.api.SaveQcGridRequest;
import com.velan.production.quality.api.SaveQcGridResponse;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsResponse;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcInspectionDecision;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ApiException;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.SectionScope;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.shared.storage.FileContentValidator;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.FileStoragePort;
import com.velan.production.shared.storage.StorageKeyBuilder;
import com.velan.production.shared.storage.StorageProperties;
import com.velan.production.shared.tolerance.domain.ToleranceFlag;
import com.velan.production.shared.tolerance.ValueToleranceEvaluator;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Service
public class QcExecutionService {

    public static final int MAX_OPEN_BATCH = QcExecutionRepository.MAX_BATCH_PIECES;
    public static final int MAX_GRID_CELLS = 150 * 15;
    public static final int MAX_TEXT_LENGTH = 1000;
    public static final String EVENT_QC_INSPECTION_OPENED = "QC_INSPECTION_OPENED";
    public static final String EVENT_QC_PASSED = "QC_PASSED";
    public static final String EVENT_QC_FAILED = "QC_FAILED";
    public static final String EVENT_PIECE_ON_HOLD_QC_FAILED = "PIECE_ON_HOLD_QC_FAILED";

    private static final Logger log = LoggerFactory.getLogger(QcExecutionService.class);
    private static final String STATUS_PENDING = QcExecutionSupport.STATUS_PENDING;
    private static final String STATUS_READY = QcExecutionSupport.STATUS_READY;
    private static final String STATUS_QC_PENDING = QcExecutionSupport.STATUS_QC_PENDING;
    private static final String STATUS_QC_IN_PROGRESS = QcExecutionSupport.STATUS_QC_IN_PROGRESS;
    private static final String STATUS_PASSED = QcExecutionSupport.STATUS_PASSED;
    private static final String STATUS_FAILED = QcExecutionSupport.STATUS_FAILED;
    private static final Set<String> ALLOWED_PIECE_STATUSES = QcExecutionSupport.ALLOWED_PIECE_STATUSES;
    private static final Set<String> SUBMITTED_OP_STATUSES = Set.of(
            "PASSED",
            "FAILED",
            "CONCESSION_ACCEPTED",
            "BYPASSED",
            "CANCELLED");
    private static final Set<String> COPYABLE_DATA_TYPES = Set.of(
            "NUMERIC", "YES_NO", "SINGLE_SELECT", "TEXT");
    private static final Set<String> ALLOWED_IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg");

    private final QcExecutionRepository repository;
    private final SectionScopeResolver sectionScopeResolver;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final StepTolerancesReadPort stepTolerancesReadPort;
    private final FileStoragePort fileStorage;
    private final FileService fileService;
    private final StorageProperties storageProperties;
    private final TransactionTemplate transactionTemplate;
    private final DailyPriorityEntryCompletionPort dailyPriorityEntryCompletionPort;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CompletionRecalculationPort completionRecalculationPort;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.velan.production.vendor.api.VendorReturnQcBridgePort vendorReturnQcBridgePort;
    private final QcExceptionService qcExceptionService;
    private final com.velan.production.quality.internal.domain.ExceptionExecutionRepository exceptionExecutionRepository;

    @Autowired
    public QcExecutionService(
            QcExecutionRepository repository,
            SectionScopeResolver sectionScopeResolver,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<StepTolerancesReadPort> stepTolerancesReadPortProvider,
            ObjectProvider<FileStoragePort> fileStorageProvider,
            ObjectProvider<FileService> fileServiceProvider,
            ObjectProvider<StorageProperties> storagePropertiesProvider,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider,
            ObjectProvider<DailyPriorityEntryCompletionPort> dailyPriorityEntryCompletionPortProvider,
            ObjectProvider<QcExceptionService> qcExceptionServiceProvider,
            ObjectProvider<com.velan.production.quality.internal.domain.ExceptionExecutionRepository> exceptionExecutionRepositoryProvider) {
        this(
                repository,
                sectionScopeResolver,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC(),
                stepTolerancesReadPortProvider != null ? stepTolerancesReadPortProvider.getIfAvailable() : null,
                fileStorageProvider != null ? fileStorageProvider.getIfAvailable() : null,
                fileServiceProvider != null ? fileServiceProvider.getIfAvailable() : null,
                storagePropertiesProvider != null ? storagePropertiesProvider.getIfAvailable() : null,
                transactionManagerProvider != null && transactionManagerProvider.getIfAvailable() != null
                        ? new TransactionTemplate(transactionManagerProvider.getIfAvailable())
                        : null,
                dailyPriorityEntryCompletionPortProvider != null
                        ? dailyPriorityEntryCompletionPortProvider.getIfAvailable()
                        : null,
                qcExceptionServiceProvider != null
                        ? qcExceptionServiceProvider.getIfAvailable()
                        : null,
                exceptionExecutionRepositoryProvider != null
                        ? exceptionExecutionRepositoryProvider.getIfAvailable()
                        : null);
    }

    public QcExecutionService(
            QcExecutionRepository repository,
            SectionScopeResolver sectionScopeResolver,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this(repository, sectionScopeResolver, idempotencyService, auditService, objectMapper, clock,
                null, null, null, null, null, null);
    }

    public QcExecutionService(
            QcExecutionRepository repository,
            SectionScopeResolver sectionScopeResolver,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock,
            StepTolerancesReadPort stepTolerancesReadPort,
            FileStoragePort fileStorage,
            FileService fileService,
            StorageProperties storageProperties,
            TransactionTemplate transactionTemplate) {
        this(repository, sectionScopeResolver, idempotencyService, auditService, objectMapper, clock,
                stepTolerancesReadPort, fileStorage, fileService, storageProperties, transactionTemplate, null);
    }

    public QcExecutionService(
            QcExecutionRepository repository,
            SectionScopeResolver sectionScopeResolver,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock,
            StepTolerancesReadPort stepTolerancesReadPort,
            FileStoragePort fileStorage,
            FileService fileService,
            StorageProperties storageProperties,
            TransactionTemplate transactionTemplate,
            DailyPriorityEntryCompletionPort dailyPriorityEntryCompletionPort) {
        this(repository, sectionScopeResolver, idempotencyService, auditService, objectMapper, clock,
                stepTolerancesReadPort, fileStorage, fileService, storageProperties, transactionTemplate,
                dailyPriorityEntryCompletionPort, null);
    }

    public QcExecutionService(
            QcExecutionRepository repository,
            SectionScopeResolver sectionScopeResolver,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock,
            StepTolerancesReadPort stepTolerancesReadPort,
            FileStoragePort fileStorage,
            FileService fileService,
            StorageProperties storageProperties,
            TransactionTemplate transactionTemplate,
            DailyPriorityEntryCompletionPort dailyPriorityEntryCompletionPort,
            QcExceptionService qcExceptionService) {
        this(repository, sectionScopeResolver, idempotencyService, auditService, objectMapper, clock,
                stepTolerancesReadPort, fileStorage, fileService, storageProperties, transactionTemplate,
                dailyPriorityEntryCompletionPort, qcExceptionService, null);
    }

    public QcExecutionService(
            QcExecutionRepository repository,
            SectionScopeResolver sectionScopeResolver,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock,
            StepTolerancesReadPort stepTolerancesReadPort,
            FileStoragePort fileStorage,
            FileService fileService,
            StorageProperties storageProperties,
            TransactionTemplate transactionTemplate,
            DailyPriorityEntryCompletionPort dailyPriorityEntryCompletionPort,
            QcExceptionService qcExceptionService,
            com.velan.production.quality.internal.domain.ExceptionExecutionRepository exceptionExecutionRepository) {
        this.exceptionExecutionRepository = exceptionExecutionRepository;
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.sectionScopeResolver = Objects.requireNonNull(sectionScopeResolver, "sectionScopeResolver must not be null");
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.stepTolerancesReadPort = stepTolerancesReadPort;
        this.fileStorage = fileStorage;
        this.fileService = fileService;
        this.storageProperties = storageProperties;
        this.transactionTemplate = transactionTemplate;
        this.dailyPriorityEntryCompletionPort = dailyPriorityEntryCompletionPort;
        this.qcExceptionService = qcExceptionService;
    }

    @Transactional
    public OpenQcPieceOperationsResponse open(
            OpenQcPieceOperationsRequest request,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        String trimmedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (trimmedKey.isEmpty()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
        if (request.scProductId() == null) {
            throw new ValidationException("scProductId is required");
        }
        if (request.snapshotStepId() == null) {
            throw new ValidationException("snapshotStepId is required");
        }
        if (request.pieceOperationIds() == null || request.pieceOperationIds().isEmpty()) {
            throw new ValidationException("pieceOperationIds must not be empty");
        }
        List<UUID> requestedIds = new ArrayList<>(new LinkedHashSet<>(request.pieceOperationIds()));
        if (requestedIds.size() > MAX_OPEN_BATCH) {
            throw new ValidationException("At most " + MAX_OPEN_BATCH + " piece operations may be opened in one request");
        }

        String scopedKey = sha256Hex(actor.userId() + ":QC_PIECE_OP_OPEN:" + trimmedKey);
        String requestHash = sha256Hex(request.scProductId() + ":" + request.snapshotStepId() + ":"
                + requestedIds.stream().map(id -> Objects.toString(id, "")).collect(Collectors.joining(",")));

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserialize(replay.get());
            }
        }

        SectionScope scope = resolveFailClosedScope(actor);

        QcExecutionRepository.QcStepContextRow stepCtx = repository
                .lockStepContext(request.scProductId(), request.snapshotStepId())
                .orElseThrow(() -> new NotFoundException(
                        "Step not found for scProductId=" + request.scProductId()
                                + " and snapshotStepId=" + request.snapshotStepId()));

        enforceSectionAccess(scope, stepCtx);
        QcExecutionSupport.requireSupportedActiveStep(stepCtx);
        boolean isQcKind = "QC".equals(stepCtx.operationKind());
        boolean isVendorKind = "VENDOR".equals(stepCtx.operationKind());
        boolean isInHouseKind = "IN_HOUSE".equals(stepCtx.operationKind());
        String expectedOpenStatus = isQcKind ? STATUS_READY : STATUS_QC_PENDING;

        List<QcExecutionRepository.QcPieceOperationRow> lockedRows =
                repository.lockPieceOperationsForQcOpen(requestedIds);

        Map<UUID, QcExecutionRepository.QcPieceOperationRow> rowById = new LinkedHashMap<>();
        for (QcExecutionRepository.QcPieceOperationRow row : lockedRows) {
            rowById.put(row.id(), row);
        }

        List<UUID> missingIds = new ArrayList<>();
        for (UUID id : requestedIds) {
            if (!rowById.containsKey(id)) {
                missingIds.add(id);
            }
        }
        if (!missingIds.isEmpty()) {
            throw new NotFoundException("Piece operation(s) not found: " + missingIds);
        }

        List<String> ruleFailures = new ArrayList<>();
        List<String> claimConflicts = new ArrayList<>();
        List<UUID> newlyOpeningIds = new ArrayList<>();
        List<QcExecutionRepository.QcPieceOperationRow> alreadyOpenedRows = new ArrayList<>();

        for (UUID id : requestedIds) {
            QcExecutionRepository.QcPieceOperationRow row = rowById.get(id);
            if (!request.scProductId().equals(row.scProductId())
                    || !request.snapshotStepId().equals(row.snapshotStepId())) {
                ruleFailures.add(label(row) + ": does not belong to (scProductId, snapshotStepId)");
                continue;
            }
            if (!ALLOWED_PIECE_STATUSES.contains(row.pieceStatus())) {
                ruleFailures.add(label(row) + ": piece status is " + row.pieceStatus());
                continue;
            }
            if (isInHouseKind && row.operatorSubmitterIds().contains(actor.userId())) {
                ruleFailures.add(label(row)
                        + ": QC user cannot inspect an operation because they submitted its operator values");
                continue;
            }
            if (STATUS_QC_IN_PROGRESS.equals(row.status())) {
                if (actor.userId().equals(row.qcStartedBy())) {
                    if (isVendorKind && !validateVendorOpenEligibility(row, true, ruleFailures)) {
                        continue;
                    }
                    alreadyOpenedRows.add(row);
                } else {
                    claimConflicts.add(label(row) + " (claimed by " + holderLabel(row) + ")");
                }
                continue;
            }
            if (isVendorKind) {
                if (validateVendorOpenEligibility(row, false, ruleFailures)) {
                    newlyOpeningIds.add(id);
                }
                continue;
            }
            if (!expectedOpenStatus.equals(row.status())) {
                ruleFailures.add(label(row) + ": operation status is " + row.status());
                continue;
            }
            newlyOpeningIds.add(id);
        }

        if (!ruleFailures.isEmpty()) {
            throw new BusinessRuleException("Cannot open QC piece operations: " + String.join("; ", ruleFailures));
        }
        if (!claimConflicts.isEmpty()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Piece operation(s) already claimed by another QC user: " + String.join("; ", claimConflicts));
        }

        Instant now = Instant.now(clock);
        if (!newlyOpeningIds.isEmpty()) {
            if (isVendorKind) {
                List<UUID> untrackedFallbackIds = newlyOpeningIds.stream()
                        .filter(id -> rowById.get(id).vendorDcTrackerId() == null)
                        .toList();
                if (!untrackedFallbackIds.isEmpty()) {
                    QcExecutionRepository.VendorFallbackCapacity cap = repository.checkUntrackedVendorFallbackCapacity(
                            request.scProductId(), request.snapshotStepId(), untrackedFallbackIds);
                    if (cap != null && cap.remainingEligible() < cap.outstandingCount()) {
                        throw new ConflictException(
                                ErrorCode.ERR_CONFLICT,
                                "Untracked vendor QC fallback would leave " + cap.remainingEligible()
                                        + " untagged PENDING ops (< " + cap.outstandingCount()
                                        + " outstanding on open DCs); inward through the DC");
                    }
                }
            }
            int updated = isVendorKind
                    ? repository.markPieceOperationsQcInProgressFromStatuses(
                            newlyOpeningIds, Set.of(STATUS_QC_PENDING, STATUS_PENDING), actor.userId(), now)
                    : repository.markPieceOperationsQcInProgress(
                            newlyOpeningIds, expectedOpenStatus, actor.userId(), now);
            if (updated != newlyOpeningIds.size()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Concurrent modification while opening QC piece operations");
            }

            List<QcExecutionRepository.QcInspectionClaimUpsert> claims = new ArrayList<>(newlyOpeningIds.size());
            List<QcExecutionRepository.QcPieceEventInsert> events = new ArrayList<>(newlyOpeningIds.size());
            for (UUID id : newlyOpeningIds) {
                QcExecutionRepository.QcPieceOperationRow row = rowById.get(id);
                claims.add(new QcExecutionRepository.QcInspectionClaimUpsert(
                        UUID.randomUUID(),
                        row.scId(),
                        row.pieceId(),
                        row.id(),
                        actor.userId(),
                        QcInspectionDecision.CLAIMED_IN_PROGRESS,
                        now));
                events.add(new QcExecutionRepository.QcPieceEventInsert(
                        UUID.randomUUID(),
                        row.scId(),
                        row.pieceId(),
                        row.id(),
                        EVENT_QC_INSPECTION_OPENED,
                        row.status(),
                        STATUS_QC_IN_PROGRESS,
                        actor.userId(),
                        now,
                        null));
            }
            repository.upsertClaimedQcInspections(claims);
            repository.insertPieceEvents(events);

            auditService.record(
                    new AuditEvent(
                            AuditAction.STATUS_CHANGE,
                            "QC_PIECE_OPERATION",
                            stepCtx.snapshotStepId().toString(),
                            stepCtx.scId(),
                            Map.of(
                                    "status", isVendorKind ? "PENDING_OR_QC_PENDING" : expectedOpenStatus,
                                    "count", newlyOpeningIds.size()),
                            Map.of(
                                    "status", STATUS_QC_IN_PROGRESS,
                                    "scProductId", stepCtx.scProductId(),
                                    "snapshotStepId", stepCtx.snapshotStepId(),
                                    "pieceOperationIds", newlyOpeningIds),
                            null),
                    actor.userId(),
                    primaryRole(actor));
        }

        List<OpenQcPieceOperationsResponse.OpenedQcPieceOperationItem> items = new ArrayList<>(requestedIds.size());
        Set<UUID> newlyOpenedSet = Set.copyOf(newlyOpeningIds);
        for (UUID id : requestedIds) {
            QcExecutionRepository.QcPieceOperationRow row = rowById.get(id);
            if (newlyOpenedSet.contains(id)) {
                items.add(new OpenQcPieceOperationsResponse.OpenedQcPieceOperationItem(
                        row.id(),
                        row.pieceId(),
                        row.serialNumber(),
                        STATUS_QC_IN_PROGRESS,
                        now,
                        actor.userId(),
                        row.version() + 1));
            } else {
                items.add(new OpenQcPieceOperationsResponse.OpenedQcPieceOperationItem(
                        row.id(),
                        row.pieceId(),
                        row.serialNumber(),
                        row.status(),
                        row.qcStartedAt(),
                        row.qcStartedBy(),
                        row.version()));
            }
        }

        OpenQcPieceOperationsResponse response = new OpenQcPieceOperationsResponse(
                stepCtx.scId(),
                stepCtx.scProductId(),
                stepCtx.snapshotStepId(),
                stepCtx.operationId(),
                stepCtx.sectionId(),
                newlyOpeningIds.size(),
                alreadyOpenedRows.size(),
                List.copyOf(items));

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serialize(response));
        }
        return response;
    }

    @Transactional(readOnly = true)
    public QcGridResponse getGrid(UUID scProductId, UUID snapshotStepId, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (scProductId == null || snapshotStepId == null) {
            throw new ValidationException("scProductId and snapshotStepId are required");
        }
        if (stepTolerancesReadPort == null) {
            throw new IllegalStateException("StepTolerancesReadPort is not available");
        }

        SectionScope scope = resolveFailClosedScope(actor);
        QcExecutionRepository.QcStepContextRow stepCtx = repository
                .findStepContext(scProductId, snapshotStepId)
                .orElseThrow(() -> new NotFoundException(
                        "Step not found for scProductId=" + scProductId
                                + " and snapshotStepId=" + snapshotStepId));
        enforceSectionAccess(scope, stepCtx);
        if (stepCtx.operationKind() == null
                || !QcExecutionSupport.SUPPORTED_OPERATION_KINDS.contains(stepCtx.operationKind())) {
            throw new BusinessRuleException(
                    "Operation kind " + stepCtx.operationKind() + " is not supported in QC measurement grid");
        }

        List<ToleranceParameterResponse> parameters = stepTolerancesReadPort.getStepTolerances(snapshotStepId);
        Map<UUID, String> kindByParamId = new HashMap<>(parameters.size());
        for (ToleranceParameterResponse param : parameters) {
            kindByParamId.put(param.parameterId(), param.kind());
        }

        boolean isVendorKind = "VENDOR".equals(stepCtx.operationKind());
        boolean isQcKind = "QC".equals(stepCtx.operationKind());
        boolean d3VendorQcEnabled = vendorReturnQcBridgePort != null && vendorReturnQcBridgePort.isReturnQcEnabled();
        boolean v2VendorQcEnabled = vendorReturnQcBridgePort != null && vendorReturnQcBridgePort.isV2Enabled();
        boolean anyVendorQcBridge = d3VendorQcEnabled || v2VendorQcEnabled;
        Map<UUID, com.velan.production.vendor.api.VendorReturnQcBridgePort.VendorOpInfo> d3VendorInfoByOpId =
                anyVendorQcBridge
                        ? vendorReturnQcBridgePort.lookupVendorOpInfoForStep(scProductId, snapshotStepId)
                        : Map.of();
        boolean hasDualVendorOp = d3VendorInfoByOpId.values().stream()
                .anyMatch(v -> "DUAL".equals(v.verificationMode())
                        || (v2VendorQcEnabled && ("PRODUCTION".equals(v.verificationMode()) || "BOTH".equals(v.verificationMode()))));

        List<QcExecutionRepository.QcPieceOperationRow> claimedRows;
        if (isVendorKind && !hasDualVendorOp) {
            claimedRows = repository.findQcInProgressPieceOperations(scProductId, snapshotStepId, actor.userId());
        } else if (isVendorKind) {
            claimedRows = repository.findQcPieceOperationsForStep(
                    scProductId, snapshotStepId, Set.of(STATUS_QC_PENDING, STATUS_QC_IN_PROGRESS, STATUS_PASSED, STATUS_FAILED));
        } else {
            Set<String> visibleStatuses = isQcKind
                    ? (!hasDualVendorOp
                            ? Set.of(STATUS_READY, STATUS_QC_IN_PROGRESS, STATUS_PASSED, STATUS_FAILED)
                            : Set.of(STATUS_READY, STATUS_QC_PENDING, STATUS_QC_IN_PROGRESS, STATUS_PASSED, STATUS_FAILED))
                    : Set.of(STATUS_QC_PENDING, STATUS_QC_IN_PROGRESS, STATUS_PASSED, STATUS_FAILED);
            claimedRows = repository.findQcPieceOperationsForStep(scProductId, snapshotStepId, visibleStatuses);
        }
        if (!d3VendorInfoByOpId.isEmpty()) {
            claimedRows = claimedRows.stream()
                    .filter(row -> {
                        var vInfo = d3VendorInfoByOpId.get(row.id());
                        return vInfo == null
                                || (!"SINGLE".equals(vInfo.verificationMode())
                                    && !(v2VendorQcEnabled && "RM".equals(vInfo.verificationMode())));
                    })
                    .toList();
        }
        List<UUID> openedIds = new ArrayList<>(claimedRows.size());
        for (QcExecutionRepository.QcPieceOperationRow op : claimedRows) {
            openedIds.add(op.id());
        }

        // Vendor stays blind; IN_HOUSE exposes read-only operator submitted values (R3) only for non-vendor-routed ops
        Map<UUID, Map<UUID, QcExecutionRepository.OperatorSubmittedValueRow>> opValuesByOpAndParam = new HashMap<>();
        if ("IN_HOUSE".equals(stepCtx.operationKind()) && !openedIds.isEmpty()) {
            List<UUID> nonVendorOpIds = d3VendorInfoByOpId.isEmpty()
                    ? openedIds
                    : openedIds.stream().filter(id -> !d3VendorInfoByOpId.containsKey(id)).toList();
            if (!nonVendorOpIds.isEmpty()) {
                for (QcExecutionRepository.OperatorSubmittedValueRow ov :
                        repository.findSubmittedOperatorValues(nonVendorOpIds)) {
                    opValuesByOpAndParam
                            .computeIfAbsent(ov.pieceOperationId(), k -> new HashMap<>())
                            .put(ov.stepParameterId(), ov);
                }
            }
        }

        Map<UUID, QcExecutionRepository.QcAssignmentAndRemarkRow> assignRemarksByOpId =
                (!isVendorKind && !openedIds.isEmpty())
                        ? repository.findQcAssignmentAndRemarks(openedIds)
                        : Map.of();

        Map<UUID, Map<UUID, QcExecutionRepository.MeasurementValueRow>> qcValuesByOpAndParam = new HashMap<>();
        if (!openedIds.isEmpty()) {
            for (QcExecutionRepository.MeasurementValueRow mv :
                    repository.findMeasurementValuesByPieceOperationIds(openedIds)) {
                qcValuesByOpAndParam
                        .computeIfAbsent(mv.pieceOperationId(), k -> new HashMap<>())
                        .put(mv.stepParameterId(), mv);
            }
        }

        List<UUID> trackerIds = claimedRows.stream()
                .map(row -> row.vendorDcTrackerId())
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<UUID, QcExecutionRepository.QcVendorDcInfo> dcInfoById = trackerIds.isEmpty()
                ? Map.of()
                : repository.findVendorDcInfoByTrackerIds(trackerIds);

        List<QcGridResponse.GridRow> gridRows = new ArrayList<>(claimedRows.size());
        for (QcExecutionRepository.QcPieceOperationRow op : claimedRows) {
            Map<UUID, QcExecutionRepository.OperatorSubmittedValueRow> opRowMap =
                    opValuesByOpAndParam.getOrDefault(op.id(), Map.of());
            Map<UUID, QcExecutionRepository.MeasurementValueRow> qcRowMap =
                    qcValuesByOpAndParam.getOrDefault(op.id(), Map.of());

            List<QcGridResponse.GridCell> cells = new ArrayList<>(parameters.size());
            for (ToleranceParameterResponse param : parameters) {
                String paramKind = kindByParamId.get(param.parameterId());

                QcExecutionRepository.OperatorSubmittedValueRow ov = opRowMap.get(param.parameterId());
                QcGridResponse.OperatorCellValue opCell = ov == null ? null : new QcGridResponse.OperatorCellValue(
                        ov.valNumeric(),
                        ov.valBool(),
                        ov.valText(),
                        ov.valOptionCode(),
                        ov.valOptionLabel(),
                        ov.valFileId(),
                        ov.result(),
                        ValueToleranceEvaluator.deriveToleranceFlag(paramKind, ov.result()),
                        ov.submittedAt(),
                        ov.submittedBy());

                QcExecutionRepository.MeasurementValueRow mv = qcRowMap.get(param.parameterId());
                QcGridResponse.QcCellValue qcCell = mv == null ? null : new QcGridResponse.QcCellValue(
                        mv.status() != null ? mv.status().name() : null,
                        mv.valNumeric(),
                        mv.valBool(),
                        mv.valText(),
                        mv.valOptionCode(),
                        mv.valOptionLabel(),
                        mv.valFileId(),
                        mv.result(),
                        ValueToleranceEvaluator.deriveToleranceFlag(paramKind, mv.result()),
                        mv.updatedAt(),
                        mv.updatedBy());

                cells.add(new QcGridResponse.GridCell(param.parameterId(), opCell, qcCell));
            }
            QcExecutionRepository.QcVendorDcInfo dcInfo = op.vendorDcTrackerId() != null
                    ? dcInfoById.get(op.vendorDcTrackerId())
                    : null;
            QcExecutionRepository.QcAssignmentAndRemarkRow ar = assignRemarksByOpId.get(op.id());
            com.velan.production.vendor.api.VendorReturnQcBridgePort.VendorOpInfo vInfo =
                    d3VendorInfoByOpId.get(op.id());
            gridRows.add(new QcGridResponse.GridRow(
                    op.id(),
                    op.pieceId(),
                    op.serialNumber(),
                    op.status(),
                    op.qcStartedAt(),
                    op.qcStartedBy(),
                    op.version(),
                    List.copyOf(cells),
                    op.vendorDcTrackerId(),
                    vInfo != null && vInfo.dcNumber() != null ? vInfo.dcNumber() : (dcInfo != null ? dcInfo.dcNumber() : null),
                    vInfo != null && vInfo.vendorName() != null ? vInfo.vendorName() : (dcInfo != null ? dcInfo.vendorName() : null),
                    ar != null ? ar.qcAssignedTo() : null,
                    ar != null ? ar.qcAssignedToName() : null,
                    op.qcDecidedAt(),
                    op.qcDecidedBy(),
                    vInfo != null && vInfo.activeRemark() != null ? vInfo.activeRemark() : (ar != null ? ar.qcRemark() : null),
                    vInfo != null,
                    vInfo != null ? vInfo.verificationMode() : null,
                    vInfo != null ? vInfo.activeVerdictStatus() : null,
                    vInfo != null ? vInfo.activeVerdict() : null,
                    vInfo != null && vInfo.differsFromRm()));
        }

        return new QcGridResponse(
                stepCtx.scId(),
                stepCtx.scProductId(),
                stepCtx.snapshotStepId(),
                stepCtx.operationId(),
                stepCtx.sectionId(),
                stepCtx.operationKind(),
                parameters,
                List.copyOf(gridRows));
    }

    @Transactional
    public SaveQcGridResponse saveGrid(SaveQcGridRequest request, AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        if (request.scProductId() == null || request.snapshotStepId() == null) {
            throw new ValidationException("scProductId and snapshotStepId are required");
        }
        if (request.rows() == null || request.rows().isEmpty()) {
            throw new ValidationException("rows must not be empty");
        }
        if (request.rows().size() > MAX_OPEN_BATCH) {
            throw new ValidationException("At most " + MAX_OPEN_BATCH + " piece operations may be saved in one request");
        }

        Map<UUID, Long> expectedVersions = new LinkedHashMap<>();
        int totalCells = 0;
        for (SaveQcGridRequest.RowInput row : request.rows()) {
            if (row.pieceOperationId() == null) {
                throw new ValidationException("pieceOperationId is required");
            }
            if (row.version() == null) {
                throw new ValidationException("version is required for piece operation " + row.pieceOperationId());
            }
            if (expectedVersions.put(row.pieceOperationId(), row.version()) != null) {
                throw new ValidationException("Duplicate pieceOperationId in request: " + row.pieceOperationId());
            }
            if (row.cells() == null) {
                throw new ValidationException("cells must not be null");
            }
            totalCells += row.cells().size();
        }
        if (totalCells > MAX_GRID_CELLS) {
            throw new ValidationException("At most " + MAX_GRID_CELLS + " cells may be saved in one request");
        }

        SectionScope scope = resolveFailClosedScope(actor);
        QcExecutionRepository.QcStepContextRow stepCtx = lockAndValidateActiveStep(
                request.scProductId(), request.snapshotStepId(), scope);

        boolean isVendorKind = "VENDOR".equals(stepCtx.operationKind());
        boolean isQcKind = "QC".equals(stepCtx.operationKind());
        Set<String> allowedFromStatuses = isQcKind
                ? Set.of(STATUS_READY, STATUS_QC_IN_PROGRESS)
                : Set.of(STATUS_QC_PENDING, STATUS_QC_IN_PROGRESS);

        List<UUID> orderedOpIds = new ArrayList<>(expectedVersions.keySet());
        Map<UUID, QcExecutionRepository.QcPieceOperationRow> lockedById = isVendorKind
                ? validateGridPieceOperations(
                        repository.lockPieceOperationsForQcGrid(orderedOpIds),
                        orderedOpIds,
                        stepCtx,
                        actor,
                        expectedVersions)
                : validateDirectSubmitPieceOperations(
                        repository.lockPieceOperationsForQcGrid(orderedOpIds),
                        orderedOpIds,
                        stepCtx,
                        allowedFromStatuses,
                        expectedVersions);

        if ("IN_HOUSE".equals(stepCtx.operationKind())) {
            for (UUID id : orderedOpIds) {
                QcExecutionRepository.QcPieceOperationRow row = lockedById.get(id);
                if (row.operatorSubmitterIds().contains(actor.userId())) {
                    throw new BusinessRuleException(
                            "QC user cannot save draft inspection for " + label(row)
                                    + " because they submitted its operator values");
                }
            }
        }

        Map<UUID, QcExecutionRepository.QcStepParameterSpecRow> specsByParamId =
                loadStepParameterSpecsMap(request.snapshotStepId());
        Map<UUID, Map<String, String>> optionsByParamId = new HashMap<>();

        Instant now = Instant.now(clock);
        List<QcExecutionRepository.QcInspectionClaimUpsert> scheduledInserts = new ArrayList<>();
        List<QcExecutionRepository.QcInspectionDraftNoteUpdate> draftNoteUpdates = new ArrayList<>();
        List<QcExecutionRepository.QcDraftValueUpsert> upserts = new ArrayList<>(totalCells);
        Set<UUID> modifiedOpIds = new LinkedHashSet<>();
        List<SaveQcGridResponse.SavedRowResult> responseRows = new ArrayList<>(request.rows().size());

        for (SaveQcGridRequest.RowInput row : request.rows()) {
            QcExecutionRepository.QcPieceOperationRow locked = lockedById.get(row.pieceOperationId());
            UUID inspId = locked.activeQcInspectionId();
            boolean hasRemarkField = row.remark() != null;
            if (!isVendorKind && inspId == null && (!row.cells().isEmpty() || hasRemarkField)) {
                inspId = UUID.randomUUID();
                scheduledInserts.add(new QcExecutionRepository.QcInspectionClaimUpsert(
                        inspId,
                        locked.scId(),
                        locked.pieceId(),
                        locked.id(),
                        actor.userId(),
                        QcInspectionDecision.SCHEDULED,
                        null));
            }
            if (!isVendorKind && hasRemarkField) {
                draftNoteUpdates.add(new QcExecutionRepository.QcInspectionDraftNoteUpdate(
                        locked.id(), row.remark().trim()));
                modifiedOpIds.add(locked.id());
            }

            Set<UUID> seenParams = new LinkedHashSet<>();
            List<SaveQcGridResponse.SavedCellResult> savedCells = new ArrayList<>(row.cells().size());

            for (SaveQcGridRequest.CellInput cell : row.cells()) {
                if (cell.stepParameterId() == null) {
                    throw new ValidationException("stepParameterId is required");
                }
                if (!seenParams.add(cell.stepParameterId())) {
                    throw new ValidationException(
                            "Duplicate stepParameterId " + cell.stepParameterId()
                                    + " for piece operation " + row.pieceOperationId());
                }
                QcExecutionRepository.QcStepParameterSpecRow spec = specsByParamId.get(cell.stepParameterId());
                if (spec == null) {
                    throw new ValidationException(
                            "Step parameter does not belong to step: " + cell.stepParameterId());
                }

                ParsedCellValue parsed = parseAndValidateCellValue(spec, cell.value(), optionsByParamId);
                String result = evaluateResult(
                        spec, parsed.valNumeric(), parsed.valBool(), parsed.valText(), parsed.valOptionCode(), null);
                ToleranceFlag flag = deriveToleranceFlag(spec.kind(), result);

                upserts.add(new QcExecutionRepository.QcDraftValueUpsert(
                        UUID.randomUUID(),
                        locked.scId(),
                        inspId,
                        locked.pieceId(),
                        locked.id(),
                        locked.snapshotStepId(),
                        spec.stepParameterId(),
                        parsed.valNumeric(),
                        parsed.valBool(),
                        parsed.valText(),
                        parsed.valOptionCode(),
                        parsed.valOptionLabel(),
                        null,
                        null,
                        null,
                        null,
                        result));
                modifiedOpIds.add(locked.id());
                savedCells.add(new SaveQcGridResponse.SavedCellResult(spec.stepParameterId(), result, flag));
            }
            long nextVersion = modifiedOpIds.contains(locked.id()) ? locked.version() + 1 : locked.version();
            responseRows.add(new SaveQcGridResponse.SavedRowResult(
                    locked.id(), nextVersion, List.copyOf(savedCells)));
        }

        if (!scheduledInserts.isEmpty()) {
            repository.upsertScheduledQcInspections(scheduledInserts);
        }
        if (!upserts.isEmpty()) {
            repository.upsertDraftMeasurementValues(upserts, actor.userId(), now);
        }
        if (!draftNoteUpdates.isEmpty()) {
            repository.updateQcInspectionDraftNotes(draftNoteUpdates);
        }
        if (!modifiedOpIds.isEmpty()) {
            List<UUID> modifiedList = List.copyOf(modifiedOpIds);
            int bumped = isVendorKind
                    ? repository.bumpPieceOperationVersions(modifiedList)
                    : repository.bumpPieceOperationVersionsFromStatuses(modifiedList, allowedFromStatuses);
            if (bumped != modifiedList.size()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Concurrent modification while saving QC draft");
            }
            auditService.record(
                    new AuditEvent(
                            AuditAction.UPDATE,
                            "QC_VALUES_GRID",
                            stepCtx.snapshotStepId().toString(),
                            stepCtx.scId(),
                            null,
                            Map.of(
                                    "action", "BULK_DRAFT_SAVE",
                                    "scProductId", stepCtx.scProductId(),
                                    "snapshotStepId", stepCtx.snapshotStepId(),
                                    "pieceOperationCount", modifiedList.size(),
                                    "cellCount", upserts.size()),
                            null),
                    actor.userId(),
                    primaryRole(actor));
        }

        return new SaveQcGridResponse(
                request.scProductId(),
                request.snapshotStepId(),
                modifiedOpIds.size(),
                upserts.size(),
                List.copyOf(responseRows));
    }

    @Transactional
    public SaveQcGridResponse applyToAll(ApplyToAllQcRequest request, AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        if (request.scProductId() == null || request.snapshotStepId() == null) {
            throw new ValidationException("scProductId and snapshotStepId are required");
        }
        if (request.sourcePieceOperationId() == null) {
            throw new ValidationException("sourcePieceOperationId is required");
        }

        SectionScope scope = resolveFailClosedScope(actor);
        QcExecutionRepository.QcStepContextRow stepCtx = lockAndValidateActiveStep(
                request.scProductId(), request.snapshotStepId(), scope);

        Map<UUID, Long> targetVersions = new LinkedHashMap<>();
        boolean explicitTargets = request.targets() != null && !request.targets().isEmpty();
        if (explicitTargets) {
            if (request.targets().size() > MAX_OPEN_BATCH) {
                throw new ValidationException("At most " + MAX_OPEN_BATCH + " target piece operations allowed");
            }
            for (ApplyToAllQcRequest.TargetRowRef ref : request.targets()) {
                if (ref.pieceOperationId() == null || ref.version() == null) {
                    throw new ValidationException("Target pieceOperationId and version are required");
                }
                if (ref.pieceOperationId().equals(request.sourcePieceOperationId())) {
                    throw new ValidationException("targets must not include sourcePieceOperationId");
                }
                if (targetVersions.put(ref.pieceOperationId(), ref.version()) != null) {
                    throw new ValidationException("Duplicate target pieceOperationId: " + ref.pieceOperationId());
                }
            }
        } else {
            List<QcExecutionRepository.QcPieceOperationRow> allClaimed =
                    repository.findQcInProgressPieceOperations(
                            request.scProductId(), request.snapshotStepId(), actor.userId());
            for (QcExecutionRepository.QcPieceOperationRow op : allClaimed) {
                if (!op.id().equals(request.sourcePieceOperationId())) {
                    targetVersions.put(op.id(), op.version());
                }
            }
        }

        List<UUID> idsToLock = new ArrayList<>(1 + targetVersions.size());
        idsToLock.add(request.sourcePieceOperationId());
        idsToLock.addAll(targetVersions.keySet());

        Map<UUID, QcExecutionRepository.QcPieceOperationRow> lockedById = validateGridPieceOperations(
                repository.lockPieceOperationsForQcGrid(idsToLock),
                idsToLock,
                stepCtx,
                actor,
                targetVersions);

        if (targetVersions.isEmpty()) {
            return new SaveQcGridResponse(request.scProductId(), request.snapshotStepId(), 0, 0, List.of());
        }

        Map<UUID, QcExecutionRepository.QcStepParameterSpecRow> specsByParamId =
                loadStepParameterSpecsMap(request.snapshotStepId());

        List<QcExecutionRepository.MeasurementValueRow> existingValues =
                repository.findMeasurementValuesByPieceOperationIds(idsToLock);
        Map<UUID, Map<UUID, QcExecutionRepository.MeasurementValueRow>> valuesByOpAndParam = new HashMap<>();
        for (QcExecutionRepository.MeasurementValueRow v : existingValues) {
            valuesByOpAndParam
                    .computeIfAbsent(v.pieceOperationId(), k -> new HashMap<>())
                    .put(v.stepParameterId(), v);
        }

        Map<UUID, QcExecutionRepository.MeasurementValueRow> sourceValues =
                valuesByOpAndParam.getOrDefault(request.sourcePieceOperationId(), Map.of());

        List<QcExecutionRepository.MeasurementValueRow> copyableSourceRows = new ArrayList<>();
        for (QcExecutionRepository.QcStepParameterSpecRow spec : specsByParamId.values()) {
            if (!COPYABLE_DATA_TYPES.contains(spec.dataType())) {
                continue;
            }
            QcExecutionRepository.MeasurementValueRow src = sourceValues.get(spec.stepParameterId());
            if (src != null && hasAnyValue(src)) {
                copyableSourceRows.add(src);
            }
        }

        if (copyableSourceRows.isEmpty()) {
            return new SaveQcGridResponse(request.scProductId(), request.snapshotStepId(), 0, 0, List.of());
        }

        Instant now = Instant.now(clock);
        List<QcExecutionRepository.QcDraftValueUpsert> upserts = new ArrayList<>();
        Set<UUID> modifiedTargetIds = new LinkedHashSet<>();
        List<SaveQcGridResponse.SavedRowResult> responseRows = new ArrayList<>(targetVersions.size());

        for (UUID targetId : targetVersions.keySet()) {
            QcExecutionRepository.QcPieceOperationRow targetOp = lockedById.get(targetId);
            Map<UUID, QcExecutionRepository.MeasurementValueRow> targetExisting =
                    valuesByOpAndParam.getOrDefault(targetId, Map.of());
            List<SaveQcGridResponse.SavedCellResult> savedCells = new ArrayList<>();

            for (QcExecutionRepository.MeasurementValueRow src : copyableSourceRows) {
                QcExecutionRepository.MeasurementValueRow existing = targetExisting.get(src.stepParameterId());
                if (!request.overwrite() && existing != null && hasAnyValue(existing)) {
                    continue;
                }
                QcExecutionRepository.QcStepParameterSpecRow spec = specsByParamId.get(src.stepParameterId());
                String result = evaluateResult(
                        spec, src.valNumeric(), src.valBool(), src.valText(), src.valOptionCode(), null);
                ToleranceFlag flag = deriveToleranceFlag(spec.kind(), result);

                upserts.add(new QcExecutionRepository.QcDraftValueUpsert(
                        UUID.randomUUID(),
                        targetOp.scId(),
                        targetOp.activeQcInspectionId(),
                        targetOp.pieceId(),
                        targetOp.id(),
                        targetOp.snapshotStepId(),
                        spec.stepParameterId(),
                        src.valNumeric(),
                        src.valBool(),
                        src.valText(),
                        src.valOptionCode(),
                        src.valOptionLabel(),
                        null,
                        null,
                        null,
                        null,
                        result));
                modifiedTargetIds.add(targetId);
                savedCells.add(new SaveQcGridResponse.SavedCellResult(spec.stepParameterId(), result, flag));
            }

            long nextVersion = modifiedTargetIds.contains(targetId) ? targetOp.version() + 1 : targetOp.version();
            responseRows.add(new SaveQcGridResponse.SavedRowResult(
                    targetId, nextVersion, List.copyOf(savedCells)));
        }

        if (!upserts.isEmpty()) {
            List<UUID> modifiedList = List.copyOf(modifiedTargetIds);
            repository.upsertDraftMeasurementValues(upserts, actor.userId(), now);
            int bumped = repository.bumpPieceOperationVersions(modifiedList);
            if (bumped != modifiedList.size()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Concurrent modification while applying QC values to targets");
            }
            auditService.record(
                    new AuditEvent(
                            AuditAction.UPDATE,
                            "QC_VALUES_GRID",
                            stepCtx.snapshotStepId().toString(),
                            stepCtx.scId(),
                            null,
                            Map.of(
                                    "action", "APPLY_TO_ALL",
                                    "sourcePieceOperationId", request.sourcePieceOperationId(),
                                    "overwrite", request.overwrite(),
                                    "targetCount", modifiedList.size(),
                                    "cellCount", upserts.size()),
                            null),
                    actor.userId(),
                    primaryRole(actor));
        }

        return new SaveQcGridResponse(
                request.scProductId(),
                request.snapshotStepId(),
                modifiedTargetIds.size(),
                upserts.size(),
                List.copyOf(responseRows));
    }

    public QcValueFileUploadResponse uploadValueFile(
            UUID scProductId,
            UUID snapshotStepId,
            UUID pieceOperationId,
            UUID stepParameterId,
            long version,
            MultipartFile file,
            AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (scProductId == null || snapshotStepId == null || pieceOperationId == null || stepParameterId == null) {
            throw new ValidationException(
                    "scProductId, snapshotStepId, pieceOperationId, and stepParameterId are required");
        }
        if (file == null || file.isEmpty()) {
            throw new ValidationException("File must not be empty");
        }
        if (fileStorage == null || fileService == null || storageProperties == null || transactionTemplate == null) {
            throw new IllegalStateException("File upload dependencies are not configured");
        }

        BufferedValidatedFile validated = validateAndBufferImage(file, storageProperties.maxFileSizeBytes());
        String storageKey = null;
        boolean uploadedToStorage = false;
        try {
            SectionScope previewScope = resolveFailClosedScope(actor);
            QcExecutionRepository.QcStepContextRow stepPreview = repository
                    .findStepContext(scProductId, snapshotStepId)
                    .orElseThrow(() -> new NotFoundException(
                            "Step not found for scProductId=" + scProductId
                                    + " and snapshotStepId=" + snapshotStepId));
            enforceSectionAccess(previewScope, stepPreview);

            storageKey = StorageKeyBuilder.forQcValueFile(
                    stepPreview.scId(), pieceOperationId, validated.file().extension());
            putToStorage(storageKey, validated);
            uploadedToStorage = true;
            String finalStorageKey = storageKey;

            return transactionTemplate.execute(status -> {
                SectionScope scope = resolveFailClosedScope(actor);
                QcExecutionRepository.QcStepContextRow stepCtx = lockAndValidateActiveStep(
                        scProductId, snapshotStepId, scope);

                Map<UUID, QcExecutionRepository.QcPieceOperationRow> lockedById = validateGridPieceOperations(
                        repository.lockPieceOperationsForQcGrid(List.of(pieceOperationId)),
                        List.of(pieceOperationId),
                        stepCtx,
                        actor,
                        Map.of(pieceOperationId, version));
                QcExecutionRepository.QcPieceOperationRow locked = lockedById.get(pieceOperationId);

                Map<UUID, QcExecutionRepository.QcStepParameterSpecRow> specsByParamId =
                        loadStepParameterSpecsMap(snapshotStepId);
                QcExecutionRepository.QcStepParameterSpecRow spec = specsByParamId.get(stepParameterId);
                if (spec == null) {
                    throw new ValidationException("Step parameter does not belong to step: " + stepParameterId);
                }
                if (!"SIGNATURE".equals(spec.dataType()) && !"IMAGE".equals(spec.dataType())) {
                    throw new ValidationException(
                            "File upload is only allowed for SIGNATURE or IMAGE parameters (got " + spec.dataType() + ")");
                }

                UUID fileId = UUID.randomUUID();
                Instant now = Instant.now(clock);
                fileService.recordUploadedFile(
                        fileId,
                        stepCtx.scId(),
                        finalStorageKey,
                        validated.file().sanitizedFilename(),
                        validated.file().normalizedContentType(),
                        validated.file().sizeBytes(),
                        validated.file().sha256Hex(),
                        now);

                repository.upsertDraftMeasurementValues(
                        List.of(new QcExecutionRepository.QcDraftValueUpsert(
                                UUID.randomUUID(),
                                locked.scId(),
                                locked.activeQcInspectionId(),
                                locked.pieceId(),
                                locked.id(),
                                locked.snapshotStepId(),
                                spec.stepParameterId(),
                                null,
                                null,
                                null,
                                null,
                                null,
                                fileId,
                                null,
                                null,
                                null,
                                "NA")),
                        actor.userId(),
                        now);

                int bumped = repository.bumpPieceOperationVersions(List.of(pieceOperationId));
                if (bumped != 1) {
                    throw new ConflictException(
                            ErrorCode.ERR_CONFLICT,
                            "Concurrent modification while saving uploaded QC file");
                }

                auditService.record(
                        new AuditEvent(
                                AuditAction.UPDATE,
                                "QC_VALUES_GRID",
                                stepCtx.snapshotStepId().toString(),
                                stepCtx.scId(),
                                null,
                                Map.of(
                                        "action", "FILE_UPLOAD",
                                        "pieceOperationId", pieceOperationId,
                                        "stepParameterId", stepParameterId,
                                        "fileId", fileId,
                                        "dataType", spec.dataType()),
                                null),
                        actor.userId(),
                        primaryRole(actor));

                return new QcValueFileUploadResponse(
                        pieceOperationId,
                        stepParameterId,
                        fileId,
                        validated.file().sanitizedFilename(),
                        validated.file().normalizedContentType(),
                        validated.file().sizeBytes(),
                        "NA",
                        locked.version() + 1);
            });
        } catch (RuntimeException ex) {
            if (uploadedToStorage && storageKey != null) {
                compensatingDelete(storageKey);
            }
            throw ex;
        } finally {
            deleteTempQuietly(validated.tempFile());
        }
    }

    @Transactional(readOnly = true)
    public ReviewQcPieceOperationsResponse review(
            ReviewQcPieceOperationsRequest request,
            AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        if (request.scProductId() == null || request.snapshotStepId() == null) {
            throw new ValidationException("scProductId and snapshotStepId are required");
        }
        if (request.pieceOperationIds() == null || request.pieceOperationIds().isEmpty()) {
            throw new ValidationException("pieceOperationIds must not be empty");
        }
        List<UUID> requestedIds = new ArrayList<>(new LinkedHashSet<>(request.pieceOperationIds()));
        if (requestedIds.size() > MAX_OPEN_BATCH) {
            throw new ValidationException(
                    "At most " + MAX_OPEN_BATCH + " piece operations may be reviewed in one request");
        }

        SectionScope scope = resolveFailClosedScope(actor);
        QcExecutionRepository.QcStepContextRow stepCtx = repository
                .findStepContext(request.scProductId(), request.snapshotStepId())
                .orElseThrow(() -> new NotFoundException(
                        "Step not found for scProductId=" + request.scProductId()
                                + " and snapshotStepId=" + request.snapshotStepId()));
        enforceSectionAccess(scope, stepCtx);
        QcExecutionSupport.requireSupportedActiveStep(stepCtx);

        Map<UUID, QcExecutionRepository.QcPieceOperationRow> rowById = validateGridPieceOperations(
                repository.findPieceOperationsForQcGrid(requestedIds),
                requestedIds,
                stepCtx,
                actor,
                Map.of());

        Map<UUID, QcExecutionRepository.QcStepParameterSpecRow> specsByParamId =
                loadStepParameterSpecsMap(request.snapshotStepId());
        Map<UUID, Map<UUID, QcExecutionRepository.MeasurementValueRow>> valuesByOpAndParam =
                loadMeasurementValuesMap(requestedIds);

        List<ReviewQcPieceOperationsResponse.CompletePieceItem> complete = new ArrayList<>();
        List<ReviewQcPieceOperationsResponse.IncompletePieceItem> incomplete = new ArrayList<>();
        List<ReviewQcPieceOperationsResponse.FlaggedCellItem> flaggedCells = new ArrayList<>();
        int staticMismatchCount = 0;
        int outOfToleranceCount = 0;

        for (UUID id : requestedIds) {
            QcExecutionRepository.QcPieceOperationRow op = rowById.get(id);
            Map<UUID, QcExecutionRepository.MeasurementValueRow> rowValues =
                    valuesByOpAndParam.getOrDefault(id, Map.of());
            List<ReviewQcPieceOperationsResponse.MissingParameterItem> missing =
                    findMissingRequiredParameters(specsByParamId, rowValues);

            boolean hasDynamicFail = false;
            for (QcExecutionRepository.QcStepParameterSpecRow spec : specsByParamId.values()) {
                QcExecutionRepository.MeasurementValueRow v = rowValues.get(spec.stepParameterId());
                if (v == null || !hasAnyValue(v)) {
                    continue;
                }
                String result = evaluateResult(
                        spec, v.valNumeric(), v.valBool(), v.valText(), v.valOptionCode(), v.valFileId());
                ToleranceFlag flag = deriveToleranceFlag(spec.kind(), result);
                if (flag != null) {
                    if (flag == ToleranceFlag.STATIC_MISMATCH) {
                        staticMismatchCount++;
                    } else if (flag == ToleranceFlag.OUT_OF_TOLERANCE) {
                        outOfToleranceCount++;
                    }
                    flaggedCells.add(new ReviewQcPieceOperationsResponse.FlaggedCellItem(
                            op.id(), spec.stepParameterId(), spec.code(), spec.name(), result, flag));
                }
                if ("DYNAMIC".equals(spec.kind()) && "NUMERIC".equals(spec.dataType()) && "FAIL".equals(result)) {
                    hasDynamicFail = true;
                }
            }

            if (!missing.isEmpty()) {
                incomplete.add(new ReviewQcPieceOperationsResponse.IncompletePieceItem(
                        op.id(), op.pieceId(), op.serialNumber(), op.version(), "INCOMPLETE", missing));
            } else {
                complete.add(new ReviewQcPieceOperationsResponse.CompletePieceItem(
                        op.id(), op.pieceId(), op.serialNumber(), op.version(),
                        hasDynamicFail ? STATUS_FAILED : STATUS_PASSED));
            }
        }

        return new ReviewQcPieceOperationsResponse(
                request.scProductId(),
                request.snapshotStepId(),
                List.copyOf(complete),
                List.copyOf(incomplete),
                staticMismatchCount,
                outOfToleranceCount,
                List.copyOf(flaggedCells));
    }

    @Transactional(readOnly = true)
    public List<QcExecutionRepository.EligibleQcUserRow> listEligibleQcUsers(UUID sectionId) {
        if (sectionId == null) {
            throw new ValidationException("sectionId is required");
        }
        return repository.findEligibleQcUsersForSection(sectionId);
    }

    @Transactional
    public Map<String, Object> assign(AssignQcPieceOperationsRequest request, AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        if (request.scProductId() == null || request.snapshotStepId() == null) {
            throw new ValidationException("scProductId and snapshotStepId are required");
        }
        QcExecutionRepository.QcStepContextRow stepCtx = repository
                .lockStepContext(request.scProductId(), request.snapshotStepId())
                .orElseThrow(() -> new NotFoundException(
                        "Step not found for scProductId=" + request.scProductId()
                                + " and snapshotStepId=" + request.snapshotStepId()));
        QcExecutionSupport.requireSupportedActiveStep(stepCtx);
        if ("VENDOR".equals(stepCtx.operationKind())) {
            throw new BusinessRuleException("Vendor QC operations cannot be assigned via in-house QC assignment");
        }
        if (request.assigneeUserId() != null
                && !repository.isEligibleQcUserForSection(request.assigneeUserId(), stepCtx.sectionId())) {
            throw new BusinessRuleException(
                    "Assignee must be an active QC user belonging to section " + stepCtx.sectionId());
        }

        Set<String> allowedStatuses = "QC".equals(stepCtx.operationKind())
                ? Set.of(STATUS_READY, STATUS_QC_IN_PROGRESS)
                : Set.of(STATUS_QC_PENDING, STATUS_QC_IN_PROGRESS);
        List<UUID> targetIds = (request.pieceOperationIds() == null || request.pieceOperationIds().isEmpty())
                ? repository.findAssignableQcPieceOperationIds(
                        request.scProductId(), request.snapshotStepId(), allowedStatuses)
                : new ArrayList<>(new LinkedHashSet<>(request.pieceOperationIds()));

        int updated = 0;
        if (!targetIds.isEmpty()) {
            Instant now = Instant.now(clock);
            updated = repository.assignQcPieceOperations(
                    targetIds, allowedStatuses, request.assigneeUserId(), actor.userId(), now);
            auditService.record(
                    new AuditEvent(
                            AuditAction.UPDATE,
                            "QC_PIECE_OPERATION_ASSIGN",
                            stepCtx.snapshotStepId().toString(),
                            stepCtx.scId(),
                            null,
                            Map.of(
                                    "scProductId", stepCtx.scProductId(),
                                    "snapshotStepId", stepCtx.snapshotStepId(),
                                    "assigneeUserId", request.assigneeUserId() != null
                                            ? request.assigneeUserId().toString() : "CLEARED",
                                    "assignedCount", updated),
                            null),
                    actor.userId(),
                    primaryRole(actor));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scProductId", request.scProductId());
        result.put("snapshotStepId", request.snapshotStepId());
        result.put("assigneeUserId", request.assigneeUserId());
        result.put("assignedCount", updated);
        return result;
    }

    @Transactional
    public SubmitQcPieceOperationsResponse submit(
            SubmitQcPieceOperationsRequest request,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        String trimmedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (trimmedKey.isEmpty()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
        if (request.scProductId() == null || request.snapshotStepId() == null) {
            throw new ValidationException("scProductId and snapshotStepId are required");
        }
        if (request.pieceOperations() == null || request.pieceOperations().isEmpty()) {
            throw new ValidationException("pieceOperations must not be empty");
        }
        if (request.pieceOperations().size() > MAX_OPEN_BATCH) {
            throw new ValidationException(
                    "At most " + MAX_OPEN_BATCH + " piece operations may be submitted in one request");
        }

        Map<UUID, Long> expectedVersions = new LinkedHashMap<>();
        Map<UUID, SubmitQcPieceOperationsRequest.SubmitRowRef> refByOpId = new LinkedHashMap<>();
        for (SubmitQcPieceOperationsRequest.SubmitRowRef ref : request.pieceOperations()) {
            if (ref.pieceOperationId() == null || ref.version() == null) {
                throw new ValidationException("pieceOperationId and version are required");
            }
            if (expectedVersions.put(ref.pieceOperationId(), ref.version()) != null) {
                throw new ValidationException("Duplicate pieceOperationId in request: " + ref.pieceOperationId());
            }
            refByOpId.put(ref.pieceOperationId(), ref);
        }
        List<UUID> orderedOpIds = new ArrayList<>(expectedVersions.keySet());

        String scopedKey = sha256Hex(actor.userId() + ":QC_PIECE_OP_SUBMIT:" + trimmedKey);
        StringBuilder hashInput = new StringBuilder(request.scProductId().toString())
                .append(':').append(request.snapshotStepId());
        for (SubmitQcPieceOperationsRequest.SubmitRowRef ref : request.pieceOperations()) {
            hashInput.append(':').append(ref.pieceOperationId()).append('@').append(ref.version());
        }
        String requestHash = sha256Hex(hashInput.toString());

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserializeSubmit(replay.get());
            }
        }

        SectionScope scope = resolveFailClosedScope(actor);
        QcExecutionRepository.QcStepContextRow stepCtx = lockAndValidateActiveStep(
                request.scProductId(), request.snapshotStepId(), scope);

        // Canonical lock order: sc_products -> sc_headers (above) -> daily_priority_entries -> pieces -> piece_operations
        repository.lockDailyPriorityEntries(request.scProductId(), request.snapshotStepId());

        boolean isVendorKind = "VENDOR".equals(stepCtx.operationKind());
        boolean isQcKind = "QC".equals(stepCtx.operationKind());
        boolean isInHouseKind = "IN_HOUSE".equals(stepCtx.operationKind());
        boolean d3VendorQcEnabled = vendorReturnQcBridgePort != null && vendorReturnQcBridgePort.isReturnQcEnabled();
        boolean v2VendorQcEnabled = vendorReturnQcBridgePort != null && vendorReturnQcBridgePort.isV2Enabled();
        boolean anyVendorQcBridge = d3VendorQcEnabled || v2VendorQcEnabled;
        Map<UUID, com.velan.production.vendor.api.VendorReturnQcBridgePort.VendorOpInfo> d3VendorInfoByOpId =
                anyVendorQcBridge
                        ? vendorReturnQcBridgePort.lookupVendorOpInfo(orderedOpIds)
                        : Map.of();
        boolean useD3DirectVendor = anyVendorQcBridge
                && d3VendorInfoByOpId.values().stream().anyMatch(v -> "DUAL".equals(v.verificationMode())
                        || (v2VendorQcEnabled && ("PRODUCTION".equals(v.verificationMode()) || "BOTH".equals(v.verificationMode()))));
        for (UUID id : orderedOpIds) {
            var vInfo = d3VendorInfoByOpId.get(id);
            if (vInfo != null && ("SINGLE".equals(vInfo.verificationMode())
                    || (v2VendorQcEnabled && "RM".equals(vInfo.verificationMode())))) {
                throw new ValidationException(
                        "QC for Single / RM verification vendor requests is performed in RM only.");
            }
        }
        Set<String> allowedFromStatuses = isQcKind
                ? (useD3DirectVendor
                        ? Set.of(STATUS_READY, STATUS_QC_PENDING, STATUS_QC_IN_PROGRESS)
                        : Set.of(STATUS_READY, STATUS_QC_IN_PROGRESS))
                : Set.of(STATUS_QC_PENDING, STATUS_QC_IN_PROGRESS);

        Map<UUID, QcExecutionRepository.QcPieceOperationRow> lockedById = (isVendorKind && !useD3DirectVendor)
                ? validateGridPieceOperations(
                        repository.lockPieceOperationsForQcGrid(orderedOpIds),
                        orderedOpIds,
                        stepCtx,
                        actor,
                        expectedVersions)
                : validateDirectSubmitPieceOperations(
                        repository.lockPieceOperationsForQcGrid(orderedOpIds),
                        orderedOpIds,
                        stepCtx,
                        allowedFromStatuses,
                        expectedVersions);

        if (isInHouseKind) {
            for (UUID id : orderedOpIds) {
                if (d3VendorInfoByOpId.containsKey(id)) {
                    // D3 vendor-routed ops skip "own work" check
                    continue;
                }
                QcExecutionRepository.QcPieceOperationRow row = lockedById.get(id);
                if (row.operatorSubmitterIds().contains(actor.userId())) {
                    throw new BusinessRuleException(
                            "QC user cannot submit inspection for " + label(row)
                                    + " because they submitted its operator values");
                }
            }
        }
        for (UUID id : orderedOpIds) {
            var vInfo = d3VendorInfoByOpId.get(id);
            if (vInfo != null && vInfo.activeVerdictStatus() != null) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Vendor QC verdict already submitted for " + label(lockedById.get(id))
                                + " (" + vInfo.activeVerdictStatus() + ")");
            }
        }

        Map<UUID, QcExecutionRepository.QcStepParameterSpecRow> specsByParamId =
                loadStepParameterSpecsMap(request.snapshotStepId());
        Map<UUID, Map<UUID, QcExecutionRepository.MeasurementValueRow>> valuesByOpAndParam =
                loadMeasurementValuesMap(orderedOpIds);

        List<UUID> completeIds = new ArrayList<>();
        List<UUID> dualSubmittedIds = new ArrayList<>();
        Map<UUID, List<com.velan.production.vendor.api.VendorReturnQcBridgePort.V2PieceVerdictSubmission>> v2SubmissionsByMarkId = new LinkedHashMap<>();
        Map<UUID, com.velan.production.vendor.api.VendorReturnQcBridgePort.VendorOpInfo> v2MarkInfoByMarkId = new LinkedHashMap<>();
        List<UUID> passedIds = new ArrayList<>();
        List<UUID> failedIds = new ArrayList<>();
        List<ReviewQcPieceOperationsResponse.IncompletePieceItem> incomplete = new ArrayList<>();
        List<QcExecutionRepository.QcDraftValueUpsert> inlineDraftUpserts = new ArrayList<>();
        List<QcExecutionRepository.QcSubmittedValueUpdate> valueUpdates = new ArrayList<>();
        List<QcExecutionRepository.QcPieceOperationDecisionUpdate> opDecisionUpdates = new ArrayList<>();
        List<QcExecutionRepository.QcInspectionDecisionUpdate> inspDecisionUpdates = new ArrayList<>();
        List<QcExecutionRepository.QcInspectionClaimUpsert> missingInspectionClaims = new ArrayList<>();
        List<QcExecutionRepository.QcInspectionDraftNoteUpdate> dualDraftNotes = new ArrayList<>();
        Map<UUID, String> verdictByOpId = new LinkedHashMap<>();
        Map<UUID, String> remarkByOpId = new LinkedHashMap<>();
        Map<UUID, String> failReasonsByOpId = new LinkedHashMap<>();
        Map<UUID, Map<String, String>> optionsByParamId = new HashMap<>();
        boolean hasBlankDrafts = false;
        Instant now = Instant.now(clock);

        boolean hasDynamicToleranceParams = specsByParamId.values().stream()
                .anyMatch(s -> "DYNAMIC".equals(s.kind()) && "NUMERIC".equals(s.dataType()));

        if (!isVendorKind || useD3DirectVendor) {
            // Backend derives verdict when tolerance fields exist; no-tolerance vendor ops accept explicit PASS/FAIL (FAIL requires description).
            boolean singlePieceRequest = orderedOpIds.size() == 1;
            for (UUID id : orderedOpIds) {
                QcExecutionRepository.QcPieceOperationRow op = lockedById.get(id);
                SubmitQcPieceOperationsRequest.SubmitRowRef ref = refByOpId.get(id);
                String trimmedRemark = ref.remark() == null ? "" : ref.remark().trim();
                var vInfo = d3VendorInfoByOpId.get(id);
                boolean isD3VendorOp = vInfo != null;
                boolean isDualMode = isD3VendorOp && "DUAL".equals(vInfo.verificationMode());

                Map<UUID, QcExecutionRepository.MeasurementValueRow> rowValues =
                        new HashMap<>(valuesByOpAndParam.getOrDefault(id, Map.of()));
                UUID inspId = op.activeQcInspectionId();

                // Parse inline cells if provided
                List<QcExecutionRepository.QcDraftValueUpsert> pendingInline = new ArrayList<>();
                if (ref.cells() != null && !ref.cells().isEmpty()) {
                    Set<UUID> seenParams = new LinkedHashSet<>();
                    for (SubmitQcPieceOperationsRequest.CellInput cell : ref.cells()) {
                        if (cell == null || cell.stepParameterId() == null) {
                            throw new ValidationException("stepParameterId is required");
                        }
                        if (!seenParams.add(cell.stepParameterId())) {
                            throw new ValidationException("Duplicate stepParameterId: " + cell.stepParameterId());
                        }
                        QcExecutionRepository.QcStepParameterSpecRow spec = specsByParamId.get(cell.stepParameterId());
                        if (spec == null) {
                            throw new ValidationException("Step parameter does not belong to step: " + cell.stepParameterId());
                        }
                        ParsedCellValue parsed = parseAndValidateCellValue(spec, cell.value(), optionsByParamId);
                        boolean isEmpty = parsed.valNumeric() == null && parsed.valBool() == null
                                && parsed.valText() == null && parsed.valOptionCode() == null;
                        if (isEmpty) {
                            rowValues.remove(spec.stepParameterId());
                            continue;
                        }
                        String res = evaluateResult(
                                spec, parsed.valNumeric(), parsed.valBool(), parsed.valText(), parsed.valOptionCode(), null);
                        QcExecutionRepository.MeasurementValueRow merged = new QcExecutionRepository.MeasurementValueRow(
                                UUID.randomUUID(),
                                inspId,
                                op.id(),
                                spec.stepParameterId(),
                                com.velan.production.quality.internal.domain.QcValueStatus.DRAFT,
                                parsed.valNumeric(),
                                parsed.valBool(),
                                parsed.valText(),
                                parsed.valOptionCode(),
                                parsed.valOptionLabel(),
                                null,
                                res,
                                now,
                                actor.userId(),
                                null,
                                null);
                        rowValues.put(spec.stepParameterId(), merged);
                        pendingInline.add(new QcExecutionRepository.QcDraftValueUpsert(
                                merged.id(),
                                op.scId(),
                                inspId,
                                op.pieceId(),
                                op.id(),
                                op.snapshotStepId(),
                                spec.stepParameterId(),
                                parsed.valNumeric(),
                                parsed.valBool(),
                                parsed.valText(),
                                parsed.valOptionCode(),
                                parsed.valOptionLabel(),
                                null,
                                null,
                                null,
                                null,
                                res));
                    }
                }

                // Require every DYNAMIC numeric tolerance field; backend alone derives verdict.
                List<ReviewQcPieceOperationsResponse.MissingParameterItem> missingDynamic = new ArrayList<>();
                boolean hasDynamicOutOfRange = false;
                for (QcExecutionRepository.QcStepParameterSpecRow spec : specsByParamId.values()) {
                    if (!"DYNAMIC".equals(spec.kind()) || !"NUMERIC".equals(spec.dataType())) {
                        continue;
                    }
                    QcExecutionRepository.MeasurementValueRow v = rowValues.get(spec.stepParameterId());
                    if (v == null || v.valNumeric() == null) {
                        missingDynamic.add(new ReviewQcPieceOperationsResponse.MissingParameterItem(
                                spec.stepParameterId(), spec.code(), spec.name(), spec.dataType()));
                        continue;
                    }
                    String res = evaluateResult(spec, v.valNumeric(), null, null, null, null);
                    if ("FAIL".equals(res)) {
                        hasDynamicOutOfRange = true;
                    }
                }
                if (!missingDynamic.isEmpty()) {
                    String names = missingDynamic.stream()
                            .map(m -> m.name() != null && !m.name().isBlank() ? m.name() : m.code())
                            .collect(Collectors.joining(", "));
                    String reason = "Blank tolerance field(s): " + names;
                    if (singlePieceRequest) {
                        throw new ValidationException(reason + " for " + label(op));
                    }
                    incomplete.add(new ReviewQcPieceOperationsResponse.IncompletePieceItem(
                            op.id(), op.pieceId(), op.serialNumber(), op.version(),
                            "INCOMPLETE", List.copyOf(missingDynamic), reason));
                    continue;
                }

                String verdict;
                if (isD3VendorOp && !hasDynamicToleranceParams) {
                    // No tolerance fields on vendor op: explicit PASS or FAIL (mandatory description on FAIL)
                    String rawVerdict = ref.verdict() == null ? "" : ref.verdict().trim().toUpperCase(Locale.ROOT);
                    if (!"PASS".equals(rawVerdict) && !"PASSED".equals(rawVerdict)
                            && !"FAIL".equals(rawVerdict) && !"FAILED".equals(rawVerdict)) {
                        String reason = "Select Pass or Fail for vendor QC";
                        if (singlePieceRequest) {
                            throw new ValidationException(reason + " for " + label(op));
                        }
                        incomplete.add(new ReviewQcPieceOperationsResponse.IncompletePieceItem(
                                op.id(), op.pieceId(), op.serialNumber(), op.version(),
                                "VERDICT_REQUIRED", List.of(), reason));
                        continue;
                    }
                    boolean isFail = "FAIL".equals(rawVerdict) || "FAILED".equals(rawVerdict);
                    if (isFail && trimmedRemark.isEmpty()) {
                        String reason = "Fail description is required";
                        if (singlePieceRequest) {
                            throw new ValidationException(reason + " for " + label(op));
                        }
                        incomplete.add(new ReviewQcPieceOperationsResponse.IncompletePieceItem(
                                op.id(), op.pieceId(), op.serialNumber(), op.version(),
                                "FAIL_REASON_REQUIRED", List.of(), reason));
                        continue;
                    }
                    verdict = isFail ? STATUS_FAILED : STATUS_PASSED;
                } else {
                    if (isD3VendorOp && ref.verdict() != null && !ref.verdict().isBlank()) {
                        throw new ValidationException("Explicit verdict is not allowed when tolerance fields exist");
                    }
                    // Any value outside Min/Max -> FAIL with mandatory description.
                    if (hasDynamicOutOfRange) {
                        if (trimmedRemark.isEmpty()) {
                            String reason = "Fail description is required (value outside Min/Max)";
                            if (singlePieceRequest) {
                                throw new ValidationException(reason + " for " + label(op));
                            }
                            incomplete.add(new ReviewQcPieceOperationsResponse.IncompletePieceItem(
                                    op.id(), op.pieceId(), op.serialNumber(), op.version(),
                                    "FAIL_REASON_REQUIRED", List.of(), reason));
                            continue;
                        }
                        verdict = STATUS_FAILED;
                    } else {
                        // All values within Min/Max (or no tolerance fields) -> PASS, no description needed.
                        verdict = STATUS_PASSED;
                    }
                }

                // Ensure qc_inspections row exists (idempotent when already SCHEDULED or CLAIMED_IN_PROGRESS)
                if (inspId == null) {
                    inspId = UUID.randomUUID();
                    missingInspectionClaims.add(new QcExecutionRepository.QcInspectionClaimUpsert(
                            inspId,
                            op.scId(),
                            op.pieceId(),
                            op.id(),
                            actor.userId(),
                            QcInspectionDecision.CLAIMED_IN_PROGRESS,
                            now));
                }
                for (QcExecutionRepository.QcDraftValueUpsert d : pendingInline) {
                    inlineDraftUpserts.add(new QcExecutionRepository.QcDraftValueUpsert(
                            d.id(), d.scId(), inspId, d.pieceId(), d.pieceOperationId(),
                            d.snapshotStepId(), d.stepParameterId(), d.valNumeric(), d.valBool(),
                            d.valText(), d.valOptionCode(), d.valOptionLabel(), d.valFileId(),
                            d.judgedMin(), d.judgedMax(), d.judgedTarget(), d.result()));
                }

                verdictByOpId.put(id, verdict);
                if (!trimmedRemark.isEmpty()) {
                    remarkByOpId.put(id, trimmedRemark);
                }

                if (isDualMode) {
                    // DUAL mode: hold piece in QC_IN_PROGRESS until RM verdict matches (or Admin resolves mismatch)
                    dualSubmittedIds.add(id);
                    if (!trimmedRemark.isEmpty()) {
                        dualDraftNotes.add(new QcExecutionRepository.QcInspectionDraftNoteUpdate(op.id(), trimmedRemark));
                    }
                    vendorReturnQcBridgePort.recordDualSubmission(
                            vInfo.vendorMarkId(),
                            vInfo.requestId(),
                            op.scId(),
                            op.id(),
                            op.pieceId(),
                            STATUS_FAILED.equals(verdict) ? "FAIL" : "PASS",
                            trimmedRemark.isEmpty() ? null : trimmedRemark,
                            actor.userId(),
                            now);
                    continue;
                }

                completeIds.add(id);
                if (isD3VendorOp) {
                    boolean isV2ProdOrBoth = v2VendorQcEnabled
                            && ("PRODUCTION".equals(vInfo.verificationMode()) || "BOTH".equals(vInfo.verificationMode()));
                    if (isV2ProdOrBoth) {
                        v2MarkInfoByMarkId.putIfAbsent(vInfo.vendorMarkId(), vInfo);
                        v2SubmissionsByMarkId
                                .computeIfAbsent(vInfo.vendorMarkId(), k -> new ArrayList<>())
                                .add(new com.velan.production.vendor.api.VendorReturnQcBridgePort.V2PieceVerdictSubmission(
                                        op.id(),
                                        op.pieceId(),
                                        STATUS_FAILED.equals(verdict) ? "FAIL" : "PASS",
                                        trimmedRemark.isEmpty() ? null : trimmedRemark));
                    } else {
                        // Legacy SINGLE mode: record APPLIED verdict (unchanged)
                        vendorReturnQcBridgePort.recordSingleSubmission(
                                vInfo.vendorMarkId(),
                                vInfo.requestId(),
                                op.scId(),
                                op.id(),
                                op.pieceId(),
                                STATUS_FAILED.equals(verdict) ? "FAIL" : "PASS",
                                trimmedRemark.isEmpty() ? null : trimmedRemark,
                                actor.userId(),
                                now);
                    }
                }
                for (QcExecutionRepository.QcStepParameterSpecRow spec : specsByParamId.values()) {
                    QcExecutionRepository.MeasurementValueRow v = rowValues.get(spec.stepParameterId());
                    if (v == null) {
                        continue;
                    }
                    if (!hasAnyValue(v)) {
                        hasBlankDrafts = true;
                        continue;
                    }
                    BigDecimal judgedMin = null;
                    BigDecimal judgedMax = null;
                    BigDecimal judgedTarget = null;
                    if ("NUMERIC".equals(spec.dataType())) {
                        if ("STATIC".equals(spec.kind())) {
                            judgedTarget = spec.expectedNumeric();
                        } else if ("DYNAMIC".equals(spec.kind())) {
                            judgedMin = spec.minValue();
                            judgedMax = spec.maxValue();
                            judgedTarget = spec.targetValue();
                        }
                        if (judgedTarget == null) {
                            throw new BusinessRuleException(
                                    "Tolerance target is missing for numeric parameter " + spec.code());
                        }
                    }
                    String result = evaluateResult(
                            spec, v.valNumeric(), v.valBool(), v.valText(), v.valOptionCode(), v.valFileId());
                    valueUpdates.add(new QcExecutionRepository.QcSubmittedValueUpdate(
                            op.id(),
                            spec.stepParameterId(),
                            judgedMin,
                            judgedMax,
                            judgedTarget,
                            result));
                }

                verdictByOpId.put(id, verdict);
                if (!trimmedRemark.isEmpty()) {
                    remarkByOpId.put(id, trimmedRemark);
                }
                if (STATUS_FAILED.equals(verdict)) {
                    failedIds.add(id);
                    failReasonsByOpId.put(id, trimmedRemark);
                } else {
                    passedIds.add(id);
                }
                opDecisionUpdates.add(new QcExecutionRepository.QcPieceOperationDecisionUpdate(op.id(), verdict));
                inspDecisionUpdates.add(new QcExecutionRepository.QcInspectionDecisionUpdate(
                        op.id(),
                        STATUS_FAILED.equals(verdict) ? QcInspectionDecision.FAILED : QcInspectionDecision.PASSED,
                        trimmedRemark.isEmpty() ? null : trimmedRemark));
            }
        } else {
            // Existing VENDOR path (out of scope — unchanged)
            for (UUID id : orderedOpIds) {
                QcExecutionRepository.QcPieceOperationRow op = lockedById.get(id);
                Map<UUID, QcExecutionRepository.MeasurementValueRow> rowValues =
                        valuesByOpAndParam.getOrDefault(id, Map.of());
                List<ReviewQcPieceOperationsResponse.MissingParameterItem> missing =
                        findMissingRequiredParameters(specsByParamId, rowValues);

                if (!missing.isEmpty()) {
                    incomplete.add(new ReviewQcPieceOperationsResponse.IncompletePieceItem(
                            op.id(), op.pieceId(), op.serialNumber(), op.version(), "INCOMPLETE", missing));
                    continue;
                }

                completeIds.add(id);
                boolean hasDynamicFail = false;

                for (QcExecutionRepository.QcStepParameterSpecRow spec : specsByParamId.values()) {
                    QcExecutionRepository.MeasurementValueRow v = rowValues.get(spec.stepParameterId());
                    if (v == null) {
                        continue;
                    }
                    if (!hasAnyValue(v)) {
                        hasBlankDrafts = true;
                        continue;
                    }

                    BigDecimal judgedMin = null;
                    BigDecimal judgedMax = null;
                    BigDecimal judgedTarget = null;
                    if ("NUMERIC".equals(spec.dataType())) {
                        if ("STATIC".equals(spec.kind())) {
                            judgedTarget = spec.expectedNumeric();
                        } else if ("DYNAMIC".equals(spec.kind())) {
                            judgedMin = spec.minValue();
                            judgedMax = spec.maxValue();
                            judgedTarget = spec.targetValue();
                        }
                        if (judgedTarget == null) {
                            throw new BusinessRuleException(
                                    "Tolerance target is missing for numeric parameter " + spec.code());
                        }
                    }

                    String result = evaluateResult(
                            spec, v.valNumeric(), v.valBool(), v.valText(), v.valOptionCode(), v.valFileId());
                    valueUpdates.add(new QcExecutionRepository.QcSubmittedValueUpdate(
                            op.id(),
                            spec.stepParameterId(),
                            judgedMin,
                            judgedMax,
                            judgedTarget,
                            result));

                    if ("DYNAMIC".equals(spec.kind()) && "NUMERIC".equals(spec.dataType()) && "FAIL".equals(result)) {
                        hasDynamicFail = true;
                    }
                }

                String verdict = hasDynamicFail ? STATUS_FAILED : STATUS_PASSED;
                verdictByOpId.put(id, verdict);
                if (hasDynamicFail) {
                    failedIds.add(id);
                } else {
                    passedIds.add(id);
                }
                opDecisionUpdates.add(new QcExecutionRepository.QcPieceOperationDecisionUpdate(op.id(), verdict));
                inspDecisionUpdates.add(new QcExecutionRepository.QcInspectionDecisionUpdate(
                        op.id(),
                        hasDynamicFail ? QcInspectionDecision.FAILED : QcInspectionDecision.PASSED,
                        null));
            }
        }

        List<SubmitQcPieceOperationsResponse.SubmittedPieceItem> submittedItems = new ArrayList<>(completeIds.size() + dualSubmittedIds.size());
        if (!dualSubmittedIds.isEmpty()) {
            if (!missingInspectionClaims.isEmpty()) {
                repository.upsertClaimedQcInspections(missingInspectionClaims);
            }
            if (!inlineDraftUpserts.isEmpty()) {
                repository.upsertDraftMeasurementValues(inlineDraftUpserts, actor.userId(), now);
            }
            if (!dualDraftNotes.isEmpty()) {
                repository.updateQcInspectionDraftNotes(dualDraftNotes);
            }
            repository.markPieceOperationsQcInProgressFromStatuses(dualSubmittedIds, allowedFromStatuses, actor.userId(), now);
            for (UUID id : dualSubmittedIds) {
                QcExecutionRepository.QcPieceOperationRow op = lockedById.get(id);
                submittedItems.add(new SubmitQcPieceOperationsResponse.SubmittedPieceItem(
                        op.id(),
                        op.pieceId(),
                        op.serialNumber(),
                        "WAITING_RM",
                        op.pieceStatus(),
                        null,
                        op.version() + 1,
                        null,
                        actor.userId()));
            }
        }
        if (!completeIds.isEmpty()) {
            if (!missingInspectionClaims.isEmpty()) {
                repository.upsertClaimedQcInspections(missingInspectionClaims);
            }
            if (!inlineDraftUpserts.isEmpty()) {
                repository.upsertDraftMeasurementValues(inlineDraftUpserts, actor.userId(), now);
            }
            if (!v2SubmissionsByMarkId.isEmpty() && vendorReturnQcBridgePort != null) {
                for (Map.Entry<UUID, List<com.velan.production.vendor.api.VendorReturnQcBridgePort.V2PieceVerdictSubmission>> entry
                        : v2SubmissionsByMarkId.entrySet()) {
                    var info = v2MarkInfoByMarkId.get(entry.getKey());
                    UUID firstScId = lockedById.get(entry.getValue().getFirst().pieceOperationId()).scId();
                    vendorReturnQcBridgePort.recordV2BatchSubmissions(
                            info.vendorMarkId(),
                            info.requestId(),
                            firstScId,
                            info.verificationMode(),
                            entry.getValue(),
                            actor.userId(),
                            now);
                }
            }
            if (hasBlankDrafts) {
                repository.deleteBlankOptionalQcDrafts(completeIds);
            }
            if (!valueUpdates.isEmpty()) {
                repository.markMeasurementValuesSubmitted(valueUpdates, actor.userId(), now);
            }
            int opDecided = (isVendorKind && !useD3DirectVendor)
                    ? repository.markPieceOperationsQcDecided(opDecisionUpdates, true, actor.userId(), now)
                    : repository.markPieceOperationsQcDecidedFromStatuses(
                            opDecisionUpdates, allowedFromStatuses, actor.userId(), now);
            if (opDecided != completeIds.size()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Concurrent modification while deciding QC piece operations");
            }
            int inspDecided = (isVendorKind && !useD3DirectVendor)
                    ? repository.markQcInspectionsDecided(inspDecisionUpdates, now)
                    : repository.markQcInspectionsDecided(inspDecisionUpdates, actor.userId(), now);
            if (inspDecided != completeIds.size()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Concurrent modification while deciding QC inspections");
            }

            List<QcExecutionRepository.QcPieceStatusUpdate> pieceStatusUpdates = new ArrayList<>();
            List<QcExecutionRepository.QcPieceEventInsert> events = new ArrayList<>();
            Map<UUID, UUID> nextReadyOpByPieceId = new HashMap<>();
            Map<UUID, String> resultingPieceStatusByPieceId = new HashMap<>();

            for (UUID id : failedIds) {
                QcExecutionRepository.QcPieceOperationRow op = lockedById.get(id);
                String note = remarkByOpId.get(id);
                events.add(new QcExecutionRepository.QcPieceEventInsert(
                        UUID.randomUUID(),
                        op.scId(),
                        op.pieceId(),
                        op.id(),
                        EVENT_QC_FAILED,
                        op.status(),
                        STATUS_FAILED,
                        actor.userId(),
                        now,
                        note));
                pieceStatusUpdates.add(new QcExecutionRepository.QcPieceStatusUpdate(
                        op.pieceId(), "ON_HOLD_QC_FAILED"));
                resultingPieceStatusByPieceId.put(op.pieceId(), "ON_HOLD_QC_FAILED");
                events.add(new QcExecutionRepository.QcPieceEventInsert(
                        UUID.randomUUID(),
                        op.scId(),
                        op.pieceId(),
                        op.id(),
                        EVENT_PIECE_ON_HOLD_QC_FAILED,
                        op.pieceStatus(),
                        "ON_HOLD_QC_FAILED",
                        actor.userId(),
                        now,
                        note));
            }
            if (!failedIds.isEmpty()) {
                List<UUID> failedExtraIds = new ArrayList<>();
                List<UUID> failedReturnIds = new ArrayList<>();
                for (UUID id : failedIds) {
                    String pieceStatus = lockedById.get(id).pieceStatus();
                    if ("IN_PRODUCTION_EXTRA_PROCESS".equals(pieceStatus)) {
                        failedExtraIds.add(id);
                    } else if ("IN_PRODUCTION_REWORK".equals(pieceStatus)) {
                        failedReturnIds.add(id);
                    }
                }
                if (!failedExtraIds.isEmpty() && exceptionExecutionRepository != null) {
                    exceptionExecutionRepository.resolveExecutedExtraExceptionsOnQcFail(
                            failedExtraIds, actor.userId(), now);
                }
                if (!failedReturnIds.isEmpty() && exceptionExecutionRepository != null) {
                    exceptionExecutionRepository.resolveReturnOnQcFail(
                            failedReturnIds, actor.userId(), now);
                }
                if (qcExceptionService != null) {
                    qcExceptionService.createForFailedOperations(failedIds, actor.userId(), now, failReasonsByOpId);
                }
            }

            if (!passedIds.isEmpty()) {
                List<UUID> passedExtraIds = new ArrayList<>();
                List<UUID> passedReturnIds = new ArrayList<>();
                for (UUID id : passedIds) {
                    String pieceStatus = lockedById.get(id).pieceStatus();
                    if ("IN_PRODUCTION_EXTRA_PROCESS".equals(pieceStatus)) {
                        passedExtraIds.add(id);
                    } else if ("IN_PRODUCTION_REWORK".equals(pieceStatus)) {
                        passedReturnIds.add(id);
                    }
                }
                if (!passedExtraIds.isEmpty() && exceptionExecutionRepository != null) {
                    exceptionExecutionRepository.resolveExtraProcessOnQcPass(
                            passedExtraIds, actor.userId(), now);
                }
                Set<UUID> resolvedReturnPieceIds = (!passedReturnIds.isEmpty() && exceptionExecutionRepository != null)
                        ? exceptionExecutionRepository.resolveReturnOnQcPass(passedReturnIds, actor.userId(), now)
                        : Set.of();

                List<UUID> passedPieceIds = new ArrayList<>(passedIds.size());
                for (UUID id : passedIds) {
                    passedPieceIds.add(lockedById.get(id).pieceId());
                }
                Map<UUID, QcExecutionRepository.NextOperationCandidateRow> nextByPieceId = new HashMap<>();
                for (QcExecutionRepository.NextOperationCandidateRow next :
                        repository.findNextPendingOperationsForPieces(passedPieceIds)) {
                    nextByPieceId.putIfAbsent(next.pieceId(), next);
                }

                List<UUID> noNextPieceIds = new ArrayList<>();
                List<UUID> noNextOpIds = new ArrayList<>();
                for (UUID id : passedIds) {
                    QcExecutionRepository.QcPieceOperationRow op = lockedById.get(id);
                    if (!nextByPieceId.containsKey(op.pieceId())) {
                        noNextPieceIds.add(op.pieceId());
                        noNextOpIds.add(op.id());
                    }
                }
                Set<UUID> unresolvedPieceIds = noNextPieceIds.isEmpty()
                        ? Set.of()
                        : Set.copyOf(repository.findPiecesWithUnresolvedOperations(noNextPieceIds, noNextOpIds));

                List<UUID> nextReadyOpIds = new ArrayList<>();
                for (UUID id : passedIds) {
                    QcExecutionRepository.QcPieceOperationRow op = lockedById.get(id);
                    events.add(new QcExecutionRepository.QcPieceEventInsert(
                            UUID.randomUUID(),
                            op.scId(),
                            op.pieceId(),
                            op.id(),
                            EVENT_QC_PASSED,
                            op.status(),
                            STATUS_PASSED,
                            actor.userId(),
                            now,
                            remarkByOpId.get(id)));

                    QcExecutionRepository.NextOperationCandidateRow next = nextByPieceId.get(op.pieceId());
                    boolean isResumeToInProduction = "IN_PRODUCTION_EXTRA_PROCESS".equals(op.pieceStatus())
                            || resolvedReturnPieceIds.contains(op.pieceId());
                    if (next != null) {
                        if (isResumeToInProduction) {
                            pieceStatusUpdates.add(new QcExecutionRepository.QcPieceStatusUpdate(
                                    op.pieceId(), "IN_PRODUCTION"));
                            resultingPieceStatusByPieceId.put(op.pieceId(), "IN_PRODUCTION");
                        } else {
                            resultingPieceStatusByPieceId.put(op.pieceId(), op.pieceStatus());
                        }
                        if ("IN_HOUSE".equals(next.nextOperationKind()) || "QC".equals(next.nextOperationKind())) {
                            nextReadyOpIds.add(next.nextPieceOperationId());
                            nextReadyOpByPieceId.put(op.pieceId(), next.nextPieceOperationId());
                        }
                    } else if (!unresolvedPieceIds.contains(op.pieceId())) {
                        if (completionRecalculationPort == null) {
                            pieceStatusUpdates.add(new QcExecutionRepository.QcPieceStatusUpdate(
                                    op.pieceId(), "COMPLETED"));
                            events.add(new QcExecutionRepository.QcPieceEventInsert(
                                    UUID.randomUUID(),
                                    op.scId(),
                                    op.pieceId(),
                                    op.id(),
                                    "PIECE_COMPLETED",
                                    op.pieceStatus(),
                                    "COMPLETED",
                                    actor.userId(),
                                    now,
                                    null));
                        }
                        resultingPieceStatusByPieceId.put(op.pieceId(), "COMPLETED");
                    } else {
                        if (isResumeToInProduction) {
                            pieceStatusUpdates.add(new QcExecutionRepository.QcPieceStatusUpdate(
                                    op.pieceId(), "IN_PRODUCTION"));
                            resultingPieceStatusByPieceId.put(op.pieceId(), "IN_PRODUCTION");
                        } else {
                            resultingPieceStatusByPieceId.put(op.pieceId(), op.pieceStatus());
                        }
                    }
                }

                if (!nextReadyOpIds.isEmpty()) {
                    repository.markPieceOperationsReady(nextReadyOpIds);
                }
            }

            if (!pieceStatusUpdates.isEmpty()) {
                repository.updatePiecesStatus(pieceStatusUpdates, now);
            }
            if (!events.isEmpty()) {
                repository.insertPieceEvents(events);
            }
            if (!passedIds.isEmpty() && dailyPriorityEntryCompletionPort != null) {
                dailyPriorityEntryCompletionPort.markDoneIfCompleted(
                        request.scProductId(), request.snapshotStepId(), actor.userId(), now);
            }
            if (!passedIds.isEmpty() && completionRecalculationPort != null) {
                var pieceIds = passedIds.stream()
                        .map(id -> lockedById.get(id).pieceId())
                        .distinct()
                        .toList();
                completionRecalculationPort.recalculateForPieces(pieceIds, actor.userId());
            }
            // R9: Admin-only in-app reminder when operator value was outside Min/Max and QC Passed (never on Fail)
            if (isInHouseKind && !passedIds.isEmpty() && eventPublisher != null) {
                Map<UUID, Integer> ootCountByOpId = new LinkedHashMap<>();
                for (QcExecutionRepository.OperatorSubmittedValueRow ov :
                        repository.findSubmittedOperatorValues(passedIds)) {
                    QcExecutionRepository.QcStepParameterSpecRow spec = specsByParamId.get(ov.stepParameterId());
                    if (spec == null || !"DYNAMIC".equals(spec.kind()) || !"NUMERIC".equals(spec.dataType())) {
                        continue;
                    }
                    String opRes = ov.result() != null
                            ? ov.result()
                            : evaluateResult(spec, ov.valNumeric(), null, null, null, null);
                    if ("FAIL".equals(opRes)) {
                        ootCountByOpId.merge(ov.pieceOperationId(), 1, (a, b) -> a + b);
                    }
                }
                for (Map.Entry<UUID, Integer> entry : ootCountByOpId.entrySet()) {
                    QcExecutionRepository.QcPieceOperationRow op = lockedById.get(entry.getKey());
                    if (op != null && entry.getValue() > 0) {
                        eventPublisher.publishEvent(new QcPassedOperatorOotEvent(
                                op.scId(),
                                op.scProductId(),
                                op.pieceId(),
                                op.id(),
                                op.snapshotStepId(),
                                op.serialNumber(),
                                entry.getValue()));
                    }
                }
            }

            auditService.record(
                    new AuditEvent(
                            AuditAction.STATUS_CHANGE,
                            "QC_PIECE_OPERATION",
                            stepCtx.snapshotStepId().toString(),
                            stepCtx.scId(),
                            Map.of("status", STATUS_QC_IN_PROGRESS),
                            Map.of(
                                    "scProductId", stepCtx.scProductId(),
                                    "snapshotStepId", stepCtx.snapshotStepId(),
                                    "submittedCount", completeIds.size(),
                                    "passedCount", passedIds.size(),
                                    "failedCount", failedIds.size(),
                                    "incompleteCount", incomplete.size(),
                                    "pieceOperationIds", completeIds),
                            null),
                    actor.userId(),
                    primaryRole(actor));

            for (UUID id : completeIds) {
                QcExecutionRepository.QcPieceOperationRow op = lockedById.get(id);
                submittedItems.add(new SubmitQcPieceOperationsResponse.SubmittedPieceItem(
                        op.id(),
                        op.pieceId(),
                        op.serialNumber(),
                        verdictByOpId.get(id),
                        resultingPieceStatusByPieceId.getOrDefault(op.pieceId(), op.pieceStatus()),
                        nextReadyOpByPieceId.get(op.pieceId()),
                        op.version() + 1,
                        now,
                        actor.userId()));
            }
        }

        SubmitQcPieceOperationsResponse response = new SubmitQcPieceOperationsResponse(
                request.scProductId(),
                request.snapshotStepId(),
                submittedItems.size(),
                incomplete.size(),
                List.copyOf(submittedItems),
                List.copyOf(incomplete));

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serializeSubmit(response));
        }
        return response;
    }

    static String evaluateResult(
            QcExecutionRepository.QcStepParameterSpecRow spec,
            BigDecimal valNumeric,
            Boolean valBool,
            String valText,
            String valOptionCode,
            UUID valFileId) {
        return ValueToleranceEvaluator.evaluateResult(
                spec.kind(),
                spec.dataType(),
                spec.expectedNumeric(),
                spec.expectedBool(),
                spec.expectedOptionCode(),
                spec.minValue(),
                spec.maxValue(),
                valNumeric,
                valBool,
                valText,
                valOptionCode,
                valFileId);
    }

    static ToleranceFlag deriveToleranceFlag(String kind, String result) {
        return ValueToleranceEvaluator.deriveToleranceFlag(kind, result);
    }

    private SectionScope resolveFailClosedScope(AuthenticatedUser actor) {
        return QcExecutionSupport.resolveFailClosedScope(sectionScopeResolver, actor);
    }

    private static void enforceSectionAccess(SectionScope scope, QcExecutionRepository.QcStepContextRow stepCtx) {
        QcExecutionSupport.enforceSectionAccess(scope, stepCtx);
    }

    private QcExecutionRepository.QcStepContextRow lockAndValidateActiveStep(
            UUID scProductId, UUID snapshotStepId, SectionScope scope) {
        QcExecutionRepository.QcStepContextRow stepCtx = repository
                .lockStepContext(scProductId, snapshotStepId)
                .orElseThrow(() -> new NotFoundException(
                        "Step not found for scProductId=" + scProductId
                                + " and snapshotStepId=" + snapshotStepId));
        enforceSectionAccess(scope, stepCtx);
        QcExecutionSupport.requireSupportedActiveStep(stepCtx);
        return stepCtx;
    }

    private static boolean validateVendorOpenEligibility(
            QcExecutionRepository.QcPieceOperationRow row,
            boolean alreadyInProgress,
            List<String> ruleFailures) {
        if (alreadyInProgress) {
            if (row.vendorDcTrackerId() != null
                    && !QcExecutionSupport.isVendorTrackerReturned(row.vendorDcStatus())) {
                ruleFailures.add(label(row) + ": vendor DC tracker status is " + row.vendorDcStatus()
                        + " (must be RECEIVED or PARTIAL)");
                return false;
            }
            if (row.vendorDcTrackerId() == null
                    && !isResolvedPreviousOperationStatus(row.previousOperationStatus())) {
                ruleFailures.add(label(row) + ": previous operation status is " + row.previousOperationStatus()
                        + " (must be PASSED, CONCESSION_ACCEPTED, BYPASSED, RESOLVED_BY_EXTRA, or RESOLVED_BY_RETURN for MANUAL vendor route)");
                return false;
            }
            return true;
        }
        if (STATUS_QC_PENDING.equals(row.status())) {
            if (row.vendorDcTrackerId() == null) {
                ruleFailures.add(label(row)
                        + ": VENDOR operation in QC_PENDING requires a non-null vendor_dc_tracker_id");
                return false;
            }
            if (!QcExecutionSupport.isVendorTrackerReturned(row.vendorDcStatus())) {
                ruleFailures.add(label(row) + ": vendor DC tracker status is " + row.vendorDcStatus()
                        + " (must be RECEIVED or PARTIAL)");
                return false;
            }
            return true;
        }
        if (STATUS_PENDING.equals(row.status())) {
            if (row.vendorDcTrackerId() != null) {
                ruleFailures.add(label(row)
                        + ": VENDOR operation in PENDING with a DC tracker must be returned via RM before QC");
                return false;
            }
            if (!isResolvedPreviousOperationStatus(row.previousOperationStatus())) {
                ruleFailures.add(label(row) + ": previous operation status is " + row.previousOperationStatus()
                        + " (must be PASSED, CONCESSION_ACCEPTED, BYPASSED, RESOLVED_BY_EXTRA, or RESOLVED_BY_RETURN for MANUAL vendor route)");
                return false;
            }
            return true;
        }
        ruleFailures.add(label(row) + ": VENDOR operation status is " + row.status()
                + " (must be QC_PENDING with tracker or PENDING without tracker)");
        return false;
    }

    private static boolean isResolvedPreviousOperationStatus(String previousStatus) {
        if (previousStatus == null) {
            return true;
        }
        return STATUS_PASSED.equals(previousStatus)
                || "CONCESSION_ACCEPTED".equals(previousStatus)
                || "BYPASSED".equals(previousStatus)
                || "RESOLVED_BY_EXTRA".equals(previousStatus)
                || "RESOLVED_BY_RETURN".equals(previousStatus);
    }

    private Map<UUID, QcExecutionRepository.QcPieceOperationRow> validateDirectSubmitPieceOperations(
            List<QcExecutionRepository.QcPieceOperationRow> lockedRows,
            List<UUID> orderedIds,
            QcExecutionRepository.QcStepContextRow stepCtx,
            Set<String> allowedFromStatuses,
            Map<UUID, Long> expectedVersions) {
        Map<UUID, QcExecutionRepository.QcPieceOperationRow> rowById = new LinkedHashMap<>();
        for (QcExecutionRepository.QcPieceOperationRow row : lockedRows) {
            rowById.put(row.id(), row);
        }
        List<UUID> missingIds = new ArrayList<>();
        for (UUID id : orderedIds) {
            if (!rowById.containsKey(id)) {
                missingIds.add(id);
            }
        }
        if (!missingIds.isEmpty()) {
            throw new NotFoundException("Piece operation(s) not found: " + missingIds);
        }
        for (UUID id : orderedIds) {
            QcExecutionRepository.QcPieceOperationRow row = rowById.get(id);
            if (!stepCtx.scId().equals(row.scId())
                    || !stepCtx.scProductId().equals(row.scProductId())
                    || !stepCtx.snapshotStepId().equals(row.snapshotStepId())) {
                throw new BusinessRuleException(
                        "Piece operation " + id + " does not belong to (scProductId, snapshotStepId)");
            }
            if (row.qcDecidedAt() != null || SUBMITTED_OP_STATUSES.contains(row.status())) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Piece operation " + label(row) + " is already decided/locked (status: " + row.status() + ")");
            }
            if (!ALLOWED_PIECE_STATUSES.contains(row.pieceStatus())) {
                throw new BusinessRuleException(
                        "Piece operation " + label(row) + " piece status is " + row.pieceStatus());
            }
            if (!allowedFromStatuses.contains(row.status())) {
                throw new BusinessRuleException(
                        "Piece operation " + label(row) + " is not ready for QC (status: " + row.status() + ")");
            }
            Long expectedVersion = expectedVersions.get(id);
            if (expectedVersion != null && row.version() != expectedVersion) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Stale version for piece operation " + id
                                + " (expected " + expectedVersion + ", actual " + row.version() + ")");
            }
        }
        return rowById;
    }

    private Map<UUID, QcExecutionRepository.QcPieceOperationRow> validateGridPieceOperations(
            List<QcExecutionRepository.QcPieceOperationRow> lockedRows,
            List<UUID> orderedIds,
            QcExecutionRepository.QcStepContextRow stepCtx,
            AuthenticatedUser actor,
            Map<UUID, Long> expectedVersions) {
        Map<UUID, QcExecutionRepository.QcPieceOperationRow> rowById = new LinkedHashMap<>();
        for (QcExecutionRepository.QcPieceOperationRow row : lockedRows) {
            rowById.put(row.id(), row);
        }

        List<UUID> missingIds = new ArrayList<>();
        for (UUID id : orderedIds) {
            if (!rowById.containsKey(id)) {
                missingIds.add(id);
            }
        }
        if (!missingIds.isEmpty()) {
            throw new NotFoundException("Piece operation(s) not found: " + missingIds);
        }

        boolean isVendorKind = "VENDOR".equals(stepCtx.operationKind());
        for (UUID id : orderedIds) {
            QcExecutionRepository.QcPieceOperationRow row = rowById.get(id);
            if (!stepCtx.scId().equals(row.scId())
                    || !stepCtx.scProductId().equals(row.scProductId())
                    || !stepCtx.snapshotStepId().equals(row.snapshotStepId())) {
                throw new BusinessRuleException(
                        "Piece operation " + id + " does not belong to (scProductId, snapshotStepId)");
            }
            if (row.qcDecidedAt() != null || SUBMITTED_OP_STATUSES.contains(row.status())) {
                throw new BusinessRuleException(
                        "Piece operation " + id + " is already SUBMITTED and cannot be edited");
            }
            if (!STATUS_QC_IN_PROGRESS.equals(row.status())) {
                throw new BusinessRuleException(
                        "Piece operation " + id + " is not QC_IN_PROGRESS (status: " + row.status() + ")");
            }
            if (!actor.userId().equals(row.qcStartedBy())) {
                throw new AccessDeniedException(
                        "Piece operation " + id + " is claimed by another QC user");
            }
            if (row.activeQcInspectionId() == null) {
                throw new BusinessRuleException(
                        "Piece operation " + id + " has no active CLAIMED_IN_PROGRESS qc_inspections row");
            }
            if (isVendorKind) {
                if (row.vendorDcTrackerId() != null) {
                    if (!QcExecutionSupport.isVendorTrackerReturned(row.vendorDcStatus())) {
                        throw new BusinessRuleException(
                                "VENDOR piece operation " + id + " has invalid tracker status: "
                                        + row.vendorDcStatus());
                    }
                } else if (!isResolvedPreviousOperationStatus(row.previousOperationStatus())) {
                    throw new BusinessRuleException(
                            "MANUAL VENDOR piece operation " + id + " previous operation status is "
                                    + row.previousOperationStatus()
                                    + " (must be PASSED, CONCESSION_ACCEPTED, BYPASSED, RESOLVED_BY_EXTRA, or RESOLVED_BY_RETURN)");
                }
            }
            Long expectedVersion = expectedVersions.get(id);
            if (expectedVersion != null && row.version() != expectedVersion) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Stale version for piece operation " + id
                                + " (expected " + expectedVersion + ", actual " + row.version() + ")");
            }
        }
        return rowById;
    }

    private Map<UUID, QcExecutionRepository.QcStepParameterSpecRow> loadStepParameterSpecsMap(UUID snapshotStepId) {
        List<QcExecutionRepository.QcStepParameterSpecRow> specs = repository.findStepParameterSpecs(snapshotStepId);
        Map<UUID, QcExecutionRepository.QcStepParameterSpecRow> map = new LinkedHashMap<>(specs.size());
        for (QcExecutionRepository.QcStepParameterSpecRow spec : specs) {
            map.put(spec.stepParameterId(), spec);
        }
        return map;
    }

    private ParsedCellValue parseAndValidateCellValue(
            QcExecutionRepository.QcStepParameterSpecRow spec,
            JsonNode value,
            Map<UUID, Map<String, String>> optionsCache) {
        if (value == null || value.isNull() || (value.isString() && value.asString().isBlank())) {
            return ParsedCellValue.EMPTY;
        }
        return switch (spec.dataType()) {
            case "NUMERIC" -> {
                if (!value.isNumber()) {
                    throw new ValidationException("Parameter " + spec.code() + " expects NUMERIC value");
                }
                yield new ParsedCellValue(value.decimalValue(), null, null, null, null);
            }
            case "YES_NO" -> {
                if (!value.isBoolean()) {
                    throw new ValidationException("Parameter " + spec.code() + " expects YES_NO boolean value");
                }
                yield new ParsedCellValue(null, value.booleanValue(), null, null, null);
            }
            case "SINGLE_SELECT" -> {
                if (!value.isString()) {
                    throw new ValidationException(
                            "Parameter " + spec.code() + " expects SINGLE_SELECT option code string");
                }
                String code = value.asString().trim();
                Map<String, String> options = optionsCache.computeIfAbsent(
                        spec.stepParameterId(), k -> parseOptions(spec.optionsJson()));
                if (!options.containsKey(code)) {
                    throw new ValidationException(
                            "Invalid option code '" + code + "' for parameter " + spec.code());
                }
                yield new ParsedCellValue(null, null, null, code, options.get(code));
            }
            case "TEXT" -> {
                if (!value.isString()) {
                    throw new ValidationException("Parameter " + spec.code() + " expects TEXT string value");
                }
                String text = value.asString().trim();
                if (text.length() > MAX_TEXT_LENGTH) {
                    throw new ValidationException(
                            "Parameter " + spec.code() + " exceeds maximum length of " + MAX_TEXT_LENGTH);
                }
                yield new ParsedCellValue(null, null, text, null, null);
            }
            case "SIGNATURE", "IMAGE" -> throw new ValidationException(
                    "Parameter " + spec.code() + " (" + spec.dataType()
                            + ") must be uploaded via the file upload endpoint");
            default -> throw new ValidationException("Unsupported parameter dataType: " + spec.dataType());
        };
    }

    private Map<String, String> parseOptions(String optionsJson) {
        if (optionsJson == null || optionsJson.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode root = objectMapper.readTree(optionsJson);
            if (!root.isArray()) {
                return Map.of();
            }
            Map<String, String> result = new LinkedHashMap<>();
            for (JsonNode item : root) {
                if (item.isString()) {
                    String code = item.asString().trim();
                    if (!code.isEmpty()) {
                        result.put(code, code);
                    }
                } else if (item.isObject()) {
                    JsonNode codeNode = item.get("code");
                    if (codeNode != null && codeNode.isString()) {
                        String code = codeNode.asString().trim();
                        JsonNode labelNode = item.get("label");
                        String label = (labelNode != null && labelNode.isString())
                                ? labelNode.asString().trim()
                                : code;
                        if (!code.isEmpty()) {
                            result.put(code, label);
                        }
                    }
                }
            }
            return result;
        } catch (JacksonException ex) {
            throw new IllegalStateException("Invalid options_json in step parameter snapshot", ex);
        }
    }

    private static boolean hasAnyValue(QcExecutionRepository.MeasurementValueRow row) {
        return row.valNumeric() != null
                || row.valBool() != null
                || row.valText() != null
                || row.valOptionCode() != null
                || row.valFileId() != null;
    }

    private BufferedValidatedFile validateAndBufferImage(MultipartFile file, long maxBytes) {
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("velan-qcval-", ".tmp");
            try (InputStream in = file.getInputStream(); OutputStream out = Files.newOutputStream(tempFile)) {
                in.transferTo(out);
            }
            FileContentValidator.ValidatedFile validated;
            try (InputStream in = Files.newInputStream(tempFile)) {
                validated = FileContentValidator.validate(
                        file.getOriginalFilename(),
                        file.getContentType(),
                        maxBytes,
                        in);
            } catch (ValidationException ve) {
                throw mapFileValidationException(ve);
            }
            if (!ALLOWED_IMAGE_EXTENSIONS.contains(validated.extension().toLowerCase(Locale.ROOT))) {
                throw new BusinessRuleException(
                        ErrorCode.ERR_UNSUPPORTED,
                        "Unsupported file extension: ." + validated.extension() + " (allowed: png, jpg, jpeg)");
            }
            return new BufferedValidatedFile(validated, tempFile);
        } catch (IOException ex) {
            deleteTempQuietly(tempFile);
            throw new IllegalStateException("Failed to buffer uploaded QC file", ex);
        } catch (RuntimeException ex) {
            deleteTempQuietly(tempFile);
            throw ex;
        }
    }

    private static RuntimeException mapFileValidationException(ValidationException ve) {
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
            fileStorage.put(
                    storageKey,
                    in,
                    validated.file().sizeBytes(),
                    validated.file().normalizedContentType());
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read buffered file for QC upload", ex);
        }
    }

    private void compensatingDelete(String storageKey) {
        try {
            fileStorage.delete(storageKey);
        } catch (RuntimeException cleanupEx) {
            log.error("Best-effort compensating QC storage delete failed for key={}", storageKey, cleanupEx);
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

    private record ParsedCellValue(
            BigDecimal valNumeric,
            Boolean valBool,
            String valText,
            String valOptionCode,
            String valOptionLabel) {
        static final ParsedCellValue EMPTY = new ParsedCellValue(null, null, null, null, null);
    }

    private record BufferedValidatedFile(FileContentValidator.ValidatedFile file, Path tempFile) {
    }

    private static final class PayloadTooLargeException extends ApiException {
        private PayloadTooLargeException(String message) {
            super(HttpStatus.CONTENT_TOO_LARGE, ErrorCode.ERR_VALIDATION, message);
        }
    }

    private static String label(QcExecutionRepository.QcPieceOperationRow row) {
        return QcExecutionSupport.label(row);
    }

    private static String holderLabel(QcExecutionRepository.QcPieceOperationRow row) {
        return QcExecutionSupport.holderLabel(row);
    }

    private static String primaryRole(AuthenticatedUser actor) {
        return QcExecutionSupport.primaryRole(actor);
    }

    private String serialize(OpenQcPieceOperationsResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize QC open response", ex);
        }
    }

    private OpenQcPieceOperationsResponse deserialize(String json) {
        try {
            return objectMapper.readValue(json, OpenQcPieceOperationsResponse.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize cached QC open response", ex);
        }
    }

    private Map<UUID, Map<UUID, QcExecutionRepository.MeasurementValueRow>> loadMeasurementValuesMap(
            List<UUID> pieceOperationIds) {
        List<QcExecutionRepository.MeasurementValueRow> existingValues =
                repository.findMeasurementValuesByPieceOperationIds(pieceOperationIds);
        Map<UUID, Map<UUID, QcExecutionRepository.MeasurementValueRow>> map = new HashMap<>();
        for (QcExecutionRepository.MeasurementValueRow v : existingValues) {
            map.computeIfAbsent(v.pieceOperationId(), k -> new HashMap<>())
                    .put(v.stepParameterId(), v);
        }
        return map;
    }

    private static List<ReviewQcPieceOperationsResponse.MissingParameterItem> findMissingRequiredParameters(
            Map<UUID, QcExecutionRepository.QcStepParameterSpecRow> specsByParamId,
            Map<UUID, QcExecutionRepository.MeasurementValueRow> rowValues) {
        List<ReviewQcPieceOperationsResponse.MissingParameterItem> missing = new ArrayList<>();
        for (QcExecutionRepository.QcStepParameterSpecRow spec : specsByParamId.values()) {
            boolean optionalText = "TEXT".equals(spec.dataType()) && spec.isOptional();
            if (optionalText) {
                continue;
            }
            QcExecutionRepository.MeasurementValueRow v = rowValues.get(spec.stepParameterId());
            if (v == null || !hasAnyValue(v)) {
                missing.add(new ReviewQcPieceOperationsResponse.MissingParameterItem(
                        spec.stepParameterId(), spec.code(), spec.name(), spec.dataType()));
            }
        }
        return List.copyOf(missing);
    }

    private String serializeSubmit(SubmitQcPieceOperationsResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize QC submit response", ex);
        }
    }

    private SubmitQcPieceOperationsResponse deserializeSubmit(String json) {
        try {
            return objectMapper.readValue(json, SubmitQcPieceOperationsResponse.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize cached QC submit response", ex);
        }
    }

    private static String sha256Hex(String value) {
        return QcExecutionSupport.sha256Hex(value);
    }
}
