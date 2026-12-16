package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.DelayQueryService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DelayControllerSecurityTests {

    private MockMvc mockMvc() {
        DelayQueryService service = mock(DelayQueryService.class);
        when(service.getSummary()).thenReturn(new DelayQueryService.DelaySummaryResponse(0, 0, 0));
        when(service.listDelayedScs(null, null, null, null, "OPEN", null, null)).thenReturn(List.of());
        when(service.listPieceOperations(null, null, null, null, "OPEN", null, null, 0, 25))
                .thenReturn(new DelayQueryService.PagedDelayResponse(List.of(), 0, 25, 0));
        return MockMvcBuilders.standaloneSetup(new DelayController(service)).build();
    }

    @Test
    void summaryRequiresPlanningView() throws NoSuchMethodException {
        PreAuthorize auth = DelayController.class.getMethod("getSummary").getAnnotation(PreAuthorize.class);
        assertEquals("@permissions.has('PLANNING_VIEW')", auth.value());
    }

    @Test
    void summaryReturns200WithPlanningView() throws Exception {
        mockMvc().perform(get("/api/v1/planning/delays/summary")).andExpect(status().isOk());
    }

    @Test
    void scsRequiresPlanningView() throws NoSuchMethodException {
        PreAuthorize auth = DelayController.class
                .getMethod("listDelayedScs", java.util.UUID.class, java.util.UUID.class, java.util.UUID.class,
                        java.util.UUID.class, String.class, java.time.LocalDate.class, java.time.LocalDate.class)
                .getAnnotation(PreAuthorize.class);
        assertEquals("@permissions.has('PLANNING_VIEW')", auth.value());
    }

    @Test
    void scsReturns200WithPlanningView() throws Exception {
        mockMvc().perform(get("/api/v1/planning/delays/scs")).andExpect(status().isOk());
    }

    @Test
    void operationsRequiresPlanningView() throws NoSuchMethodException {
        PreAuthorize auth = DelayController.class
                .getMethod("listDelayedOperations", java.util.UUID.class, java.util.UUID.class, java.util.UUID.class,
                        java.util.UUID.class, String.class, java.time.LocalDate.class, java.time.LocalDate.class,
                        int.class, int.class)
                .getAnnotation(PreAuthorize.class);
        assertEquals("@permissions.has('PLANNING_VIEW')", auth.value());
    }

    @Test
    void operationsReturns200WithPlanningView() throws Exception {
        mockMvc().perform(get("/api/v1/planning/delays/operations")).andExpect(status().isOk());
    }
}
