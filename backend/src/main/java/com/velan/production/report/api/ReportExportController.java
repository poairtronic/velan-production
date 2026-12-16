package com.velan.production.report.api;

import com.velan.production.report.DailyReportEmailService;
import com.velan.production.report.DailyReportGenerationService;
import com.velan.production.report.DailyReportRun;
import com.velan.production.report.DailyReportRunRepository;
import com.velan.production.report.DailyReportWorkbookBuilder;
import com.velan.production.report.domain.DailyReportRunStatus;

import com.velan.production.dashboard.DashboardFilter;
import com.velan.production.dashboard.DashboardSummaryResponse;
import com.velan.production.dashboard.DashboardSummaryService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.storage.FileStoragePort;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reports")
public class ReportExportController {

    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final DashboardSummaryService dashboardSummaryService;
    private final DailyReportWorkbookBuilder workbookBuilder;
    private final DailyReportRunRepository runRepository;
    private final FileStoragePort fileStorage;
    private final DailyReportGenerationService generationService;
    private final DailyReportEmailService emailService;

    public ReportExportController(
            DashboardSummaryService dashboardSummaryService,
            DailyReportWorkbookBuilder workbookBuilder,
            DailyReportRunRepository runRepository,
            FileStoragePort fileStorage) {
        this(dashboardSummaryService, workbookBuilder, runRepository, fileStorage, null, null);
    }

    @Autowired
    public ReportExportController(
            DashboardSummaryService dashboardSummaryService,
            DailyReportWorkbookBuilder workbookBuilder,
            DailyReportRunRepository runRepository,
            FileStoragePort fileStorage,
            ObjectProvider<DailyReportGenerationService> generationServiceProvider,
            ObjectProvider<DailyReportEmailService> emailServiceProvider) {
        this.dashboardSummaryService = dashboardSummaryService;
        this.workbookBuilder = workbookBuilder;
        this.runRepository = runRepository;
        this.fileStorage = fileStorage;
        this.generationService = generationServiceProvider != null ? generationServiceProvider.getIfAvailable() : null;
        this.emailService = emailServiceProvider != null ? emailServiceProvider.getIfAvailable() : null;
    }

    @GetMapping("/export")
    @PreAuthorize("@permissions.has('REPORTS_VIEW')")
    public ResponseEntity<byte[]> exportOnDemand(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID poId,
            @RequestParam(required = false) UUID sectionId,
            @RequestParam(defaultValue = "500") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        LocalDate todayIst = LocalDate.now(DailyReportWorkbookBuilder.IST);
        LocalDate effectiveFrom = fromDate != null ? fromDate : todayIst.minusDays(1);
        LocalDate effectiveTo = toDate != null ? toDate : effectiveFrom;
        DashboardFilter filter = new DashboardFilter(effectiveFrom, effectiveTo, scId, productId, poId, sectionId);
        boolean canRefresh = user != null && user.roles() != null
                && (user.roles().contains("PM") || user.roles().contains("ADMIN"));
        DashboardSummaryResponse summary = dashboardSummaryService.getSummary(user, filter, limit, offset, canRefresh);
        byte[] bytes = workbookBuilder.build(summary, effectiveFrom, effectiveTo, Instant.now());
        return ResponseEntity.ok()
                .contentType(XLSX_MEDIA_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"velan-report-" + effectiveFrom + ".xlsx\"")
                .body(bytes);
    }

    @GetMapping("/daily")
    @PreAuthorize("@permissions.has('REPORTS_VIEW')")
    public List<DailyReportRun> listDailyReports(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "30") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        requireAdminOrManagement(user);
        return runRepository.findRecentGenerated(Math.min(Math.max(limit, 1), 100), Math.max(offset, 0));
    }

    @GetMapping("/daily/{reportDate}/download")
    @PreAuthorize("@permissions.has('REPORTS_VIEW')")
    public ResponseEntity<byte[]> downloadDailyReport(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate reportDate) throws IOException {
        requireAdminOrManagement(user);
        DailyReportRun run = runRepository.findByReportDate(reportDate)
                .filter(r -> r.status() == DailyReportRunStatus.GENERATED && r.storageKey() != null && r.fileDeletedAt() == null)
                .orElseThrow(() -> new NotFoundException("Daily report not found for " + reportDate));
        try (InputStream in = fileStorage.get(run.storageKey())) {
            byte[] bytes = in.readAllBytes();
            return ResponseEntity.ok()
                    .contentType(XLSX_MEDIA_TYPE)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"velan-daily-report-" + reportDate + ".xlsx\"")
                    .body(bytes);
        }
    }

    @PostMapping("/daily/{reportDate}/trigger")
    @PreAuthorize("hasRole('ADMIN')")
    public DailyReportRun triggerDailyReport(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate reportDate,
            @RequestParam(defaultValue = "false") boolean forceResend) {
        requireAdmin(user);
        Instant now = Instant.now();
        DailyReportRun run = generationService.generateForScheduledRun(reportDate, now);
        if (run.status() == DailyReportRunStatus.GENERATED && emailService != null) {
            emailService.enqueueDailyReportEmails(run, forceResend, now);
        }
        return run;
    }

    private static void requireAdmin(AuthenticatedUser user) {
        List<String> roles = user != null && user.roles() != null ? user.roles() : List.of();
        if (!roles.contains("ADMIN")) {
            throw new AccessDeniedException("Manual daily report trigger is restricted to ADMIN");
        }
    }

    private static void requireAdminOrManagement(AuthenticatedUser user) {
        List<String> roles = user != null && user.roles() != null ? user.roles() : List.of();
        if (!roles.contains("ADMIN") && !roles.contains("MANAGEMENT")) {
            throw new AccessDeniedException("Stored daily reports are restricted to ADMIN and MANAGEMENT");
        }
    }
}
