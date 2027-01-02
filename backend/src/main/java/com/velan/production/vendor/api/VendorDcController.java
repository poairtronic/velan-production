package com.velan.production.vendor.api;

import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.vendor.api.VendorDcDtos.CreateVendorDcRequest;
import com.velan.production.vendor.api.VendorDcDtos.DismissAttentionRequest;
import com.velan.production.vendor.api.VendorDcDtos.InwardCandidatesResponse;
import com.velan.production.vendor.api.VendorDcDtos.InwardVendorDcRequest;
import com.velan.production.vendor.api.VendorDcDtos.LinkScRequest;
import com.velan.production.vendor.api.VendorDcDtos.PickStepRequest;
import com.velan.production.vendor.api.VendorDcDtos.ProductVendorStatusResponse;
import com.velan.production.vendor.api.VendorDcDtos.ResolveAttentionResponse;
import com.velan.production.vendor.api.VendorDcDtos.ShortCloseVendorDcRequest;
import com.velan.production.vendor.api.VendorDcDtos.SplitSetRequest;
import com.velan.production.vendor.api.VendorDcDtos.VendorAttentionResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcDetailResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcPageResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcResponse;
import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.application.RmVendorDcResolveService;
import com.velan.production.vendor.internal.application.VendorDcReadService;
import com.velan.production.vendor.internal.application.VendorDcService;
import com.velan.production.vendor.internal.application.VendorReturnTagService;
import com.velan.production.vendor.internal.domain.CreateDcCommand;
import com.velan.production.vendor.internal.domain.InwardCommand;
import com.velan.production.vendor.internal.domain.ShortCloseCommand;
import com.velan.production.vendor.internal.domain.VendorDcTracker;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Vendor DCs", description = "Manual vendor DC creation, short-close, inward serial tagging, and tracking views")
public class VendorDcController {

    private final VendorDcService vendorDcService;
    private final VendorReturnTagService vendorReturnTagService;
    private final VendorDcReadService readService;
    private final RmVendorDcResolveService resolveService;

    @org.springframework.beans.factory.annotation.Autowired
    public VendorDcController(
            VendorDcService vendorDcService,
            VendorReturnTagService vendorReturnTagService,
            VendorDcReadService readService,
            org.springframework.beans.factory.ObjectProvider<RmVendorDcResolveService> resolveServiceProvider) {
        this.vendorDcService = vendorDcService;
        this.vendorReturnTagService = vendorReturnTagService;
        this.readService = readService;
        this.resolveService = resolveServiceProvider != null ? resolveServiceProvider.getIfAvailable() : null;
    }

    public VendorDcController(
            VendorDcService vendorDcService,
            VendorReturnTagService vendorReturnTagService,
            VendorDcReadService readService) {
        this.vendorDcService = vendorDcService;
        this.vendorReturnTagService = vendorReturnTagService;
        this.readService = readService;
        this.resolveService = null;
    }

