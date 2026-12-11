package com.velan.production.quality.internal.application;

import com.velan.production.execution.api.CompletionRecalculationPort;
import com.velan.production.quality.api.ReleaseReplacementCommand;
import com.velan.production.quality.api.ReleaseReplacementResult;
import com.velan.production.quality.internal.domain.ReplacementReleasePort;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Transactional application service for releasing 1 to 150 replacement pieces
 * from {@code AWAITING_REPLACEMENT_RELEASE} to {@code IN_PRODUCTION}.
 */
@Service
public class ReplacementReleaseService {

    public static final String PERMISSION_REPLACEMENT_PIECE_RELEASE = "REPLACEMENT_PIECE_RELEASE";

    private final ReplacementReleasePort releasePort;
    private final PermissionService permissionService;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired(required = false)
    private CompletionRecalculationPort completionRecalculationPort;

    @Autowired
    public ReplacementReleaseService(
            ReplacementReleasePort releasePort,
            ObjectProvider<PermissionService> permissionServiceProvider,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                releasePort,
                permissionServiceProvider != null ? permissionServiceProvider.getIfAvailable() : null,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public ReplacementReleaseService(
            ReplacementReleasePort releasePort,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.releasePort = Objects.requireNonNull(releasePort, "releasePort must not be null");
        this.permissionService = permissionService;
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public List<ReleaseReplacementResult> releaseBulk(
            ReleaseReplacementCommand command,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        if (permissionService != null && !permissionService.has(PERMISSION_REPLACEMENT_PIECE_RELEASE)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_REPLACEMENT_PIECE_RELEASE);
        }
        String trimmedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (trimmedKey.isEmpty()) {
            throw new ValidationException("Idempotency-Key header is required");
        }

        StringBuilder hashInput = new StringBuilder();
        for (UUID id : command.pieceIds()) {
            hashInput.append(id).append(';');
        }
        hashInput.append(command.note() == null ? "" : command.note());

        String scopedKey = QcExecutionSupport.sha256Hex(actor.userId() + ":QC_REPL_RELEASE:" + trimmedKey);
        String requestHash = QcExecutionSupport.sha256Hex(hashInput.toString());

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserialize(replay.get());
            }
        }

        Instant now = Instant.now(clock);
        List<ReleaseReplacementResult> results = releasePort.releaseBulk(command, actor.userId(), now);
        if (completionRecalculationPort != null) {
            List<UUID> pieceIds = results.stream()
                    .map(ReleaseReplacementResult::pieceId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            completionRecalculationPort.recalculateForPieces(pieceIds, actor.userId());
        }

        List<String> pieceIds = results.stream().map(r -> r.pieceId().toString()).toList();
        List<String> opIds = results.stream().map(r -> r.readiedPieceOperationId().toString()).toList();
        auditService.record(new AuditEvent(
                AuditAction.STATUS_CHANGE,
                "REPLACEMENT_PIECE",
                results.size() == 1 ? results.get(0).pieceId().toString() : "BATCH:" + results.size(),
                actor.userId(),
                Map.of("status", "AWAITING_REPLACEMENT_RELEASE"),
                Map.of(
                        "status", "IN_PRODUCTION",
                        "pieceIds", pieceIds,
                        "readiedPieceOperationIds", opIds),
                command.note() != null ? command.note() : "Released replacement piece(s) (" + results.size() + ")"));

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serialize(results));
        }
        return results;
    }

    private String serialize(List<ReleaseReplacementResult> results) {
        try {
            return objectMapper.writeValueAsString(results);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize ReleaseReplacementResult list", e);
        }
    }

    private List<ReleaseReplacementResult> deserialize(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<List<ReleaseReplacementResult>>() {});
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to deserialize ReleaseReplacementResult list", e);
        }
    }
}
