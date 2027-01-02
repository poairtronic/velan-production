package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.ApplyToAllRequest;
import com.velan.production.execution.api.OpenPieceOperationsRequest;
import com.velan.production.execution.api.OpenPieceOperationsResponse;
import com.velan.production.execution.api.OperatorGridResponse;
import com.velan.production.execution.api.OperatorValueFileUploadResponse;
import com.velan.production.execution.api.ReviewPieceOperationsRequest;
import com.velan.production.execution.api.ReviewPieceOperationsResponse;
import com.velan.production.execution.api.SaveOperatorGridRequest;
import com.velan.production.execution.api.SaveOperatorGridResponse;
import com.velan.production.execution.api.SubmitPieceOperationsRequest;
import com.velan.production.execution.api.SubmitPieceOperationsResponse;
import com.velan.production.execution.internal.domain.DailyPriorityStatus;
import com.velan.production.execution.internal.domain.OperatorExecutionRepository;
import com.velan.production.execution.internal.domain.PieceOperationStatus;
import com.velan.production.execution.internal.domain.ToleranceFlag;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.order.api.ToleranceParameterResponse;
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
import com.velan.production.shared.storage.FileContentValidator;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.FileStoragePort;
import com.velan.production.shared.storage.StorageKeyBuilder;
import com.velan.production.shared.storage.StorageProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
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
public class OperatorExecutionService {

    public static final int MAX_OPEN_BATCH = 150;
    public static final int MAX_GRID_CELLS = 150 * 15;
    public static final int MAX_TEXT_LENGTH = 1000;
    public static final String EVENT_OPERATOR_VALUES_SUBMITTED = "OPERATOR_VALUES_SUBMITTED";

    @Autowired(required = false)
    private org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate jdbc;

    private static final Logger log = LoggerFactory.getLogger(OperatorExecutionService.class);
    private static final Set<String> ALLOWED_PIECE_STATUSES = Set.of(
            "IN_PRODUCTION",
            "IN_PRODUCTION_REWORK",
            "IN_PRODUCTION_EXTRA_PROCESS");
    private static final Set<String> SUBMITTED_OP_STATUSES = Set.of(
            PieceOperationStatus.QC_PENDING.name(),
            PieceOperationStatus.QC_IN_PROGRESS.name(),
            PieceOperationStatus.PASSED.name(),
            PieceOperationStatus.FAILED.name(),
            PieceOperationStatus.CONCESSION_ACCEPTED.name(),
            PieceOperationStatus.BYPASSED.name(),
            PieceOperationStatus.RESOLVED_BY_EXTRA.name(),
            PieceOperationStatus.RESOLVED_BY_RETURN.name());
    private static final Set<String> COPYABLE_DATA_TYPES = Set.of(
            "NUMERIC", "YES_NO", "SINGLE_SELECT", "TEXT");
    private static final Set<String> ALLOWED_IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg");

    private final OperatorExecutionRepository repository;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final StepTolerancesReadPort stepTolerancesReadPort;
    private final FileStoragePort fileStorage;
    private final FileService fileService;
    private final StorageProperties storageProperties;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public OperatorExecutionService(
            OperatorExecutionRepository repository,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<StepTolerancesReadPort> stepTolerancesReadPortProvider,
            ObjectProvider<FileStoragePort> fileStorageProvider,
            ObjectProvider<FileService> fileServiceProvider,
            ObjectProvider<StorageProperties> storagePropertiesProvider,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        this(
                repository,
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
                        : null);
    }

    public OperatorExecutionService(
            OperatorExecutionRepository repository,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this(repository, idempotencyService, auditService, objectMapper, clock, null, null, null, null, null);
    }

