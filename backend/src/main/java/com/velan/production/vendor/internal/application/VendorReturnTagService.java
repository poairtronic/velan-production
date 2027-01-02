package com.velan.production.vendor.internal.application;

import com.velan.production.quality.api.VendorReturnQcPort;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.vendor.internal.domain.InwardCommand;
import com.velan.production.vendor.internal.domain.VendorDcRepository;
import com.velan.production.vendor.internal.domain.VendorDcTracker;
import com.velan.production.vendor.internal.domain.VendorDcValidator;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class VendorReturnTagService {

    public static final String PERMISSION_VENDOR_RETURN_TAG = "VENDOR_RETURN_TAG";
    public static final String SOURCE_MANUAL_DC_INWARD = "MANUAL_DC_INWARD";

    private final VendorDcRepository repository;
    private final VendorReturnQcPort vendorReturnQcPort;
    private final AuditService auditService;
    private final PermissionService permissionService;
    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public VendorReturnTagService(
            VendorDcRepository repository,
            VendorReturnQcPort vendorReturnQcPort,
            AuditService auditService,
            PermissionService permissionService,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            ObjectMapper objectMapper) {
        this(
                repository,
                vendorReturnQcPort,
                auditService,
                permissionService,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                objectMapper,
                Clock.systemUTC());
    }

    public VendorReturnTagService(
            VendorDcRepository repository,
            VendorReturnQcPort vendorReturnQcPort,
            AuditService auditService,
            PermissionService permissionService,
            Clock clock) {
        this(repository, vendorReturnQcPort, auditService, permissionService, null, null, clock);
    }

    public VendorReturnTagService(
            VendorDcRepository repository,
            VendorReturnQcPort vendorReturnQcPort,
            AuditService auditService,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.vendorReturnQcPort = Objects.requireNonNull(vendorReturnQcPort, "vendorReturnQcPort must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.permissionService = permissionService;
        this.idempotencyService = idempotencyService;
        this.objectMapper = objectMapper;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public VendorDcTracker inwardAndTag(InwardCommand command, String idempotencyKey, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_VENDOR_RETURN_TAG)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_VENDOR_RETURN_TAG);
        }
        VendorDcValidator.validateInward(command);
        return VendorDcIdempotencySupport.executeIdempotent(
                idempotencyService,
                objectMapper,
                actor.userId(),
                "VENDOR_DC_INWARD:" + command.dcId(),
                idempotencyKey,
                command,
                () -> inward(command, actor));
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private VendorMarkDcLinkService vendorMarkDcLinkService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.velan.production.vendor.internal.infrastructure.InwardReceiptRepository inwardReceiptRepository;

    @Transactional
    public VendorDcTracker inward(InwardCommand command, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_VENDOR_RETURN_TAG)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_VENDOR_RETURN_TAG);
        }
        VendorDcValidator.validateInward(command);

        Instant now = Instant.now(clock);
        VendorDcRepository.TagResult tagged = repository.tagReturningOps(
                command.dcId(), command.pieceIds(), actor.userId(), now);
        if (vendorMarkDcLinkService != null) {
            vendorMarkDcLinkService.recordInward(command.dcId(), tagged.taggedPieceOperationIds().size());
        }

        UUID receiptId = null;
        if (inwardReceiptRepository != null && command.receiptMetadata() != null) {
            receiptId = inwardReceiptRepository.recordReceipt(
                    command.dcId(), command.pieceIds(), command.receiptMetadata(), actor.userId(), now);
        }

        vendorReturnQcPort.markReturned(
                tagged.taggedPieceOperationIds(),
                SOURCE_MANUAL_DC_INWARD,
                actor.userId(),
                now);

        VendorDcTracker dc = tagged.tracker();
        Map<String, Object> auditAfter = new java.util.LinkedHashMap<>();
        auditAfter.put("dcNumber", dc.dcNumber());
        auditAfter.put("status", dc.status().name());
        auditAfter.put("quantityReceived", dc.quantityReceived());
        auditAfter.put("pieceIds", command.pieceIds());
        auditAfter.put("pieceOperationIds", tagged.taggedPieceOperationIds());
        if (receiptId != null) {
            auditAfter.put("inwardReceiptId", receiptId);
            auditAfter.put("vendorChallanNumber", command.receiptMetadata().vendorChallanNumber());
            auditAfter.put("receiptCondition", command.receiptMetadata().receiptCondition().name());
        }
        auditService.recordBatch(
                List.of(new AuditEvent(
                        AuditAction.UPDATE,
                        "VENDOR_DC_TRACKER",
                        dc.id().toString(),
                        dc.scId(),
                        Map.of(),
                        auditAfter,
                        "Manual vendor DC inward")),
                actor.userId(),
                actor.roles() == null || actor.roles().isEmpty() ? null : actor.roles().getFirst());

        return dc;
    }
}
