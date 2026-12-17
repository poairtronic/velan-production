package com.velan.production.dashboard;

import com.velan.production.dashboard.api.AppDashboardController;
import com.velan.production.shared.error.NotFoundException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AppDashboardControllerTests {

    private static final List<String> FRONTEND_METRIC_KEYS = List.of(
            "overdue-jobs",
            "waiting-material",
            "quarantined-pieces",
            "overdue-vendor-dcs",
            "active-scs",
            "waiting-hall",
            "sched-to-submit",
            "qc-pass-rate",
            "vendor-ops",
            "final-stage-packed",
            "delivered"
    );

    @RestControllerAdvice
    static class TestExceptionAdvice {
        @ExceptionHandler(NotFoundException.class)
        @ResponseStatus(HttpStatus.NOT_FOUND)
        void handleNotFound() {}

        @ExceptionHandler(AccessDeniedException.class)
        @ResponseStatus(HttpStatus.FORBIDDEN)
        void handleForbidden() {}
    }

    private MockMvc buildMvc(AppDashboardService service) {
        return MockMvcBuilders.standaloneSetup(new AppDashboardController(service))
                .setControllerAdvice(new TestExceptionAdvice())
                .build();
    }

    @Test
    void getAppDashboardReturns200WithPermission() throws Exception {
        AppDashboardService service = mock(AppDashboardService.class);
        when(service.getAppDashboard(false)).thenReturn(new AppDashboardService.AppDashboardResponse(
                Instant.now(), 0, 0,
                new AppDashboardService.ActTodayBlock(0, 0, 0, 0),
                new AppDashboardService.CardsBlock(0, 0, 0, List.of(), 0.0, 0, 0.0, 0, 0, 0, 0, 0, 0),
                new AppDashboardService.PipelineBlock(0, 0, 0)));
        assertEquals("@permissions.has('DASHBOARD_APP_VIEW')",
                AppDashboardController.class.getMethod("getAppDashboard", boolean.class).getAnnotation(PreAuthorize.class).value());
        buildMvc(service).perform(get("/api/v1/dashboard/app")).andExpect(status().isOk());
    }

    @Test
    void getAppDashboardReturns403WithoutPermission() throws Exception {
        AppDashboardService service = mock(AppDashboardService.class);
        when(service.getAppDashboard(false)).thenThrow(new AccessDeniedException("Forbidden"));
        buildMvc(service).perform(get("/api/v1/dashboard/app")).andExpect(status().isForbidden());
    }

    @Test
    void getScProgressReturns200WithPermission() throws Exception {
        AppDashboardService service = mock(AppDashboardService.class);
        when(service.getScProgress(0, 10)).thenReturn(new AppDashboardService.PagedScProgressResponse(List.of(), 0, 10, 0));
        assertEquals("@permissions.has('DASHBOARD_APP_VIEW')",
                AppDashboardController.class.getMethod("getScProgress", int.class, int.class).getAnnotation(PreAuthorize.class).value());
        buildMvc(service).perform(get("/api/v1/dashboard/app/sc-progress")).andExpect(status().isOk());
    }

    @Test
    void getScProgressReturns403WithoutPermission() throws Exception {
        AppDashboardService service = mock(AppDashboardService.class);
        when(service.getScProgress(0, 10)).thenThrow(new AccessDeniedException("Forbidden"));
        buildMvc(service).perform(get("/api/v1/dashboard/app/sc-progress")).andExpect(status().isForbidden());
    }

    @Test
    void drillReturns200WithPermission() throws Exception {
        AppDashboardService service = mock(AppDashboardService.class);
        when(service.drill("overdue-jobs", 0, 25)).thenReturn(new AppDashboardService.PagedDrillResponse("overdue-jobs", List.of(), 0, 25, 0));
        assertEquals("@permissions.has('DASHBOARD_APP_VIEW')",
                AppDashboardController.class.getMethod("drill", String.class, int.class, int.class).getAnnotation(PreAuthorize.class).value());
        buildMvc(service).perform(get("/api/v1/dashboard/app/drill/overdue-jobs")).andExpect(status().isOk());
    }

    @Test
    void drillReturns403WithoutPermission() throws Exception {
        AppDashboardService service = mock(AppDashboardService.class);
        when(service.drill("overdue-jobs", 0, 25)).thenThrow(new AccessDeniedException("Forbidden"));
        buildMvc(service).perform(get("/api/v1/dashboard/app/drill/overdue-jobs")).andExpect(status().isForbidden());
    }

    @Test
    void unknownMetricKeyReturns404() throws Exception {
        AppDashboardService service = mock(AppDashboardService.class);
        when(service.drill("unknown-key", 0, 25)).thenThrow(new NotFoundException("Unknown metric key"));
        buildMvc(service).perform(get("/api/v1/dashboard/app/drill/unknown-key")).andExpect(status().isNotFound());
    }

    @Test
    void scProgressIsNotCapturedByDrillMapping() throws Exception {
        AppDashboardService service = mock(AppDashboardService.class);
        when(service.getScProgress(0, 10)).thenReturn(new AppDashboardService.PagedScProgressResponse(List.of(), 0, 10, 0));
        buildMvc(service).perform(get("/api/v1/dashboard/app/sc-progress")).andExpect(status().isOk());
        verify(service).getScProgress(0, 10);
        verify(service, never()).drill(anyString(), any(Integer.class), any(Integer.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void allFrontendMetricKeysResolveInService() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(Class.class))).thenReturn(0L);
        ObjectProvider<NamedParameterJdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbc);
        AppDashboardService realService = new AppDashboardService(provider, null, 7);
        for (String key : FRONTEND_METRIC_KEYS) {
            AppDashboardService.PagedDrillResponse res = realService.drill(key, 0, 25);
            assertEquals(key, res.metricKey());
        }
    }
}