    @PostMapping("/vendor-dcs")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Admin-only manual vendor DC tracker creation")
    public VendorDcResponse create(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) CreateVendorDcRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new BusinessRuleException("Request body is required");
        }
        CreateDcCommand command = new CreateDcCommand(
                request.scId(),
                request.scProductId(),
                request.snapshotStepId(),
                request.vendorId(),
                request.dcNumber(),
                request.quantitySent() == null ? 0 : request.quantitySent());
        return executeMappingValidation(() -> toResponse(vendorDcService.create(command, idempotencyKey, actor)));
    }

    @PostMapping("/vendor-dcs/{dcId}/short-close")
    @PreAuthorize("@permissions.has('VENDOR_DC_MANAGE')")
    @Operation(summary = "Short-close an open vendor DC tracker with mandatory reason")
    public VendorDcResponse shortClose(
            @PathVariable UUID dcId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) ShortCloseVendorDcRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new BusinessRuleException("Request body is required");
        }
        return executeMappingValidation(() ->
                toResponse(vendorDcService.shortClose(new ShortCloseCommand(dcId, request.reason()), idempotencyKey, actor)));
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.velan.production.vendor.internal.infrastructure.InwardReceiptRepository inwardReceiptRepository;

    @PostMapping("/vendor-dcs/{dcId}/inward")
    @PreAuthorize("@permissions.has('VENDOR_RETURN_TAG')")
    @Operation(summary = "Inward and tag returned piece serials against a manual vendor DC")
    public VendorDcResponse inward(
            @PathVariable UUID dcId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) InwardVendorDcRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new BusinessRuleException("Request body is required");
        }
        int qty = request.pieceIds() == null ? 0 : request.pieceIds().size();
        InwardCommand.InwardReceiptMetadata metadata = toReceiptMetadata(request);
        return executeMappingValidation(() -> toResponse(vendorReturnTagService.inwardAndTag(
                new InwardCommand(dcId, qty, request.pieceIds(), metadata), idempotencyKey, actor)));
    }

    @GetMapping("/vendor-dcs/{dcId}/inward-receipts")
    @PreAuthorize("@permissions.has('VENDOR_TRACKING_VIEW')")
    @Operation(summary = "List inward receipt history logged for this vendor DC")
    public java.util.List<com.velan.production.vendor.api.VendorDcDtos.InwardReceiptResponse> inwardReceipts(
            @PathVariable UUID dcId) {
        if (inwardReceiptRepository == null) {
            return java.util.List.of();
        }
        return inwardReceiptRepository.listByDcId(dcId);
    }

    private InwardCommand.InwardReceiptMetadata toReceiptMetadata(InwardVendorDcRequest request) {
        boolean hasAny = (request.vendorChallanNumber() != null && !request.vendorChallanNumber().isBlank())
                || request.receivedDate() != null
                || (request.receiptCondition() != null && !request.receiptCondition().isBlank())
                || (request.conditionRemarks() != null && !request.conditionRemarks().isBlank())
                || (request.carrierOrGateEntryRef() != null && !request.carrierOrGateEntryRef().isBlank())
                || (request.itemOverrides() != null && !request.itemOverrides().isEmpty());
        if (!hasAny) {
            return null;
        }
        com.velan.production.vendor.internal.domain.InwardReceiptCondition cond;
        try {
            cond = request.receiptCondition() == null || request.receiptCondition().isBlank()
                    ? null
                    : com.velan.production.vendor.internal.domain.InwardReceiptCondition.valueOf(
                            request.receiptCondition().trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new ValidationException("Invalid receiptCondition: " + request.receiptCondition());
        }
        java.util.List<InwardCommand.InwardReceiptItemInput> overrides = null;
        if (request.itemOverrides() != null) {
            overrides = request.itemOverrides().stream()
                    .map(ov -> {
                        com.velan.production.vendor.internal.domain.InwardReceiptCondition ovCond = null;
                        if (ov.pieceCondition() != null && !ov.pieceCondition().isBlank()) {
                            try {
                                ovCond = com.velan.production.vendor.internal.domain.InwardReceiptCondition.valueOf(
                                        ov.pieceCondition().trim().toUpperCase());
                            } catch (IllegalArgumentException ex) {
                                throw new ValidationException("Invalid pieceCondition: " + ov.pieceCondition());
                            }
                        }
                        return new InwardCommand.InwardReceiptItemInput(ov.pieceId(), ovCond, ov.pieceRemarks());
                    })
                    .toList();
        }
        return new InwardCommand.InwardReceiptMetadata(
                request.vendorChallanNumber(),
                request.receivedDate(),
                cond,
                request.conditionRemarks(),
                request.carrierOrGateEntryRef(),
                overrides);
    }

    @GetMapping("/vendor-dcs")
    @PreAuthorize("@permissions.has('VENDOR_TRACKING_VIEW')")
    @Operation(summary = "List vendor DCs with optional filters and paging")
    public VendorDcPageResponse list(
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID scProductId,
            @RequestParam(required = false) UUID vendorId,
            @RequestParam(required = false) VendorDcStatus status,
            @RequestParam(required = false) VendorDcSource source,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return readService.listVendorDcs(scId, scProductId, vendorId, status, source, page, size);
    }

    @GetMapping("/vendor-dcs/{dcId}")
    @PreAuthorize("@permissions.has('VENDOR_TRACKING_VIEW')")
    @Operation(summary = "Get vendor DC detail and tagged pieces")
    public VendorDcDetailResponse detail(@PathVariable UUID dcId) {
        return readService.getVendorDcDetail(dcId);
    }

    @GetMapping("/vendor-dcs/{dcId}/inward-candidates")
    @PreAuthorize("@permissions.has('VENDOR_RETURN_TAG')")
    @Operation(summary = "List pieces eligible to be inwarded and tagged on this vendor DC")
    public InwardCandidatesResponse inwardCandidates(@PathVariable UUID dcId) {
        return readService.getInwardCandidates(dcId);
    }

    @GetMapping("/sc-products/{scProductId}/vendor-status")
    @PreAuthorize("@permissions.has('VENDOR_TRACKING_VIEW')")
    @Operation(summary = "Get per-VENDOR-step sent/received/outstanding/eligible/capacityConflict status for a product")
    public ProductVendorStatusResponse productVendorStatus(@PathVariable UUID scProductId) {
        return readService.getProductVendorStatus(scProductId);
    }

    @GetMapping("/vendor-dcs/attention")
    @PreAuthorize("@permissions.has('VENDOR_TRACKING_VIEW')")
    @Operation(summary = "Get derived vendor DC attention alerts (capacity conflicts, returned awaiting QC, sanity)")
    public VendorAttentionResponse attention() {
        return readService.getVendorAttention();
    }

    @PostMapping("/vendor-dcs/attention/{attentionId}/pick-step")
    @PreAuthorize("@permissions.has('VENDOR_DC_MANAGE')")
    @Operation(summary = "PM picks the VENDOR step for an RM_DC_STEP_AMBIGUOUS attention item")
    public ResolveAttentionResponse pickStep(
            @PathVariable UUID attentionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody PickStepRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        requireIdempotencyKey(idempotencyKey);
        if (request == null || request.snapshotStepId() == null) {
            throw new BusinessRuleException("snapshotStepId is required");
        }
        return new ResolveAttentionResponse(
                attentionId, true, requireResolveService().pickStep(
                        attentionId, request.snapshotStepId(), actor != null ? actor.userId() : null));
    }

    @PostMapping("/vendor-dcs/attention/{attentionId}/split-set")
    @PreAuthorize("@permissions.has('VENDOR_DC_MANAGE')")
    @Operation(summary = "PM splits a set item DC line into hm/lm quantities")
    public ResolveAttentionResponse splitSet(
            @PathVariable UUID attentionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody SplitSetRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        requireIdempotencyKey(idempotencyKey);
        if (request == null) {
            throw new BusinessRuleException("Request body is required");
        }
        return new ResolveAttentionResponse(
                attentionId,
                true,
                requireResolveService().splitSet(
                        attentionId, request.hmQty(), request.lmQty(),
                        request.hmStepId(), request.lmStepId(), actor != null ? actor.userId() : null));
    }

    @PostMapping("/vendor-dcs/attention/{attentionId}/import-pre-cutover")
    @PreAuthorize("@permissions.has('VENDOR_DC_MANAGE')")
    @Operation(summary = "PM imports a pre-cutover RM DC attention item")
    public ResolveAttentionResponse importPreCutover(
            @PathVariable UUID attentionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        requireIdempotencyKey(idempotencyKey);
        return new ResolveAttentionResponse(
                attentionId, true, requireResolveService().importPreCutover(
                        attentionId, actor != null ? actor.userId() : null));
    }

    @PostMapping("/vendor-dcs/attention/{attentionId}/link-sc")
    @PreAuthorize("@permissions.has('VENDOR_DC_MANAGE')")
    @Operation(summary = "PM links a non-RM SC DC attention item to a Size Card")
    public ResolveAttentionResponse linkSc(
            @PathVariable UUID attentionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody LinkScRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        requireIdempotencyKey(idempotencyKey);
        if (request == null || request.scId() == null) {
            throw new BusinessRuleException("scId is required");
        }
        return new ResolveAttentionResponse(
                attentionId, true, requireResolveService().linkSc(
                        attentionId, request.scId(), actor != null ? actor.userId() : null));
    }

    @PostMapping("/vendor-dcs/attention/{attentionId}/dismiss")
    @PreAuthorize("@permissions.has('VENDOR_DC_MANAGE')")
    @Operation(summary = "PM dismisses an RM vendor DC attention item with mandatory note")
    public ResolveAttentionResponse dismissAttention(
            @PathVariable UUID attentionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody DismissAttentionRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        requireIdempotencyKey(idempotencyKey);
        if (request == null) {
            throw new BusinessRuleException("Request body is required");
        }
        requireResolveService().dismiss(attentionId, request.note(), actor != null ? actor.userId() : null);
        return new ResolveAttentionResponse(attentionId, false, java.util.List.of());
    }

    @PostMapping("/vendor-dcs/attention/{attentionId}/re-evaluate")
    @PreAuthorize("@permissions.has('VENDOR_DC_MANAGE') or @permissions.has('INTEGRATION_SYNC_MANAGE')")
    @Operation(summary = "Admin re-evaluates an RM_DC_SC_UNKNOWN or RM_DC_PRODUCT_UNMATCHED attention item")
    public ResolveAttentionResponse reEvaluateAttention(
            @PathVariable UUID attentionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        requireIdempotencyKey(idempotencyKey);
        boolean resolved = requireResolveService().reEvaluate(
                attentionId, actor != null ? actor.userId() : null);
        return new ResolveAttentionResponse(attentionId, resolved, java.util.List.of());
    }

    private static void requireIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessRuleException("Idempotency-Key header is required");
        }
    }

    private RmVendorDcResolveService requireResolveService() {
        if (resolveService == null) {
            throw new IllegalStateException("RmVendorDcResolveService is not configured");
        }
        return resolveService;
    }

    private static <T> T executeMappingValidation(java.util.function.Supplier<T> supplier) {
        try {
            return supplier.get();
        } catch (ValidationException ex) {
            throw new BusinessRuleException(ex.getMessage());
        }
    }

    private static VendorDcResponse toResponse(VendorDcTracker t) {
        return new VendorDcResponse(
                t.id(),
                t.scId(),
                t.scProductId(),
                t.snapshotStepId(),
                t.vendorId(),
                t.dcNumber(),
                t.quantitySent(),
                t.quantityReceived(),
                t.status(),
                t.source(),
                t.rmDcId(),
                t.closedReason(),
                t.closedBy(),
                t.closedAt(),
                t.createdAt(),
                t.updatedAt());
    }
}
