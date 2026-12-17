package com.velan.production.dashboard;

import com.velan.production.dashboard.api.PersonalDashboardController;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PersonalDashboardControllerTests {

    @Test
    void personalDashboardUsesAuthenticatedUserIdOnly() throws Exception {
        UUID userId = UUID.randomUUID();
        AuthenticatedUser principal = new AuthenticatedUser(userId, "op1", List.of("OPERATOR"), false);
        PersonalDashboardService service = mock(PersonalDashboardService.class);
        when(service.getPersonalDashboard(userId, Set.of("OPERATOR"))).thenReturn(
                new PersonalDashboardService.PersonalDashboardResponse(
                        Instant.now(), false,
                        new PersonalDashboardService.OperatorStats(2, 5, 12, 4, 1),
                        null, null, null));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new PersonalDashboardController(service))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return parameter.getParameterType().equals(AuthenticatedUser.class);
                    }

                    @Override
                    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                            NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
                        return principal;
                    }
                })
                .build();

        mvc.perform(get("/api/v1/dashboard/personal?userId=" + UUID.randomUUID()))
                .andExpect(status().isOk());
        verify(service).getPersonalDashboard(userId, Set.of("OPERATOR"));
    }

    @Test
    void qcFailedDrillRoutesCorrectly() throws Exception {
        UUID userId = UUID.randomUUID();
        AuthenticatedUser principal = new AuthenticatedUser(userId, "op1", List.of("OPERATOR"), false);
        PersonalDashboardService service = mock(PersonalDashboardService.class);
        when(service.getQcFailedDrill(userId, 0, 25)).thenReturn(
                new PersonalDashboardService.PagedQcFailedDrillResponse(List.of(), 0, 25, 0));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new PersonalDashboardController(service))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return parameter.getParameterType().equals(AuthenticatedUser.class);
                    }

                    @Override
                    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                            NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
                        return principal;
                    }
                })
                .build();

        mvc.perform(get("/api/v1/dashboard/personal/drill/qc-failed"))
                .andExpect(status().isOk());
        verify(service).getQcFailedDrill(userId, 0, 25);
    }
}
