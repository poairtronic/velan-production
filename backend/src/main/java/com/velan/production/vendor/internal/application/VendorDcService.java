package com.velan.production.vendor.internal.application;

import com.velan.production.execution.api.CompletionRecalculationPort;
import com.velan.production.execution.api.SizeCardDeliveredGuard;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.CreateDcCommand;
import com.velan.production.vendor.internal.domain.ShortCloseCommand;
import com.velan.production.vendor.internal.domain.VendorDcRepository;
import com.velan.production.vendor.internal.domain.VendorDcTracker;
import com.velan.production.vendor.internal.domain.VendorDcValidator;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class VendorDcService {

    public static final String PERMISSION_VENDOR_DC_MANAGE = "VENDOR_DC_MANAGE";

    private final VendorDcRepository repository;
    private final AuditService auditService;
    private final PermissionService permissionService;
    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;
    private final boolean vendorDcLive;
    private final Clock clock;

    @Autowired(required = false)
    private CompletionRecalculationPort completionRecalculationPort;

    @Autowired(required = false)
    private SizeCardDeliveredGuard sizeCardDeliveredGuard;

    @Autowired(required = false)
    private VendorMarkDcLinkService vendorMarkDcLinkService;

    @Value("${app.integration.rm.vendor-request-enabled:false}")
    private boolean vendorRequestEnabled;

    @Autowired
    public VendorDcService(
            VendorDcRepository repository,
            AuditService auditService,
            PermissionService permissionService,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            ObjectMapper objectMapper,
            @Value("${app.integration.rm.vendor-dc-live:false}") boolean vendorDcLive) {
        this(
                repository,
                auditService,
                permissionService,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                objectMapper,
                vendorDcLive,
                Clock.systemUTC());
    }

    public VendorDcService(
            VendorDcRepository repository,
            AuditService auditService,
            PermissionService permissionService,
            boolean vendorDcLive,
            Clock clock) {
        this(repository, auditService, permissionService, null, null, vendorDcLive, clock);
    }

    public VendorDcService(
            VendorDcRepository repository,
            AuditService auditService,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            ObjectMapper objectMapper,
            boolean vendorDcLive,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.permissionService = permissionService;
        this.idempotencyService = idempotencyService;
        this.objectMapper = objectMapper;
        this.vendorDcLive = vendorDcLive;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public boolean isVendorDcLive() {
        return vendorDcLive;
    }

    @Transactional
    public VendorDcTracker create(CreateDcCommand command, String idempotencyKey, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_VENDOR_DC_MANAGE)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_VENDOR_DC_MANAGE);
        }
        VendorDcValidator.validateCreate(command);
        if (sizeCardDeliveredGuard != null) {
            sizeCardDeliveredGuard.assertNotDelivered(command.scId());
        }
        return VendorDcIdempotencySupport.executeIdempotent(
                idempotencyService,
                objectMapper,
                actor.userId(),
                "VENDOR_DC_CREATE",
                idempotencyKey,
                command,
                () -> create(command, actor));
    }

    @Transactional
    public VendorDcTracker create(CreateDcCommand command, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_VENDOR_DC_MANAGE)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_VENDOR_DC_MANAGE);
        }
        if (vendorRequestEnabled) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Manual vendor DC creation is disabled while VENDOR_REQUEST_ENABLED is ON");
        }
        if (vendorDcLive) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Manual vendor DC creation is disabled while RM vendor-dc feed is LIVE");
        }
        VendorDcValidator.validateCreate(command);
        if (sizeCardDeliveredGuard != null) {
            sizeCardDeliveredGuard.assertNotDelivered(command.scId());
        }

        Instant now = Instant.now(clock);
        VendorDcTracker created = repository.create(command, actor.userId(), now);

        auditService.record(
                new AuditEvent(
                        AuditAction.CREATE,
                        "VENDOR_DC_TRACKER",
                        created.id().toString(),
                        created.scId(),
                        Map.of(),
                        Map.of(
                                "scProductId", created.scProductId(),
                                "snapshotStepId", created.snapshotStepId(),
                                "vendorId", created.vendorId(),
                                "dcNumber", created.dcNumber(),
                                "quantitySent", created.quantitySent(),
                                "status", created.status().name(),
                                "source", created.source().name()),
                        "Created manual vendor DC"),
                actor.userId(),
                primaryRole(actor));

        if (vendorMarkDcLinkService != null) {
            vendorMarkDcLinkService.linkDcToMarks(
                    created.id(), created.scProductId(), created.snapshotStepId(), created.vendorId(), created.quantitySent());
        }
        return created;
    }

    @Transactional
    public VendorDcTracker shortClose(ShortCloseCommand command, String idempotencyKey, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_VENDOR_DC_MANAGE)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_VENDOR_DC_MANAGE);
        }
        VendorDcValidator.validateShortClose(command);
        return VendorDcIdempotencySupport.executeIdempotent(
                idempotencyService,
                objectMapper,
                actor.userId(),
                "VENDOR_DC_SHORT_CLOSE:" + command.dcId(),
                idempotencyKey,
                command,
                () -> shortClose(command, actor));
    }

    @Transactional
    public VendorDcTracker shortClose(ShortCloseCommand command, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_VENDOR_DC_MANAGE)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_VENDOR_DC_MANAGE);
        }
        VendorDcValidator.validateShortClose(command);
        String trimmedReason = VendorDcValidator.requireValidReason(command.reason());

        Instant now = Instant.now(clock);
        VendorDcTracker closed = repository.close(
                command.dcId(), VendorDcStatus.SHORT_CLOSED, trimmedReason, actor.userId(), now);
        if (vendorMarkDcLinkService != null) {
            vendorMarkDcLinkService.shortCloseDcLinks(closed.id());
        }

        auditService.record(
                new AuditEvent(
                        AuditAction.STATUS_CHANGE,
                        "VENDOR_DC_TRACKER",
                        closed.id().toString(),
                        closed.scId(),
                        Map.of("status", "OPEN"),
                        Map.of(
                                "status", VendorDcStatus.SHORT_CLOSED.name(),
                                "quantitySent", closed.quantitySent(),
                                "quantityReceived", closed.quantityReceived()),
                        trimmedReason),
                actor.userId(),
                primaryRole(actor));

        if (completionRecalculationPort != null && closed.scId() != null) {
            completionRecalculationPort.recalculateForSizeCards(java.util.List.of(closed.scId()), actor.userId());
        }

        return closed;
    }

    private static String primaryRole(AuthenticatedUser actor) {
        return actor.roles() != null && !actor.roles().isEmpty()
                ? actor.roles().iterator().next()
                : null;
    }
}
