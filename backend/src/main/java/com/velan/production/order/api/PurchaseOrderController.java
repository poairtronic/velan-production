package com.velan.production.order.api;

import com.velan.production.order.internal.application.PurchaseOrderService;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.shared.persistence.PageQuery;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/purchase-orders")
public class PurchaseOrderController {

    private final PurchaseOrderService service;

    public PurchaseOrderController(PurchaseOrderService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('SC_MANUAL_EXCEL_INTAKE')")
    public PurchaseOrderDetailResponse create(@Valid @RequestBody CreatePurchaseOrderRequest request) {
        return service.createManual(request);
    }

    @PostMapping("/with-size-cards")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('SC_MANUAL_EXCEL_INTAKE')")
    public PurchaseOrderDetailResponse createWithSizeCards(
            @Valid @RequestBody CreatePurchaseOrderWithSizeCardsRequest request) {
        return service.createManualWithSizeCards(request);
    }

    @GetMapping
    @PreAuthorize("@permissions.has('SC_STATUS_VIEW')")
    public PageQuery.PageResult<PurchaseOrderSummaryResponse> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) PurchaseOrderStatus status,
            @RequestParam(required = false) String q) {
        return service.list(page, size, sort, status, q);
    }

    @GetMapping("/{id}")
    @PreAuthorize("@permissions.has('SC_STATUS_VIEW')")
    public PurchaseOrderDetailResponse get(@PathVariable UUID id) {
        return service.getDetail(id);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("@permissions.has('RECORD_CANCEL_DELETE')")
    public PurchaseOrderDetailResponse cancel(
            @PathVariable UUID id,
            @Valid @RequestBody CancelRecordRequest request) {
        return service.cancel(id, request);
    }
}
