package com.velan.production.vendor.api;

import com.velan.production.vendor.internal.application.VendorReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/vendor-reports")
@Tag(name = "Vendor Reports", description = "Per-piece history, vendor rejection report, and pending-with-vendor list with Excel export")
public class VendorReportController {

    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final VendorReportService reportService;

    public VendorReportController(VendorReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/piece-history")
    @PreAuthorize("@permissions.has('VENDOR_TRACKING_VIEW') or @permissions.has('REPORTS_VIEW') or hasRole('ADMIN')")
    @Operation(summary = "Per-piece vendor DC & QC history")
    public List<VendorReportService.PieceHistoryRow> pieceHistory(
            @RequestParam(required = false) String scNumber,
            @RequestParam(required = false) UUID vendorId,
            @RequestParam(required = false) String search) {
        return reportService.getPieceHistory(scNumber, vendorId, search);
    }

    @GetMapping("/piece-history/export")
    @PreAuthorize("@permissions.has('VENDOR_TRACKING_VIEW') or @permissions.has('REPORTS_VIEW') or hasRole('ADMIN')")
    @Operation(summary = "Export per-piece history to Excel (.xlsx)")
    public ResponseEntity<byte[]> exportPieceHistory(
            @RequestParam(required = false) String scNumber,
            @RequestParam(required = false) UUID vendorId,
            @RequestParam(required = false) String search) {
        byte[] bytes = reportService.buildPieceHistoryWorkbook(
                reportService.getPieceHistory(scNumber, vendorId, search));
        return xlsxResponse(bytes, "vendor-piece-history.xlsx");
    }

    @GetMapping("/vendor-rejections")
    @PreAuthorize("@permissions.has('VENDOR_TRACKING_VIEW') or @permissions.has('REPORTS_VIEW') or hasRole('ADMIN')")
    @Operation(summary = "Vendor rejection summary report")
    public List<VendorReportService.VendorRejectionRow> vendorRejections(
            @RequestParam(required = false) UUID vendorId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        return reportService.getVendorRejections(vendorId, fromDate, toDate);
    }

    @GetMapping("/vendor-rejections/export")
    @PreAuthorize("@permissions.has('VENDOR_TRACKING_VIEW') or @permissions.has('REPORTS_VIEW') or hasRole('ADMIN')")
    @Operation(summary = "Export vendor rejection report to Excel (.xlsx)")
    public ResponseEntity<byte[]> exportVendorRejections(
            @RequestParam(required = false) UUID vendorId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        byte[] bytes = reportService.buildVendorRejectionWorkbook(
                reportService.getVendorRejections(vendorId, fromDate, toDate));
        return xlsxResponse(bytes, "vendor-rejection-report.xlsx");
    }

    @GetMapping("/pending-with-vendor")
    @PreAuthorize("@permissions.has('VENDOR_TRACKING_VIEW') or @permissions.has('REPORTS_VIEW') or hasRole('ADMIN')")
    @Operation(summary = "Pending-with-vendor list with days pending")
    public List<VendorReportService.PendingWithVendorRow> pendingWithVendor(
            @RequestParam(required = false) UUID vendorId,
            @RequestParam(required = false) String scNumber,
            @RequestParam(required = false) Integer minDays) {
        return reportService.getPendingWithVendor(vendorId, scNumber, minDays);
    }

    @GetMapping("/pending-with-vendor/export")
    @PreAuthorize("@permissions.has('VENDOR_TRACKING_VIEW') or @permissions.has('REPORTS_VIEW') or hasRole('ADMIN')")
    @Operation(summary = "Export pending-with-vendor list to Excel (.xlsx)")
    public ResponseEntity<byte[]> exportPendingWithVendor(
            @RequestParam(required = false) UUID vendorId,
            @RequestParam(required = false) String scNumber,
            @RequestParam(required = false) Integer minDays) {
        byte[] bytes = reportService.buildPendingWithVendorWorkbook(
                reportService.getPendingWithVendor(vendorId, scNumber, minDays));
        return xlsxResponse(bytes, "pending-with-vendor.xlsx");
    }

    private static ResponseEntity<byte[]> xlsxResponse(byte[] bytes, String filename) {
        return ResponseEntity.ok()
                .contentType(XLSX_MEDIA_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .body(bytes);
    }
}