    public OperatorExecutionService(
            OperatorExecutionRepository repository,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock,
            StepTolerancesReadPort stepTolerancesReadPort,
            FileStoragePort fileStorage,
            FileService fileService,
            StorageProperties storageProperties,
            TransactionTemplate transactionTemplate) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.stepTolerancesReadPort = stepTolerancesReadPort;
        this.fileStorage = fileStorage;
        this.fileService = fileService;
        this.storageProperties = storageProperties;
        this.transactionTemplate = transactionTemplate;
    }

    @Transactional(readOnly = true)
    public java.util.List<java.util.Map<String, Object>> listDrawingsForEntry(UUID entryId) {
        if (jdbc == null || entryId == null) return List.of();
        return jdbc.queryForList("""
                SELECT f.id,
                       f.file_name,
                       f.content_type,
                       dd.kind,
                       dd.version_no,
                       dd.is_current,
                       (ROW_NUMBER() OVER (ORDER BY dd.created_at DESC, dd.version_no DESC) = 1) AS is_latest,
                       '/api/v1/drawings/' || dd.id || '/content' AS download_url
                FROM daily_priority_entries d
                JOIN drawing_documents dd
                  ON dd.sc_product_id = d.sc_product_id
                  OR (dd.sc_id = d.sc_id AND dd.sc_product_id IS NULL)
                JOIN files f ON f.id = dd.file_id
                WHERE d.id = :entryId
                ORDER BY dd.created_at DESC, dd.version_no DESC
                """, new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("entryId", entryId));
    }

    public OpenPieceOperationsResponse open(
            OpenPieceOperationsRequest request,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        String trimmedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (trimmedKey.isEmpty()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
        if (request.entryId() == null) {
            throw new ValidationException("entryId is required");
        }
        List<UUID> effectivePieceOpIds = request.pieceOperationIds();
        if (effectivePieceOpIds == null || effectivePieceOpIds.isEmpty()) {
            effectivePieceOpIds = jdbc.queryForList("""
                    SELECT po.id
                    FROM piece_operations po
                    JOIN daily_priority_entries d ON d.id = po.daily_priority_entry_id
                    WHERE po.daily_priority_entry_id = :entryId
                      AND d.operator_id = :actorId
                      AND d.status = 'ACTIVE'
                      AND d.is_released = TRUE
                      AND d.priority_date <= :todayIst
                      AND po.status IN ('READY', 'OPENED', 'IN_PROGRESS')
                    ORDER BY po.id ASC
                    FOR UPDATE OF po SKIP LOCKED
                    """, new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                    .addValue("entryId", request.entryId())
                    .addValue("actorId", actor.userId())
                    .addValue("todayIst", java.sql.Date.valueOf(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")))), UUID.class);
            if (effectivePieceOpIds.isEmpty()) {
                throw new ValidationException("No ready or opened piece operations linked to this job entry");
            }
        }
        OpenPieceOperationsRequest effectiveRequest = new OpenPieceOperationsRequest(request.entryId(), effectivePieceOpIds);
        List<UUID> requestedIds = new ArrayList<>(new LinkedHashSet<>(effectiveRequest.pieceOperationIds()));
        if (requestedIds.size() > MAX_OPEN_BATCH) {
            throw new ValidationException("At most " + MAX_OPEN_BATCH + " piece operations may be opened in one request");
        }

        String scopedKey = sha256Hex(actor.userId() + ":PIECE_OP_OPEN:" + trimmedKey);
        String requestHash = sha256Hex(request.entryId() + ":" + requestedIds.stream()
                .map(id -> Objects.toString(id, ""))
                .collect(Collectors.joining(",")));

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserialize(replay.get());
            }
        }

        OperatorExecutionRepository.DailyPriorityEntryLockRow entry = repository
                .lockDailyPriorityEntry(request.entryId())
                .orElseThrow(() -> new NotFoundException("Daily priority entry not found: " + request.entryId()));

        if (!DailyPriorityStatus.ACTIVE.name().equals(entry.status())) {
            throw new BusinessRuleException("Daily priority entry is not ACTIVE (status: " + entry.status() + ")");
        }
        if (!entry.isReleased()) {
            throw new BusinessRuleException("This job has not been released yet and cannot be opened or saved.");
        }
        if (entry.priorityDate() != null
                && entry.priorityDate().isAfter(java.time.LocalDate.now(clock.withZone(java.time.ZoneId.of("Asia/Kolkata"))))) {
            throw new BusinessRuleException(
                    "This job is scheduled for release on " + entry.priorityDate() + " and is not available yet.");
        }
        if (!entry.operatorId().equals(actor.userId())) {
            throw new AccessDeniedException("Operators may only open pieces from their own daily priority entries");
        }
        if (!"ACTIVE".equals(entry.scStatus())) {
            throw new BusinessRuleException("Size Card is not ACTIVE (status: " + entry.scStatus() + ")");
        }
        if (!"IN_HOUSE".equals(entry.operationKind())) {
            throw new BusinessRuleException(
                    "Only IN_HOUSE operations can be opened by operators (operation kind: " + entry.operationKind() + ")");
        }
        if (!"ISSUED".equals(entry.materialStatus())) {
            throw new BusinessRuleException(
                    "Material gate is not ISSUED (material status: " + entry.materialStatus() + ")");
        }

        List<OperatorExecutionRepository.PieceOperationExecutionRow> lockedRows =
                repository.lockPieceOperationsForStart(requestedIds);

        Map<UUID, OperatorExecutionRepository.PieceOperationExecutionRow> rowById = new LinkedHashMap<>();
        for (OperatorExecutionRepository.PieceOperationExecutionRow row : lockedRows) {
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

        List<String> failures = new ArrayList<>();
        List<UUID> newlyOpeningIds = new ArrayList<>();
        List<OperatorExecutionRepository.PieceOperationExecutionRow> alreadyOpenedRows = new ArrayList<>();

        for (UUID id : requestedIds) {
            OperatorExecutionRepository.PieceOperationExecutionRow row = rowById.get(id);
            if (!entry.scProductId().equals(row.scProductId())
                    || !entry.snapshotStepId().equals(row.snapshotStepId())) {
                failures.add(label(row) + ": does not belong to daily priority entry");
                continue;
            }
            if (!ALLOWED_PIECE_STATUSES.contains(row.pieceStatus())) {
                failures.add(label(row) + ": piece status is " + row.pieceStatus());
                continue;
            }
            if (PieceOperationStatus.OPENED.name().equals(row.status())
                    && actor.userId().equals(row.startedBy())) {
                alreadyOpenedRows.add(row);
                continue;
            }
            if (!PieceOperationStatus.READY.name().equals(row.status())) {
                failures.add(label(row) + ": operation status is " + row.status());
                continue;
            }
            newlyOpeningIds.add(id);
        }

        if (!failures.isEmpty()) {
            throw new BusinessRuleException("Cannot open piece operations: " + String.join("; ", failures));
        }

        if (!newlyOpeningIds.isEmpty() && entry.targetQuantity() != null) {
            long startedOrCompleted = repository.countStartedOrCompletedForStep(
                    entry.scProductId(), entry.snapshotStepId());
            if (startedOrCompleted + newlyOpeningIds.size() > entry.targetQuantity()) {
                throw new BusinessRuleException(
                        "Opening " + newlyOpeningIds.size() + " piece(s) would exceed targetQuantity ("
                                + entry.targetQuantity() + "; already started/completed: " + startedOrCompleted + ")");
            }
        }

        Instant now = Instant.now(clock);
        UUID machineId = entry.defaultMachineId();
        if (!newlyOpeningIds.isEmpty()) {
            int updated = repository.markPieceOperationsOpened(newlyOpeningIds, machineId, actor.userId(), now);
            if (updated != newlyOpeningIds.size()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Concurrent modification while opening piece operations");
            }

            List<OperatorExecutionRepository.PieceOperationEventInsert> events = new ArrayList<>(newlyOpeningIds.size());
            for (UUID id : newlyOpeningIds) {
                OperatorExecutionRepository.PieceOperationExecutionRow row = rowById.get(id);
                events.add(new OperatorExecutionRepository.PieceOperationEventInsert(
                        UUID.randomUUID(),
                        row.scId(),
                        row.pieceId(),
                        row.id(),
                        "OPERATION_OPENED",
                        PieceOperationStatus.READY.name(),
                        PieceOperationStatus.OPENED.name(),
                        actor.userId(),
                        now,
                        null));
            }
            repository.insertPieceEvents(events);

            auditService.record(
                    new AuditEvent(
                            AuditAction.STATUS_CHANGE,
                            "PIECE_OPERATION",
                            entry.id().toString(),
                            entry.scId(),
                            Map.of("status", PieceOperationStatus.READY.name(), "count", newlyOpeningIds.size()),
                            Map.of(
                                    "status", PieceOperationStatus.OPENED.name(),
                                    "pieceOperationIds", newlyOpeningIds,
                                    "machineId", machineId == null ? "NONE" : machineId.toString()),
                            null),
                    actor.userId(),
                    primaryRole(actor));
        }

        List<OpenPieceOperationsResponse.OpenedPieceOperationItem> items = new ArrayList<>(requestedIds.size());
        Set<UUID> newlyOpenedSet = Set.copyOf(newlyOpeningIds);
        for (UUID id : requestedIds) {
            OperatorExecutionRepository.PieceOperationExecutionRow row = rowById.get(id);
            if (newlyOpenedSet.contains(id)) {
                items.add(new OpenPieceOperationsResponse.OpenedPieceOperationItem(
                        row.id(),
                        row.pieceId(),
                        row.serialNumber(),
                        PieceOperationStatus.OPENED.name(),
                        machineId,
                        now,
                        actor.userId(),
                        row.version() + 1));
            } else {
                items.add(new OpenPieceOperationsResponse.OpenedPieceOperationItem(
                        row.id(),
                        row.pieceId(),
                        row.serialNumber(),
                        row.status(),
                        row.machineId(),
                        row.startedAt(),
                        row.startedBy(),
                        row.version()));
            }
        }

        OpenPieceOperationsResponse response = new OpenPieceOperationsResponse(
                entry.id(),
                entry.scId(),
                entry.scProductId(),
                entry.snapshotStepId(),
                entry.operationId(),
                machineId,
                newlyOpeningIds.size(),
                alreadyOpenedRows.size(),
                List.copyOf(items));

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serialize(response));
        }
        return response;
    }

    @Transactional(readOnly = true)
    public OperatorGridResponse getGrid(UUID entryId, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (entryId == null) {
            throw new ValidationException("entryId is required");
        }
        if (stepTolerancesReadPort == null) {
            throw new IllegalStateException("StepTolerancesReadPort is not available");
        }

        OperatorExecutionRepository.DailyPriorityEntryLockRow entry = repository
                .findDailyPriorityEntry(entryId)
                .orElseThrow(() -> new NotFoundException("Daily priority entry not found: " + entryId));
        validateActiveOwnEntry(entry, actor, "view operator grid for");

        List<ToleranceParameterResponse> parameters = stepTolerancesReadPort.getStepTolerances(entry.snapshotStepId());
        Map<UUID, String> kindByParamId = new HashMap<>(parameters.size());
        for (ToleranceParameterResponse param : parameters) {
            kindByParamId.put(param.parameterId(), param.kind());
        }

        List<OperatorExecutionRepository.PieceOperationExecutionRow> openedRows =
                repository.findOpenedPieceOperationsForDailyPriorityEntry(entryId);
        List<UUID> openedIds = new ArrayList<>(openedRows.size());
        for (OperatorExecutionRepository.PieceOperationExecutionRow op : openedRows) {
            openedIds.add(op.id());
        }
        List<OperatorExecutionRepository.OperatorValueRow> valueRows = openedIds.isEmpty()
                ? List.of()
                : repository.findOperatorValuesByPieceOperationIds(openedIds);

        Map<UUID, Map<UUID, OperatorExecutionRepository.OperatorValueRow>> valuesByOpAndParam = new HashMap<>();
        for (OperatorExecutionRepository.OperatorValueRow v : valueRows) {
            valuesByOpAndParam
                    .computeIfAbsent(v.pieceOperationId(), k -> new HashMap<>())
                    .put(v.stepParameterId(), v);
        }

        List<OperatorGridResponse.GridRow> gridRows = new ArrayList<>(openedRows.size());
        for (OperatorExecutionRepository.PieceOperationExecutionRow op : openedRows) {
            Map<UUID, OperatorExecutionRepository.OperatorValueRow> rowValues =
                    valuesByOpAndParam.getOrDefault(op.id(), Map.of());
            List<OperatorGridResponse.GridCell> cells = new ArrayList<>(parameters.size());
            for (ToleranceParameterResponse param : parameters) {
                OperatorExecutionRepository.OperatorValueRow v = rowValues.get(param.parameterId());
                if (v == null) {
                    cells.add(new OperatorGridResponse.GridCell(
                            param.parameterId(), null, null, null, null, null, null, null, null, null, null, null));
                } else {
                    ToleranceFlag flag = deriveToleranceFlag(kindByParamId.get(param.parameterId()), v.result());
                    cells.add(new OperatorGridResponse.GridCell(
                            param.parameterId(),
                            v.status(),
                            v.valNumeric(),
                            v.valBool(),
                            v.valText(),
                            v.valOptionCode(),
                            v.valOptionLabel(),
                            v.valFileId(),
                            v.result(),
                            flag,
                            v.updatedAt(),
                            v.updatedBy()));
                }
            }
            gridRows.add(new OperatorGridResponse.GridRow(
                    op.id(),
                    op.pieceId(),
                    op.serialNumber(),
                    op.status(),
                    op.machineId(),
                    op.startedAt(),
                    op.startedBy(),
                    op.version(),
                    List.copyOf(cells)));
        }

        String scNumber = null;
        String poNumber = null;
        String productName = null;
        String operationName = null;
        if (jdbc != null) {
            List<Map<String, Object>> meta = jdbc.queryForList("""
                    SELECT sh.sc_number,
                           COALESCE(pur.po_number, '') AS po_number,
                           pr.name AS product_name,
                           op.name AS operation_name
                    FROM daily_priority_entries d
                    JOIN sc_headers sh ON sh.id = d.sc_id
                    LEFT JOIN purchase_orders pur ON pur.id = sh.po_id
                    JOIN sc_products sp ON sp.id = d.sc_product_id AND sp.sc_id = d.sc_id
                    JOIN products pr ON pr.id = sp.product_id
                    JOIN operations op ON op.id = d.operation_id
                    WHERE d.id = :entryId
                    """, new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("entryId", entry.id()));
            if (!meta.isEmpty()) {
                Map<String, Object> m = meta.get(0);
                scNumber = Objects.toString(m.get("sc_number"), null);
                poNumber = Objects.toString(m.get("po_number"), null);
                productName = Objects.toString(m.get("product_name"), null);
                operationName = Objects.toString(m.get("operation_name"), null);
            }
        }

        return new OperatorGridResponse(
                entry.id(),
                entry.scId(),
                entry.scProductId(),
                entry.snapshotStepId(),
                entry.operationId(),
                scNumber,
                poNumber,
                productName,
                operationName,
                entry.targetQuantity(),
                parameters,
                List.copyOf(gridRows));
    }

    @Transactional
    public SaveOperatorGridResponse saveGrid(SaveOperatorGridRequest request, AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        if (request.entryId() == null) {
            throw new ValidationException("entryId is required");
        }
        if (request.rows() == null || request.rows().isEmpty()) {
            throw new ValidationException("rows must not be empty");
        }
        if (request.rows().size() > MAX_OPEN_BATCH) {
            throw new ValidationException("At most " + MAX_OPEN_BATCH + " piece operations may be saved in one request");
        }

        Map<UUID, Long> expectedVersions = new LinkedHashMap<>();
        int totalCells = 0;
        for (SaveOperatorGridRequest.RowInput row : request.rows()) {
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

        OperatorExecutionRepository.DailyPriorityEntryLockRow entry = repository
                .lockDailyPriorityEntry(request.entryId())
                .orElseThrow(() -> new NotFoundException("Daily priority entry not found: " + request.entryId()));
        validateActiveOwnEntry(entry, actor, "save values for");

        List<UUID> orderedOpIds = new ArrayList<>(expectedVersions.keySet());
        Map<UUID, OperatorExecutionRepository.PieceOperationGridRow> lockedById = validateGridPieceOperations(
                repository.lockPieceOperationsForGrid(orderedOpIds),
                orderedOpIds,
                entry,
                expectedVersions);

        Map<UUID, OperatorExecutionRepository.StepParameterSpecRow> specsByParamId =
                loadStepParameterSpecsMap(entry.snapshotStepId());
        Map<UUID, Map<String, String>> optionsByParamId = new HashMap<>();

        Instant now = Instant.now(clock);
        List<OperatorExecutionRepository.DraftValueUpsert> upserts = new ArrayList<>(totalCells);
        Set<UUID> modifiedOpIds = new LinkedHashSet<>();
        List<SaveOperatorGridResponse.SavedRowResult> responseRows = new ArrayList<>(request.rows().size());

        for (SaveOperatorGridRequest.RowInput row : request.rows()) {
            OperatorExecutionRepository.PieceOperationGridRow locked = lockedById.get(row.pieceOperationId());
            Set<UUID> seenParams = new LinkedHashSet<>();
            List<SaveOperatorGridResponse.SavedCellResult> savedCells = new ArrayList<>(row.cells().size());

            for (SaveOperatorGridRequest.CellInput cell : row.cells()) {
                if (cell.stepParameterId() == null) {
                    throw new ValidationException("stepParameterId is required");
                }
                if (!seenParams.add(cell.stepParameterId())) {
                    throw new ValidationException(
                            "Duplicate stepParameterId " + cell.stepParameterId()
                                    + " for piece operation " + row.pieceOperationId());
                }
                OperatorExecutionRepository.StepParameterSpecRow spec = specsByParamId.get(cell.stepParameterId());
                if (spec == null) {
                    throw new ValidationException(
                            "Step parameter does not belong to step: " + cell.stepParameterId());
                }

                ParsedCellValue parsed = parseAndValidateCellValue(spec, cell.value(), optionsByParamId);
                String result = evaluateResult(
                        spec, parsed.valNumeric(), parsed.valBool(), parsed.valText(), parsed.valOptionCode(), null);
                ToleranceFlag flag = deriveToleranceFlag(spec.kind(), result);

                upserts.add(new OperatorExecutionRepository.DraftValueUpsert(
                        UUID.randomUUID(),
                        locked.scId(),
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
                savedCells.add(new SaveOperatorGridResponse.SavedCellResult(spec.stepParameterId(), result, flag));
            }
            long nextVersion = modifiedOpIds.contains(locked.id()) ? locked.version() + 1 : locked.version();
            responseRows.add(new SaveOperatorGridResponse.SavedRowResult(
                    locked.id(), nextVersion, List.copyOf(savedCells)));
        }

        if (!upserts.isEmpty()) {
            List<UUID> modifiedList = List.copyOf(modifiedOpIds);
            repository.upsertDraftValues(upserts, actor.userId(), now);
            int bumped = repository.bumpPieceOperationVersions(modifiedList);
            if (bumped != modifiedList.size()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Concurrent modification while saving operator grid");
            }
            auditService.record(
                    new AuditEvent(
                            AuditAction.UPDATE,
                            "OPERATOR_VALUES_GRID",
                            entry.id().toString(),
                            entry.scId(),
                            null,
                            Map.of(
                                    "action", "BULK_DRAFT_SAVE",
                                    "pieceOperationCount", modifiedList.size(),
                                    "cellCount", upserts.size()),
                            null),
                    actor.userId(),
                    primaryRole(actor));
        }

        return new SaveOperatorGridResponse(
                entry.id(),
                modifiedOpIds.size(),
                upserts.size(),
                List.copyOf(responseRows));
    }

    @Transactional
    public SaveOperatorGridResponse applyToAll(ApplyToAllRequest request, AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        if (request.entryId() == null) {
            throw new ValidationException("entryId is required");
        }
        if (request.sourcePieceOperationId() == null) {
            throw new ValidationException("sourcePieceOperationId is required");
        }

        OperatorExecutionRepository.DailyPriorityEntryLockRow entry = repository
                .lockDailyPriorityEntry(request.entryId())
                .orElseThrow(() -> new NotFoundException("Daily priority entry not found: " + request.entryId()));
        validateActiveOwnEntry(entry, actor, "apply values for");

        Map<UUID, Long> targetVersions = new LinkedHashMap<>();
        boolean explicitTargets = request.targets() != null && !request.targets().isEmpty();
        if (explicitTargets) {
            if (request.targets().size() > MAX_OPEN_BATCH) {
                throw new ValidationException("At most " + MAX_OPEN_BATCH + " target piece operations allowed");
            }
            for (ApplyToAllRequest.TargetRowRef ref : request.targets()) {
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
            List<OperatorExecutionRepository.PieceOperationExecutionRow> allOpened =
                    repository.findOpenedPieceOperationsForEntry(entry.scProductId(), entry.snapshotStepId());
            for (OperatorExecutionRepository.PieceOperationExecutionRow op : allOpened) {
                if (!op.id().equals(request.sourcePieceOperationId())) {
                    targetVersions.put(op.id(), op.version());
                }
            }
        }

        List<UUID> idsToLock = new ArrayList<>(1 + targetVersions.size());
        idsToLock.add(request.sourcePieceOperationId());
        idsToLock.addAll(targetVersions.keySet());

        Map<UUID, OperatorExecutionRepository.PieceOperationGridRow> lockedById = validateGridPieceOperations(
                repository.lockPieceOperationsForGrid(idsToLock),
                idsToLock,
                entry,
                targetVersions);

        if (targetVersions.isEmpty()) {
            return new SaveOperatorGridResponse(entry.id(), 0, 0, List.of());
        }

        Map<UUID, OperatorExecutionRepository.StepParameterSpecRow> specsByParamId =
                loadStepParameterSpecsMap(entry.snapshotStepId());

        List<OperatorExecutionRepository.OperatorValueRow> existingValues =
                repository.findOperatorValuesByPieceOperationIds(idsToLock);
        Map<UUID, Map<UUID, OperatorExecutionRepository.OperatorValueRow>> valuesByOpAndParam = new HashMap<>();
        for (OperatorExecutionRepository.OperatorValueRow v : existingValues) {
            valuesByOpAndParam
                    .computeIfAbsent(v.pieceOperationId(), k -> new HashMap<>())
                    .put(v.stepParameterId(), v);
        }

        Map<UUID, OperatorExecutionRepository.OperatorValueRow> sourceValues =
                valuesByOpAndParam.getOrDefault(request.sourcePieceOperationId(), Map.of());

        List<OperatorExecutionRepository.OperatorValueRow> copyableSourceRows = new ArrayList<>();
        for (OperatorExecutionRepository.StepParameterSpecRow spec : specsByParamId.values()) {
            if (!COPYABLE_DATA_TYPES.contains(spec.dataType())) {
                continue; // Q25-22 Option A: skip SIGNATURE and IMAGE
            }
            OperatorExecutionRepository.OperatorValueRow src = sourceValues.get(spec.stepParameterId());
            if (src != null && hasAnyValue(src)) {
                copyableSourceRows.add(src);
            }
        }

        if (copyableSourceRows.isEmpty()) {
            return new SaveOperatorGridResponse(entry.id(), 0, 0, List.of());
        }

        Instant now = Instant.now(clock);
        List<OperatorExecutionRepository.DraftValueUpsert> upserts = new ArrayList<>();
        Set<UUID> modifiedTargetIds = new LinkedHashSet<>();
        List<SaveOperatorGridResponse.SavedRowResult> responseRows = new ArrayList<>(targetVersions.size());

        for (UUID targetId : targetVersions.keySet()) {
            OperatorExecutionRepository.PieceOperationGridRow targetOp = lockedById.get(targetId);
            Map<UUID, OperatorExecutionRepository.OperatorValueRow> targetExisting =
                    valuesByOpAndParam.getOrDefault(targetId, Map.of());
            List<SaveOperatorGridResponse.SavedCellResult> savedCells = new ArrayList<>();

            for (OperatorExecutionRepository.OperatorValueRow src : copyableSourceRows) {
                OperatorExecutionRepository.OperatorValueRow existing = targetExisting.get(src.stepParameterId());
                if (!request.overwrite() && existing != null && hasAnyValue(existing)) {
                    continue; // Q25-23 Option A: fill only empty cells unless overwrite=true
                }
                OperatorExecutionRepository.StepParameterSpecRow spec = specsByParamId.get(src.stepParameterId());
                String result = evaluateResult(
                        spec, src.valNumeric(), src.valBool(), src.valText(), src.valOptionCode(), null);
                ToleranceFlag flag = deriveToleranceFlag(spec.kind(), result);

                upserts.add(new OperatorExecutionRepository.DraftValueUpsert(
                        UUID.randomUUID(),
                        targetOp.scId(),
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
                savedCells.add(new SaveOperatorGridResponse.SavedCellResult(spec.stepParameterId(), result, flag));
            }

            long nextVersion = modifiedTargetIds.contains(targetId) ? targetOp.version() + 1 : targetOp.version();
            responseRows.add(new SaveOperatorGridResponse.SavedRowResult(
                    targetId, nextVersion, List.copyOf(savedCells)));
        }

        if (!upserts.isEmpty()) {
            List<UUID> modifiedList = List.copyOf(modifiedTargetIds);
            repository.upsertDraftValues(upserts, actor.userId(), now);
            int bumped = repository.bumpPieceOperationVersions(modifiedList);
            if (bumped != modifiedList.size()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Concurrent modification while applying values to targets");
            }
            auditService.record(
                    new AuditEvent(
                            AuditAction.UPDATE,
                            "OPERATOR_VALUES_GRID",
                            entry.id().toString(),
                            entry.scId(),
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

        return new SaveOperatorGridResponse(
                entry.id(),
                modifiedTargetIds.size(),
                upserts.size(),
                List.copyOf(responseRows));
    }

    public OperatorValueFileUploadResponse uploadValueFile(
            UUID entryId,
            UUID pieceOperationId,
            UUID stepParameterId,
            long version,
            MultipartFile file,
            AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (entryId == null || pieceOperationId == null || stepParameterId == null) {
            throw new ValidationException("entryId, pieceOperationId, and stepParameterId are required");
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
            // Pre-check entry scId for storage key; DB transaction re-locks and validates everything
            OperatorExecutionRepository.DailyPriorityEntryLockRow entryPreview = repository
                    .findDailyPriorityEntry(entryId)
                    .orElseThrow(() -> new NotFoundException("Daily priority entry not found: " + entryId));
            storageKey = StorageKeyBuilder.forOperatorValueFile(
                    entryPreview.scId(), pieceOperationId, validated.file().extension());

            putToStorage(storageKey, validated);
            uploadedToStorage = true;
            String finalStorageKey = storageKey;

            return transactionTemplate.execute(status -> {
                OperatorExecutionRepository.DailyPriorityEntryLockRow entry = repository
                        .lockDailyPriorityEntry(entryId)
                        .orElseThrow(() -> new NotFoundException("Daily priority entry not found: " + entryId));
                validateActiveOwnEntry(entry, actor, "upload file for");

                Map<UUID, OperatorExecutionRepository.PieceOperationGridRow> lockedById = validateGridPieceOperations(
                        repository.lockPieceOperationsForGrid(List.of(pieceOperationId)),
                        List.of(pieceOperationId),
                        entry,
                        Map.of(pieceOperationId, version));
                OperatorExecutionRepository.PieceOperationGridRow locked = lockedById.get(pieceOperationId);

                Map<UUID, OperatorExecutionRepository.StepParameterSpecRow> specsByParamId =
                        loadStepParameterSpecsMap(entry.snapshotStepId());
                OperatorExecutionRepository.StepParameterSpecRow spec = specsByParamId.get(stepParameterId);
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
                        entry.scId(),
                        finalStorageKey,
                        validated.file().sanitizedFilename(),
                        validated.file().normalizedContentType(),
                        validated.file().sizeBytes(),
                        validated.file().sha256Hex(),
                        now);

                repository.upsertDraftValues(
                        List.of(new OperatorExecutionRepository.DraftValueUpsert(
                                UUID.randomUUID(),
                                locked.scId(),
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
                            "Concurrent modification while saving uploaded file");
                }

                auditService.record(
                        new AuditEvent(
                                AuditAction.UPDATE,
                                "OPERATOR_VALUES_GRID",
                                entry.id().toString(),
                                entry.scId(),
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

                return new OperatorValueFileUploadResponse(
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
    public ReviewPieceOperationsResponse review(
            ReviewPieceOperationsRequest request,
            AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        if (request.entryId() == null) {
            throw new ValidationException("entryId is required");
        }
        List<UUID> effectivePieceOpIds = request.pieceOperationIds();
        if (effectivePieceOpIds == null || effectivePieceOpIds.isEmpty()) {
            effectivePieceOpIds = jdbc.queryForList("""
                    SELECT po.id
                    FROM piece_operations po
                    JOIN daily_priority_entries d ON d.id = po.daily_priority_entry_id
                    WHERE po.daily_priority_entry_id = :entryId
                      AND d.operator_id = :actorId
                      AND d.status = 'ACTIVE'
                      AND d.is_released = TRUE
                      AND d.priority_date <= :todayIst
                      AND po.status IN ('READY', 'OPENED', 'IN_PROGRESS')
                    ORDER BY po.id ASC
                    FOR UPDATE OF po SKIP LOCKED
                    """, new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                    .addValue("entryId", request.entryId())
                    .addValue("actorId", actor.userId())
                    .addValue("todayIst", java.sql.Date.valueOf(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")))), UUID.class);
            if (effectivePieceOpIds.isEmpty()) {
                throw new ValidationException("No ready or opened piece operations linked to this job entry");
            }
        }
        OpenPieceOperationsRequest effectiveRequest = new OpenPieceOperationsRequest(request.entryId(), effectivePieceOpIds);
        List<UUID> requestedIds = new ArrayList<>(new LinkedHashSet<>(effectiveRequest.pieceOperationIds()));
        if (requestedIds.size() > MAX_OPEN_BATCH) {
            throw new ValidationException("At most " + MAX_OPEN_BATCH + " piece operations may be reviewed in one request");
        }

        OperatorExecutionRepository.DailyPriorityEntryLockRow entry = repository
                .findDailyPriorityEntry(request.entryId())
                .orElseThrow(() -> new NotFoundException("Daily priority entry not found: " + request.entryId()));
        validateActiveOwnEntry(entry, actor, "review");

        Map<UUID, OperatorExecutionRepository.PieceOperationGridRow> rowById = validateGridPieceOperations(
                repository.findPieceOperationsForGrid(requestedIds),
                requestedIds,
                entry,
                Map.of());

        Map<UUID, OperatorExecutionRepository.StepParameterSpecRow> specsByParamId =
                loadStepParameterSpecsMap(entry.snapshotStepId());
        Map<UUID, Map<UUID, OperatorExecutionRepository.OperatorValueRow>> valuesByOpAndParam =
                loadOperatorValuesMap(requestedIds);

        List<ReviewPieceOperationsResponse.CompletePieceItem> complete = new ArrayList<>();
        List<ReviewPieceOperationsResponse.IncompletePieceItem> incomplete = new ArrayList<>();
        List<ReviewPieceOperationsResponse.FlaggedCellItem> flaggedCells = new ArrayList<>();
        int staticMismatchCount = 0;
        int outOfToleranceCount = 0;

        for (UUID id : requestedIds) {
            OperatorExecutionRepository.PieceOperationGridRow op = rowById.get(id);
            Map<UUID, OperatorExecutionRepository.OperatorValueRow> rowValues =
                    valuesByOpAndParam.getOrDefault(id, Map.of());
            List<ReviewPieceOperationsResponse.MissingParameterItem> missing =
                    findMissingRequiredParameters(specsByParamId, rowValues);

            if (missing.isEmpty()) {
                complete.add(new ReviewPieceOperationsResponse.CompletePieceItem(
                        op.id(), op.pieceId(), op.serialNumber(), op.version()));
            } else {
                incomplete.add(new ReviewPieceOperationsResponse.IncompletePieceItem(
                        op.id(), op.pieceId(), op.serialNumber(), op.version(), missing));
            }

            for (OperatorExecutionRepository.StepParameterSpecRow spec : specsByParamId.values()) {
                OperatorExecutionRepository.OperatorValueRow v = rowValues.get(spec.stepParameterId());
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
                    flaggedCells.add(new ReviewPieceOperationsResponse.FlaggedCellItem(
                            op.id(), spec.stepParameterId(), spec.code(), spec.name(), result, flag));
                }
            }
        }

        return new ReviewPieceOperationsResponse(
                entry.id(),
                List.copyOf(complete),
                List.copyOf(incomplete),
                staticMismatchCount,
                outOfToleranceCount,
                List.copyOf(flaggedCells));
    }

    @Transactional
    public SubmitPieceOperationsResponse submit(
            SubmitPieceOperationsRequest request,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        String trimmedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (trimmedKey.isEmpty()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
        if (request.entryId() == null) {
            throw new ValidationException("entryId is required");
        }
        if (request.pieceOperations() == null || request.pieceOperations().isEmpty()) {
            throw new ValidationException("pieceOperations must not be empty");
        }
        if (request.pieceOperations().size() > MAX_OPEN_BATCH) {
            throw new ValidationException("At most " + MAX_OPEN_BATCH + " piece operations may be submitted in one request");
        }

        Map<UUID, Long> expectedVersions = new LinkedHashMap<>();
        for (SubmitPieceOperationsRequest.SubmitRowRef ref : request.pieceOperations()) {
            if (ref.pieceOperationId() == null || ref.version() == null) {
                throw new ValidationException("pieceOperationId and version are required");
            }
            if (expectedVersions.put(ref.pieceOperationId(), ref.version()) != null) {
                throw new ValidationException("Duplicate pieceOperationId in request: " + ref.pieceOperationId());
            }
        }
        List<UUID> orderedOpIds = new ArrayList<>(expectedVersions.keySet());

        String scopedKey = sha256Hex(actor.userId() + ":PIECE_OP_SUBMIT:" + trimmedKey);
        StringBuilder hashInput = new StringBuilder(request.entryId().toString());
        for (SubmitPieceOperationsRequest.SubmitRowRef ref : request.pieceOperations()) {
            hashInput.append(':').append(ref.pieceOperationId()).append('@').append(ref.version());
        }
        String requestHash = sha256Hex(hashInput.toString());

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserializeSubmit(replay.get());
            }
        }

        OperatorExecutionRepository.DailyPriorityEntryLockRow entry = repository
                .lockDailyPriorityEntry(request.entryId())
                .orElseThrow(() -> new NotFoundException("Daily priority entry not found: " + request.entryId()));
        validateActiveOwnEntry(entry, actor, "submit values for");

        Map<UUID, OperatorExecutionRepository.PieceOperationGridRow> lockedById = validateGridPieceOperations(
                repository.lockPieceOperationsForGrid(orderedOpIds),
                orderedOpIds,
                entry,
                expectedVersions);

        Map<UUID, OperatorExecutionRepository.StepParameterSpecRow> specsByParamId =
                loadStepParameterSpecsMap(entry.snapshotStepId());
        Map<UUID, Map<UUID, OperatorExecutionRepository.OperatorValueRow>> valuesByOpAndParam =
                loadOperatorValuesMap(orderedOpIds);

        List<UUID> completeIds = new ArrayList<>();
        List<ReviewPieceOperationsResponse.IncompletePieceItem> incomplete = new ArrayList<>();
        List<OperatorExecutionRepository.SubmittedValueUpdate> updates = new ArrayList<>();
        List<OperatorExecutionRepository.PieceOperationEventInsert> events = new ArrayList<>();
        boolean hasBlankDrafts = false;
        Instant now = Instant.now(clock);

        for (UUID id : orderedOpIds) {
            OperatorExecutionRepository.PieceOperationGridRow op = lockedById.get(id);
            Map<UUID, OperatorExecutionRepository.OperatorValueRow> rowValues =
                    valuesByOpAndParam.getOrDefault(id, Map.of());
            List<ReviewPieceOperationsResponse.MissingParameterItem> missing =
                    findMissingRequiredParameters(specsByParamId, rowValues);

            if (!missing.isEmpty()) {
                if (orderedOpIds.size() == 1) {
                    String missingNames = missing.stream()
                            .map(item -> item.name())
                            .collect(Collectors.joining(", "));
                    throw new BusinessRuleException(
                            "Cannot submit piece " + op.serialNumber() + ": blank field(s): " + missingNames);
                }
                incomplete.add(new ReviewPieceOperationsResponse.IncompletePieceItem(
                        op.id(), op.pieceId(), op.serialNumber(), op.version(), missing));
                continue;
            }

            completeIds.add(id);
            for (OperatorExecutionRepository.StepParameterSpecRow spec : specsByParamId.values()) {
                OperatorExecutionRepository.OperatorValueRow v = rowValues.get(spec.stepParameterId());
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
                updates.add(new OperatorExecutionRepository.SubmittedValueUpdate(
                        op.id(),
                        spec.stepParameterId(),
                        judgedMin,
                        judgedMax,
                        judgedTarget,
                        result));
            }

            events.add(new OperatorExecutionRepository.PieceOperationEventInsert(
                    UUID.randomUUID(),
                    op.scId(),
                    op.pieceId(),
                    op.id(),
                    EVENT_OPERATOR_VALUES_SUBMITTED,
                    PieceOperationStatus.OPENED.name(),
                    PieceOperationStatus.QC_PENDING.name(),
                    actor.userId(),
                    now,
                    null));
        }

        List<SubmitPieceOperationsResponse.SubmittedPieceItem> submittedItems = new ArrayList<>(completeIds.size());
        if (!completeIds.isEmpty()) {
            if (hasBlankDrafts) {
                repository.deleteBlankOptionalDrafts(completeIds);
            }
            if (!updates.isEmpty()) {
                repository.markValuesSubmitted(updates, actor.userId(), now);
            }
            int transitioned = repository.markPieceOperationsSubmitted(completeIds, actor.userId(), now);
            if (transitioned != completeIds.size()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Concurrent modification while submitting piece operations");
            }
            repository.insertPieceEvents(events);

            auditService.record(
                    new AuditEvent(
                            AuditAction.STATUS_CHANGE,
                            "PIECE_OPERATION",
                            entry.id().toString(),
                            entry.scId(),
                            Map.of("status", PieceOperationStatus.OPENED.name()),
                            Map.of(
                                    "status", PieceOperationStatus.QC_PENDING.name(),
                                    "submittedCount", completeIds.size(),
                                    "incompleteCount", incomplete.size(),
                                    "pieceOperationIds", completeIds),
                            null),
                    actor.userId(),
                    primaryRole(actor));

            for (UUID id : completeIds) {
                OperatorExecutionRepository.PieceOperationGridRow op = lockedById.get(id);
                submittedItems.add(new SubmitPieceOperationsResponse.SubmittedPieceItem(
                        op.id(),
                        op.pieceId(),
                        op.serialNumber(),
                        PieceOperationStatus.QC_PENDING.name(),
                        op.version() + 1,
                        now,
                        actor.userId()));
            }
        }

        SubmitPieceOperationsResponse response = new SubmitPieceOperationsResponse(
                entry.id(),
                submittedItems.size(),
                incomplete.size(),
                List.copyOf(submittedItems),
                List.copyOf(incomplete));

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serializeSubmit(response));
        }
        return response;
    }

    private Map<UUID, Map<UUID, OperatorExecutionRepository.OperatorValueRow>> loadOperatorValuesMap(
            List<UUID> pieceOperationIds) {
        List<OperatorExecutionRepository.OperatorValueRow> existingValues =
                repository.findOperatorValuesByPieceOperationIds(pieceOperationIds);
        Map<UUID, Map<UUID, OperatorExecutionRepository.OperatorValueRow>> map = new HashMap<>();
        for (OperatorExecutionRepository.OperatorValueRow v : existingValues) {
            map.computeIfAbsent(v.pieceOperationId(), k -> new HashMap<>())
                    .put(v.stepParameterId(), v);
        }
        return map;
    }

    private static List<ReviewPieceOperationsResponse.MissingParameterItem> findMissingRequiredParameters(
            Map<UUID, OperatorExecutionRepository.StepParameterSpecRow> specsByParamId,
            Map<UUID, OperatorExecutionRepository.OperatorValueRow> rowValues) {
        List<ReviewPieceOperationsResponse.MissingParameterItem> missing = new ArrayList<>();
        for (OperatorExecutionRepository.StepParameterSpecRow spec : specsByParamId.values()) {
            OperatorExecutionRepository.OperatorValueRow v = rowValues.get(spec.stepParameterId());
            if (v == null || !hasAnyValue(v)) {
                missing.add(new ReviewPieceOperationsResponse.MissingParameterItem(
                        spec.stepParameterId(), spec.code(), spec.name(), spec.dataType()));
            }
        }
        return List.copyOf(missing);
    }

    private String serializeSubmit(SubmitPieceOperationsResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize submit response", ex);
        }
    }

    private SubmitPieceOperationsResponse deserializeSubmit(String json) {
        try {
            return objectMapper.readValue(json, SubmitPieceOperationsResponse.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize cached submit response", ex);
        }
    }

    private void validateActiveOwnEntry(
            OperatorExecutionRepository.DailyPriorityEntryLockRow entry,
            AuthenticatedUser actor,
            String actionLabel) {
        if (!DailyPriorityStatus.ACTIVE.name().equals(entry.status())) {
            throw new BusinessRuleException("Daily priority entry is not ACTIVE (status: " + entry.status() + ")");
        }
        if (!entry.isReleased()) {
            throw new BusinessRuleException("This job has not been released yet and cannot be opened or saved.");
        }
        if (entry.priorityDate() != null
                && entry.priorityDate().isAfter(java.time.LocalDate.now(clock.withZone(java.time.ZoneId.of("Asia/Kolkata"))))) {
            throw new BusinessRuleException(
                    "This job is scheduled for release on " + entry.priorityDate() + " and is not available yet.");
        }
        if (!entry.operatorId().equals(actor.userId())) {
            throw new AccessDeniedException("Operators may only " + actionLabel + " their own daily priority entries");
        }
        if (!"ACTIVE".equals(entry.scStatus())) {
            throw new BusinessRuleException("Size Card is not ACTIVE (status: " + entry.scStatus() + ")");
        }
    }

    private Map<UUID, OperatorExecutionRepository.PieceOperationGridRow> validateGridPieceOperations(
            List<OperatorExecutionRepository.PieceOperationGridRow> lockedRows,
            List<UUID> orderedIds,
            OperatorExecutionRepository.DailyPriorityEntryLockRow entry,
            Map<UUID, Long> expectedVersions) {
        Map<UUID, OperatorExecutionRepository.PieceOperationGridRow> rowById = new LinkedHashMap<>();
        for (OperatorExecutionRepository.PieceOperationGridRow row : lockedRows) {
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
            OperatorExecutionRepository.PieceOperationGridRow row = rowById.get(id);
            if (!entry.scId().equals(row.scId())
                    || !entry.snapshotStepId().equals(row.snapshotStepId())
                    || (row.scProductId() != null && !entry.scProductId().equals(row.scProductId()))
                    || !entry.id().equals(row.dailyPriorityEntryId())) {
                throw new BusinessRuleException("Piece operation " + id + " does not belong to daily priority entry");
            }
            if (row.submittedAt() != null || SUBMITTED_OP_STATUSES.contains(row.status())) {
                throw new BusinessRuleException(
                        "Piece operation " + id + " is already SUBMITTED and cannot be edited");
            }
            if (!PieceOperationStatus.OPENED.name().equals(row.status())
                    && !"IN_PROGRESS".equals(row.status())) {
                throw new BusinessRuleException(
                        "Piece operation " + id + " is not OPENED or IN_PROGRESS (status: " + row.status() + ")");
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

    private Map<UUID, OperatorExecutionRepository.StepParameterSpecRow> loadStepParameterSpecsMap(UUID snapshotStepId) {
        List<OperatorExecutionRepository.StepParameterSpecRow> specs = repository.findStepParameterSpecs(snapshotStepId);
        Map<UUID, OperatorExecutionRepository.StepParameterSpecRow> map = new LinkedHashMap<>(specs.size());
        for (OperatorExecutionRepository.StepParameterSpecRow spec : specs) {
            map.put(spec.stepParameterId(), spec);
        }
        return map;
    }

    private ParsedCellValue parseAndValidateCellValue(
            OperatorExecutionRepository.StepParameterSpecRow spec,
            JsonNode value,
            Map<UUID, Map<String, String>> optionsCache) {
        if (value == null || value.isNull() || (value.isString() && value.asString().isBlank())) {
            return ParsedCellValue.EMPTY;
        }
        return switch (spec.dataType()) {
            case "NUMERIC" -> {
                if (!value.isNumber()) {
                    throw new ValidationException(
                            "Parameter " + spec.code() + " expects NUMERIC value");
                }
                yield new ParsedCellValue(value.decimalValue(), null, null, null, null);
            }
            case "YES_NO" -> {
                if (!value.isBoolean()) {
                    throw new ValidationException(
                            "Parameter " + spec.code() + " expects YES_NO boolean value");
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
                    throw new ValidationException(
                            "Parameter " + spec.code() + " expects TEXT string value");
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

    static String evaluateResult(
            OperatorExecutionRepository.StepParameterSpecRow spec,
            BigDecimal valNumeric,
            Boolean valBool,
            String valText,
            String valOptionCode,
            UUID valFileId) {
        if (valNumeric == null && valBool == null && valText == null && valOptionCode == null && valFileId == null) {
            return null;
        }
        if ("TEXT".equals(spec.dataType())
                || "SIGNATURE".equals(spec.dataType())
                || "IMAGE".equals(spec.dataType())) {
            return "NA";
        }
        if ("STATIC".equals(spec.kind())) {
            return switch (spec.dataType()) {
                case "NUMERIC" -> spec.expectedNumeric() != null && valNumeric != null
                        && valNumeric.compareTo(spec.expectedNumeric()) == 0 ? "PASS" : "FAIL";
                case "YES_NO" -> spec.expectedBool() != null && spec.expectedBool().equals(valBool)
                        ? "PASS" : "FAIL";
                case "SINGLE_SELECT" -> spec.expectedOptionCode() != null
                        && spec.expectedOptionCode().equals(valOptionCode) ? "PASS" : "FAIL";
                default -> "FAIL";
            };
        }
        if ("DYNAMIC".equals(spec.kind()) && "NUMERIC".equals(spec.dataType())) {
            if (valNumeric == null || (spec.minValue() == null && spec.maxValue() == null)) {
                return "NA";
            }
            boolean geMin = spec.minValue() == null || valNumeric.compareTo(spec.minValue()) >= 0;
            boolean leMax = spec.maxValue() == null || valNumeric.compareTo(spec.maxValue()) <= 0;
            return (geMin && leMax) ? "PASS" : "FAIL";
        }
        return "NA";
    }

    static ToleranceFlag deriveToleranceFlag(String kind, String result) {
        if (!"FAIL".equals(result)) {
            return null;
        }
        if ("STATIC".equals(kind)) {
            return ToleranceFlag.STATIC_MISMATCH;
        }
        if ("DYNAMIC".equals(kind)) {
            return ToleranceFlag.OUT_OF_TOLERANCE;
        }
        return null;
    }

    private static boolean hasAnyValue(OperatorExecutionRepository.OperatorValueRow row) {
        return row.valNumeric() != null
                || row.valBool() != null
                || row.valText() != null
                || row.valOptionCode() != null
                || row.valFileId() != null;
    }

    private BufferedValidatedFile validateAndBufferImage(MultipartFile file, long maxBytes) {
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("velan-opval-", ".tmp");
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
            throw new IllegalStateException("Failed to buffer uploaded file", ex);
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
            throw new IllegalStateException("Failed to read buffered file for upload", ex);
        }
    }

    private void compensatingDelete(String storageKey) {
        try {
            fileStorage.delete(storageKey);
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

    private static String label(OperatorExecutionRepository.PieceOperationExecutionRow row) {
        return row.serialNumber() != null ? row.serialNumber() + " (" + row.id() + ")" : row.id().toString();
    }

    private static String primaryRole(AuthenticatedUser actor) {
        return actor.roles() != null && !actor.roles().isEmpty() ? actor.roles().getFirst() : null;
    }

    private String serialize(OpenPieceOperationsResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize open response", ex);
        }
    }

    private OpenPieceOperationsResponse deserialize(String json) {
        try {
            return objectMapper.readValue(json, OpenPieceOperationsResponse.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize cached open response", ex);
        }
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
