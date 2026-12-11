package com.velan.production.vendor.internal.application;

import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VendorDcService {

    public static final String PERMISSION_VENDOR_DC_MANAGE = "VENDOR_DC_MANAGE";

    private final VendorDcRepository repository;
    private final AuditService auditService;
    private final PermissionService permissionService;
    private final boolean vendorDcLive;
    private final Clock clock;

    @Autowired
    public VendorDcService(
            VendorDcRepository repository,
            AuditService auditService,
            PermissionService permissionService,
            @Value("${app.integration.rm.vendor-dc-live:false}") boolean vendorDcLive) {
        this(repository, auditService, permissionService, vendorDcLive, Clock.systemUTC());
    }

    public VendorDcService(
            VendorDcRepository repository,
            AuditService auditService,
            PermissionService permissionService,
            boolean vendorDcLive,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.permissionService = permissionService;
        this.vendorDcLive = vendorDcLive;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public boolean isVendorDcLive() {
        return vendorDcLive;
    }

    @Transactional
    public VendorDcTracker create(CreateDcCommand command, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_VENDOR_DC_MANAGE)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_VENDOR_DC_MANAGE);
        }
        if (vendorDcLive) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Manual vendor DC creation is disabled while RM vendor-dc feed is LIVE");
        }
        VendorDcValidator.validateCreate(command);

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

        return created;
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

        return closed;
    }

    private static String primaryRole(AuthenticatedUser actor) {
        return actor.roles() != null && !actor.roles().isEmpty()
                ? actor.roles().iterator().next()
                : null;
    }
}
