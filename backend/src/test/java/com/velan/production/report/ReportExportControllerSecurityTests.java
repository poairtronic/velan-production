package com.velan.production.report;

import com.velan.production.report.api.ReportExportController;
import com.velan.production.report.domain.DailyReportRunStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.velan.production.dashboard.DashboardSummaryResponse;
import com.velan.production.dashboard.DashboardSummaryService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.storage.InMemoryFileStorage;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;

class ReportExportControllerSecurityTests {

    private DashboardSummaryService summaryService;
    private DailyReportRunRepository runRepository;
    private InMemoryFileStorage fileStorage;
    private ReportExportController controller;

    @BeforeEach
    void setUp() {
        summaryService = mock(DashboardSummaryService.class);
        runRepository = mock(DailyReportRunRepository.class);
        fileStorage = new InMemoryFileStorage();
        controller = new ReportExportController(
                summaryService, new DailyReportWorkbookBuilder(), runRepository, fileStorage);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "MANAGEMENT"})
    void adminAndManagementCanListAndDownloadStoredReports(String role) throws Exception {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), "u", List.of(role), false);
        LocalDate date = LocalDate.of(2026, 12, 14);
        String key = "reports/daily/2026-12-14/test.xlsx";
        fileStorage.put(key, new ByteArrayInputStream(new byte[] {1, 2, 3}), 3, "application/octet-stream");
        DailyReportRun run = new DailyReportRun(
                UUID.randomUUID(), date, DailyReportRunStatus.GENERATED, 1, null, key, Instant.now(), null, Instant.now(), Instant.now());

        when(runRepository.findRecentGenerated(30, 0)).thenReturn(List.of(run));
        when(runRepository.findByReportDate(date)).thenReturn(Optional.of(run));

        assertThat(controller.listDailyReports(user, 30, 0)).hasSize(1);
        ResponseEntity<byte[]> dl = controller.downloadDailyReport(user, date);
        assertThat(dl.getBody()).containsExactly(1, 2, 3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PM", "DESIGNER", "OPERATOR", "QC"})
    void nonAdminNonManagementRolesAreDeniedStoredReports(String role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), "u", List.of(role), false);
        LocalDate date = LocalDate.of(2026, 12, 14);

        assertThatThrownBy(() -> controller.listDailyReports(user, 30, 0))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.downloadDailyReport(user, date))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void onDemandExportDoesNotWriteDailyReportRuns() {
        AuthenticatedUser operator = new AuthenticatedUser(UUID.randomUUID(), "op", List.of("OPERATOR"), false);
        when(summaryService.getSummary(any(), any(), anyInt(), anyInt(), anyBoolean()))
                .thenReturn(new DashboardSummaryResponse(null, null, null, null));

        ResponseEntity<byte[]> resp = controller.exportOnDemand(operator, null, null, null, null, null, null, 500, 0);
        assertThat(resp.getBody()).isNotEmpty();
        verifyNoInteractions(runRepository);
    }

    @Test
    void onDemandExportPassesRefreshFalseForNonAdminNonPmRoles() {
        AuthenticatedUser mgmt = new AuthenticatedUser(UUID.randomUUID(), "mgmt", List.of("MANAGEMENT"), false);
        when(summaryService.getSummary(any(), any(), anyInt(), anyInt(), org.mockito.ArgumentMatchers.eq(false)))
                .thenReturn(new DashboardSummaryResponse(null, null, null, null));

        ResponseEntity<byte[]> resp = controller.exportOnDemand(mgmt, null, null, null, null, null, null, 500, 0);
        assertThat(resp.getBody()).isNotEmpty();
        org.mockito.Mockito.verify(summaryService).getSummary(
                org.mockito.ArgumentMatchers.eq(mgmt), any(), anyInt(), anyInt(), org.mockito.ArgumentMatchers.eq(false));
    }
}
