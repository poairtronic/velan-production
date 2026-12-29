package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.ProductionTrackingService;
import com.velan.production.execution.internal.application.ProductionTrackingService.TrackingFilter;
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

@Tag(name = "Planning - Production Tracking", description = "Date-wise, operator-wise, and weekly-wise production, waiting hall, vendor, and vendor QC tracking")
@RestController
@RequestMapping("/api/v1/planning/tracking")
public class ProductionTrackingController {

    private final ProductionTrackingService service;

    public ProductionTrackingController(ProductionTrackingService service) {
        this.service = service;
    }

    @Operation(summary = "Overview KPIs and operation breakdown")
    @GetMapping("/overview")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public ProductionTrackingService.OverviewResponse overview(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID operationId,
            @RequestParam(required = false) UUID operatorId,
            @RequestParam(required = false) UUID vendorId) {
        return service.getOverview(new TrackingFilter(fromDate, toDate, scId, productId, operationId, operatorId, vendorId));
    }

    @Operation(summary = "Date-wise assigned, completed, and left-over counts")
    @GetMapping("/date-wise")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public List<ProductionTrackingService.DateWiseRow> dateWise(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID operationId,
            @RequestParam(required = false) UUID operatorId,
            @RequestParam(required = false) UUID vendorId) {
        return service.getDateWise(new TrackingFilter(fromDate, toDate, scId, productId, operationId, operatorId, vendorId));
    }

    @Operation(summary = "Operator-wise assigned, completed, and left-over counts")
    @GetMapping("/operator-wise")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public List<ProductionTrackingService.OperatorWiseRow> operatorWise(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID operationId,
            @RequestParam(required = false) UUID operatorId,
            @RequestParam(required = false) UUID vendorId) {
        return service.getOperatorWise(new TrackingFilter(fromDate, toDate, scId, productId, operationId, operatorId, vendorId));
    }

    @Operation(summary = "Weekly-wise (ISO Mon-Sun IST) assigned, completed, and left-over counts")
    @GetMapping("/weekly-wise")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public List<ProductionTrackingService.WeeklyWiseRow> weeklyWise(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID operationId,
            @RequestParam(required = false) UUID operatorId,
            @RequestParam(required = false) UUID vendorId) {
        return service.getWeeklyWise(new TrackingFilter(fromDate, toDate, scId, productId, operationId, operatorId, vendorId));
    }

    @Operation(summary = "Drill-down list of assigned piece operations for a date, week, or operator")
    @GetMapping("/assigned-details")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public List<ProductionTrackingService.AssignedDetailRow> assignedDetails(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID operationId,
            @RequestParam(required = false) UUID operatorId,
            @RequestParam(required = false) UUID vendorId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate workDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart,
            @RequestParam(required = false) UUID drillOperatorId) {
        return service.getAssignedDetails(
                new TrackingFilter(fromDate, toDate, scId, productId, operationId, operatorId, vendorId),
                workDate, weekStart, drillOperatorId);
    }

    @Operation(summary = "Unassigned items currently sitting in the waiting hall")
    @GetMapping("/waiting-hall")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public List<ProductionTrackingService.WaitingHallRow> waitingHall(
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID operationId) {
        return service.getWaitingHall(new TrackingFilter(null, null, scId, productId, operationId, null, null));
    }

    @Operation(summary = "Items sent to vendor (dispatched unreturned) and waiting for DC")
    @GetMapping("/vendor")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public List<ProductionTrackingService.VendorTrackingRow> vendor(
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID operationId,
            @RequestParam(required = false) UUID vendorId) {
        return service.getVendorTracking(new TrackingFilter(null, null, scId, productId, operationId, null, vendorId));
    }

    @Operation(summary = "Items pending in Vendor QC (piece-level + RM pending qty)")
    @GetMapping("/vendor-qc")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public ProductionTrackingService.VendorQcResponse vendorQc(
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID operationId,
            @RequestParam(required = false) UUID vendorId) {
        return service.getVendorQcPending(new TrackingFilter(null, null, scId, productId, operationId, null, vendorId));
    }

    @Operation(summary = "Filter dropdown options for tracking page")
    @GetMapping("/facets")
    @PreAuthorize("@permissions.has('PLANNING_VIEW')")
    public ProductionTrackingService.TrackingFacets facets() {
        return service.getFacets();
    }
}
