package com.velan.production.dashboard;

import com.velan.production.dashboard.api.AppDashboardController;
import com.velan.production.shared.error.NotFoundException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AppDashboardControllerTests {

    @Test
    void allEndpointsRequireDashboardAppView() throws NoSuchMethodException {
        assertEquals("@permissions.has('DASHBOARD_APP_VIEW')",
                AppDashboardController.class.getMethod("getAppDashboard", boolean.class).getAnnotation(PreAuthorize.class).value());
        assertEquals("@permissions.has('DASHBOARD_APP_VIEW')",
                AppDashboardController.class.getMethod("getScProgress", int.class, int.class).getAnnotation(PreAuthorize.class).value());
        assertEquals("@permissions.has('DASHBOARD_APP_VIEW')",
                AppDashboardController.class.getMethod("drill", String.class, int.class, int.class).getAnnotation(PreAuthorize.class).value());
    }

    @Test
    void endpointsReturn200WithServiceData() throws Exception {
        AppDashboardService service = mock(AppDashboardService.class);
        when(service.getAppDashboard(false)).thenReturn(new AppDashboardService.AppDashboardResponse(
                Instant.now(), 0, 0,
                new AppDashboardService.ActTodayBlock(0, 0, 0, 0),
                new AppDashboardService.CardsBlock(0, 0, 0, List.of(), 0.0, 0, 0.0, 0, 0, 0, 0, 0, 0),
                new AppDashboardService.PipelineBlock(0, 0, 0)));
        when(service.getScProgress(0, 10)).thenReturn(new AppDashboardService.PagedScProgressResponse(List.of(), 0, 10, 0));
        when(service.drill("overdue-jobs", 0, 25)).thenReturn(new AppDashboardService.PagedDrillResponse("overdue-jobs", List.of(), 0, 25, 0));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new AppDashboardController(service)).build();
        mvc.perform(get("/api/v1/dashboard/app")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/dashboard/app/sc-progress")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/dashboard/app/drill/overdue-jobs")).andExpect(status().isOk());
    }

    @Test
    void unknownMetricKeyThrowsNotFound() {
        AppDashboardService realService = new AppDashboardService(null, null, 7);
        assertThrows(NotFoundException.class, () -> realService.drill("unknown-key", 0, 25));
    }
}
