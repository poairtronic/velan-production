package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.OpenPieceOperationsRequest;
import com.velan.production.execution.api.OpenPieceOperationsResponse;
import com.velan.production.execution.internal.domain.DailyPriorityStatus;
import com.velan.production.execution.internal.domain.OperatorExecutionRepository;
import com.velan.production.execution.internal.domain.PieceOperationStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Service
public class OperatorExecutionService {

    public static final int MAX_OPEN_BATCH = 150;
    private static final Set<String> ALLOWED_PIECE_STATUSES = Set.of(
            "IN_PRODUCTION",
            "IN_PRODUCTION_REWORK",
            "IN_PRODUCTION_EXTRA_PROCESS");

    private final OperatorExecutionRepository repository;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public OperatorExecutionService(
            OperatorExecutionRepository repository,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                repository,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public OperatorExecutionService(
            OperatorExecutionRepository repository,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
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
        if (request.pieceOperationIds() == null || request.pieceOperationIds().isEmpty()) {
            throw new ValidationException("pieceOperationIds must not be empty");
        }
        List<UUID> requestedIds = new ArrayList<>(new LinkedHashSet<>(request.pieceOperationIds()));
        if (requestedIds.size() > MAX_OPEN_BATCH) {
            throw new ValidationException("At most " + MAX_OPEN_BATCH + " piece operations may be opened in one request");
        }

        String scopedKey = sha256Hex(actor.userId() + ":PIECE_OP_OPEN:" + trimmedKey);
        String requestHash = sha256Hex(request.entryId() + ":" + requestedIds.stream()
                .map(UUID::toString)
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
