package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.DelayQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Planning - Delays", description = "Overview S2 delay engine endpoints")
@RestController
@RequestMapping("/api/v1/planning/delays")
public class DelayController {

    private final DelayQueryService delayQueryService;

    public DelayController(DelayQueryService delayQueryService) {
        this.delayQueryService = delayQueryService;
    }

    @Operation(summary = "Get delay summary counts")
    @GetMapping("/summary")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public DelayQueryService.DelaySummaryResponse getSummary() {
        return delayQueryService.getSummary();
    }

    @Operation(summary = "List delayed SCs")
    @GetMapping("/scs")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public List<DelayQueryService.ScDelayRow> listDelayedScs(
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID scProductId,
            @RequestParam(required = false) UUID operationId,
            @RequestParam(required = false) UUID operatorId,
            @RequestParam(defaultValue = "OPEN") String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        return delayQueryService.listDelayedScs(scId, scProductId, operationId, operatorId, status, fromDate, toDate);
    }

    @Operation(summary = "List delayed piece operations (paged)")
    @GetMapping("/operations")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public DelayQueryService.PagedDelayResponse listDelayedOperations(
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID scProductId,
            @RequestParam(required = false) UUID operationId,
            @RequestParam(required = false) UUID operatorId,
            @RequestParam(defaultValue = "OPEN") String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return delayQueryService.listPieceOperations(
                scId, scProductId, operationId, operatorId, status, fromDate, toDate, page, size);
    }
}
