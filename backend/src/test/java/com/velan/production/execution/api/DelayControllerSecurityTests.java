package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.DelayQueryService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DelayControllerSecurityTests {

    @Test
    void endpointsReturn200WhenCalledDirectly() throws Exception {
        DelayQueryService service = mock(DelayQueryService.class);
        when(service.getSummary()).thenReturn(new DelayQueryService.DelaySummaryResponse(0, 0, 0));
        when(service.listDelayedScs(null, null, null, null, "OPEN", null, null)).thenReturn(List.of());
        when(service.listPieceOperations(null, null, null, null, "OPEN", null, null, 0, 25))
                .thenReturn(new DelayQueryService.PagedDelayResponse(List.of(), 0, 25, 0));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new DelayController(service)).build();
        mvc.perform(get("/api/v1/planning/delays/summary")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/planning/delays/scs")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/planning/delays/operations")).andExpect(status().isOk());
    }
}
