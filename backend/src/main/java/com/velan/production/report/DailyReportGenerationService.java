package com.velan.production.report;

import com.velan.production.report.domain.DailyReportRunStatus;

import com.velan.production.dashboard.DashboardFilter;
import com.velan.production.dashboard.DashboardSummaryResponse;
import com.velan.production.dashboard.QualityDashboardService;
import com.velan.production.dashboard.ScProgressDashboardService;
import com.velan.production.dashboard.ShopFloorService;
import com.velan.production.dashboard.VendorDashboardService;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.api.NotificationRecipientResolverPort.RecipientScope;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationLinkType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.storage.FileStoragePort;
import com.velan.production.shared.storage.StorageKeyBuilder;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Generates and stores the full-scope daily 9 AM IST Excel report (Phase 40.2).
 */
@Service
public class DailyReportGenerationService {

    private static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final int DEFAULT_LIMIT = 500;

    private final DailyReportRunRepository runRepository;
    private final ShopFloorService shopFloorService;
    private final VendorDashboardService vendorDashboardService;
    private final QualityDashboardService qualityDashboardService;
    private final ScProgressDashboardService scProgressDashboardService;
    private final DailyReportWorkbookBuilder workbookBuilder;
    private final FileStoragePort fileStorage;
    private final NotificationProducerPort notificationProducer;

    public DailyReportGenerationService(
            DailyReportRunRepository runRepository,
            ShopFloorService shopFloorService,
            VendorDashboardService vendorDashboardService,
            QualityDashboardService qualityDashboardService,
            ScProgressDashboardService scProgressDashboardService,
            DailyReportWorkbookBuilder workbookBuilder,
            FileStoragePort fileStorage,
            NotificationProducerPort notificationProducer) {
        this.runRepository = runRepository;
        this.shopFloorService = shopFloorService;
        this.vendorDashboardService = vendorDashboardService;
        this.qualityDashboardService = qualityDashboardService;
        this.scProgressDashboardService = scProgressDashboardService;
        this.workbookBuilder = workbookBuilder;
        this.fileStorage = fileStorage;
        this.notificationProducer = notificationProducer;
    }

    public DailyReportRun generateForScheduledRun(LocalDate reportDateIst, Instant now) {
        Optional<DailyReportRun> existing = runRepository.findByReportDate(reportDateIst);
        if (existing.isPresent() && existing.get().status() == DailyReportRunStatus.GENERATED) {
            return existing.get();
        }

        DailyReportRun run = runRepository.createOrResetForRetry(reportDateIst);
        if (run == null) {
            return null;
        }
        LocalDate eventDateIst = reportDateIst.minusDays(1);
        DashboardFilter filter = new DashboardFilter(eventDateIst, eventDateIst, null, null, null, null);
        AuthenticatedUser systemMgmt = new AuthenticatedUser(
                UUID.nameUUIDFromBytes("system-daily-report".getBytes()),
                "system-daily-report",
                List.of("MANAGEMENT"),
                false);

        try {
            DashboardSummaryResponse summary = new DashboardSummaryResponse(
                    shopFloorService.getShopFloorStatus(systemMgmt, filter),
                    vendorDashboardService.getVendorStatus(systemMgmt, filter, DEFAULT_LIMIT, 0),
                    qualityDashboardService.getQualityStatus(systemMgmt, filter, DEFAULT_LIMIT, 0),
                    scProgressDashboardService.getScProgress(systemMgmt, filter, DEFAULT_LIMIT, 0));

            byte[] xlsx = workbookBuilder.build(summary, eventDateIst, eventDateIst, now);
            String storageKey = StorageKeyBuilder.forDailyReport(reportDateIst, "xlsx");
            fileStorage.put(storageKey, new ByteArrayInputStream(xlsx), xlsx.length, XLSX_CONTENT_TYPE);
            runRepository.markGenerated(reportDateIst, storageKey, now);
            notificationProducer.publish(new NotificationProducerPort.NotificationCommand(
                    NotificationEventType.DAILY_REPORT_READY,
                    NotificationPriority.NORMAL,
                    "Daily 9 AM report ready for " + reportDateIst,
                    "The daily Excel production report for " + reportDateIst + " is ready to download.",
                    NotificationLinkType.DAILY_REPORT,
                    run.id(),
                    "daily-report-ready:" + reportDateIst,
                    java.util.Map.of("reportDate", reportDateIst.toString()),
                    RecipientScope.global()));
            return runRepository.findByReportDate(reportDateIst).orElse(run);
        } catch (RuntimeException ex) {
            String error = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            runRepository.markFailed(reportDateIst, error);
            notificationProducer.publish(new NotificationProducerPort.NotificationCommand(
                    NotificationEventType.ECR_DELIVERY_FAILED,
                    NotificationPriority.HIGH,
                    "Daily 9 AM report generation failed for " + reportDateIst,
                    error,
                    "DAILY_REPORT",
                    run.id(),
                    "daily-report-failed:" + reportDateIst,
                    java.util.Map.of("reportDate", reportDateIst.toString()),
                    new com.velan.production.notification.api.NotificationRecipientResolverPort.RecipientScope(
                            null, null, null)));
            return runRepository.findByReportDate(reportDateIst).orElse(run);
        }
    }
}
