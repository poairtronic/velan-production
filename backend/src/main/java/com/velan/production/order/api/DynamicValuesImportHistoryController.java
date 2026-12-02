package com.velan.production.order.api;

import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.api.domain.ImportBatchStatus;
import com.velan.production.order.internal.application.DynamicValuesImportHistoryService;
import com.velan.production.shared.persistence.PageQuery;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/dynamic-values/imports")
public class DynamicValuesImportHistoryController {

    private static final MediaType TEXT_CSV_UTF8 = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final DynamicValuesImportHistoryService historyService;

    public DynamicValuesImportHistoryController(DynamicValuesImportHistoryService historyService) {
        this.historyService = historyService;
    }

    @GetMapping
    @PreAuthorize("@permissions.has('DRAWING_UPLOAD') or @permissions.has('TOLERANCE_REVIEW') or @permissions.has('AUDIT_LOGS_VIEW')")
    public PageQuery.PageResult<DynamicValuesImportSummaryResponse> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) ImportBatchStatus status,
            @RequestParam(required = false) DynamicValuesScopeType scopeType,
            @RequestParam(required = false) UUID scopeId,
            @RequestParam(required = false) UUID createdBy,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to) {
        return historyService.list(page, size, sort, status, scopeType, scopeId, createdBy, q, from, to);
    }

    @GetMapping("/{importBatchId}")
    @PreAuthorize("@permissions.has('DRAWING_UPLOAD') or @permissions.has('TOLERANCE_REVIEW') or @permissions.has('AUDIT_LOGS_VIEW')")
    public DynamicValuesImportDetailResponse detail(@PathVariable UUID importBatchId) {
        return historyService.getDetail(importBatchId);
    }

    @GetMapping("/{importBatchId}/errors.csv")
    @PreAuthorize("@permissions.has('DRAWING_UPLOAD') or @permissions.has('TOLERANCE_REVIEW') or @permissions.has('AUDIT_LOGS_VIEW')")
    public ResponseEntity<byte[]> exportErrorsCsv(@PathVariable UUID importBatchId) {
        byte[] csv = historyService.exportErrorsCsv(importBatchId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(TEXT_CSV_UTF8);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("import-errors-" + importBatchId + ".csv")
                .build());
        return ResponseEntity.ok().headers(headers).body(csv);
    }
}
