package com.velan.production.report;

import com.velan.production.report.domain.DailyReportRunStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.dashboard.DashboardFilter;
import com.velan.production.dashboard.QualityDashboardDtos.QualityDashboardResponse;
import com.velan.production.dashboard.QualityDashboardService;
import com.velan.production.dashboard.ScProgressDashboardDtos.ScProgressDashboardResponse;
import com.velan.production.dashboard.ScProgressDashboardService;
import com.velan.production.dashboard.ShopFloorDtos.ShopFloorResponse;
import com.velan.production.dashboard.ShopFloorService;
import com.velan.production.dashboard.VendorDashboardDtos.VendorDashboardResponse;
import com.velan.production.dashboard.VendorDashboardService;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.shared.storage.DisabledFileStorage;
import com.velan.production.shared.storage.InMemoryFileStorage;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DailyReportGenerationServiceTests {

    private DailyReportRunRepository runRepository;
    private ShopFloorService shopFloorService;
    private VendorDashboardService vendorService;
    private QualityDashboardService qualityService;
    private ScProgressDashboardService scProgressService;
    private NotificationProducerPort notificationProducer;

    @BeforeEach
    void setUp() {
        runRepository = mock(DailyReportRunRepository.class);
        shopFloorService = mock(ShopFloorService.class);
        vendorService = mock(VendorDashboardService.class);
        qualityService = mock(QualityDashboardService.class);
        scProgressService = mock(ScProgressDashboardService.class);
        notificationProducer = mock(NotificationProducerPort.class);

        when(shopFloorService.getShopFloorStatus(any(), any()))
                .thenReturn(new ShopFloorResponse(1, java.util.Map.of(), 0, List.of(), List.of(), List.of(), null));
        when(vendorService.getVendorStatus(any(), any(), anyInt(), anyInt()))
                .thenReturn(new VendorDashboardResponse(0, 0, 0, 0, List.of(), List.of(), List.of(), List.of()));
        when(qualityService.getQualityStatus(any(), any(), anyInt(), anyInt()))
                .thenReturn(new QualityDashboardResponse(0, 0, 0, 0, List.of(), List.of(), List.of(), List.of()));
        when(scProgressService.getScProgress(any(), any(), anyInt(), anyInt()))
                .thenReturn(new ScProgressDashboardResponse(1, 0, 0, 0, List.of(), List.of(), List.of(), null));
    }

    @Test
    void usesPreviousIstCalendarDayAndStoresFile() {
        LocalDate reportDate = LocalDate.of(2026, 12, 14);
        Instant now = Instant.parse("2026-12-14T03:30:00Z");
        DailyReportRun pending = new DailyReportRun(
                UUID.randomUUID(), reportDate, DailyReportRunStatus.PENDING, 1, null, null, null, null, now, now);
        when(runRepository.findByReportDate(reportDate)).thenReturn(Optional.empty()).thenReturn(Optional.of(pending));
        when(runRepository.createOrResetForRetry(reportDate)).thenReturn(pending);

        InMemoryFileStorage storage = new InMemoryFileStorage();
        DailyReportGenerationService service = new DailyReportGenerationService(
                runRepository, shopFloorService, vendorService, qualityService, scProgressService,
                new DailyReportWorkbookBuilder(), storage, notificationProducer);

        service.generateForScheduledRun(reportDate, now);

        ArgumentCaptor<DashboardFilter> filterCaptor = ArgumentCaptor.forClass(DashboardFilter.class);
        verify(shopFloorService).getShopFloorStatus(any(), filterCaptor.capture());
        assertThat(filterCaptor.getValue().fromDate()).isEqualTo(LocalDate.of(2026, 12, 13));
        assertThat(filterCaptor.getValue().toDate()).isEqualTo(LocalDate.of(2026, 12, 13));
        verify(runRepository).markGenerated(eq(reportDate), any(), eq(now));
        ArgumentCaptor<NotificationProducerPort.NotificationCommand> cmdCaptor =
                ArgumentCaptor.forClass(NotificationProducerPort.NotificationCommand.class);
        verify(notificationProducer).publish(cmdCaptor.capture());
        assertThat(cmdCaptor.getValue().eventType())
                .isEqualTo(com.velan.production.notification.api.domain.NotificationEventType.DAILY_REPORT_READY);
        assertThat(cmdCaptor.getValue().linkType())
                .isEqualTo(com.velan.production.notification.api.domain.NotificationLinkType.DAILY_REPORT);
        assertThat(cmdCaptor.getValue().metadata()).containsEntry("reportDate", reportDate.toString());
    }

    @Test
    void storageDisabledMarksFailedAndAlertsAdminWithoutThrowing() {
        LocalDate reportDate = LocalDate.of(2026, 12, 14);
        Instant now = Instant.parse("2026-12-14T03:30:00Z");
        DailyReportRun pending = new DailyReportRun(
                UUID.randomUUID(), reportDate, DailyReportRunStatus.PENDING, 1, null, null, null, null, now, now);
        when(runRepository.findByReportDate(reportDate)).thenReturn(Optional.empty()).thenReturn(Optional.of(pending));
        when(runRepository.createOrResetForRetry(reportDate)).thenReturn(pending);

        DailyReportGenerationService service = new DailyReportGenerationService(
                runRepository, shopFloorService, vendorService, qualityService, scProgressService,
                new DailyReportWorkbookBuilder(), new DisabledFileStorage(), notificationProducer);

        service.generateForScheduledRun(reportDate, now);

        verify(runRepository).markFailed(eq(reportDate), eq("File storage is not configured"));
        verify(notificationProducer).publish(any());
    }
}
