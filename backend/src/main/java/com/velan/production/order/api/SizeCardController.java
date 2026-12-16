package com.velan.production.order.api;

import com.velan.production.order.internal.application.SizeCardService;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.persistence.PageQuery;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/size-cards")
public class SizeCardController {

    private final SizeCardService service;

    public SizeCardController(SizeCardService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('SC_MANUAL_EXCEL_INTAKE')")
    public SizeCardDetailResponse create(@Valid @RequestBody CreateSizeCardRequest request) {
        return service.createManual(request);
    }

    @GetMapping
    @PreAuthorize("@permissions.has('SC_STATUS_VIEW')")
    public PageQuery.PageResult<SizeCardSummaryResponse> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) ScStatus status,
            @RequestParam(required = false) UUID poId,
            @RequestParam(required = false) IntakeSource source,
            @RequestParam(required = false) String q) {
        return service.list(page, size, sort, status, poId, source, q);
    }

    @GetMapping("/{id}")
    @PreAuthorize("@permissions.has('SC_STATUS_VIEW')")
    public SizeCardDetailResponse get(@PathVariable UUID id) {
        return service.getDetail(id);
    }

    @GetMapping("/{scId}/start-readiness")
    @PreAuthorize("@permissions.has('SC_STATUS_VIEW')")
    public SizeCardStartReadinessResponse startReadiness(@PathVariable UUID scId) {
        return service.getStartReadiness(scId);
    }

    @PutMapping("/{scId}")
    @PreAuthorize("@permissions.has('SC_EDIT')")
    @org.springframework.transaction.annotation.Transactional
    public SizeCardDetailResponse updateDraft(
            @PathVariable UUID scId,
            @Valid @RequestBody CreateSizeCardRequest request) {
        return service.updateDraft(scId, request);
    }

    @PostMapping("/{scId}/start")
    @PreAuthorize("@permissions.has('SC_START')")
    public SizeCardDetailResponse start(
            @PathVariable UUID scId,
            @Valid @RequestBody SizeCardStartRequest request) {
        return service.startProduction(scId, request);
    }

    @PostMapping("/{scId}/cancel")
    @PreAuthorize("@permissions.has('RECORD_CANCEL_DELETE')")
    public SizeCardDetailResponse cancel(
            @PathVariable UUID scId,
            @Valid @RequestBody CancelRecordRequest request) {
        return service.cancel(scId, request);
    }
}
